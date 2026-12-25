package triangle.black.TMail;

import arc.Core;
import arc.files.Fi;
import arc.graphics.Color;
import arc.graphics.Gl;
import arc.graphics.Pixmap;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Lines;
import arc.graphics.g2d.TextureRegion;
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

    // ===== 入场 / 列表重建动画参数 =====

    /** 按钮组入场：按从左到右（先左列后右列）、每列从上到下依次开始显示的间隔（秒）。 */
    private static final float BUTTON_ENTRANCE_STAGGER = 0.07f;
    /** 单个按钮逐渐显示的时长（秒）。 */
    private static final float BUTTON_ENTRANCE_FADE_DURATION = 0.16f;
    /** 单个按钮显示完成后，m/n 从初始值 (0, 1) 平滑弹起到对应目标值的时长（秒）。 */
    private static final float BUTTON_ENTRANCE_POP_DURATION = 0.28f;
    /** 打开界面后到内容列表首次重建的延迟（秒）。 */
    private static final float CONTENT_OPEN_DELAY = 0.1f;
    /** 打开界面/重建后，新列表通过调整滚动程度从屏幕上方沿椭圆轨迹向下滚入的时长（秒）。 */
    private static final float CONTENT_ENTER_DURATION = 0.55f;
    /** 删除旧列表前，旧列表通过调整滚动程度向下滚出屏幕的时长（秒）。 */
    private static final float CONTENT_EXIT_DURATION = 0.28f;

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

    // ===== 列表两侧装饰线与状态三角 =====

    /** -line 贴图的透明度。 */
    private static final float FRAME_LINE_ALPHA = 0.7f;
    /** -line2 贴图的透明度。 */
    private static final float FRAME_LINE2_ALPHA = 0.5f;
    /** -tri 贴图在其基础显示尺寸上的额外缩放比例。 */
    private static final float FRAME_TRI_SCALE = 0.7f;
    /** 状态三角的显示尺寸占屏幕短边的比例（1080p 下约 75px，再乘以 FRAME_TRI_SCALE）。 */
    private static final float FRAME_TRI_SIZE_FACTOR = 0.07f;
    /** line2 比 line 晚开始入场的时间（秒）。 */
    private static final float FRAME_LINE2_EXTRA_DELAY = 0.1f;
    /** 单条 line 从屏幕中心小尺寸放大到满屏并淡入的时长（秒）。 */
    private static final float FRAME_ENTRANCE_DURATION = 0.4f;
    /** line 到位后，-tri 平滑显示出来的时长（秒）。 */
    private static final float FRAME_TRI_REVEAL_DURATION = 0.2f;
    /** line 入场起始缩放比例（以屏幕中心为缩放中心）。 */
    private static final float FRAME_ENTRANCE_START_SCALE = 0.2f;
    /** 刷新键退场：line / line2 以屏幕中心为原点放大并淡出的时长（秒）；缩放为线性，前半段结束时正好放大约一半。 */
    private static final float FRAME_REFRESH_EXIT_DURATION = 0.24f;
    /** 刷新键退场：line / line2 在缩放进度达到该比例时透明度已经降为 0（0.5 = 缩放到一半左右时完全消失）。 */
    private static final float FRAME_REFRESH_EXIT_FADE_PORTION = 0.5f;
    /** 刷新键退场：line / line2 放大到的最终倍数。 */
    private static final float FRAME_REFRESH_EXIT_END_SCALE = 1.55f;
    /** 刷新键退场：-tri 冻结原位快速渐隐的时长（秒）。 */
    private static final float FRAME_REFRESH_TRI_FADE_DURATION = 0.06f;
    /** 左侧速度三角相对左曲线中点的最大行程（曲线参数 0~1 的偏移量）。 */
    private static final float LEFT_TRI_MAX_TRAVEL = 0.35f;
    /** 左侧速度三角达到最大行程对应的滚动速度（相对屏幕高度/秒）。 */
    private static final float LEFT_TRI_FULL_SPEED_FACTOR = 1.8f;
    /** 列表滚动速度的平滑速度（越大越跟手，但抖动越明显）。 */
    private static final float SCROLL_VELOCITY_SMOOTH_SPEED = 12f;

    /**
     * 从 TmailMenu-line.png 实测采样的左右曲线横向归一化坐标（u，0~1，图像从左到右），
     * 参数 p 从曲线最上端 0 线性增加到最下端 1，每档间隔 0.05，共 21 个采样点。
     */
    private static final float[] LINE_CURVE_LEFT_U = {
        0.38678f, 0.37747f, 0.36979f, 0.36328f, 0.35794f,
        0.35365f, 0.35026f, 0.34766f, 0.34583f, 0.34479f,
        0.34453f, 0.34505f, 0.34635f, 0.34844f, 0.35130f,
        0.35495f, 0.35964f, 0.36536f, 0.37227f, 0.38034f,
        0.39023f
    };
    private static final float[] LINE_CURVE_RIGHT_U = {
        0.61266f, 0.62227f, 0.62982f, 0.63646f, 0.64167f,
        0.64609f, 0.64948f, 0.65208f, 0.65391f, 0.65495f,
        0.65521f, 0.65469f, 0.65339f, 0.65130f, 0.64844f,
        0.64479f, 0.64010f, 0.63438f, 0.62747f, 0.61940f,
        0.60951f
    };
    /** 曲线最上端 / 最下端在贴图中的纵向归一化坐标（y 向上，0~1）。 */
    private static final float LINE_CURVE_TOP_V = 0.82778f;
    private static final float LINE_CURVE_BOTTOM_V = 0.17315f;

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
    private static final float BUTTON_REST_N = 1.035f;
    private static final float BUTTON_REST_M = 0.01f;
    /** 升起状态（鼠标悬停）：m、n 同时扩大，-bottom / -ui 沿射线进一步向外展开。 */
    private static final float BUTTON_HOVER_N = 1.05f;
    private static final float BUTTON_HOVER_M = 0.02f;
    /** 按下状态：m、n 同时缩小（仍保持 n>1、m>0），-bottom / -ui 向屏幕中心方向收拢。 */
    private static final float BUTTON_PRESS_N = 1.01f;
    private static final float BUTTON_PRESS_M = 0.005f;
    /** 接通状态（筛选类按钮当前被选中）：m、n 位于按下与常态之间，表示按键保持“已接通”但未完全弹回常态。 */
    private static final float BUTTON_ACTIVE_N = 1.020f;
    private static final float BUTTON_ACTIVE_M = 0.007f;
    /** 接通状态下 -back 贴图平滑变亮到的目标颜色（透明度仍使用 {@link #BUTTON_BACK_ALPHA}）。 */
    private static final Color BUTTON_ACTIVE_BACK_COLOR = Color.valueOf("6A6A6A");
    /** m、n 状态切换与接通变色的平滑速度（越大越跟手）。 */
    private static final float BUTTON_ANIM_SPEED = 14f;

    // ===== “天球”整体透视倾斜参数 =====

    /** 鼠标天球效果统一加强倍数（倾斜角与偏移系数一起放大），让鼠标变化与滚动滑动更容易区分。 */
    private static final float SPHERE_MOUSE_EFFECT_BOOST = 1.5f;

    /** 按钮组（两侧按钮层）到达屏幕边缘时的最大倾斜角（度）：原 ±6° × 1.5 = ±9°。 */
    private static final float BUTTON_SPHERE_MAX_TILT_DEGREES = 6f * SPHERE_MOUSE_EFFECT_BOOST;
    /** 内容组（信件列表 / 详情层）到达屏幕边缘时的最大倾斜角（度）：原 3° × 1.5 = 4.5°。 */
    private static final float CONTENT_SPHERE_MAX_TILT_DEGREES = 3f * SPHERE_MOUSE_EFFECT_BOOST;
    /** -line 层（含跟随其的 -tri）到达屏幕边缘时的最大倾斜角（度）：原 4.5° × 1.5 = 6.75°。 */
    private static final float LINE_SPHERE_MAX_TILT_DEGREES = 4.5f * SPHERE_MOUSE_EFFECT_BOOST;
    /** -line2 层到达屏幕边缘时的最大倾斜角（度）：原 1.5° × 1.5 = 2.25°。 */
    private static final float LINE2_SPHERE_MAX_TILT_DEGREES = 1.5f * SPHERE_MOUSE_EFFECT_BOOST;
    /**
     * 按钮组（两侧按钮层）到达屏幕边缘时的最大偏移量：屏幕短边的 3%。
     * 偏移方向与鼠标相对屏幕中心的方向相反（鼠标向右时画面向左偏）。
     */
    private static final float BUTTON_SPHERE_OFFSET_FACTOR = 0.02f * SPHERE_MOUSE_EFFECT_BOOST;
    /**
     * 内容组到达屏幕边缘时的最大偏移量：屏幕短边的 1.5%。
     * 比按钮组小，两者按不同幅度反向偏移，形成前后景错位视差。
     */
    private static final float CONTENT_SPHERE_OFFSET_FACTOR = 0.01f * SPHERE_MOUSE_EFFECT_BOOST;
    /** -line 层偏移系数：介于按钮组与内容组之间。 */
    private static final float LINE_SPHERE_OFFSET_FACTOR = 0.015f * SPHERE_MOUSE_EFFECT_BOOST;
    /** -line2 层偏移系数：最弱。 */
    private static final float LINE2_SPHERE_OFFSET_FACTOR = 0.005f * SPHERE_MOUSE_EFFECT_BOOST;

    // ===== 内容滚动驱动的“天球滑动”参数 =====
    // 按列表滚动速度产生竖直方向的瞬时偏移（方向与内容滚动方向相反），速度停下后平滑回到原位。
    // 程度关系：-line2 > 内容组 > -line；按钮组不参与。
    /** 列表横向/纵向滚动达到该速度（屏幕高度的倍数 / 秒）时滑动偏移达到最大值。 */
    private static final float SPHERE_SCROLL_FULL_SPEED_FACTOR = 0.9f;
    /** 滚动滑动平滑跟随速度（越大越跟手，停下后回弹越干脆）。 */
    private static final float SPHERE_SCROLL_SHIFT_SMOOTH_SPEED = 10f;
    /** -line2 层滚动滑动最大偏移量（屏幕短边比例）：最强。 */
    private static final float LINE2_SPHERE_SCROLL_SHIFT_FACTOR = 0.036f;
    /** 内容组滚动滑动最大偏移量（屏幕短边比例）：居中。 */
    private static final float CONTENT_SPHERE_SCROLL_SHIFT_FACTOR = 0.024f;
    /** -line 层滚动滑动最大偏移量（屏幕短边比例）：最弱。 */
    private static final float LINE_SPHERE_SCROLL_SHIFT_FACTOR = 0.012f;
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
    /** 内容层（信件列表 + 详情页）的透视倾斜容器。 */
    private static SphereGroup contentSphere;
    /** -line（含 -tri）所在层的透视倾斜容器：强度介于按钮组与内容组之间。 */
    private static SphereGroup lineSphere;
    /** -line2 所在层的透视倾斜容器：强度最弱。 */
    private static SphereGroup line2Sphere;
    /** 两侧按钮层的透视倾斜容器（位于最上层）。 */
    private static SphereGroup buttonSphere;
    /** -line + -tri 覆盖层与 -line2 覆盖层引用：用于只在打开界面时播放入场动画。 */
    private static TmailLineOverlay lineOverlay;
    private static TmailLineOverlay line2Overlay;
    private static float animSpeed = 1f;

    /** 当前列表筛选模式；默认“全部”，四个筛选按键互斥且始终有一个处于接通状态。 */
    private enum Filter{ ALL, READ, UNREAD, HISTORY }
    private static Filter currentFilter = Filter.ALL;

    /** 列表重建/进场动画代次：每次新动画递增，过期的延迟任务与回调自动失效。 */
    private static int contentAnimToken = 0;
    /** 打开界面后等待延迟重建内容列表期间为 true。 */
    private static boolean contentPendingOpen = false;
    /** 远端刷新开始时旧列表正在整体滚出、尚未 clearPage；此时忽略筛选/列表刷新，避免覆盖该过渡的回调。 */
    private static boolean contentSweepInProgress = false;
    /** 刷新键触发的完整过渡（line 退场 → 内容刷新 → line 再次入场）是否正在前半段执行；期间忽略筛选/重复刷新。 */
    private static boolean refreshSequenceActive = false;
    /** 刷新过渡代次：页面重建/关闭或新过渡启动时递增，使旧的退场/入场回调失效。 */
    private static int refreshSeqToken = 0;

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

    /** line 贴图左右曲线实际覆盖的横向宽度占贴图宽度的比例（用于约束刷新点列的长度）。 */
    static float lineCurveVisibleWidthRatio(){
        float minU = 1f, maxU = 0f;
        for(float u : LINE_CURVE_LEFT_U){
            minU = Math.min(minU, u);
        }
        for(float u : LINE_CURVE_RIGHT_U){
            maxU = Math.max(maxU, u);
        }
        return Math.max(0f, maxU - minU);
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
        // 调试版：原本这里调用 playLogoIntro(story)，现改为按钮组 3D 翻入 + 延迟重建内容列表
        startOpeningSequence();
    }

    public static void show(boolean story){
        TriSetting.pauseGameForTmail();
        openInbox(story);
        startOpeningSequence();
    }

    /** 创建并显示收件箱空壳（毛玻璃背景 + 标题 + 关闭按钮），不构建 content。 */
    private static void openInbox(boolean story){
        storyScope = story;
        animSpeed = TriSetting.tmailAnimMultiplier();

        if(inbox == null){
            inbox = new BaseDialog("");
            // 支持键盘 ESC（及移动端返回键）直接退出 Tmail
            inbox.closeOnBack();
            // 原版底部退出键已移除，退出改由画面左侧的 esc 按钮或键盘 ESC 负责
            inbox.hidden(() -> {
                TriSetting.resumeGameAfterTmail();
                exitAnimating = false;
                if(blur != null){
                    blur.remove();
                    blur = null;
                }
                clearPage();
                TriMailRefreshController.onInboxHidden();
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

    /** 取消尚未完成的内容列表动画与延迟重建，防止旧回调操作新页面。 */
    private static void cancelContentTransitions(){
        contentAnimToken++;
        refreshSeqToken++;
        refreshSequenceActive = false;
        contentPendingOpen = false;
        contentSweepInProgress = false;
        if(lastContent != null){
            lastContent.clearActions();
        }
        if(listTable != null){
            listTable.cancelScrollAnimation();
        }
    }

    /** 清空页面内的 content（以及卡片引用）。 */
    static void clearPage(){
        cancelContentTransitions();
        if(activeDetail != null){
            activeDetail.clearActions();
            activeDetail.remove();
            activeDetail = null;
        }
        cardNodes.clear();
        senderLabels.clear();
        listTable = null;
        contentLayer = null;
        lineOverlay = null;
        line2Overlay = null;
        disposePageGroup();
        removeSideButtons();
        TriMailRefreshController.clearLoadingReference();
        if(inbox != null){
            inbox.cont.clearChildren();
        }
        lastContent = null;
    }

    /**
     * 进入刷新加载态：保留旧页面结构与两侧按钮组（旧列表和 line / line2 已完成退场），
     * 将刷新点列挂入与 line 贴图参数相同（倾斜、偏移、滚动滑动系数一致）的天球层。
     */
    static void installRefreshDots(TmailRefreshDotsOverlay dots){
        if(activeDetail != null){
            activeDetail.clearActions();
            activeDetail.remove();
            activeDetail = null;
        }
        // 点阵显示期间隐藏旧内容层及其天球容器，避免旧列表因滚动动画结束后回退到 ScrollPane 实际位置而重新露出。
        if(contentLayer != null){
            contentLayer.visible = false;
        }
        if(contentSphere != null){
            contentSphere.visible = false;
        }
        if(lineSphere != null){
            lineSphere.add(dots);
            lineSphere.invalidate();
            return;
        }

        // 兜底：若页面大组尚未建立，则直接创建与 line 同参数的天球层挂到对话框内容区。
        SphereGroup dotsSphere = new SphereGroup(LINE_SPHERE_MAX_TILT_DEGREES, LINE_SPHERE_OFFSET_FACTOR,
            LINE_SPHERE_SCROLL_SHIFT_FACTOR);
        dotsSphere.add(dots);
        lineSphere = dotsSphere;
        if(inbox != null){
            inbox.cont.add(dotsSphere).grow();
        }
    }

    /**
     * 模组资讯刷新结束后的列表就地重建：
     * 保留现有按钮组与页面大组，按当前筛选重新填充列表，并播放与战役页刷新一致的
     * 新列表滚入 + line / line2 / tri 入场动画。
     */
    static void rebuildListForRefresh(){
        if(inbox == null || !inbox.isShown()) return;
        if(listTable == null || lastContent == null || contentLayer == null){
            build(inbox, true);
            return;
        }
        if(activeDetail != null) closeDetail();
        if(sideButtonLayer != null) sideButtonLayer.syncActiveStates();
        contentSweepInProgress = false;
        // 重建顺序：先临时抬高列表滚动位置（置于屏幕外）→ 新建完整内容列表 → 滑入并恢复显示
        populateAndPlayContentEntrance(lastContent, filteredMails(), null);
        if(contentLayer != null) contentLayer.visible = true;
        if(contentSphere != null) contentSphere.visible = true;
    }

    /** 释放内容/装饰线/按钮各层及其倾斜容器的离屏缓冲，避免重建界面或关闭时残留 FBO。 */
    private static void disposePageGroup(){
        if(line2Sphere != null){
            line2Sphere.disposeFbo();
            line2Sphere = null;
        }
        if(contentSphere != null){
            contentSphere.disposeFbo();
            contentSphere = null;
        }
        if(lineSphere != null){
            lineSphere.disposeFbo();
            lineSphere = null;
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

    /** 重建收件箱内容：按当前筛选模式取出已解锁邮件，以单列卡片列表展示，整个 content 居中于屏幕。 */
    static void build(BaseDialog dlg){
        build(dlg, false, null);
    }

    /** 重建界面并可选择播放内容组入场动画（新列表滚入，停稳后 line / tri / line2 入场）。 */
    static void build(BaseDialog dlg, boolean animateContentEntrance){
        build(dlg, animateContentEntrance, null);
    }

    private static void build(BaseDialog dlg, boolean animateContentEntrance, Runnable onRolledIn){
        TriMailRefreshController.removeLoading();
        clearPage();
        Seq<TriMail> all = TriInbox.unlocked(storyScope);
        Seq<TriMail> shown = mailsForFilter(all, currentFilter);
        Table content = createPage(dlg);
        if(animateContentEntrance){
            populateAndPlayContentEntrance(content, shown, onRolledIn);
        }else{
            resetListScroll();
            listTable.holdTemporaryScroll(listTable.topOutScroll());
            populateList(listTable, shown);
            startContentRollIn(content, onRolledIn);
        }
        if(!storyScope) TriModInfo.refreshIfStale();
    }

    /**
     * 打开界面时的入场流程：
     * 1. 立即构建内容层空壳与两侧按钮层，按钮组按“左到右、上到下”依次淡入显示后再弹起；
     * 2. 稍作延迟后首次重建内容列表，新列表从屏幕上方外侧向下滚入到居中位置。
     */
    private static void startOpeningSequence(){
        TriMailRefreshController.removeLoading();
        Table content = createPage(inbox);

        if(sideButtonLayer != null){
            sideButtonLayer.startEntrance();
        }
        // line / line2 先处于隐藏初始状态，等内容组真正开始入场后再启动等待计时
        if(lineOverlay != null) lineOverlay.prepareEntrance();
        if(line2Overlay != null) line2Overlay.prepareEntrance();

        // 模组资讯页初次打开若触发远端刷新，直接从点阵加载页开始，不先播放旧内容列表入场。
        boolean openingRefresh = !storyScope && TriModInfo.refreshIfStale();
        if(openingRefresh){
            contentAnimToken++;
            contentPendingOpen = false;
            TriMailRefreshController.showLoadingTable(false);
            return;
        }

        contentAnimToken++;
        contentPendingOpen = true;
        final int token = contentAnimToken;
        content.clearActions();
        content.actions(
                Actions.delay(anim(CONTENT_OPEN_DELAY)),
                Actions.run(() -> {
                    if(token != contentAnimToken || !contentPendingOpen || lastContent != content
                            || inbox == null || !inbox.isShown()) return;
                    contentPendingOpen = false;
                    populateAndPlayContentEntrance(content, filteredMails(), null);
                })
        );
    }

    /** 新建内容层 + 列表空壳 + 两侧按钮层，并挂到页面上；此时 MailList 尚未填充卡片。 */
    private static Table createPage(BaseDialog dlg){
        cardNodes.clear();
        senderLabels.clear();

        Table content = new Table();
        content.center();

        // 竖直向下的邮件列表：自定义 WidgetGroup 容器（不走 Table/Cell 的固定尺寸约束，卡片可动态改长宽）
        MailList list = new MailList();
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
        // 内容层 + 两侧装饰线层 + 按钮组合并为一个大组（Stack）。
        // 绘制/层次从底到顶：-line2（天球效果最弱）→ 内容组（列表/详情）→ -line（含 -tri，效果强于内容组）→ 按钮组（最强）。
        // 详情页挂到内容层里，因此详情被打开时位于 -line 层与按钮层之下。
        Stack contentStack = new Stack();
        contentStack.add(content);
        contentLayer = contentStack;

        SphereGroup cSphere = new SphereGroup(CONTENT_SPHERE_MAX_TILT_DEGREES, CONTENT_SPHERE_OFFSET_FACTOR,
            CONTENT_SPHERE_SCROLL_SHIFT_FACTOR);
        cSphere.add(contentStack);

        TmailLineOverlay l2Overlay = new TmailLineOverlay(false, "Tmail/TmailMenu-line2", FRAME_LINE2_ALPHA);
        line2Overlay = l2Overlay;
        SphereGroup l2Sphere = new SphereGroup(LINE2_SPHERE_MAX_TILT_DEGREES, LINE2_SPHERE_OFFSET_FACTOR,
            LINE2_SPHERE_SCROLL_SHIFT_FACTOR);
        l2Sphere.add(l2Overlay);

        TmailLineOverlay lOverlay = new TmailLineOverlay(true, "Tmail/TmailMenu-line", FRAME_LINE_ALPHA);
        lineOverlay = lOverlay;
        SphereGroup lSphere = new SphereGroup(LINE_SPHERE_MAX_TILT_DEGREES, LINE_SPHERE_OFFSET_FACTOR,
            LINE_SPHERE_SCROLL_SHIFT_FACTOR);
        lSphere.add(lOverlay);

        SphereGroup bSphere = new SphereGroup(BUTTON_SPHERE_MAX_TILT_DEGREES, BUTTON_SPHERE_OFFSET_FACTOR, 0f);
        bSphere.add(buildSideButtons());

        Stack group = new Stack();
        group.touchable = Touchable.childrenOnly;
        group.add(l2Sphere);
        group.add(cSphere);
        group.add(lSphere);
        group.add(bSphere);
        line2Sphere = l2Sphere;
        contentSphere = cSphere;
        lineSphere = lSphere;
        buttonSphere = bSphere;
        pageGroup = group;
        dlg.cont.add(group).grow();
        lastContent = content;
        return content;
    }

    /**
     * 通过调整列表的滚动程度，让新列表从屏幕上方沿摩天轮椭圆轨迹向下滚入；
     * 卡片在滚入过程中自然复用椭圆的缩放、透明度和远近叠放效果。
     */
    private static void startContentRollIn(Table content){
        startContentRollIn(content, null);
    }

    /**
     * 通过调整列表的滚动程度，让新列表从屏幕上方沿摩天轮椭圆轨迹向下滚入；
     * 卡片在滚入过程中自然复用椭圆的缩放、透明度和远近叠放效果。
     *
     * @param onRolledIn 新列表完全滚入并停稳后的回调（刷新键流程用于在此之后重播 line 入场）
     */
    private static void startContentRollIn(Table content, Runnable onRolledIn){
        startContentRollIn(content, onRolledIn, true);
    }

    /**
     * 通过调整列表的滚动程度，让新列表从屏幕上方沿摩天轮椭圆轨迹向下滚入。
     *
     * @param autoStartQueuedLines 为 true 时沿用打开界面流程：滚入开始后延迟启动已排队的 line 入场；
     *                             为 false 时保持隐藏，由外层在列表停稳后显式播放 line 入场（刷新/筛选重建共用）
     */
    private static void startContentRollIn(Table content, Runnable onRolledIn, boolean autoStartQueuedLines){
        if(listTable == null || lastContent != content){
            if(onRolledIn != null) onRolledIn.run();
            return;
        }
        MailList list = listTable;
        setLineScrollShiftEnabled(false);
        resetListScroll();
        list.startScrollAnimation(
                list.topOutScroll(), 0f,
                anim(CONTENT_ENTER_DURATION), Interp.pow3Out,
                () -> {
                    setLineScrollShiftEnabled(true);
                    if(onRolledIn != null) onRolledIn.run();
                });
        if(autoStartQueuedLines){
            // 打开界面时的首次内容入场：line 与内容组滑入同时开始，tri 仍在 line 到位后显示；
            // line2 保持相对 line 晚 FRAME_LINE2_EXTRA_DELAY 的节奏。
            if(lineOverlay != null && lineOverlay.isEntranceQueued()){
                lineOverlay.startEntrance(0f);
            }
            if(line2Overlay != null && line2Overlay.isEntranceQueued()){
                line2Overlay.startEntrance(anim(FRAME_LINE2_EXTRA_DELAY));
            }
        }
    }

    /**
     * 临时开关 line / line2（含 tri）天球层的“列表滚动速度驱动滑动”分量。
     * 内容组入场期间关闭，避免内容列表滑入产生的滚动速度把刚入场的 line 推离屏幕中心；
     * 鼠标倾斜、鼠标偏移等其他天球效果仍保持生效。
     */
    private static void setLineScrollShiftEnabled(boolean enabled){
        if(lineSphere != null) lineSphere.setScrollShiftEnabled(enabled);
        if(line2Sphere != null) line2Sphere.setScrollShiftEnabled(enabled);
    }

    /** 列表内容替换后回到顶部。 */
    private static void resetListScroll(){
        if(listTable != null && listTable.parent instanceof ScrollPane){
            ((ScrollPane)listTable.parent).setScrollYForce(0f);
        }
    }

    /**
     * 让当前内容列表通过减小滚动程度整体向下滚出屏幕，结束后执行 onDone（供远端资讯刷新过渡复用）。
     * 期间若页面被关闭或又触发了新的列表动画，旧回调会因代次不匹配而失效。
     */
    static void animateContentOut(Runnable onDone){
        Table content = lastContent;
        MailList list = listTable;
        if(content == null || list == null){
            if(onDone != null) onDone.run();
            return;
        }
        content.clearActions();
        contentPendingOpen = false;
        contentSweepInProgress = true;
        // 退场优先于尚未完成的入场：恢复 line 的滚动驱动天球效果，避免入场回调被覆盖后一直处于禁用状态。
        setLineScrollShiftEnabled(true);
        final int token = ++contentAnimToken;
        list.startScrollAnimation(
                list.currentEffectiveScroll(), list.bottomOutScroll(),
                anim(CONTENT_SWEEP_DURATION), Interp.pow2In,
                () -> {
                    // 删除阶段：此时临时滚动偏移仍保持在屏幕外，先删除旧列表；
                    // 随后再结束临时滚动偏移，避免 ScrollPane 实际滚动位置暴露旧卡片造成闪回。
                    if(token != contentAnimToken || lastContent != content || listTable != list) return;
                    clearListContent(list);
                },
                () -> {
                    contentSweepInProgress = false;
                    if(token != contentAnimToken || lastContent != content) return;
                    if(onDone != null) onDone.run();
                });
    }

    /** 创建一张独立的缩略卡片 Table。 */
    private static MailCard card(TriMail mail){
        MailCard card = new MailCard(mail);
        cardNodes.add(card);
        senderLabels.put(mail, card.senderLabel);
        return card;
    }

    // ===== 筛选 / 侧边按钮行为 =====

    /** 按筛选模式从已解锁邮件中取出要展示的列表；READ / UNREAD / ALL 直接沿用 TriInbox 的默认顺序。 */
    private static Seq<TriMail> mailsForFilter(Seq<TriMail> all, Filter f){
        switch(f){
            case READ: return filterByRead(all, true);
            case UNREAD: return filterByRead(all, false);
            case HISTORY:{
                Seq<TriMail> r = filterByRead(all, true);
                // 阅读历史：按最后阅读时间倒序，最新阅读的排在最上方，从上到下依次更早
                r.sort((a, b) -> Long.compare(TriInbox.readTime(b), TriInbox.readTime(a)));
                return r;
            }
            default: return all;
        }
    }

    private static Seq<TriMail> filterByRead(Seq<TriMail> all, boolean read){
        Seq<TriMail> out = new Seq<>();
        for(TriMail m : all) if(TriInbox.isRead(m) == read) out.add(m);
        return out;
    }

    /** 仅删除当前列表中的卡片与空态提示，保留 MailList 容器本身。 */
    private static void clearListContent(MailList list){
        list.clearCards();
        cardNodes.clear();
        senderLabels.clear();
    }

    /** 用给定邮件重建 MailList 的子卡片（同时刷新全局卡片/发件人引用）。 */
    private static void populateList(MailList list, Seq<TriMail> shown){
        clearListContent(list);
        if(shown.isEmpty()){
            list.setEmptyLabel(new Label("[#7f8c8d]" + bundle("tri.mail.empty")));
        }else{
            for(TriMail m : shown) list.addCard(card(m));
        }
        list.invalidateHierarchy();
    }

    /** 当前列表是否已经与目标邮件序列（内容对象与顺序）完全一致。 */
    private static boolean listMatches(MailList list, Seq<TriMail> shown){
        if(list.cards.size != shown.size) return false;
        for(int i = 0; i < shown.size; i++){
            if(list.cards.get(i).mail != shown.get(i)) return false;
        }
        return true;
    }

    private static Seq<TriMail> filteredMails(){
        return mailsForFilter(TriInbox.unlocked(storyScope), currentFilter);
    }

    /**
     * 下一帧按当前筛选条件同步 MailList：已读状态变化时调用。
     * 延后一帧，避免在卡片点击事件派发过程中移除卡片本身。
     */
    private static void scheduleListRefresh(){
        if(currentFilter == Filter.ALL) return;
        Core.app.post(() -> {
            if(inbox == null || !inbox.isShown() || listTable == null) return;
            Seq<TriMail> shown = filteredMails();
            if(listMatches(listTable, shown)) return;
            // 已读状态变化时只原地同步列表（可能正打开详情），不播放整表滚出/滚入，避免详情页一起移动
            populateList(listTable, shown);
        });
    }

    /** 按钮名称 → 对应筛选模式；esc / re 不是筛选键，返回 null（没有接通状态）。 */
    private static Filter filterOfButton(String name){
        if("read".equals(name)) return Filter.READ;
        if("notRead".equals(name)) return Filter.UNREAD;
        if("wasRead".equals(name)) return Filter.HISTORY;
        if("all".equals(name)) return Filter.ALL;
        return null;
    }

    private static boolean isButtonActive(String name){
        Filter f = filterOfButton(name);
        return f != null && f == currentFilter;
    }

    /** 侧边按钮点击入口（下一帧执行，避免重建页面时仍在按钮自身的事件派发中）。 */
    private static void onSideButtonClicked(String name){
        if(inbox == null || !inbox.isShown()) return;
        if("esc".equals(name)){
            inbox.hide();
            return;
        }
        if("re".equals(name)){
            refreshMailContent();
            return;
        }
        Filter target = filterOfButton(name);
        if(target != null) selectFilter(target);
    }

    /** 切换筛选模式并同步列表与按钮接通状态；点击已接通的筛选键保持现状（四个筛选键互斥，始终有一个接通）。
     *  注意：筛选切换不重建侧边按钮，只就地刷新列表与 active 标记，
     *  这样鼠标仍悬停在按钮上时按钮对象不会更换，执行完动作后仍保持悬停状态的 m、n 值。 */
    private static void selectFilter(Filter target){
        if(currentFilter == target || refreshSequenceActive) return;
        if(activeDetail != null) closeDetail();
        currentFilter = target;
        if(inbox != null && inbox.isShown()){
            if(listTable != null){
                applyFilterInPlace();
            }else{
                build(inbox);
            }
        }
    }

    /**
     * 就地按当前筛选模式重建列表内容并同步按钮接通状态（保留按钮层与悬停状态）。
     * 旧列表先整体向下滚出屏幕，在仍保持屏幕外偏移时删除旧卡片，再结束临时偏移；
     * 重建时先把列表临时放到屏幕外，再新建完整列表并滑入。
     */
    private static void applyFilterInPlace(){
        applyFilterInPlace(null);
    }

    /**
     * 就地按当前筛选模式重建列表内容并同步按钮接通状态（保留按钮层与悬停状态）。
     * 旧列表先整体向下滚出屏幕，结束后才删除旧卡片、填入新列表，并让新列表从屏幕上方滚入。
     *
     * @param onRolledIn 新列表滚入并停稳后的回调；没有旧列表需要等待时同样会在滚入完成后调用
     */
    private static void applyFilterInPlace(Runnable onRolledIn){
        if(listTable == null || lastContent == null){
            if(onRolledIn != null) onRolledIn.run();
            return;
        }
        Table content = lastContent;
        if(sideButtonLayer != null){
            sideButtonLayer.syncActiveStates();
        }
        // 刷新过渡正在移出旧列表：只更新筛选状态，等刷新完成后的 build 按新筛选重建
        if(contentSweepInProgress) return;

        // 打开界面后的首轮延迟重建尚未完成：取消延迟，直接按当前筛选滚入，没有旧列表需要滚出。
        if(contentPendingOpen){
            content.clearActions();
            contentPendingOpen = false;
            contentAnimToken++;
            populateAndPlayContentEntrance(content, filteredMails(), onRolledIn);
            return;
        }

        // 旧列表先通过减小滚动程度整体向下滚出椭圆/屏幕（同时 line 装饰线退场），
        // 退场结束时在仍保持屏幕外偏移的状态下删除旧卡片，再按标准重建顺序填入新列表并入场。
        playContentExitAnimation(() -> {
            if(lastContent != content || inbox == null || !inbox.isShown()) return;
            populateAndPlayContentEntrance(content, filteredMails(), onRolledIn);
        });
    }

    /**
     * 内容组出场动画：装饰线 line / line2 / tri 退场，同时当前列表通过减小滚动程度向下滚出屏幕。
     * 等旧列表与 line 们都完全退场后才回调（供刷新过渡/筛选重建共用）。
     *
     * @param onDone 旧列表与装饰线完全退场后的回调
     */
    static void playContentExitAnimation(Runnable onDone){
        final int[] remaining = {2};
        Runnable step = () -> {
            if(--remaining[0] == 0 && onDone != null) onDone.run();
        };
        playLineExitAnimation(step);
        animateContentOut(step);
    }

    /**
     * 内容组入场动画：按“先临时抬高列表滚动位置 → 新建完整内容组列表 → 滑入”的顺序入场。
     * line / line2 / tri 先回到隐藏初态，line 与列表滑入同时开始，tri 仍由 line 到位后显示。
     *
     * @param content    当前内容容器（其 MailList 会在此方法内重新填充）
     * @param shown      要展示的邮件序列
     * @param onRolledIn 列表滚入并停稳后的回调（可为 null）
     */
    private static void populateAndPlayContentEntrance(Table content, Seq<TriMail> shown, Runnable onRolledIn){
        if(listTable == null || lastContent != content){
            if(onRolledIn != null) onRolledIn.run();
            return;
        }
        MailList list = listTable;
        // 内容组入场期间暂时关闭 line 层的滚动驱动天球滑动，保证 line 入场时保持在屏幕正中心。
        setLineScrollShiftEnabled(false);
        // 内容组入场期间先隐藏装饰线与三角，避免重建时直接亮着出现
        prepareLineEntranceAnimation();
        resetListScroll();
        // 1. 开始列表滚动位置临时增加：先把列表固定在屏幕上方外侧
        list.holdTemporaryScroll(list.topOutScroll());
        // 2. 新建完整的内容组列表（创建期间列表已处于屏幕外，不会在屏幕中央闪现）
        populateList(list, shown);
        // 3. 从屏幕上方滑入；line 与列表滑入同时开始（tri 由 line 到位后平滑显示）
        list.startScrollAnimation(list.topOutScroll(), 0f, anim(CONTENT_ENTER_DURATION), Interp.pow3Out,
                () -> {
                    setLineScrollShiftEnabled(true);
                    if(onRolledIn != null) onRolledIn.run();
                });
        playLineEntranceAnimation();
    }

    /** 刷新键的完整过渡流程（剧情页：内容组出场/入场动画包含 line 退场与入场）。 */
    private static void refreshMailContent(){
        if(inbox == null || !inbox.isShown()) return;
        if(storyScope){
            if(refreshSequenceActive || contentSweepInProgress) return;

            refreshSequenceActive = true;
            final int token = ++refreshSeqToken;
            // 内容刷新流程在按钮按下同一帧直接执行：
            // applyFilterInPlace 内部依次播放 内容组出场动画（line 退场 + 旧列表滚出）
            // 与 内容组入场动画（新列表滚入 + line 入场）。
            refreshStoryContent(() -> {
                if(token != refreshSeqToken || inbox == null || !inbox.isShown() || !storyScope) return;
                refreshSequenceActive = false;
            });
        }else if(!TriModInfo.isRefreshing()){
            TriModInfo.refresh(true);
        }
    }

    /** 真正执行剧情页内容刷新；可选在新列表滚入停稳后回调。 */
    private static void refreshStoryContent(Runnable onRolledIn){
        if(activeDetail != null) closeDetail();
        TriInbox.initMails();
        if(listTable != null){
            applyFilterInPlace(onRolledIn);
        }else{
            refreshSequenceActive = false;
            build(inbox, true);
        }
    }

    /** 装饰线退场：line / line2 以屏幕中心为原点放大淡出，tri 冻结原位更快渐隐；两条线都结束后回调。 */
    private static void playLineExitAnimation(Runnable onDone){
        float exitDuration = anim(FRAME_REFRESH_EXIT_DURATION);
        float triFadeDuration = anim(FRAME_REFRESH_TRI_FADE_DURATION);
        int count = (lineOverlay != null ? 1 : 0) + (line2Overlay != null ? 1 : 0);
        if(count == 0){
            if(onDone != null) onDone.run();
            return;
        }
        final int[] remaining = {count};
        Runnable step = () -> {
            if(--remaining[0] == 0 && onDone != null) onDone.run();
        };
        if(lineOverlay != null){
            lineOverlay.startExit(exitDuration, FRAME_REFRESH_EXIT_END_SCALE, triFadeDuration, step);
        }
        if(line2Overlay != null){
            line2Overlay.startExit(exitDuration, FRAME_REFRESH_EXIT_END_SCALE, triFadeDuration, step);
        }
    }

    /** 把 line / line2 / tri 归位到隐藏的入场初始状态（内容组滚动入场期间保持不可见）。 */
    private static void prepareLineEntranceAnimation(){
        if(lineOverlay != null) lineOverlay.prepareEntrance();
        if(line2Overlay != null) line2Overlay.prepareEntrance();
    }

    /** 启动 line / tri / line2 的入场：line 立即入场，line2 与其 tri 晚 FRAME_LINE2_EXTRA_DELAY。 */
    private static void playLineEntranceAnimation(){
        if(lineOverlay != null){
            lineOverlay.prepareEntrance();
            lineOverlay.startEntrance(0f);
        }
        if(line2Overlay != null){
            line2Overlay.prepareEntrance();
            line2Overlay.startEntrance(anim(FRAME_LINE2_EXTRA_DELAY));
        }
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

    /** 仅刷新已读状态：更新已存在卡片的发件人高亮，并在筛选模式下同步列表成员/历史顺序。 */
    static void refreshReadState(){
        if(inbox == null || !inbox.isShown()) return;
        for(ObjectMap.Entry<TriMail, Label> e : senderLabels){
            TriMail m = e.key;
            Label lbl = e.value;
            lbl.setText(TriInbox.isRead(m) ? m.sender : "[accent]" + m.sender);
        }
        // 全部模式下卡片成员与顺序不变，只需更新上面的发件人高亮；
        // 已读/未读/历史模式下列表成员或顺序会随已读状态变化，下一帧同步。
        scheduleListRefresh();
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
     * 透视反算 + 偏移 shader：先把最终屏幕像素减去本层偏移量，再通过逆透视映射回 FBO 中的原始 UI 坐标采样。
     * 相当于把本层所在的平面绕屏幕中心做 yaw（左右）/ pitch（上下）旋转，
     * 放在距离为 u_camDist 的透视相机前产生近大远小梯形收敛，最后整体平移 u_offX/u_offY。
     */
    private static final String SPHERE_TILT_FRAG =
        "uniform sampler2D u_texture;\n" +
        "uniform float u_sw;\n" +
        "uniform float u_sh;\n" +
        "uniform float u_camDist;\n" +
        "uniform float u_offX;\n" +
        "uniform float u_offY;\n" +
        "uniform float u_r00;\n" +
        "uniform float u_r01;\n" +
        "uniform float u_r10;\n" +
        "uniform float u_r11;\n" +
        "uniform float u_r20;\n" +
        "uniform float u_r21;\n" +
        "varying vec2 v_texCoord0;\n" +
        "void main(){\n" +
        "  vec2 p = (v_texCoord0 - 0.5) * vec2(u_sw, u_sh) - vec2(u_offX, u_offY);\n" +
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
     * 单层（内容层或按钮层）的透视倾斜 + 偏移容器：
     * <ul>
     *   <li>把本层先画到与屏幕等大的 FBO，再用透视 shader 做整体 3D 倾斜并贴回屏幕；</li>
     *   <li>鼠标相对屏幕中心的方向决定倾斜方向，距离决定倾斜程度（上限由构造参数 maxTiltDegrees 决定）；</li>
     *   <li>在透视投影后叠加屏幕空间偏移：方向与鼠标方向相反，幅度随鼠标距离增大，
     *       最大为屏幕短边的 offsetFactor 倍（内容层与按钮层取不同值，按钮组更大，形成错位视差）；</li>
     *   <li>鼠标向右/上移动时，对应方向的内容向玩家前倾（近大远小）；</li>
     *   <li>倾斜与偏移平滑跟随；鼠标移出窗口或窗口无指针时平滑回正；</li>
     *   <li>hit() 用本层自己的逆透视 + 反向偏移映射把命中点还原到未变换坐标，保证卡片、详情、按钮、滚动都还能正常点。</li>
     * </ul>
     */
    private static class SphereGroup extends Stack{
        private final float maxTiltDegrees;
        /** 最大偏移量占屏幕短边的比例；偏移量以屏幕短边为单位归一化存储，便于窗口缩放时同步缩放。 */
        private final float offsetFactor;
        /** 列表滚动速度驱动的竖直滑动最大偏移量占屏幕短边的比例；0 表示该层不参与滚动滑动（如按钮组）。 */
        private final float scrollOffsetFactor;
        /** 是否启用“内容列表滚动速度驱动本层竖直滑动”的天球效果；内容组入场期间 line 层会临时关闭。 */
        private boolean scrollShiftEnabled = true;
        private FrameBuffer fbo;
        private int fboWidth, fboHeight;
        private float targetYaw, targetPitch;
        private float yaw, pitch;
        private float targetShiftX, targetShiftY;
        private float shiftX, shiftY;
        private float targetScrollShiftY, scrollShiftY;
        /** 按钮组入场用的整体过渡：竖直偏移（屏幕高度比例，正=向上）与额外 pitch（弧度）。 */
        private float transitionOffset;
        private float transitionOffsetFrom, transitionOffsetTo;
        private float transitionPitch;
        private float transitionPitchFrom, transitionPitchTo;
        private float transitionElapsed, transitionDuration;
        private boolean transitionActive;
        private Interp transitionInterp = Interp.pow3Out;
        private Runnable transitionEnd;
        private final Vec2 tmp = new Vec2();

        SphereGroup(float maxTiltDegrees, float offsetFactor, float scrollOffsetFactor){
            this.maxTiltDegrees = maxTiltDegrees;
            this.offsetFactor = offsetFactor;
            this.scrollOffsetFactor = scrollOffsetFactor;
            touchable = Touchable.childrenOnly;
        }

        /** 开关列表滚动驱动的特殊天球滑动；关闭时立即把该分量归零，鼠标倾斜与偏移等其他天球效果不受影响。 */
        void setScrollShiftEnabled(boolean enabled){
            if(scrollShiftEnabled == enabled) return;
            scrollShiftEnabled = enabled;
            if(!enabled){
                targetScrollShiftY = 0f;
                scrollShiftY = 0f;
            }
        }

        @Override
        public void act(float delta){
            super.act(delta);
            updateTransition(delta);
            updateTilt(delta);
        }

        /**
         * 启动一次整体过渡动画：在原有鼠标天球倾斜/偏移之外，再叠加竖直位移与额外 pitch。
         * offset 以屏幕高度为单位（正=向上，负=向下），pitch 以度为单位（正=上沿靠近玩家）。
         */
        void startTransition(float fromOffset, float toOffset, float fromPitchDegrees, float toPitchDegrees,
                             float durationSeconds, Interp interp, Runnable onEnd){
            transitionOffsetFrom = fromOffset;
            transitionOffsetTo = toOffset;
            transitionOffset = fromOffset;
            transitionPitchFrom = (float)Math.toRadians(fromPitchDegrees);
            transitionPitchTo = (float)Math.toRadians(toPitchDegrees);
            transitionPitch = transitionPitchFrom;
            transitionElapsed = 0f;
            transitionDuration = Math.max(0.0001f, durationSeconds);
            transitionInterp = interp != null ? interp : Interp.pow3Out;
            transitionEnd = onEnd;
            transitionActive = true;
        }

        void cancelTransition(){
            transitionActive = false;
            transitionEnd = null;
            transitionOffset = 0f;
            transitionPitch = 0f;
        }

        private void updateTransition(float delta){
            if(!transitionActive) return;
            transitionElapsed += delta;
            float t = Mathf.clamp(transitionElapsed / transitionDuration, 0f, 1f);
            float eased = transitionInterp.apply(t);
            transitionOffset = Mathf.lerp(transitionOffsetFrom, transitionOffsetTo, eased);
            transitionPitch = Mathf.lerp(transitionPitchFrom, transitionPitchTo, eased);
            if(t >= 1f){
                transitionOffset = transitionOffsetTo;
                transitionPitch = transitionPitchTo;
                transitionActive = false;
                Runnable callback = transitionEnd;
                transitionEnd = null;
                if(callback != null) callback.run();
            }
        }

        /** 根据鼠标相对屏幕中心的方向与距离更新目标倾斜角/偏移量，并更新列表滚动驱动的竖直滑动，随后平滑逼近。 */
        private void updateTilt(float delta){
            float sw = Core.graphics.getWidth(), sh = Core.graphics.getHeight();
            targetYaw = 0f;
            targetPitch = 0f;
            targetShiftX = 0f;
            targetShiftY = 0f;
            targetScrollShiftY = 0f;
            if(sw > 0f && sh > 0f && Core.input != null){
                int mx = Core.input.mouseX(), my = Core.input.mouseY();
                // 指针在窗口内才驱动变形；离开窗口时目标为 0，自动回正
                if(mx >= 0 && my >= 0 && mx <= sw && my <= sh){
                    float nx = Mathf.clamp((mx - sw / 2f) / (sw / 2f), -1f, 1f);
                    float ny = Mathf.clamp((my - sh / 2f) / (sh / 2f), -1f, 1f);
                    float len = (float)Math.sqrt(nx * nx + ny * ny);
                    if(len > 0.0001f){
                        // 径向距离超过 1 后只保留方向不再增大，保证最大总倾斜角/偏移量不超过设定上限
                        float amount = Math.min(1f, len);
                        float dirX = nx / len, dirY = ny / len;
                        float maxRad = (float)Math.toRadians(maxTiltDegrees);
                        float angle = maxRad * amount;
                        // 鼠标向右 → yaw 为负，使右侧内容 Z 增大（靠近相机）；
                        // 鼠标向上 → pitch 为正，使上方内容 Z 增大（靠近相机）。
                        targetYaw = -angle * dirX;
                        targetPitch = angle * dirY;
                        // 偏移方向与鼠标方向相反（鼠标向右则整体向左偏），幅度随距离线性增大
                        float shift = offsetFactor * amount;
                        targetShiftX = -dirX * shift;
                        targetShiftY = -dirY * shift;
                    }
                }
            }
            if(scrollShiftEnabled && scrollOffsetFactor > 0f && listTable != null && sh > 0f){
                float velocity = listTable.scrollVelocity();
                float fullSpeed = Math.max(1f, sh * SPHERE_SCROLL_FULL_SPEED_FACTOR);
                float speedNorm = Mathf.clamp(velocity / fullSpeed, -1f, 1f);
                // 速度为正 = 内容向上滚 → 贴图层向下滑（屏幕坐标 y 向上，因此偏移取负）；反向滚动同理
                targetScrollShiftY = -speedNorm * scrollOffsetFactor;
            }
            if(delta <= 0f) return;
            float t = 1f - (float)Math.exp(-SPHERE_TILT_SMOOTH_SPEED * delta);
            yaw = Mathf.lerp(yaw, targetYaw, t);
            pitch = Mathf.lerp(pitch, targetPitch, t);
            shiftX = Mathf.lerp(shiftX, targetShiftX, t);
            shiftY = Mathf.lerp(shiftY, targetShiftY, t);
            float st = 1f - (float)Math.exp(-SPHERE_SCROLL_SHIFT_SMOOTH_SPEED * delta);
            scrollShiftY = Mathf.lerp(scrollShiftY, targetScrollShiftY, st);
            if(Math.abs(yaw - targetYaw) < 0.00002f) yaw = targetYaw;
            if(Math.abs(pitch - targetPitch) < 0.00002f) pitch = targetPitch;
            if(Math.abs(shiftX - targetShiftX) < 0.00002f) shiftX = targetShiftX;
            if(Math.abs(shiftY - targetShiftY) < 0.00002f) shiftY = targetShiftY;
            if(Math.abs(scrollShiftY - targetScrollShiftY) < 0.00002f) scrollShiftY = targetScrollShiftY;
        }

        private boolean hasTransform(){
            return transitionActive
                || Math.abs(transitionOffset) > 0.00001f || Math.abs(transitionPitch) > 0.00001f
                || Math.abs(yaw) > 0.0001f || Math.abs(pitch) > 0.0001f
                || Math.abs(shiftX) > 0.00002f || Math.abs(shiftY) > 0.00002f
                || Math.abs(scrollShiftY) > 0.00002f;
        }

        /** 本层在屏幕水平方向的最终像素偏移（鼠标偏移，单位屏幕像素）。 */
        private float screenOffsetX(float shortSide){
            return shiftX * shortSide;
        }

        /** 本层在屏幕竖直方向的最终像素偏移（鼠标偏移 + 滚动滑动 + 过渡偏移；正值向上）。 */
        private float screenOffsetY(float shortSide, float screenHeight){
            return (shiftY + scrollShiftY) * shortSide + transitionOffset * screenHeight;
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
            if(sw <= 0f || shH <= 0f || sh == null || !hasTransform()){
                // 无倾斜且无偏移（或 shader 创建失败 / 窗口不可见）时直接走原渲染路径，保持文字最清晰
                super.draw();
                return;
            }

            float shortSide = Math.min(sw, shH);
            float offX = screenOffsetX(shortSide);
            float offY = screenOffsetY(shortSide, shH);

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
            float effectivePitch = pitch + transitionPitch;
            float cy = (float)Math.cos(yaw), sy = (float)Math.sin(yaw);
            float cp = (float)Math.cos(effectivePitch), sp = (float)Math.sin(effectivePitch);
            Draw.flush();
            sh.bind();
            sh.setUniformf("u_sw", sw);
            sh.setUniformf("u_sh", shH);
            sh.setUniformf("u_camDist", cameraDistance());
            sh.setUniformf("u_offX", offX);
            sh.setUniformf("u_offY", offY);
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
         * 命中检测：先把指针位置从“倾斜 + 偏移后的屏幕坐标”还原为“未变换 UI 坐标”
         * （先减去偏移量，再做逆透视），再交给正常的 Group.hit 流程，
         * 使卡片点击、按钮悬停/按下、滚动拖拽与变形后的画面一致。
         */
        @Override
        public Element hit(float x, float y, boolean touchable){
            if(!visible) return null;
            float sw = Core.graphics.getWidth(), sh = Core.graphics.getHeight();
            if(hasTransform() && sw > 0f && sh > 0f && sphereShader() != null){
                float shortSide = Math.min(sw, sh);
                float offX = screenOffsetX(shortSide);
                float offY = screenOffsetY(shortSide, sh);
                tmp.set(x, y);
                localToStageCoordinates(tmp);
                // 正向映射为 project(rotated q) + offset，因此反解前先减去偏移再逆透视
                float px = tmp.x - sw / 2f - offX;
                float py = tmp.y - sh / 2f - offY;

                float effectivePitch = pitch + transitionPitch;
                float cy = (float)Math.cos(yaw), sy = (float)Math.sin(yaw);
                float cp = (float)Math.cos(effectivePitch), sp = (float)Math.sin(effectivePitch);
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
     * -ui 中心在 (n+m)*d 处。常态、悬停（升起）、按下、接通四种状态均满足 n>1、m>0，
     * 且大小顺序为 按下 &lt; 接通 &lt; 常态 &lt; 悬停。
     * 接通状态仅用于四个筛选按钮（read / notRead / wasRead / all），表示当前正在显示该类邮件；
     * esc（退出）与 re（刷新）没有接通状态。状态优先级：按下 &gt; 悬停 &gt; 接通 &gt; 常态。
     *
     * <p>判定框基于 -back 实心贴图：从半径 d 到 n*d 的整段射线扫掠区域（即 -back 轮廓从容器中心
     * 沿射线平移到 -bottom 中心所覆盖的并集）都属于该按钮的可交互位置。
     */
    private static class SideButton extends Stack{
        final String name;
        final Image back;
        final Image bottom;
        final Image ui;
        final ButtonMask mask;
        final Vec2 tmp = new Vec2();
        boolean hovered;
        boolean pressed;
        /** 接通状态：筛选按钮被选中时为 true；esc / re 恒为 false。 */
        boolean active;
        /** -back 颜色在常态灰（CARD_BG_COLOR）与接通亮灰（BUTTON_ACTIVE_BACK_COLOR）之间的平滑插值进度：0=常态，1=接通。 */
        float activeBlend;
        float n = BUTTON_REST_N;
        float m = BUTTON_REST_M;

        // 入场动画：等待 → 淡入显示 → m/n 从 (0,1) 平滑弹起到目标值
        private boolean entranceActive;
        /** 0=等待开始，1=逐渐显示，2=弹起 m/n。 */
        private int entrancePhase;
        private float entranceDelay, entranceTimer;
        /** 显示阶段完成前禁止命中，避免点击到尚未显示的按钮。 */
        private boolean interactive = true;
        /** -ui 图标的入场透明度：与 m/n 弹起阶段使用同一条缓动曲线，但独立维护，避免运行期状态互相干扰。 */
        private float uiEntranceAlpha = 1f;

        SideButton(String name){
            this.name = name;
            mask = loadButtonMask(name);
            back = new Image(TriDrawIcon.tex("Tmail/" + name + "/" + name + "-back"));
            bottom = new Image(TriDrawIcon.tex("Tmail/" + name + "/" + name + "-bottom"));
            ui = new Image(TriDrawIcon.tex("Tmail/" + name + "/" + name + "-ui"));
            // -back 使用信件卡片灰底色填充，并靠透明度减淡；接通状态时平滑变亮为 6A6A6A
            applyBackColor();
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
                    if(pointer != 0) return;
                    // 松开时仍在按钮判定框内才算点击；用 Scene.hit 走完整的逆透视 + 偏移命中链路
                    boolean clicked = pressed && event != null && Core.scene != null
                        && Core.scene.hit(event.stageX, event.stageY, true) == SideButton.this;
                    pressed = false;
                    if(clicked){
                        Core.app.post(() -> TriMailDialog.onSideButtonClicked(name));
                    }
                }
            });
        }

        @Override
        public void act(float delta){
            super.act(delta);
            if(entranceActive){
                updateEntrance(delta);
            }else if(updateAnim(delta)){
                invalidate();
            }
            updateBackColor(delta);
        }

        /** 开始入场：先隐藏并把 m、n 置为初始值 (0, 1)，延迟到点后淡入显示，再平滑弹起。 */
        void startEntrance(float delay){
            entranceActive = true;
            entrancePhase = 0;
            entranceDelay = Math.max(0f, delay);
            entranceTimer = 0f;
            interactive = false;
            hovered = false;
            pressed = false;
            n = 1f;
            m = 0f;
            color.a = 0f;
            uiEntranceAlpha = 0f;
            ui.color.a = 0f;
            invalidate();
        }

        /** 入场动画推进：淡入阶段只改变整体透明度；显示完成后 m/n 从 (0,1) 缓动到常态/接通值。 */
        private void updateEntrance(float delta){
            if(entrancePhase == 0){
                entranceDelay -= delta;
                if(entranceDelay > 0f) return;
                entranceTimer = -entranceDelay;
                entranceDelay = 0f;
                entrancePhase = 1;
            }else{
                entranceTimer += delta;
            }

            if(entrancePhase == 1){
                float fadeDuration = Math.max(0.0001f, anim(BUTTON_ENTRANCE_FADE_DURATION));
                float t = Mathf.clamp(entranceTimer / fadeDuration, 0f, 1f);
                color.a = Interp.pow2Out.apply(t);
                if(t >= 1f){
                    color.a = 1f;
                    interactive = true;
                    entrancePhase = 2;
                    entranceTimer = 0f;
                }
            }

            if(entrancePhase == 2){
                float popDuration = Math.max(0.0001f, anim(BUTTON_ENTRANCE_POP_DURATION));
                float t = Mathf.clamp(entranceTimer / popDuration, 0f, 1f);
                float eased = Interp.pow3Out.apply(t);
                float targetN = active ? BUTTON_ACTIVE_N : BUTTON_REST_N;
                float targetM = active ? BUTTON_ACTIVE_M : BUTTON_REST_M;
                n = Mathf.lerp(1f, targetN, eased);
                m = Mathf.lerp(0f, targetM, eased);
                // -ui 透明度以相同缓动曲线独立从 0 拟合到 1，不读取经常变动的 m/n。
                uiEntranceAlpha = eased;
                ui.color.a = uiEntranceAlpha;
                invalidate();
                if(t >= 1f){
                    n = targetN;
                    m = targetM;
                    uiEntranceAlpha = 1f;
                    ui.color.a = 1f;
                    entranceActive = false;
                    entrancePhase = 0;
                    invalidate();
                }
            }
        }

        /** 将 -back 贴图颜色设为当前 activeBlend 对应的灰度；alpha 始终保持 BUTTON_BACK_ALPHA。 */
        private void applyBackColor(){
            float r = Mathf.lerp(CARD_BG_COLOR.r, BUTTON_ACTIVE_BACK_COLOR.r, activeBlend);
            float g = Mathf.lerp(CARD_BG_COLOR.g, BUTTON_ACTIVE_BACK_COLOR.g, activeBlend);
            float b = Mathf.lerp(CARD_BG_COLOR.b, BUTTON_ACTIVE_BACK_COLOR.b, activeBlend);
            back.setColor(r, g, b, BUTTON_BACK_ALPHA);
        }

        /** 接通时平滑变亮到 6A6A6A，断开后平滑回到卡片灰底 3C3C3C。 */
        private void updateBackColor(float delta){
            float target = active ? 1f : 0f;
            if(Math.abs(activeBlend - target) < 0.0005f){
                if(activeBlend != target){
                    activeBlend = target;
                    applyBackColor();
                }
                return;
            }
            if(delta <= 0f) return;
            float t = 1f - (float)Math.exp(-BUTTON_ANIM_SPEED * delta);
            activeBlend = Mathf.lerp(activeBlend, target, t);
            if(Math.abs(activeBlend - target) < 0.002f) activeBlend = target;
            applyBackColor();
        }

        /** 根据按下 / 悬停 / 接通 / 常态状态平滑更新 n、m；有变化时返回 true 触发重新布局三层贴图。 */
        private boolean updateAnim(float delta){
            // 优先级：按下 > 悬停（升起） > 接通 > 常态
            float targetN = pressed ? BUTTON_PRESS_N : hovered ? BUTTON_HOVER_N : active ? BUTTON_ACTIVE_N : BUTTON_REST_N;
            float targetM = pressed ? BUTTON_PRESS_M : hovered ? BUTTON_HOVER_M : active ? BUTTON_ACTIVE_M : BUTTON_REST_M;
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
            if(!visible || !interactive) return null;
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
                SideButton button = new SideButton(SIDE_BUTTON_NAMES[i]);
                // 四个筛选键中仅当前筛选模式对应的按键处于接通状态；esc / re 没有接通状态
                button.active = isButtonActive(SIDE_BUTTON_NAMES[i]);
                buttons[i] = button;
                addChild(button);
            }
        }

        /** 启动按钮组入场：按数组顺序（左列从上到下，再右列从上到下）依次错峰淡入并弹起。 */
        void startEntrance(){
            for(int i = 0; i < buttons.length; i++){
                buttons[i].startEntrance(anim(BUTTON_ENTRANCE_STAGGER * i));
            }
        }

        /** 筛选模式改变时就地更新各按钮的接通标记；不重建按钮，保留 hovered/pressed 与当前 m、n 动画。 */
        void syncActiveStates(){
            for(SideButton button : buttons){
                button.active = isButtonActive(button.name);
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

    /**
     * 装饰线覆盖层：既用于 -line（连同跟随它的两枚 -tri），也用于 -line2（仅背景线）。
     * 每一层各自放在独立的 {@link SphereGroup} 中，以获得不同强度的天球透视效果。
     *
     * <p>-line / -line2 贴图直接缩放为屏幕大小，仅通过透明度（-line 0.7 / -line2 0.5）呈现；
     * -line 层上的左、右两枚 -tri 沿实测曲线移动并始终垂直于当前曲线切线指向屏幕中心：
     * <ul>
     *   <li>左侧 -tri：默认停在左曲线中间；列表滚动时按滚动速度大小与方向沿曲线上下偏移，
     *       滚动停止后平滑回到中间，反映滚动方向与速度；</li>
     *   <li>右侧 -tri：默认停在右曲线最上端；随列表滚动位置（与滚动条相同）从最上端移动到最下端。</li>
     * </ul>
     *
     * <p>入场动画：开始时先隐藏；收到开始信号并等待后，线贴图以屏幕中心为缩放中心从小到大平滑放大、
     * 透明度从 0 变到目标值；-line 到位后 -tri 才在默认位置平滑淡入，避免内容列表快速滚入时跟着快速移动。
     */
    private static class TmailLineOverlay extends WidgetGroup{
        final boolean withTris;
        final TextureRegion lineRegion;
        final float targetAlpha;
        final TextureRegion triRegion = TriDrawIcon.tex("Tmail/TmailMenu-tri");
        final Vec2 tmp = new Vec2();
        final Vec2 tmpNormal = new Vec2();

        // 入场/退场动画状态：默认全部为完成态（用于非“打开界面”的页面重建）
        private boolean entranceQueued;
        private boolean entranceActive;
        private float entranceDelay, entranceTimer;
        private float entranceScale = 1f;
        private float entranceAlpha = 1f;
        private float triReveal = 1f;

        // 刷新退场：以屏幕中心为原点等比放大并淡出；tri 冻结位置更快渐隐
        private boolean exitActive;
        private float exitElapsed, exitDuration;
        private float exitScaleFrom, exitScaleTo;
        private float exitAlphaFrom;
        private float exitTriFrom, exitTriDuration;
        private Runnable exitDone;
        private boolean triFrozen;
        private float frozenLeftP = 0.5f, frozenRightP = 0f;

        TmailLineOverlay(boolean withTris, String lineTexture, float targetAlpha){
            this.withTris = withTris;
            this.lineRegion = TriDrawIcon.tex(lineTexture);
            this.targetAlpha = targetAlpha;
            touchable = Touchable.disabled;
        }

        /** 打开界面或刷新重播前先隐藏，等内容组真正开始入场后再调用 {@link #startEntrance(float)} 启动延迟计时。 */
        void prepareEntrance(){
            entranceQueued = true;
            entranceActive = false;
            exitActive = false;
            exitDone = null;
            triFrozen = false;
            entranceDelay = 0f;
            entranceTimer = 0f;
            entranceScale = FRAME_ENTRANCE_START_SCALE;
            entranceAlpha = 0f;
            triReveal = 0f;
        }

        boolean isEntranceQueued(){
            return entranceQueued;
        }

        /** 启动入场：等待 delay 秒后开始放大淡入；-line 到位后继续播 -tri 的平滑显示。 */
        void startEntrance(float delay){
            exitActive = false;
            exitDone = null;
            triFrozen = false;
            if(!entranceQueued){
                entranceScale = FRAME_ENTRANCE_START_SCALE;
                entranceAlpha = 0f;
                triReveal = 0f;
            }
            entranceQueued = false;
            entranceActive = true;
            entranceDelay = Math.max(0f, delay);
            entranceTimer = 0f;
        }

        /**
         * 启动刷新退场：line 以屏幕中心为原点从当前缩放放大到 endScale、透明度淡到 0；
         * -line 上的 -tri 在 triFadeDuration 内保持当前曲线位置渐隐，不再跟随列表滚动。
         */
        void startExit(float duration, float endScale, float triFadeDuration, Runnable onDone){
            entranceQueued = false;
            entranceActive = false;
            exitActive = true;
            exitElapsed = 0f;
            exitDuration = Math.max(0.0001f, duration);
            exitScaleFrom = entranceScale;
            exitScaleTo = Math.max(exitScaleFrom, endScale);
            exitAlphaFrom = entranceAlpha;
            exitTriFrom = triReveal;
            exitTriDuration = Mathf.clamp(triFadeDuration, 0.0001f, exitDuration);
            exitDone = onDone;

            // 冻结 tri 退场起点位置：若 tri 尚未完全显示则使用默认位置，否则取当前实时位置
            float h = getHeight();
            if(!triFrozen){
                if(triReveal >= 1f && listTable != null){
                    frozenLeftP = liveLeftP(h);
                    frozenRightP = liveRightP();
                }else{
                    frozenLeftP = 0.5f;
                    frozenRightP = 0f;
                }
            }
            triFrozen = withTris;
        }

        @Override
        public void act(float delta){
            super.act(delta);
            if(exitActive) updateExit(delta);
            if(entranceActive) updateEntrance(delta);
        }

        private void updateExit(float delta){
            exitElapsed += delta;
            float t = Mathf.clamp(exitElapsed / exitDuration, 0f, 1f);
            // 线性放大：t=0.5 时缩放量正好过半
            entranceScale = Mathf.lerp(exitScaleFrom, exitScaleTo, t);
            // 透明度更快归零：缩放进度到 FRAME_REFRESH_EXIT_FADE_PORTION（一半左右）时已经为 0
            float fadeT = Mathf.clamp(t / FRAME_REFRESH_EXIT_FADE_PORTION, 0f, 1f);
            entranceAlpha = exitAlphaFrom * (1f - Interp.pow2In.apply(fadeT));
            if(withTris){
                // tri 比 line 更快渐隐，且位置在 startExit 时已冻结
                float tt = Mathf.clamp(exitElapsed / exitTriDuration, 0f, 1f);
                triReveal = exitTriFrom * (1f - Interp.pow2Out.apply(tt));
            }
            if(t >= 1f){
                entranceScale = exitScaleTo;
                entranceAlpha = 0f;
                triReveal = 0f;
                exitActive = false;
                triFrozen = false;
                Runnable callback = exitDone;
                exitDone = null;
                if(callback != null) callback.run();
            }
        }

        private void updateEntrance(float delta){
            if(entranceDelay > 0f){
                entranceDelay -= delta;
                if(entranceDelay > 0f) return;
                entranceTimer = -entranceDelay;
                entranceDelay = 0f;
            }else{
                entranceTimer += delta;
            }

            float lineDuration = Math.max(0.0001f, anim(FRAME_ENTRANCE_DURATION));
            float t = Mathf.clamp(entranceTimer / lineDuration, 0f, 1f);
            entranceScale = Mathf.lerp(FRAME_ENTRANCE_START_SCALE, 1f, Interp.pow3Out.apply(t));
            entranceAlpha = Interp.pow2Out.apply(t);

            if(t < 1f) return;
            entranceScale = 1f;
            entranceAlpha = 1f;

            if(withTris){
                float triDuration = Math.max(0.0001f, anim(FRAME_TRI_REVEAL_DURATION));
                float tt = Mathf.clamp((entranceTimer - lineDuration) / triDuration, 0f, 1f);
                triReveal = Interp.pow2Out.apply(tt);
                if(tt >= 1f){
                    triReveal = 1f;
                    triFrozen = false;
                    // 解锁 tri 实时跟随列表前先重置滚动速度与位移基线，避免从默认位置瞬间跳变。
                    if(listTable != null) listTable.resetScrollTracking();
                    entranceActive = false;
                }
            }else{
                entranceActive = false;
            }
        }

        @Override
        public void draw(){
            float w = getWidth(), h = getHeight();
            if(w <= 1f || h <= 1f) return;
            if(entranceAlpha <= 0.001f && (!withTris || triReveal <= 0.001f)) return;

            float lineX = x, lineY = y;
            float lineW = w, lineH = h;
            float centerX = x + w / 2f, centerY = y + h / 2f;

            Color cur = Draw.getColor();
            float cr = cur.r, cg = cur.g, cb = cur.b, ca = cur.a;

            if(entranceAlpha > 0.001f){
                float drawW = w * entranceScale, drawH = h * entranceScale;
                Draw.color(1f, 1f, 1f, targetAlpha * entranceAlpha);
                Draw.rect(lineRegion, centerX, centerY, drawW, drawH);
            }

            if(withTris && triReveal > 0.001f){
                float leftP = 0.5f;
                float rightP = 0f;
                if(triFrozen){
                    // 刷新退场：保持渐隐起点位置，避免列表滚出导致三角跟着速度乱动
                    leftP = frozenLeftP;
                    rightP = frozenRightP;
                }else if(triReveal >= 1f && listTable != null){
                    // -tri 显示过程中固定在默认位置；完全显示后（此时内容列表通常已入场完毕）才跟随列表状态
                    leftP = liveLeftP(h);
                    rightP = liveRightP();
                }

                float triSize = Math.min(w, h) * FRAME_TRI_SIZE_FACTOR * FRAME_TRI_SCALE;
                Draw.color(1f, 1f, 1f, triReveal);

                curvePoint(lineX, lineY, lineW, lineH, true, leftP, tmp);
                drawCurveTri(lineX, lineY, lineW, lineH, true, leftP, triSize);

                curvePoint(lineX, lineY, lineW, lineH, false, rightP, tmp);
                drawCurveTri(lineX, lineY, lineW, lineH, false, rightP, triSize);
            }

            Draw.color(cr, cg, cb, ca);
        }

        /** 左三角实时曲线参数：默认曲线中点，按列表滚动速度大小与方向上下偏移。 */
        private float liveLeftP(float h){
            if(listTable == null) return 0.5f;
            float fullSpeed = Math.max(1f, h * LEFT_TRI_FULL_SPEED_FACTOR);
            float speedNorm = Mathf.clamp(listTable.scrollVelocity() / fullSpeed, -1f, 1f);
            // 滚动量为正时卡片向上移动，左侧三角也沿曲线向上（p 减小）
            return 0.5f - speedNorm * LEFT_TRI_MAX_TRAVEL;
        }

        /** 右三角实时曲线参数：随列表滚动进度从最上端（0）移动到最下端（1）。 */
        private float liveRightP(){
            return listTable != null ? listTable.scrollProgress() : 0f;
        }

        /** 按曲线参数 p（0=最上端，1=最下端）在装饰线贴图的实测曲线上取点（返回覆盖层局部坐标）。 */
        private void curvePoint(float lineX, float lineY, float lineW, float lineH,
                                boolean left, float p, Vec2 out){
            p = Mathf.clamp(p, 0f, 1f);
            float u = curveU(left, p);
            float v = Mathf.lerp(LINE_CURVE_TOP_V, LINE_CURVE_BOTTOM_V, p);
            out.set(lineX + u * lineW, lineY + v * lineH);
        }

        /** 取曲线参数 p 处的横向归一化坐标（按采样表线性插值）。 */
        private float curveU(boolean left, float p){
            p = Mathf.clamp(p, 0f, 1f);
            float[] table = left ? LINE_CURVE_LEFT_U : LINE_CURVE_RIGHT_U;
            float index = p * (table.length - 1);
            int i0 = Math.min((int)Math.floor(index), table.length - 1);
            int i1 = Math.min(i0 + 1, table.length - 1);
            return Mathf.lerp(table[i0], table[i1], index - i0);
        }

        /**
         * 在曲线参数 p 处绘制一枚 -tri：先求曲线切线，再取垂直且指向屏幕中心一侧的法线作为尖端方向。
         * 贴图原始三角形尖端朝下（方向角 -90°），因此最终旋转角 = 法线角 + 90°。
         */
        private void drawCurveTri(float lineX, float lineY, float lineW, float lineH,
                                  boolean left, float p, float size){
            p = Mathf.clamp(p, 0f, 1f);
            curvePoint(lineX, lineY, lineW, lineH, left, p, tmp);

            float eps = 0.02f;
            float p0 = Mathf.clamp(p - eps, 0f, 1f);
            float p1 = Mathf.clamp(p + eps, 0f, 1f);
            if(p1 - p0 < 0.0001f){
                p0 = 0f;
                p1 = 1f;
            }
            float tx = (curveU(left, p1) - curveU(left, p0)) * lineW;
            float ty = (Mathf.lerp(LINE_CURVE_TOP_V, LINE_CURVE_BOTTOM_V, p1)
                      - Mathf.lerp(LINE_CURVE_TOP_V, LINE_CURVE_BOTTOM_V, p0)) * lineH;
            float len = (float)Math.sqrt(tx * tx + ty * ty);
            if(len < 0.0001f){
                // 极端情况下退化为水平指向屏幕中心
                tmpNormal.set(left ? 1f : -1f, 0f);
            }else{
                tx /= len;
                ty /= len;
                // p 从上到下增加；左侧取切线逆时针 90° 法线，右侧取顺时针 90° 法线，均指向椭圆内部/屏幕中心
                if(left) tmpNormal.set(-ty, tx);
                else tmpNormal.set(ty, -tx);
            }
            float rotation = (float)Math.toDegrees(Math.atan2(tmpNormal.y, tmpNormal.x)) + 90f;
            Draw.rect(triRegion, tmp.x, tmp.y, size, size, size / 2f, size / 2f, rotation);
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

        // 列表滚动入场/退场动画：临时覆盖有效滚动量，让卡片沿原有摩天轮椭圆轨迹滚动，复用缩放/透明度/叠放规则。
        private boolean scrollAnimating;
        private boolean scrollHeld;
        private float animatedScroll;
        private float scrollFrom, scrollTo;
        private float scrollElapsed, scrollDuration;
        private Interp scrollInterp = Interp.pow3Out;
        private Runnable beforeScrollEnd;
        private Runnable scrollDone;

        /** 用于计算列表有效滚动量的瞬时速度（px/s，正值=卡片向上移动）。 */
        private float prevEffectiveScroll = Float.NaN;
        private float smoothedScrollVelocity;

        MailList(){
            // 与 Table 默认一致：自身不消费触摸，只让子卡片接收；空白区域交给 ScrollPane 处理滚轮/拖拽
            touchable = Touchable.childrenOnly;
        }

        @Override
        public void act(float delta){
            super.act(delta);
            updateScrollAnimation(delta);
            updateScrollVelocity(delta);
        }

        /** 启动列表滚动程度动画：from/to 与 ScrollPane 的滚动量同单位，正值让卡片向上、负值让卡片向下。 */
        void startScrollAnimation(float from, float to, float duration, Interp interp, Runnable onEnd){
            startScrollAnimation(from, to, duration, interp, null, onEnd);
        }

        /**
         * 启动列表滚动程度动画。
         *
         * @param beforeEnd 动画到达终点的瞬间、结束临时滚动覆盖之前执行（此时列表仍保持终点的屏幕外位置）
         * @param onEnd     临时滚动覆盖结束之后执行
         */
        void startScrollAnimation(float from, float to, float duration, Interp interp,
                                  Runnable beforeEnd, Runnable onEnd){
            scrollFrom = from;
            scrollTo = to;
            animatedScroll = from;
            scrollElapsed = 0f;
            scrollDuration = Math.max(0.0001f, duration);
            scrollInterp = interp != null ? interp : Interp.pow3Out;
            beforeScrollEnd = beforeEnd;
            scrollDone = onEnd;
            scrollHeld = false;
            scrollAnimating = true;
            prevEffectiveScroll = from;
            smoothedScrollVelocity = 0f;
        }

        /** 开始临时滚动位置增加：将列表固定在给定滚动量且不推进动画，供创建新列表前先把列表放到屏幕外。 */
        void holdTemporaryScroll(float scroll){
            scrollFrom = scroll;
            scrollTo = scroll;
            animatedScroll = scroll;
            scrollElapsed = 0f;
            scrollDuration = 1f;
            scrollInterp = Interp.linear;
            beforeScrollEnd = null;
            scrollDone = null;
            scrollHeld = true;
            scrollAnimating = true;
            prevEffectiveScroll = scroll;
            smoothedScrollVelocity = 0f;
        }

        void cancelScrollAnimation(){
            scrollAnimating = false;
            scrollHeld = false;
            beforeScrollEnd = null;
            scrollDone = null;
            animatedScroll = 0f;
            prevEffectiveScroll = Float.NaN;
            smoothedScrollVelocity = 0f;
        }

        /** 当前参与透视投影的滚动量（动画中取动画值，否则取 ScrollPane 的实际视觉滚动量）。 */
        float currentEffectiveScroll(){
            return effectiveScrollY();
        }

        /** 平滑后的列表滚动速度（px/s）：正值表示滚动量增大、卡片向上移动。 */
        float scrollVelocity(){
            return smoothedScrollVelocity;
        }

        /** 列表滚动位置（0=最顶部，1=最底部），用于右侧位置指示三角；虚拟滚出范围会夹到两端。 */
        float scrollProgress(){
            float span = centerSpan();
            if(span <= 0.0001f) return 0f;
            return Mathf.clamp(effectiveScrollY() / span, 0f, 1f);
        }

        private float effectiveScrollY(){
            if(scrollAnimating) return animatedScroll;
            return parent instanceof ScrollPane ? ((ScrollPane)parent).getVisualScrollY() : 0f;
        }

        /** 重置滚动速度平滑与位移基线，让 tri 回到默认位置后再开始实时跟随。 */
        void resetScrollTracking(){
            prevEffectiveScroll = effectiveScrollY();
            smoothedScrollVelocity = 0f;
        }

        private void updateScrollAnimation(float delta){
            if(!scrollAnimating || scrollHeld) return;
            scrollElapsed += delta;
            float t = Mathf.clamp(scrollElapsed / scrollDuration, 0f, 1f);
            float eased = scrollInterp.apply(t);
            animatedScroll = Mathf.lerp(scrollFrom, scrollTo, eased);
            if(t >= 1f){
                animatedScroll = scrollTo;
                // 先执行“结束临时滚动覆盖前”的回调：删除旧列表时仍保持屏幕外位置，避免实际滚动位置回闪旧卡片。
                Runnable before = beforeScrollEnd;
                beforeScrollEnd = null;
                if(before != null) before.run();
                scrollAnimating = false;
                scrollHeld = false;
                // 滚动动画结束后清零虚拟速度并同步当前滚动量，避免重建列表时残留速度让 tri 在解锁瞬间跳位。
                resetScrollTracking();
                Runnable callback = scrollDone;
                scrollDone = null;
                if(callback != null) callback.run();
            }
        }

        private void updateScrollVelocity(float delta){
            float cur = effectiveScrollY();
            if(Float.isNaN(prevEffectiveScroll)){
                prevEffectiveScroll = cur;
                return;
            }
            if(delta <= 0f){
                prevEffectiveScroll = cur;
                return;
            }
            float instant = (cur - prevEffectiveScroll) / delta;
            prevEffectiveScroll = cur;
            float blend = 1f - (float)Math.exp(-SCROLL_VELOCITY_SMOOTH_SPEED * delta);
            smoothedScrollVelocity += (instant - smoothedScrollVelocity) * blend;
            if(Math.abs(smoothedScrollVelocity) < 0.5f) smoothedScrollVelocity = 0f;
        }

        /** 让所有卡片都落到屏幕上方椭圆外所需的滚动量（从上滚入的起始值）。 */
        float topOutScroll(){
            float a = Math.max(Core.graphics.getHeight() / 2f, 1f);
            float halfArc = a * (float)(Math.PI / 2.0);
            return centerSpan() + halfArc + 24f;
        }

        /** 让所有卡片都落到屏幕下方椭圆外所需的滚动量（向下滚出的终值）。 */
        float bottomOutScroll(){
            float a = Math.max(Core.graphics.getHeight() / 2f, 1f);
            float halfArc = a * (float)(Math.PI / 2.0);
            return -halfArc - 24f;
        }

        void addCard(MailCard card){
            cards.add(card);
            addChild(card);
        }

        /** 卡片列表容器：支持清空重填（筛选模式成员/历史顺序变化时仅重建列表，不重建整个页面与详情）。 */
        void clearCards(){
            for(int i = 0; i < cards.size; i++){
                cards.get(i).remove();
            }
            cards.clear();
            if(emptyLabel != null){
                emptyLabel.remove();
                emptyLabel = null;
            }
            prevEffectiveScroll = Float.NaN;
            smoothedScrollVelocity = 0f;
            invalidateHierarchy();
        }

        void setEmptyLabel(Label label){
            if(emptyLabel != null) emptyLabel.remove();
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
            // 动画期间使用虚拟滚动量，让卡片沿椭圆轨迹滚入/滚出；常态仍使用 ScrollPane 的实际滚动量
            float scrollY = effectiveScrollY();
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