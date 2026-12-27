package triangle.black.TMail;

import arc.Core;
import arc.Events;
import arc.func.Boolp;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Time;
import mindustry.Vars;
import mindustry.content.Planets;
import mindustry.core.GameState;
import mindustry.ctype.UnlockableContent;
import mindustry.game.EventType;
import mindustry.gen.Sounds;
import mindustry.io.SaveFileReader;
import mindustry.io.SaveVersion;
import mindustry.type.Sector;
import mindustry.type.SectorPreset;
import mindustry.ui.Menus;
import triangle.content.MailMain;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

/**
 * 三角通讯收件箱逻辑：信件清单、战役进度解锁、已读/附件/回信状态持久化。
 *
 * <p>信件由 {@link MailMain} 注册（id / 解锁 / 排序 / 方法体），文案由 {@link MailLoader}
 * 从 {@code src/triangle/content/mails/*.md} 读取；本类只维护运行时状态，不再接受裸字符串正文。
 */
public class TriInbox{

    /** 已读状态在 Core.settings 中的键前缀。 */
    public static final String READ_PREFIX = "tri-mail-read-";
    /** 附件收取状态在 Core.settings 中的键前缀。 */
    public static final String ATTACH_PREFIX = "tri-mail-attach-";
    /** 回信状态在 Core.settings 中的键前缀（发送后记忆，可被“重置战役信件”按钮清除）。 */
    public static final String REPLY_PREFIX = "tri-mail-reply-";
    /** 已回信状态写入存档时使用的自定义存档块名称。 */
    public static final String REPLY_SAVE_CHUNK = "tri-mail-replied";
    /** 当前存档内已回信邮件：在有存档块时以它为准，避免频繁重载/重开时反复触发回信流程。 */
    private static final ObjectSet<String> saveReplied = new ObjectSet<>();
    /** 读档过程中由自定义块读出的暂存快照；真正进入世界后再替换当前对局状态。 */
    private static ObjectSet<String> pendingReplySnapshot;
    private static boolean replyPersistenceInit = false;
    /** 详情页“已读”按钮置灰状态在 Core.settings 中的键前缀（点击后记忆）。 */
    public static final String READBTN_PREFIX = "tri-mail-readbtn-";
    /** “收到新邮件”提示已显示状态在 Core.settings 中的键前缀（每封邮件只提示一次）。 */
    public static final String NOTIFIED_PREFIX = "tri-mail-notified-";
    /** 代码强制解锁状态在 Core.settings 中的键前缀（与战役进度条件并存）。 */
    public static final String FORCED_PREFIX = "tri-mail-unlocked-";

    private static final Seq<TriMail> mails = new Seq<>();
    /** 会话内已提示过的邮件键（避免每帧读 settings；跨会话由 NOTIFIED_PREFIX 持久化）。 */
    private static final ObjectSet<String> notifiedSession = new ObjectSet<>();
    private static boolean newMailHooked = false;
    /** 新邮件解锁检查间隔（秒），避免每帧遍历全部邮件。 */
    private static float mailCheckTimer = 0f;

    private TriInbox(){}

    /** 加载全部信件：注册总表 + md 解析。在 Mod.loadContent() 中调用一次。 */
    public static void initMails(){
        mails.clear();
        MailMain.registerAll();
        MailLoader.loadAll();
    }

    /** 注册一封邮件（由 {@link MailLoader} 调用）。 */
    public static void add(TriMail mail){
        mails.add(mail);
    }

    /** 清空信件清单（重新加载前使用）。 */
    static void clearMails(){
        mails.clear();
    }

    /** 用已排序的清单替换当前信件（保持加载器的排序结果）。 */
    static void sortMails(Seq<TriMail> sorted){
        mails.clear();
        mails.addAll(sorted);
    }

    /** 用远端资讯邮件替换现有资讯信件；战役剧情邮件及其他来源邮件保持不变。 */
    public static void replaceInfoMails(Seq<TriMail> replacement){
        for(int i = mails.size - 1; i >= 0; i--){
            TriMail mail = mails.get(i);
            if(!mail.story && (mail.key.startsWith("modinfo-") || mail.key.equals("info_about"))){
                mails.remove(i);
            }
        }
        mails.addAll(replacement);
    }

    /** 全部邮件（含未解锁）。 */
    public static Seq<TriMail> all(){
        return mails;
    }

    /** 当前战役进度已解锁的战役剧情邮件（story=true）。 */
    public static Seq<TriMail> unlocked(){
        return unlocked(true);
    }

    /** 当前战役进度已解锁的指定类型邮件（story=true 剧情 / story=false 资讯）。 */
    public static Seq<TriMail> unlocked(boolean story){
        Seq<TriMail> out = new Seq<>();
        for(TriMail m : mails) if(m.story == story && isUnlocked(m)) out.add(m);
        return out;
    }

    /** 是否已解锁：代码强制解锁 或 战役进度条件满足。 */
    public static boolean isUnlocked(TriMail mail){
        return isForcedUnlocked(mail.key) || (mail.unlocked != null && mail.unlocked.get());
    }

    /** 代码强制解锁一封信件（与战役进度条件并存，重置战役信件时一并清除）。 */
    public static void forceUnlockMail(String mailKey){
        Core.settings.put(FORCED_PREFIX + mailKey, true);
    }

    /** 该信件是否被代码强制解锁。 */
    public static boolean isForcedUnlocked(String mailKey){
        return Core.settings.getBool(FORCED_PREFIX + mailKey, false);
    }

    public static boolean isRead(TriMail mail){
        return isRead(mail.key);
    }

    /** 按稳定 key 查询已读状态（供配方解锁条件等外部逻辑使用）。 */
    public static boolean isRead(String mailKey){
        return Core.settings.getBool(READ_PREFIX + mailKey, false);
    }

    public static void markRead(TriMail mail){
        markRead(mail.key);
    }

    /** 按稳定 key 标记已读，并记录阅读时间（供“历史”分类排序）。 */
    public static void markRead(String mailKey){
        Core.settings.put(READ_PREFIX + mailKey, true);
        Core.settings.put(READ_PREFIX + mailKey + "-time", System.currentTimeMillis());
    }

    /** 最近一次阅读的时间戳（毫秒）；从未读过返回 0。 */
    public static long readTime(TriMail mail){
        return Core.settings.getLong(READ_PREFIX + mail.key + "-time", 0);
    }

    // ---------- 附件 ----------

    /** 该邮件是否有附件。 */
    public static boolean hasAttachment(TriMail mail){
        return mail.doc != null && mail.doc.hasAttachment();
    }

    /** 附件是否已被收取。 */
    public static boolean attachmentCollected(TriMail mail){
        return attachmentCollected(mail.key);
    }

    /** 按稳定 key 查询附件是否已收取。 */
    public static boolean attachmentCollected(String mailKey){
        return Core.settings.getBool(ATTACH_PREFIX + mailKey, false);
    }

    /** 收取附件：执行该邮件全部附件块里的脚本（留空时默认调 collect），成功后标记为已收取。 */
    public static boolean collectAttachment(TriMail mail){
        if(mail == null || mail.doc == null || attachmentCollected(mail)) return false; // 已收取则不重复执行

        int executed = 0;
        for(MailDoc.Attachment attachment : mail.doc.attachments){
            executed += MailScript.run(mail.key, attachment.script, "collect");
        }
        if(executed == 0){
            Log.err("[TMail] Attachment of '@' has no collect action.", mail.key);
            return false;
        }
        Core.settings.put(ATTACH_PREFIX + mail.key, true);
        return true;
    }

    /** 附件动作：强制解锁指定内容（科技）。剧情模式信件可用。 */
    public static Runnable forceUnlock(UnlockableContent content){
        return () -> content.unlock();
    }

    // ---------- 回信 ----------

    /**
     * 注册“已回信”自定义存档块（仅在模组启动时调用一次）。
     *
     * <p>存档写入当前已回信邮件 key 列表；读档时先暂存快照，等真正进入世界后替换当前对局状态，
     * 避免存档预览/重写（如调试终端解包存档）误改正在进行的对局。
     * 无该块的旧存档沿用原 Core.settings 记忆，兼容已有进度。
     */
    public static void initReplyPersistence(){
        if(replyPersistenceInit) return;
        replyPersistenceInit = true;
        SaveVersion.addCustomChunk(REPLY_SAVE_CHUNK, new SaveFileReader.CustomChunk(){
            @Override
            public void write(DataOutput out) throws IOException{
                ObjectSet<String> keys = snapshotForWrite();
                out.writeInt(1);
                out.writeInt(keys.size);
                for(String key : keys){
                    out.writeUTF(key);
                }
            }

            @Override
            public void read(DataInput in) throws IOException{
                int version = in.readInt();
                if(version != 1) throw new IOException("Unsupported " + REPLY_SAVE_CHUNK + " chunk version: " + version);
                int count = in.readInt();
                if(count < 0 || count > 65536) throw new IOException("Invalid replied mail count: " + count);
                ObjectSet<String> snapshot = new ObjectSet<>();
                for(int i = 0; i < count; i++){
                    snapshot.add(in.readUTF());
                }
                pendingReplySnapshot = snapshot;
                // 自定义块在地图数据之后读出；下一帧（读档流程已把状态切为 playing）再应用快照。
                Core.app.post(TriInbox::applyPendingReplies);
            }

            @Override
            public void read(DataInput in, int version) throws IOException{
                read(in);
            }

            @Override
            public boolean shouldWrite(){
                return Vars.state != null && (Vars.state.isGame() || pendingReplySnapshot != null);
            }
        });
        Events.on(EventType.WorldLoadEvent.class, e -> applyPendingReplies());
        Events.on(EventType.StateChangeEvent.class, e -> {
            if(e.to == GameState.State.playing) applyPendingReplies();
        });
    }

    /** 写存档时使用当前对局运行状态；调试终端重写菜单状态存档时沿用刚读出的快照。 */
    private static ObjectSet<String> snapshotForWrite(){
        if((Vars.state == null || !Vars.state.isGame()) && pendingReplySnapshot != null){
            return pendingReplySnapshot;
        }
        return saveReplied;
    }

    /** 真正进入世界后应用存档块：有快照则覆盖当前对局回信状态并同步设置页记忆；旧存档则迁移全局记忆。 */
    private static void applyPendingReplies(){
        if(Vars.state == null || !Vars.state.isGame()) return;
        ObjectSet<String> snapshot = pendingReplySnapshot;
        pendingReplySnapshot = null;
        saveReplied.clear();
        if(snapshot != null){
            saveReplied.addAll(snapshot);
            for(TriMail mail : mails){
                if(mail.doc == null || !mail.doc.hasReply()) continue;
                if(saveReplied.contains(mail.key)){
                    Core.settings.put(REPLY_PREFIX + mail.key, true);
                }else{
                    Core.settings.remove(REPLY_PREFIX + mail.key);
                }
            }
        }else{
            for(TriMail mail : mails){
                if(mail.doc != null && mail.doc.hasReply() && Core.settings.getBool(REPLY_PREFIX + mail.key, false)){
                    saveReplied.add(mail.key);
                }
            }
        }
    }

    /** 该邮件是否已回信：游戏内以当前存档块为准；星球界面/主菜单等无存档场景沿用持久设置。 */
    public static boolean isReplied(TriMail mail){
        if(mail == null) return false;
        if(Vars.state != null && Vars.state.isGame()) return saveReplied.contains(mail.key);
        return Core.settings.getBool(REPLY_PREFIX + mail.key, false);
    }

    /** 标记为已回信：当前对局状态立即生效并记入全局设置；写存档时随自定义块固化进存档。 */
    public static void markReplied(TriMail mail){
        if(mail == null) return;
        if(Vars.state != null && Vars.state.isGame()){
            saveReplied.add(mail.key);
        }
        Core.settings.put(REPLY_PREFIX + mail.key, true);
    }

    /** 清除当前对局内已回信状态（供“重置战役信件”按钮立即生效；存档文件在下次保存时更新）。 */
    public static void clearRepliedState(){
        saveReplied.clear();
        pendingReplySnapshot = null;
    }

    // ---------- 已读按钮 ----------

    /** 详情页“已读”按钮是否已被点击置灰（状态持久化记忆）。 */
    public static boolean isReadBtnClicked(TriMail mail){
        return Core.settings.getBool(READBTN_PREFIX + mail.key, false);
    }

    /** 标记“已读”按钮已点击（置灰后记忆；“重置战役信件”按钮会清除该状态）。 */
    public static void markReadBtnClicked(TriMail mail){
        Core.settings.put(READBTN_PREFIX + mail.key, true);
    }

    // ---------- 收到新邮件提示 ----------

    /** 该邮件是否已显示过“收到新邮件”提示。 */
    public static boolean isNotified(TriMail mail){
        return Core.settings.getBool(NOTIFIED_PREFIX + mail.key, false);
    }

    /** 标记已显示提示（持久化，跨会话不重复提示）。 */
    public static void markNotified(TriMail mail){
        Core.settings.put(NOTIFIED_PREFIX + mail.key, true);
    }

    /**
     * 注册“收到新邮件”的地图内提示（在 triangle 主类构造中调用一次）。
     *
     * <p>解锁条件为被动 Boolp（仅在评估时才知道是否满足），故采用轮询：
     * 每帧仅在玩家处于地图内（Vars.state.isGame()）时检查战役剧情邮件，
     * 某封邮件首次满足解锁条件（且该封从未提示过）时弹出黑色信息条
     * （Menus.infoToast），显示 3 秒，并播放原版通知音效（Sounds.uiNotify）。
     * 无条件邮件（always()）不触发提示；已提示状态持久化，避免每封信重复打扰。
     */
    public static void hookNewMailToast(){
        if(newMailHooked) return;
        newMailHooked = true;
        Events.run(EventType.Trigger.update, () -> {
            if(!Vars.state.isGame()) return;

            mailCheckTimer -= Time.delta;
            if(mailCheckTimer > 0f) return;
            mailCheckTimer = 1f;

            for(TriMail m : mails){
                // 只提示战役剧情邮件；会话内已提示过的直接跳过（快路径）
                if(!m.story || notifiedSession.contains(m.key)) continue;
                // 无条件邮件（always()）收到时不触发提示
                if(m.unlocked == TriInbox.always()) continue;
                if(!isUnlocked(m)) continue;
                notifiedSession.add(m.key);
                // 跨会话只提示一次：之前会话已提示过则不再重复
                if(isNotified(m)) continue;
                markNotified(m);
                Menus.infoToast(Core.bundle.get("tri.mail.newmail", "tri.mail.newmail"), 3f);
                Sounds.uiNotify.play();
            }
        });
    }

    /** 未读（已解锁且未读）数量：默认统计战役剧情邮件。 */
    public static int unreadCount(){
        return unreadCount(true);
    }

    /** 未读（已解锁且未读）数量：按类型统计（story=true 剧情 / story=false 资讯）。 */
    public static int unreadCount(boolean story){
        int n = 0;
        for(TriMail m : mails) if(m.story == story && isUnlocked(m) && !isRead(m)) n++;
        return n;
    }

    // ---------- 常用战役进度条件 ----------

    /** 科技树已解锁指定内容（Block / Item / Unit 等）。 */
    public static Boolp tech(UnlockableContent c){
        return () -> c.unlocked();
    }

    /** 已占领指定预设区域。 */
    public static Boolp sectorCaptured(SectorPreset preset){
        return () -> {
            Sector s = sectorOf(preset);
            return s != null && s.info != null && s.info.wasCaptured;
        };
    }

    /** 恒真条件（无条件解锁）。共享单例：新邮件提示据此跳过无条件邮件。 */
    public static final Boolp ALWAYS = () -> true;

    /** 恒真条件（无条件解锁）。 */
    public static Boolp always(){
        return ALWAYS;
    }

    /** 全部条件同时满足。 */
    public static Boolp all(Boolp... conds){
        return () -> {
            for(Boolp b : conds) if(!b.get()) return false;
            return true;
        };
    }

    /** 在赛普罗（Serpulo）行星上查找指定预设对应的区域。 */
    public static Sector sectorOf(SectorPreset preset){
        for(Sector s : Planets.serpulo.sectors){
            if(s.preset == preset) return s;
        }
        return null;
    }
}
