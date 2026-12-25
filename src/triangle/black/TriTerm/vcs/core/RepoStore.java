package triangle.black.TriTerm.vcs.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import triangle.black.TriTerm.vcs.VcsException;

/** TriVCS 数据目录与 bare 仓库的文件布局：refs、HEAD、shallow、状态与原子写入。 */
public final class RepoStore{

    /** 数据目录名：位于 Core.settings.getDataDirectory() 下。 */
    public static final String DIR_NAME = "tri-vcs";
    /** Tmail 资讯仓库名。 */
    public static final String REPO_TMAIL = "tmail";

    private static final Object WRITE_LOCK = new Object();
    private static int writeSeq = 0;

    private RepoStore(){
    }

    public static File dataDir(File base){
        return new File(base, DIR_NAME);
    }

    public static File reposDir(File dataDir){
        return new File(dataDir, "repos");
    }

    public static File tmpDir(File dataDir){
        return new File(dataDir, "tmp");
    }

    public static File locksDir(File dataDir){
        return new File(dataDir, "locks");
    }

    public static File repoDir(File dataDir, String name){
        if(!VcsUtil.validRepoName(name)) throw new VcsException("非法仓库名: " + name);
        return new File(reposDir(dataDir), name);
    }

    public static File objectsDir(File repoDir){
        return new File(repoDir, "objects");
    }

    public static File packDir(File repoDir){
        return new File(new File(repoDir, "objects"), "pack");
    }

    public static File refFile(File repoDir, String ref){
        if(ref == null || !ref.startsWith("refs/") || ref.contains("..") || ref.contains("\\")){
            throw new VcsException("非法引用: " + ref);
        }
        return new File(repoDir, ref.replace('/', File.separatorChar));
    }

    public static boolean isRepoInitialized(File repoDir){
        return new File(repoDir, "HEAD").isFile();
    }

    /** 仓库不存在时建立 bare 布局（objects/pack、refs/heads 与指向默认分支的 HEAD）。 */
    public static void initRepo(File dataDir, File repoDir, String defaultBranch) throws IOException{
        if(!VcsUtil.validBranch(defaultBranch)) throw new VcsException("非法分支名: " + defaultBranch);
        mkdirs(repoDir);
        mkdirs(packDir(repoDir));
        mkdirs(new File(repoDir, "refs/heads".replace('/', File.separatorChar)));
        mkdirs(tmpDir(dataDir));
        mkdirs(locksDir(dataDir));
        File head = new File(repoDir, "HEAD");
        if(!head.isFile()){
            writeAtomic(dataDir, head, VcsUtil.utf8("ref: refs/heads/" + defaultBranch + "\n"));
        }
    }

    public static void mkdirs(File dir) throws IOException{
        if(dir.isDirectory()) return;
        if(!dir.mkdirs() && !dir.isDirectory()) throw new IOException("无法创建目录: " + dir.getAbsolutePath());
    }

    /** HEAD 指向的分支引用（如 {@code refs/heads/main}）；detached 时返回 null。 */
    public static String headTarget(File repoDir) throws IOException{
        File head = new File(repoDir, "HEAD");
        if(!head.isFile()) return null;
        String text = VcsUtil.str(IoUtil.readFile(head, 4096)).trim();
        if(text.startsWith("ref:")) return text.substring(4).trim();
        return null;
    }

    /** HEAD 当前提交 id；尚未拉取过返回 null。 */
    public static String headOid(File repoDir) throws IOException{
        File head = new File(repoDir, "HEAD");
        if(!head.isFile()) return null;
        String text = VcsUtil.str(IoUtil.readFile(head, 4096)).trim();
        if(text.startsWith("ref:")){
            String ref = text.substring(4).trim();
            return readRef(repoDir, ref);
        }
        return VcsHash.normalize(text);
    }

    public static String readRef(File repoDir, String ref) throws IOException{
        File f = refFile(repoDir, ref);
        if(f.isFile()){
            String text = VcsUtil.str(IoUtil.readFile(f, 4096)).trim();
            return VcsHash.normalize(text);
        }
        // 系统 git 的克隆把分支收在 packed-refs 里（没有 loose ref 文件），这里回退读取，避免把已有仓库当成首次拉取。
        return readPackedRef(repoDir, ref);
    }

    private static String readPackedRef(File repoDir, String ref) throws IOException{
        File f = new File(repoDir, "packed-refs");
        if(!f.isFile()) return null;
        String text = VcsUtil.str(IoUtil.readFile(f, 4 * 1024 * 1024));
        String[] lines = text.split("\n");
        for(String line : lines){
            String t = line.trim();
            if(t.isEmpty() || t.startsWith("#") || t.startsWith("^")) continue;
            int sp = t.indexOf(' ');
            if(sp <= 0 || sp + 1 >= t.length()) continue;
            if(t.substring(sp + 1).trim().equals(ref)){
                return VcsHash.normalize(t.substring(0, sp));
            }
        }
        return null;
    }

    public static void writeRef(File dataDir, File repoDir, String ref, String oid) throws IOException{
        writeAtomic(dataDir, refFile(repoDir, ref), VcsUtil.utf8(oid + "\n"));
    }

    public static void writeHeadBranch(File dataDir, File repoDir, String ref) throws IOException{
        if(ref == null || !ref.startsWith("refs/")) throw new VcsException("非法引用: " + ref);
        writeAtomic(dataDir, new File(repoDir, "HEAD"), VcsUtil.utf8("ref: " + ref + "\n"));
    }

    public static List<String> readShallow(File repoDir) throws IOException{
        List<String> out = new ArrayList<>();
        File f = new File(repoDir, "shallow");
        if(!f.isFile()) return out;
        String text = VcsUtil.str(IoUtil.readFile(f, 64 * 1024));
        String[] lines = text.split("\n");
        for(String line : lines){
            String h = VcsHash.normalize(line);
            if(h != null) out.add(h);
        }
        return out;
    }

    public static void writeShallow(File dataDir, File repoDir, List<String> shallow) throws IOException{
        StringBuilder sb = new StringBuilder();
        for(String h : shallow){
            String n = VcsHash.normalize(h);
            if(n != null) sb.append(n).append('\n');
        }
        writeAtomic(dataDir, new File(repoDir, "shallow"), VcsUtil.utf8(sb.toString()));
    }

    /** 仓库最近一次拉取的结果记录（tri-state 文件，不影响版本库兼容性）。 */
    public static final class State{
        public long lastPullMillis = 0L;
        public String lastResult = "";
        public String lastError = "";
        public String lastHead = "";
    }

    public static State loadState(File repoDir){
        State st = new State();
        File f = new File(repoDir, "tri-state");
        if(!f.isFile()) return st;
        Properties p = new Properties();
        InputStream in = null;
        try{
            in = new FileInputStream(f);
            p.load(in);
            String t = p.getProperty("lastPullMillis", "0");
            try{
                st.lastPullMillis = Long.parseLong(t.trim());
            }catch(NumberFormatException ignored){
                st.lastPullMillis = 0L;
            }
            st.lastResult = p.getProperty("lastResult", "");
            st.lastError = p.getProperty("lastError", "");
            st.lastHead = p.getProperty("lastHead", "");
        }catch(IOException ignored){
            // 状态文件损坏时当作没有记录
        }finally{
            if(in != null) try{ in.close(); }catch(IOException ignored){}
        }
        return st;
    }

    public static void saveState(File dataDir, File repoDir, State st) throws IOException{
        Properties p = new Properties();
        p.setProperty("lastPullMillis", String.valueOf(st.lastPullMillis));
        p.setProperty("lastResult", st.lastResult == null ? "" : st.lastResult);
        p.setProperty("lastError", st.lastError == null ? "" : st.lastError);
        p.setProperty("lastHead", st.lastHead == null ? "" : st.lastHead);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        p.store(out, "TriVCS repository state");
        writeAtomic(dataDir, new File(repoDir, "tri-state"), out.toByteArray());
    }

    /** 原子写入：先写 tmpDir 下的临时文件，再重命名到目标位置（Windows 上覆盖前先删除旧文件）。 */
    public static void writeAtomic(File dataDir, File target, byte[] data) throws IOException{
        File tmp = tmpDir(dataDir);
        mkdirs(tmp);
        File parent = target.getParentFile();
        if(parent != null) mkdirs(parent);
        File staged;
        synchronized(WRITE_LOCK){
            writeSeq++;
            staged = new File(tmp, "w-" + System.nanoTime() + "-" + writeSeq + ".tmp");
        }
        OutputStream out = new FileOutputStream(staged);
        try{
            out.write(data);
            out.flush();
        }finally{
            out.close();
        }
        try{
            moveFile(staged, target);
        }finally{
            if(staged.exists()) staged.delete();
        }
    }

    /** 移动文件：优先 renameTo，跨文件系统失败时复制后删除。 */
    public static void moveFile(File src, File dst) throws IOException{
        File parent = dst.getParentFile();
        if(parent != null) mkdirs(parent);
        if(dst.exists() && !dst.delete()){
            throw new IOException("无法覆盖目标文件: " + dst.getAbsolutePath());
        }
        if(src.renameTo(dst)) return;
        InputStream in = new FileInputStream(src);
        OutputStream out = new FileOutputStream(dst);
        try{
            byte[] buf = new byte[16384];
            int n;
            while((n = in.read(buf)) >= 0){
                if(n > 0) out.write(buf, 0, n);
            }
            out.flush();
        }finally{
            try{ in.close(); }catch(IOException ignored){}
            try{ out.close(); }catch(IOException ignored){}
        }
        if(!src.delete() && src.exists()){
            throw new IOException("无法删除临时文件: " + src.getAbsolutePath());
        }
    }
}