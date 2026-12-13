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
        out.append("TriTerm v1.2 — ").append(s.user).append("@tri (")
            .append(s.isRoot() ? "uid 0, root" : "普通用户").append(")\n\n");
        out.append("文件/世界: ls [-l] cd pwd cat stat find [-name|-group|-type] grep echo\n");
        out.append("实体:     ps pgrep kill [-TERM|-KILL|-STOP|-CONT]\n");
        out.append("系统:     uname uptime id env sysctl systemctl journalctl\n");
        out.append("权限:     chmod [-R] [ugoa][+-=][rwx] | u:user/g:grp+rwx  chown [-R] user:team\n");
        out.append("ACL:      setfacl [-R] [-d] -m u:name:rwx,g:name:rwx,o::rwx  getfacl [-R] [-d]\n");
        out.append("UI:       ls /ui  cat /ui/...  ls /ui/0/cells\n");
        out.append("引用:     @ [-p|-c|path]  Ctrl+Alt+左键选择（点击被拦截）；@/子路径 可拼到任意命令\n");
        out.append("终端:     F7（控制页）/ Ctrl+Alt+F8（三角页热键，可改）\n");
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
