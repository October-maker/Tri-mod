package triangle.black.TMail;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.TextureRegion;
import arc.input.KeyCode;
import arc.math.Interp;
import arc.math.geom.Vec2;
import arc.scene.Element;
import arc.scene.Action;
import arc.scene.actions.Actions;
import arc.scene.event.ClickListener;
import arc.scene.event.InputEvent;
import arc.scene.ui.ButtonGroup;
import arc.scene.ui.Image;
import arc.scene.ui.Label;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextButton;
import arc.scene.ui.layout.Table;
import arc.scene.event.Touchable;
import arc.scene.style.TextureRegionDrawable;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Time;
import mindustry.gen.Tex;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import triangle.black.TriDraw.TriDrawIcon;
import triangle.black.TriSetting;

/** Tmail inbox and message detail UI. Handles the list, detail morph, reply paper, exit animation and remote info refresh. */
public class TriMailDialog{

    private enum Filter{ ALL, READ, UNREAD, HISTORY }

    private static final float CARD_WIDTH = 480f;
    /** TMail 分割线线宽（一行横线的高度）。 */
    static final float DIVIDER_THICKNESS = 2f;
    /**
     * 卡片高度 = 发件人行（32 + padTop 7）+ 分割线行 + 内容行（28 + padBottom 7）。
     * 分割线为一行 2px 横线，这里按同一口径配平，避免内容顶出卡片背景。
     */
    private static final float CARD_HEIGHT = 32f + 7f + DIVIDER_THICKNESS + 28f + 7f;
    private static final float DETAIL_WIDTH = 560f;

    // Logo intro animation
    /** 单片滑入时长：缩短后每片“快进→到位”更干脆，配合错帧形成更强的顿挫节奏。 */
    private static final float LOGO_PIECE_DURATION = 0.22f;

    /** 相邻分帧的起始间隔：保证“前一片急停到位、下一片再冲刺”的独立节奏。 */
    private static final float LOGO_PIECE_STAGGER = 0.1f;

    /** 组合完成后的额外停顿：0 表示最后一片到位即进入收尾滑动（保证连贯；如需顿挫可调大）。 */
    private static final float LOGO_ASSEMBLE_HOLD = 0f;

    /** combo 入场：从屏幕右外侧高速滑入到组合起点（先快后慢 pow2Out，高速进入后变慢）。 */
    private static final float LOGO_ENTRY_DURATION = 0.45f;

    /** 分帧滑入角度（度）：2 沿 -60° 自左下进入，3 正上、4 正下、5 正右（60° 倾斜 + 中心对称）；
     *  1 号不参与斜线，固定从 combo 右侧水平进入（跟随 combo 的入场方向）。 */
    private static final float LOGO_SLIDE_ANGLE = 60f;

    /** 组合期 combo 匀速横移的距离（屏幕宽比例）：组合起点在中心右侧、终点在中心左侧，
     *  组合过程的中点恰好落在屏幕正中。 */
    private static final float LOGO_COMBO_DRIFT_RATIO = 0.1f;

    private static final float LOGO_ASSEMBLE_SCALE = 1.15f;

    private static final float LOGO_OFFSCREEN_MARGIN = 24f;

    private static final float LOGO_WIDTH_RATIO = 0.56f;

    private static final float LOGO_MAX_WIDTH = 1000f;

    private static final float LOGO_TARGET_X_RATIO = 0.25f;

    private static final float LOGO_DETAIL_MOVE_DURATION = 0.3f;

    private static Table logoIntro;

    private static Table tmailLogoTable;

    private static float logoHomeX, logoHomeY, logoCenterX, logoCenterY;

    static BaseDialog inbox;
    private static Filter filter = Filter.ALL;

    static boolean storyScope = true;

    private static TriBlurBackground blur;

    static Table lastContent;

    static Table activeDetail;
    private static Table activeDetailCard;

    private static Table activeDetailMorph;

    private static Table activeDetailBg;

    private static final float MORPH_DURATION = 0.45f;

    private static TriMail activeDetailMail;

    private static float detailStartX, detailStartY, detailStartW, detailStartH;

    private static boolean closingDetail;

    private static TextButton activeReplyButton, activeReplySend;
    private static TextButton activeReplyMiniButton, activeReplyCollapseButton;
    private static Table activeReplyPaper;
    private static Table activeReplyPaperContent;
    private static TriMail activeReplyMail;

    private static final float REPLY_MINI_SIZE = 44f;
    private static final float REPLY_ICON_SIZE = 20f;
    private static final float REPLY_ICON_FADE = 0.15f;
    private static final float REPLY_COLLAPSE_DURATION = 0.35f;

    private static boolean replyToggleAnimating;

    private static final float REPLY_LAYOUT_DURATION = 0.35f;
    private static final float REPLY_SLIDE_DURATION = 0.25f;
    private static final float REPLY_PAPER_DELAY = 0.4f;
    private static final float REPLY_SENT_DURATION = 1.5f;
    private static final float REPLY_PAPER_EXIT_DURATION = 0.2f;
    private static final float REPLY_GAP = 16f;

    private static Table activeBackdrop;

    private static final TextButton[] catButtons = new TextButton[4];
    private static final Filter[] CATS = { Filter.ALL, Filter.READ, Filter.UNREAD, Filter.HISTORY };

    private static Table listTable;

    static TextButton latestInfoButton;

    /** 手动获取最新资讯时的加载提示与过渡状态由 TriMailRefreshController 管理。 */

    // Built card label references
    private static final ObjectMap<TriMail, Label> senderLabels = new ObjectMap<>();

    private static float contentHomeX, contentHomeY;

    static final float SLIDE_IN_DURATION = 0.4f;

    static final float CONTENT_SWEEP_DURATION = 0.2f;

    private static final float TMAIL_EXIT_DURATION = 0.1f;
    static boolean exitAnimating;

    private static float animSpeed = 1f;

    private static float anim(float seconds){
    return seconds / animSpeed;
    }

    static Action moveTo(float x, float y, float seconds, Interp interp){
    return Actions.moveTo(x, y, anim(seconds), interp);
    }

    private static Action sizeTo(float width, float height, float seconds, Interp interp){
    return Actions.sizeTo(width, height, anim(seconds), interp);
    }

    private static Action scaleTo(float sx, float sy, float seconds, Interp interp){
        return Actions.scaleTo(sx, sy, anim(seconds), interp);
    }

    /**
     * TMail 的分割线元素：一行灰色横线。
     *
     * <p>{@code Tex.whiteui} 由单元格 growX 拉伸成一条 {@link #DIVIDER_THICKNESS} 高的纯色横线，
     * 颜色为 {@link Color#gray}。调用方需把单元格高度也用该值。
     */
    static Image divider(){
        Image line = new Image(Tex.whiteui);
        line.setColor(Color.gray);
        return line;
    }

    private static Action delay(float seconds){
        return Actions.delay(anim(seconds));
    }

    private static Action alpha(float value, float seconds, Interp interp){
        return Actions.alpha(value, anim(seconds), interp);
    }

    private TriMailDialog(){}

    /** 打开战役剧情收件箱（战役星球 TMail）：先播 TmailLogo 入场动画。 */
    public static void show(){
        showWithIntro(true);
    }

    /** 先播 TmailLogo 入场动画，再打开战役剧情收件。 */
    public static void showWithIntro(){
        showWithIntro(true);
    }

    /** 先打开 Tmail 页面，再播放 TmailLogo 入场动画；动画结束后邮件卡片组滑 <p>流程：立即创建并显示收件箱窗口（毛玻璃背 + 空内容） TmailLogo-1 / -2 分别从页面上方、下方滑入并在中央拼 完整 TmailLogo 覆盖替换两片并停靠到页面左侧 （作为品牌标识） 移除遮罩 构建邮件卡片并从右侧滑入 若收件箱已经打开，则直接刷新，不重复播放动画。 */
    public static void showWithIntro(boolean story){
        if(TriSetting.tmailCompatMode()){
            TriMailDialogLegacy.show(story);
            return;
        }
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
        playLogoIntro(story);
    }

    /** 立即打开收件箱窗口，但不构建邮件卡片 用于 TmailLogo 动画先显示在已打开 Tmail 页面内，动画结束后再调用 {@link #build(BaseDialog)}。 */
    private static void openInbox(boolean story){
        storyScope = story;
        // 每次打开 Tmail 时快照动画倍率，保证同一段动画不会被中途改速。
        animSpeed = TriSetting.tmailAnimMultiplier();

        if(inbox == null){
            inbox = new BaseDialog(""){
                @Override
                public void hide(){
                    if(exitAnimating) return;
                    playExitAnimation(this::hideImmediately);
                }

                private void hideImmediately(){
                    super.hide();
                }
            };
            inbox.addCloseButton();
            // 收件箱关闭时移除毛玻璃背景、Logo 层，并同步关闭可能仍打开的信件详情与透明按钮
            inbox.hidden(() -> {
                TriSetting.resumeGameAfterTmail();
                exitAnimating = false;
                cancelLogoIntro();
                if(activeDetail != null){
                    activeDetail.remove();
                    activeDetail = null;
                    activeDetailMorph = null;
                    activeDetailCard = null;
                }
                activeDetailMail = null;
                closingDetail = false;
                removeDetailOverlays();
                removeReplyUi();
                if(blur != null){
                    blur.remove();
                    blur = null;
                }
            });
        }
        inbox.title.setText(story ? bundle("tri.mail.title") : bundle("tri.modinfo.title"));
        // 上一次退出时冻结过父布局，重新打开时恢复
        inbox.cont.setLayoutEnabled(true);

        // 全屏毛玻璃背景（截屏 + 模糊 + 透明度渐深），置于收件箱窗口之下
        if(blur == null || !blur.hasParent()){
            blur = new TriBlurBackground();
            Core.scene.add(blur);
        }

        // 动画期间先移除旧内容，但保留可能存在 Logo
        clearPage();
        inbox.show();
    }

    /** Tmail 退出动画：logo 向左移出、content 向右移出，线性高速，不做缓动。 */
    private static void playExitAnimation(Runnable done){
        if(exitAnimating) return;
        exitAnimating = true;
        // 退出动画期间冻结父布局，避免父 Table 重新布局把 content 拉回“家”位置造成闪回
        if(inbox != null){
            inbox.cont.setLayoutEnabled(false);
        }

        // 退出时立即收掉详情与回信浮层，避免遮挡退场
        if(activeDetail != null){
            activeDetail.remove();
            activeDetail = null;
            activeDetailMorph = null;
            activeDetailCard = null;
            activeDetailMail = null;
        }
        closingDetail = false;
        removeDetailOverlays();
        removeReplyUi();

        float sw = Core.graphics.getWidth();
        if(tmailLogoTable != null){
            tmailLogoTable.clearActions();
            tmailLogoTable.actions(moveTo(-tmailLogoTable.getWidth() - 24f, tmailLogoTable.y,
                TMAIL_EXIT_DURATION, Interp.linear));
        }else if(logoIntro != null){
            logoIntro.clearActions();
            logoIntro.actions(moveTo(-sw, logoIntro.y, TMAIL_EXIT_DURATION, Interp.linear));
        }

        if(lastContent != null){
            lastContent.clearActions();
            lastContent.actions(moveTo(sw + lastContent.getWidth(), lastContent.y,
                TMAIL_EXIT_DURATION, Interp.linear));
        }

        Time.runTask(anim(TMAIL_EXIT_DURATION) * 60f + 1f, () -> {
            exitAnimating = false;
            if(done != null) done.run();
        });
    }

    /**
     * 在已打开的 Tmail 页面内播放 TmailLogo 组合动画。
     *
     * <p>五片分帧依次滑入屏幕中央拼合：
     * <ul>
     *   <li>TmailLogo-1 从右边快速水平滑入（先快后慢，接近中央时放缓）；</li>
     *   <li>TmailLogo-2 从左下、TmailLogo-3 从右上、TmailLogo-4 从左下、TmailLogo-5 从右边水平依次滑入；</li>
     * </ul>
     * 拼合完成后整体替换为完整 TmailLogo，并在滑向左 3/4 停靠位的过程中缩放回正常大小；
     * 动画结束后移除黑色遮罩并构建/滑入邮件卡片。
     *
     * <p>整个 Logo 层是 {@code inbox.cont} 的子节点，与 content 一样位于 Tmail 页面内部。
     */
    private static void playLogoIntro(boolean story){
        cancelLogoIntro();

        float sw = Core.graphics.getWidth(), sh = Core.graphics.getHeight();
        TextureRegion coverTex = TriDrawIcon.tex("Tmail/TmailLogo");
        float logoW = Math.min(sw * LOGO_WIDTH_RATIO, LOGO_MAX_WIDTH);
        float logoH = logoW * coverTex.height / Math.max(coverTex.width, 1);

        // 让页面先完成布局，拿 cont 的实际尺 位置
        inbox.validate();
        inbox.cont.validate();
        float pageW = Math.max(inbox.cont.getWidth(), 1f);
        float pageH = Math.max(inbox.cont.getHeight(), 1f);

        // Logo 层作 Tmail 页面 cont 的子节点，而不是直接挂 Core.scene
        Table layer = new Table();
        layer.setBounds(0f, 0f, pageW, pageH);
        layer.setLayoutEnabled(false);
        layer.touchable = Touchable.enabled; // 动画期间拦截点击，避免误触底层页
        inbox.cont.addChild(layer);

        // 半透明黑底：TmailLogo 为白色，压暗背景以保证可读性；动画结束后移
        Image dim = new Image(Core.atlas.find("white"));
        dim.setSize(pageW, pageH);
        dim.setColor(0f, 0f, 0f, 0.35f);
        dim.touchable = Touchable.disabled;
        layer.addChild(dim);

        //  content 的屏幕坐标换算成 cont 局部坐
        float centerX = sw / 2f - inbox.x - inbox.cont.x;
        float centerY = sh / 2f - inbox.y - inbox.cont.y;
        float targetX = sw * LOGO_TARGET_X_RATIO - inbox.x - inbox.cont.x;
        float targetY = centerY;

        float pieceX = centerX - logoW / 2f;
        float pieceY = centerY - logoH / 2f;

        // 停靠位（左 3/4）与中央位提前记录（相对 inbox.cont 的局部坐标）：
        // combo 自组合开始就向左移动，因此目标坐标需在启动移动前就绪
        logoHomeX = targetX - logoW / 2f;
        logoHomeY = targetY - logoH / 2f;
        logoCenterX = pieceX;
        logoCenterY = pieceY;

        // 五片位移的统一父级：一个与 logo 同尺寸的 Table（以 TmailLogo-1 这一片为基准），
        // 五片都是它的子节点，在表内局部坐标位移（拼合后“家”位置为 (0,0)）；
        // 组合完成后的停靠与缩放也只需操作该 Table。
        Table combo = new Table();
        combo.setSize(logoW, logoH);
        // 入场起点：屏幕右外侧（整块 combo 完全在画面之外，随后高速滑入并减速）
        float comboStartX = pageW + logoW * LOGO_ASSEMBLE_SCALE / 2f + LOGO_OFFSCREEN_MARGIN - logoW / 2f;
        combo.setPosition(comboStartX, pieceY);
        combo.setOrigin(Align.center);
        combo.setScale(LOGO_ASSEMBLE_SCALE);
        combo.setLayoutEnabled(false); // 冻结自身布局，子节点位置由动画手动控制
        layer.addChild(combo);
        tmailLogoTable = combo;

        // 组合期匀速横移的起终点：以屏幕中心为对称中点（组合过程的中点 = 屏幕正中）
        float drift = sw * LOGO_COMBO_DRIFT_RATIO;
        float comboAssembleFromX = pieceX + drift / 2f;
        float comboAssembleToX = pieceX - drift / 2f;

        // 分帧方位（相对 combo 中心固定）：1 从 combo 右侧水平进入（跟随 combo 的入场方向）；
        // 2 沿 -60° 自左下、3 正上、4 正下、5 正右
        float rad = (float)Math.toRadians(LOGO_SLIDE_ANGLE);
        float dirCos = (float)Math.cos(rad), dirSin = (float)Math.sin(rad);
        float comboCenterX = logoW / 2f, comboCenterY = logoH / 2f;
        float as = LOGO_ASSEMBLE_SCALE;
        // 斜线起点距离：按放大后尺寸估算，保证整片完全落在屏幕外
        float dist = Math.max(
            (pageW + logoW * as + 2f * LOGO_OFFSCREEN_MARGIN) / (2f * dirCos),
            (pageH + logoH * as + 2f * LOGO_OFFSCREEN_MARGIN) / (2f * dirSin)
        );
        float distUp = pageH + logoH * as / 2f + LOGO_OFFSCREEN_MARGIN; // 正上/正下外沿
        float distRight1 = logoW + LOGO_OFFSCREEN_MARGIN;               // 1 号：紧贴 combo 右缘外侧，随 combo 一起进屏

        // 五片分帧：1（右侧水平）、2（左下 -60°）、3 正上、4 正下、5 正右；
        // 顺序仍为 1 → 2 → 3 → 4 → 5，每片快速冲刺后在 combo 中心到位
        String[] pieceNames = {"Tmail/TmailLogo-1", "Tmail/TmailLogo-2", "Tmail/TmailLogo-3", "Tmail/TmailLogo-4", "Tmail/TmailLogo-5"};
        float[] pieceFromX = {
            comboCenterX + distRight1,      // 1 右侧（水平，跟随 combo）
            comboCenterX - dist * dirCos,   // 2 左下（与斜线中心对称）
            comboCenterX,                    // 3 正上
            comboCenterX,                    // 4 正下
            comboCenterX + dist              // 5 正右
        };
        float[] pieceFromY = {
            comboCenterY,
            comboCenterY - dist * dirSin,
            comboCenterY + distUp,
            comboCenterY - distUp,
            comboCenterY
        };
        Image[] pieces = new Image[5];
        for(int i = 0; i < 5; i++){
            Image piece = new Image(TriDrawIcon.tex(pieceNames[i]));
            piece.setSize(logoW, logoH);
            piece.setOrigin(Align.center);
            piece.setPosition(pieceFromX[i], pieceFromY[i]);
            combo.addChild(piece);
            piece.actions(
                delay(i * LOGO_PIECE_STAGGER),
                moveTo(0f, 0f, LOGO_PIECE_DURATION, Interp.pow2Out)
            );
            pieces[i] = piece;
        }

        // 组合完成时刻 = 最后一片到位（4 段错帧 + 单片时长）+ 停顿（LOGO_ASSEMBLE_HOLD 现为 0，
        // 即最后一片到位瞬间即进入收尾滑动，保证连贯）
        float assembleAt = 4f * LOGO_PIECE_STAGGER + LOGO_PIECE_DURATION + LOGO_ASSEMBLE_HOLD;

        // combo 动线：
        //  1) 右外高速滑入并减速（pow2Out）到组合起点（屏幕中心右侧 drift/2）；
        //  2) 以恒定速度（linear）横移完成组合，位移中点正好落在屏幕正中；
        //  3) 组合完成后以 content 滑入同速（SLIDE_IN_DURATION）快速移到左 3/4，同时缩放回正常大小。
        //     ——不改 content 的滑入速度，由 combo 适应它。
        // 收尾缓动：初速度与匀速组合段完全一致（速度连续，消除“匀速 → 急停 → 再加速”的突变）。
        // 二次曲线 d(t) = v0·t + (1-v0)·t²：d'(0)=v0（等于匀速段归一化速度），末段仍自行加速到位。
        float comboDriftSpeed = Math.abs(drift) / assembleAt;             // 匀速段速度（像素/秒）
        float finalTravelDist = Math.abs(logoHomeX - comboAssembleToX);   // 收尾段位移
        float normV0 = finalTravelDist > 0f ? comboDriftSpeed * SLIDE_IN_DURATION / finalTravelDist : 0f;
        float easeV0 = Math.max(0f, Math.min(1f, normV0));
        Interp easeFromSpeed = t -> easeV0 * t + (1f - easeV0) * t * t;

        combo.actions(
            moveTo(comboAssembleFromX, pieceY, LOGO_ENTRY_DURATION, Interp.pow2Out),
            moveTo(comboAssembleToX, pieceY, assembleAt, Interp.linear),
            Actions.parallel(
                moveTo(logoHomeX, logoHomeY, SLIDE_IN_DURATION, easeFromSpeed),
                scaleTo(1f, 1f, SLIDE_IN_DURATION, easeFromSpeed)
            ),
            Actions.run(() -> {
                if(logoIntro != layer) return;
                layer.touchable = Touchable.disabled;
                // 兜底：正常情况下 content 已在此前构建并滑入；若因关闭等原因未构建，则这里补一次
                if(inbox != null && inbox.isShown() && lastContent == null && !TriMailRefreshController.hasLoading()){
                    openInitialContent(inbox);
                }
            })
        );

        // 拼合完成（入场 + 组合结束）的同一时刻：五片替换为完整 TmailLogo（“变为 TmailLogo”），
        // 并触发 content 重建——随后 combo 与 content 同速并行收尾（combo 到左 3/4、content 从右侧滑入）
        layer.actions(delay(LOGO_ENTRY_DURATION + assembleAt), Actions.run(() -> {
            if(logoIntro != layer) return;

            for(Image piece : pieces) piece.remove();
            Image cover = new Image(coverTex);
            cover.setSize(logoW, logoH);
            cover.setPosition(0f, 0f);
            combo.addChild(cover);
            dim.remove();

            if(inbox != null && inbox.isShown() && lastContent == null && !TriMailRefreshController.hasLoading()){
                openInitialContent(inbox);
            }
        }));

        logoIntro = layer;
    }

    /** 移除当前 TmailLogo 层（关闭页面、重复打开或直接刷新时调用）。 */
    private static void cancelLogoIntro(){
        if(logoIntro != null){
            logoIntro.remove();
            logoIntro = null;
        }
        tmailLogoTable = null;
    }

    /** 打开/关闭信件详情时，TmailLogo 移到屏幕中央或移回左侧停靠位。 */
    private static void moveLogoToDetail(boolean centered){
        if(tmailLogoTable == null) return;
        float x = centered ? logoCenterX : logoHomeX;
        float y = centered ? logoCenterY : logoHomeY;
        tmailLogoTable.clearActions();
        tmailLogoTable.actions(moveTo(x, y, LOGO_DETAIL_MOVE_DURATION, Interp.pow2Out));
    }

    /** 打开收件箱并立即构建内容（不播放 Logo 动画；供程序化刷新使用）。story=true 剧情 / false 资讯。 */
    public static void show(boolean story){
        if(TriSetting.tmailCompatMode()){
            TriMailDialogLegacy.show(story);
            return;
        }
        TriSetting.pauseGameForTmail();
        openInbox(story);
        openInitialContent(inbox);
    }

    /** 初次进入主界面版本 Tmail：直接从“加载提示滑入”阶段开始。 */
    private static void openInitialContent(BaseDialog dlg){
        if(storyScope){
            build(dlg);
            return;
        }

        if(lastContent != null || TriMailRefreshController.hasLoading()){
            clearPage();
        }

        TriMailRefreshController.showLoadingTable(true);
        TriModInfo.refresh(true);
    }

    /** 重建收件箱内容（删除content 后，新建 content 并从屏幕右外侧滑入右 3/4 处） 删除content 的逻辑不内置在本方法——调用方须在调用前自行移除旧 content （不同调用方可按不同样式删除：直接清空、淡出、滑出等）。 */
    static void build(BaseDialog dlg){
        // 清空 content 的单元格（Element.remove 不会移除 Table  cell），再放 Logo
        boolean hadLoading = TriMailRefreshController.hasLoading();
        TriMailRefreshController.removeLoading();
        if(lastContent != null || hadLoading){
            clearPage();
        }
        senderLabels.clear(); // 旧卡片引用作废（即将重建
        Seq<TriMail> all = TriInbox.unlocked(storyScope);
        rebuildContent(dlg, all, SLIDE_IN_DURATION);
    }

    /** 清空 Tmail 页面内的 content 单元格，但保TmailLogo Table.clearChildren 会连cell 一起清除；因此先保 Logo 层，清空后再重新挂回。 */
    static void clearPage(){
        Table logo = logoIntro;
        TriMailRefreshController.clearLoadingReference(); // clearChildren 会一并移除加载提示
        if(inbox != null){
            inbox.cont.clearChildren();
            if(logo != null){
                inbox.cont.addChild(logo);
            }
        }
        lastContent = null;
    }

    /** 新建收件content 卡片列表：在屏幕右外侧新建（分类+ 卡片列表），随后滑入3/4 不内置删除旧 content 的逻辑——调用方须在调用前自行移除旧 content（可按不同样式删除） @param dlg 收件箱对话框；@param all 已解锁邮件列表快照；@param slideDuration 滑入时长（秒），可定制效。 */
    private static void rebuildContent(BaseDialog dlg, Seq<TriMail> all, float slideDuration){
        // 整个收件箱内容包成一 Table（便于整体滑入动画与后续改进
        Table content = new Table();
        content.top();

        // 顶部居中的分类栏（放大按 + 未读角标
        Table bar = new Table();
        bar.center();
        ButtonGroup<TextButton> group = new ButtonGroup<>();
        group.setMinCheckCount(1);
        addCategory(dlg, bar, group, Filter.ALL, "tri.mail.cat.all", all);
        addCategory(dlg, bar, group, Filter.READ, "tri.mail.cat.read", all);
        addCategory(dlg, bar, group, Filter.UNREAD, "tri.mail.cat.unread", all);
        addCategory(dlg, bar, group, Filter.HISTORY, "tri.mail.cat.history", all);
        content.add(bar).padTop(8).padBottom(4).row();

        // 模组资讯页专用：获取最新资讯；剧情页不显示
        // 放在四个分类按钮下方，宽度略短于四个分类按钮的总宽度。
        if(!storyScope){
            TextButton refreshBtn = new TextButton(bundle("tri.mail.refreshLatest"));
            refreshBtn.clicked(() -> TriModInfo.refresh(true));
            refreshBtn.setDisabled(TriModInfo.isRefreshing());
            latestInfoButton = refreshBtn;

            Table refreshBar = new Table();
            refreshBar.center();
            refreshBar.add(refreshBtn).width(360f).height(42f).pad(3);
            content.add(refreshBar).padBottom(4).row();
        }

        // 竖直向下的邮件列表（居中），可滚
        Table list = new Table();
        list.center();
        Seq<TriMail> shown = mailsFor(filter, all);
        if(shown.isEmpty()){
            list.add("[#7f8c8d]" + bundle("tri.mail.empty")).pad(30);
        }else{
            for(TriMail m : shown){
                list.row();
                list.add(card(m)).size(CARD_WIDTH, CARD_HEIGHT).pad(3);
            }
        }

        ScrollPane scroll = new ScrollPane(list);
        scroll.setOverscroll(false, false);
        content.add(scroll).grow().pad(4);
        listTable = list; // 记录列表引用，供 refreshReadState 在“未读”分类下移除已读卡片

        dlg.cont.add(content).grow();
        // 先让父布局（cont）把 content 排到正确尺寸/位置（grow 填满），再让 content 子元素布局
        // 随后冻结布局：位置改由手动控制（供整体滑入动画，不被 Table 布局覆盖
        dlg.cont.validate();
        content.validate();
        content.setLayoutEnabled(false);
        lastContent = content;

        // 详情页存在时，点 Tmail 主界面（收件箱区域） 触发详情页关闭（避免叠加次序问题
        //  touchDown（按下瞬间）：先于子元素（卡片） touchUp/clicked 触发
        // 因此点卡片时先关闭旧详情、随后卡片再打开新详情，不会误关新开的详
        content.addListener(new ClickListener(){
            @Override public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button){
                if(activeDetail != null){
                    closeDetail(activeDetail, activeDetailCard);
                }
                return false; // 不拦截事件，继续向子元素传播
            }
        });

        // 方案1：延迟期间隐 content（本帧完全不可见，杜绝“中间闪 闪烁”）
        // 延迟一帧后（此 Dialog.show()/父布局已稳定）在回调内定位屏幕右外 + 注册滑入动画
        // 定位动作发生在布局稳定之后，不会再被父 cont 的布局 validate 覆盖（setLayoutEnabled 只冻 content 自身布局，不阻止父重排）
        content.visible = false;
        Time.runTask(1f, () -> {
            // 若延迟期 content 已被重建（lastContent 换新），跳过本次旧滑入任务，由新 build 自己的滑入处
            if(!dlg.isShown() || lastContent != content) return;
            float sw = Core.graphics.getWidth(), sh = Core.graphics.getHeight();
            float cw = lastContent.getWidth(), ch = lastContent.getHeight();
            // 目标：content 中心位于屏幕右半屏中心（ 3/4 处）
            float targetScreenX = sw * 0.75f, targetScreenY = sh / 2f;
            // content 坐标是相 cont 的局部坐标：
            // 局部目 = 屏幕目标 - dialog 左下 dlg.x/y) - cont 相对 dialog 偏移(dlg.cont.x/y) - content 半宽/半高
            float targetLocalX = targetScreenX - dlg.x - dlg.cont.x - cw / 2f;
            float targetLocalY = targetScreenY - dlg.y - dlg.cont.y - ch / 2f;
            contentHomeX = targetLocalX; // 记录“家”位置：打开详情 content 向右滑出、关闭详情后滑回此处
            contentHomeY = targetLocalY;
            lastContent.setPosition(sw + cw, targetLocalY); // 起点：屏幕右外侧（布局已稳定，定位生效
            lastContent.visible = true; // 恢复可见，随即滑
            lastContent.clearActions();
            lastContent.actions(moveTo(targetLocalX, targetLocalY, slideDuration, Interp.pow2Out));
        });

        // 仅在模组资讯页尝试自动更新；剧情页不触发任何资讯刷新
        if(!storyScope) TriModInfo.refreshIfStale();
    }

    private static void addCategory(BaseDialog dlg, Table bar, ButtonGroup<TextButton> group, Filter f, String key, Seq<TriMail> all){
        // 角标：该分类结果集中未读邮件的数量（>0 才显示）
        int unread = unreadIn(all, f);
        String text = bundle(key);
        if(unread > 0) text += " [accent](" + unread + ")";

        TextButton b = new TextButton(text);
        group.add(b);
        b.setChecked(filter == f);
        b.clicked(() -> {
            filter = f;
            build(dlg);
        });
        bar.add(b).size(96f, 42f).pad(3);
        catButtons[catIndex(f)] = b; // 记录引用，供 refreshReadState 更新未读角标
    }

    /** 分类栏按钮下标（ALL/READ/UNREAD/HISTORY 顺序）。 */
    private static int catIndex(Filter f){
        for(int i = 0; i < 4; i++) if(CATS[i] == f) return i;
        return 0;
    }

    /** 仅刷新已 未读状态：更新分类栏未读角标；局部更新已存在卡片的发件人高亮；若当前是“未读”分类，将已读信件从列表移除 不重建整个收件箱（不 clearChildren cont），因此不会打断 content 的滑回动。 */
    private static void refreshReadState(){
        if(inbox == null || !inbox.isShown()) return;
        Seq<TriMail> all = TriInbox.unlocked(storyScope);
        // 更新四个分类按钮的未读角
        for(int i = 0; i < 4; i++){
            TextButton b = catButtons[i];
            if(b == null) continue;
            int unread = unreadIn(all, CATS[i]);
            String text = bundle("tri.mail.cat." + CATS[i].name().toLowerCase());
            if(unread > 0) text += " [accent](" + unread + ")";
            b.setText(text);
        }
        // 局部更新已存在卡片的发件人高亮（已  普通色，未  accent），不动卡片布局
        for(ObjectMap.Entry<TriMail, Label> e : senderLabels){
            TriMail m = e.key;
            Label lbl = e.value;
            lbl.setText(TriInbox.isRead(m) ? m.sender : "[accent]" + m.sender);
        }
        // “未读”分类：移除已读信件（重建列表内容；不影 content 滑回动画
        if(filter == Filter.UNREAD && listTable != null){
            listTable.clearChildren();
            boolean any = false;
            for(TriMail m : all){
                if(!TriInbox.isRead(m)){
                    listTable.row();
                    listTable.add(card(m)).size(CARD_WIDTH, CARD_HEIGHT).pad(3);
                    any = true;
                }
            }
            if(!any){
                listTable.add("[#7f8c8d]" + bundle("tri.mail.empty")).pad(30);
            }
        }
    }

    /** 远端资讯刷新开始：手动刷新时由刷新控制器处理过渡与加载提示。 */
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

    /** 单封邮件的固定大小卡片：圆角矩形包裹，上发件人、中分割线、下内容（省略）。整卡可点击阅读。 */
    private static Table card(TriMail mail){
        Table card = new Table();
        card.top().left();
        // 圆角矩形包裹 + 白色描边（复 TriDrawIcon.whiteOutlined 的圆角描边绘制）
        card.background(TriDrawIcon.whiteOutlined(Styles.grayPanel));

        // 文本单元格必须显式定宽（不能 growX），否则列宽被最长文本撑大、ellipsis 无法触发
        float innerW = CARD_WIDTH - 28;
        boolean read = TriInbox.isRead(mail);

        // 上一行：发件人（未读时高亮），顶部左对齐
        String senderText = read ? mail.sender : "[accent]" + mail.sender;
        Label sender = new Label(senderText);
        sender.setEllipsis(true);
        sender.setAlignment(Align.topLeft);
        card.add(sender).top().left().width(innerW).height(32).padLeft(14).padRight(14).padTop(7).row();
        senderLabels.put(mail, sender); // 记录引用，供 refreshReadState 局部刷新未 已读高亮

        // 分割线：发件人与内容之间
        Image divider = divider();
        card.add(divider).growX().height(DIVIDER_THICKNESS).padLeft(14).padRight(14).row();

        // 下一行：内容（过长省略，换行折叠为单行），顶部左对齐
        Label content = new Label(mail.body.replace('\n', ' '));
        content.setEllipsis(true);
        content.setAlignment(Align.topLeft);
        card.add(content).top().left().width(innerW).height(28).padLeft(14).padRight(14).padBottom(7);

        card.clicked(() -> openMail(mail, card));
        return card;
    }

    /** 构建与缩略图一致的卡片外观（不注册点击、不覆盖 senderLabels），供详情形变动画使。 */
    private static void buildCardContent(Table card, TriMail mail){
        buildCardContent(card, mail, TriInbox.isRead(mail));
    }

    private static void buildCardContent(Table card, TriMail mail, boolean read){
        card.top().left();
        card.background(TriDrawIcon.whiteOutlined(Styles.grayPanel));

        float innerW = CARD_WIDTH - 28;

        Label sender = new Label(read ? mail.sender : "[accent]" + mail.sender);
        sender.setEllipsis(true);
        sender.setAlignment(Align.topLeft);
        card.add(sender).top().left().width(innerW).height(32).padLeft(14).padRight(14).padTop(7).row();

        Image divider = divider();
        card.add(divider).growX().height(DIVIDER_THICKNESS).padLeft(14).padRight(14).row();

        Label content = new Label(mail.body.replace('\n', ' '));
        content.setEllipsis(true);
        content.setAlignment(Align.topLeft);
        card.add(content).top().left().width(innerW).height(28).padLeft(14).padRight(14).padBottom(7);
    }

    /** 打开一封邮件：从被点击缩略卡片的屏幕位置生成一 morph table 先保持卡片外观移动到画面中央，途中切换为详情内。 */
    private static void openMail(TriMail mail, Table mailCard){
        // 先记录点击时的已读外观，确保 morph 初始缩略图与用户看到的卡片一
        boolean wasRead = TriInbox.isRead(mail);
        TriInbox.markRead(mail);

        // 打开新详情前立即结束旧详情（避免两个形变 table 叠加
        if(activeDetail != null){
            closeDetail(activeDetail, activeDetailCard, true);
        }
        removeDetailOverlays();
        removeReplyUi();
        closingDetail = false;

        float sw = Core.graphics.getWidth(), sh = Core.graphics.getHeight();
        Vec2 cardPos = mailCard != null
            ? mailCard.localToStageCoordinates(new Vec2(0f, 0f))
            : new Vec2(sw / 2f, sh / 2f);
        detailStartX = cardPos.x;
        detailStartY = cardPos.y;
        // 缩略图卡片统一 list.add(card(m)).size(CARD_WIDTH, CARD_HEIGHT) 布局
        // 不读 Table.getWidth()/getHeight()：Table 的实测尺寸可能包含布局/内边距差异，
        // 会导 morph Table 初始高度与缩略图对不
        detailStartW = CARD_WIDTH;
        detailStartH = CARD_HEIGHT;

        // 隐藏被点击的缩略卡片（保留占位，关闭动画结束前不恢复
        if(mailCard != null) mailCard.visible = false;

        // content 卡片组加速移出画面，空出收件箱区
        if(lastContent != null){
            lastContent.clearActions();
            lastContent.actions(moveTo(sw + lastContent.getWidth(), contentHomeY, CONTENT_SWEEP_DURATION, Interp.pow2In));
        }

        // 全屏透明点击 + 灰色半透明背景
        Table backdrop = new Table();
        backdrop.touchable = Touchable.enabled;
        backdrop.clicked(() -> {
            if(activeDetail != null && !closingDetail) closeDetail(activeDetail, activeDetailCard);
        });
        Core.scene.root.addChild(backdrop);
        backdrop.setFillParent(true);
        activeBackdrop = backdrop;

        Table detailBg = new Table();
        detailBg.background(((TextureRegionDrawable)Tex.whiteui).tint(Color.valueOf("10101080")));
        detailBg.touchable = Touchable.disabled;
        Core.scene.root.addChild(detailBg);
        detailBg.setFillParent(true);
        activeDetailBg = detailBg;

        // 先测量详情内容的最终尺寸（用临 table，避免隐藏内容参 morph 初始布局
        Table measure = new Table();
        measure.top().left();
        measure.background(TriDrawIcon.whiteOutlined(Styles.grayPanel));
        buildDetailContent(measure, mail, () -> {});
        measure.setSize(DETAIL_WIDTH, 600f);
        measure.validate();
        float dw = measure.getWidth();
        float dh = Math.min(measure.getHeight(), sh - 120f);
        measure.setSize(dw, dh);
        measure.validate();

        // morph table 初始只放缩略图内容，不再包含隐藏的详情内容，避免其行 换行影响初始高度
        Table morph = new Table();
        buildCardContent(morph, mail, wasRead);

        // 详情根节点：morph 只是它的子卡片；回信按钮也挂在根节点上，
        // 这样卡片收回/缩放时按钮会作为子节点一起移动
        Table detailRoot = new Table();
        detailRoot.add(morph).grow();
        detailRoot.setBounds(detailStartX, detailStartY, detailStartW, detailStartH);
        Core.scene.root.addChild(detailRoot);
        detailRoot.toFront();

        activeDetail = detailRoot;
        activeDetailMorph = morph;
        activeDetailCard = mailCard;
        activeDetailMail = mail;

        float targetX = sw / 2f - dw / 2f;
        float targetY = sh / 2f - dh / 2f;

        // 位置/尺寸同步过渡；正好在中点时替换为详情内容
        detailRoot.actions(Actions.parallel(
            moveTo(targetX, targetY, MORPH_DURATION, Interp.pow2Out),
            sizeTo(dw, dh, MORPH_DURATION, Interp.pow2Out)
        ));
        detailRoot.addAction(Actions.sequence(
            delay(MORPH_DURATION / 2f),
            Actions.run(() -> {
                if(activeDetail != detailRoot) return;
                morph.clearChildren();
                morph.background(TriDrawIcon.whiteOutlined(Styles.grayPanel));
                buildDetailContent(morph, mail, () -> {
                    if(activeDetail != null) closeDetail(activeDetail, activeDetailCard);
                });
                morph.validate();
            })
        ));
        detailRoot.addAction(Actions.sequence(
            delay(MORPH_DURATION),
            Actions.run(() -> {
                if(activeDetail == detailRoot){
                    detailRoot.setBounds(targetX, targetY, dw, dh);
                    // 详情卡片到位后，才显示回信按 / 已回信信
                    setupReplyUi(mail);
                }
            })
        ));

        // 有信件详情时，把 TmailLogo 移到屏幕中央（位于详情背后）
        moveLogoToDetail(true);
    }

    /** 关闭详情：默认播放“详 缩略卡片”的返回形变动画。 */
    private static void closeDetail(Table detail, Table mailCard){
        closeDetail(detail, mailCard, false);
    }

    /** 关闭详情 @param immediate true 时立即移除（用于打开另一封信前清理旧详情）； false 时播放返回动画：morph table 回到原缩略图位置，途中切回卡片外观 content 卡片组同时回移；二者到位后再恢复缩略图并删 morph table。 */
    private static void closeDetail(Table detail, Table mailCard, boolean immediate){
        if(detail == null || !detail.hasParent()) return;
        if(activeDetail != detail) return;
        if(closingDetail && !immediate) return;

        if(immediate){
            closingDetail = false;
            removeReplyUi();
            detail.clearActions();
            detail.remove();
            removeDetailOverlays();
            activeDetail = null;
            activeDetailMorph = null;
            activeDetailCard = null;
            activeDetailMail = null;
            closingDetail = false;
            if(mailCard != null) mailCard.visible = true;
            moveLogoToDetail(false);
            if(lastContent != null){
                lastContent.clearActions();
                lastContent.actions(moveTo(contentHomeX, contentHomeY, CONTENT_SWEEP_DURATION, Interp.pow2Out));
            }
            refreshReadState();
            return;
        }

        closingDetail = true;
        animateReplyUiOut();
        TriMail mail = activeDetailMail;

        // content 卡片组同步回移， morph table 同时到位
        if(lastContent != null){
            lastContent.clearActions();
            lastContent.actions(moveTo(contentHomeX, contentHomeY, MORPH_DURATION, Interp.pow2Out));
        }
        // Logo 返回左侧
        moveLogoToDetail(false);

        detail.clearActions();
        detail.actions(Actions.parallel(
            moveTo(detailStartX, detailStartY, MORPH_DURATION, Interp.pow2In),
            sizeTo(detailStartW, detailStartH, MORPH_DURATION, Interp.pow2In)
        ));
        // 中途切回缩略图外观
        detail.addAction(Actions.sequence(
            delay(MORPH_DURATION / 2f),
            Actions.run(() -> {
                if(activeDetail != detail || mail == null) return;
                Table morph = activeDetailMorph;
                if(morph != null){
                    morph.clearChildren();
                    morph.background(TriDrawIcon.whiteOutlined(Styles.grayPanel));
                    buildCardContent(morph, mail);
                    morph.validate();
                }
            })
        ));
        // 双方到位：删 morph table，恢复原缩略
        detail.addAction(Actions.sequence(
            delay(MORPH_DURATION),
            Actions.run(() -> {
                if(activeDetail != detail) return;
                closingDetail = false;
                removeReplyUi();
                detail.remove();
                removeDetailOverlays();
                activeDetail = null;
                activeDetailMorph = null;
                activeDetailCard = null;
                activeDetailMail = null;
                if(mailCard != null) mailCard.visible = true;
                refreshReadState();
            })
        ));
    }

    /** 移除详情相关的全屏点击层与灰色背。 */
    private static void removeDetailOverlays(){
        if(activeBackdrop != null){
            activeBackdrop.remove();
            activeBackdrop = null;
        }
        if(activeDetailBg != null){
            activeDetailBg.remove();
            activeDetailBg = null;
        }
    }

    /** 详情卡片到位后，按回信状态显示回信按钮或直接展开已回信信。 */
    private static void setupReplyUi(TriMail mail){
        if(activeDetail == null || activeDetailMail != mail || !mail.story || replyTextOf(mail).isEmpty()) return;

        activeReplyMail = mail;
        if(TriInbox.isReplied(mail)){
            showReplyMiniButton(mail);
        }else{
            showReplyButton(mail);
        }
    }

    /** 已回信邮件首次打开详情时，回信区默认收起为详情卡左上角外侧的小图标按钮。 */
    private static void showReplyMiniButton(TriMail mail){
        if(activeDetail == null || !activeDetail.hasParent()) return;
        removeReplyMiniButton();

        TextButton mini = iconButton();
        // 挂在详情卡上，详情卡移动/缩放时按钮会一起跟随
        mini.setBounds(-REPLY_MINI_SIZE - 10f,
            activeDetail.getHeight() - REPLY_MINI_SIZE,
            REPLY_MINI_SIZE, REPLY_MINI_SIZE);
        mini.clicked(() -> {
            if(replyToggleAnimating) return;
            replyToggleAnimating = true;
            expandReplyPaperFromMini(mail);
        });
        activeDetail.addChild(mini);
        activeReplyMiniButton = mini;
        fadeReplyIconIn(mini);
    }

    /** 无文字图标按钮；当前先用内置 chat 图标占位，之后替换为自建图标。 */
    private static TextButton iconButton(){
        TextButton button = new TextButton("");
        button.clearChildren();
        Image icon = new Image(Icon.chat);
        icon.color.a = 0f; // 默认隐藏，避免按钮刚创建时图标提前出
        button.add(icon).size(REPLY_ICON_SIZE);
        button.setSize(REPLY_MINI_SIZE, REPLY_MINI_SIZE);
        return button;
    }

    private static Image iconOf(TextButton button){
        if(button == null) return null;
        for(Element child : button.getChildren()){
            if(child instanceof Image) return (Image)child;
        }
        return null;
    }

    /** 按钮图标渐隐；与信纸缩放动画同时进行。 */
    private static void fadeReplyIconOut(TextButton button, float duration){
        Image icon = iconOf(button);
        if(icon == null) return;
        icon.clearActions();
        icon.actions(alpha(0f, duration, Interp.pow2In));
    }

    /** 按钮图标渐显；与信纸缩放动画同时进行。 */
    private static void fadeReplyIconIn(TextButton button, float duration){
        Image icon = iconOf(button);
        if(icon == null) return;
        icon.clearActions();
        icon.color.a = 0f;
        icon.actions(alpha(1f, duration, Interp.pow2Out));
    }

    /** 静态出现（无缩放）时使用的短渐显。 */
    private static void fadeReplyIconIn(TextButton button){
        fadeReplyIconIn(button, REPLY_ICON_FADE);
    }

    /** 在详情卡片下方显示“回信”按钮，从卡片底部被覆盖处向下滑。 */
    private static void showReplyButton(TriMail mail){
        if(activeDetail == null || !activeDetail.hasParent()) return;
        removeReplyButton();

        TextButton button = new TextButton(bundle("tri.mail.reply"));
        button.setSize(120f, 44f);
        button.clicked(() -> openReplyPaper(mail, false));

        // 作为详情根节点的子节点放在卡片下面，卡片移动/缩小时按钮会跟随
        float x = activeDetail.getWidth() / 2f - button.getWidth() / 2f;
        float endY = -button.getHeight() - 10f;
        float startY = -button.getHeight() / 2f;

        button.setPosition(x, startY);
        activeDetail.addChildAt(0, button); // 位于内部卡片之下，被卡片遮住上半部分
        activeReplyButton = button;

        button.actions(moveTo(x, endY, REPLY_SLIDE_DURATION, Interp.pow2Out));
    }

    /** 展开回信纸：详情卡片右移，左侧出现与详情卡片同尺寸的信纸 已回信时直接显示完整回信；首次回信时先显示空白信纸，延迟后播放打字机。 */
    private static void openReplyPaper(TriMail mail, boolean alreadyReplied){
        if(activeDetail == null || !activeDetail.hasParent()) return;

        removeReplyButton();
        removeReplyMiniButton();
        removeReplyCollapseButton();
        removeReplyPaper();
        activeReplyMail = mail;

        float w = activeDetail.getWidth();
        float h = activeDetail.getHeight();
        float sw = Core.graphics.getWidth();
        float gap = REPLY_GAP;
        float left = (sw - (w * 2f + gap)) / 2f;
        float detailX = left + w + gap;
        float y = activeDetail.y;

        // 详情卡片右移，给左侧信纸让位
        activeDetail.clearActions();
        activeDetail.actions(moveTo(detailX, y, REPLY_LAYOUT_DURATION, Interp.pow2Out));

        // 信纸根节点：内容卡片与发信按钮都是它的子节点，移 缩小时会一起跟
        Table paperRoot = new Table();
        paperRoot.setBounds(-w - 24f, y, w, h);

        Table paper = new Table();
        paper.top().left();
        paper.background(TriDrawIcon.whiteOutlined(Styles.grayPanel));
        paperRoot.add(paper).grow();

        // 收起按钮挂在详情卡上，而不是会缩放的 paperRoot 上：
        // 坐标固定在详情卡左侧、信纸右上角附近，信纸缩放时图标不会跟着乱跑。
        TextButton collapse = iconButton();
        float collapseX = -REPLY_GAP - REPLY_MINI_SIZE - 8f;
        float collapseY = h - REPLY_MINI_SIZE - 8f;
        collapse.setPosition(collapseX, collapseY);
        collapse.visible = alreadyReplied; // 回信后才显示收起按钮
        collapse.clicked(() -> {
            if(replyToggleAnimating || !TriInbox.isReplied(mail)) return;
            replyToggleAnimating = true;
            collapseReplyPaper(mail);
        });
        activeDetail.addChild(collapse);

        Core.scene.root.addChild(paperRoot);
        activeDetail.toFront(); // 让详情卡上的收起按钮盖在信纸边缘之上
        activeReplyPaper = paperRoot;
        activeReplyPaperContent = paper;
        activeReplyCollapseButton = collapse;
        if(alreadyReplied) fadeReplyIconIn(collapse);

        // 从屏幕左侧外滑入，先快后慢，落到详情卡左
        paperRoot.actions(moveTo(left, y, REPLY_LAYOUT_DURATION, Interp.pow2Out));

        if(alreadyReplied){
            buildReplyPaperFull(paper, mail);
        }else{
            // 空白信纸停留一小段时间后，再播放回信打字机
            Time.runTask(anim(REPLY_PAPER_DELAY) * 60f, () -> {
                if(activeReplyPaperContent == paper){
                    buildReplyPaperTyping(paper, mail);
                }
            });
        }
    }

    /** 信纸抬头：发件人 / 收件 / 分割。 */
    private static void buildReplyPaperHeader(Table paper, TriMail mail){
        paper.clearListeners();
        paper.top().left();

        Label from = new Label(bundle("tri.mail.reply.from") + bundle("tri.mail.reply.sender"));
        from.touchable = Touchable.disabled;
        paper.add(from).left().pad(12).row();

        Label to = new Label(bundle("tri.mail.reply.to") + mail.sender);
        to.touchable = Touchable.disabled;
        paper.add(to).left().pad(12).row();

        Image divider = divider();
        divider.touchable = Touchable.disabled;
        paper.add(divider).growX().height(DIVIDER_THICKNESS).padLeft(12).padRight(12).row();
    }

    /** 已回 发送完成后的完整信纸内。 */
    private static void buildReplyPaperFull(Table paper, TriMail mail){
        paper.clearChildren();
        buildReplyPaperHeader(paper, mail);

        Label full = new Label(replyTextOf(mail));
        full.touchable = Touchable.disabled;
        full.setWrap(true);
        full.setAlignment(Align.topLeft);
        paper.add(full).left().top().growX().pad(12).row();
    }

    /** 首次回信：空白信纸展开后播放打字机，播放完成时显示下方发信按钮。 */
    private static void buildReplyPaperTyping(Table paper, TriMail mail){
        paper.clearChildren();
        buildReplyPaperHeader(paper, mail);

        String text = replyTextOf(mail);
        if(text.isEmpty()){
            showReplySendButton(paper, mail);
            return;
        }

        Label[] typedRef = {null};
        // 优先使用每封信的 replySpeed；未设置（<=0）时默认 60 字符/秒
        Label typed = TriDrawIcon.typewriter(paper, text,
            mail.replySpeed > 0 ? mail.replySpeed : 60f, Align.topLeft,
            () -> {
                paper.row();
                paper.add(typedRef[0]).left().top().growX().pad(12).row();
            },
            () -> showReplySendButton(paper, mail));
        typedRef[0] = typed;
    }

    /** 在信纸下方显示“发信”按钮，从信纸底部被覆盖处向下滑。 */
    private static void showReplySendButton(Table paper, TriMail mail){
        if(activeReplyPaperContent != paper || activeReplyPaper == null) return;
        removeReplySend();

        TextButton send = new TextButton(bundle("tri.mail.send"));
        send.setSize(110f, 44f);
        send.clicked(() -> sendReply(paper, mail));

        Table root = activeReplyPaper;
        float x = root.getWidth() / 2f - send.getWidth() / 2f;
        float endY = -send.getHeight() - 10f;
        float startY = -send.getHeight() / 2f;

        send.setPosition(x, startY);
        root.addChildAt(0, send); // 位于信纸内容之下，被信纸遮住上半部分
        activeReplySend = send;

        send.actions(moveTo(x, endY, REPLY_SLIDE_DURATION, Interp.pow2Out));
    }

    /** 发信：执行原回调、记录已回信、显示“已发信”，随后恢复完整回信正文。 */
    private static void sendReply(Table paper, TriMail mail){
        if(activeReplyPaperContent != paper || TriInbox.isReplied(mail)) return;

        if(mail.onReply != null) mail.onReply.run();
        TriInbox.markReplied(mail);
        removeReplySend();

        // 回信完成后才显示右上角收起按
        if(activeReplyCollapseButton != null){
            activeReplyCollapseButton.visible = true;
            fadeReplyIconIn(activeReplyCollapseButton);
        }

        paper.clearChildren();
        paper.center();
        paper.add("[accent]" + bundle("tri.mail.sent")).expand().center();

        refreshReadState();

        Time.runTask(REPLY_SENT_DURATION * 60f, () -> {
            if(activeReplyPaperContent == paper){
                buildReplyPaperFull(paper, mail);
            }
        });
    }

    /** 关闭详情时让回信相关元素先回收： - 回信按钮滑回详情卡片底部被覆盖的位置 - 发信按钮滑回信纸底部被覆盖的位置 - 已展开的信纸加速向左滑出屏幕。 */
    private static void animateReplyUiOut(){
        // 关闭触发瞬间立即移除回信 icon；信纸/发信按钮仍按各自动画回收
        removeReplyMiniButton();
        removeReplyCollapseButton();
        if(activeReplyPaper != null){
            Table paper = activeReplyPaper;
            paper.clearActions();

            if(activeReplySend != null){
                TextButton send = activeReplySend;
                send.clearActions();
                float targetY = -send.getHeight() / 2f;
                send.actions(
                    moveTo(send.x, targetY, REPLY_PAPER_EXIT_DURATION, Interp.pow2Out),
                    Actions.run(() -> {
                        if(activeReplySend == send){
                            send.remove();
                            activeReplySend = null;
                        }
                    })
                );
            }

            // 信纸向左侧屏幕外加速移出（先慢后快 pow2In
            paper.actions(
                moveTo(-paper.getWidth() - 24f, paper.y, REPLY_PAPER_EXIT_DURATION, Interp.pow2In),
                Actions.run(() -> {
                    if(activeReplyPaper == paper){
                        removeReplyPaper();
                    }
                })
            );
        }else if(activeReplyButton != null){
            TextButton button = activeReplyButton;
            button.clearActions();
            float targetY = -button.getHeight() / 2f;
            button.actions(
                moveTo(button.x, targetY, REPLY_SLIDE_DURATION, Interp.pow2Out),
                Actions.run(() -> {
                    if(activeReplyButton == button){
                        button.remove();
                        activeReplyButton = null;
                    }
                })
            );
        }
    }

    /** 回信纸收起：信纸缩小到左上角小按钮，详情卡同时回到屏幕中央 中点隐藏信纸文字并出现图标，结尾替换为真正的小按钮。 */
    private static void collapseReplyPaper(TriMail mail){
        Table root = activeReplyPaper;
        Table content = activeReplyPaperContent;
        if(root == null || content == null || activeDetail == null) return;

        removeReplySend();
        TextButton collapse = activeReplyCollapseButton;
        if(collapse != null){
            // 按钮边框立即消失，缩放中的边框由信纸 table 自己承担；仅图标继续渐隐
            collapse.setStyle(Styles.nonet);
            fadeReplyIconOut(collapse, REPLY_COLLAPSE_DURATION / 2f);
        }

        float sw = Core.graphics.getWidth();
        float w = activeDetail.getWidth(), h = activeDetail.getHeight();
        float detailX = (sw - w) / 2f;
        float y = activeDetail.y;
        float miniX = detailX - REPLY_MINI_SIZE - 10f;
        float miniY = y + h - REPLY_MINI_SIZE;

        activeDetail.clearActions();
        activeDetail.actions(moveTo(detailX, y, REPLY_COLLAPSE_DURATION, Interp.pow2Out));

        root.clearActions();
        root.actions(Actions.parallel(
            moveTo(miniX, miniY, REPLY_COLLAPSE_DURATION, Interp.pow2Out),
            sizeTo(REPLY_MINI_SIZE, REPLY_MINI_SIZE, REPLY_COLLAPSE_DURATION, Interp.pow2Out)
        ));
        root.addAction(Actions.sequence(
            delay(REPLY_COLLAPSE_DURATION / 2f),
            Actions.run(() -> {
                if(activeReplyPaper != root) return;
                content.visible = false;
                root.background(TriDrawIcon.whiteOutlined(Styles.grayPanel));
                if(collapse != null){
                    collapse.remove();
                    activeReplyCollapseButton = null;
                }

                // 收缩过半时小按钮出现，图标在后半段随信纸缩小同步渐显
                TextButton mini = iconButton();
                mini.setBounds(-REPLY_MINI_SIZE - 10f,
                    activeDetail.getHeight() - REPLY_MINI_SIZE,
                    REPLY_MINI_SIZE, REPLY_MINI_SIZE);
                mini.clicked(() -> {
                    if(replyToggleAnimating) return;
                    replyToggleAnimating = true;
                    expandReplyPaperFromMini(mail);
                });
                activeDetail.addChild(mini);
                activeReplyMiniButton = mini;
                fadeReplyIconIn(mini, REPLY_COLLAPSE_DURATION / 2f);
            })
        ));
        root.addAction(Actions.sequence(
            delay(REPLY_COLLAPSE_DURATION),
            Actions.run(() -> {
                if(activeReplyPaper != root) return;
                root.remove();
                activeReplyPaper = null;
                activeReplyPaperContent = null;
                activeReplyMail = mail;
                replyToggleAnimating = false;
            })
        ));
    }

    /** 从小按钮展开回信纸：信纸从按钮尺寸放大到完整大小，详情卡右移。 */
    private static void expandReplyPaperFromMini(TriMail mail){
        if(activeDetail == null) return;
        TextButton mini = activeReplyMiniButton;
        removeReplyCollapseButton();
        removeReplyPaper();
        activeReplyMail = mail;

        float w = activeDetail.getWidth(), h = activeDetail.getHeight();
        float sw = Core.graphics.getWidth();
        float gap = REPLY_GAP;
        float left = (sw - (w * 2f + gap)) / 2f;
        float detailX = left + w + gap;
        float y = activeDetail.y;
        float startX = (sw - w) / 2f - REPLY_MINI_SIZE - 10f;
        float startY = y + h - REPLY_MINI_SIZE;

        activeDetail.clearActions();
        activeDetail.actions(moveTo(detailX, y, REPLY_COLLAPSE_DURATION, Interp.pow2Out));

        Table root = new Table();
        root.setBounds(startX, startY, REPLY_MINI_SIZE, REPLY_MINI_SIZE);
        root.background(TriDrawIcon.whiteOutlined(Styles.grayPanel));

        Table paper = new Table();
        paper.top().left();
        paper.background(TriDrawIcon.whiteOutlined(Styles.grayPanel));
        paper.visible = false;
        root.add(paper).grow();

        TextButton collapse = iconButton();
        collapse.setPosition(-REPLY_GAP - REPLY_MINI_SIZE - 8f,
            h - REPLY_MINI_SIZE - 8f);
        collapse.visible = false;
        collapse.clicked(() -> {
            if(replyToggleAnimating || !TriInbox.isReplied(mail)) return;
            replyToggleAnimating = true;
            collapseReplyPaper(mail);
        });
        activeDetail.addChild(collapse);

        Core.scene.root.addChild(root);
        activeDetail.toFront(); // 小按钮/收起按钮属于详情卡，保持在信纸上方
        if(mini != null){
            mini.toFront();
            // 边框立即消失，展开中的边框由信纸 table 负责
            mini.setStyle(Styles.nonet);
            fadeReplyIconOut(mini, REPLY_COLLAPSE_DURATION / 2f);
        }
        activeReplyPaper = root;
        activeReplyPaperContent = paper;
        activeReplyCollapseButton = collapse;

        root.actions(Actions.parallel(
            moveTo(left, y, REPLY_COLLAPSE_DURATION, Interp.pow2Out),
            sizeTo(w, h, REPLY_COLLAPSE_DURATION, Interp.pow2Out)
        ));
        root.addAction(Actions.sequence(
            delay(REPLY_COLLAPSE_DURATION / 2f),
            Actions.run(() -> {
                if(activeReplyPaper != root) return;
                if(activeReplyMiniButton == mini){
                    mini.remove();
                    activeReplyMiniButton = null;
                }
                paper.visible = true;
                root.background(null);
                collapse.visible = TriInbox.isReplied(mail);
                if(collapse.visible) fadeReplyIconIn(collapse, REPLY_COLLAPSE_DURATION / 2f);
            })
        ));
        root.addAction(Actions.sequence(
            delay(REPLY_COLLAPSE_DURATION),
            Actions.run(() -> {
                if(activeReplyPaper != root) return;
                root.setBounds(left, y, w, h);
                if(TriInbox.isReplied(mail)){
                    buildReplyPaperFull(paper, mail);
                }else{
                    buildReplyPaperTyping(paper, mail);
                }
                replyToggleAnimating = false;
            })
        ));
    }

    /** 移除详情下方回信按钮、左侧信纸与发信按钮。 */
    private static void removeReplyUi(){
        replyToggleAnimating = false;
        removeReplyButton();
        removeReplyMiniButton();
        removeReplyCollapseButton();
        removeReplyPaper();
    }

    private static void removeReplyButton(){
        if(activeReplyButton != null){
            activeReplyButton.remove();
            activeReplyButton = null;
        }
    }

    private static void removeReplySend(){
        if(activeReplySend != null){
            activeReplySend.remove();
            activeReplySend = null;
        }
    }

    private static void removeReplyMiniButton(){
        if(activeReplyMiniButton != null){
            activeReplyMiniButton.remove();
            activeReplyMiniButton = null;
        }
    }

    private static void removeReplyCollapseButton(){
        if(activeReplyCollapseButton != null){
            activeReplyCollapseButton.remove();
            activeReplyCollapseButton = null;
        }
    }

    private static void removeReplyPaper(){
        removeReplySend();
        if(activeReplyPaper != null){
            activeReplyPaper.remove();
            activeReplyPaper = null;
        }
        activeReplyPaperContent = null;
        activeReplyMail = null;
    }

    /** 构建信件详情内容：标题（右带关闭按钮 发件 分割 正文/附件/回信 已读按钮 onExit 供关闭按钮与已读按钮共用（关闭详情：恢复卡片 + content 滑回））。 */
    private static void buildDetailContent(Table content, TriMail mail, Runnable onExit){
        content.top().left();

        // 顶部：标题（左）+ 关闭按钮 ×（右）——按钮放大便于点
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

        Label body = new Label(mail.body);
        body.setWrap(true);
        body.setAlignment(Align.topLeft);
        // 底部 2px：使下方回信区紧贴正
        content.add(body).left().top().growX().pad(12, 12, 2, 12).row();

        // 附件：正文下方，用与发件 正文同款的分割线分隔；可点“收取附件”执行动
        if(TriInbox.hasAttachment(mail)){
            Image div2 = divider();
            content.add(div2).growX().height(DIVIDER_THICKNESS).padLeft(12).padRight(12).row();
            content.add("[accent]" + bundle("tri.mail.attachment") + mail.attachment).left().growX().pad(12).row();

            TextButton collect = new TextButton(bundle("tri.mail.collect"));
            boolean done = TriInbox.attachmentCollected(mail);
            if(done){
                collect.setText(bundle("tri.mail.collected"));
                collect.setDisabled(true);
            }
            collect.clicked(() -> {
                TriInbox.collectAttachment(mail);
                collect.setText(bundle("tri.mail.collected"));
                collect.setDisabled(true);
                refreshReadState(); // 附件收取后刷新已读/未读状态（角标 + 列表）
            });
            content.add(collect).size(130f, 44f).pad(8).row();
        }

        // 回信按钮/回信纸改为详情卡片外部元素，不再放进正文 Table ?
        // “已读”按钮：被按下时与退出按?透明按钮一样触发退出（关闭详情：恢复卡?+ content 滑回）；
        // 已读状态时按钮 disabled（不可按下），文字置灰（回归改动前：仅文字置灰，不整体着色）
        TextButton readBtn = new TextButton(bundle("tri.mail.back"));
        if(TriInbox.isReadBtnClicked(mail)){
            readBtn.setDisabled(true); // 已读：disabled 不可按下
            readBtn.getLabel().setColor(Color.gray); // 文字置灰（回归改动前
        }
        readBtn.clicked(() -> {
            TriInbox.markReadBtnClicked(mail); // 记忆置灰状
            readBtn.setDisabled(true); // 置灰 + 不可按下
            readBtn.getLabel().setColor(Color.gray); // 文字置灰（回归改动前
            if(onExit != null) onExit.run(); // 触发同退出的行为：关闭详情（closeDetail 内已统一调用 refreshReadState
        });
        content.add(readBtn).size(100f, 50f).pad(10);
    }

    /** 回信正文：优先硬编码 replyText（中文示例信，不本地化）；否bundle（tri.mail.reply.<key>）。 */
    private static String replyTextOf(TriMail mail){
        String text = mail.replyText != null ? mail.replyText : bundle("tri.mail.reply." + mail.key);
        if(mail.replyText == null && text.equals("tri.mail.reply." + mail.key)) return ""; // 未配置保持空
        return text;
    }

    /** 按当前分类过滤（历史按最后阅读时间倒序）。传入已解锁邮件列表，避免重复遍。 */
    private static Seq<TriMail> mailsFor(Filter f, Seq<TriMail> all){
        switch(f){
            case READ: return filter(all, true);
            case UNREAD: return filter(all, false);
            case HISTORY:{
                Seq<TriMail> r = filter(all, true);
                r.sort((a, b) -> Long.compare(TriInbox.readTime(b), TriInbox.readTime(a))); // 最后阅读的在前
                return r;
            }
            default: return all; // ALL，且限定当前作用
        }
    }

    /** 按已读状态过滤出新的列表（复用传入的解锁列表，不重复遍历 TriInbox）。 */
    private static Seq<TriMail> filter(Seq<TriMail> all, boolean read){
        Seq<TriMail> r = new Seq<>();
        for(TriMail m : all) if(TriInbox.isRead(m) == read) r.add(m);
        return r;
    }

    /** 统计某分类中的未读数量（已读/历史类恒0；全未读类返回未读总数，一次遍历计数）。 */
    private static int unreadIn(Seq<TriMail> all, Filter f){
        if(f == Filter.READ || f == Filter.HISTORY) return 0;
        int n = 0;
        for(TriMail m : all) if(!TriInbox.isRead(m)) n++;
        return n;
    }

    static String bundle(String key){
        return Core.bundle.get(key, key);
    }
}
