package triangle.black.TriTerm.vcs;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import triangle.black.TriTerm.vcs.core.VcsHash;
import triangle.black.TriTerm.vcs.core.VcsObject;
import triangle.black.TriTerm.vcs.core.ObjectStore;
import triangle.black.TriTerm.vcs.core.RepoLock;
import triangle.black.TriTerm.vcs.core.RepoStore;
import triangle.black.TriTerm.vcs.core.VcsUtil;
import triangle.black.TriTerm.vcs.net.SmartHttp;

/**
 * TriVCS 的拉取引擎：只读远端，把指定分支 tip 提交及其 snapPrefix 目录下的全部文件
 * 同步到本地 bare 仓库。
 *
 * <p>主路径（GitHub 远端）：通过仓库内同步索引（{@code <prefix>/.trivcs-index.json}）取文件清单与修订号，
 * 与本地对象库比对后只对缺失/新增/变更文件用 raw.githubusercontent.com 下载并校验 blob SHA-1，
 * 写成松散对象并记录快照索引（{@link triangle.black.TriTerm.vcs.core.SnapshotIndex}）。
 * 索引缺失或任一步失败则回退只读 pack 协议 v2：ls-refs → blob:none 拿 commit+tree → 按 oid 补拉 blob，
 * 再失败则回退「无过滤、deepen 1」全量拉取保底。pull = fetch + 把分支引用指到远端 tip（不做 merge）。
 */
public final class VcsEngine{

    /** 单次拉取的默认总下载上限：64 MB。 */
    public static final long DEFAULT_MAX_PACK_BYTES = 64L * 1024 * 1024;
    /** 每次 fetch 请求最多携带的 blob want 数。 */
    private static final int BLOB_BATCH = 128;

    public interface Progress{
        void message(String line);
    }

    public static final class PullResult{
        public String branch;
        public String previousHead;
        public String head;
        public boolean updated;
        public boolean rawDeltaUsed;
        public boolean blobFilterUsed;
        public boolean fallbackFull;
        public long downloadedBytes;
        public int fileCount;
        public String message = "";
    }

    private VcsEngine(){
    }

    /**
     * 拉取远端仓库到 {@code <dataDir>/repos/<repoName>}。
     * 仓库尚未初始化时在锁内自动建立 bare 布局（不单独暴露 clone 命令）。
     */
    public static PullResult pull(File dataDir, String repoName, String remoteUrl, String branch,
                                  String snapshotPrefix, long maxPackBytes, Progress progress){
        if(!VcsUtil.validRepoName(repoName)) throw new VcsException("非法仓库名: " + repoName);
        if(!VcsUtil.validBranch(branch)) throw new VcsException("非法分支名: " + branch);
        if(!VcsUtil.validHttpsRemote(remoteUrl)) throw new VcsException("只支持 https 远端地址: " + remoteUrl);
        if(snapshotPrefix != null && !snapshotPrefix.isEmpty() && !VcsUtil.validTreePath(snapshotPrefix)){
            throw new VcsException("非法路径前缀: " + snapshotPrefix);
        }
        if(maxPackBytes <= 0) maxPackBytes = DEFAULT_MAX_PACK_BYTES;
        File repoDir = RepoStore.repoDir(dataDir, repoName);
        File lockFile = new File(RepoStore.locksDir(dataDir), repoName + ".lock");
        RepoLock lock;
        try{
            lock = RepoLock.tryAcquire(lockFile);
        }catch(IOException e){
            throw new VcsException("无法获取仓库锁: " + e.getMessage(), e);
        }
        if(lock == null) throw new VcsException("仓库 " + repoName + " 已有拉取在进行中");
        try{
            return doPull(dataDir, repoDir, repoName, remoteUrl, branch, snapshotPrefix, maxPackBytes, progress);
        }finally{
            lock.release();
        }
    }

    private static void progress(Progress p, String line){
        if(p != null) p.message(line);
    }

    private static final class Session{
        final File dataDir;
        final File repoDir;
        final File tmpDir;
        final SmartHttp http;
        final ObjectStore store;
        final String branch;
        final String snapshotPrefix;
        final long maxPackBytes;
        final Progress progress;
        long downloaded;
        int packSeq;
        boolean blobFilterUsed;
        boolean fallbackFull;

        Session(File dataDir, File repoDir, SmartHttp http, ObjectStore store, String branch,
                String snapshotPrefix, long maxPackBytes, Progress progress){
            this.dataDir = dataDir;
            this.repoDir = repoDir;
            this.tmpDir = RepoStore.tmpDir(dataDir);
            this.http = http;
            this.store = store;
            this.branch = branch;
            this.snapshotPrefix = snapshotPrefix == null ? "" : snapshotPrefix;
            this.maxPackBytes = maxPackBytes;
            this.progress = progress;
        }

        SmartHttp.FetchResult fetchPack(List<String> wants, List<String> haves, List<String> shallow,
                                        boolean deepen1, String filter) throws IOException{
            long remaining = maxPackBytes - downloaded;
            if(remaining < 64){
                throw new VcsException("本次拉取已达到大小上限 " + maxPackBytes + " 字节");
            }
            RepoStore.mkdirs(tmpDir);
            packSeq++;
            File staged = new File(tmpDir, "fetch-" + packSeq + "-" + System.nanoTime() + ".pack");
            File stagedIdx = new File(tmpDir, staged.getName() + ".idx");
            try{
                SmartHttp.FetchResult fr = http.fetch(wants, haves, shallow, deepen1, filter, staged, remaining);
                downloaded += fr.packBytes;
                store.installPack(staged);
                return fr;
            }finally{
                if(staged.exists()) staged.delete();
                if(stagedIdx.exists()) stagedIdx.delete();
            }
        }

        /** 从当前仓库的 remoteHead 遍历快照前缀，返回缺失 blob 的 oid 列表。 */
        List<String> missingBlobs(String head) throws IOException{
            List<ObjectStore.SnapshotFile> files = store.listTree(head, snapshotPrefix);
            List<String> missing = new ArrayList<>();
            for(ObjectStore.SnapshotFile f : files){
                if(!store.has(f.oid)) missing.add(f.oid);
            }
            return missing;
        }

        List<ObjectStore.SnapshotFile> snapshotFiles(String head) throws IOException{
            return store.listTree(head, snapshotPrefix);
        }

        void fetchMissingBlobs(List<String> missing) throws IOException{
            if(missing.isEmpty()) return;
            List<String> unique = new ArrayList<>();
            java.util.HashSet<String> seen = new java.util.HashSet<>();
            for(String oid : missing){
                if(seen.add(oid)) unique.add(oid);
            }
            progress(progress, "按对象 id 补拉 " + unique.size() + " 个 blob（不过滤大小/类型）");
            for(int i = 0; i < unique.size(); i += BLOB_BATCH){
                List<String> batch = unique.subList(i, Math.min(unique.size(), i + BLOB_BATCH));
                // 不带 have/shallow/deepen，也不带 filter：服务端只发这些 blob 本身，避免被当作已拥有而跳过
                fetchPack(new ArrayList<>(batch), Collections.<String>emptyList(), Collections.<String>emptyList(), false, null);
            }
        }

        void fullFetch(String head, boolean canShallow) throws IOException{
            progress(progress, "回退为不过滤的全量拉取（deepen 1）");
            // 不带 have：请求该 tip 在深度 1 内的完整对象闭包，保证内容齐全
            fetchPack(Collections.singletonList(head), Collections.<String>emptyList(), Collections.<String>emptyList(),
                canShallow, null);
            fallbackFull = true;
        }

        /** 校验快照前缀下所有 blob 都已存在；缺失则抛错。 */
        void verifySnapshot(String head) throws IOException{
            List<String> missing = missingBlobs(head);
            if(!missing.isEmpty()){
                throw new VcsException("拉取后仍缺少 " + missing.size() + " 个对象");
            }
        }
    }

    private static PullResult doPull(File dataDir, File repoDir, String repoName, String remoteUrl, String branch,
                                     String snapshotPrefix, long maxPackBytes, Progress progress){
        RepoStore.State state = null;
        boolean needInit = !RepoStore.isRepoInitialized(repoDir);
        try{
            if(needInit){
                RepoStore.initRepo(dataDir, repoDir, branch);
                progress(progress, "仓库 " + repoName + " 不存在，初始化 bare 仓库");
            }
            state = RepoStore.loadState(repoDir);
            String oldHead = RepoStore.headOid(repoDir);
            List<String> oldShallow = RepoStore.readShallow(repoDir);
            ObjectStore store = new ObjectStore(repoDir);
            boolean systemManagedRepo = isSystemManagedRepo(repoDir);
            // 系统 git 托管仓库里 TriVCS 不改写 git 引用，raw 索引修订号保存在 tri-state.lastHead
            String rawOldHead = oldHead;
            if(systemManagedRepo && state.lastHead != null && !state.lastHead.equals(oldHead)){
                rawOldHead = state.lastHead;
            }

            PullResult result = null;
            if(RawDeltaPull.supports(remoteUrl)){
                try{
                    RawDeltaPull.Result raw = RawDeltaPull.pull(dataDir, repoDir, remoteUrl, branch,
                        snapshotPrefix, maxPackBytes, rawOldHead, store, progress);
                    result = new PullResult();
                    result.branch = branch;
                    result.previousHead = oldHead;
                    result.head = raw.head;
                    result.updated = raw.updated;
                    result.rawDeltaUsed = true;
                    result.downloadedBytes = raw.downloadedBytes;
                    result.fileCount = raw.fileCount;
                    result.message = raw.message;
                }catch(Throwable rawError){
                    progress(progress, "raw 索引路径失败（" + trimMessage(rawError) + "），回退 pack 协议拉取");
                }
            }
            if(result == null){
                result = protocolPull(dataDir, repoDir, remoteUrl, branch, snapshotPrefix, maxPackBytes,
                    progress, store, oldHead, oldShallow);
            }

            // 全部成功后移动分支引用与 shallow 边界。
            // 系统 git 托管的仓库（存在 config）里 raw 索引快照的 head 是索引内容哈希而非提交号，
            // 不能写进 git 的 refs/HEAD/shallow；该快照由 tri-state.lastHead + snapshots/*.tsv 读取。
            boolean systemManaged = systemManagedRepo;
            if(!(result.rawDeltaUsed && systemManaged)){
                String branchRef = "refs/heads/" + branch;
                RepoStore.writeRef(dataDir, repoDir, branchRef, result.head);
                RepoStore.writeHeadBranch(dataDir, repoDir, branchRef);
                RepoStore.writeShallow(dataDir, repoDir, Collections.singletonList(result.head));
            }

            state.lastPullMillis = System.currentTimeMillis();
            state.lastHead = result.head;
            state.lastResult = result.message + "（" + result.fileCount + " 个文件，"
                + result.downloadedBytes + " 字节"
                + (result.rawDeltaUsed ? "，raw 索引增量" : result.fallbackFull ? "，全量兜底" : result.blobFilterUsed ? "，blob:none 过滤" : "") + "）";
            state.lastError = "";
            RepoStore.saveState(dataDir, repoDir, state);
            return result;
        }catch(VcsException e){
            recordFailure(dataDir, repoDir, state, needInit, e.getMessage());
            throw e;
        }catch(IOException e){
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            recordFailure(dataDir, repoDir, state, needInit, msg);
            throw new VcsException("拉取失败: " + msg, e);
        }
    }

    /** 回退路径：只读 smart HTTP pack 协议 v2（blob:none 过滤 + 按 oid 补拉 blob + 无过滤全量兜底）。 */
    private static PullResult protocolPull(File dataDir, File repoDir, String remoteUrl, String branch,
                                              String snapshotPrefix, long maxPackBytes, Progress progress,
                                              ObjectStore store, String oldHead, List<String> oldShallow) throws IOException{
        SmartHttp http = new SmartHttp(remoteUrl);
        SmartHttp.Capabilities caps = http.capabilities();
        if(!caps.version2) throw new VcsException("远端不支持 pack protocol v2");
        if(!caps.hasFetch || !caps.hasLsRefs) throw new VcsException("远端缺少 fetch/ls-refs 能力");

        String branchRef = "refs/heads/" + branch;
        SmartHttp.RefInfo refs = http.lsRefs(Arrays.asList(branchRef, "HEAD"));
        String remoteHead = refs.refs.get(branchRef);
        if(remoteHead == null) throw new VcsException("远端没有分支 " + branch);

        Session session = new Session(dataDir, repoDir, http, store, branch, snapshotPrefix, maxPackBytes, progress);
        PullResult result = new PullResult();
        result.branch = branch;
        result.previousHead = oldHead;
        result.head = remoteHead;
        result.updated = oldHead == null || !oldHead.equals(remoteHead);

        boolean needFetch = true;
        if(!result.updated){
            // 本地已有该 tip：只要快照 blob 齐全就不必联网传对象
            try{
                List<String> missing = session.missingBlobs(remoteHead);
                if(missing.isEmpty()){
                    needFetch = false;
                    result.fileCount = session.snapshotFiles(remoteHead).size();
                    result.message = "已是最新";
                }else{
                    progress(progress, "本地快照不完整，尝试补拉 " + missing.size() + " 个对象");
                    try{
                        session.fetchMissingBlobs(missing);
                        session.verifySnapshot(remoteHead);
                        result.fileCount = session.snapshotFiles(remoteHead).size();
                        result.blobFilterUsed = true;
                        result.message = "修复缺失对象";
                        needFetch = false;
                    }catch(VcsException | IOException repairError){
                        progress(progress, "补拉失败（" + trimMessage(repairError) + "），改用全量拉取");
                    }
                }
            }catch(VcsException | IOException localError){
                progress(progress, "本地对象校验失败（" + trimMessage(localError) + "），重新拉取");
            }
        }
        if(needFetch){
            boolean canShallow = caps.shallow;
            boolean canFilter = caps.filter && caps.shallow;
            if(result.updated){
                // 拿新 tip 的元数据（commit+tree）：只有本地确实有旧提交对象时才带 have/shallow，
                // 避免 raw 增量路径只存了 blob+快照索引时服务端按「已有旧对象」发 delta。
                boolean haveOldCommit = oldHead != null && hasCommit(store, oldHead);
                List<String> haves = haveOldCommit ? Collections.singletonList(oldHead) : Collections.<String>emptyList();
                List<String> shallowArg = haveOldCommit ? oldShallow : Collections.<String>emptyList();
                if(canFilter){
                    try{
                        session.blobFilterUsed = true;
                        List<String> wants = Collections.singletonList(remoteHead);
                        session.fetchPack(wants, haves, shallowArg, true, "blob:none");
                        List<String> missing = session.missingBlobs(remoteHead);
                        if(!missing.isEmpty()){
                            session.fetchMissingBlobs(missing);
                        }
                        session.verifySnapshot(remoteHead);
                        result.blobFilterUsed = true;
                        result.fallbackFull = false;
                    }catch(VcsException | IOException filteredError){
                        progress(progress, "filter blob:none 路径失败（" + trimMessage(filteredError) + "）");
                        session.blobFilterUsed = false;
                        session.fullFetch(remoteHead, true);
                        session.verifySnapshot(remoteHead);
                        result.blobFilterUsed = false;
                        result.fallbackFull = true;
                    }
                }else{
                    session.fullFetch(remoteHead, canShallow);
                    session.verifySnapshot(remoteHead);
                    result.blobFilterUsed = false;
                    result.fallbackFull = true;
                }
            }else{
                // 本地已指向该 tip 但快照不完整：直接按需要补拉 blob；失败则全量拉取
                try{
                    List<String> missing = session.missingBlobs(remoteHead);
                    session.fetchMissingBlobs(missing);
                    session.verifySnapshot(remoteHead);
                    result.blobFilterUsed = true;
                }catch(VcsException | IOException error){
                    progress(progress, "补拉失败（" + trimMessage(error) + "），改用全量拉取");
                    session.fullFetch(remoteHead, canShallow);
                    session.verifySnapshot(remoteHead);
                    result.fallbackFull = true;
                    result.blobFilterUsed = false;
                }
            }
            try{
                result.fileCount = session.snapshotFiles(remoteHead).size();
            }catch(IOException e){
                result.fileCount = 0;
            }
        }
        result.downloadedBytes = session.downloaded;
        if(result.updated && result.message.isEmpty()) result.message = "已更新";
        return result;
    }

    private static boolean isSystemManagedRepo(File repoDir){
        return repoDir != null && repoDir.isDirectory()
            && new File(repoDir, "config").isFile() && new File(repoDir, "objects").isDirectory();
    }

    private static boolean hasCommit(ObjectStore store, String oid){
        try{
            VcsObject obj = store.read(oid);
            return obj != null && obj.type == VcsObject.COMMIT;
        }catch(Throwable t){
            return false;
        }
    }

    private static void recordFailure(File dataDir, File repoDir, RepoStore.State state, boolean needInit, String error){
        if(state == null) state = RepoStore.loadState(repoDir);
        state.lastError = error == null ? "未知错误" : error;
        try{
            if(needInit && !RepoStore.isRepoInitialized(repoDir)) return;
            RepoStore.saveState(dataDir, repoDir, state);
        }catch(IOException ignored){
        }
    }

    private static String trimMessage(Throwable t){
        String m = t.getMessage();
        if(m == null || m.trim().isEmpty()) return t.getClass().getSimpleName();
        m = m.replace('\n', ' ').replace('\r', ' ').trim();
        return m.length() > 160 ? m.substring(0, 160) + "..." : m;
    }

    /** 供状态展示：读取仓库最近一次拉取后的 HEAD；没有仓库返回 null。 */
    public static RepoStore.State stateOf(File dataDir, String repoName){
        if(!VcsUtil.validRepoName(repoName)) return null;
        File repoDir = RepoStore.repoDir(dataDir, repoName);
        return RepoStore.loadState(repoDir);
    }

    /** 供状态展示：规范化 oid 字符串，无效返回 null。 */
    public static String normalizeOid(String oid){
        return VcsHash.normalize(oid);
    }
}