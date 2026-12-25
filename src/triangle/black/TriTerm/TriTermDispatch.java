package triangle.black.TriTerm;

import arc.Core;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import triangle.black.TriTerm.command.CoreFsCommands;
import triangle.black.TriTerm.command.CoreProcCommands;
import triangle.black.TriTerm.command.CoreShellCommands;
import triangle.black.TriTerm.command.CoreSysCommands;
import triangle.black.TriTerm.command.TriPkgCommands;
import triangle.black.TriTerm.vcs.command.PullCommands;
import triangle.black.TriTerm.vcs.command.VcsCommands;

/**
 * 命令注册与执行：解析一行 → 逐段执行 → 管道传递 → 重定向 → 审计。
 *
 * <p>写权限不再按命令名粗略拦截：{@code echo > 路径} 由 {@link TriTermFs} 按 ACL 判定，
 * {@code chmod}/{@code chown}/{@code kill} 等在自己的实现里判断 root。
 */
public class TriTermDispatch{

    /** 单条命令最多输出的行数，防止一次 ps 卡死 UI。 */
    public static final int MAX_LINES = 400;

    public interface Handler{
        int run(TriTermSession session, Seq<String> args, String stdin, StringBuilder out);
    }

    public static class Result{
        public int code;
        public String output = "";
    }

    private static final ObjectMap<String, Handler> handlers = new ObjectMap<>();
    private static final ObjectMap<String, String> aliases = new ObjectMap<>();

    /** 最近执行的一段命令文本；活化存档后用它自动重跑原命令。 */
    public static String currentCommand = "";

    static{
        aliases.put("whoami", "id");
        aliases.put("man", "help");
        aliases.put("logout", "exit");

        CoreFsCommands.register();
        CoreProcCommands.register();
        CoreSysCommands.register();
        CoreShellCommands.register();
        TriPkgCommands.register();
        VcsCommands.register();
        PullCommands.register();
    }

    private TriTermDispatch(){}

    public static Result result(String text, int code){
        Result r = new Result();
        r.output = text == null ? "" : text;
        r.code = code;
        return r;
    }

    public static void register(String name, Handler handler){
        handlers.put(name, handler);
    }

    public static boolean has(String name){
        return handlers.containsKey(resolveAlias(name));
    }

    public static String resolveAlias(String name){
        return aliases.get(name, name);
    }

    public static Seq<String> commandNames(){
        Seq<String> out = new Seq<>();
        handlers.each((k, v) -> out.add(k));
        out.sort();
        return out;
    }

    /** 执行一整行（可含 ; / && / ||）。 */
    public static Result exec(TriTermSession session, String line){
        Result last = new Result();
        if(line == null || line.trim().isEmpty()) return last;

        // 高危写入确认：只接受完整小写 yes，其它输入一律取消。
        if(session.confirm != null){
            TriTermDispatch.Result confirmed = TriTermConfirm.consume(session, line);
            if(confirmed != null){
                session.lastExit = confirmed.code;
                return confirmed;
            }
        }

        for(TriTermParser.Segment seg : TriTermParser.splitChain(line)){
            last = execOne(session, seg.command);
            if("&&".equals(seg.next) && last.code != 0) break;
            if("||".equals(seg.next) && last.code == 0) break;
        }
        return last;
    }

    private static Result execOne(TriTermSession session, String line){
        Result result = new Result();
        currentCommand = line;
        TriTermParser.Parsed parsed = TriTermParser.parse(line);
        if(parsed.stages.size == 0){
            result.code = 0;
            return result;
        }

        session.rawWrite = false;
        String stdin = "";
        for(Seq<String> stage : parsed.stages){
            String name = resolveAlias(stage.first());
            Handler handler = handlers.get(name);
            StringBuilder out = new StringBuilder();
            if(handler == null){
                out.append(name).append(": command not found\n");
                result.code = 127;
            }else{
                Seq<String> args = new Seq<>();
                for(int i = 1; i < stage.size; i++) args.add(stage.get(i));
                try{
                    result.code = handler.run(session, args, stdin, out);
                }catch(Throwable t){
                    String message = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                    out.append(name).append(": ").append(message).append('\n');
                    result.code = 1;
                }
            }
            stdin = out.toString();
        }

        String output = stdin;
        if(parsed.redirect != null && !parsed.redirect.isEmpty()){
            String path = TriTermFs.resolve(session, parsed.redirect);
            TriTermFs.Outcome write = TriTermFs.write(session, path, output, parsed.append);
            if(write.code != 0){
                output = write.text + "\n";
                result.code = write.code;
            }else if(write.pending){
                output = write.text + "\n";
                result.code = 0;
            }else{
                output = write.text;
            }
        }

        result.output = truncate(output);
        session.lastExit = result.code;
        TriTermFs.log(String.format(java.util.Locale.ROOT, "[%s] %s@tri:%s$ %s -> %d",
            java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")),
            session.user, session.cwd, line, result.code));
        return result;
    }

    private static String truncate(String text){
        String[] lines = text.split("\n", -1);
        if(lines.length <= MAX_LINES) return text;
        StringBuilder sb = new StringBuilder();
        for(int i = 0; i < MAX_LINES; i++) sb.append(lines[i]).append('\n');
        sb.append("... (").append(lines.length - MAX_LINES).append(" more lines)\n");
        return sb.toString();
    }

    /** 清空输出时同时保留审计日志。 */
    public static void auditClear(TriTermSession session){
        TriTermFs.log("[clear] " + session.user);
    }

    public static String bundle(String key, String def){
        try{
            return Core.bundle.get(key, def);
        }catch(Throwable t){
            return def;
        }
    }
}
