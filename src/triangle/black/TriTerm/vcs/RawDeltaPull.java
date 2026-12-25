package triangle.black.TriTerm.vcs;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import arc.util.serialization.Jval;
import triangle.black.TriTerm.vcs.core.VcsHash;
import triangle.black.TriTerm.vcs.core.VcsObject;
import triangle.black.TriTerm.vcs.core.ObjectStore;
import triangle.black.TriTerm.vcs.core.PackReader;
import triangle.black.TriTerm.vcs.core.SnapshotIndex;
import triangle.black.TriTerm.vcs.core.VcsUtil;

/**
 * raw 索引增量拉取（不调用 GitHub REST API，无 API 限流）：
 * 从仓库内的同步索引（{@code <prefix>/.trivcs-index.json}，由 tools/TriVcsIndex.java 生成）
 * 取本前缀的完整文件清单（path → blob SHA-1），索引内容本身的 blob 哈希作为修订号；
 * 与本地 VCS 对象库比对后，只对缺失的新增/变更文件用 raw.githubusercontent.com 下载，
 * 校验 blob SHA-1 后写成本地松散对象并记录快照索引（仅存 blob + 清单，不依赖 commit/tree 对象）。
 *
 * <p>raw.githubusercontent.com 本身没有目录列表/历史能力，目录与修订记录由仓库内索引自描述；
 * 索引尚未推送（404）或任一步失败时由 {@link VcsEngine} 回退到 pack 协议拉取（不走 GitHub API）。
 */
public final class RawDeltaPull{

    public static final int CONNECT_TIMEOUT_MS = 10000;
    public static final int READ_TIMEOUT_MS = 20000;
    public static final String INDEX_NAME = ".trivcs-index.json";
    private static final int MAX_INDEX_BYTES = 8 * 1024 * 1024;
    private static final int MAX_FILES = 200_000;
    private static final int MAX_PATH_LENGTH = 1024;
    private static final int MAX_PARALLEL = 4;
    private static final int RAW_ATTEMPTS = 3;
    private static final int INDEX_ATTEMPTS = 2;

    public static final class Result{
        public String head;
        public boolean updated;
        public long downloadedBytes;
        public int fileCount;
        public int downloadedFiles;
        public String message = "";
    }

    private static final class RepoRef{
        final String owner;
        final String repo;

        RepoRef(String owner, String repo){
            this.owner = owner;
            this.repo = repo;
        }
    }

    private RawDeltaPull(){
    }

    /** 仅对 https://github.com/&lt;owner&gt;/&lt;repo&gt;[.git] 启用（raw.githubusercontent.com 需要 owner/repo）；其它远端返回 false。 */
    public static boolean supports(String remoteUrl){
        return parse(remoteUrl) != null;
    }

    private static RepoRef parse(String remoteUrl){
        String u = remoteUrl == null ? "" : remoteUrl.trim();
        String prefix = "https://github.com/";
        if(u.length() <= prefix.length() || !u.regionMatches(true, 0, prefix, 0, prefix.length())) return null;
        String rest = u.substring(prefix.length());
        int cut = rest.indexOf('?');
        if(cut < 0) cut = rest.indexOf('#');
        if(cut >= 0) rest = rest.substring(0, cut);
        while(rest.endsWith("/")) rest = rest.substring(0, rest.length() - 1);
        if(rest.endsWith(".git")) rest = rest.substring(0, rest.length() - 4);
        String[] parts = rest.split("/");
        if(parts.length != 2) return null;
        if(!validName(parts[0]) || !validName(parts[1])) return null;
        return new RepoRef(parts[0], parts[1]);
    }

    private static boolean validName(String s){
        if(s == null || s.isEmpty() || s.length() > 100) return false;
        if(s.startsWith(".") || s.contains("..")) return false;
        for(int i = 0; i < s.length(); i++){
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                || c == '.' || c == '_' || c == '-';
            if(!ok) return false;
        }
        return true;
    }

    /**
     * 尝试 raw 索引增量拉取。成功时返回结果（尚未移动本地分支引用，由调用方统一提交 refs/HEAD/shallow/state）；
     * 不支持的远端请先通过 {@link #supports(String)} 判断；失败抛出异常。
     */
    public static Result pull(File dataDir, File repoDir, String remoteUrl, String branch, String snapshotPrefix,
                              long maxBytes, String oldHead, ObjectStore store, VcsEngine.Progress progress) throws IOException{
        RepoRef ref = parse(remoteUrl);
        if(ref == null) throw new VcsException("不支持 raw 增量拉取的远端: " + remoteUrl);
        if(!VcsUtil.validBranch(branch)) throw new VcsException("非法分支名: " + branch);
        String prefix = snapshotPrefix == null ? "" : snapshotPrefix;
        if(!prefix.isEmpty() && !VcsUtil.validTreePath(prefix)) throw new VcsException("非法路径前缀: " + snapshotPrefix);
        String rawBase = "https://raw.githubusercontent.com/" + encodeSegment(ref.owner) + "/" + encodeSegment(ref.repo)
            + "/" + encodePath(branch) + "/";
        String indexUrl = rawBase + encodePath(prefix.isEmpty() ? INDEX_NAME : prefix + "/" + INDEX_NAME);
        return pullFrom(dataDir, repoDir, indexUrl, rawBase, branch, prefix, maxBytes, oldHead, store, progress);
    }

    /** 测试入口：允许传入自定义基址（生产路径只经 {@link #pull} 拼 https://raw.githubusercontent.com/...）。 */
    static Result pullFrom(File dataDir, File repoDir, String indexUrl, String rawBase, String branch,
                           String snapshotPrefix, long maxBytes, String oldHead, ObjectStore store,
                           VcsEngine.Progress progress) throws IOException{
        if(maxBytes <= 0) maxBytes = VcsEngine.DEFAULT_MAX_PACK_BYTES;
        String prefix = snapshotPrefix == null ? "" : snapshotPrefix;
        if(!rawBase.endsWith("/")) rawBase = rawBase + "/";
        AtomicLong downloaded = new AtomicLong(0L);

        // 1. 取仓库内同步索引：索引内容哈希即修订号，不变则只花一次小文件下载
        byte[] indexBytes = fetchIndexWithRetry(indexUrl, maxBytes, downloaded);
        List<ObjectStore.SnapshotFile> indexFiles = parseIndex(indexBytes, prefix);
        String token = VcsHash.hashObject(VcsObject.BLOB, indexBytes);

        Result result = new Result();
        result.head = token;
        result.updated = oldHead == null || !oldHead.equals(token);

        // 2. 同一修订号：本地快照/对象齐全就直接结束；不完整则补齐缺失 blob
        List<ObjectStore.SnapshotFile> files = null;
        if(!result.updated){
            files = SnapshotIndex.read(repoDir, branch, token);
            if(files == null) files = indexFiles;
            if(countMissing(files, store) == 0){
                result.fileCount = files.size();
                result.downloadedBytes = downloaded.get();
                result.message = "已是最新";
                return result;
            }
        }
        if(files == null) files = indexFiles;

        // 3. 通过本地 VCS 对象库比对：已有 blob 不重复下载，只补齐缺失的新增/变更文件（raw.githubusercontent.com）
        LinkedHashMap<String, String> missing = new LinkedHashMap<>();
        for(ObjectStore.SnapshotFile f : files){
            if(!store.has(f.oid) && !missing.containsKey(f.oid)) missing.put(f.oid, f.path);
        }
        result.downloadedFiles = missing.size();
        if(!missing.isEmpty()){
            if(progress != null){
                progress.message("raw 索引增量：修订 " + shortOid(token) + "，需下载 "
                    + missing.size() + " 个新增/变更文件（raw.githubusercontent.com）");
            }
            downloadMissing(dataDir, repoDir, rawBase, prefix, missing, maxBytes, downloaded);
        }
        for(ObjectStore.SnapshotFile f : files){
            if(!store.has(f.oid)) throw new VcsException("raw 下载后仍缺少对象: " + f.oid + "（" + f.path + "）");
        }

        // 4. 全部校验通过后写入快照索引（引用更新由调用方完成）
        SnapshotIndex.write(dataDir, repoDir, branch, token, files);
        result.fileCount = files.size();
        result.downloadedBytes = downloaded.get();
        result.message = result.updated ? "已更新" : "修复缺失对象";
        return result;
    }

    private static List<ObjectStore.SnapshotFile> parseIndex(byte[] data, String prefix) throws IOException{
        Jval index;
        try{
            index = Jval.read(new String(data, VcsUtil.UTF8));
        }catch(Throwable t){
            throw new VcsException("同步索引不是合法 JSON: " + t.getMessage(), t);
        }
        if(index == null || !index.has("schema") || !"1".equals(index.getString("schema"))
            || !index.has("files") || !index.get("files").isArray()){
            throw new VcsException("同步索引格式非法（需要 schema=1 与 files 数组）");
        }
        if(index.has("prefix")){
            String p = index.getString("prefix", "");
            if(!prefix.equals(p)){
                throw new VcsException("同步索引前缀不匹配：索引为 " + p + "，请求为 " + prefix);
            }
        }
        Jval.JsonArray arr = index.get("files").asArray();
        if(arr.size > MAX_FILES) throw new VcsException("同步索引文件数超过上限 " + MAX_FILES);
        List<ObjectStore.SnapshotFile> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for(int i = 0; i < arr.size; i++){
            Jval e = arr.get(i);
            if(e == null || !e.isObject()) throw new VcsException("同步索引第 " + i + " 项非法");
            String path = e.getString("path", null);
            String oid = VcsHash.normalize(e.getString("oid", null));
            if(path == null || path.length() > MAX_PATH_LENGTH || !VcsUtil.validTreePath(path)
                || path.equals(INDEX_NAME)){
                throw new VcsException("同步索引第 " + i + " 项 path 非法: " + path);
            }
            if(oid == null) throw new VcsException("同步索引第 " + i + " 项 oid 非法: " + path);
            int mode = 0100644;
            if(e.has("mode")){
                String ms = e.getString("mode", "");
                if("100644".equals(ms) || "0100644".equals(ms)){
                    mode = 0100644;
                }else if("100755".equals(ms) || "0100755".equals(ms)){
                    mode = 0100755;
                }else if("120000".equals(ms) || "0120000".equals(ms)){
                    mode = 0120000;
                }else{
                    throw new VcsException("同步索引第 " + i + " 项 mode 非法: " + ms);
                }
            }
            if(!seen.add(path)) throw new VcsException("同步索引存在重复路径: " + path);
            out.add(new ObjectStore.SnapshotFile(path, oid, mode));
        }
        Collections.sort(out, new Comparator<ObjectStore.SnapshotFile>(){
            @Override
            public int compare(ObjectStore.SnapshotFile a, ObjectStore.SnapshotFile b){
                return a.path.compareTo(b.path);
            }
        });
        return out;
    }

    private static int countMissing(List<ObjectStore.SnapshotFile> files, ObjectStore store) throws IOException{
        Set<String> missing = new HashSet<>();
        for(ObjectStore.SnapshotFile f : files){
            if(!store.has(f.oid)) missing.add(f.oid);
        }
        return missing.size();
    }

    private static void downloadMissing(final File dataDir, final File repoDir, final String rawBase,
                                        final String prefix, LinkedHashMap<String, String> missing,
                                        final long maxBytes, final AtomicLong downloaded) throws IOException{
        final AtomicInteger seq = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(MAX_PARALLEL, missing.size()), new ThreadFactory(){
            @Override
            public Thread newThread(Runnable r){
                Thread t = new Thread(r, "TriVCS-raw-" + seq.incrementAndGet());
                t.setDaemon(true);
                return t;
            }
        });
        List<Future<Void>> futures = new ArrayList<>();
        try{
            for(final Map.Entry<String, String> en : missing.entrySet()){
                final String oid = en.getKey();
                final String path = en.getValue();
                futures.add(pool.submit(new Callable<Void>(){
                    @Override
                    public Void call() throws Exception{
                        byte[] data = downloadRawWithRetry(rawBase, prefix, path, oid, maxBytes, downloaded);
                        ObjectStore.writeLooseBlob(dataDir, repoDir, oid, data);
                        return null;
                    }
                }));
            }
            for(Future<Void> f : futures){
                try{
                    f.get();
                }catch(InterruptedException ie){
                    Thread.currentThread().interrupt();
                    throw new VcsException("raw 下载被中断", ie);
                }catch(ExecutionException ee){
                    Throwable cause = ee.getCause();
                    throw new VcsException("raw 增量下载失败: "
                        + (cause == null || cause.getMessage() == null ? "未知错误" : cause.getMessage()), cause);
                }
            }
        }finally{
            pool.shutdownNow();
        }
    }

    private static byte[] downloadRawWithRetry(String rawBase, String prefix, String path, String expectedOid,
                                               long maxBytes, AtomicLong downloaded) throws IOException{
        Throwable last = null;
        int maxFile = (int)Math.min(PackReader.MAX_OBJECT_SIZE, maxBytes);
        for(int attempt = 1; attempt <= RAW_ATTEMPTS; attempt++){
            try{
                String rawUrl = rawBase + encodePath(prefix.isEmpty() ? path : prefix + "/" + path)
                    + "?t=" + System.nanoTime() + "-" + attempt;
                byte[] data = getBytes(rawUrl, maxFile, downloaded, maxBytes);
                String actual = VcsHash.hashObject(VcsObject.BLOB, data);
                if(!actual.equals(expectedOid)){
                    throw new VcsException("raw 内容与同步索引不一致: " + path
                        + "（期望 " + expectedOid + "，实际 " + actual + "）");
                }
                return data;
            }catch(VcsException e){
                last = e;
                String m = e.getMessage() == null ? "" : e.getMessage();
                if(m.startsWith("HTTP 404") || m.contains("大小上限") || m.contains("大小超")) throw e;
            }catch(IOException e){
                last = e;
            }
            if(attempt < RAW_ATTEMPTS){
                try{
                    Thread.sleep(250L * attempt);
                }catch(InterruptedException ie){
                    Thread.currentThread().interrupt();
                    throw new VcsException("raw 下载被中断", ie);
                }
            }
        }
        throw new VcsException("raw 下载失败: " + (last == null ? "未知错误" : last.getMessage()), last);
    }

    private static byte[] fetchIndexWithRetry(String indexUrl, long maxBytes, AtomicLong downloaded) throws IOException{
        Throwable last = null;
        int maxIndex = (int)Math.min(MAX_INDEX_BYTES, maxBytes);
        for(int attempt = 1; attempt <= INDEX_ATTEMPTS; attempt++){
            try{
                String url = indexUrl + (indexUrl.indexOf('?') >= 0 ? "&" : "?") + "t=" + System.nanoTime() + "-" + attempt;
                return getBytes(url, maxIndex, downloaded, maxBytes);
            }catch(VcsException e){
                throw e;
            }catch(IOException e){
                last = e;
            }
            if(attempt < INDEX_ATTEMPTS){
                try{
                    Thread.sleep(250L);
                }catch(InterruptedException ie){
                    Thread.currentThread().interrupt();
                    throw new VcsException("同步索引下载被中断", ie);
                }
            }
        }
        throw new VcsException("同步索引下载失败: " + (last == null ? "未知错误" : last.getMessage()), last);
    }

    private static byte[] getBytes(String url, int maxBytes, AtomicLong downloaded,
                                   long totalLimit) throws IOException{
        URL u = new URL(url);
        if(!"https".equalsIgnoreCase(u.getProtocol()) && !("http".equalsIgnoreCase(u.getProtocol()) && isLoopback(u.getHost()))){
            throw new VcsException("只允许 https 请求");
        }
        HttpURLConnection c = (HttpURLConnection)u.openConnection();
        c.setRequestMethod("GET");
        c.setConnectTimeout(CONNECT_TIMEOUT_MS);
        c.setReadTimeout(READ_TIMEOUT_MS);
        c.setUseCaches(false);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "TriVCS/1.2");
        c.setRequestProperty("Accept", "*/*");
        c.setRequestProperty("Accept-Encoding", "identity");
        c.setRequestProperty("Cache-Control", "no-cache");
        c.setRequestProperty("Pragma", "no-cache");
        try{
            int code = c.getResponseCode();
            if(code != 200){
                closeQuietly(c.getErrorStream());
                String hint = code == 404 ? "（资源不存在）" : "";
                throw new VcsException("HTTP " + code + hint + ": " + url);
            }
            InputStream in = c.getInputStream();
            byte[] data;
            try{
                data = readLimited(in, maxBytes);
            }finally{
                closeQuietly(in);
            }
            long total = downloaded.addAndGet(data.length);
            if(total > totalLimit){
                throw new VcsException("本次拉取达到大小上限 " + totalLimit + " 字节");
            }
            return data;
        }finally{
            c.disconnect();
        }
    }

    private static boolean isLoopback(String host){
        return "127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host) || "[::1]".equals(host);
    }

    private static byte[] readLimited(InputStream in, int maxBytes) throws IOException{
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while((n = in.read(buf)) >= 0){
            if(n == 0) continue;
            if(out.size() + n > maxBytes) throw new VcsException("响应超过大小上限 " + maxBytes + " 字节");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static String encodePath(String path){
        StringBuilder sb = new StringBuilder();
        int start = 0;
        for(int i = 0; i <= path.length(); i++){
            if(i == path.length() || path.charAt(i) == '/'){
                if(i > start){
                    if(sb.length() > 0) sb.append('/');
                    sb.append(encodeSegment(path.substring(start, i)));
                }
                start = i + 1;
            }
        }
        return sb.toString();
    }

    private static String encodeSegment(String s){
        StringBuilder sb = new StringBuilder();
        byte[] bytes = VcsUtil.utf8(s);
        for(int i = 0; i < bytes.length; i++){
            int b = bytes[i] & 0xff;
            boolean unreserved = (b >= 'a' && b <= 'z') || (b >= 'A' && b <= 'Z') || (b >= '0' && b <= '9')
                || b == '-' || b == '.' || b == '_' || b == '~';
            if(unreserved){
                sb.append((char)b);
            }else{
                sb.append('%');
                String hex = "0123456789ABCDEF";
                sb.append(hex.charAt(b >>> 4)).append(hex.charAt(b & 0x0f));
            }
        }
        return sb.toString();
    }

    private static String shortOid(String oid){
        return oid.length() > 8 ? oid.substring(0, 8) : oid;
    }

    private static void closeQuietly(InputStream in){
        if(in != null){
            try{ in.close(); }catch(IOException ignored){}
        }
    }
}