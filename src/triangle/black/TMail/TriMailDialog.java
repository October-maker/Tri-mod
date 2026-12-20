package triangle.black.TMail;

import arc.Core;
import arc.files.Fi;
import arc.graphics.Color;
import arc.graphics.Gl;
import arc.graphics.Pixmap;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Lines;
import arc.graphics.gl.FrameBuffer;
import arc.graphics.gl.Shader;
import arc.input.KeyCode;
import arc.math.Interp;
import arc.math.Mathf;
import arc.math.geom.Vec2;
import arc.scene.Action;
import arc.scene.Element;
import arc.scene.actions.Actions;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.style.BaseDrawable;
import arc.scene.style.Drawable;
import arc.scene.ui.Image;
import arc.scene.ui.Label;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextButton;
import arc.scene.ui.layout.Cell;
import arc.scene.ui.layout.Stack;
import arc.scene.ui.layout.Table;
import arc.scene.ui.layout.WidgetGroup;
import arc.struct.FloatSeq;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Log;
import mindustry.gen.Tex;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import triangle.black.TriDraw.TriDrawIcon;
import triangle.black.TriSetting;

/**
 * [调试版] 重写的 TMail 收件箱界面：专门用于确认
 * “content 居中 + 单个卡片按椭圆规则缩放、透明、层次”的效果，并保留缩略卡片点击打开详情页的最小功能。
 *
 * <p>旧的完整版 TriMailDialog 已暂时改名为 {@code TriMailDialog.java.bak} 停用（不参与编译）。
 * 本文件不包含 TmailLogo 动画/显示、详情 morph 动效、回信等逻辑；
 * 只保留旧版被其它类引用的最小静态接口（divider / refreshReadState / inbox / build 等），
 * 因此其它类无需改动即可继续编译。
 *
 * <h3>椭圆规则</h3>
 * <ul>
 *   <li>以屏幕中心为椭圆中心，竖直半轴 {@code a = 屏幕高度 / 2}（椭圆刚好贴住屏幕上下边沿）；</li>
 *   <li>水平半轴 {@code b = a * sqrt(1 - e²)}，由可调离心率 {@link #CARD_ELLIPSE_ECCENTRICITY}（0~1）决定；</li>
 *   <li>卡片中心到屏幕中心的归一化椭圆距离 {@code t = sqrt((dx/b)² + (dy/a)²)}：
 *       t=0 在屏幕正中，t=1 在椭圆边界上（即该方向椭圆的边界距离）；</li>
 *   <li>纵向位置采用摩天轮轿厢投影 {@code y = a·sin(θ)}，{@code θ} 为虚拟弧长 / a；
 *       相邻卡片的屏幕间距与 {@code cos(θ)} 成正比，离屏幕中心越远间距越小；</li>
 *   <li>缩放采用椭圆轮廓非线性曲线 {@code scale = sqrt(1 - t²)}（即 {@code cos(θ)}）：
 *       屏幕中心为 1，椭圆边界处为 0，越靠外收缩越快；</li>
 *   <li>透明度 {@code alpha = clamp(1 - t, 0, 1)}：屏幕中心为 1，椭圆边界处降为 0（完全透明）；</li>
 *   <li>离屏幕中心越远，scale 越小、z-index 越低（越靠下层），透明度越低，从而被离中心近的卡片遮挡。</li>
 * </ul>
 */
public class TriMailDialog{

    // ===== 外部引用所需的最小常量 / 接口（与旧版签名保持一致）=====

    /** TMail 分割线线宽；MailRenderer 复用。 */
    static final float DIVIDER_THICKNESS = 2f;
    static final float SLIDE_IN_DURATION = 0.4f;
    static final float CONTENT_SWEEP_DURATION = 0.2f;

    // ===== 卡片 / 详情尺寸 =====

    /** 缩略卡片基准宽度（已放大，旧版为 480）。 */
    private static final float CARD_WIDTH = 720f;
    /** 缩略卡片基准高度（已放大，旧版为 76）：12 + 48 + 2 + 42 + 12 = 116。 */
    private static final float CARD_HEIGHT = 12f + 48f + DIVIDER_THICKNESS + 42f + 12f;
    /** 卡片行距（小于 CARD_HEIGHT，让相邻卡片重叠；配合远近 z-index 形成近卡遮挡远卡）。 */
    private static final float CARD_ROW_PITCH = 100f;
    /** 相邻卡片的竖直重叠量 = CARD_HEIGHT - CARD_ROW_PITCH。 */
    private static final float CARD_OVERLAP = CARD_HEIGHT - CARD_ROW_PITCH;
    private static final float DETAIL_WIDTH = 560f;

    // ===== 椭圆缩放参数（调试用，直接改这里即可）=====

    /**
     * 椭圆离心率（0~1）。竖直半轴固定为屏幕高度的一半（贴住上下边沿），
     * 水平半轴 b = a * sqrt(1 - e²)：e 越大椭圆越瘦长，e=0 时退化为圆形。
     * 默认 0.75：b/a ≈ 0.66，与参考图实测宽高比一致。
     */
    private static final float CARD_ELLIPSE_ECCENTRICITY = 0.75f;

    /**
     * 卡片列表边缘弧度的缩放增强指数：在原有椭圆缩放 {@code cos(θ)} 的基础上再取幂。
     * 1 为原椭圆；>1 表示越远离屏幕中心收缩越快、列表边沿弧度越明显，
     * 取值 1.2 时与两侧按钮组内边沿的弧度贴合（按 TmailMenu.png 轮廓拟合）。
     */
    private static final float CARD_SCALE_CURVE = 1.6f;

    // ===== 两侧按钮（按 3840x2160 参考图坐标，运行时按屏幕等比缩放）=====

    private static final float SIDE_BUTTON_REF_WIDTH = 3840f;
    private static final float SIDE_BUTTON_REF_HEIGHT = 2160f;

    /**
     * 六个按钮的名称与参考图矩形：{x, y(距顶部), width, height}。
     * 顺序：左列 esc/read/notRead，右列 wasRead/all/re（与贴图资源目录同名）。
     */
    private static final String[] SIDE_BUTTON_NAMES = {"esc", "read", "notRead", "wasRead", "all", "re"};
    private static final float[][] SIDE_BUTTON_RECTS = {
        {1092f, 240f, 440f, 132f},
        {897f, 415f, 512f, 608f},
        {900f, 1095f, 529f, 667f},
        {2330f, 266f, 682f, 665f},
        {2506f, 1001f, 502f, 562f},
        {2410f, 1625f, 426f, 135f}
    };

    // ===== 按钮三层视差参数（沿屏幕中心 → 按钮容器中心的方向排列）=====

    /** -back 背景贴图的透明度：颜色取信件卡片灰底 {@link #CARD_BG_COLOR}，再用透明度减淡拟合。 */
    private static final float BUTTON_BACK_ALPHA = 0.9f;
    /** 常态：-back 在 d 处，-bottom / -ui 已位于其外侧（保持 n>1、m>0，back 为最下层）。 */
    private static final float BUTTON_REST_N = 1.025f;
    private static final float BUTTON_REST_M = 0.01f;
    /** 升起状态（鼠标悬停）：m、n 同时扩大，-bottom / -ui 沿射线进一步向外展开。 */
    private static final float BUTTON_HOVER_N = 1.04f;
    private static final float BUTTON_HOVER_M = 0.02f;
    /** 按下状态：m、n 同时缩小（仍保持 n>1、m>0），-bottom / -ui 向屏幕中心方向收拢。 */
    private static final float BUTTON_PRESS_N = 1.015f;
    private static final float BUTTON_PRESS_M = 0.008f;
    /** m、n 状态切换的平滑速度（越大越跟手）。 */
    private static final float BUTTON_ANIM_SPEED = 14f;

    // ===== “天球”整体透视倾斜参数 =====

    /** 按钮组（两侧按钮层）到达屏幕边缘时的最大倾斜角（度）：保持原来的 ±6°。 */
    private static final float BUTTON_SPHERE_MAX_TILT_DEGREES = 6f;
    /** 内容组（信件列表 / 详情层）到达屏幕边缘时的最大倾斜角（度）：比按钮组更收敛。 */
    private static final float CONTENT_SPHERE_MAX_TILT_DEGREES = 3f;
    /**
     * 透视相机到 UI 平面的距离（相对屏幕短边的倍数）。
     * 越小透视越强、近大远小与梯形收敛越明显；1.1 时 6° 倾斜在两侧按钮处约带来 ±8% 的大小变化。
     */
    private static final float SPHERE_CAMERA_DISTANCE_FACTOR = 1.1f;
    /** 倾斜跟随鼠标的平滑速度（越大越跟手）。 */
    private static final float SPHERE_TILT_SMOOTH_SPEED = 10f;

    // ===== 旧版外部引用所需的静态成员（TriMailRefreshController 等会读取）=====

    static BaseDialog inbox;
    static Table lastContent;
    /** 当前打开的详情根节点（无详情时为 null）；供 TriMailRefreshController 判断是否有详情打开。 */
    static Table activeDetail;
    /** 调试版没有“获取最新资讯”按钮，恒为 null；保留字段供 TriMailRefreshController 编译引用。 */
    static TextButton latestInfoButton;
    static boolean storyScope = true;
    /** 调试版没有退出动画，恒为 false；保留字段供 TriMailRefreshController 编译引用。 */
    static boolean exitAnimating;

    private static TriBlurBackground blur;
    private static MailList listTable;
    /** 内容层（信件列表 + 详情页），位于按钮层之下，同属内容/按钮大组。 */
    private static Stack contentLayer;
    /** 两侧按钮的覆盖层，与内容层同属一个大组并位于其上。 */
    private static ButtonLayer sideButtonLayer;
    /** 内容层 + 按钮层的整体大组；内容层与按钮层分别包装在各自的 SphereGroup 中，倾斜程度互相独立。 */
    private static Stack pageGroup;
    /** 内容层（信件列表 + 详情）的透视倾斜容器。 */
    private static SphereGroup contentSphere;
    /** 两侧按钮层的透视倾斜容器（叠在内容层之上）。 */
    private static SphereGroup buttonSphere;
    private static float animSpeed = 1f;

    /** 当前 content 中的全部卡片，按创建顺序记录；绘制时据此计算 z-index 排行。 */
    private static final Seq<MailCard> cardNodes = new Seq<>();
    /** 发件人 Label 引用：refreshReadState() 时局部更新未读高亮。 */
    private static final ObjectMap<TriMail, Label> senderLabels = new ObjectMap<>();
    /** 各按钮 -back 实心贴图的不透明像素掩码缓存（用于精确判定框）。 */
    private static final ObjectMap<String, ButtonMask> buttonMasks = new ObjectMap<>();
    /** 复用的临时坐标，避免每帧分配。 */
    private static final Vec2 tmpCardCenter = new Vec2();

    private TriMailDialog(){}

    // ===== 基础工具 =====

    private static float anim(float seconds){
        return seconds / animSpeed;
    }

    static Action moveTo(float x, float y, float seconds, Interp interp){
        return Actions.moveTo(x, y, anim(seconds), interp);
    }

    /**
     * TMail 的分割线元素：一行灰色横线。
     *
     * <p>{@code Tex.whiteui} 由单元格 growX 拉伸成一条 {@link #DIVIDER_THICKNESS} 高的纯色横线，
     * 颜色为 {@link Color#gray}。MailRenderer 也复用本方法。
     */
    static Image divider(){
        Image line = new Image(Tex.whiteui);
        line.setColor(Color.gray);
        return line;
    }

    static String bundle(String key){
        return Core.bundle.get(key, key);
    }

    /**
     * 始终隐藏滚动条：复制一份 ScrollPaneStyle，把滚动条贴图换成一个零尺寸、什么都不画的 Drawable。
     *
     * <p>不能直接把滚动条字段置为 null：ScrollPane.layout 在需要纵向滚动时会直接调用
     * vScrollKnob.getMinWidth()，null 会抛 NPE，导致整个滚动区域不布局、不绘制、也无法滚动。
     */
    private static void hideScrollBars(ScrollPane scroll){
        Drawable invisible = new BaseDrawable();
        ScrollPane.ScrollPaneStyle style = new ScrollPane.ScrollPaneStyle(scroll.getStyle());
        style.hScroll = invisible;
        style.hScrollKnob = invisible;
        style.vScroll = invisible;
        style.vScrollKnob = invisible;
        scroll.setStyle(style);
        scroll.setFadeScrollBars(true);
    }

    /** 卡片背景缓存：圆角灰底 + 随卡片透明度一起淡出的白色圆角描边。 */
    private static Drawable cardBg;
    /** 卡片灰底颜色（乘上卡片当前 alpha 后绘制）。 */
    private static final Color CARD_BG_COLOR = Color.valueOf("3C3C3C");

    /**
     * 卡片背景：先用纯色贴图铺 gray 底色，再画白色圆角描边。
     * 描边颜色沿用当前 Draw 颜色（Table.drawBackground 已设置成卡片 color * parentAlpha），
     * 这样卡片越远越透明时，描边也会一起淡出，而不是像 whiteOutlined 那样始终保持纯白。
     */
    private static Drawable cardBackground(){
        if(cardBg == null){
            cardBg = new BaseDrawable(){
                @Override
                public void draw(float x, float y, float width, float height){
                    Color cur = Draw.getColor();
                    float r = cur.r, g = cur.g, b = cur.b, a = cur.a;
                    // 显式铺一层灰色底（用纯白贴图按灰色调色，保证一定可见）
                    Draw.color(CARD_BG_COLOR.r * r, CARD_BG_COLOR.g * g, CARD_BG_COLOR.b * b, a);
                    Tex.whiteui.draw(x, y, width, height);
                    Draw.color(r, g, b, a);
                    Lines.stroke(2.5f);
                    roundRectStroke(x, y, width, height, 8f);
                    Draw.color(r, g, b, a);
                }
            };
        }
        return cardBg;
    }

    /** 绘制圆角矩形描边（与 TriDrawIcon.whiteOutlined 的圆角描边一致）。 */
    private static void roundRectStroke(float x, float y, float w, float h, float r){
        r = Math.min(r, Math.min(w, h) / 2f);
        int segs = 8;
        FloatSeq pts = new FloatSeq();
        addArc(pts, x + w - r, y + r, r, 270f, 360f, segs);
        addArc(pts, x + w - r, y + h - r, r, 0f, 90f, segs);
        addArc(pts, x + r, y + h - r, r, 90f, 180f, segs);
        addArc(pts, x + r, y + r, r, 180f, 270f, segs);
        Lines.polyline(pts, true);
    }

    private static void addArc(FloatSeq pts, float cx, float cy, float r, float a0, float a1, int segs){
        for(int i = 0; i <= segs; i++){
            float a = Mathf.lerp(a0, a1, i / (float)segs);
            pts.add(cx + Mathf.cosDeg(a) * r);
            pts.add(cy + Mathf.sinDeg(a) * r);
        }
    }

    // ===== 打开 / 关闭入口 =====

    /** 打开战役剧情收件箱（调试版：不播放 TmailLogo 动画，直接构建居中 content）。 */
    public static void show(){
        showWithIntro(true);
    }

    /** 打开战役剧情收件箱（调试版：不播放 TmailLogo 动画）。 */
    public static void showWithIntro(){
        showWithIntro(true);
    }

    /**
     * 调试版入口：TmailLogo 入场动画与显示全部停用，直接显示收件箱窗口并构建居中的 content。
     *
     * @param story true=战役剧情邮件；false=模组资讯邮件
     */
    public static void showWithIntro(boolean story){
        if(Core.scene == null){
            show(story);
            return;
        }
        if(inbox != null && inbox.isShown()){
            show(story);
            return;
        }

        TriSetting.pauseGameForTmail();
        openInbox(story);
        // 调试版：原本这里调用 playLogoIntro(story)，现直接构建居中 content
        build(inbox);
    }

    public static void show(boolean story){
        TriSetting.pauseGameForTmail();
        openInbox(story);
        build(inbox);
    }

    /** 创建并显示收件箱空壳（毛玻璃背景 + 标题 + 关闭按钮），不构建 content。 */
    private static void openInbox(boolean story){
        storyScope = story;
        animSpeed = TriSetting.tmailAnimMultiplier();

        if(inbox == null){
            inbox = new BaseDialog("");
            inbox.addCloseButton();
            inbox.hidden(() -> {
                TriSetting.resumeGameAfterTmail();
                exitAnimating = false;
                if(activeDetail != null){
                    activeDetail.remove();
                    activeDetail = null;
                }
                if(blur != null){
                    blur.remove();
                    blur = null;
                }
                removeSideButtons();
                disposePageGroup();
                contentLayer = null;
                cardNodes.clear();
                senderLabels.clear();
                listTable = null;
            });
        }
        inbox.title.setText(story ? bundle("tri.mail.title") : bundle("tri.modinfo.title"));
        inbox.cont.setLayoutEnabled(true);

        if(blur == null || !blur.hasParent()){
            blur = new TriBlurBackground();
            Core.scene.add(blur);
        }

        clearPage();
        inbox.show();
    }

    // ===== content 构建 =====

    /** 清空页面内的 content（以及卡片引用）。 */
    static void clearPage(){
        cardNodes.clear();
        senderLabels.clear();
        listTable = null;
        contentLayer = null;
        disposePageGroup();
        removeSideButtons();
        TriMailRefreshController.clearLoadingReference();
        if(inbox != null){
            inbox.cont.clearChildren();
        }
        lastContent = null;
    }

    /** 释放内容/按钮大组及其两个倾斜容器的离屏缓冲，避免重建界面或关闭时残留 FBO。 */
    private static void disposePageGroup(){
        if(contentSphere != null){
            contentSphere.disposeFbo();
            contentSphere = null;
        }
        if(buttonSphere != null){
            buttonSphere.disposeFbo();
            buttonSphere = null;
        }
        pageGroup = null;
    }

    /** 模组卸载时释放静态倾斜 shader（由主类 DisposeEvent 调用）。 */
    public static void disposeRenderResources(){
        SphereGroup.disposeShader();
    }

    /** 重建收件箱内容：所有已解锁邮件以单列卡片列表展示，整个 content 居中于屏幕。 */
    static void build(BaseDialog dlg){
        TriMailRefreshController.removeLoading();
        clearPage();
        Seq<TriMail> all = TriInbox.unlocked(storyScope);
        rebuildContent(dlg, all);
        if(!storyScope) TriModInfo.refreshIfStale();
    }

    private static void rebuildContent(BaseDialog dlg, Seq<TriMail> all){
        cardNodes.clear();
        senderLabels.clear();

        Table content = new Table();
        content.center();

        // 竖直向下的邮件列表：自定义 WidgetGroup 容器（不走 Table/Cell 的固定尺寸约束，卡片可动态改长宽）
        MailList list = new MailList();
        if(all.isEmpty()){
            list.setEmptyLabel(new Label("[#7f8c8d]" + bundle("tri.mail.empty")));
        }else{
            for(TriMail m : all){
                list.addCard(card(m));
            }
        }

        ScrollPane scroll = new ScrollPane(list);
        scroll.setScrollingDisabled(true, false);
        scroll.setOverscroll(false, false);
        hideScrollBars(scroll);
        content.add(scroll).grow().pad(4);
        listTable = list;

        // 不要在这里冻结 content 布局或手动定位：
        // inbox.show() 同帧时 Dialog 尚未完成 fillParent 布局，dlg.cont 仍可能是 pack 阶段的 0 高度，
        // 此时 validate 后冻结布局会让 ScrollPane 永远停在 0 尺寸（内容不可见且无法滚动）。
        // 让 content 始终由父容器的 grow() 正常布局，ScrollPane 会自动跟随视口尺寸。
        //
        // 内容组 + 按钮组合并为一个大组（Stack）：内容层在下、按钮层在上。
        // 详情页挂到内容层里，因此详情被打开时也只会在按钮层之下，不会盖住两侧按钮。
        Stack contentStack = new Stack();
        contentStack.add(content);
        contentLayer = contentStack;

        // 内容层与按钮层分别包进各自的 SphereGroup：倾斜程度独立（内容 3°、按钮 6°），
        // 再由外层普通 Stack 组合，保证按钮层始终绘制/命中在内容层之上。
        SphereGroup cSphere = new SphereGroup(CONTENT_SPHERE_MAX_TILT_DEGREES);
        cSphere.add(contentStack);

        SphereGroup bSphere = new SphereGroup(BUTTON_SPHERE_MAX_TILT_DEGREES);
        bSphere.add(buildSideButtons());

        Stack group = new Stack();
        group.touchable = Touchable.childrenOnly;
        group.add(cSphere);
        group.add(bSphere);
        contentSphere = cSphere;
        buttonSphere = bSphere;
        pageGroup = group;
        dlg.cont.add(group).grow();
        lastContent = content;
    }

    /** 创建一张独立的缩略卡片 Table。 */
    private static MailCard card(TriMail mail){
        MailCard card = new MailCard(mail);
        cardNodes.add(card);
        senderLabels.put(mail, card.senderLabel);
        return card;
    }

    // ===== 详情页（无动效）=====

    /** 立即打开某封邮件的详情页（不做过渡动效）：只显示居中详情卡片，不创建背景、不拦截空白处点击。 */
    private static void openDetail(TriMail mail){
        if(Core.scene == null) return;
        closeDetail();

        // 打开即标记已读，并刷新卡片发件人高亮
        TriInbox.markRead(mail);
        refreshReadState();

        // 居中容器：空白区域不拦截点击，由后续统一的背景实例负责背景与点击拦截；
        // 详情卡片本身接收触摸，避免点卡片时穿透到下方列表。
        Table root = new Table();
        root.touchable = Touchable.childrenOnly;
        root.center();

        if(contentLayer != null && contentLayer.parent != null){
            contentLayer.add(root);
        }else{
            Core.scene.root.addChild(root);
            root.setFillParent(true);
        }

        Table detailCard = new Table();
        detailCard.touchable = Touchable.enabled;
        detailCard.background(TriDrawIcon.whiteOutlined(Styles.grayPanel));
        buildDetailContent(detailCard, mail, TriMailDialog::closeDetail);
        root.add(detailCard).width(DETAIL_WIDTH);

        activeDetail = root;

        // when=open 脚本：无 morph 动效，打开即执行
        if(mail.doc != null) MailScript.run(mail.key, mail.doc.openScript);
    }

    /** 立即关闭当前详情页（无动效）：移除详情容器并刷新卡片已读状态。 */
    private static void closeDetail(){
        if(activeDetail != null){
            activeDetail.clearActions();
            activeDetail.remove();
            activeDetail = null;
        }
        refreshReadState();
    }

    /** 构建信件详情内容：标题 + 关闭按钮、发件人、分割线、正文/附件、底部“已读”按钮。 */
    private static void buildDetailContent(Table content, TriMail mail, Runnable onExit){
        content.top().left();

        // 顶部：标题（左）+ 关闭按钮 ×（右）
        Table head = new Table();
        head.left();
        head.add("[accent]" + mail.subject).left().growX();
        TextButton close = new TextButton("×");
        close.clicked(() -> {
            if(onExit != null) onExit.run();
        });
        head.add(close).size(56f, 48f).pad(8);
        content.add(head).growX().pad(12).row();

        content.add("[accent]" + mail.sender).left().growX().pad(12).row();

        // 分割线：发件人与正文之间
        Image divider = divider();
        content.add(divider).growX().height(DIVIDER_THICKNESS).padLeft(12).padRight(12).row();

        // 正文：交给 MailRenderer 逐块渲染（标题/段落/列表/引用/分割线/图片/附件）
        Table body = new Table();
        body.top().left();
        MailRenderer.render(body, mail);

        // 用临时父表量出正文在固定宽度下的自然高度；超高时套 ScrollPane，避免撑破详情卡
        Table probe = new Table();
        probe.top().left();
        probe.add(body).width(DETAIL_WIDTH - 24f);
        probe.setWidth(DETAIL_WIDTH);
        probe.validate();
        float bodyHeight = Math.max(body.getPrefHeight(), Math.max(body.getHeight(), probe.getPrefHeight()));

        float maxBody = Math.max(160f, Core.graphics.getHeight() - 340f);
        if(bodyHeight > maxBody){
            ScrollPane pane = new ScrollPane(body);
            pane.setScrollingDisabled(true, false);
            pane.setOverscroll(false, false);
            pane.setFadeScrollBars(false);
            content.add(pane).growX().height(maxBody).pad(8f, 12f, 2f, 12f).row();
        }else{
            content.add(body).left().top().growX().pad(8f, 12f, 2f, 12f).row();
        }

        // 底部“已读”按钮：按下后置灰并关闭详情
        TextButton readBtn = new TextButton(bundle("tri.mail.back"));
        if(TriInbox.isReadBtnClicked(mail)){
            readBtn.setDisabled(true);
            readBtn.getLabel().setColor(Color.gray);
        }
        readBtn.clicked(() -> {
            TriInbox.markReadBtnClicked(mail);
            readBtn.setDisabled(true);
            readBtn.getLabel().setColor(Color.gray);
            if(onExit != null) onExit.run();
        });
        content.add(readBtn).size(100f, 50f).pad(10);
    }

    // ===== 旧版外部调用的状态刷新接口 =====

    /** 仅刷新已读状态：更新已存在卡片的发件人高亮（MailRenderer 收取附件后会调用）。 */
    static void refreshReadState(){
        if(inbox == null || !inbox.isShown()) return;
        for(ObjectMap.Entry<TriMail, Label> e : senderLabels){
            TriMail m = e.key;
            Label lbl = e.value;
            lbl.setText(TriInbox.isRead(m) ? m.sender : "[accent]" + m.sender);
        }
    }

    /** 远端资讯刷新开始：委托旧刷新控制器处理过渡与加载提示。 */
    public static void onModInfoRefreshStarted(boolean forced){
        TriMailRefreshController.onRefreshStarted(forced);
    }

    /** 远端资讯刷新结束（成功或失败）：恢复按钮。 */
    public static void onModInfoRefreshFinished(){
        TriMailRefreshController.onRefreshFinished();
    }

    /** 手动刷新失败时给出明确反馈；自动刷新失败只记录日志。 */
    public static void onModInfoRefreshFailed(){
        TriMailRefreshController.onRefreshFailed();
    }

    /** 远端资讯已替换：只在模组资讯页且没有打开的详情时重建列表。 */
    public static void onModInfoUpdated(){
        TriMailRefreshController.onUpdated();
    }

    // ===== “天球”整体 3D 透视倾斜 =====

    private static Shader sphereShader;
    private static boolean sphereShaderFailed;

    private static final String SPHERE_TILT_VERT =
        "attribute vec4 a_position;\n" +
        "attribute vec2 a_texCoord0;\n" +
        "varying vec2 v_texCoord0;\n" +
        "void main(){\n" +
        "  v_texCoord0 = a_texCoord0;\n" +
        "  gl_Position = a_position;\n" +
        "}\n";

    /**
     * 透视反算 shader：把最终屏幕像素通过逆透视映射回 FBO 中的原始 UI 坐标再采样。
     * 相当于把内容层 + 按钮层所在的平面绕屏幕中心做 yaw（左右）/ pitch（上下）旋转，
     * 并放在距离为 u_camDist 的透视相机前，产生真正的近大远小梯形收敛。
     */
    private static final String SPHERE_TILT_FRAG =
        "uniform sampler2D u_texture;\n" +
        "uniform float u_sw;\n" +
        "uniform float u_sh;\n" +
        "uniform float u_camDist;\n" +
        "uniform float u_r00;\n" +
        "uniform float u_r01;\n" +
        "uniform float u_r10;\n" +
        "uniform float u_r11;\n" +
        "uniform float u_r20;\n" +
        "uniform float u_r21;\n" +
        "varying vec2 v_texCoord0;\n" +
        "void main(){\n" +
        "  vec2 p = (v_texCoord0 - 0.5) * vec2(u_sw, u_sh);\n" +
        "  float k = 1.0 / u_camDist;\n" +
        "  float m00 = u_r00 + p.x * u_r20 * k;\n" +
        "  float m01 = u_r01 + p.x * u_r21 * k;\n" +
        "  float m10 = u_r10 + p.y * u_r20 * k;\n" +
        "  float m11 = u_r11 + p.y * u_r21 * k;\n" +
        "  float det = m00 * m11 - m01 * m10;\n" +
        "  vec2 q = vec2((m11 * p.x - m01 * p.y) / det,\n" +
        "                (-m10 * p.x + m00 * p.y) / det);\n" +
        "  vec2 uv = q / vec2(u_sw, u_sh) + 0.5;\n" +
        "  if(uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) discard;\n" +
        // FBO 以独立 alpha 混合得到预乘颜色，这里直接输出并用 ONE / ONE_MINUS_SRC_ALPHA 叠回屏幕
        "  gl_FragColor = texture2D(u_texture, uv);\n" +
        "}\n";

    private static Shader sphereShader(){
        if(sphereShader == null && !sphereShaderFailed){
            try{
                sphereShader = new Shader(SPHERE_TILT_VERT, SPHERE_TILT_FRAG);
            }catch(Throwable t){
                sphereShaderFailed = true;
                Log.err("TMail sphere tilt shader failed: " + t);
            }
        }
        return sphereShader;
    }

    /**
     * 单层（内容层或按钮层）的透视倾斜容器：
     * <ul>
     *   <li>把本层先画到与屏幕等大的 FBO，再用透视 shader 做整体 3D 倾斜并贴回屏幕；</li>
     *   <li>鼠标相对屏幕中心的方向决定倾斜方向，距离决定倾斜程度（上限由构造参数 maxTiltDegrees 决定）；</li>
     *   <li>鼠标向右/上移动时，对应方向的内容向玩家前倾（近大远小）；</li>
     *   <li>倾斜值平滑跟随；鼠标移出窗口或窗口无指针时平滑回正；</li>
     *   <li>hit() 用本层自己的逆透视映射把命中点还原到未倾斜坐标，保证卡片、详情、按钮、滚动都还能正常点。</li>
     * </ul>
     */
    private static class SphereGroup extends Stack{
        private final float maxTiltDegrees;
        private FrameBuffer fbo;
        private int fboWidth, fboHeight;
        private float targetYaw, targetPitch;
        private float yaw, pitch;
        private final Vec2 tmp = new Vec2();

        SphereGroup(float maxTiltDegrees){
            this.maxTiltDegrees = maxTiltDegrees;
            touchable = Touchable.childrenOnly;
        }

        @Override
        public void act(float delta){
            super.act(delta);
            updateTilt(delta);
        }

        /** 根据鼠标相对屏幕中心的方向与距离更新目标倾斜角，并平滑逼近。 */
        private void updateTilt(float delta){
            float sw = Core.graphics.getWidth(), sh = Core.graphics.getHeight();
            targetYaw = 0f;
            targetPitch = 0f;
            if(sw > 0f && sh > 0f && Core.input != null){
                int mx = Core.input.mouseX(), my = Core.input.mouseY();
                // 指针在窗口内才驱动倾斜；离开窗口时目标为 0，自动回正
                if(mx >= 0 && my >= 0 && mx <= sw && my <= sh){
                    float nx = Mathf.clamp((mx - sw / 2f) / (sw / 2f), -1f, 1f);
                    float ny = Mathf.clamp((my - sh / 2f) / (sh / 2f), -1f, 1f);
                    float len = (float)Math.sqrt(nx * nx + ny * ny);
                    if(len > 0.0001f){
                        // 径向距离超过 1 后只保留方向不再增大，保证最大总倾斜角不超过本层的 maxTiltDegrees
                        float amount = Math.min(1f, len);
                        float dirX = nx / len, dirY = ny / len;
                        float maxRad = (float)Math.toRadians(maxTiltDegrees);
                        float angle = maxRad * amount;
                        // 鼠标向右 → yaw 为负，使右侧内容 Z 增大（靠近相机）；
                        // 鼠标向上 → pitch 为正，使上方内容 Z 增大（靠近相机）。
                        targetYaw = -angle * dirX;
                        targetPitch = angle * dirY;
                    }
                }
            }
            if(delta <= 0f) return;
            float t = 1f - (float)Math.exp(-SPHERE_TILT_SMOOTH_SPEED * delta);
            yaw = Mathf.lerp(yaw, targetYaw, t);
            pitch = Mathf.lerp(pitch, targetPitch, t);
            if(Math.abs(yaw - targetYaw) < 0.00002f) yaw = targetYaw;
            if(Math.abs(pitch - targetPitch) < 0.00002f) pitch = targetPitch;
        }

        private boolean isTilted(){
            return Math.abs(yaw) > 0.0001f || Math.abs(pitch) > 0.0001f;
        }

        private float cameraDistance(){
            float sw = Core.graphics.getWidth(), sh = Core.graphics.getHeight();
            return Math.max(1f, Math.min(sw, sh) * SPHERE_CAMERA_DISTANCE_FACTOR);
        }

        @Override
        public void draw(){
            validate();
            float sw = Core.graphics.getWidth(), shH = Core.graphics.getHeight();
            Shader sh = sphereShader();
            if(sw <= 0f || shH <= 0f || sh == null || !isTilted()){
                // 无倾斜（或 shader 创建失败 / 窗口不可见）时直接走原渲染路径，保持文字最清晰
                super.draw();
                return;
            }

            int fw = Math.max(1, Core.graphics.getBackBufferWidth());
            int fh = Math.max(1, Core.graphics.getBackBufferHeight());
            if(fbo == null || fboWidth != fw || fboHeight != fh){
                disposeFbo();
                fbo = new FrameBuffer(Pixmap.Format.rgba8888, fw, fh, false);
                fboWidth = fw;
                fboHeight = fh;
            }

            // 1) 整组先画到透明 FBO（独立 alpha 累积，避免半透明元素 alpha 被平方衰减）
            Draw.flush();
            fbo.begin(Color.clear);
            Gl.blendFuncSeparate(Gl.srcAlpha, Gl.oneMinusSrcAlpha, Gl.one, Gl.oneMinusSrcAlpha);
            super.draw();
            fbo.end();
            Gl.blendFunc(Gl.srcAlpha, Gl.oneMinusSrcAlpha);

            // 2) 用透视 shader 把 FBO 贴回屏幕；shader 内完成逆透视采样
            float cy = (float)Math.cos(yaw), sy = (float)Math.sin(yaw);
            float cp = (float)Math.cos(pitch), sp = (float)Math.sin(pitch);
            Draw.flush();
            sh.bind();
            sh.setUniformf("u_sw", sw);
            sh.setUniformf("u_sh", shH);
            sh.setUniformf("u_camDist", cameraDistance());
            // R = R_y(yaw) * R_x(pitch)，作用于平面点 (X, Y, 0)
            sh.setUniformf("u_r00", cy);
            sh.setUniformf("u_r01", sy * sp);
            sh.setUniformf("u_r10", 0f);
            sh.setUniformf("u_r11", cp);
            sh.setUniformf("u_r20", -sy);
            sh.setUniformf("u_r21", cy * sp);
            // FBO 是预乘 alpha：用 ONE / ONE_MINUS_SRC_ALPHA 直接叠回屏幕，避免半透明描边变暗
            Gl.blendFuncSeparate(Gl.one, Gl.oneMinusSrcAlpha, Gl.one, Gl.oneMinusSrcAlpha);
            Draw.blit(fbo, sh);
            Gl.blendFunc(Gl.srcAlpha, Gl.oneMinusSrcAlpha);
        }

        /**
         * 命中检测：先把指针位置从“倾斜后的屏幕坐标”逆透视还原为“未倾斜 UI 坐标”，
         * 再交给正常的 Group.hit 流程，使卡片点击、按钮悬停/按下、滚动拖拽与倾斜后的画面一致。
         */
        @Override
        public Element hit(float x, float y, boolean touchable){
            if(!visible) return null;
            float sw = Core.graphics.getWidth(), sh = Core.graphics.getHeight();
            if(isTilted() && sw > 0f && sh > 0f && sphereShader() != null){
                tmp.set(x, y);
                localToStageCoordinates(tmp);
                float px = tmp.x - sw / 2f;
                float py = tmp.y - sh / 2f;

                float cy = (float)Math.cos(yaw), sy = (float)Math.sin(yaw);
                float cp = (float)Math.cos(pitch), sp = (float)Math.sin(pitch);
                float r00 = cy, r01 = sy * sp, r10 = 0f, r11 = cp, r20 = -sy, r21 = cy * sp;
                float k = 1f / cameraDistance();
                float m00 = r00 + px * r20 * k;
                float m01 = r01 + px * r21 * k;
                float m10 = r10 + py * r20 * k;
                float m11 = r11 + py * r21 * k;
                float det = m00 * m11 - m01 * m10;
                if(Math.abs(det) > 0.00001f){
                    float qx = (m11 * px - m01 * py) / det;
                    float qy = (-m10 * px + m00 * py) / det;
                    tmp.set(qx + sw / 2f, qy + sh / 2f);
                    stageToLocalCoordinates(tmp);
                    x = tmp.x;
                    y = tmp.y;
                }
            }
            return super.hit(x, y, touchable);
        }

        void disposeFbo(){
            if(fbo != null){
                fbo.dispose();
                fbo = null;
            }
            fboWidth = 0;
            fboHeight = 0;
        }

        @Override
        public boolean remove(){
            disposeFbo();
            return super.remove();
        }

        static void disposeShader(){
            if(sphereShader != null){
                sphereShader.dispose();
                sphereShader = null;
            }
            sphereShaderFailed = false;
        }
    }

    // ===== 两侧按钮（back + bottom + ui 合为一组）=====

    /** -back 实心贴图的像素掩码：true 表示该像素不透明（属于按钮形状）。 */
    private static class ButtonMask{
        final int width, height;
        final boolean[] solid;

        ButtonMask(int width, int height, boolean[] solid){
            this.width = width;
            this.height = height;
            this.solid = solid;
        }

        /** 掩码坐标：x 向右，y 向下（与 Pixmap 行序一致）。 */
        boolean solidAt(int x, int y){
            return x >= 0 && y >= 0 && x < width && y < height && solid[y * width + x];
        }
    }

    /** 读取并缓存某个按钮的 -back 实心掩码；用于建立贴合实心外形的按钮判定框。 */
    private static ButtonMask loadButtonMask(String name){
        if(buttonMasks.containsKey(name)) return buttonMasks.get(name);
        ButtonMask mask = null;
        try{
            Fi file = TriDrawIcon.uiFile("Tmail/" + name + "/" + name + "-back");
            if(file != null){
                Pixmap pixmap = new Pixmap(file);
                try{
                    int w = pixmap.getWidth(), h = pixmap.getHeight();
                    boolean[] solid = new boolean[w * h];
                    for(int y = 0; y < h; y++){
                        for(int x = 0; x < w; x++){
                            solid[y * w + x] = pixmap.getA(x, y) >= 128;
                        }
                    }
                    mask = new ButtonMask(w, h, solid);
                }finally{
                    pixmap.dispose();
                }
            }
        }catch(Throwable ignored){
            // 贴图读取失败时退回矩形判定，不影响界面运行
        }
        buttonMasks.put(name, mask);
        return mask;
    }

    /**
     * 单个侧边按钮：一个 {@link Stack} 组，依次绘制 -back（减淡背景）、-bottom（底/描边）、-ui（图标）。
     *
     * <p>三层中心都落在“屏幕中心 → 按钮容器中心”的射线上：
     * 设容器中心距屏幕中心为 d，则 -back 中心在 d 处，-bottom 中心在 n*d 处，
     * -ui 中心在 (n+m)*d 处。常态、悬停（升起）、按下三种状态均满足 n>1、m>0，
     * 且大小顺序为 按下 < 常态 < 悬停。
     *
     * <p>判定框基于 -back 实心贴图：从半径 d 到 n*d 的整段射线扫掠区域（即 -back 轮廓从容器中心
     * 沿射线平移到 -bottom 中心所覆盖的并集）都属于该按钮的可交互位置。
     */
    private static class SideButton extends Stack{
        final Image back;
        final Image bottom;
        final Image ui;
        final ButtonMask mask;
        final Vec2 tmp = new Vec2();
        boolean hovered;
        boolean pressed;
        float n = BUTTON_REST_N;
        float m = BUTTON_REST_M;

        SideButton(String name){
            mask = loadButtonMask(name);
            back = new Image(TriDrawIcon.tex("Tmail/" + name + "/" + name + "-back"));
            bottom = new Image(TriDrawIcon.tex("Tmail/" + name + "/" + name + "-bottom"));
            ui = new Image(TriDrawIcon.tex("Tmail/" + name + "/" + name + "-ui"));
            // -back 使用信件卡片灰底色填充，并靠透明度减淡，使其观感与卡片背景灰相近
            back.setColor(CARD_BG_COLOR.r, CARD_BG_COLOR.g, CARD_BG_COLOR.b, BUTTON_BACK_ALPHA);
            add(back);
            add(bottom);
            add(ui);
            touchable = Touchable.enabled;

            addListener(new InputListener(){
                @Override
                public void enter(InputEvent event, float x, float y, int pointer, Element fromActor){
                    hovered = true;
                }

                @Override
                public void exit(InputEvent event, float x, float y, int pointer, Element toActor){
                    hovered = false;
                }

                @Override
                public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode code){
                    if(pointer != 0) return false;
                    pressed = true;
                    return true;
                }

                @Override
                public void touchUp(InputEvent event, float x, float y, int pointer, KeyCode code){
                    if(pointer == 0) pressed = false;
                }
            });
        }

        @Override
        public void act(float delta){
            super.act(delta);
            if(updateAnim(delta)){
                invalidate();
            }
        }

        /** 根据悬停/按下状态平滑更新 n、m；有变化时返回 true 触发重新布局三层贴图。 */
        private boolean updateAnim(float delta){
            float targetN = pressed ? BUTTON_PRESS_N : hovered ? BUTTON_HOVER_N : BUTTON_REST_N;
            float targetM = pressed ? BUTTON_PRESS_M : hovered ? BUTTON_HOVER_M : BUTTON_REST_M;
            if(Math.abs(n - targetN) < 0.0001f && Math.abs(m - targetM) < 0.0001f){
                boolean changed = n != targetN || m != targetM;
                n = targetN;
                m = targetM;
                return changed;
            }
            float t = Math.min(1f, delta * BUTTON_ANIM_SPEED);
            n = Mathf.lerp(n, targetN, t);
            m = Mathf.lerp(m, targetM, t);
            if(Math.abs(n - targetN) < 0.0005f) n = targetN;
            if(Math.abs(m - targetM) < 0.0005f) m = targetM;
            return true;
        }

        @Override
        public Element hit(float x, float y, boolean touchable){
            if(!visible) return null;
            if(touchable && this.touchable != Touchable.enabled) return null;
            return hitButton(x, y) ? this : null;
        }

        /**
         * 基于 -back 实心贴图掩码的判定：从半径 d 到 n*d 的整段扫掠区域都算命中。
         * 即把点依次反向平移 (n-1)*射线向量 的 0~1 倍，只要任一位置落在 back 形状内就算命中。
         */
        private boolean hitButton(float x, float y){
            float w = getWidth(), h = getHeight();
            if(w <= 0f || h <= 0f) return false;

            tmp.set(Core.graphics.getWidth() / 2f, Core.graphics.getHeight() / 2f);
            stageToLocalCoordinates(tmp);
            float rx = w / 2f - tmp.x;
            float ry = h / 2f - tmp.y;

            // 容器中心(d) → -bottom 中心(n*d) 的平移量
            float shiftX = (n - 1f) * rx;
            float shiftY = (n - 1f) * ry;

            boolean hasMask = mask != null;
            float pixelLocal = hasMask ? Math.min(w / mask.width, h / mask.height) : 0f;
            float step = hasMask ? Math.max(pixelLocal * 0.5f, 0.0001f) : Math.min(w, h) * 0.05f;
            float shiftLen = (float)Math.sqrt(shiftX * shiftX + shiftY * shiftY);
            int steps = Math.max(1, (int)Math.ceil(shiftLen / step));

            for(int i = 0; i <= steps; i++){
                float t = i / (float)steps;
                float qx = x - shiftX * t;
                float qy = y - shiftY * t;
                if(hasMask){
                    int px = (int)Math.floor(qx / w * mask.width);
                    int py = (int)Math.floor((1f - qy / h) * mask.height);
                    if(mask.solidAt(px, py)) return true;
                }else if(qx >= 0f && qx < w && qy >= 0f && qy < h){
                    return true;
                }
            }
            return false;
        }

        @Override
        public void layout(){
            float w = getWidth(), h = getHeight();
            if(w <= 0f || h <= 0f) return;
            float cx = w / 2f, cy = h / 2f;

            // -back 固定在容器中心，尺寸等于容器尺寸
            back.setBounds(0f, 0f, w, h);

            if(getScene() != null){
                // 屏幕中心换算到按钮组局部坐标，得到“屏幕中心 → 容器中心”的局部射线向量
                tmp.set(Core.graphics.getWidth() / 2f, Core.graphics.getHeight() / 2f);
                stageToLocalCoordinates(tmp);
                float rx = cx - tmp.x;
                float ry = cy - tmp.y;

                // -bottom 中心：距离屏幕中心 n*d
                bottom.setBounds(tmp.x + rx * n - w / 2f, tmp.y + ry * n - h / 2f, w, h);
                // -ui 中心：距离屏幕中心 (n+m)*d
                float uiScale = n + m;
                ui.setBounds(tmp.x + rx * uiScale - w / 2f, tmp.y + ry * uiScale - h / 2f, w, h);
            }else{
                bottom.setBounds(0f, 0f, w, h);
                ui.setBounds(0f, 0f, w, h);
            }
        }
    }

    /** 按钮层：按 3840x2160 屏幕参考图的相对坐标摆放六个按钮，并在任意分辨率下等比跟随。 */
    private static class ButtonLayer extends WidgetGroup{
        final SideButton[] buttons = new SideButton[SIDE_BUTTON_NAMES.length];
        final Vec2 tmp = new Vec2();

        ButtonLayer(){
            touchable = Touchable.childrenOnly;
            for(int i = 0; i < buttons.length; i++){
                buttons[i] = new SideButton(SIDE_BUTTON_NAMES[i]);
                addChild(buttons[i]);
            }
        }

        @Override
        public void layout(){
            float sw = Core.graphics.getWidth(), sh = Core.graphics.getHeight();
            if(sw <= 0f || sh <= 0f) return;
            float scale = Math.min(sw / SIDE_BUTTON_REF_WIDTH, sh / SIDE_BUTTON_REF_HEIGHT);
            float offX = (sw - SIDE_BUTTON_REF_WIDTH * scale) / 2f;
            float offY = (sh - SIDE_BUTTON_REF_HEIGHT * scale) / 2f;
            boolean mapped = getScene() != null;
            for(int i = 0; i < buttons.length; i++){
                float[] r = SIDE_BUTTON_RECTS[i];
                tmp.set(offX + r[0] * scale,
                    offY + (SIDE_BUTTON_REF_HEIGHT - r[1] - r[3]) * scale);
                if(mapped){
                    // 按钮层现在位于内容/按钮大组内，按屏幕坐标换算到自身局部坐标，保持与参考排版一致
                    stageToLocalCoordinates(tmp);
                }
                buttons[i].setBounds(tmp.x, tmp.y, r[2] * scale, r[3] * scale);
            }
        }
    }

    /** 创建并返回两侧按钮层（由内容/按钮大组负责挂载与布局）。 */
    private static ButtonLayer buildSideButtons(){
        removeSideButtons();
        ButtonLayer layer = new ButtonLayer();
        sideButtonLayer = layer;
        return layer;
    }

    /** 移除两侧按钮层。 */
    private static void removeSideButtons(){
        if(sideButtonLayer != null){
            sideButtonLayer.remove();
            sideButtonLayer = null;
        }
    }

    // ===== 邮件列表容器 / 独立卡片 Table =====

    /**
     * 邮件卡片列表的自定义容器（方案2）：不用 Table/Cell 的固定尺寸约束，
     * 在 layout() 中手动计算每张卡片的位置和尺寸。
     *
     * <p>卡片尺寸由各自的 {@link MailCard#targetWidth}/{@link MailCard#targetHeight} 决定，
     * 调用 {@link MailCard#setCardSize(float, float)} 即可动态改长宽；本类会重新排布并重算
     * 滚动总高度（{@link #getPrefHeight()}）。
     */
    private static class MailList extends WidgetGroup{
        final Seq<MailCard> cards = new Seq<>();
        Label emptyLabel;

        MailList(){
            // 与 Table 默认一致：自身不消费触摸，只让子卡片接收；空白区域交给 ScrollPane 处理滚轮/拖拽
            touchable = Touchable.childrenOnly;
        }

        void addCard(MailCard card){
            cards.add(card);
            addChild(card);
        }

        void setEmptyLabel(Label label){
            emptyLabel = label;
            addChild(label);
        }

        @Override
        public float getPrefWidth(){
            float max = 0f;
            for(int i = 0; i < cards.size; i++){
                max = Math.max(max, cards.get(i).targetWidth);
            }
            return max > 0f ? max : CARD_WIDTH;
        }

        /** 当前 ScrollPane 的可见视口高度（默认样式背景为空，滚动条已隐藏，所以就是高度的全部）。 */
        private float viewportHeight(){
            if(parent instanceof ScrollPane) return Math.max(0f, parent.getHeight());
            return 0f;
        }

        /** 第一张卡片中心到最后一张卡片中心的虚拟纵向距离（卡片尺寸变化时随之变化）。 */
        private float centerSpan(){
            if(cards.size <= 1) return 0f;
            float span = 0f;
            for(int i = 0; i < cards.size - 1; i++){
                float h = cards.get(i).targetHeight;
                float nh = cards.get(i + 1).targetHeight;
                span += h / 2f + nh / 2f - CARD_OVERLAP;
            }
            return span;
        }

        @Override
        public float getPrefHeight(){
            // 虚拟滚动范围：视口高度 + 首末卡片中心距。
            // 这样即使卡片总高小于视口也能滚动，且 ScrollPane 的最大滚动量恰好等于 centerSpan，
            // 使第一张卡片可以被滚到屏幕中心（滚动量 0）、最后一张卡片也能被滚到屏幕中心（滚动量 centerSpan）。
            return viewportHeight() + centerSpan();
        }

        @Override
        public void layout(){
            if(cards.size == 0){
                if(emptyLabel != null){
                    emptyLabel.setSize(emptyLabel.getPrefWidth(), emptyLabel.getPrefHeight());
                    emptyLabel.setPosition((getWidth() - emptyLabel.getWidth()) / 2f,
                        (getHeight() - emptyLabel.getHeight()) / 2f);
                }
                return;
            }
            // 卡片只确定尺寸与虚拟中心坐标（第一张最高，最后一张为 0）；
            // 实际绘制位置由 applyPerspective() 根据滚动量重新投影到屏幕中心附近。
            float center = centerSpan();
            for(int i = 0; i < cards.size; i++){
                MailCard c = cards.get(i);
                float cw = c.targetWidth, ch = c.targetHeight;
                c.setBounds((getWidth() - cw) / 2f, center - ch / 2f, cw, ch);
                c.virtualCenterY = center;
                if(i < cards.size - 1){
                    float nh = cards.get(i + 1).targetHeight;
                    center -= ch / 2f + nh / 2f - CARD_OVERLAP;
                }
            }
        }

        @Override
        public void draw(){
            validate();
            applyPerspective();
            sortChildrenByDistance();
            super.draw();
        }

        /**
         * 按离屏幕中心的距离重排 children：距离大的（远）排在前面先绘制 → 位于下层；
         * 距离小的（近）排在后面后绘制 → 位于上层，从而让近卡片遮挡远卡片。
         * 必须在 super.draw() 之前完成排序：arc 的 children 是按顺序绘制，
         * 不能在子卡片自己的 draw() 中改 zIndex（本帧快照顺序不会生效）。
         */
        private void sortChildrenByDistance(){
            if(cards.size <= 1) return;
            children.sort((a, b) -> Float.compare(((MailCard)b).screenDistance, ((MailCard)a).screenDistance));
        }

        /**
         * 摩天轮轿厢式纵向投影：把卡片相对屏幕中心的纵坐标 r（r = 滚动量 - 该卡片距第一张卡片的中心距）
         * 视为摩天轮正面圆弧上的弧长坐标，a = 屏幕半高（椭圆竖直半轴，也是摩天轮半径），
         * 对应圆心角 θ = r / a（屏幕中心 θ=0，屏幕上下边沿 θ=±π/2）。
         *
         * <p>滚动量为 0 时第一张卡片在屏幕正中心；滚动量等于 centerSpan 时最后一张卡片在屏幕正中心。
         * 轿厢在圆弧上等角分布，投影到竖直方向为 y = a·sin(θ) = a·sin(r/a)：
         * 竖直间距的导数是 cos(θ) —— 屏幕中心处间距最大（≈原虚拟间距），
         * 越靠近屏幕上下边沿 cos(θ) 越小，卡片间距被压缩得越短，超过 ±π/2（转到背面）则隐藏。
         */
        private void applyPerspective(){
            if(cards.size == 0) return;
            float sw = Core.graphics.getWidth(), sh = Core.graphics.getHeight();
            tmpCardCenter.set(sw / 2f, sh / 2f);
            stageToLocalCoordinates(tmpCardCenter);
            float centerY = tmpCardCenter.y;
            float a = Math.max(sh / 2f, 1f);
            float halfPi = (float)(Math.PI / 2.0);
            float scrollY = parent instanceof ScrollPane ? ((ScrollPane)parent).getVisualScrollY() : 0f;
            float topVirtual = cards.first().virtualCenterY;
            for(int i = 0; i < cards.size; i++){
                MailCard c = cards.get(i);
                float offsetFromTop = topVirtual - c.virtualCenterY;
                float r = scrollY - offsetFromTop;
                float theta = r / a;
                if(theta <= -halfPi || theta >= halfPi){
                    c.visible = false;
                    c.screenDistance = Float.MAX_VALUE;
                    continue;
                }
                c.visible = true;
                float projected = a * (float)Math.sin(theta);
                c.screenDistance = Math.abs(projected);
                c.y = centerY + projected - c.getHeight() / 2f;
            }
        }
    }

    /**
     * 每封信件独立的缩略卡片 Table：自带灰底、发件人/分割线/摘要、点击打开详情，
     * 并在 draw 前根据自身中心到屏幕中心的距离更新 scale / alpha；叠放顺序由 MailList 按距离排序 children 决定。
     *
     * <p>卡片尺寸由父容器 MailList 通过 {@link #setCardSize(float, float)} 设定的目标长宽决定；
     * 内部单元格使用显式宽度/高度（在 sizeChanged 中随实际尺寸重算），
     * 因此动态改长宽后内部文字仍会按新宽度省略、按新高度排版。
     */
    private static class MailCard extends Table{
        final TriMail mail;
        final Label senderLabel;
        /** 目标尺寸：由 MailList.layout 读取并 setBounds 应用。 */
        float targetWidth = CARD_WIDTH;
        float targetHeight = CARD_HEIGHT;
        /** 布局时的虚拟中心 Y（相对 MailList）；绘制时据此做摩天轮式透视投影，不随每帧投影被覆盖。 */
        float virtualCenterY;
        /** 本帧投影后卡片中心离屏幕中心的距离；MailList 据此排序 children 决定叠放顺序。 */
        float screenDistance;
        private Cell<?> senderCell;
        private Cell<?> summaryCell;

        MailCard(TriMail mail){
            this.mail = mail;

            // Table 默认 transform=false，此时 draw 会忽略 scale/origin；独立卡片必须显式开启
            setTransform(true);
            setOrigin(Align.center);
            touchable = Touchable.enabled;
            top().left();
            // 灰底 + 白色圆角描边：背景 Drawable 会按卡片 color（含 alpha）着色，远处随 alpha 一起淡出
            background(cardBackground());
            setColor(Color.white);

            float innerW = targetWidth - 40f;
            boolean read = TriInbox.isRead(mail);

            senderLabel = new Label(read ? mail.sender : "[accent]" + mail.sender);
            senderLabel.setEllipsis(true);
            senderLabel.setAlignment(Align.topLeft);
            senderCell = add(senderLabel).top().left().width(innerW).height(48f).padLeft(20f).padRight(20f).padTop(12f);
            senderCell.row();

            Image divider = divider();
            add(divider).growX().height(DIVIDER_THICKNESS).padLeft(20f).padRight(20f).row();

            Label summary = new Label(mail.summary());
            summary.setEllipsis(true);
            summary.setAlignment(Align.topLeft);
            summaryCell = add(summary).top().left().width(innerW).height(targetHeight - 74f).padLeft(20f).padRight(20f).padBottom(12f);

            clicked(() -> openDetail(mail));
        }

        /** 动态修改卡片目标长宽：更新目标尺寸并触发布局（MailList 重排 + 滚动高度重算）。 */
        void setCardSize(float width, float height){
            targetWidth = Math.max(1f, width);
            targetHeight = Math.max(1f, height);
            invalidate();
            if(parent != null) parent.invalidateHierarchy();
        }

        @Override
        protected void sizeChanged(){
            super.sizeChanged();
            // 内部内容随实际长宽重算：文字区宽度 = 卡片宽 - 左右 20；摘要高度 = 卡片高 - 固定部分 74
            float innerW = Math.max(0f, getWidth() - 40f);
            float summaryH = Math.max(0f, getHeight() - 74f);
            if(senderCell != null){
                senderCell.width(innerW);
                senderCell.height(48f);
            }
            if(summaryCell != null){
                summaryCell.width(innerW);
                summaryCell.height(summaryH);
            }
            invalidate();
        }

        @Override
        public void draw(){
            updateCardEllipseTransform(this);
            super.draw();
        }
    }

    /**
     * 根据卡片中心与屏幕中心的距离更新卡片的缩放与透明度：
     * 越远越小、越透明；叠放顺序由 MailList.sortChildrenByDistance() 按距离重排 children 实现。
     */
    private static void updateCardEllipseTransform(MailCard card){
        float sw = Core.graphics.getWidth(), sh = Core.graphics.getHeight();
        // 卡片中心（屏幕/Stage 坐标；包含卡片当前 scale 与滚动位置）
        tmpCardCenter.set(card.getWidth() / 2f, card.getHeight() / 2f);
        card.localToStageCoordinates(tmpCardCenter);
        float dx = tmpCardCenter.x - sw / 2f;
        float dy = tmpCardCenter.y - sh / 2f;

        // 椭圆：中心=屏幕中心，竖直半轴 a=屏幕半高（贴住上下边沿），水平半轴 b=a*sqrt(1-e²)
        float a = Math.max(sh / 2f, 1f);
        float e = Mathf.clamp(CARD_ELLIPSE_ECCENTRICITY, 0f, 0.999f);
        float b = Math.max(a * (float)Math.sqrt(1f - e * e), 1f);
        // 归一化椭圆距离 t：t=0 屏幕中心，t=1 椭圆边界（即该方向的椭圆边界距离）
        float t = Mathf.sqrt((dx * dx) / (b * b) + (dy * dy) / (a * a));

        // 椭圆轮廓缩放（非线性）：scale = sqrt(1 - t²)。
        // 竖向排列时 t = |dy|/a = |sin(θ)|，所以 scale = cos(θ)——正是摩天轮轿厢的椭圆投影轮廓：
        // 中心处收缩最慢，越靠近屏幕上下边沿收缩越快，到椭圆边界刚好缩为 0。
        // 再乘以 CARD_SCALE_CURVE 幂次，让列表边沿弧线收束得更快，与两侧按钮组内边沿的弧度贴合。
        float base = Math.max(0f, 1f - t * t);
        float scale = (float)Math.pow(base, CARD_SCALE_CURVE / 2f);
        // 透明度：中心为 1，随距离线性下降，到椭圆边界为 0（完全透明），边界外保持完全透明
        float alpha = Mathf.clamp(1f - t, 0f, 1f);
        scale = Mathf.clamp(scale, 0f, 1f);

        card.setOrigin(Align.center);
        card.setScale(scale);
        card.color.a = alpha;
    }
}