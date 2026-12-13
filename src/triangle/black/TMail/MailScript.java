package triangle.black.TMail;

import arc.struct.Seq;
import arc.util.Log;
import mindustry.ctype.Content;

/**
 * md 脚本块执行器。
 *
 * <p>语法只有一种：每行 {@code name(args...)}。{@code name} 必须是 {@code MailMain}
 * 注册过的方法名（信件级或全局级），参数支持字符串、布尔、数字与内容引用
 * （{@code Blocks.mendProjector}、{@code TriFactory.electrolyticCell}）。
 *
 * <p>逐行查表执行；未注册的方法名 {@code Log.warn}，执行异常 {@code Log.err} 但不中断后续行。
 */
public final class MailScript{

    private MailScript(){}

    /** 执行脚本；脚本为空白时直接返回 0。 */
    public static int run(String mailId, String script){
        return run(mailId, script, null);
    }

    /**
     * 执行脚本；脚本为空白且给了 {@code fallback} 时，退化为调用 {@code fallback()}。
     *
     * @return 实际执行成功的行数
     */
    public static int run(String mailId, String script, String fallback){
        String source = script == null ? "" : script.trim();
        if(source.isEmpty() && fallback != null && !fallback.isEmpty()){
            source = fallback + "()";
        }
        if(source.isEmpty()) return 0;

        int executed = 0;
        for(String raw : source.split("\n")){
            String line = raw.trim();
            if(line.isEmpty() || line.startsWith("//") || line.startsWith("#")) continue;
            if(line.endsWith(";")) line = line.substring(0, line.length() - 1).trim();
            if(line.isEmpty()) continue;

            int open = line.indexOf('(');
            if(open <= 0 || !line.endsWith(")")){
                Log.warn("[TMail] Invalid script line in '@': @", mailId, line);
                continue;
            }
            String name = line.substring(0, open).trim();
            String body = line.substring(open + 1, line.length() - 1);
            Object[] args = parseArgs(body);

            try{
                if(MailRegistry.run(mailId, name, args)){
                    executed++;
                }else{
                    Log.warn("[TMail] Unknown action '@' in mail '@'.", name, mailId);
                }
            }catch(Throwable t){
                Log.err("[TMail] Action '@' failed in mail '@'.", name, mailId);
                Log.err(t);
            }
        }
        return executed;
    }

    /** 解析参数列表（逗号分隔，尊重引号与括号）。 */
    static Object[] parseArgs(String body){
        Seq<Object> out = new Seq<>();
        if(body == null || body.trim().isEmpty()) return new Object[0];

        StringBuilder token = new StringBuilder();
        int depth = 0;
        boolean quoted = false;
        char quote = 0;

        for(int i = 0; i < body.length(); i++){
            char c = body.charAt(i);
            if(quoted){
                token.append(c);
                if(c == quote && (i == 0 || body.charAt(i - 1) != '\\')) quoted = false;
                continue;
            }
            if(c == '"' || c == '\''){
                quoted = true;
                quote = c;
                token.append(c);
                continue;
            }
            if(c == '(' || c == '[' || c == '{') depth++;
            if(c == ')' || c == ']' || c == '}') depth--;
            if(c == ',' && depth == 0){
                out.add(value(token.toString()));
                token.setLength(0);
                continue;
            }
            token.append(c);
        }
        out.add(value(token.toString()));
        return out.toArray();
    }

    /** 单个参数：字符串 / 布尔 / 数字 / 内容引用；无法解析为内容时按裸字符串处理。 */
    private static Object value(String raw){
        String token = raw == null ? "" : raw.trim();
        if(token.isEmpty()) return "";

        if((token.startsWith("\"") && token.endsWith("\"") && token.length() >= 2)
            || (token.startsWith("'") && token.endsWith("'") && token.length() >= 2)){
            return unescape(token.substring(1, token.length() - 1));
        }
        if(token.equals("true")) return Boolean.TRUE;
        if(token.equals("false")) return Boolean.FALSE;
        if(token.matches("-?[0-9]+")) return Float.parseFloat(token);
        if(token.matches("-?[0-9]+\\.[0-9]+[fFdD]?")){
            return Float.parseFloat(token.replaceAll("[fFdD]$", ""));
        }

        Content content = resolveContent(token);
        if(content != null) return content;
        if(token.indexOf('.') != -1){
            Log.warn("[TMail] Script argument '@' is not a content reference; passing as text.", token);
        }
        return token;
    }

    /** 解析 {@code 类名#字段} 形式的内容引用（{@code Blocks.mendProjector} 等）。 */
    static Content resolveContent(String token){
        int dot = token.lastIndexOf('.');
        if(dot <= 0) return null;
        String type = token.substring(0, dot);
        String field = token.substring(dot + 1);
        for(String prefix : new String[]{"", "mindustry.content.", "triangle.content."}){
            try{
                Class<?> cls = Class.forName(prefix + type);
                Object value = cls.getField(field).get(null);
                if(value instanceof Content) return (Content)value;
            }catch(Throwable ignored){
                // 继续尝试下一个包名
            }
        }
        return null;
    }

    private static String unescape(String text){
        return text.replace("\\n", "\n")
            .replace("\\t", "\t")
            .replace("\\\"", "\"")
            .replace("\\'", "'")
            .replace("\\\\", "\\");
    }
}
