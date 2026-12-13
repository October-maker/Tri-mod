package triangle.black.TriTerm;

/**
 * 终端输出缓冲：按行截断，最多保留 {@link #MAX_LINES} 行，避免长时间运行后 Label 过大。
 */
public class TriTermOutput{

    public static final int MAX_LINES = 1200;

    private final StringBuilder buffer = new StringBuilder();
    private int lines = 0;

    public void append(String text){
        if(text == null || text.isEmpty()) return;
        buffer.append(text);
        if(!text.endsWith("\n")) buffer.append('\n');

        for(int i = 0; i < text.length(); i++){
            if(text.charAt(i) == '\n') lines++;
        }
        if(!text.endsWith("\n")) lines++;

        while(lines > MAX_LINES){
            int idx = buffer.indexOf("\n");
            if(idx < 0) break;
            buffer.delete(0, idx + 1);
            lines--;
        }
    }

    public void clear(){
        buffer.setLength(0);
        lines = 0;
    }

    public String text(){
        return buffer.toString();
    }

    public int lineCount(){
        return lines;
    }
}
