package triangle.black.TriTerm.vcs.command;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import arc.struct.Seq;
import triangle.black.TriTerm.TriTermDispatch;
import triangle.black.TriTerm.TriTermSession;
import triangle.black.TriTerm.vcs.SystemVcsBackend;
import triangle.black.TriTerm.vcs.VcsBackend;
import triangle.black.TriTerm.vcs.VcsBackends;
import triangle.black.TriTerm.vcs.VcsException;
import triangle.black.TriTerm.vcs.access.VcsPolicy;
import triangle.black.TriTerm.vcs.access.VcsPrincipal;
import triangle.black.TriTerm.vcs.core.RepoStore;

/**
 * 终端命令 {@code vcs}：查看状态、切换后端（tri/system）、指定系统 git 路径。
 * 只修改 Core.settings，不需要 root；服务账号不可交互。
 */
public final class VcsCommands{

    private VcsCommands(){
    }

    public static void register(){
        TriTermDispatch.register("vcs", VcsCommands::run);
    }

    private static int run(TriTermSession session, Seq<String> args, String stdin, StringBuilder out){
        VcsPrincipal principal = VcsPrincipal.ofSession(session);
        try{
            VcsPolicy.requireConsole(principal);
            String sub = args.size == 0 ? "status" : args.first();
            if("status".equals(sub)) return status(out);
            if("use".equals(sub)) return use(args, out);
            if("path".equals(sub)) return path(args, out);
            if("list".equals(sub)) return list(out);
            if("test".equals(sub)) return test(out);
            if("help".equals(sub) || "--help".equals(sub) || "-h".equals(sub)) return help(out);
            out.append("vcs: 未知子命令 '").append(sub).append("'（vcs help 查看用法）\n");
            return 2;
        }catch(VcsException e){
            out.append("vcs: ").append(e.getMessage()).append('\n');
            return 1;
        }catch(Throwable t){
            out.append("vcs: 内部错误: ").append(message(t)).append('\n');
            return 1;
        }
    }

    private static int status(StringBuilder out){
        String selected = VcsBackends.backendId();
        VcsBackend tri = VcsBackends.tri();
        VcsBackend system = VcsBackends.system();
        out.append("VCS 后端: ").append(selected).append("（当前选择）\n");
        out.append(selected.equals(tri.id()) ? "  * " : "    ").append(tri.id()).append(" — ").append(tri.displayName())
            .append(": ").append(tri.isAvailable() ? "可用" : "不可用（" + tri.unavailableReason() + "）")
            .append("，").append(tri.version()).append('\n');
        out.append(selected.equals(system.id()) ? "  * " : "    ").append(system.id()).append(" — ").append(system.displayName())
            .append(": ").append(system.isAvailable() ? "可用" : "不可用（" + system.unavailableReason() + "）").append('\n');
        String setting = VcsBackends.toolPathSetting();
        out.append("  系统 git 路径设置: ").append(setting.isEmpty() ? "auto（自动探测）" : setting).append('\n');

        File dataDir = VcsBackends.dataDir();
        File repoDir = RepoStore.repoDir(dataDir, RepoStore.REPO_TMAIL);
        out.append("Tmail 仓库（").append(RepoStore.REPO_TMAIL).append("）:\n");
        out.append("  目录: ").append(repoDir.getAbsolutePath()).append('\n');
        String head = null;
        try{
            if(RepoStore.isRepoInitialized(repoDir)) head = RepoStore.headOid(repoDir);
        }catch(Exception ignored){
        }
        out.append("  HEAD: ").append(head == null ? "（未拉取）" : head).append('\n');
        RepoStore.State st = RepoStore.loadState(repoDir);
        out.append("  上次拉取: ").append(st.lastPullMillis <= 0 ? "从未" : formatTime(st.lastPullMillis)).append('\n');
        if(st.lastResult != null && !st.lastResult.isEmpty()){
            out.append("  最近结果: ").append(st.lastResult).append('\n');
        }
        if(st.lastError != null && !st.lastError.isEmpty()){
            out.append("  最近错误: ").append(st.lastError).append('\n');
        }
        out.append("  单次拉取上限: ").append(VcsBackends.maxPackMb()).append(" MB\n");
        return 0;
    }

    private static int use(Seq<String> args, StringBuilder out){
        if(args.size < 2){
            out.append("用法: vcs use <tri|system>\n");
            return 2;
        }
        String id = args.get(1).toLowerCase(Locale.ROOT);
        if(!VcsBackends.BACKEND_TRI.equals(id) && !VcsBackends.BACKEND_SYSTEM.equals(id)){
            out.append("vcs use: 未知后端 '").append(args.get(1)).append("'（可选 tri 或 system）\n");
            return 2;
        }
        if(VcsBackends.BACKEND_SYSTEM.equals(id) && !SystemVcsBackend.isSupportedPlatform()){
            out.append("vcs use: 当前平台不支持系统 git 后端（仅桌面平台可用）\n");
            return 1;
        }
        VcsBackends.setBackendId(id);
        VcsBackend backend = VcsBackends.byId(id);
        out.append("已切换 VCS 后端: ").append(backend.id()).append("（").append(backend.displayName()).append("）\n");
        if(!backend.isAvailable()){
            out.append("提示: 该后端当前不可用（").append(backend.unavailableReason()).append("）\n");
            if(VcsBackends.BACKEND_SYSTEM.equals(id)){
                out.append("      可用 vcs path <git 可执行文件绝对路径> 指定，或用 vcs use tri 切回内置后端\n");
            }
        }
        return 0;
    }

    private static int path(Seq<String> args, StringBuilder out){
        String setting = VcsBackends.toolPathSetting();
        if(args.size < 2){
            out.append("系统 git 路径设置: ").append(setting.isEmpty() ? "auto（自动探测）" : setting).append('\n');
            out.append("当前探测结果: ").append(VcsBackends.system().location().isEmpty()
                ? "未找到可用的 git" : VcsBackends.system().location()).append('\n');
            out.append("用法: vcs path <git 可执行文件绝对路径> | auto\n");
            return 0;
        }
        String value = args.get(1);
        if("auto".equalsIgnoreCase(value)){
            VcsBackends.setToolPathSetting("");
            out.append("系统 git 路径: auto（自动探测）\n");
            return 0;
        }
        if(!SystemVcsBackend.isSupportedPlatform()){
            out.append("vcs path: 当前平台不支持系统 git 后端（仅桌面平台可用）\n");
            return 1;
        }
        File f = new File(value);
        if(!f.isAbsolute()){
            out.append("vcs path: 请填写 git 可执行文件的绝对路径（或 auto）\n");
            return 2;
        }
        if(!f.isFile()){
            out.append("vcs path: 文件不存在: ").append(value).append('\n');
            return 1;
        }
        String lower = f.getName().toLowerCase(Locale.ROOT);
        if(lower.endsWith(".cmd") || lower.endsWith(".bat")){
            out.append("vcs path: 不允许使用 .cmd/.bat 脚本，请指向真正的 git 可执行文件\n");
            return 1;
        }
        VcsBackends.setToolPathSetting(f.getAbsolutePath());
        out.append("系统 git 路径已设置: ").append(f.getAbsolutePath()).append('\n');
        if(!VcsBackends.system().isAvailable()){
            out.append("提示: 该文件当前无法作为 git 使用，可执行 vcs test 检查\n");
        }
        return 0;
    }

    private static int list(StringBuilder out){
        String selected = VcsBackends.backendId();
        out.append("可用 VCS 后端:\n");
        for(VcsBackend b : new VcsBackend[]{VcsBackends.tri(), VcsBackends.system()}){
            out.append(selected.equals(b.id()) ? "  * " : "    ")
                .append(b.id()).append(" — ").append(b.displayName())
                .append(": ").append(b.isAvailable() ? "可用" : "不可用（" + b.unavailableReason() + "）");
            if(b.isAvailable()) out.append("，").append(b.version());
            out.append('\n');
        }
        return 0;
    }

    private static int test(StringBuilder out){
        VcsBackend backend = VcsBackends.selected();
        if(!backend.isAvailable()){
            out.append("vcs test: 后端 ").append(backend.id()).append(" 不可用：").append(backend.unavailableReason()).append('\n');
            if(VcsBackends.BACKEND_SYSTEM.equals(backend.id())){
                out.append("可用 vcs use tri 切回内置后端\n");
            }
            return 1;
        }
        String version = backend.version();
        out.append("vcs test: 后端 ").append(backend.id()).append(" 可用");
        if(version != null && !version.isEmpty()) out.append(" — ").append(version);
        String loc = backend.location();
        if(loc != null && !loc.isEmpty()) out.append(" — ").append(loc);
        out.append('\n');
        return 0;
    }

    private static int help(StringBuilder out){
        out.append("用法: vcs [status|use|path|list|test|help]\n");
        out.append("  vcs / vcs status          查看后端、路径与 Tmail 仓库状态\n");
        out.append("  vcs use <tri|system>      切换 VCS 后端（默认 tri；system 仅桌面可用）\n");
        out.append("  vcs path [<exe>|auto]     查看/设置系统 git 可执行文件路径\n");
        out.append("  vcs list                  列出全部后端及其可用性\n");
        out.append("  vcs test                  检测当前选择的后端是否可用\n");
        out.append("说明: vcs 命令不需要 root，只修改模组设置；系统服务账号不可交互。\n");
        return 0;
    }

    private static String formatTime(long millis){
        try{
            return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date(millis));
        }catch(Throwable t){
            return String.valueOf(millis);
        }
    }

    private static String message(Throwable t){
        String m = t.getMessage();
        return m == null || m.isEmpty() ? t.getClass().getSimpleName() : m;
    }
}