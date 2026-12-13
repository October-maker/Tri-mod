package triangle.black.TMail;

import arc.func.Boolp;

/**
 * 一封 TMail：稳定 key + 文档模型 + 战役进度解锁条件 + 归属（剧情 / 资讯）。
 *
 * <p>正文、附件、回信全部来自 {@link MailDoc}（由 md 解析或运行时构造），
 * 本类不再持有裸字符串正文。
 */
public class TriMail{

    /** 唯一标识，用于持久化已读/附件/回信状态（Core.settings 键前缀 + key）。 */
    public final String key;
    /** 发件人（来自文档 front matter）。 */
    public final String sender;
    /** 主题（来自文档 front matter）。 */
    public final String subject;
    /** 文档模型：正文块、附件、回信脚本。 */
    public final MailDoc doc;
    /** 解锁条件：返回 true 表示当前战役进度已解锁该邮件。 */
    public final Boolp unlocked;
    /** 类型：true=战役剧情邮件（战役星球 TMail 显示）；false=模组资讯邮件（主菜单 TMail 显示）。 */
    public final boolean story;

    public TriMail(String key, MailDoc doc, Boolp unlocked, boolean story){
        this.key = key;
        this.doc = doc == null ? new MailDoc(key) : doc;
        this.sender = this.doc.sender;
        this.subject = this.doc.subject;
        this.unlocked = unlocked == null ? TriInbox.ALWAYS : unlocked;
        this.story = story;
    }

    /** 卡片摘要（纯文本单行）。 */
    public String summary(){
        return doc.summary();
    }
}
