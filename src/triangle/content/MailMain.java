package triangle.content;

import arc.util.Log;
import mindustry.content.SectorPresets;
import mindustry.ui.Menus;
import triangle.black.TMail.MailRegistry;
import triangle.black.TMail.TriInbox;
import triangle.black.TriDebugMode;

/**
 * TMail 的唯一注册总表：信件 id、解锁条件、归属、排序，以及 md 脚本块能调用的全部方法体。
 *
 * <p>文案与本类放在一起：{@code src/triangle/content/mails/*.md}（构建时打包为 jar 内
 * {@code mails/}）。新增一封信 = 放一个 md + 在本类加几行；md 里只出现 {@code collect()}
 * 这类短调用，具体逻辑全部写在这里。
 */
public class MailMain{

    /** 唯一注册入口：{@link TriInbox#initMails()} 调用一次。 */
    public static void registerAll(){
        MailRegistry.reset();

        // 欢迎信：无条件解锁
        MailRegistry.mail("intro")
            .order(0);

        // 外交致函：占领生物质工厂后解锁；附件为电解池技术档案
        MailRegistry.mail("electrolyticCell")
            .unlock(TriInbox.sectorCaptured(SectorPresets.biomassFacility))
            .order(20)
            .action("collect", () -> {
                TriFactory.electrolyticCell.unlock();
                Log.info("[TMail] Attachment collected: electrolyticCell");
            })
            .action("send", () -> Log.info("[TMail] Reply sent: electrolyticCell"));

        // [调试] 10 封占位邮件：仅调试模式启用时注册并加载，用于确认 content 卡片组的居中与椭圆缩放效果
        // 01~02 可回信，03~04 可接收附件，05~06 同时支持接收附件与回信，07~10 仅可标记已读
        if(TriDebugMode.enabled()){
            for(int i = 1; i <= 10; i++){
                String id = i < 10 ? "placeholder0" + i : "placeholder" + i;
                MailRegistry.MailDef def = MailRegistry.mail(id).order(100 + i);
                if(i <= 2 || (i >= 5 && i <= 6)){
                    def.action("send", () -> Log.info("[TMail] Reply sent: @", id));
                }
                if(i >= 3 && i <= 6){
                    def.action("collect", () -> Log.info("[TMail] Attachment collected: @", id));
                }
            }
        }

        // ---- 全局动作：任意信件都能调用（md 里写 toast("文本", 3)）----
        MailRegistry.action("toast", args ->
            Menus.infoToast(str(args, 0, ""), num(args, 1, 3f)));
    }

    // ---- md 脚本参数读取辅助（供本类的方法体使用）----

    static String str(Object[] args, int index, String def){
        Object value = at(args, index);
        return value == null ? def : String.valueOf(value);
    }

    static float num(Object[] args, int index, float def){
        Object value = at(args, index);
        if(value instanceof Number) return ((Number)value).floatValue();
        if(value instanceof String){
            try{
                return Float.parseFloat((String)value);
            }catch(NumberFormatException ignored){
                // 回退默认值
            }
        }
        return def;
    }

    static int inum(Object[] args, int index, int def){
        return (int)num(args, index, def);
    }

    static boolean bool(Object[] args, int index, boolean def){
        Object value = at(args, index);
        if(value instanceof Boolean) return (Boolean)value;
        if(value instanceof String) return Boolean.parseBoolean((String)value);
        return def;
    }

    private static Object at(Object[] args, int index){
        return args != null && index >= 0 && index < args.length ? args[index] : null;
    }
}
