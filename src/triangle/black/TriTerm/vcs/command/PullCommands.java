package triangle.black.TriTerm.vcs.command;

import arc.struct.Seq;
import triangle.black.TriTerm.TriTerm;
import triangle.black.TriTerm.TriTermDispatch;
import triangle.black.TriTerm.TriTermSession;
import triangle.black.TriTerm.vcs.VcsBackend;
import triangle.black.TriTerm.vcs.VcsBackends;
import triangle.black.TriTerm.vcs.VcsEngine;
import triangle.black.TriTerm.vcs.VcsException;
import triangle.black.TriTerm.vcs.VcsRemote;
import triangle.black.TriTerm.vcs.access.VcsPolicy;
import triangle.black.TriTerm.vcs.access.VcsPrincipal;
import triangle.black.TriTerm.vcs.core.RepoStore;

/**
 * 终端命令 {@code git}：本阶段只实现 {@code git pull [tmail]}（仅 root、后台线程执行、
 * 完成后通过 {@link TriTerm#appendAsync(String)} 回显）。其他子命令提示「暂未实现（用到再做）」。
 */
public final class PullCommands{

    private PullCommands(){
    }

    public static void register(){
        TriTermDispatch.register("git", PullCommands::run);
    }

    private static int run(TriTermSession session, Seq<String> args, String stdin, StringBuilder out){
        String sub = args.size == 0 ? "help" : args.first();
        if("help".equals(sub) || "--help".equals(sub) || "-h".equals(sub)){
            return help(out);
        }
        if("pull".equals(sub)){
            return pull(session, args, out);
        }
        if(isKnownUnimplemented(sub)){
            out.append("git ").append(sub).append(": 暂未实现（用到再做）\n");
            return 1;
        }
        out.append("git: 未知子命令 '").append(sub).append("'（git help 查看已支持命令）\n");
        return 2;
    }

    private static int help(StringBuilder out){
        out.append("用法: git <子命令> [参数]\n");
        out.append("已实现:\n");
        out.append("  git pull [tmail]   拉取并更新 Tmail 仓库（仅 root；后台执行，完成后回显）\n");
        out.append("尚未实现（用到再做）: clone fetch commit push status log branch checkout init add remote merge diff 等\n");
        out.append("后端: 当前 ").append(VcsBackends.backendId()).append("（用 vcs use tri|system 切换，vcs status 查看状态）\n");
        out.append("说明: 不允许自动回退；后端不可用时请手动执行 vcs use tri。\n");
        return 0;
    }

    private static int pull(TriTermSession session, Seq<String> args, StringBuilder out){
        String repoName = args.size >= 2 ? args.get(1) : RepoStore.REPO_TMAIL;
        if(args.size > 2){
            out.append("git pull: 参数过多（用法: git pull [tmail]）\n");
            return 2;
        }
        if(!RepoStore.REPO_TMAIL.equals(repoName)){
            out.append("git pull: 当前只支持仓库 tmail（请求的是 ").append(repoName).append("）\n");
            return 1;
        }
        VcsPrincipal principal = VcsPrincipal.ofSession(session);
        try{
            VcsPolicy.requireManualPull(principal, repoName);
        }catch(VcsException e){
            out.append("git pull: ").append(e.getMessage()).append('\n');
            return 1;
        }
        final VcsPrincipal actor = principal;
        final String backendId = VcsBackends.backendId();
        final long maxBytes = VcsBackends.maxPackBytes();
        final String repo = repoName;
        out.append("开始后台拉取 ").append(repo).append("（后端: ").append(backendId).append("）...\n");
        Thread thread = new Thread(new Runnable(){
            @Override
            public void run(){
                String text = doPull(actor, backendId, maxBytes, repo);
                TriTerm.appendAsync("\n" + text);
            }
        }, "TriVCS-Pull");
        thread.setDaemon(true);
        thread.start();
        return 0;
    }

    private static String doPull(VcsPrincipal actor, String backendId, long maxBytes, String repoName){
        try{
            VcsBackend backend = VcsBackends.byId(backendId);
            if(!backend.isAvailable()){
                String reason = backend.unavailableReason();
                return "git pull " + repoName + " 失败: 后端 " + backendId + " 不可用"
                    + (reason == null || reason.isEmpty() ? "" : "：" + reason)
                    + (VcsBackends.BACKEND_SYSTEM.equals(backendId) ? "；可执行 vcs use tri 切回内置后端" : "") + "\n";
            }
            VcsEngine.PullResult r = backend.pull(actor, VcsRemote.tmail(), maxBytes, null);
            StringBuilder sb = new StringBuilder();
            sb.append("git pull ").append(repoName).append(" 完成（").append(backend.id()).append("）: ").append(r.message);
            if(r.updated && r.head != null){
                sb.append("  ").append(shortOid(r.previousHead)).append(" -> ").append(shortOid(r.head));
            }
            sb.append("\n  文件: ").append(r.fileCount)
                .append("，下载: ").append(r.downloadedBytes).append(" 字节")
                .append(r.fallbackFull ? "（全量兜底）" : r.blobFilterUsed ? "（blob:none 过滤）" : "");
            sb.append('\n');
            return sb.toString();
        }catch(Throwable t){
            String msg = t.getMessage() == null || t.getMessage().isEmpty() ? t.getClass().getSimpleName() : t.getMessage();
            String hint = VcsBackends.BACKEND_SYSTEM.equals(backendId) ? "；可执行 vcs use tri 切回内置后端" : "";
            return "git pull " + repoName + " 失败: " + msg + hint + "\n";
        }
    }

    private static String shortOid(String oid){
        if(oid == null || oid.isEmpty()) return "(无)";
        return oid.length() > 10 ? oid.substring(0, 10) : oid;
    }

    private static boolean isKnownUnimplemented(String sub){
        return "clone".equals(sub) || "fetch".equals(sub) || "commit".equals(sub) || "push".equals(sub)
            || "status".equals(sub) || "log".equals(sub) || "diff".equals(sub) || "show".equals(sub)
            || "branch".equals(sub) || "checkout".equals(sub) || "switch".equals(sub) || "init".equals(sub)
            || "add".equals(sub) || "rm".equals(sub) || "mv".equals(sub) || "remote".equals(sub)
            || "merge".equals(sub) || "rebase".equals(sub) || "reset".equals(sub) || "revert".equals(sub)
            || "tag".equals(sub) || "config".equals(sub) || "stash".equals(sub) || "restore".equals(sub)
            || "clean".equals(sub) || "gc".equals(sub) || "fsck".equals(sub) || "blame".equals(sub)
            || "apply".equals(sub) || "cherry-pick".equals(sub) || "shortlog".equals(sub) || "ls-files".equals(sub);
    }
}