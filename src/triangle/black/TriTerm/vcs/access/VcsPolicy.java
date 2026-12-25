package triangle.black.TriTerm.vcs.access;

import triangle.black.TriTerm.vcs.VcsException;
import triangle.black.TriTerm.vcs.core.RepoStore;
import triangle.black.TriTerm.vcs.core.VcsUtil;

/**
 * TriVCS 权限策略，统一放在 VCS API 入口校验：
 *
 * <ul>
 *   <li>终端里的 {@code vcs ...}：root 与普通用户可用，服务账号不可交互。</li>
 *   <li>读取 Tmail 快照：root、普通用户与 {@code trivcs} 可读（其他仓库不对服务账号开放）。</li>
 *   <li>手动 {@code git pull}：仅 root。</li>
 *   <li>Tmail 自动同步：仅 {@code trivcs}，且只允许仓库 tmail、白名单远端与 main 分支。</li>
 * </ul>
 */
public final class VcsPolicy{

    /** Tmail 远端仓库白名单。 */
    public static final String TMAIL_REMOTE = "https://github.com/October-maker/Tri-mod.git";
    public static final String TMAIL_BRANCH = "main";
    public static final String TMAIL_PREFIX = "tmail";

    private VcsPolicy(){
    }

    private static VcsException denied(String detail){
        return new VcsException("Permission denied" + (detail == null || detail.isEmpty() ? "" : "（" + detail + "）"));
    }

    /** 交互式 vcs 命令：仅终端会话可用。 */
    public static void requireConsole(VcsPrincipal principal){
        if(principal == null || !principal.isSession() || principal.isService()){
            throw denied("服务账号不可交互");
        }
    }

    /** 读取某个仓库的快照。 */
    public static void requireRead(VcsPrincipal principal, String repoName){
        if(principal == null) throw denied("需要 root");
        if(principal.isRoot()) return;
        if(principal.isSession()) return;
        if(principal.isService(VcsPrincipal.SERVICE_TRIVCS) && RepoStore.REPO_TMAIL.equals(repoName)) return;
        throw denied("服务账号只能读取 Tmail 仓库");
    }

    /** 手动拉取（git pull）：仅 root 会话。 */
    public static void requireManualPull(VcsPrincipal principal, String repoName){
        if(principal == null || !principal.isRoot() || !principal.isSession()){
            throw denied("需要 root");
        }
        if(!VcsUtil.validRepoName(repoName)) throw new VcsException("非法仓库名: " + repoName);
    }

    /** Tmail 自动同步：只能以 trivcs 身份拉取白名单仓库。 */
    public static void requireServicePull(VcsPrincipal principal, String repoName, String remoteUrl, String branch){
        if(principal == null || !principal.isService(VcsPrincipal.SERVICE_TRIVCS)){
            throw denied("需要服务账号 trivcs");
        }
        if(!RepoStore.REPO_TMAIL.equals(repoName)
            || !TMAIL_REMOTE.equals(remoteUrl)
            || !TMAIL_BRANCH.equals(branch)){
            throw denied("trivcs 只允许同步 Tmail 仓库白名单远端");
        }
    }

    /** 拉取入口统一校验：服务账号走服务策略，终端会话走 root 手动策略。 */
    public static void requirePull(VcsPrincipal principal, String repoName, String remoteUrl, String branch){
        if(principal == null) throw denied("需要 root");
        if(principal.isService()){
            requireServicePull(principal, repoName, remoteUrl, branch);
        }else{
            requireManualPull(principal, repoName);
        }
    }
}