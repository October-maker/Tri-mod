package triangle.black.TriTerm;

import arc.struct.Seq;

/**
 * 极简 shell 解析：引号分词、{@code |} 管道、{@code >} / {@code >>} 重定向。
 *
 * <p>不支持通配符、变量替换与子 shell（v1.1 再做）；{@code &&}/{@code ||}/{@code ;}
 * 由 {@link #splitChain(String)} 在外层切分。
 */
public class TriTermParser{

    public static class Parsed{
        public final Seq<Seq<String>> stages = new Seq<>();
        public String redirect;
        public boolean append;
    }

    private TriTermParser(){}

    public static Parsed parse(String line){
        Parsed parsed = new Parsed();
        Seq<String> tokens = new Seq<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;

        for(int i = 0; i < line.length(); i++){
            char c = line.charAt(i);
            if(c == '"'){
                quoted = !quoted;
                continue;
            }
            if(!quoted && (c == '|' || c == '>')){
                flush(tokens, cur);
                if(c == '|'){
                    if(tokens.size > 0){
                        parsed.stages.add(tokens);
                        tokens = new Seq<>();
                    }
                }else{
                    boolean append = i + 1 < line.length() && line.charAt(i + 1) == '>';
                    if(append) i++;
                    parsed.append = append;
                    parsed.redirect = line.substring(i + 1).trim();
                    break;
                }
                continue;
            }
            if(!quoted && Character.isWhitespace(c)){
                flush(tokens, cur);
                continue;
            }
            cur.append(c);
        }
        flush(tokens, cur);
        if(tokens.size > 0) parsed.stages.add(tokens);
        return parsed;
    }

    private static void flush(Seq<String> tokens, StringBuilder cur){
        if(cur.length() > 0){
            tokens.add(cur.toString());
            cur.setLength(0);
        }
    }

    /** 按 ; / && / || 切成顺序执行的片段；返回片段与连接符（连接符跟在片段之后）。 */
    public static Seq<Segment> splitChain(String line){
        Seq<Segment> out = new Seq<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        String pending = null;

        for(int i = 0; i < line.length(); i++){
            char c = line.charAt(i);
            if(c == '"'){
                quoted = !quoted;
                cur.append(c);
                continue;
            }
            if(!quoted && (c == ';' || (c == '&' && i + 1 < line.length() && line.charAt(i + 1) == '&')
                || (c == '|' && i + 1 < line.length() && line.charAt(i + 1) == '|'))){
                String op = c == ';' ? ";" : (c == '&' ? "&&" : "||");
                if(c != ';') i++;
                String text = cur.toString().trim();
                if(!text.isEmpty()) out.add(new Segment(text, op));
                cur.setLength(0);
                continue;
            }
            cur.append(c);
        }
        String text = cur.toString().trim();
        if(!text.isEmpty()) out.add(new Segment(text, null));
        return out;
    }

    public static class Segment{
        public final String command;
        public final String next;

        public Segment(String command, String next){
            this.command = command;
            this.next = next;
        }
    }
}
