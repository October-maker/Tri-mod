package triangle.black.TriTerm.command;

import arc.struct.Seq;
import triangle.black.TriTerm.TriTerm;
import triangle.black.TriTerm.TriTermDispatch;
import triangle.black.TriTerm.TriTermSession;

/** Shell 内建：help / clear / history / exit。 */
public class CoreShellCommands{

    private CoreShellCommands(){}

    public static void register(){
        TriTermDispatch.register("help", CoreShellCommands::help);
        TriTermDispatch.register("clear", CoreShellCommands::clear);
        TriTermDispatch.register("history", CoreShellCommands::history);
        TriTermDispatch.register("exit", CoreShellCommands::exit);
    }

    private static int help(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        out.append("TriTerm v1.4 — ").append(s.user).append("@tri (")
            .append(s.isRoot() ? "uid 0, root" : "普通用户").append(")\n\n");
        out.append("文件/世界: ls [-l|-la] cd pwd cat stat find [-name|-group|-type] grep echo\n");
        out.append("挂载:     mount /worlds/<名>（活化并挂到 /mnt）  umount /mnt   ls /mnt\n");
        out.append("实体:     ps pgrep kill [-TERM|-KILL|-STOP|-CONT]\n");
        out.append("系统:     uname uptime id env sysctl systemctl journalctl\n");
        out.append("权限:     chmod [-R] [ugoa][+-=][rwx] | u:user/g:grp+rwx  chown [-R] user:team\n");
        out.append("ACL:      setfacl [-R] [-d] -m u:name:rwx,g:name:rwx,o::rwx  getfacl [-R] [-d]\n");
        out.append("实例:     方块/单位/UI 都是 self（己）与 other（非己）两个目录；\n");
        out.append("          同型多值用 -1 -2 后缀（MRF 堆叠体第 n 层 = progress-n）。\n");
        out.append("UI:       ls /ui/scene  ls /ui/0/other  cat /ui/0/self/rows  ls /ui/0/self/cells\n");
        out.append("存档:     ls /worlds  读 /worlds/<名>/buildings 会提示 yes 活化（也可 mount 到 /mnt）\n");
        out.append("引用:     @ [-p|-c|path]  Ctrl+Alt+左键选择（点击被拦截）；@/子路径 可拼到任意命令\n");
        out.append("终端:     F7 / Ctrl+Alt+F8（设置→控制页可改热键）\n");
        out.append("存档包:   pacman -Syu | -Syy（root，y/n 确认；重写 .msav 前自动备份）\n");
        out.append("版本控制: vcs [status|use|path|list|test]（无需 root）  git pull [tmail]（root，后台执行）\n");
        out.append("版本:     tri --version（调试模式显示 build id）\n");
        out.append("Shell:    help clear history exit（关闭窗口）\n\n");
        out.append("root 绕过 ACL；普通用户不可 sudo/su。高风险写入会要求输入 yes。\n");
        out.append("路径映射见 docs/TriTerm.md。\n");
        return 0;
    }

    private static int clear(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        TriTermDispatch.auditClear(s);
        TriTerm.requestClear();
        return 0;
    }

    private static int history(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        for(int i = 0; i < s.history.size; i++){
            out.append(String.format(java.util.Locale.ROOT, "%4d  %s\n", i + 1, s.history.get(i)));
        }
        return 0;
    }

    private static int exit(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        TriTerm.requestClose();
        out.append("logout\n");
        return 0;
    }
}

