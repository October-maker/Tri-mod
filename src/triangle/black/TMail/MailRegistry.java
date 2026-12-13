package triangle.black.TMail;

import arc.func.Boolp;
import arc.func.Cons;
import arc.struct.ObjectMap;
import arc.struct.Seq;

/**
 * TMail 信件与方法体的注册表。
 *
 * <p>唯一的注册入口是 {@code MailMain#registerAll()}：信件 id、解锁条件、归属、排序、
 * 以及 md 脚本块能调用的全部方法体都写在那里。本类只负责存取与派发，不含任何具体信件逻辑。
 */
public final class MailRegistry{

    /** 一封已注册信件的定义（不含文案；文案来自 md）。 */
    public static class MailDef{
        public final String id;
        public Boolp unlocked = TriInbox.ALWAYS;
        public boolean story = true;
        public int order;
        public final ObjectMap<String, Cons<Object[]>> actions = new ObjectMap<>();

        MailDef(String id){
            this.id = id;
        }

        public MailDef unlock(Boolp condition){
            this.unlocked = condition == null ? TriInbox.ALWAYS : condition;
            return this;
        }

        /** true=战役剧情邮件；false=模组资讯邮件。 */
        public MailDef story(boolean story){
            this.story = story;
            return this;
        }

        public MailDef order(int order){
            this.order = order;
            return this;
        }

        public MailDef action(String name, Runnable body){
            actions.put(name, args -> body.run());
            return this;
        }

        public MailDef action(String name, Cons<Object[]> body){
            actions.put(name, body);
            return this;
        }

        public boolean has(String name){
            return actions.containsKey(name);
        }
    }

    private static final ObjectMap<String, MailDef> defs = new ObjectMap<>();
    private static final ObjectMap<String, Cons<Object[]>> globals = new ObjectMap<>();

    private MailRegistry(){}

    /** 清空注册表（{@code MailMain#registerAll()} 开头调用）。 */
    public static void reset(){
        defs.clear();
        globals.clear();
    }

    /** 取（必要时创建）一封信的注册项。 */
    public static MailDef mail(String id){
        MailDef def = defs.get(id);
        if(def == null){
            def = new MailDef(id);
            defs.put(id, def);
        }
        return def;
    }

    /** 注册全局动作（任意信件都可调用）。 */
    public static void action(String name, Runnable body){
        globals.put(name, args -> body.run());
    }

    /** 注册全局动作（可接收参数）。 */
    public static void action(String name, Cons<Object[]> body){
        globals.put(name, body);
    }

    public static MailDef find(String id){
        return defs.get(id);
    }

    public static Seq<MailDef> all(){
        Seq<MailDef> out = new Seq<>();
        for(MailDef def : defs.values()){
            out.add(def);
        }
        return out;
    }

    public static boolean hasAction(String mailId, String name){
        MailDef def = defs.get(mailId);
        return (def != null && def.actions.containsKey(name)) || globals.containsKey(name);
    }

    /**
     * 执行一封信的动作：先查信件级，再查全局。
     *
     * @return 是否找到并执行
     */
    public static boolean run(String mailId, String name, Object[] args){
        MailDef def = defs.get(mailId);
        if(def != null){
            Cons<Object[]> action = def.actions.get(name);
            if(action != null){
                action.get(args);
                return true;
            }
        }
        Cons<Object[]> global = globals.get(name);
        if(global != null){
            global.get(args);
            return true;
        }
        return false;
    }
}
