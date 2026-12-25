package triangle.black.TriTerm.vcs;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import triangle.black.TriTerm.vcs.access.VcsPolicy;
import triangle.black.TriTerm.vcs.access.VcsPrincipal;
import triangle.black.TriTerm.vcs.core.ObjectStore;
import triangle.black.TriTerm.vcs.core.RepoStore;
import triangle.black.TriTerm.vcs.core.SnapshotIndex;
import triangle.black.TriTerm.vcs.core.VcsUtil;

/** 内置 TriVCS 后端：纯 Java 只读 pack 协议 + raw 增量实现，全平台可用。 */
public final class TriVcsBackend implements VcsBackend{

    public static final String VERSION = "TriVCS 1.2";

    @Override
    public String id(){
        return VcsBackends.BACKEND_TRI;
    }

    @Override
    public String displayName(){
        return "TriVCS（内置，全平台）";
    }

    @Override
    public boolean isAvailable(){
        return true;
    }

    @Override
    public String unavailableReason(){
        return "";
    }

    @Override
    public String version(){
        return VERSION;
    }

    @Override
    public String location(){
        return VcsBackends.dataDir().getAbsolutePath();
    }

    @Override
    public VcsEngine.PullResult pull(VcsPrincipal actor, VcsRemote remote, long maxPackBytes, VcsEngine.Progress progress){
        VcsPolicy.requirePull(actor, remote.repoName, remote.url, remote.branch);
        return VcsEngine.pull(VcsBackends.dataDir(), remote.repoName, remote.url, remote.branch,
            remote.snapshotPrefix, maxPackBytes, progress);
    }

    @Override
    public List<String> list(VcsPrincipal actor, String repoName, String prefix){
        VcsPolicy.requireRead(actor, repoName);
        String cleanPrefix = prefix == null ? "" : prefix;
        if(!cleanPrefix.isEmpty() && !VcsUtil.validTreePath(cleanPrefix)){
            throw new VcsException("非法路径前缀: " + prefix);
        }
        try{
            File dataDir = VcsBackends.dataDir();
            File repoDir = RepoStore.repoDir(dataDir, repoName);
            if(!RepoStore.isRepoInitialized(repoDir)) return new ArrayList<>();
            String head = RepoStore.headOid(repoDir);
            if(head == null) return new ArrayList<>();
            ObjectStore store = new ObjectStore(repoDir);
            List<ObjectStore.SnapshotFile> files = readSnapshot(repoDir, head);
            if(files != null){
                List<String> out = new ArrayList<>();
                for(ObjectStore.SnapshotFile f : files){
                    if(cleanPrefix.isEmpty() || f.path.equals(cleanPrefix) || f.path.startsWith(cleanPrefix + "/")){
                        out.add(f.path);
                    }
                }
                return out;
            }
            files = store.listTree(head, cleanPrefix);
            List<String> out = new ArrayList<>(files.size());
            for(ObjectStore.SnapshotFile f : files) out.add(f.path);
            return out;
        }catch(IOException e){
            throw new VcsException("读取本地仓库失败: " + message(e), e);
        }
    }

    @Override
    public byte[] readBytes(VcsPrincipal actor, String repoName, String path){
        VcsPolicy.requireRead(actor, repoName);
        if(!VcsUtil.validTreePath(path)) throw new VcsException("非法路径: " + path);
        try{
            File dataDir = VcsBackends.dataDir();
            File repoDir = RepoStore.repoDir(dataDir, repoName);
            if(!RepoStore.isRepoInitialized(repoDir)) return null;
            String head = RepoStore.headOid(repoDir);
            if(head == null) return null;
            ObjectStore store = new ObjectStore(repoDir);
            List<ObjectStore.SnapshotFile> snap = readSnapshot(repoDir, head);
            if(snap != null){
                for(ObjectStore.SnapshotFile f : snap){
                    if(f.path.equals(path)) return store.readBlob(f.oid).data;
                }
                return null;
            }
            List<ObjectStore.SnapshotFile> files = store.listTree(head, path);
            for(ObjectStore.SnapshotFile f : files){
                if(f.path.equals(path)){
                    return store.readBlob(f.oid).data;
                }
            }
            return null;
        }catch(IOException e){
            throw new VcsException("读取本地仓库失败: " + message(e), e);
        }
    }

    @Override
    public String headOid(VcsPrincipal actor, String repoName){
        VcsPolicy.requireRead(actor, repoName);
        try{
            File repoDir = RepoStore.repoDir(VcsBackends.dataDir(), repoName);
            if(!RepoStore.isRepoInitialized(repoDir)) return null;
            return RepoStore.headOid(repoDir);
        }catch(IOException e){
            return null;
        }
    }

    /** raw 索引路径写入的快照索引（与当前 HEAD 或 tri-state 的索引修订匹配才使用；否则回退遍历版本库对象）。 */
    private static List<ObjectStore.SnapshotFile> readSnapshot(File repoDir, String head){
        try{
            String ref = RepoStore.headTarget(repoDir);
            if(ref == null || !ref.startsWith("refs/heads/")) return null;
            String branch = ref.substring("refs/heads/".length());
            List<ObjectStore.SnapshotFile> snap = SnapshotIndex.read(repoDir, branch, head);
            if(snap != null) return snap;
            // 系统 git 托管的仓库里 TriVCS 不改写 git 引用，索引修订记录在 tri-state.lastHead
            RepoStore.State st = RepoStore.loadState(repoDir);
            if(st.lastHead != null && !st.lastHead.equals(head)){
                return SnapshotIndex.read(repoDir, branch, st.lastHead);
            }
            return null;
        }catch(Throwable t){
            return null;
        }
    }

    private static String message(Throwable t){
        String m = t.getMessage();
        return m == null || m.isEmpty() ? t.getClass().getSimpleName() : m;
    }
}