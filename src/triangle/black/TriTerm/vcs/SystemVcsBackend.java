package triangle.black.TriTerm.vcs;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import arc.Core;
import mindustry.Vars;
import triangle.black.TriTerm.vcs.access.VcsPolicy;
import triangle.black.TriTerm.vcs.access.VcsPrincipal;
import triangle.black.TriTerm.vcs.core.*;

/**
 * 系统 git 后端：仅桌面平台可用。只通过参数列表调用真实的 git 可执行文件，
 * 不拼 shell、不执行 .cmd/.bat，并把协议限制为 https、关闭交互提示与全局配置。
 */
public final class SystemVcsBackend implements VcsBackend{

    private static final long PULL_TIMEOUT_MS = 120_000L;
    private static final long READ_TIMEOUT_MS = 30_000L;
    private static final long VERSION_TIMEOUT_MS = 5_000L;
    private static final int LS_TREE_MAX_OUT = 16 * 1024 * 1024;
    private static final int SHOW_MAX_OUT = (int)Math.min(Integer.MAX_VALUE - 64, PackReader.MAX_OBJECT_SIZE + 1024);

    private volatile String cachedExePath = "";
    private volatile String cachedVersion = "";

    @Override
    public String id(){
        return VcsBackends.BACKEND_SYSTEM;
    }

    @Override
    public String displayName(){
        return "系统 git（仅桌面）";
    }

    @Override
    public boolean isAvailable(){
        return !isAndroidPlatform() && resolveExe() != null;
    }

    @Override
    public String unavailableReason(){
        if(isAndroidPlatform()) return "仅桌面平台可用（Android 不支持启动系统 git）";
        if(resolveExe() == null) return "未找到 git（可用 vcs path <绝对路径> 指定）";
        return "";
    }

    @Override
    public String version(){
        if(isAndroidPlatform()) return "";
        File exe = resolveExe();
        if(exe == null) return "";
        String path = exe.getAbsolutePath();
        if(path.equals(cachedExePath) && cachedVersion.length() > 0) return cachedVersion;
        try{
            RunResult r = run(exe, tmpDir(), VERSION_TIMEOUT_MS, 512, "--version");
            if(r.exit == 0){
                String v = VcsUtil.str(r.out).trim();
                int nl = v.indexOf('\n');
                if(nl >= 0) v = v.substring(0, nl).trim();
                if(v.length() > 80) v = v.substring(0, 80);
                cachedExePath = path;
                cachedVersion = v;
                return v;
            }
        }catch(Throwable ignored){
        }
        return "";
    }

    @Override
    public String location(){
        File exe = resolveExe();
        return exe == null ? "" : exe.getAbsolutePath();
    }

    @Override
    public VcsEngine.PullResult pull(VcsPrincipal actor, VcsRemote remote, long maxPackBytes, VcsEngine.Progress progress){
        VcsPolicy.requirePull(actor, remote.repoName, remote.url, remote.branch);
        if(!VcsUtil.validRepoName(remote.repoName)) throw new VcsException("非法仓库名: " + remote.repoName);
        if(!VcsUtil.validBranch(remote.branch)) throw new VcsException("非法分支名: " + remote.branch);
        if(!VcsUtil.validHttpsRemote(remote.url)) throw new VcsException("只支持 https 远端地址: " + remote.url);
        File dataDir = VcsBackends.dataDir();
        File repoDir = RepoStore.repoDir(dataDir, remote.repoName);
        try{
            VcsEngine.PullResult result = pullInternal(remote, progress, dataDir, repoDir);
            recordSuccess(dataDir, repoDir, result.message, result.head);
            return result;
        }catch(VcsException e){
            recordFailure(dataDir, repoDir, e.getMessage());
            throw e;
        }
    }

    private VcsEngine.PullResult pullInternal(VcsRemote remote, VcsEngine.Progress progress, File dataDir, File repoDir){
        File exe = requireExe();
        File tmp = tmpDir();
        try{
            RepoStore.mkdirs(tmp);
            RepoStore.mkdirs(RepoStore.reposDir(dataDir));
        }catch(IOException e){
            throw new VcsException("无法创建数据目录: " + message(e), e);
        }
        File lockFile = new File(RepoStore.locksDir(dataDir), remote.repoName + ".lock");
        RepoLock lock;
        try{
            lock = RepoLock.tryAcquire(lockFile);
        }catch(IOException e){
            throw new VcsException("无法获取仓库锁: " + message(e), e);
        }
        if(lock == null) throw new VcsException("仓库 " + remote.repoName + " 已有拉取在进行中");
        String previousHead;
        String newHead;
        try{
            previousHead = headOidRaw(exe, repoDir, tmp);
            if(!isSystemManagedRepo(repoDir)){
                // 首次初始化，或目录由 TriVCS 后端创建（没有 git 的 config，且是 blob:none 部分仓库）：
                // 先 clone 到 tmp 暂存目录，成功后才替换 repos/<name>；失败时保留旧仓库不动。
                if(repoDir.exists()){
                    String[] children = repoDir.list();
                    boolean empty = children == null || children.length == 0;
                    boolean triRepo = RepoStore.isRepoInitialized(repoDir)
                        && new File(repoDir, "objects").isDirectory();
                    if(!empty && !triRepo){
                        throw new VcsException("仓库目录已存在且不是可识别的 TriVCS 仓库，拒绝覆盖: "
                            + repoDir.getAbsolutePath() + "（可改回 vcs use tri 或手动清理该目录）");
                    }
                }
                try{
                    RepoStore.mkdirs(tmp);
                }catch(IOException e){
                    throw new VcsException("无法创建临时目录: " + message(e), e);
                }
                File staged = new File(tmp, "vcs-stage-" + System.nanoTime());
                deleteTree(staged);
                try{
                    progress(progress, "调用系统 git 初始化拉取（clone --bare --depth 1）");
                    RunResult r = run(exe, tmp, PULL_TIMEOUT_MS, 8 * 1024 * 1024,
                        "clone", "--bare", "--depth", "1", "--no-tags", "--single-branch",
                        "--branch", remote.branch, remote.url, staged.getAbsolutePath());
                    if(r.exit != 0){
                        throw new VcsException("系统 git 拉取失败: " + stderrSummary(r));
                    }
                    try{
                        if(repoDir.exists() && !deleteTree(repoDir)){
                            throw new VcsException("无法清理旧仓库目录: " + repoDir.getAbsolutePath());
                        }
                        moveDir(staged, repoDir);
                    }catch(IOException e){
                        throw new VcsException("无法替换仓库目录: " + message(e), e);
                    }
                }catch(RuntimeException cloneError){
                    // 超时/失败时清理暂存目录，旧仓库保持不动
                    deleteTree(staged);
                    throw cloneError;
                }
            }else{
                progress(progress, "调用系统 git 拉取（fetch --depth 1）");
                RunResult r = run(exe, tmp, PULL_TIMEOUT_MS, 8 * 1024 * 1024,
                    "--git-dir=" + repoDir.getAbsolutePath(), "fetch", "--update-head-ok", "--depth", "1", "--no-tags",
                    remote.url, "+refs/heads/" + remote.branch + ":refs/heads/" + remote.branch);
                if(r.exit != 0) throw new VcsException("系统 git 拉取失败: " + stderrSummary(r));
                // 确保 HEAD 指向本次拉取的分支（忽略已指向同一分支时的报错）
                run(exe, tmp, VERSION_TIMEOUT_MS, 1024,
                    "--git-dir=" + repoDir.getAbsolutePath(), "symbolic-ref", "HEAD", "refs/heads/" + remote.branch);
            }
            newHead = headOidRaw(exe, repoDir, tmp);
            if(newHead == null){
                throw new VcsException("系统 git 拉取后无法解析 HEAD");
            }
        }finally{
            lock.release();
        }
        List<String> files = listRaw(exe, repoDir, remote.snapshotPrefix);
        boolean updated = previousHead == null || !previousHead.equals(newHead);
        VcsEngine.PullResult result = new VcsEngine.PullResult();
        result.branch = remote.branch;
        result.previousHead = previousHead;
        result.head = newHead;
        result.updated = updated;
        result.blobFilterUsed = false;
        result.fallbackFull = false;
        result.downloadedBytes = 0;
        result.fileCount = files.size();
        result.message = updated ? "已更新（系统 git）" : "已是最新（系统 git）";
        return result;
    }

    @Override
    public List<String> list(VcsPrincipal actor, String repoName, String prefix){
        VcsPolicy.requireRead(actor, repoName);
        String cleanPrefix = prefix == null ? "" : prefix;
        if(!cleanPrefix.isEmpty() && !VcsUtil.validTreePath(cleanPrefix)){
            throw new VcsException("非法路径前缀: " + prefix);
        }
        File exe = requireExe();
        File repoDir = RepoStore.repoDir(VcsBackends.dataDir(), repoName);
        return listRaw(exe, repoDir, cleanPrefix);
    }

    @Override
    public byte[] readBytes(VcsPrincipal actor, String repoName, String path){
        VcsPolicy.requireRead(actor, repoName);
        if(!VcsUtil.validTreePath(path) || path.indexOf(':') >= 0){
            throw new VcsException("非法路径: " + path);
        }
        File exe = requireExe();
        File repoDir = RepoStore.repoDir(VcsBackends.dataDir(), repoName);
        if(!isVcsRepo(repoDir)) return null;
        RunResult r = run(exe, tmpDir(), READ_TIMEOUT_MS, SHOW_MAX_OUT,
            "--git-dir=" + repoDir.getAbsolutePath(), "show", "HEAD:" + path);
        if(r.exit != 0) return null;
        return r.out;
    }

    @Override
    public String headOid(VcsPrincipal actor, String repoName){
        VcsPolicy.requireRead(actor, repoName);
        if(isAndroidPlatform()) return null;
        File exe = resolveExe();
        if(exe == null) return null;
        File repoDir = RepoStore.repoDir(VcsBackends.dataDir(), repoName);
        return headOidRaw(exe, repoDir, tmpDir());
    }

    // ---------------------------------------------------------------- 内部实现

    private static List<String> listRaw(File exe, File repoDir, String prefix){
        List<String> out = new ArrayList<>();
        if(!isVcsRepo(repoDir)) return out;
        if(headOidRaw(exe, repoDir, tmpDir()) == null) return out;
        String cleanPrefix = prefix == null ? "" : prefix;
        List<String> args = new ArrayList<>();
        args.add("--git-dir=" + repoDir.getAbsolutePath());
        args.add("--literal-pathspecs");
        args.add("ls-tree");
        args.add("-r");
        args.add("--name-only");
        args.add("-z");
        args.add("HEAD");
        if(!cleanPrefix.isEmpty()){
            args.add("--");
            args.add(cleanPrefix);
        }
        RunResult r = run(exe, tmpDir(), READ_TIMEOUT_MS, LS_TREE_MAX_OUT, args.toArray(new String[0]));
        if(r.exit != 0) throw new VcsException("系统 git 读取目录失败: " + stderrSummary(r));
        byte[] data = r.out;
        int start = 0;
        for(int i = 0; i <= data.length; i++){
            if(i == data.length || data[i] == 0){
                if(i > start){
                    String path = VcsUtil.str(data, start, i - start);
                    if(VcsUtil.validTreePath(path)
                        && (cleanPrefix.isEmpty() || path.equals(cleanPrefix) || path.startsWith(cleanPrefix + "/"))){
                        out.add(path);
                    }
                }
                start = i + 1;
            }
        }
        return out;
    }

    private static String headOidRaw(File exe, File repoDir, File tmp){
        if(!isVcsRepo(repoDir)) return null;
        try{
            RunResult r = run(exe, tmp, READ_TIMEOUT_MS, 512,
                "--git-dir=" + repoDir.getAbsolutePath(), "rev-parse", "--verify", "HEAD^{commit}");
            if(r.exit != 0) return null;
            String text = VcsUtil.str(r.out).trim();
            int nl = text.indexOf('\n');
            if(nl >= 0) text = text.substring(0, nl).trim();
            return VcsHash.normalize(text);
        }catch(Throwable t){
            return null;
        }
    }

    private static boolean isVcsRepo(File repoDir){
        return repoDir.isDirectory()
            && new File(repoDir, "HEAD").isFile()
            && new File(repoDir, "objects").isDirectory();
    }

    /** 是否由系统 git 自己管理（clone --bare 会生成 config；TriVCS 后端创建的仓库没有 config）。 */
    private static boolean isSystemManagedRepo(File repoDir){
        return isVcsRepo(repoDir) && new File(repoDir, "config").isFile();
    }

    /** 记录系统 git 拉取成功，供 vcs status 展示。 */
    private static void recordSuccess(File dataDir, File repoDir, String result, String head){
        if(repoDir == null || !repoDir.isDirectory()) return;
        try{
            RepoStore.State st = RepoStore.loadState(repoDir);
            st.lastPullMillis = System.currentTimeMillis();
            st.lastResult = result == null ? "" : result;
            st.lastError = "";
            st.lastHead = head == null ? "" : head;
            RepoStore.saveState(dataDir, repoDir, st);
        }catch(IOException ignored){
            // 状态记录失败不影响拉取结果
        }
    }

    /** 记录系统 git 拉取失败（保留上次成功时的 HEAD 与结果）。 */
    private static void recordFailure(File dataDir, File repoDir, String error){
        if(repoDir == null || !repoDir.isDirectory()) return;
        try{
            RepoStore.State st = RepoStore.loadState(repoDir);
            st.lastError = error == null ? "未知错误" : error;
            RepoStore.saveState(dataDir, repoDir, st);
        }catch(IOException ignored){
        }
    }

    private static boolean deleteTree(File f){
        if(f == null || !f.exists()) return true;
        if(f.isDirectory()){
            File[] children = f.listFiles();
            if(children != null){
                for(File c : children) deleteTree(c);
            }
        }
        return f.delete() || !f.exists();
    }

    private static void moveDir(File src, File dst) throws IOException{
        File parent = dst.getParentFile();
        if(parent != null) RepoStore.mkdirs(parent);
        if(dst.exists() && !deleteTree(dst)) throw new IOException("无法删除旧目录: " + dst.getAbsolutePath());
        if(src.renameTo(dst)) return;
        copyTree(src, dst);
        if(!deleteTree(src)) throw new IOException("无法删除临时目录: " + src.getAbsolutePath());
    }

    private static void copyTree(File src, File dst) throws IOException{
        if(src.isDirectory()){
            RepoStore.mkdirs(dst);
            File[] children = src.listFiles();
            if(children != null){
                for(File c : children) copyTree(c, new File(dst, c.getName()));
            }
            return;
        }
        InputStream in = new FileInputStream(src);
        OutputStream out = new FileOutputStream(dst);
        try{
            byte[] buf = new byte[16384];
            int n;
            while((n = in.read(buf)) >= 0){
                if(n > 0) out.write(buf, 0, n);
            }
        }finally{
            try{ in.close(); }catch(IOException ignored){}
            try{ out.close(); }catch(IOException ignored){}
        }
    }

    private File requireExe(){
        if(isAndroidPlatform()){
            throw new VcsException("系统 git 后端仅在桌面平台可用；请执行 vcs use tri");
        }
        File exe = resolveExe();
        if(exe == null){
            throw new VcsException("未找到系统 git 可执行文件；可用 vcs path <绝对路径> 指定，或执行 vcs use tri");
        }
        return exe;
    }

    private static File tmpDir(){
        return new File(VcsBackends.dataDir(), "tmp");
    }

    /** 当前平台是否允许使用系统 git 后端（Android/iOS 拒绝）。 */
    public static boolean isSupportedPlatform(){
        return !isAndroidPlatform();
    }

    private static boolean isAndroidPlatform(){
        try{
            if(Vars.android) return true;
            if(Core.app != null && (Core.app.isAndroid() || Core.app.isIOS())) return true;
        }catch(Throwable ignored){
        }
        return false;
    }

    private static boolean isWindows(){
        String os = System.getProperty("os.name", "");
        return os.toLowerCase(java.util.Locale.ROOT).contains("windows");
    }

    private static boolean unsafeScript(File f){
        String n = f.getName().toLowerCase(java.util.Locale.ROOT);
        return n.endsWith(".cmd") || n.endsWith(".bat");
    }

    private static boolean usable(File f){
        if(f == null || !f.isFile() || unsafeScript(f)) return false;
        if(isWindows()){
            return f.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".exe");
        }
        return f.canExecute();
    }

    /** 解析 git 可执行文件：优先 vcs path 配置，其次 PATH，再探测常见安装目录。 */
    private File resolveExe(){
        String configured = VcsBackends.toolPathSetting();
        if(configured != null && !configured.isEmpty() && !"auto".equalsIgnoreCase(configured)){
            File f = new File(configured);
            return f.isAbsolute() && usable(f) ? f : null;
        }
        String exeName = isWindows() ? "git.exe" : "git";
        String pathEnv = System.getenv("PATH");
        if(pathEnv == null) pathEnv = System.getenv("Path");
        if(pathEnv != null){
            String[] dirs = pathEnv.split(java.util.regex.Pattern.quote(File.pathSeparator));
            for(String dir : dirs){
                if(dir == null || dir.trim().isEmpty()) continue;
                File c = new File(dir.trim(), exeName);
                if(usable(c)) return c;
            }
        }
        for(String p : commonPaths()){
            File c = new File(p);
            if(usable(c)) return c;
        }
        return null;
    }

    private static String[] commonPaths(){
        if(isWindows()){
            return new String[]{
                "C:\\Program Files\\Git\\cmd\\git.exe",
                "C:\\Program Files\\Git\\bin\\git.exe",
                "C:\\Program Files (x86)\\Git\\cmd\\git.exe",
                "C:\\Program Files (x86)\\Git\\bin\\git.exe"
            };
        }
        return new String[]{
            "/opt/homebrew/bin/git",
            "/usr/local/bin/git",
            "/usr/bin/git",
            "/bin/git"
        };
    }

    private static final class RunResult{
        int exit;
        byte[] out;
        String err;
    }

    /** 终止进程及其子进程：Windows 上 git 会派生 git-remote-https 等子进程，只 destroy 父进程会留下孤儿。 */
    private static void killTree(Process p){
        if(p == null) return;
        long pid = processPid(p);
        if(isWindows() && pid > 0){
            Process k = null;
            try{
                String root = System.getenv("SystemRoot");
                File tk = new File(root == null || root.isEmpty() ? "C:\\Windows" : root, "System32\\taskkill.exe");
                if(tk.isFile()){
                    k = new ProcessBuilder(tk.getAbsolutePath(), "/F", "/T", "/PID", String.valueOf(pid))
                        .redirectErrorStream(true).start();
                    try{ k.getOutputStream().close(); }catch(IOException ignored){}
                    InputStream in = k.getInputStream();
                    byte[] buf = new byte[256];
                    boolean finished = false;
                    long end = System.currentTimeMillis() + 3000;
                    try{
                        while(System.currentTimeMillis() < end && !finished){
                            while(in.available() > 0) in.read(buf);
                            try{
                                k.exitValue();
                                finished = true;
                            }catch(IllegalThreadStateException running){
                                try{
                                    Thread.sleep(30);
                                }catch(InterruptedException ie){
                                    Thread.currentThread().interrupt();
                                    break;
                                }
                            }
                        }
                    }finally{
                        try{ in.close(); }catch(IOException ignored){}
                    }
                }
            }catch(IOException ignored){
                // 退回普通 destroy
            }finally{
                if(k != null){
                    try{ k.destroy(); }catch(Throwable ignored){}
                }
            }
        }
        try{ p.destroy(); }catch(Throwable ignored){}
    }

    /** 反射读取 Process.pid()（Java 9+）；旧运行环境不支持时返回 -1，退回进程自身的 destroy。 */
    private static long processPid(Process p){
        try{
            Object v = Process.class.getMethod("pid").invoke(p);
            if(v instanceof Long) return (Long)v;
        }catch(Throwable ignored){
        }
        return -1L;
    }

    private static String message(Throwable t){
        String m = t.getMessage();
        return m == null || m.isEmpty() ? t.getClass().getSimpleName() : m;
    }

    private static String stderrSummary(RunResult r){
        String s = r.err == null ? "" : r.err.replace('\r', ' ').replace('\n', ' ').trim();
        if(s.isEmpty()) s = "exit=" + r.exit;
        return s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }

    private static void progress(VcsEngine.Progress p, String line){
        if(p != null) p.message(line);
    }

    private static ProcessBuilder builder(File exe, File cwd, String... args){
        List<String> cmd = new ArrayList<>();
        cmd.add(exe.getAbsolutePath());
        cmd.add("--no-pager");
        for(String a : args) cmd.add(a);
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(cwd);
        pb.redirectErrorStream(false);
        Map<String, String> env = pb.environment();
        // 只允许 https、不读取系统/用户 git 配置、不弹任何凭证或终端提示
        env.put("GIT_TERMINAL_PROMPT", "0");
        env.put("GIT_CONFIG_NOSYSTEM", "1");
        env.put("GIT_ALLOW_PROTOCOL", "https");
        env.remove("GIT_DIR");
        env.remove("GIT_WORK_TREE");
        env.remove("GIT_INDEX_FILE");
        try{
            if(cwd != null && !cwd.isDirectory()) cwd.mkdirs();
            if(cwd != null){
                File emptyCfg = new File(cwd, "empty-config");
                if(!emptyCfg.exists()) emptyCfg.createNewFile();
                env.put("GIT_CONFIG_GLOBAL", emptyCfg.getAbsolutePath());
            }
        }catch(IOException ignored){
        }
        return pb;
    }

    private static RunResult run(File exe, File cwd, long timeoutMs, int maxOut, String... args){
        final Process process;
        try{
            process = builder(exe, cwd, args).start();
        }catch(IOException e){
            throw new VcsException("无法启动系统 git: " + message(e), e);
        }
        try{
            process.getOutputStream().close();
        }catch(IOException ignored){
        }

        final ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        final ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        final boolean[] overflow = {false};
        final int cap = maxOut;
        Thread outThread = new Thread(new Runnable(){
            @Override
            public void run(){
                drain(process, process.getInputStream(), stdout, cap, true, overflow);
            }
        }, "TriVCS-proc-out");
        Thread errThread = new Thread(new Runnable(){
            @Override
            public void run(){
                drain(process, process.getErrorStream(), stderr, 8192, false, overflow);
            }
        }, "TriVCS-proc-err");
        outThread.setDaemon(true);
        errThread.setDaemon(true);
        outThread.start();
        errThread.start();

        long deadline = System.currentTimeMillis() + timeoutMs;
        boolean timedOut = false;
        int exit = -1;
        while(true){
            try{
                exit = process.exitValue();
                break;
            }catch(IllegalThreadStateException notExited){
                if(overflow[0]){
                    // 输出超限时立即终止进程（连同子进程），由下方统一抛错
                    killTree(process);
                    break;
                }
                if(System.currentTimeMillis() >= deadline){
                    timedOut = true;
                    killTree(process);
                    break;
                }
                try{
                    Thread.sleep(40L);
                }catch(InterruptedException e){
                    Thread.currentThread().interrupt();
                    timedOut = true;
                    killTree(process);
                    break;
                }
            }
        }
        try{
            outThread.join(timedOut ? 1000 : 5000);
        }catch(InterruptedException ignored){
            Thread.currentThread().interrupt();
        }
        try{
            errThread.join(timedOut ? 500 : 1000);
        }catch(InterruptedException ignored){
            Thread.currentThread().interrupt();
        }
        if(overflow[0]) throw new VcsException("系统 git 输出超过上限 " + maxOut + " 字节");
        if(timedOut){
            long end = System.currentTimeMillis() + 2000;
            while(System.currentTimeMillis() < end){
                try{
                    process.exitValue();
                    break;
                }catch(IllegalThreadStateException stillRunning){
                    try{
                        Thread.sleep(30);
                    }catch(InterruptedException ignored){
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            throw new VcsException("系统 git 执行超时（" + (timeoutMs / 1000) + " 秒）");
        }
        RunResult r = new RunResult();
        r.exit = exit;
        r.out = stdout.toByteArray();
        r.err = VcsUtil.str(stderr.toByteArray());
        return r;
    }

    private static void drain(Process process, InputStream in, ByteArrayOutputStream sink, int cap,
                              boolean markOverflow, boolean[] overflow){
        byte[] buf = new byte[8192];
        try{
            int n;
            while((n = in.read(buf)) >= 0){
                if(n == 0) continue;
                if(sink.size() + n <= cap){
                    sink.write(buf, 0, n);
                }else{
                    // 超出上限：只保留到上限，剩余读取丢弃，防止子进程阻塞
                    int room = cap - sink.size();
                    if(room > 0) sink.write(buf, 0, room);
                    if(markOverflow && !overflow[0]){
                        overflow[0] = true;
                        try{ killTree(process); }catch(Throwable ignored){}
                    }
                }
            }
        }catch(IOException ignored){
        }finally{
            try{ in.close(); }catch(IOException ignored){}
        }
    }
}