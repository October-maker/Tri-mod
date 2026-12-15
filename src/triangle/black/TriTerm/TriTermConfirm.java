package triangle.black.TriTerm;

import arc.util.Time;

/**
 * 高危写入的二次确认。
 *
 * <p>危险写入先打印“将要做什么”和提示，暂存动作；下一条输入必须是小写 {@code yes}
 * 才真正执行，其它任何输入都视为取消（与 Linux 上 {@code rm -rf} 再输入 y 的交互类似，
 * 但这里只接受完整的小写 {@code yes}，避免误触）。
 */
public class TriTermConfirm{

    private static final String TIP = ">>> 该操作可能使存档/世界崩溃。确认请输入 yes（其它输入取消）: ";
    private static final float TIMEOUT = 60f;

    public static class Pending{
        public String prompt;
        public String command;
        public float deadline;
        /** true 时接受 y/yes（pacman 风格）；false 时只接受 yes。 */
        public boolean yn;
        public java.util.concurrent.Callable<TriTermDispatch.Result> action;
    }

    public static void ask(TriTermSession session, String prompt, java.util.concurrent.Callable<TriTermDispatch.Result> action){
        ask(session, prompt, action, false);
    }

    public static void ask(TriTermSession session, String prompt, java.util.concurrent.Callable<TriTermDispatch.Result> action, boolean yn){
        Pending p = new Pending();
        p.prompt = prompt;
        p.command = session == null ? "" : prompt;
        p.deadline = Time.time + TIMEOUT;
        p.yn = yn;
        p.action = action;
        if(session != null){
            session.confirm = p;
        }
    }

    public static boolean active(TriTermSession session){
        return session != null && session.confirm != null && session.confirm.deadline >= Time.time;
    }

    /**
     * 处理 yes 确认。
     *
     * @return 非 null 表示已消费本次输入；null 表示没有待确认动作。
     */
    public static TriTermDispatch.Result consume(TriTermSession session, String input){
        if(session == null || session.confirm == null) return null;
        Pending p = session.confirm;
        if(p.deadline < Time.time){
            session.confirm = null;
            return TriTermDispatch.result("确认已超时，操作取消。", 1);
        }
        session.confirm = null;

        String line = input == null ? "" : input.trim().toLowerCase();
        boolean yes = p.yn ? (line.equals("y") || line.equals("yes")) : line.equals("yes");
        if(!yes){
            return TriTermDispatch.result("已取消。", 1);
        }

        try{
            return p.action.call();
        }catch(Throwable t){
            String message = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            return TriTermDispatch.result("操作失败: " + message, 1);
        }
    }

    public static String tip(){
        return TIP;
    }
}