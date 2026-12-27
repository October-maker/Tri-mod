package triangle.black.TMail;

import arc.struct.Seq;

/**
 * 一封 TMail 的文档模型。
 *
 * <p>由 {@link MailParser} 解析 {@code src/triangle/content/mails/*.md} 得到；远端资讯则在运行时用
 * {@link #plain(String, String, String, String)} 构造。界面只读该模型，不再接受裸字符串正文。
 */
public class MailDoc{

    /** 正文块类型。 */
    public enum BlockType{
        /** 标题（level 1~3）。 */
        HEADING,
        /** 普通段落（可含硬换行）。 */
        PARAGRAPH,
        /** 无序列表项（level 为缩进深度）。 */
        BULLET,
        /** 有序列表项（marker 为 "1." 等序号前缀，level 为缩进深度）。 */
        NUMBER,
        /** 引用。 */
        QUOTE,
        /** 分割线。 */
        DIVIDER,
        /** 图片。 */
        IMAGE,
        /** 附件块（渲染附件行 + 收取按钮）。 */
        ATTACH
    }

    /** 一个正文块。 */
    public static class Block{
        public final BlockType type;
        /** 文本（已转换为 arc Label markup）。 */
        public String text = "";
        /** 标题级别 / 列表缩进深度。 */
        public int level;
        /** 有序列表的序号前缀（如 "1."）。 */
        public String marker = "";
        /** 图片路径（原样，交由 {@link MailAssets} 解析）。 */
        public String imagePath = "";
        /** 图片指定宽度；&lt;=0 表示按内容宽度自适应。 */
        public float imageWidth;
        /** 图片 alt 文本。 */
        public String alt = "";

        Block(BlockType type){
            this.type = type;
        }
    }

    /** 稳定 id（与 {@link MailRegistry} 的注册 id 一致）。 */
    public final String id;
    public String sender = "";
    public String subject = "";
    public final Seq<Block> blocks = new Seq<>();

    /** 回信正文（null 表示该信没有回信功能）。 */
    public String replyText;
    /** 回信发送脚本（null/空表示走默认 send 动作）。 */
    public String replyScript;
    /** 回信打字机速度（字符/秒）；&lt;=0 使用默认值。 */
    public float replySpeed = -1f;

    /** 附件项：标题、收取脚本与用于收件展示的图片（imagePath 为空表示未指定，显示游戏 ohno 图）。 */
    public static class Attachment{
        public final String title;
        public final String script;
        public final String imagePath;

        Attachment(String title, String script, String imagePath){
            this.title = title == null ? "" : title;
            this.script = script == null ? "" : script;
            this.imagePath = imagePath == null ? "" : imagePath;
        }
    }

    /** 附件标题（null 表示无附件）。 */
    public String attachTitle;
    /** 附件收取脚本（null/空表示走默认 collect 动作）。 */
    public String attachScript;

    /** 全部附件项（按 md 中 attach 块出现顺序；可多组）。 */
    public final Seq<Attachment> attachments = new Seq<>();

    /** when=open 脚本：详情 morph 到位后执行一次。 */
    public String openScript;

    /** 纯文本来源（仅 {@link #plain} 构造的资讯信使用；md 文档为 null）。 */
    public String raw;

    public MailDoc(String id){
        this.id = id;
    }

    public boolean hasReply(){
        return replyText != null;
    }

    public boolean hasAttachment(){
        return !attachments.isEmpty();
    }

    public Block add(Block b){
        blocks.add(b);
        return b;
    }

    public Block heading(int level, String text){
        Block b = new Block(BlockType.HEADING);
        b.level = Math.max(1, Math.min(3, level));
        b.text = text;
        return add(b);
    }

    public Block paragraph(String text){
        Block b = new Block(BlockType.PARAGRAPH);
        b.text = text;
        return add(b);
    }

    public Block bullet(int depth, String text){
        Block b = new Block(BlockType.BULLET);
        b.level = Math.max(0, depth);
        b.text = text;
        return add(b);
    }

    public Block number(int depth, String marker, String text){
        Block b = new Block(BlockType.NUMBER);
        b.level = Math.max(0, depth);
        b.marker = marker;
        b.text = text;
        return add(b);
    }

    public Block quote(String text){
        Block b = new Block(BlockType.QUOTE);
        b.text = text;
        return add(b);
    }

    public Block divider(){
        return add(new Block(BlockType.DIVIDER));
    }

    public Block image(String path, float width, String alt){
        Block b = new Block(BlockType.IMAGE);
        b.imagePath = path;
        b.imageWidth = width;
        b.alt = alt == null ? "" : alt;
        return add(b);
    }

    public Block attach(String title){
        return attach(title, "", "");
    }

    /** 追加一组附件；多组按出现顺序保存在 {@link #attachments}，同时追加对应的正文附件行块。 */
    public Block attach(String title, String script, String imagePath){
        Attachment attachment = new Attachment(title, script, imagePath);
        attachments.add(attachment);
        Block b = new Block(BlockType.ATTACH);
        b.text = attachment.title;
        return add(b);
    }

    /** 卡片摘要：取第一段可读文本，去掉 markdown 与 arc 标记，压成单行。 */
    public String summary(){
        for(Block b : blocks){
            if(b.type == BlockType.DIVIDER || b.type == BlockType.IMAGE || b.type == BlockType.ATTACH) continue;
            String text = clean(b.text);
            if(!text.isEmpty()) return shorten(text);
        }
        return "";
    }

    /** 回信摘要：去掉 markdown 与 arc 标记并压成单行（用于回信缩略卡）。 */
    public String replySummary(){
        return replyText == null ? "" : shorten(clean(replyText));
    }

    /** 纯文本来源（供远端资讯缓存写回）。 */
    public String rawText(){
        return raw == null ? "" : raw;
    }

    /** 运行时构造一封纯文本资讯信：整段正文按一个段落渲染，保留原有换行与 arc 标记。 */
    public static MailDoc plain(String id, String sender, String subject, String text){
        MailDoc doc = new MailDoc(id);
        doc.sender = sender == null ? "" : sender;
        doc.subject = subject == null ? "" : subject;
        doc.raw = text == null ? "" : text;
        doc.paragraph(doc.raw);
        return doc;
    }

    private static String clean(String text){
        if(text == null || text.isEmpty()) return "";
        String out = text.replaceAll("!\\[[^\\]]*\\]\\([^\\)]*\\)", " ");
        out = out.replaceAll("\\[[^\\]]*\\]", "");   // arc 颜色/样式标记
        out = out.replace("**", "").replace("~~", "").replace("`", "");
        out = out.replace("*", "");
        out = out.replace('\n', ' ');
        return out.trim();
    }

    private static String shorten(String text){
        return text.length() <= 120 ? text : text.substring(0, 120) + "…";
    }
}
