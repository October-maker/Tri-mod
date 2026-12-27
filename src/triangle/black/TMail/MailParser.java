package triangle.black.TMail;

import arc.struct.ObjectMap;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * TMail 的 Markdown 解析器（纯函数，不触碰 {@code Core}/{@code Vars}，可离线测试）。
 *
 * <p>支持：
 * <ul>
 *   <li>front matter（{@code sender} / {@code subject} / 可选 {@code id}）</li>
 *   <li>{@code # / ## / ###} 标题、普通段落、{@code -} / {@code 1.} 列表、{@code >} 引用、{@code ---} 分割线</li>
 *   <li>{@code ![alt](path)} 与 {@code ![alt](path){w=240}} 图片</li>
 *   <li>行内样式 {@code **粗体**}、{@code *斜体*}、`` `代码` ``、{@code ~~删除~~}，以及引擎原有的 {@code [#FF6666]} 等标记</li>
 *   <li>围栏脚本块：{@code attach} / {@code reply} / {@code tri}；{@code attach} 可用
 *       {@code title="..." image="附件图路径"} 指定附件标题与收件展示图，可写多个 attach 块</li>
 * </ul>
 */
public final class MailParser{

    private static final Pattern IMAGE = Pattern.compile("^!\\[(.*?)\\]\\(([^)]+)\\)(?:\\{w=([0-9]+(?:\\.[0-9]+)?)\\})?$");
    private static final Pattern HEADING = Pattern.compile("^(#{1,3})\\s+(.+)$");
    private static final Pattern BULLET = Pattern.compile("^(\\s*)[-*+]\\s+(.+)$");
    private static final Pattern NUMBER = Pattern.compile("^(\\s*)([0-9]+\\.)\\s+(.+)$");
    private static final Pattern BOLD = Pattern.compile("\\*\\*(.+?)\\*\\*");

    private MailParser(){}

    /** 解析一份 md 文本；{@code id} 由调用方（加载器）确定并写入文档。 */
    public static MailDoc parse(String id, String source){
        MailDoc doc = new MailDoc(id);
        if(source == null) return doc;

        String text = source.replace("\r\n", "\n").replace('\r', '\n');
        if(text.startsWith("\uFEFF")) text = text.substring(1);

        // front matter
        if(text.startsWith("---\n")){
            int end = text.indexOf("\n---", 3);
            if(end != -1){
                String head = text.substring(4, end);
                ObjectMap<String, String> meta = new ObjectMap<>();
                for(String line : head.split("\n")){
                    int colon = line.indexOf(':');
                    if(colon <= 0) continue;
                    String key = line.substring(0, colon).trim().toLowerCase(java.util.Locale.ROOT);
                    String value = line.substring(colon + 1).trim();
                    if(value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")){
                        value = value.substring(1, value.length() - 1);
                    }
                    meta.put(key, value);
                }
                doc.sender = meta.get("sender", "");
                doc.subject = meta.get("subject", "");
                // id 一律以文件名为准（由加载器剥离语言后缀后确定），保持 md 与 MailMain 严格对应
                int after = text.indexOf('\n', end + 1);
                text = after == -1 ? "" : text.substring(after + 1);
            }
        }

        String[] lines = text.split("\n", -1);
        StringBuilder paragraph = new StringBuilder();

        for(int i = 0; i < lines.length; i++){
            String line = lines[i];
            String trimmed = line.trim();

            // 围栏脚本块
            if(trimmed.startsWith("```")){
                flush(doc, paragraph);
                StringBuilder fence = new StringBuilder();
                while(++i < lines.length && !lines[i].trim().startsWith("```")){
                    fence.append(lines[i]).append('\n');
                }
                handleFence(doc, trimmed.substring(3).trim(), fence.toString());
                continue;
            }

            if(trimmed.isEmpty()){
                flush(doc, paragraph);
                continue;
            }

            if(trimmed.equals("---")){
                flush(doc, paragraph);
                doc.divider();
                continue;
            }

            Matcher image = IMAGE.matcher(trimmed);
            if(image.matches()){
                flush(doc, paragraph);
                float width = image.group(3) == null ? 0f : Float.parseFloat(image.group(3));
                doc.image(image.group(2).trim(), width, image.group(1));
                continue;
            }

            Matcher heading = HEADING.matcher(trimmed);
            if(heading.matches()){
                flush(doc, paragraph);
                doc.heading(heading.group(1).length(), inline(heading.group(2)));
                continue;
            }

            Matcher bullet = BULLET.matcher(line);
            if(bullet.matches()){
                flush(doc, paragraph);
                doc.bullet(indent(bullet.group(1)), inline(bullet.group(2)));
                continue;
            }

            Matcher number = NUMBER.matcher(line);
            if(number.matches()){
                flush(doc, paragraph);
                doc.number(indent(number.group(1)), number.group(2), inline(number.group(3)));
                continue;
            }

            if(trimmed.startsWith(">")){
                flush(doc, paragraph);
                String quote = trimmed.startsWith("> ") ? trimmed.substring(2) : trimmed.substring(1);
                doc.quote(inline(quote));
                continue;
            }

            if(paragraph.length() > 0) paragraph.append('\n');
            paragraph.append(trimmed);
        }
        flush(doc, paragraph);
        return doc;
    }

    /** 把 md 行内样式转换为 arc Label markup；引擎原生标记（{@code [#FF6666]} 等）原样保留。 */
    public static String inline(String text){
        if(text == null || text.isEmpty()) return "";

        // 先保护反斜杠转义的字面字符，避免被当成样式符号
        String out = text.replace("\\*", "\uE000")
            .replace("\\_", "\uE001")
            .replace("\\`", "\uE002")
            .replace("\\~", "\uE003")
            .replace("\\\\", "\uE004");

        out = BOLD.matcher(out).replaceAll("[white]$1[]");
        out = replaceAll(out, Pattern.compile("\\*(.+?)\\*"), "[lightgray]$1[]");
        out = replaceAll(out, Pattern.compile("`(.+?)`"), "[accent]$1[]");
        out = out.replace("~~", "");

        return out.replace("\uE000", "*")
            .replace("\uE001", "_")
            .replace("\uE002", "`")
            .replace("\uE003", "~")
            .replace("\uE004", "\\");
    }

    /** 处理围栏块：{@code attach} / {@code reply} / {@code tri}，其余按普通段落渲染。 */
    private static void handleFence(MailDoc doc, String info, String body){
        String lang = info;
        int space = info.indexOf(' ');
        if(space != -1) lang = info.substring(0, space);

        switch(lang){
            case "attach" -> {
                String title = attr(info, "title");
                String image = attr(info, "image");
                if(image.isEmpty()) image = attr(info, "img");
                doc.attachTitle = title;
                doc.attachScript = body.trim();
                doc.attach(title, body.trim(), image);
            }
            case "reply" -> {
                doc.replySpeed = parseFloat(attr(info, "speed"), -1f);
                int split = separatorLine(body);
                doc.replyText = inline((split == -1 ? body : body.substring(0, split)).trim());
                doc.replyScript = split == -1 ? "" : stripFirstLine(body.substring(split)).trim();
            }
            case "tri" -> {
                String when = attr(info, "when");
                String script = body.trim();
                if("open".equals(when)){
                    doc.openScript = script;
                }else if("send".equals(when)){
                    doc.replyScript = doc.replyScript == null || doc.replyScript.isEmpty()
                        ? script : doc.replyScript + "\n" + script;
                }
                // 其他 when 值忽略
            }
            default -> {
                // 未知围栏：按段落呈现内容，保留换行
                for(String line : body.split("\n", -1)){
                    if(!line.trim().isEmpty()) doc.paragraph(inline(line));
                }
            }
        }
    }

    /** 回信块中分隔正文与脚本的 {@code ---} 行；返回该行的起始下标（找不到返回 -1）。 */
    private static int separatorLine(String body){
        int start = 0;
        while(start <= body.length()){
            int end = body.indexOf('\n', start);
            boolean last = end == -1;
            if(last) end = body.length();
            if(body.substring(start, end).trim().equals("---")){
                return start;
            }
            if(last) break;
            start = end + 1;
        }
        return -1;
    }

    /** 去掉第一行（用于跳过脚本块前的 {@code ---} 分隔行）。 */
    private static String stripFirstLine(String text){
        int nl = text.indexOf('\n');
        return nl == -1 ? "" : text.substring(nl + 1);
    }

    /** 读取 {@code key=value} / {@code key="带空格的值"} 属性。 */
    private static String attr(String info, String key){
        String needle = key + "=";
        int at = info.indexOf(needle);
        if(at == -1) return "";
        int start = at + needle.length();
        if(start >= info.length()) return "";
        if(info.charAt(start) == '"'){
            int close = info.indexOf('"', start + 1);
            return close == -1 ? "" : info.substring(start + 1, close);
        }
        int end = info.indexOf(' ', start);
        return end == -1 ? info.substring(start) : info.substring(start, end);
    }

    private static float parseFloat(String value, float def){
        try{
            return value == null || value.isEmpty() ? def : Float.parseFloat(value);
        }catch(NumberFormatException e){
            return def;
        }
    }

    /** 通用正则替换（避免 replaceAll 把 {@code $} 当分组引用）。 */
    private static String replaceAll(String text, Pattern pattern, String replacement){
        return pattern.matcher(text).replaceAll(Matcher.quoteReplacement(replacement));
    }

    private static int indent(String spaces){
        return spaces == null ? 0 : spaces.replace("\t", "  ").length() / 2;
    }

    private static void flush(MailDoc doc, StringBuilder paragraph){
        if(paragraph.length() == 0) return;
        doc.paragraph(inline(paragraph.toString()));
        paragraph.setLength(0);
    }
}
