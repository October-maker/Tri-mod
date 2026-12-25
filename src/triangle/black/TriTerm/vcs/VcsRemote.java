package triangle.black.TriTerm.vcs;

import triangle.black.TriTerm.vcs.access.VcsPolicy;
import triangle.black.TriTerm.vcs.core.RepoStore;

/** 一个受管仓库的远端描述：仓库名、https 地址、分支与快照目录前缀。 */
public final class VcsRemote{

    public final String repoName;
    public final String url;
    public final String branch;
    public final String snapshotPrefix;

    public VcsRemote(String repoName, String url, String branch, String snapshotPrefix){
        this.repoName = repoName;
        this.url = url;
        this.branch = branch;
        this.snapshotPrefix = snapshotPrefix;
    }

    /** Tmail 模组资讯仓库（远端只读）。 */
    public static VcsRemote tmail(){
        return new VcsRemote(RepoStore.REPO_TMAIL, VcsPolicy.TMAIL_REMOTE, VcsPolicy.TMAIL_BRANCH, VcsPolicy.TMAIL_PREFIX);
    }
}