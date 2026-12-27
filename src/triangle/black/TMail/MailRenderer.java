package triangle.black.TMail;

import arc.Core;
import arc.graphics.g2d.TextureRegion;
import arc.scene.ui.Image;
import arc.scene.ui.Label;
import arc.scene.ui.TextButton;
import arc.scene.ui.layout.Table;
import arc.util.Align;

/**
 * 把 {@link MailDoc} 渲染进信件详情卡。
 *
 * <p>调用方负责外层宽度与左右内边距（{@link #CONTENT_WIDTH} 为可用正文宽度）；
 * 本类只按顺序堆放块，并处理图片缩放、附件行与收取按钮。
 */
public final class MailRenderer{

    /** 详情卡正文可用宽度（DETAIL_WIDTH 560 减去左右 12 内边距）。 */
    public static final float CONTENT_WIDTH = 536f;

    private static final float DIVIDER_THICKNESS = TriMailDialog.DIVIDER_THICKNESS;

    private MailRenderer(){}

    public static void render(Table table, TriMail mail){
        render(table, mail, CONTENT_WIDTH, true);
    }

    /** 以指定正文宽度渲染；不显示正文内附件操作按钮时由详情页底部按键接管“接收”。 */
    public static void render(Table table, TriMail mail, float contentWidth, boolean showAttachAction){
        table.top().left();
        MailDoc doc = mail.doc;
        if(doc == null) return;

        for(MailDoc.Block block : doc.blocks){
            switch(block.type){
                case HEADING -> heading(table, block);
                case PARAGRAPH -> paragraph(table, block);
                case BULLET -> bullet(table, block);
                case NUMBER -> number(table, block);
                case QUOTE -> quote(table, block);
                case DIVIDER -> divider(table);
                case IMAGE -> image(table, block, contentWidth);
                case ATTACH -> attach(table, mail, block, showAttachAction);
            }
        }
    }

    private static void heading(Table table, MailDoc.Block block){
        Label label = new Label("[accent]" + block.text);
        label.setWrap(true);
        label.setAlignment(Align.topLeft);
        label.setFontScale(1f + (3 - block.level) * 0.1f);
        table.add(label).growX().pad(10f, 0f, 4f, 0f).row();
    }

    private static void paragraph(Table table, MailDoc.Block block){
        Label label = new Label(block.text);
        label.setWrap(true);
        label.setAlignment(Align.topLeft);
        table.add(label).growX().pad(0f, 0f, 8f, 0f).row();
    }

    private static void bullet(Table table, MailDoc.Block block){
        Label label = new Label("• " + block.text);
        label.setWrap(true);
        label.setAlignment(Align.topLeft);
        table.add(label).growX().padLeft(12f + block.level * 16f).padBottom(4f).row();
    }

    private static void number(Table table, MailDoc.Block block){
        Label label = new Label(block.marker + " " + block.text);
        label.setWrap(true);
        label.setAlignment(Align.topLeft);
        table.add(label).growX().padLeft(12f + block.level * 16f).padBottom(4f).row();
    }

    private static void quote(Table table, MailDoc.Block block){
        Label label = new Label("[lightgray]" + block.text);
        label.setWrap(true);
        label.setAlignment(Align.topLeft);
        table.add(label).growX().padLeft(16f).padBottom(4f).row();
    }

    private static void divider(Table table){
        Image line = TriMailDialog.divider();
        table.add(line).growX().height(DIVIDER_THICKNESS).pad(6f, 0f, 6f, 0f).row();
    }

    private static void image(Table table, MailDoc.Block block, float contentWidth){
        TextureRegion region = MailAssets.get(block.imagePath);
        if(region == null){
            Label missing = new Label("[#FF6666]missing image: " + block.imagePath);
            missing.setWrap(true);
            missing.setAlignment(Align.topLeft);
            table.add(missing).growX().pad(0f, 0f, 8f, 0f).row();
            return;
        }

        float maxWidth = Math.max(1f, contentWidth);
        float width = block.imageWidth > 0f ? Math.min(block.imageWidth, maxWidth) : Math.min(maxWidth, region.width);
        float height = region.width <= 0f ? 0f : width * region.height / region.width;

        Image image = new Image(region);
        table.add(image).size(width, height).pad(4f, 0f, 8f, 0f).row();
    }

    private static void attach(Table table, TriMail mail, MailDoc.Block block, boolean showAttachAction){
        Image line = TriMailDialog.divider();
        table.add(line).growX().height(DIVIDER_THICKNESS).pad(4f, 0f, 4f, 0f).row();

        String title = block.text == null || block.text.isEmpty()
            ? bundle("tri.mail.attachment") : bundle("tri.mail.attachment") + block.text;
        Label label = new Label("[accent]" + title);
        label.setWrap(true);
        label.setAlignment(Align.topLeft);
        table.add(label).growX().pad(4f, 0f, 4f, 0f).row();

        if(!showAttachAction) return;

        boolean done = TriInbox.attachmentCollected(mail);
        boolean usable = done;
        if(!usable && mail.doc != null){
            for(MailDoc.Attachment attachment : mail.doc.attachments){
                if(attachment.script != null && !attachment.script.trim().isEmpty()){
                    usable = true;
                    break;
                }
            }
        }
        usable = usable || MailRegistry.hasAction(mail.key, "collect");

        TextButton collect = new TextButton(done ? bundle("tri.mail.collected") : bundle("tri.mail.collect"));
        if(done || !usable){
            collect.setDisabled(true);
        }
        collect.clicked(() -> {
            if(TriInbox.attachmentCollected(mail)) return;
            if(!TriInbox.collectAttachment(mail)) return;
            collect.setText(bundle("tri.mail.collected"));
            collect.setDisabled(true);
            TriMailDialog.showAttachmentReceipt(mail);
            TriMailDialog.refreshReadState();
        });
        table.add(collect).size(130f, 44f).pad(4f).row();
    }

    private static String bundle(String key){
        return Core.bundle.get(key, key);
    }
}
