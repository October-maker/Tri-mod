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
import arc.util.Scaling;
import arc.util.Time;
import mindustry.gen.Tex;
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
    /** 旧内容组列表滑出屏幕的时长（秒）：筛选切换、刷新、打开详情等所有删旧列表场景统一使用。 */
    static final float CONTENT_SWEEP_DURATION = 0.3f;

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
    /** 关闭 Tmail 页面时内容列表额外放慢的滑出时长（秒），与旧内容组删旧列表滑动时长保持一致。 */
    private static final float INBOX_EXIT_CONTENT_SLIDE_DURATION = CONTENT_SWEEP_DURATION;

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

    // ===== 信件详情页（按 3840x2160 参考图坐标，运行时按屏幕等比缩放）=====

    private static final float DETAIL_REF_WIDTH = 3840f;
    private static final float DETAIL_REF_HEIGHT = 2160f;
    /** 详情页整体向下偏移的参考像素，用于把页面整体视觉中心对齐到屏幕中心。 */
    private static final float DETAIL_PAGE_DOWN_OFFSET_REF = 55f;
    /** 详情页主框、左上 esc、下左/中/右按键的参考矩形：{x, y(距顶部), width, height}。 */
    private static final float[] DETAIL_MAIN_RECT = {1344f, 333f, 1150f, 1193f};
    private static final float[] DETAIL_ESC_RECT = {1425f, 166f, 275f, 95f};
    private static final float[] DETAIL_LEFT_RECT = {1101f, 1155f, 482f, 478f};
    private static final float[] DETAIL_MIDDLE_RECT = {1668f, 1584f, 498f, 138f};
    private static final float[] DETAIL_RIGHT_RECT = {2257f, 1155f, 482f, 478f};
    /** 主框内可用于信件正文的区域（相对主框左上角的参考像素）。 */
    private static final float DETAIL_CONTENT_OFFSET_X = 110f;
    private static final float DETAIL_CONTENT_OFFSET_Y = 70f;
    private static final float DETAIL_CONTENT_WIDTH_REF = 930f;
    private static final float DETAIL_CONTENT_HEIGHT_REF = 720f;
    /** 回信页面相对来信详情页的整体位移：整页向下 50，esc 另外向左 200（参考像素，随屏幕等比缩放）。 */
    private static final float DETAIL_REPLY_DOWN_OFFSET_REF = 50f;
    private static final float DETAIL_REPLY_ESC_LEFT_OFFSET_REF = 200f;
    /** 来信原文缩略图：高度与主页面信件缩略卡一致，宽度为其 2/3；与 main 顶边间距、起始内缩（参考像素）。 */
    private static final float DETAIL_REPLY_THUMB_WIDTH = CARD_WIDTH * 2f / 3f;
    private static final float DETAIL_REPLY_THUMB_HEIGHT = CARD_HEIGHT;
    private static final float DETAIL_REPLY_THUMB_GAP_REF = 30f;
    private static final float DETAIL_REPLY_THUMB_START_INSET_REF = 16f;
    /** 原文缩略图滑出/滑回动画时长（秒）。 */
    private static final float DETAIL_REPLY_THUMB_ANIM_DURATION = 0.45f;
    /** 原信页与回信页互换时的动画加速倍率（主框退场/入场与缩略图互换同步加速）。 */
    private static final float DETAIL_REPLY_SWITCH_SPEED = 2f;
    /** 详情页入场：-back 先淡入，随后 -base 从略小尺寸弹起，文字跟随淡入。 */
    private static final float DETAIL_BACK_FADE_DURATION = 0.16f;
    private static final float DETAIL_BASE_DELAY = 0.12f;
    private static final float DETAIL_BASE_POP_DURATION = 0.30f;
    private static final float DETAIL_BASE_START_SCALE = 0.86f;
    private static final float DETAIL_CONTENT_FADE_DURATION = 0.20f;
    /** nosignal 状态下，-bottom 描边透明度（变浅）。 */
    private static final float BUTTON_NOSIGNAL_BOTTOM_ALPHA = 0.32f;
    /** nosignal 补充贴图悬停弹起完成时的最大透明度，实际透明度随块高 h 从 0 渐显/渐隐。 */
    private static final float BUTTON_NOSIGNAL_IMAGE_ALPHA = 0.5f;
    /** nosignal 按钮中 no 贴图相对按钮容器基准尺寸的缩放倍率。 */
    private static final float BUTTON_NO_IMAGE_SCALE = 0.25f;
    /** 回信打字期间回信按钮处于启用但置灰状态时的 -bottom 透明度。 */
    private static final float BUTTON_PENDING_BOTTOM_ALPHA = 0.32f;
    /** 置灰/禁用状态（按钮耗尽后不可交互）的整体透明度。 */
    private static final float BUTTON_DISABLED_ALPHA = 0.45f;
    /** 回信点击发信后，暂显“已发信”并恢复完整回信页的时长（秒）。 */
    private static final float DETAIL_REPLY_SENT_DURATION = 1.5f;
    /**
     * 详情页 main 组三维块高度相对“以 (n-1)*d 为底反推高度”的放大倍数，用来拔高 main 组 base/正文层。
     * 1 为按钮同款公式 H=D*(n-1)/n；当前 1.5 表示把 main 组的块高再抬高到 1.5 倍。
     */
    private static final float DETAIL_MAIN_BLOCK_HEIGHT_GAIN = 1.5f;
    /**
     * 详情页 esc 键的天球/三维块强度倍率：esc 体积小且离屏幕中心远，按按钮统一参数时透视位移相对自身过大。
     * 1 为其他详情按钮的标准强度，当前 0.5 将 esc 的三维块深度与天球倾斜/偏移一起减半。
     */
    private static final float DETAIL_ESC_SPHERE_EFFECT_SCALE = 0.5f;

    // ===== 收取附件时的居中展示动画 =====
    /** 附件图像正方形边长（固定像素，不随屏幕分辨率缩放）。 */
    private static final float ATTACH_RECEIPT_IMAGE_SIZE_PX = 96f;
    /** 多个附件图像之间的间距占图像边长的比例。 */
    private static final float ATTACH_RECEIPT_IMAGE_GAP_FACTOR = 0.16f;
    /** 两条横线与图像组左右边缘的间隔（半个附件贴图大小）。 */
    private static final float ATTACH_RECEIPT_LINE_GAP_FACTOR = 0.5f;
    /** 图像从 0.5 放大到 1、透明度 0→1，两条横线从屏幕左右两边向中间延长至图像组两侧的时长（秒）。 */
    private static final float ATTACH_RECEIPT_ENTER_DURATION = 0.35f;
    /** 入场完成后停留时长（秒）。 */
    private static final float ATTACH_RECEIPT_HOLD_DURATION = 1.5f;
    /** 自动淡出时长（秒）。 */
    private static final float ATTACH_RECEIPT_FADE_DURATION = 0.28f;
    /** 两条横线线宽与透明度。 */
    private static final float ATTACH_RECEIPT_LINE_THICKNESS = 2.5f;
    private static final float ATTACH_RECEIPT_LINE_ALPHA = 0.75f;
    /** 附件展示期间压暗背景的黑色蒙层最大透明度。 */
    private static final float ATTACH_RECEIPT_DIM_ALPHA = 0.55f;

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
    /**
     * 天球效果的基础强度倍数 i（无单位），同时用于按钮三维块的整套刚性旋转与偏移。
     * 按钮不再给 back/bottom/ui 分别乘 i*n、i*(n+m)；层间透视差由三维块厚度和 Z 深度投影产生。
     */
    private static final float SPHERE_EFFECT_I = 1f;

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
    /**
     * 按钮三维块：贴图中心不再做 d / n*d / (n+m)*d 的默认屏幕偏移，三层共用按钮容器中心作为世界坐标；
     * 以期望的总屏幕径向位移 L=(n+m-1)*d 作为底，用透视相似三角形反推块高：
     * h = D*L/(d+L) = D*(n+m-1)/(n+m)（D 为相机到 UI 平面的距离）。
     * back 位于 z=0，bottom 取子底边 (n-1)*d 反推的 z_bottom=D*(n-1)/n，
     * ui 位于块高 z_ui=H；三层共享基础强度 i，由三维投影自然得到原 d / n*d / (n+m)*d 的投影中心。
     */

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
    static Stack activeDetail;
    /** 调试版没有“获取最新资讯”按钮，恒为 null；保留字段供 TriMailRefreshController 编译引用。 */
    static TextButton latestInfoButton;
    static boolean storyScope = true;
    /** 正在播放退出 Tmail 的主页面退场动画；期间阻止重复退出与刷新操作。 */
    static boolean exitAnimating;

    private static TriBlurBackground blur;
    private static MailList listTable;
    /** 内容层（信件列表 + 详情页），位于按钮层之下，同属内容/按钮大组。 */
    private static Stack contentLayer;
    /** 两侧按钮的覆盖层，与内容层同属一个大组并位于其上。 */
    private static ButtonLayer sideButtonLayer;
    /** 内容层 + 按钮层的整体大组；内容层与按钮层分别包装在各自的 SphereGroup 中，倾斜程度互相独立。 */
    private static Stack pageGroup;
    /** 主页面与详情页共用的页面宿主：两套 UI 作为同一容器内的两层切换。 */
    private static Stack pageHost;
    /** 详情页切换状态：0=空闲，1=主页面退场去详情，2=详情退场回主页面。 */
    private static int detailTransition = 0;
    /** 详情切换代次：页面清空/切换被取消时递增，使旧回调失效。 */
    private static int detailTransitionToken = 0;
    /** 退出 Tmail 退场动画代次：页面关闭/清空时递增，使旧退场回调失效。 */
    private static int exitTransitionToken = 0;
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
    /** 详情页主框层与按键层（用于详情页内部状态更新与回信纸挂载）。 */
    private static DetailFrameLayer detailFrameLayer;
    private static DetailButtonLayer detailButtonLayer;
    private static SphereGroup detailFrameSphere;
    private static SphereGroup detailButtonSphere;
    /** 收取附件时居中显示的图像/两侧线动画；随详情页一起销毁。 */
    private static AttachmentReceiptOverlay attachmentReceiptOverlay;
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
            // 暂时停用 BaseDialog 默认背景遮罩，仅供检查纯毛玻璃效果
            inbox = new BaseDialog(""){
                @Override
                protected void drawStageBackground(float x, float y, float width, float height){
                }
            };
            // 支持键盘 ESC（及移动端返回键）：主页播放主节点退场动画后关闭；详情页则先返回主页面
            inbox.keyDown(code -> {
                if(code == KeyCode.escape || code == KeyCode.back){
                    requestExitInbox();
                }
            });
            // 原版底部退出键已移除，退出改由画面左侧的 esc 按钮或键盘 ESC 负责
            inbox.hidden(() -> {
                exitTransitionToken++;
                TriSetting.resumeGameAfterTmail();
                exitAnimating = false;
                if(blur != null){
                    // remove() 内部调用 disposeFbo()，释放捕获、模糊、统计全部 FBO 占用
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

    /** 取消正在进行的页面切换，使旧退场动画的回调失效。 */
    private static void cancelDetailTransition(){
        detailTransition = 0;
        detailTransitionToken++;
    }

    /** 清空页面内的 content（以及卡片引用）。 */
    static void clearPage(){
        exitTransitionToken++;
        exitAnimating = false;
        cancelDetailTransition();
        cancelContentTransitions();
        removeActiveDetail();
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
        cancelDetailTransition();
        removeActiveDetail();
        if(pageGroup != null){
            pageGroup.clearActions();
            pageGroup.color.a = 1f;
            pageGroup.visible = true;
            pageGroup.touchable = Touchable.childrenOnly;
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
        pageHost = null;
    }

    /** 模组卸载时释放静态倾斜 shader 与共享天球离屏缓冲（由主类 DisposeEvent 调用）。 */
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
        // 外层仅保留按钮分组与命中上下文；每个按钮内部三层共用基础强度 i，通过 planeZ 组成同一个三维块自动生成独立天球层
        bSphere.setPerImageOnly(true);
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

        // 主页面与详情页共用同一个页面宿主；详情页作为后加入的最上层子节点，切换时只改变层显隐。
        Stack host = new Stack();
        host.touchable = Touchable.childrenOnly;
        host.add(group);
        pageHost = host;
        dlg.cont.add(host).grow();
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
        animateContentOut(CONTENT_SWEEP_DURATION, onDone);
    }

    /** 与 {@link #animateContentOut(Runnable)} 相同，但可指定列表滑出时长（关闭页面时用于放慢退场）。 */
    static void animateContentOut(float durationSeconds, Runnable onDone){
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
                anim(Math.max(0.0001f, durationSeconds)), Interp.pow2In,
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
            // 详情页显示期间主页面列表处于退场清空状态，返回主页面时会统一重建
            if(activeDetail != null || detailTransition != 0) return;
            Seq<TriMail> shown = filteredMails();
            if(listMatches(listTable, shown)) return;
            // 已读状态变化时只原地同步列表，不播放整表滚出/滚入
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
            requestExitInbox();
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
        playContentExitAnimation(CONTENT_SWEEP_DURATION, onDone);
    }

    /** 内容组退场：可指定列表滑出时长，line 退场仍按自身时长，两者都完成后回调。 */
    static void playContentExitAnimation(float contentDurationSeconds, Runnable onDone){
        final int[] remaining = {2};
        Runnable step = () -> {
            if(--remaining[0] == 0 && onDone != null) onDone.run();
        };
        playLineExitAnimation(step);
        animateContentOut(contentDurationSeconds, step);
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

    // ===== 详情页：独立全屏页面（main-back/base + esc + 左下中右按键 + 回信占位）=====

    private static float detailScale(){
        float sw = Core.graphics.getWidth(), sh = Core.graphics.getHeight();
        if(sw <= 0f || sh <= 0f) return 1f;
        return Math.min(sw / DETAIL_REF_WIDTH, sh / DETAIL_REF_HEIGHT);
    }

    /**
     * 打开某封邮件的详情页：点击卡片后立刻在同一页面宿主最上层显示详情页并播放入场动画；
     * 同时主页面在下方继续播放退场（按钮组错峰反向入场 + 内容组按刷新删旧列表退场），
     * 等主页面两组都完全退场后再隐藏主页面节点，不再阻塞详情页的显示。
     */
    private static void openDetail(TriMail mail){
        if(Core.scene == null || inbox == null || !inbox.isShown() || mail == null) return;
        if(activeDetail != null || detailTransition != 0 || refreshSequenceActive || contentSweepInProgress) return;
        if(pageGroup == null || pageHost == null){
            enterDetail(mail);
            return;
        }

        detailTransition = 1;
        final int token = ++detailTransitionToken;
        pageGroup.touchable = Touchable.disabled;
        // 主页面退场在下方继续播放；打开详情不截断按钮组的退场尾巴，等两组都播完再隐藏主页面。
        // 同时让主界面整组淡出，全部退出并完全透明后隐藏，并把 alpha 复位为 1，避免下次打开递归变淡。
        pageGroup.clearActions();
        pageGroup.color.a = 1f;
        final boolean[] exitDone = {false};
        final boolean[] fadeDone = {false};
        final Runnable[] finishHide = new Runnable[1];
        finishHide[0] = () -> {
            if(!exitDone[0] || !fadeDone[0]) return;
            if(token != detailTransitionToken || detailTransition != 1 || inbox == null || !inbox.isShown()) return;
            detailTransition = 0;
            if(pageGroup != null){
                pageGroup.color.a = 1f;
                pageGroup.visible = false;
                pageGroup.touchable = Touchable.childrenOnly;
            }
        };
        float fadeDuration = sideButtonLayer != null
            ? sideButtonLayer.exitTotalDuration()
            : anim(BUTTON_ENTRANCE_POP_DURATION) + anim(BUTTON_ENTRANCE_FADE_DURATION);
        pageGroup.addAction(Actions.sequence(
            Actions.alpha(0f, Math.max(0.0001f, fadeDuration), Interp.pow2Out),
            Actions.run(() -> {
                fadeDone[0] = true;
                finishHide[0].run();
            })
        ));
        startMainPageExit(true, CONTENT_SWEEP_DURATION, () -> {
            exitDone[0] = true;
            finishHide[0].run();
        });
        // 详情页同一帧立刻创建、置顶并开始自己的入场动画
        enterDetail(mail);
    }

    /**
     * 退出 Tmail 界面：先在同一帧同时触发主页面按钮组退场（与入场同序：从左到右、从上到下）与内容组退场，
     * 两组都完全退场后再关闭对话框。详情页内按返回键则先按详情页退场返回主页面。
     */
    private static void requestExitInbox(){
        if(inbox == null || !inbox.isShown()) return;
        if(activeDetail != null){
            requestCloseDetail();
            return;
        }
        if(detailTransition != 0 || exitAnimating) return;
        if(pageGroup == null || pageHost == null){
            TriModInfo.cancelRefresh();
            TriMailRefreshController.cancelForExit();
            refreshSeqToken++;
            refreshSequenceActive = false;
            if(blur != null) blur.beginExit(0f);
            inbox.hide();
            return;
        }
        exitAnimating = true;
        final int token = ++exitTransitionToken;
        pageGroup.touchable = Touchable.disabled;
        // 退出优先：打断远端刷新（旧网络回调失效）并卸载刷新页面（点阵/结果提示与挂起过渡全部清掉）
        TriModInfo.cancelRefresh();
        TriMailRefreshController.cancelForExit();
        refreshSeqToken++;
        refreshSequenceActive = false;
        // 刷新加载态隐藏了内容层；Scene2D 的 Group.act 会跳过不可见子节点，导致 MailList 的滚出回调永远不触发。
        // 这里恢复内容层可见性（刷新退场时列表已清空，不会闪回旧卡片），保证主页面退场动画正常走完。
        if(contentLayer != null) contentLayer.visible = true;
        if(contentSphere != null) contentSphere.visible = true;
        // 毛玻璃与页面实际退场时长同步减弱；页面 hidden 后再释放 FBO
        float blurExitSeconds = contentPendingOpen ? FRAME_REFRESH_EXIT_DURATION : INBOX_EXIT_CONTENT_SLIDE_DURATION;
        if(blur != null) blur.beginExit(anim(blurExitSeconds));
        startMainPageExit(false, INBOX_EXIT_CONTENT_SLIDE_DURATION, () -> {
            if(token != exitTransitionToken || !exitAnimating || inbox == null || !inbox.isShown()) return;
            exitAnimating = false;
            inbox.hide();
        });
    }

    /**
     * 同一帧并行启动主页面按钮组与内容组退场。
     * waitForButtons=true（打开详情）：等按钮组与内容组都完整退场后才回调，不截断按钮组。
     * waitForButtons=false（关闭 Tmail 页面）：内容组按传入时长滑出，完成后回调关闭页面并截断按钮组剩余缓动。
     */
    private static void startMainPageExit(boolean waitForButtons, float contentExitDurationSeconds, Runnable onDone){
        int[] remaining = {waitForButtons ? 2 : 1};
        Runnable step = () -> {
            if(--remaining[0] != 0) return;
            if(onDone != null) onDone.run();
        };
        if(sideButtonLayer != null){
            if(waitForButtons){
                sideButtonLayer.startExitReverse(step);
            }else{
                sideButtonLayer.startExitForward(null);
            }
        }else if(waitForButtons){
            step.run();
        }
        playMainContentExit(contentExitDurationSeconds, step);
    }

    /** 主页面内容组退场：正常列表复用刷新删除旧内容组的退场（line 退场 + 列表滚出删除）；首次延迟重建尚未开始时直接播 line 退场。 */
    private static void playMainContentExit(float contentExitDurationSeconds, Runnable onDone){
        if(contentPendingOpen){
            contentPendingOpen = false;
            contentAnimToken++;
            if(lastContent != null) lastContent.clearActions();
            playLineExitAnimation(onDone);
        }else{
            playContentExitAnimation(contentExitDurationSeconds, onDone);
        }
    }

    /** 真正创建详情页节点并挂到主页面同一宿主的最上层，随后播放详情入场动画。 */
    private static void enterDetail(TriMail mail){
        // 打开即标记已读；列表高亮在返回主页面重建时统一刷新
        TriInbox.markRead(mail);

        float scale = detailScale();
        float contentWidth = DETAIL_CONTENT_WIDTH_REF * scale;
        boolean hasAttach = mail.doc != null && mail.doc.hasAttachment();
        boolean hasReply = mail.doc != null && mail.doc.hasReply();

        Stack root = new Stack();
        // 详情根节点置顶并吞掉非控件区域的点击，避免点击穿过控件落到背景/主页面
        root.touchable = Touchable.enabled;
        root.addListener(new InputListener(){
            @Override
            public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode code){
                return event.targetActor == root;
            }
        });

        DetailFrameLayer frameLayer = new DetailFrameLayer(mail, contentWidth);
        detailFrameLayer = frameLayer;
        SphereGroup frameSphere = new SphereGroup(CONTENT_SPHERE_MAX_TILT_DEGREES, CONTENT_SPHERE_OFFSET_FACTOR, 0f);
        // 外框只提供天球上下文；back/base 各自按 i 与 i*n 变形，正文容器在 DetailFrameLayer 内单独按 n 变形
        frameSphere.setPerImageOnly(true);
        frameSphere.setHitTransform(false);
        frameSphere.add(frameLayer);
        detailFrameSphere = frameSphere;

        DetailButtonLayer buttonLayer = new DetailButtonLayer(mail, hasAttach, hasReply);
        detailButtonLayer = buttonLayer;
        SphereGroup buttonGroupSphere = new SphereGroup(BUTTON_SPHERE_MAX_TILT_DEGREES, BUTTON_SPHERE_OFFSET_FACTOR, 0f);
        buttonGroupSphere.setPerImageOnly(true);
        // 详情按钮各自可能有不同的天球强度倍率（如 esc 减弱），命中反算交给每个按钮自己的 backLayer 处理
        buttonGroupSphere.setHitTransform(false);
        buttonGroupSphere.add(buttonLayer);
        detailButtonSphere = buttonGroupSphere;

        root.add(frameSphere);
        root.add(buttonGroupSphere);
        if(pageHost != null){
            // 与主页面共用页面容器；最后加入并置顶，确保详情 UI 始终绘制/命中最上层
            pageHost.addChild(root);
            root.toFront();
        }else{
            Core.scene.root.addChild(root);
            root.setFillParent(true);
        }
        activeDetail = root;

        frameLayer.startEntrance(frameLayer::onInitialEntranceDone);
        buttonLayer.startEntrance();

        // when=open 脚本：打开即执行
        if(mail.doc != null) MailScript.run(mail.key, mail.doc.openScript);
    }

    /** 收取附件时在屏幕中间展示该邮件的全部附件图像：图像统一缩放为正方形，两条横线位于屏幕垂直中线，从左右两边向中间延长并夹住图像组。 */
    static void showAttachmentReceipt(TriMail mail){
        if(activeDetail == null || mail == null || mail.doc == null || mail.doc.attachments.isEmpty()) return;
        if(attachmentReceiptOverlay != null && attachmentReceiptOverlay.hasParent()){
            attachmentReceiptOverlay.remove();
        }
        AttachmentReceiptOverlay overlay = new AttachmentReceiptOverlay(mail);
        attachmentReceiptOverlay = overlay;
        overlay.setFillParent(true);
        activeDetail.addChild(overlay);
        overlay.toFront();
    }

    /** 仅移除详情页节点，不触碰主页面显隐。 */
    private static void removeActiveDetail(){
        if(detailFrameLayer != null){
            detailFrameLayer.cancelReplyAnimations();
            detailFrameLayer.clearActions();
            detailFrameLayer.disposeFbos();
        }
        if(detailButtonLayer != null) detailButtonLayer.clearActions();
        if(detailFrameSphere != null){
            detailFrameSphere.disposeFbo();
            detailFrameSphere = null;
        }
        if(detailButtonSphere != null){
            detailButtonSphere.disposeFbo();
            detailButtonSphere = null;
        }
        detailFrameLayer = null;
        detailButtonLayer = null;
        if(attachmentReceiptOverlay != null){
            attachmentReceiptOverlay.remove();
            attachmentReceiptOverlay = null;
        }
        if(activeDetail != null){
            activeDetail.clearActions();
            activeDetail.remove();
            activeDetail = null;
        }
    }

    /** 仅内部刷新/清理使用的立即关闭详情；正常 UI 返回走 {@link #requestCloseDetail()} 播放退场动画。 */
    private static void closeDetail(){
        // 详情显示时主页面已完成退场（隐藏），或正处于主页面退场过渡中；直接关闭需恢复按钮组
        boolean restoreButtons = detailTransition == 1 || (pageGroup != null && !pageGroup.visible);
        cancelDetailTransition();
        removeActiveDetail();
        if(pageGroup != null){
            pageGroup.clearActions();
            pageGroup.color.a = 1f;
            pageGroup.visible = true;
            pageGroup.touchable = Touchable.childrenOnly;
        }
        if(restoreButtons && sideButtonLayer != null) sideButtonLayer.startEntrance();
        refreshReadState();
    }

    /** 玩家触发关闭详情（esc / 已读等）：主页面立即置于详情之上并同步播放入场，详情页同时播放退场并整体渐隐。 */
    private static void requestCloseDetail(){
        if(activeDetail == null || detailTransition == 2) return;
        // 若打开详情时主页面的退场尚未结束，下面的重置会覆盖旧动画，token 同时使旧回调失效。
        detailTransition = 2;
        final int token = ++detailTransitionToken;
        final int[] remaining = {2};
        Runnable step = () -> {
            if(--remaining[0] != 0) return;
            if(token != detailTransitionToken || detailTransition != 2 || inbox == null || !inbox.isShown()) return;
            detailTransition = 0;
            removeActiveDetail();
        };
        // 主页面入场与详情页退场同一帧启动；主页面提到详情页上方，详情页在退场过程中整体渐隐。
        showMainAfterDetail();
        if(activeDetail != null){
            activeDetail.touchable = Touchable.disabled;
            activeDetail.clearActions();
            activeDetail.color.a = 1f;
            float fadeDuration = 0f;
            if(detailFrameLayer != null) fadeDuration = Math.max(fadeDuration, detailFrameLayer.mainExitDuration());
            if(detailButtonLayer != null) fadeDuration = Math.max(fadeDuration, detailButtonLayer.exitTotalDuration());
            if(fadeDuration > 0f){
                activeDetail.addAction(Actions.alpha(0f, fadeDuration, Interp.linear));
            }
        }
        if(detailFrameLayer != null){
            detailFrameLayer.cancelReplyAnimations();
            detailFrameLayer.startExit(step);
        }else{
            step.run();
        }
        if(detailButtonLayer != null) detailButtonLayer.startExitReverse(step);
        else step.run();
    }

    /** 显示主页面并重播按钮、内容、line 的入场（从详情页关闭时与详情退场同帧调用，主页面位于详情页之上）。 */
    private static void showMainAfterDetail(){
        if(inbox == null || !inbox.isShown()) return;
        if(pageGroup != null){
            pageGroup.clearActions();
            pageGroup.color.a = 1f;
            pageGroup.visible = true;
            pageGroup.touchable = Touchable.childrenOnly;
            pageGroup.toFront();
        }
        if(contentLayer != null) contentLayer.visible = true;
        if(contentSphere != null) contentSphere.visible = true;
        contentSweepInProgress = false;
        if(sideButtonLayer != null) sideButtonLayer.startEntrance();
        if(lastContent != null && listTable != null){
            populateAndPlayContentEntrance(lastContent, filteredMails(), null);
        }else{
            if(lineOverlay != null) lineOverlay.prepareEntrance();
            if(line2Overlay != null) line2Overlay.prepareEntrance();
        }
        refreshReadState();
    }

    /** 构建信件详情正文：标题 + 发件人、分割线、正文/附件；不包含底部“已读”按钮（改由详情页左/中键触发）。 */
    private static void buildDetailContent(Table content, TriMail mail, float width){
        content.top().left();
        float innerWidth = Math.max(80f, width - 16f);

        Label subject = new Label("[accent]" + mail.subject);
        subject.setWrap(true);
        subject.setAlignment(Align.topLeft);
        content.add(subject).width(innerWidth).left().pad(6f, 8f, 6f, 8f).row();

        Label sender = new Label("[accent]" + mail.sender);
        sender.setWrap(true);
        sender.setAlignment(Align.topLeft);
        content.add(sender).width(innerWidth).left().pad(0f, 8f, 8f, 8f).row();

        Image divider = divider();
        content.add(divider).width(innerWidth).height(DIVIDER_THICKNESS).padLeft(8f).padRight(8f).padBottom(4f).row();

        Table body = new Table();
        body.top().left();
        MailRenderer.render(body, mail, innerWidth, false);
        content.add(body).width(innerWidth).left().top().pad(4f, 8f, 8f, 8f).row();
    }

    /** 构建回信页正文（仿来信详情版式）：标题 + 发件人/收件人、分割线、正文；正文可留空供打字机写入。 */
    private static void buildDetailReplyContent(Table content, TriMail mail, float width, boolean includeBody){
        content.top().left();
        float innerWidth = Math.max(80f, width - 16f);

        Label subject = new Label("[accent]" + bundle("tri.mail.reply"));
        subject.setWrap(true);
        subject.setAlignment(Align.topLeft);
        content.add(subject).width(innerWidth).left().pad(6f, 8f, 6f, 8f).row();

        Label sender = new Label("[accent]" + bundle("tri.mail.reply.from") + bundle("tri.mail.reply.sender")
            + "  " + bundle("tri.mail.reply.to") + mail.sender);
        sender.setWrap(true);
        sender.setAlignment(Align.topLeft);
        content.add(sender).width(innerWidth).left().pad(0f, 8f, 8f, 8f).row();

        Image divider = divider();
        content.add(divider).width(innerWidth).height(DIVIDER_THICKNESS).padLeft(8f).padRight(8f).padBottom(4f).row();

        if(includeBody){
            Label full = new Label(replyTextOf(mail));
            full.setWrap(true);
            full.setAlignment(Align.topLeft);
            content.add(full).width(innerWidth).left().top().pad(4f, 8f, 8f, 8f).row();
        }
    }

    private static String replyTextOf(TriMail mail){
        return mail.doc != null && mail.doc.replyText != null ? mail.doc.replyText : "";
    }

    /** 回信页/原信页的“发信”行为：回信页直接发信；原信页先加速切到回信页，切换同时显示已发送并写入存档。 */
    private static void sendReplyFromButton(TriMail mail){
        if(detailFrameLayer == null || detailFrameLayer.isReplyBusy()) return;
        if(!detailFrameLayer.isReplyReady() || TriInbox.isReplied(mail)) return;
        if(!detailFrameLayer.isReplyPage()){
            detailFrameLayer.requestSwitchToReplyForSend(() -> completeSendReply(mail));
            return;
        }
        completeSendReply(mail);
    }

    /** 先显示“已发送”文本，再将已回信状态写入存档并刷新主页面状态。 */
    private static void completeSendReply(TriMail mail){
        if(detailFrameLayer == null || !detailFrameLayer.isReplyPage()) return;
        if(!detailFrameLayer.isReplyReady() || TriInbox.isReplied(mail)) return;
        if(mail.doc != null){
            MailScript.run(mail.key, mail.doc.replyScript, "send");
        }
        detailFrameLayer.onReplySent();
        TriInbox.markReplied(mail);
        refreshReadState();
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
        "uniform float u_r22;\n" +
        "uniform float u_r02;\n" +
        "uniform float u_r12;\n" +
        "uniform float u_planeZ;\n" +
        "varying vec2 v_texCoord0;\n" +
        "void main(){\n" +
        "  vec2 p = (v_texCoord0 - 0.5) * vec2(u_sw, u_sh) - vec2(u_offX, u_offY);\n" +
        "  float k = 1.0 / u_camDist;\n" +
        "  float z = u_planeZ;\n" +
        "  float m00 = u_r00 + p.x * u_r20 * k;\n" +
        "  float m01 = u_r01 + p.x * u_r21 * k;\n" +
        "  float m10 = u_r10 + p.y * u_r20 * k;\n" +
        "  float m11 = u_r11 + p.y * u_r21 * k;\n" +
        "  float det = m00 * m11 - m01 * m10;\n" +
        // 平面整体位于深度 z：投影后的屏幕点先反算到该深度平面上，再解出原始 FBO 坐标
        "  float rhsX = p.x * (1.0 - u_r22 * z * k) - z * u_r02;\n" +
        "  float rhsY = p.y * (1.0 - u_r22 * z * k) - z * u_r12;\n" +
        "  vec2 q = vec2((m11 * rhsX - m01 * rhsY) / det,\n" +
        "                (-m10 * rhsX + m00 * rhsY) / det);\n" +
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
        /** 仅作为天球上下文/分组：自身不再整组过 FBO/shader，由内部自动生成的额外天球层分别变形。 */
        private boolean perImageOnly;
        /** 是否仍由本组负责命中点的逆透视还原；详情外框交给内部正文天球组处理时关闭。 */
        private boolean hitTransform = true;
        /** 本组天球效果的整体强度倍率：默认基础强度 i；按钮三维块的三层共用同一个 i，只靠 Z 深度产生透视差。 */
        private float strengthMultiplier = SPHERE_EFFECT_I;
        /** 本天球层所在平面相对 z=0 屏幕平面的深度偏移（屏幕像素，正值更靠近相机）；用于把按钮三层拟合为同一三维块。 */
        private float planeZ;
        /** 为 true 时不使用 Stack 的“子级铺满本组”布局，保留调用方手工设置的子级 bounds（内容正文框/回信纸）。 */
        private boolean preserveChildLayout;
        /** 是否启用“内容列表滚动速度驱动本层竖直滑动”的天球效果；内容组入场期间 line 层会临时关闭。 */
        private boolean scrollShiftEnabled = true;
        /** 所有天球层顺序绘制时共用的全屏离屏缓冲，避免每个额外天球层各自占用一张全屏 FBO。 */
        private static FrameBuffer sharedFbo;
        private static int sharedFboWidth, sharedFboHeight;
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

        /** 设为仅分组/命中上下文模式：本层自身不整体过 FBO/shader，由内部生成的额外天球层分别控制强度。 */
        void setPerImageOnly(boolean value){
            perImageOnly = value;
        }

        void setHitTransform(boolean value){
            hitTransform = value;
        }

        void setStrengthMultiplier(float value){
            strengthMultiplier = Math.max(0f, value);
        }

        void setPlaneZ(float value){
            planeZ = value;
        }

        void setPreserveChildLayout(boolean value){
            preserveChildLayout = value;
            invalidate();
        }

        @Override
        public void layout(){
            if(preserveChildLayout) return;
            super.layout();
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
            if(strengthMultiplier <= 0.00001f) return false;
            return transitionActive
                || Math.abs(transitionOffset) > 0.00001f || Math.abs(transitionPitch) > 0.00001f
                || Math.abs(yaw) > 0.0001f || Math.abs(pitch) > 0.0001f
                || Math.abs(shiftX) > 0.00002f || Math.abs(shiftY) > 0.00002f
                || Math.abs(scrollShiftY) > 0.00002f || Math.abs(planeZ) > 0.0001f;
        }

        /** 本层在屏幕水平方向的最终像素偏移（鼠标偏移，单位屏幕像素）。 */
        private float screenOffsetX(float shortSide){
            return shiftX * strengthMultiplier * shortSide;
        }

        /** 本层在屏幕竖直方向的最终像素偏移（鼠标偏移 + 滚动滑动 + 过渡偏移；正值向上）。 */
        private float screenOffsetY(float shortSide, float screenHeight){
            return (shiftY * strengthMultiplier + scrollShiftY) * shortSide + transitionOffset * screenHeight;
        }

        private float cameraDistance(){
            return sphereCameraDistance();
        }

        @Override
        public void draw(){
            validate();
            if(perImageOnly){
                // 仅分组/命中上下文模式：自身不整组过 FBO，内部额外天球层按各自的强度与 planeZ 深度分别绘制
                super.draw();
                return;
            }
            float sw = Core.graphics.getWidth(), shH = Core.graphics.getHeight();
            Shader sh = sphereShader();
            if(sw <= 0f || shH <= 0f || sh == null || !hasTransform()){
                // 无倾斜、无偏移且平面深度为 0（或 shader 创建失败 / 窗口不可见）时直接走原渲染路径，保持文字最清晰
                super.draw();
                return;
            }

            float shortSide = Math.min(sw, shH);
            float offX = screenOffsetX(shortSide);
            float offY = screenOffsetY(shortSide, shH);

            int fw = Math.max(1, Core.graphics.getBackBufferWidth());
            int fh = Math.max(1, Core.graphics.getBackBufferHeight());
            FrameBuffer fbo = sharedSphereFbo(fw, fh);

            // 1) 整组先画到透明 FBO（独立 alpha 累积，避免半透明元素 alpha 被平方衰减）
            Draw.flush();
            fbo.begin(Color.clear);
            Gl.blendFuncSeparate(Gl.srcAlpha, Gl.oneMinusSrcAlpha, Gl.one, Gl.oneMinusSrcAlpha);
            super.draw();
            fbo.end();
            Gl.blendFunc(Gl.srcAlpha, Gl.oneMinusSrcAlpha);

            // 2) 用透视 shader 把 FBO 贴回屏幕；shader 内完成逆透视采样
            float effectiveYaw = yaw * strengthMultiplier;
            float effectivePitch = (pitch + transitionPitch) * strengthMultiplier;
            float cy = (float)Math.cos(effectiveYaw), sy = (float)Math.sin(effectiveYaw);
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
            sh.setUniformf("u_r02", sy * cp);
            sh.setUniformf("u_r12", -sp);
            sh.setUniformf("u_r22", cy * cp);
            sh.setUniformf("u_planeZ", planeZ);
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
            if(hitTransform && inverseHitInContainer(this, x, y, tmp)){
                x = tmp.x;
                y = tmp.y;
            }
            return super.hit(x, y, touchable);
        }

        /**
         * 把 container 局部坐标中的指针点，按本天球层当前的倾斜/偏移/深度反算回 container 的未变换局部坐标。
         * 供 {@link #hit(float, float, boolean)} 以及拥有独立强度倍率的按钮自行处理命中。
         */
        boolean inverseHitInContainer(Element container, float x, float y, Vec2 out){
            float sw = Core.graphics.getWidth(), sh = Core.graphics.getHeight();
            if(!hasTransform() || sw <= 0f || sh <= 0f || sphereShader() == null) return false;
            float shortSide = Math.min(sw, sh);
            float offX = screenOffsetX(shortSide);
            float offY = screenOffsetY(shortSide, sh);
            out.set(x, y);
            container.localToStageCoordinates(out);
            arc.util.viewport.Viewport viewport = Core.scene != null ? Core.scene.getViewport() : null;
            if(viewport != null) viewport.project(out);
            // 正向映射为 project(rotated q) + offset，因此反解前先减去偏移再逆透视
            float px = out.x - sw / 2f - offX;
            float py = out.y - sh / 2f - offY;

            float effectiveYaw = yaw * strengthMultiplier;
            float effectivePitch = (pitch + transitionPitch) * strengthMultiplier;
            float cy = (float)Math.cos(effectiveYaw), sy = (float)Math.sin(effectiveYaw);
            float cp = (float)Math.cos(effectivePitch), sp = (float)Math.sin(effectivePitch);
            float r00 = cy, r01 = sy * sp, r10 = 0f, r11 = cp, r20 = -sy, r21 = cy * sp;
            float k = 1f / cameraDistance();
            float z = planeZ;
            float m00 = r00 + px * r20 * k;
            float m01 = r01 + px * r21 * k;
            float m10 = r10 + py * r20 * k;
            float m11 = r11 + py * r21 * k;
            float det = m00 * m11 - m01 * m10;
            if(Math.abs(det) <= 0.00001f) return false;
            float r22 = cy * cp;
            float rhsX = px * (1f - r22 * z * k) - z * sy * cp;
            float rhsY = py * (1f - r22 * z * k) + z * sp;
            float qx = (m11 * rhsX - m01 * rhsY) / det;
            float qy = (-m10 * rhsX + m00 * rhsY) / det;
            out.set(qx + sw / 2f, qy + sh / 2f);
            if(viewport != null) viewport.unproject(out);
            container.stageToLocalCoordinates(out);
            return true;
        }

        /** 所有天球层按绘制顺序共用一张全屏离屏缓冲，尺寸随 backbuffer 变化时重建。 */
        private static FrameBuffer sharedSphereFbo(int fw, int fh){
            if(sharedFbo == null || sharedFboWidth != fw || sharedFboHeight != fh){
                if(sharedFbo != null){
                    sharedFbo.dispose();
                    sharedFbo = null;
                }
                sharedFbo = new FrameBuffer(Pixmap.Format.rgba8888, fw, fh, false);
                sharedFboWidth = fw;
                sharedFboHeight = fh;
            }
            return sharedFbo;
        }

        /** 离屏缓冲为共享资源，随 shader 在模组卸载时统一释放；保留方法供旧调用点清理引用。 */
        void disposeFbo(){
        }

        static void disposeShader(){
            if(sharedFbo != null){
                sharedFbo.dispose();
                sharedFbo = null;
            }
            sharedFboWidth = 0;
            sharedFboHeight = 0;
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
        return loadButtonMask(name, "Tmail/" + name + "/" + name + "-back");
    }

    private static ButtonMask loadButtonMask(String key, String texturePath){
        if(buttonMasks.containsKey(key)) return buttonMasks.get(key);
        ButtonMask mask = null;
        try{
            Fi file = TriDrawIcon.uiFile(texturePath);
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
        buttonMasks.put(key, mask);
        return mask;
    }

    /** 当前屏幕下天球透视相机到 z=0 UI 平面的距离 D（像素）。 */
    private static float sphereCameraDistance(){
        float sw = Core.graphics.getWidth(), sh = Core.graphics.getHeight();
        return Math.max(1f, Math.min(sw, sh) * SPHERE_CAMERA_DISTANCE_FACTOR);
    }

    /**
     * 已知按钮世界中心到屏幕中心的径向距离 d、以及希望投影后相对 back 产生的屏幕径向位移 L（即“底”），
     * 用透视相似三角形反推该层所需深度（块高）h：
     * 投影半径 r' = d * D / (D - h)，位移 L = r' - d = d*h/(D-h) ⇒ h = D*L/(d+L)。
     */
    private static float blockDepthForScreenBase(float baseOffset, float radialDistance){
        if(baseOffset <= 0f || radialDistance <= 0.0001f) return 0f;
        return sphereCameraDistance() * baseOffset / (radialDistance + baseOffset);
    }

    /**
     * 为一张或多张需要共享同一天球强度的贴图自动生成一个独立天球层：
     * 外层原有的分组与布局保持不变，本层只负责把这组 Image 送进天球透视引擎；
     * 按钮三维块的三层统一使用基础强度 i，各自通过 {@link SphereGroup#setPlaneZ(float)} 提供深度。
     */
    private static SphereGroup createSphereLayer(float maxTiltDegrees, float offsetFactor, float scrollOffsetFactor,
                                                  float strength, Image... images){
        SphereGroup layer = new SphereGroup(maxTiltDegrees, offsetFactor, scrollOffsetFactor);
        layer.setPreserveChildLayout(true);
        layer.touchable = Touchable.disabled;
        layer.setStrengthMultiplier(strength);
        for(Image image : images) layer.add(image);
        return layer;
    }

    /**
     * 单个侧边按钮：一个 {@link Stack} 组，依次绘制 -back（减淡背景）、-bottom（底/描边）、-ui（图标）。
     *
     * <p>三张贴图的二维中心都重合在按钮容器中心，不再做默认屏幕偏移；设容器中心距屏幕中心为 d，
     * 通过三维块投影后，-back 中心在 d 处，-bottom 中心在 n*d 处，-ui 中心在 (n+m)*d 处。
     * 常态、悬停（升起）、按下、接通四种状态均满足 n&gt;1、m&gt;0，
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
        /** 可选的第二层图标（如接收附件时的 d-right-ui-2-back），位于 ui 之下。 */
        final Image uiBack;
        /** nosignal 状态显示常驻的缩小占位贴图，悬停时与 nosignalImage 并存。 */
        final Image noImage;
        /** nosignal 状态仅在鼠标悬停时显示的半透明 nosignal 补充贴图，位于按钮块半高平面。 */
        final Image noSignalImage;
        /** 自动生成的额外天球层：各层共用基础强度 i，靠 planeZ 组成同一个三维块并各自做透视投影。 */
        final SphereGroup backLayer;
        final SphereGroup bottomLayer;
        /** nosignal 补充贴图专用天球层：planeZ 为按钮整高 H 的一半。 */
        final SphereGroup noSignalLayer;
        final SphereGroup iconLayer;
        final ButtonMask mask;
        Runnable action;
        final Vec2 tmp = new Vec2();
        boolean hovered;
        boolean pressed;
        /** nosignal：no 贴图与半透明 nosignal 贴图并存显示、禁止按下，并把 bottom 描边变浅。 */
        boolean noSignal;
        /** 置灰但保持可点击：仅降低 bottom 描边透明度，并让按钮保持按下态，解除后自然弹起。 */
        private boolean dimmed;
        /** 置灰透明度混合：0=正常 bottom 透明度 1，1=置灰透明度。 */
        private float dimBlend;
        /** 置灰/禁用状态：禁止交互，m/n 停在启用（active）值，并整体降低透明度。 */
        private boolean disabled;
        /** 禁用透明度混合：0=正常整体透明度，1=禁用整体透明度。 */
        private float disabledBlend;
        /** 接通状态：筛选按钮被选中时为 true；esc / re 恒为 false。 */
        boolean active;
        /** -back 颜色在常态灰（CARD_BG_COLOR）与接通亮灰（BUTTON_ACTIVE_BACK_COLOR）之间的平滑插值进度：0=常态，1=接通。 */
        float activeBlend;
        float n = BUTTON_REST_N;
        float m = BUTTON_REST_M;
        /** 本按钮天球/三维块效果倍率：1 为默认强度，<1 同时减弱层内倾斜偏移与 block 深度。 */
        float sphereEffectScale = 1f;
        /** 为 true 时由本按钮自己按 backLayer 的强度反算命中坐标（详情页取消了外层 buttonGroupSphere 的统一命中变换）。 */
        boolean selfHitTransform;

        // 入场动画：等待 → 淡入显示 → m/n 从 (0,1) 平滑弹起到目标值
        private boolean entranceActive;
        /** 0=等待开始，1=逐渐显示，2=弹起 m/n。 */
        private int entrancePhase;
        private float entranceDelay, entranceTimer;
        /** 反向入场（退场）：先弹回 (0,1)，再淡出。 */
        private boolean exitActive;
        /** 0=等待开始，1=收回 m/n，2=淡出。 */
        private int exitPhase;
        private float exitDelay, exitTimer;
        private float exitStartN, exitStartM, exitStartUiAlpha, exitStartAlpha;
        /** 退场透明度是否按直线线性淡出（详情页按钮使用；主页面按钮保持原缓动）。 */
        private boolean exitLinearFade;
        /** 显示阶段完成前禁止命中，避免点击到尚未显示的按钮。 */
        private boolean interactive = true;
        /** -ui 图标的入场透明度：与 m/n 弹起阶段使用同一条缓动曲线，但独立维护，避免运行期状态互相干扰。 */
        private float uiEntranceAlpha = 1f;

        SideButton(String name){
            this(name, name, "Tmail/" + name + "/" + name + "-back",
                "Tmail/" + name + "/" + name + "-back",
                "Tmail/" + name + "/" + name + "-bottom",
                "Tmail/" + name + "/" + name + "-ui", null,
                () -> TriMailDialog.onSideButtonClicked(name));
        }

        SideButton(String name, String maskKey, String maskPath, String backPath, String bottomPath,
                   String uiPath, String uiBackPath, Runnable action){
            this.name = name;
            this.action = action != null ? action : () -> {};
            mask = loadButtonMask(maskKey, maskPath);
            back = new Image(TriDrawIcon.tex(backPath));
            bottom = new Image(TriDrawIcon.tex(bottomPath));
            ui = new Image(TriDrawIcon.tex(uiPath));
            uiBack = uiBackPath != null ? new Image(TriDrawIcon.tex(uiBackPath)) : null;
            noImage = new Image(TriDrawIcon.tex("Tmail/detals/no"));
            noImage.setScaling(Scaling.fit);
            noImage.visible = false;
            noSignalImage = new Image(TriDrawIcon.tex("Tmail/detals/nosignal"));
            noSignalImage.setScaling(Scaling.fit);
            noSignalImage.setColor(1f, 1f, 1f, 0f);
            noSignalImage.visible = false;
            backLayer = createSphereLayer(BUTTON_SPHERE_MAX_TILT_DEGREES, BUTTON_SPHERE_OFFSET_FACTOR, 0f,
                SPHERE_EFFECT_I, back);
            bottomLayer = createSphereLayer(BUTTON_SPHERE_MAX_TILT_DEGREES, BUTTON_SPHERE_OFFSET_FACTOR, 0f,
                SPHERE_EFFECT_I, bottom);
            noSignalLayer = createSphereLayer(BUTTON_SPHERE_MAX_TILT_DEGREES, BUTTON_SPHERE_OFFSET_FACTOR, 0f,
                SPHERE_EFFECT_I, noSignalImage);
            noSignalLayer.visible = false;
            iconLayer = uiBack != null
                ? createSphereLayer(BUTTON_SPHERE_MAX_TILT_DEGREES, BUTTON_SPHERE_OFFSET_FACTOR, 0f,
                    SPHERE_EFFECT_I, uiBack, ui, noImage)
                : createSphereLayer(BUTTON_SPHERE_MAX_TILT_DEGREES, BUTTON_SPHERE_OFFSET_FACTOR, 0f,
                    SPHERE_EFFECT_I, ui, noImage);
            // -back 使用信件卡片灰底色填充，并靠透明度减淡；接通状态时平滑变亮为 6A6A6A
            applyBackColor();
            add(backLayer);
            add(bottomLayer);
            add(noSignalLayer);
            add(iconLayer);
            touchable = Touchable.enabled;

            addListener(new InputListener(){
                @Override
                public void enter(InputEvent event, float x, float y, int pointer, Element fromActor){
                    if(disabled) return;
                    hovered = true;
                }

                @Override
                public void exit(InputEvent event, float x, float y, int pointer, Element toActor){
                    if(disabled) return;
                    hovered = false;
                }

                @Override
                public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode code){
                    if(pointer != 0 || noSignal || disabled) return false;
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
                    if(clicked && !noSignal && !disabled){
                        Core.app.post(action);
                    }
                }
            });
        }

        /** 更换按钮被点击时执行的行为（详情页回信页在“回信/发信”之间切换）。 */
        void setAction(Runnable action){
            this.action = action != null ? action : () -> {};
        }

        void setSphereEffectScale(float scale){
            sphereEffectScale = Math.max(0f, scale);
            float strength = SPHERE_EFFECT_I * sphereEffectScale;
            backLayer.setStrengthMultiplier(strength);
            bottomLayer.setStrengthMultiplier(strength);
            noSignalLayer.setStrengthMultiplier(strength);
            iconLayer.setStrengthMultiplier(strength);
            invalidate();
        }

        /** 设置 nosignal 状态：隐藏原图标，常态显示 no 贴图，悬停时叠加半透明 nosignal 贴图；bottom 描边变浅，且不可按下。 */
        void setNoSignal(boolean value){
            noSignal = value;
            if(value){
                hovered = false;
                pressed = false;
            }
            if(uiBack != null) uiBack.visible = !value;
            ui.visible = !value;
            updateNoSignalIcon();
            applyBottomAlpha();
            invalidate();
        }

        /** 按 noSignal 与当前块高 h 同步 no/nosignal 两张贴图及其半高图层的显隐，并让 nosignal 透明度随 h 渐显/渐隐。 */
        private void updateNoSignalIcon(){
            boolean showNo = noSignal;
            if(noImage.visible != showNo) noImage.visible = showNo;
            if(!showNo){
                if(noSignalImage.visible) noSignalImage.visible = false;
                if(noSignalLayer.visible) noSignalLayer.visible = false;
                noSignalImage.setColor(1f, 1f, 1f, 0f);
                return;
            }
            // 整高 H = D * s / (1 + s)，其中 s = n + m - 1；以常态块高到悬停块高的 h 变化量归一化
            float rest = blockHeightFactor(BUTTON_REST_N, BUTTON_REST_M);
            float hover = blockHeightFactor(BUTTON_HOVER_N, BUTTON_HOVER_M);
            float current = blockHeightFactor(n, m);
            float progress = Mathf.clamp((current - rest) / (hover - rest), 0f, 1f);
            float alpha = BUTTON_NOSIGNAL_IMAGE_ALPHA * progress;
            noSignalImage.setColor(1f, 1f, 1f, alpha);
            boolean showSignal = alpha > 0.0001f;
            if(noSignalImage.visible != showSignal) noSignalImage.visible = showSignal;
            if(noSignalLayer.visible != showSignal) noSignalLayer.visible = showSignal;
        }

        /** 与按钮整高 H 成正比的归一化块高因子（H = D * factor，与径向距离 d 无关）。 */
        private static float blockHeightFactor(float n, float m){
            float s = Math.max(0f, n + m - 1f);
            return s / (1f + s);
        }

        /** 启用但置灰：降低 bottom 描边透明度并保持按下态；解除后弹起并恢复 bottom 透明度 1。 */
        void setDimmed(boolean value){
            if(dimmed == value) return;
            dimmed = value;
            if(value) hovered = false;
            invalidate();
        }

        /**
         * 置灰/禁用状态：不可交互，m/n 平滑停在“启用状态”的数值，并整体降低透明度。
         * 同时清除悬停/按下，避免悬停高亮或松开时误触。
         */
        void setDisabled(boolean value){
            if(disabled == value) return;
            disabled = value;
            if(value){
                hovered = false;
                pressed = false;
            }
            invalidate();
        }

        private void applyBottomAlpha(){
            float normal = Mathf.lerp(1f, BUTTON_PENDING_BOTTOM_ALPHA, dimBlend);
            float alpha = noSignal ? BUTTON_NOSIGNAL_BOTTOM_ALPHA : normal;
            bottom.setColor(1f, 1f, 1f, alpha);
        }

        /** 置灰/解除置灰时平滑过渡 bottom 透明度，配合按钮弹起一起完成。 */
        private void updateDim(float delta){
            float target = dimmed ? 1f : 0f;
            if(Math.abs(dimBlend - target) < 0.0005f){
                if(dimBlend != target){
                    dimBlend = target;
                    applyBottomAlpha();
                }
                return;
            }
            if(delta <= 0f) return;
            float t = 1f - (float)Math.exp(-BUTTON_ANIM_SPEED * delta);
            dimBlend = Mathf.lerp(dimBlend, target, t);
            if(Math.abs(dimBlend - target) < 0.002f) dimBlend = target;
            applyBottomAlpha();
        }

        private void updateDisabled(float delta){
            float target = disabled ? 1f : 0f;
            if(Math.abs(disabledBlend - target) < 0.0005f){
                disabledBlend = target;
                return;
            }
            if(delta <= 0f) return;
            float t = 1f - (float)Math.exp(-BUTTON_ANIM_SPEED * delta);
            disabledBlend = Mathf.lerp(disabledBlend, target, t);
            if(Math.abs(disabledBlend - target) < 0.002f) disabledBlend = target;
        }

        @Override
        public void act(float delta){
            super.act(delta);
            if(exitActive){
                updateExit(delta);
            }else if(entranceActive){
                updateEntrance(delta);
            }else if(updateAnim(delta)){
                invalidate();
            }
            updateDim(delta);
            updateDisabled(delta);
            updateBackColor(delta);
            updateNoSignalIcon();
        }

        /** 开始入场：先隐藏并把 m、n 置为初始值 (0, 1)，延迟到点后淡入显示，再平滑弹起。 */
        void startEntrance(float delay){
            entranceActive = true;
            exitActive = false;
            entrancePhase = 0;
            entranceDelay = Math.max(0f, delay);
            entranceTimer = 0f;
            interactive = false;
            hovered = false;
            pressed = false;
            visible = true;
            n = 1f;
            m = 0f;
            color.a = 0f;
            uiEntranceAlpha = 0f;
            ui.color.a = 0f;
            if(uiBack != null) uiBack.color.a = 0f;
            invalidate();
        }

        /** 反向执行入场：先按反向缓动把 m/n 收回 (0,1)，再淡出；delay 为整组反向时间线中的本地等待。 */
        void startExit(float delay){
            startExit(delay, false);
        }

        void startExit(float delay, boolean linearFade){
            exitActive = true;
            entranceActive = false;
            exitPhase = 0;
            exitDelay = Math.max(0f, delay);
            exitTimer = 0f;
            interactive = false;
            hovered = false;
            pressed = false;
            visible = true;
            exitLinearFade = linearFade;
            exitStartN = n;
            exitStartM = m;
            exitStartUiAlpha = uiBack != null ? uiBack.color.a : ui.color.a;
            exitStartAlpha = Mathf.clamp(color.a, 0f, 1f);
        }

        private void updateExit(float delta){
            if(exitPhase == 0){
                exitDelay -= delta;
                if(exitDelay > 0f) return;
                exitTimer = -exitDelay;
                exitDelay = 0f;
                exitPhase = 1;
            }else{
                exitTimer += delta;
            }

            if(exitPhase == 1){
                float popDuration = Math.max(0.0001f, anim(BUTTON_ENTRANCE_POP_DURATION));
                float u = Mathf.clamp(exitTimer / popDuration, 0f, 1f);
                // 与入场同款“先快后慢”曲线（pow3Out 推进退出进度），不再把入场缓动倒放成先慢后快
                float progress = Interp.pow3Out.apply(u);
                n = Mathf.lerp(exitStartN, 1f, progress);
                m = Mathf.lerp(exitStartM, 0f, progress);
                uiEntranceAlpha = exitStartUiAlpha * (1f - (exitLinearFade ? u : progress));
                ui.color.a = uiEntranceAlpha;
                if(uiBack != null) uiBack.color.a = uiEntranceAlpha;
                invalidate();
                if(u >= 1f){
                    n = 1f;
                    m = 0f;
                    uiEntranceAlpha = 0f;
                    ui.color.a = 0f;
                    if(uiBack != null) uiBack.color.a = 0f;
                    exitPhase = 2;
                    exitTimer = 0f;
                    invalidate();
                }
            }

            if(exitPhase == 2){
                float fadeDuration = Math.max(0.0001f, anim(BUTTON_ENTRANCE_FADE_DURATION));
                float u = Mathf.clamp(exitTimer / fadeDuration, 0f, 1f);
                // 详情页按钮透明度按直线线性淡出；主页面按钮保持原 pow2Out 缓动。
                float fadeT = exitLinearFade ? u : Interp.pow2Out.apply(u);
                color.a = exitStartAlpha * (1f - fadeT);
                if(u >= 1f){
                    color.a = 0f;
                    exitActive = false;
                    exitPhase = 0;
                    visible = false;
                    invalidate();
                }
            }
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
                float targetN = disabled ? BUTTON_ACTIVE_N : noSignal ? BUTTON_REST_N : active ? BUTTON_ACTIVE_N : BUTTON_REST_N;
                float targetM = disabled ? BUTTON_ACTIVE_M : noSignal ? BUTTON_REST_M : active ? BUTTON_ACTIVE_M : BUTTON_REST_M;
                n = Mathf.lerp(1f, targetN, eased);
                m = Mathf.lerp(0f, targetM, eased);
                // -ui 透明度以相同缓动曲线独立从 0 拟合到 1，不读取经常变动的 m/n。
                uiEntranceAlpha = eased;
                ui.color.a = uiEntranceAlpha;
                if(uiBack != null) uiBack.color.a = uiEntranceAlpha;
                invalidate();
                if(t >= 1f){
                    n = targetN;
                    m = targetM;
                    uiEntranceAlpha = 1f;
                    ui.color.a = 1f;
                    if(uiBack != null) uiBack.color.a = 1f;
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
            // 优先级：禁用（启用状态 m/n） > nosignal（常态/悬停弹起） > 按下 > 置灰（保持按下态） > 悬停/接通/常态
            float targetN = disabled ? BUTTON_ACTIVE_N : noSignal ? (hovered ? BUTTON_HOVER_N : BUTTON_REST_N) : pressed ? BUTTON_PRESS_N : dimmed ? BUTTON_PRESS_N
                : hovered ? BUTTON_HOVER_N : active ? BUTTON_ACTIVE_N : BUTTON_REST_N;
            float targetM = disabled ? BUTTON_ACTIVE_M : noSignal ? (hovered ? BUTTON_HOVER_M : BUTTON_REST_M) : pressed ? BUTTON_PRESS_M : dimmed ? BUTTON_PRESS_M
                : hovered ? BUTTON_HOVER_M : active ? BUTTON_ACTIVE_M : BUTTON_REST_M;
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
            if(!visible || !interactive || disabled) return null;
            if(touchable && this.touchable != Touchable.enabled) return null;
            float hx = x, hy = y;
            if(selfHitTransform && backLayer.inverseHitInContainer(this, x, y, tmp)){
                hx = tmp.x;
                hy = tmp.y;
            }
            return hitButton(hx, hy) ? this : null;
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
        public void draw(){
            float oldAlpha = color.a;
            color.a = oldAlpha * Mathf.lerp(1f, BUTTON_DISABLED_ALPHA, disabledBlend);
            super.draw();
            color.a = oldAlpha;
        }

        @Override
        public void layout(){
            float w = getWidth(), h = getHeight();
            if(w <= 0f || h <= 0f) return;
            float cx = w / 2f, cy = h / 2f;

            // 各额外天球层覆盖整个按钮容器，保证子贴图仍按原有局部坐标落位；层内保留手工 bounds
            backLayer.setBounds(0f, 0f, w, h);
            bottomLayer.setBounds(0f, 0f, w, h);
            noSignalLayer.setBounds(0f, 0f, w, h);
            iconLayer.setBounds(0f, 0f, w, h);

            // 三层贴图的世界坐标中心都重合在按钮容器中心，不再做任何默认二维偏移；
            // 屏幕上的 d / n*d / (n+m)*d 层级完全由三维块投影产生。
            back.setBounds(0f, 0f, w, h);
            bottom.setBounds(0f, 0f, w, h);
            ui.setBounds(0f, 0f, w, h);
            if(uiBack != null) uiBack.setBounds(0f, 0f, w, h);
            // no 贴图缩放至原基准的 0.25 倍并保持居中；nosignal 补充贴图仍按原尺寸居中
            float noW = w * BUTTON_NO_IMAGE_SCALE, noH = h * BUTTON_NO_IMAGE_SCALE;
            noImage.setBounds((w - noW) * 0.5f, (h - noH) * 0.5f, noW, noH);
            noSignalImage.setBounds(0f, 0f, w, h);

            if(getScene() != null){
                // 屏幕中心换算到按钮组局部坐标，得到“屏幕中心 → 容器中心”的局部射线向量
                tmp.set(Core.graphics.getWidth() / 2f, Core.graphics.getHeight() / 2f);
                stageToLocalCoordinates(tmp);
                float rx = cx - tmp.x;
                float ry = cy - tmp.y;
                float d = (float)Math.sqrt(rx * rx + ry * ry);

                // 以 (n+m-1)*d 为总底边反推三维块整高 H；bottom 用子底边 (n-1)*d 反推自身深度。
                // 透视投影后自然得到 back / bottom / ui 中心距屏幕中心 d / n*d / (n+m)*d。
                float blockHeight = blockDepthForScreenBase((n + m - 1f) * d, d) * sphereEffectScale;
                backLayer.setPlaneZ(0f);
                bottomLayer.setPlaneZ(blockDepthForScreenBase((n - 1f) * d, d) * sphereEffectScale);
                noSignalLayer.setPlaneZ(blockHeight * 0.5f);
                iconLayer.setPlaneZ(blockHeight);
            }else{
                backLayer.setPlaneZ(0f);
                bottomLayer.setPlaneZ(0f);
                noSignalLayer.setPlaneZ(0f);
                iconLayer.setPlaneZ(0f);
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
            clearActions();
            for(int i = 0; i < buttons.length; i++){
                buttons[i].startEntrance(anim(BUTTON_ENTRANCE_STAGGER * i));
            }
        }

        /** 反向执行按钮组入场：后入场的按钮先退场，全部完成后回调。 */
        void startExitReverse(Runnable onDone){
            clearActions();
            int n = buttons.length;
            float maxDelay = BUTTON_ENTRANCE_STAGGER * Math.max(0, n - 1);
            for(int i = 0; i < n; i++){
                float delay = anim(maxDelay - BUTTON_ENTRANCE_STAGGER * i);
                buttons[i].startExit(delay);
            }
            addAction(Actions.sequence(Actions.delay(exitTotalDuration()), Actions.run(() -> {
                if(onDone != null) onDone.run();
            })));
        }

        /** 按与入场相同的顺序（先左列后右列，每列从上到下）依次退场，全部完成后回调。 */
        void startExitForward(Runnable onDone){
            clearActions();
            int n = buttons.length;
            for(int i = 0; i < n; i++){
                buttons[i].startExit(anim(BUTTON_ENTRANCE_STAGGER * i));
            }
            addAction(Actions.sequence(Actions.delay(exitTotalDuration()), Actions.run(() -> {
                if(onDone != null) onDone.run();
            })));
        }

        /** 整组反向退场总时长：最后入场的按钮先开始收回，再叠加弹回与淡出时长。 */
        float exitTotalDuration(){
            int n = buttons.length;
            float maxDelay = BUTTON_ENTRANCE_STAGGER * Math.max(0, n - 1);
            return anim(maxDelay) + anim(BUTTON_ENTRANCE_POP_DURATION) + anim(BUTTON_ENTRANCE_FADE_DURATION);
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

    /**
     * 收取附件时的居中展示动画：附件图像缩放到统一正方形、从 0.5 放大到 1 且淡入，
     * 两条横线位于屏幕垂直中线，从屏幕左右两边向中间延长，在图像组左右各留半个贴图大小的间隔夹住图像组；停留后淡出移除。
     */
    private static class AttachmentReceiptOverlay extends WidgetGroup{
        final Seq<Image> images = new Seq<>();
        float[] centers = new float[0];
        float tileSize, imageGap;
        float screenW, screenH;
        float targetLeftX, targetRightX;
        float renderScale = 0.5f;
        float alpha = 0f;
        float lineEase = 0f;
        float elapsed = 0f;
        float holdTimer = 0f;
        float fadeTimer = 0f;
        /** 0=入场，1=停留，2=淡出。 */
        int phase = 0;

        AttachmentReceiptOverlay(TriMail mail){
            touchable = Touchable.disabled;
            if(mail != null && mail.doc != null){
                for(MailDoc.Attachment attachment : mail.doc.attachments){
                    addAttachmentImage(attachment.imagePath);
                }
            }
        }

        private void addAttachmentImage(String imagePath){
            TextureRegion region = imagePath == null || imagePath.isEmpty() ? null : MailAssets.get(imagePath);
            // 未单独指定或指定图片加载失败时，回退为游戏自带的 ohno(error) 贴图。
            if(region == null && Core.atlas != null) region = Core.atlas.find("error");
            if(region == null) return;
            Image image = new Image(region);
            image.setScaling(Scaling.fit);
            image.touchable = Touchable.disabled;
            image.color.a = 0f;
            addChild(image);
            images.add(image);
        }

        @Override
        public void layout(){
            screenW = getWidth();
            screenH = getHeight();
            int count = images.size;
            if(count == 0 || screenW <= 0f || screenH <= 0f) return;

            float size = ATTACH_RECEIPT_IMAGE_SIZE_PX;
            float gap = size * ATTACH_RECEIPT_IMAGE_GAP_FACTOR;
            tileSize = Math.max(1f, size);
            imageGap = gap;

            float totalWidth = count * tileSize + Math.max(0, count - 1) * imageGap;
            float left = screenW / 2f - totalWidth / 2f;
            centers = new float[count];
            for(int i = 0; i < count; i++){
                centers[i] = left + tileSize / 2f + i * (tileSize + imageGap);
            }
            // 两条横线位于屏幕垂直中线，分别在图像组左右外侧半个贴图大小的位置收住。
            targetLeftX = screenW / 2f - totalWidth / 2f - tileSize * ATTACH_RECEIPT_LINE_GAP_FACTOR;
            targetRightX = screenW / 2f + totalWidth / 2f + tileSize * ATTACH_RECEIPT_LINE_GAP_FACTOR;
            applyVisual();
        }

        private void applyVisual(){
            int count = images.size;
            if(count == 0 || tileSize <= 0f || centers.length != count) return;
            float cy = screenH / 2f;
            float drawSize = tileSize * renderScale;
            for(int i = 0; i < count; i++){
                Image image = images.get(i);
                float cx = screenW / 2f + (centers[i] - screenW / 2f) * renderScale;
                image.setBounds(cx - drawSize / 2f, cy - drawSize / 2f, drawSize, drawSize);
                image.setColor(1f, 1f, 1f, alpha);
            }
        }

        @Override
        public void act(float delta){
            super.act(delta);
            if(phase == 0){
                elapsed += delta;
                float duration = Math.max(0.0001f, anim(ATTACH_RECEIPT_ENTER_DURATION));
                float t = Mathf.clamp(elapsed / duration, 0f, 1f);
                float eased = Interp.pow3Out.apply(t);
                renderScale = Mathf.lerp(0.5f, 1f, eased);
                alpha = Interp.pow2Out.apply(t);
                lineEase = eased;
                if(t >= 1f){
                    phase = 1;
                    holdTimer = 0f;
                }
            }else if(phase == 1){
                holdTimer += delta;
                if(holdTimer >= Math.max(0f, anim(ATTACH_RECEIPT_HOLD_DURATION))){
                    phase = 2;
                    fadeTimer = 0f;
                }
            }else{
                fadeTimer += delta;
                float duration = Math.max(0.0001f, anim(ATTACH_RECEIPT_FADE_DURATION));
                float t = Mathf.clamp(fadeTimer / duration, 0f, 1f);
                alpha = 1f - t;
                if(t >= 1f){
                    if(attachmentReceiptOverlay == this) attachmentReceiptOverlay = null;
                    remove();
                    return;
                }
            }
            applyVisual();
        }

        @Override
        public void draw(){
            if(tileSize > 0f && alpha > 0f && screenW > 0f && screenH > 0f){
                float ox = x, oy = y;
                float cy = screenH * 0.5f;
                // 展示附件时先用黑色蒙层压暗背景，再绘制横线与附件图像。
                if(Core.atlas != null){
                    TextureRegion white = Core.atlas.find("white");
                    if(white != null){
                        Draw.color(0f, 0f, 0f, alpha * ATTACH_RECEIPT_DIM_ALPHA);
                        Draw.rect(white, ox + screenW * 0.5f, oy + screenH * 0.5f, screenW, screenH);
                    }
                }
                float leftEndX = Mathf.lerp(0f, targetLeftX, lineEase);
                float rightEndX = Mathf.lerp(screenW, targetRightX, lineEase);
                Draw.color(1f, 1f, 1f, alpha * ATTACH_RECEIPT_LINE_ALPHA);
                Lines.stroke(ATTACH_RECEIPT_LINE_THICKNESS);
                // 两条横线都在屏幕垂直中线上，分别从屏幕左右两边向中间延长，停在图像组左右半贴图距离处。
                Lines.line(ox, oy + cy, ox + leftEndX, oy + cy);
                Lines.line(ox + screenW, oy + cy, ox + rightEndX, oy + cy);
                Draw.color();
            }
            super.draw();
        }
    }

    /** 详情页主框层：main-back 底 + main-base 框 + 框内可滚动的信件正文；回信时切换为回信页并管理原文/回信缩略图。 */
    private static class DetailFrameLayer extends WidgetGroup{
        private static final int REPLY_IDLE = 0;
        private static final int REPLY_TO_REPLY_EXIT = 1;
        private static final int REPLY_TO_REPLY_ENTER = 2;
        private static final int REPLY_TYPING = 3;
        private static final int REPLY_TO_ORIGINAL_EXIT = 4;
        private static final int REPLY_TO_ORIGINAL_ENTER = 5;
        private static final int THUMB_ORIGINAL = 0;
        private static final int THUMB_REPLY = 1;

        final TriMail mail;
        final float contentWidth;
        final Image back;
        final Image base;
        /** 自动生成的额外天球层：back=i，base 与正文共用同一个三维块深度 H 与基础强度 i。 */
        final SphereGroup backLayer;
        final SphereGroup baseLayer;
        final ScrollPane contentPane;
        final Table contentTable;
        /** 正文/回信内容的天球容器：强度跟随 main base 的 n，与 base 保持一致。 */
        final SphereGroup contentSphere;
        /** 缩略图卡片及其天球层：回信页显示原文缩略图，原信页（已有回信时）显示回信缩略图，形成双向互换。 */
        final DetailThumbnail originalThumbnail;
        final DetailThumbnail replyThumbnail;
        final DetailThumbnail[] thumbnails;
        final SphereGroup thumbSphere;
        final Vec2 tmp = new Vec2();
        float mainX, mainY, mainW, mainH;
        float contentX, contentY, contentW, contentH;
        float baseScale = 1f;
        /** 主框 base/正文相对于 back 的升降参数 n：入场从 1 平滑抬升到标准值，退场收回 1；用于生成三维块深度 H。 */
        private float baseParallaxN = 1f;
        /** 退场开始时记录的 n，用于播放“当前 n → 1”的镜像收回。 */
        private float exitStartParallaxN = BUTTON_REST_N;
        float backReveal, baseReveal, contentReveal;
        boolean entranceActive;
        float entranceTimer;
        boolean exitActive;
        float exitTimer;
        /** 切换原文/回信页时保持 main-back 透明度不变（仅 base/正文执行退进场）。 */
        boolean entranceKeepBack;
        boolean exitKeepBack;
        /** 本次入场/退场的局部时间倍率（0→1 页面切换时 >1 用于加速）。 */
        float entranceSpeedScale = 1f;
        float exitSpeedScale = 1f;
        Runnable entranceDone;
        Runnable exitDone;

        // ===== 回信页状态与原文缩略图动画状态 =====
        private int replyState = REPLY_IDLE;
        private int replyToken = 0;
        private boolean replyPage;
        private boolean replyReady;
        /** 整体位移进度：0=来信详情位置，1=下移 50、esc 再左移 200；只要有缩略图就保持 1。 */
        private float replyOffset;
        private boolean replyOffsetActive;
        private float replyOffsetFrom, replyOffsetTo, replyOffsetElapsed, replyOffsetDuration;
        private boolean thumbClickable;
        private final boolean[] thumbVisible = new boolean[2];
        private final float[] thumbProgress = new float[2];
        private final float[] thumbAlpha = new float[2];
        private boolean thumbSlideActive;
        private boolean thumbSlideReverse;
        private int thumbSlideTarget = THUMB_ORIGINAL;
        private float thumbSlideFromTime;
        private float thumbSlideTimer, thumbSlideDuration;
        private Runnable thumbSlideDone;

        DetailFrameLayer(TriMail mail, float contentWidth){
            this.mail = mail;
            this.contentWidth = contentWidth;
            replyReady = TriInbox.isReplied(mail);
            touchable = Touchable.childrenOnly;
            back = new Image(TriDrawIcon.tex("Tmail/detals/main/d-main-back"));
            base = new Image(TriDrawIcon.tex("Tmail/detals/main/d-main-base"));
            back.touchable = Touchable.disabled;
            base.touchable = Touchable.disabled;
            back.setColor(CARD_BG_COLOR.r, CARD_BG_COLOR.g, CARD_BG_COLOR.b, 0f);
            base.setColor(1f, 1f, 1f, 0f);
            backLayer = createSphereLayer(CONTENT_SPHERE_MAX_TILT_DEGREES, CONTENT_SPHERE_OFFSET_FACTOR, 0f,
                SPHERE_EFFECT_I, back);
            baseLayer = createSphereLayer(CONTENT_SPHERE_MAX_TILT_DEGREES, CONTENT_SPHERE_OFFSET_FACTOR, 0f,
                SPHERE_EFFECT_I, base);

            contentTable = new Table();
            contentTable.top().left();
            buildDetailContent(contentTable, mail, contentWidth);
            contentTable.color.a = 0f;
            contentPane = new ScrollPane(contentTable);
            contentPane.setScrollingDisabled(true, false);
            contentPane.setOverscroll(false, false);
            contentPane.setFadeScrollBars(false);
            hideScrollBars(contentPane);
            contentPane.color.a = 0f;
            contentPane.touchable = Touchable.enabled;

            // 正文文本/附件与回信内容不再跟随外框的统一 shader，而是放入独立天球组并随 main base 共用三维块深度 H
            contentSphere = new SphereGroup(CONTENT_SPHERE_MAX_TILT_DEGREES, CONTENT_SPHERE_OFFSET_FACTOR, 0f);
            contentSphere.setPreserveChildLayout(true);
            contentSphere.add(contentPane);

            originalThumbnail = new DetailThumbnail(mail.subject, mail.sender, mail.summary());
            originalThumbnail.clicked(() -> {
                if(thumbClickable && replyPage && replyState == REPLY_IDLE) requestReturnToOriginal();
            });
            String replySummary = mail.doc != null ? mail.doc.replySummary() : "";
            replyThumbnail = new DetailThumbnail(bundle("tri.mail.reply"), bundle("tri.mail.reply.sender"), replySummary);
            replyThumbnail.clicked(() -> {
                if(thumbClickable && !replyPage && replyState == REPLY_IDLE) requestSwitchToReply();
            });
            thumbnails = new DetailThumbnail[]{originalThumbnail, replyThumbnail};
            thumbSphere = new SphereGroup(CONTENT_SPHERE_MAX_TILT_DEGREES, CONTENT_SPHERE_OFFSET_FACTOR, 0f);
            thumbSphere.setPreserveChildLayout(true);
            thumbSphere.add(originalThumbnail);
            thumbSphere.add(replyThumbnail);
            thumbSphere.setStrengthMultiplier(SPHERE_EFFECT_I);
            thumbSphere.visible = false;

            // 缩略图位于详情页所有图层最下方（画面上方但仍被主框遮挡在底层）。
            addChild(thumbSphere);
            addChild(backLayer);
            addChild(baseLayer);
            addChild(contentSphere);
            backLayer.setStrengthMultiplier(SPHERE_EFFECT_I);
            baseLayer.setStrengthMultiplier(SPHERE_EFFECT_I);
            contentSphere.setStrengthMultiplier(SPHERE_EFFECT_I);
            applyThumbVisual();
        }

        void disposeFbos(){
            if(backLayer != null) backLayer.disposeFbo();
            if(baseLayer != null) baseLayer.disposeFbo();
            if(contentSphere != null) contentSphere.disposeFbo();
            if(thumbSphere != null) thumbSphere.disposeFbo();
        }

        boolean isReplyPage(){
            return replyPage;
        }

        boolean isReplyReady(){
            return replyReady;
        }

        /** 是否正处于回信/原文页切换的退场或入场动画中（打字机阶段不算，仍允许 esc/关闭）。 */
        boolean isReplyBusy(){
            return replyState == REPLY_TO_REPLY_EXIT || replyState == REPLY_TO_REPLY_ENTER
                || replyState == REPLY_TO_ORIGINAL_EXIT || replyState == REPLY_TO_ORIGINAL_ENTER;
        }

        /** 详情页被关闭/清理时终止所有回信转场、打字机与缩略图动画。 */
        void cancelReplyAnimations(){
            replyToken++;
            replyState = REPLY_IDLE;
            replyOffsetActive = false;
            thumbSlideActive = false;
            thumbSlideDone = null;
            thumbClickable = false;
            for(int i = 0; i < thumbnails.length; i++){
                thumbVisible[i] = false;
                thumbProgress[i] = 0f;
                thumbAlpha[i] = 0f;
            }
            entranceDone = null;
            exitDone = null;
            if(contentTable != null) contentTable.clearActions();
            applyThumbVisual();
        }

        /** 入场：先出现 main-back，再让 main-base 弹起并淡入正文。 */
        void startEntrance(){
            startEntrance(null);
        }

        void startEntrance(Runnable onDone){
            startEntrance(onDone, 1f, false);
        }

        void startEntrance(Runnable onDone, float speedScale){
            startEntrance(onDone, speedScale, false);
        }

        void startEntrance(Runnable onDone, float speedScale, boolean keepBack){
            clearActions();
            entranceSpeedScale = Math.max(0.0001f, speedScale);
            entranceKeepBack = keepBack;
            entranceActive = true;
            exitActive = false;
            exitDone = null;
            entranceDone = onDone;
            entranceTimer = 0f;
            backReveal = keepBack ? 1f : 0f;
            baseReveal = 0f;
            contentReveal = 0f;
            baseScale = DETAIL_BASE_START_SCALE;
            baseParallaxN = 1f;
            applyReveal();
            invalidate();
        }

        /** 反向执行入场：正文淡出、base 缩回并淡出，最后 back 淡出。 */
        void startExit(Runnable onDone){
            startExit(onDone, 1f, false);
        }

        void startExit(Runnable onDone, float speedScale){
            startExit(onDone, speedScale, false);
        }

        void startExit(Runnable onDone, float speedScale, boolean keepBack){
            clearActions();
            exitSpeedScale = Math.max(0.0001f, speedScale);
            exitKeepBack = keepBack;
            entranceActive = false;
            entranceDone = null;
            exitActive = true;
            exitTimer = 0f;
            exitDone = onDone;
            backReveal = 1f;
            baseReveal = 1f;
            contentReveal = 1f;
            baseScale = 1f;
            exitStartParallaxN = baseParallaxN;
            applyReveal();
            invalidate();
        }

        private float mainExitDuration(){
            return mainExitDuration(1f);
        }

        private float mainExitDuration(float speedScale){
            float s = Math.max(0.0001f, speedScale);
            return Math.max(0.0001f, (anim(DETAIL_BASE_POP_DURATION) + anim(DETAIL_BACK_FADE_DURATION)) / s);
        }

        private void animateReplyOffset(float target, float duration){
            if(!replyOffsetActive && Math.abs(replyOffset - target) < 0.00001f) return;
            replyOffsetFrom = replyOffset;
            replyOffsetTo = target;
            replyOffsetElapsed = 0f;
            replyOffsetDuration = Math.max(0.0001f, duration);
            replyOffsetActive = true;
        }

        /** 只要有缩略图出现，就把内容组下移、esc 左移，空出缩略图位置。 */
        private void ensureReplyOffsetShown(){
            if(replyOffsetActive && replyOffsetTo >= 1f) return;
            if(!replyOffsetActive && replyOffset >= 1f) return;
            animateReplyOffset(1f, anim(DETAIL_REPLY_THUMB_ANIM_DURATION));
        }

        private void updateReplyOffset(float delta){
            if(!replyOffsetActive) return;
            replyOffsetElapsed += delta;
            float t = Mathf.clamp(replyOffsetElapsed / replyOffsetDuration, 0f, 1f);
            replyOffset = Mathf.lerp(replyOffsetFrom, replyOffsetTo, Interp.pow2Out.apply(t));
            if(detailButtonLayer != null) detailButtonLayer.setReplyOffset(replyOffset);
            if(t >= 1f){
                replyOffset = replyOffsetTo;
                replyOffsetActive = false;
            }
            invalidate();
        }

        private void applyThumbVisual(){
            if(thumbnails == null) return;
            boolean anyVisible = false;
            int active = replyPage ? THUMB_ORIGINAL : THUMB_REPLY;
            for(int i = 0; i < thumbnails.length; i++){
                DetailThumbnail card = thumbnails[i];
                if(card == null) continue;
                card.visible = thumbVisible[i];
                card.touchable = thumbVisible[i] && thumbClickable && i == active ? Touchable.enabled : Touchable.disabled;
                card.color.a = thumbAlpha[i];
                anyVisible |= thumbVisible[i];
            }
            if(thumbSphere != null){
                thumbSphere.visible = anyVisible;
            }
        }

        private void resetThumb(int index){
            thumbVisible[index] = false;
            thumbProgress[index] = 0f;
            thumbAlpha[index] = 0f;
        }

        /** 除缩略图已完整滑出、当前页空闲且回信已就绪外，缩略图不可点击。 */
        private void maybeEnableThumbClick(){
            if(replyState != REPLY_IDLE || !replyReady || thumbSlideActive) return;
            int active = replyPage ? THUMB_ORIGINAL : THUMB_REPLY;
            if(!thumbVisible[active]) return;
            if(!thumbClickable){
                thumbClickable = true;
                applyThumbVisual();
            }
        }

        /** pow2Out 的反函数：用于从当前滑出进度精确倒放，避免中途切换时跳变。 */
        private static float inversePow2Out(float p){
            p = Mathf.clamp(p, 0f, 1f);
            return 1f - (float)Math.sqrt(Math.max(0f, 1f - p));
        }

        /** 指定缩略图滑出（正向）或滑回（倒放）；reverse 从当前进度镜像收紧，不产生跳变。 */
        private void startThumbSlide(int target, boolean reverse, Runnable onDone){
            startThumbSlide(target, reverse, onDone, 1f);
        }

        private void startThumbSlide(int target, boolean reverse, Runnable onDone, float speedScale){
            thumbSlideTarget = target;
            thumbVisible[target] = true;
            float baseDuration = Math.max(0.0001f, anim(DETAIL_REPLY_THUMB_ANIM_DURATION) / Math.max(0.0001f, speedScale));
            if(!reverse){
                thumbProgress[target] = 0f;
                thumbAlpha[target] = 0f;
                thumbSlideFromTime = 0f;
                thumbSlideDuration = baseDuration;
            }else{
                float p = Mathf.clamp(thumbProgress[target], 0f, 1f);
                thumbAlpha[target] = p;
                thumbSlideFromTime = inversePow2Out(p);
                thumbSlideDuration = Math.max(0.0001f, baseDuration * Math.max(thumbSlideFromTime, 0.0001f));
            }
            thumbSlideReverse = reverse;
            thumbSlideTimer = 0f;
            thumbSlideActive = true;
            thumbSlideDone = onDone;
            if(!reverse) ensureReplyOffsetShown();
            applyThumbVisual();
            invalidate();
        }

        private void updateThumbSlide(float delta){
            if(!thumbSlideActive) return;
            thumbSlideTimer += delta;
            float lin = Mathf.clamp(thumbSlideTimer / thumbSlideDuration, 0f, 1f);
            float forwardTime = thumbSlideReverse ? thumbSlideFromTime * (1f - lin) : lin;
            float eased = Interp.pow2Out.apply(forwardTime);
            thumbProgress[thumbSlideTarget] = eased;
            thumbAlpha[thumbSlideTarget] = eased;
            if(lin >= 1f){
                thumbSlideActive = false;
                thumbProgress[thumbSlideTarget] = thumbSlideReverse ? 0f : 1f;
                thumbAlpha[thumbSlideTarget] = thumbProgress[thumbSlideTarget];
                Runnable cb = thumbSlideDone;
                thumbSlideDone = null;
                if(thumbSlideReverse){
                    thumbVisible[thumbSlideTarget] = false;
                    thumbClickable = false;
                }
                applyThumbVisual();
                invalidate();
                if(!thumbSlideReverse) maybeEnableThumbClick();
                if(cb != null) cb.run();
            }else{
                applyThumbVisual();
                invalidate();
            }
        }

        private void showOriginalContent(){
            contentTable.clearActions();
            contentTable.clearChildren();
            contentTable.top().left();
            buildDetailContent(contentTable, mail, contentWidth);
            contentTable.color.a = contentReveal;
            contentTable.invalidateHierarchy();
            contentPane.setScrollYForce(0f);
        }

        private void showReplyContent(boolean includeBody){
            contentTable.clearActions();
            contentTable.clearChildren();
            contentTable.top().left();
            buildDetailReplyContent(contentTable, mail, contentWidth, includeBody);
            contentTable.color.a = contentReveal;
            contentTable.invalidateHierarchy();
            contentPane.setScrollYForce(0f);
        }

        /** 触发回信：首次回信时 Main 退场（不删除 main-back）并同步下移/esc 左移，随后原文缩略图滑出、Main 入场并打字机写入；已有回信时与点击回信缩略图一致，直接互换到已完成回信页。 */
        void triggerReplyTransition(){
            if(mail.doc == null || !mail.doc.hasReply()) return;
            if(replyState != REPLY_IDLE || replyPage) return;
            if(replyReady){
                requestSwitchToReply();
                return;
            }
            // 触发回信后回信按钮进入“启用但置灰”状态，打字完成后再解除并弹起。
            if(detailButtonLayer != null) detailButtonLayer.setReplyPending(true);
            final int token = ++replyToken;
            replyState = REPLY_TO_REPLY_EXIT;
            thumbClickable = false;
            applyThumbVisual();
            animateReplyOffset(1f, mainExitDuration());
            // 占位邮件原文缩略图在按下回信键时立即开始生成并播放滑出入场，与 Main 退场并行。
            startThumbSlide(THUMB_ORIGINAL, false, null);
            startExit(() -> {
                if(token != replyToken || replyState != REPLY_TO_REPLY_EXIT) return;
                showReplyContent(false);
                replyPage = true;
                thumbClickable = false;
                resetThumb(THUMB_REPLY);
                replyState = REPLY_TO_REPLY_ENTER;
                startEntrance(() -> {
                    if(token != replyToken || replyState != REPLY_TO_REPLY_ENTER) return;
                    startReplyTyping(token);
                }, 1f, true);
                applyThumbVisual();
            }, 1f, true);
        }

        /** 原信页点击回信缩略图（或已有回信时点回信键）：回信缩略图倒放滑回，Main 退场后进入已完成回信页，同时原文缩略图滑出。 */
        private void requestSwitchToReply(){
            requestSwitchToReply(null, false);
        }

        /** 在原信页触发发信：切到回信页的过程中调用回调（用于同时显示“已发送”并写入存档）。 */
        void requestSwitchToReplyForSend(Runnable onArrivedAtReplyPage){
            requestSwitchToReply(onArrivedAtReplyPage, true);
        }

        private void requestSwitchToReply(Runnable onArrivedAtReplyPage, boolean sentOnArrival){
            if(replyState != REPLY_IDLE || replyPage || !replyReady) return;
            final int token = ++replyToken;
            replyState = REPLY_TO_REPLY_EXIT;
            thumbClickable = false;
            applyThumbVisual();
            animateReplyOffset(1f, mainExitDuration());
            final int[] remaining = {1};
            Runnable step = () -> {
                if(--remaining[0] != 0) return;
                if(token != replyToken || replyState != REPLY_TO_REPLY_EXIT) return;
                thumbClickable = false;
                resetThumb(THUMB_REPLY);
                replyPage = true;
                replyState = REPLY_TO_REPLY_ENTER;
                if(sentOnArrival){
                    if(onArrivedAtReplyPage != null) onArrivedAtReplyPage.run();
                }else{
                    showReplyContent(true);
                }
                applyThumbVisual();
                startEntrance(() -> {
                    if(token != replyToken || replyState != REPLY_TO_REPLY_ENTER) return;
                    replyState = REPLY_IDLE;
                    if(detailButtonLayer != null) detailButtonLayer.setRightSendMode();
                    maybeEnableThumbClick();
                }, DETAIL_REPLY_SWITCH_SPEED, true);
                // 目标回信页上方滑出原文缩略图，与 Main 入场同步
                startThumbSlide(THUMB_ORIGINAL, false, null, DETAIL_REPLY_SWITCH_SPEED);
            };
            if(thumbVisible[THUMB_REPLY]){
                remaining[0]++;
                startThumbSlide(THUMB_REPLY, true, step, DETAIL_REPLY_SWITCH_SPEED);
            }
            startExit(step, DETAIL_REPLY_SWITCH_SPEED, true);
        }

        /** 详情页首次入场结束后：若该信已有回信，在原信页上方滑出回信缩略图，供点击互换到回信页。 */
        void onInitialEntranceDone(){
            if(replyState != REPLY_IDLE || replyPage || !replyReady) return;
            if(!thumbVisible[THUMB_REPLY]){
                startThumbSlide(THUMB_REPLY, false, null);
            }
        }

        private void startReplyTyping(int token){
            if(token != replyToken || replyState != REPLY_TO_REPLY_ENTER) return;
            replyState = REPLY_TYPING;
            String text = replyTextOf(mail);
            if(text.isEmpty()){
                finishReplyTyping(token);
                return;
            }
            final float innerWidth = Math.max(80f, contentWidth - 16f);
            Label[] typedRef = {null};
            float speed = mail.doc != null && mail.doc.replySpeed > 0 ? mail.doc.replySpeed : 60f;
            Label typed = TriDrawIcon.typewriter(contentTable, text, speed, Align.topLeft, () -> {
                if(token != replyToken || replyState != REPLY_TYPING) return;
                contentTable.row();
                contentTable.add(typedRef[0]).width(innerWidth).left().top().pad(4f, 8f, 8f, 8f).row();
                contentTable.invalidateHierarchy();
            }, () -> finishReplyTyping(token));
            typedRef[0] = typed;
        }

        private void finishReplyTyping(int token){
            if(token != replyToken || replyState != REPLY_TYPING) return;
            replyReady = true;
            replyState = REPLY_IDLE;
            if(detailButtonLayer != null){
                detailButtonLayer.setReplyPending(false);
                detailButtonLayer.setRightSendMode();
            }
            maybeEnableThumbClick();
        }

        /** 点击原文缩略图：原文缩略图按滑出动画倒放滑回并淡出，Main 退场/入场切回原信页；随后原信页上方滑出回信缩略图，完成互换。 */
        private void requestReturnToOriginal(){
            if(replyState != REPLY_IDLE || !replyPage || !thumbClickable || !replyReady) return;
            final int token = ++replyToken;
            replyState = REPLY_TO_ORIGINAL_EXIT;
            thumbClickable = false;
            applyThumbVisual();
            // 原信页仍有回信缩略图，整体下移/esc 外移保持不动。
            final int[] remaining = {2};
            Runnable step = () -> {
                if(--remaining[0] != 0) return;
                if(token != replyToken || replyState != REPLY_TO_ORIGINAL_EXIT) return;
                replyPage = false;
                thumbClickable = false;
                resetThumb(THUMB_ORIGINAL);
                applyThumbVisual();
                showOriginalContent();
                if(detailButtonLayer != null){
                    detailButtonLayer.setReplyPending(false);
                    detailButtonLayer.setRightReplyMode();
                }
                replyState = REPLY_TO_ORIGINAL_ENTER;
                startEntrance(() -> {
                    if(token != replyToken || replyState != REPLY_TO_ORIGINAL_ENTER) return;
                    replyState = REPLY_IDLE;
                    maybeEnableThumbClick();
                }, DETAIL_REPLY_SWITCH_SPEED, true);
                // 原信页上方滑出回信缩略图，与 Main 入场同步
                startThumbSlide(THUMB_REPLY, false, null, DETAIL_REPLY_SWITCH_SPEED);
            };
            startExit(step, DETAIL_REPLY_SWITCH_SPEED, true);
            startThumbSlide(THUMB_ORIGINAL, true, step, DETAIL_REPLY_SWITCH_SPEED);
        }

        /** 回信页发信后的短暂反馈：先显示“已发送”，随后恢复完整回信内容。 */
        void onReplySent(){
            if(!replyPage) return;
            replyReady = true;
            final int token = replyToken;
            contentTable.clearActions();
            contentTable.clearChildren();
            contentTable.top().left();
            float innerWidth = Math.max(80f, contentWidth - 16f);
            float padTop = Math.max(80f, contentH * 0.32f);
            contentTable.add("[accent]" + bundle("tri.mail.sent")).width(innerWidth).padTop(padTop);
            contentTable.invalidateHierarchy();
            contentPane.setScrollYForce(0f);
            Time.runTask(anim(DETAIL_REPLY_SENT_DURATION) * 60f, () -> {
                if(token != replyToken || !replyPage || replyState != REPLY_IDLE) return;
                if(detailFrameLayer != DetailFrameLayer.this) return;
                showReplyContent(true);
            });
        }

        private void applyReveal(){
            back.setColor(CARD_BG_COLOR.r, CARD_BG_COLOR.g, CARD_BG_COLOR.b, BUTTON_BACK_ALPHA * backReveal);
            base.setColor(1f, 1f, 1f, baseReveal);
            contentTable.color.a = contentReveal;
            contentPane.color.a = contentReveal;
            // 自动生成的天球层：back 位于 z=0，base 与正文共用同一个三维块深度 H = D*(n-1)/n * 拔高倍数；
            // 三层统一使用基础强度 i，鼠标在屏幕正中心时由 planeZ 的透视投影抬起 base 与正文。
            backLayer.setStrengthMultiplier(SPHERE_EFFECT_I);
            baseLayer.setStrengthMultiplier(SPHERE_EFFECT_I);
            contentSphere.setStrengthMultiplier(SPHERE_EFFECT_I);
            float mainBlockHeight = 0f;
            if(baseParallaxN > 1.00001f){
                mainBlockHeight = sphereCameraDistance() * (baseParallaxN - 1f) / baseParallaxN
                    * DETAIL_MAIN_BLOCK_HEIGHT_GAIN;
            }
            baseLayer.setPlaneZ(mainBlockHeight);
            contentSphere.setPlaneZ(mainBlockHeight);
        }

        private void updateExit(float delta){
            exitTimer += delta;
            float speed = Math.max(0.0001f, exitSpeedScale);
            float popDuration = Math.max(0.0001f, anim(DETAIL_BASE_POP_DURATION) / speed);
            float contentDuration = Math.max(0.0001f, anim(DETAIL_CONTENT_FADE_DURATION) / speed);
            float backFade = Math.max(0.0001f, anim(DETAIL_BACK_FADE_DURATION) / speed);

            float p = Mathf.clamp(exitTimer / popDuration, 0f, 1f);
            // 几何收回仍使用先快后慢的三维块缓动；透明度改为直线线性渐隐。
            float eased = Interp.pow3Out.apply(p);
            baseScale = 1f;
            baseParallaxN = Mathf.lerp(exitStartParallaxN, 1f, eased);
            baseReveal = 1f - p;
            contentReveal = 1f - Mathf.clamp(exitTimer / contentDuration, 0f, 1f);

            float backT = Mathf.clamp((exitTimer - popDuration) / backFade, 0f, 1f);
            backReveal = exitKeepBack ? 1f : 1f - backT;
            applyReveal();
            invalidate();

            if(exitTimer >= popDuration + backFade){
                exitActive = false;
                backReveal = exitKeepBack ? 1f : 0f;
                baseReveal = 0f;
                contentReveal = 0f;
                baseScale = DETAIL_BASE_START_SCALE;
                baseParallaxN = 1f;
                applyReveal();
                Runnable callback = exitDone;
                exitDone = null;
                if(callback != null) callback.run();
            }
        }

        @Override
        public void act(float delta){
            super.act(delta);
            updateReplyOffset(delta);
            updateThumbSlide(delta);
            if(exitActive){
                updateExit(delta);
                return;
            }
            if(!entranceActive) return;
            float speed = Math.max(0.0001f, entranceSpeedScale);
            entranceTimer += delta;
            float backFadeDuration = Math.max(0.0001f, anim(DETAIL_BACK_FADE_DURATION) / speed);
            float baseDelay = anim(DETAIL_BASE_DELAY) / speed;
            float basePopDuration = Math.max(0.0001f, anim(DETAIL_BASE_POP_DURATION) / speed);
            float contentFadeDuration = Math.max(0.0001f, anim(DETAIL_CONTENT_FADE_DURATION) / speed);
            float backT = Mathf.clamp(entranceTimer / backFadeDuration, 0f, 1f);
            backReveal = entranceKeepBack ? 1f : Interp.pow2Out.apply(backT);
            if(entranceKeepBack) backT = 1f;

            float baseTime = entranceTimer - baseDelay;
            float baseT = Mathf.clamp(baseTime / basePopDuration, 0f, 1f);
            float baseEased = Interp.pow3Out.apply(baseT);
            baseScale = Mathf.lerp(DETAIL_BASE_START_SCALE, 1f, baseEased);
            baseParallaxN = Mathf.lerp(1f, BUTTON_REST_N, baseEased);
            baseReveal = Mathf.clamp(baseT * 3f, 0f, 1f);

            float contentTime = baseTime - basePopDuration * 0.35f;
            float contentT = Mathf.clamp(contentTime / contentFadeDuration, 0f, 1f);
            contentReveal = Interp.pow2Out.apply(contentT);
            applyReveal();
            invalidate();
            if(backT >= 1f && baseT >= 1f && contentT >= 1f){
                entranceActive = false;
                backReveal = 1f;
                baseReveal = 1f;
                contentReveal = 1f;
                baseScale = 1f;
                baseParallaxN = BUTTON_REST_N;
                applyReveal();
                Runnable callback = entranceDone;
                entranceDone = null;
                if(callback != null) callback.run();
            }
        }

        @Override
        public void layout(){
            float sw = Core.graphics.getWidth(), sh = Core.graphics.getHeight();
            if(sw <= 0f || sh <= 0f) return;
            float scale = Math.min(sw / DETAIL_REF_WIDTH, sh / DETAIL_REF_HEIGHT);
            float offX = (sw - DETAIL_REF_WIDTH * scale) / 2f;
            float offY = (sh - DETAIL_REF_HEIGHT * scale) / 2f;
            boolean mapped = getScene() != null;
            float downRef = DETAIL_PAGE_DOWN_OFFSET_REF + replyOffset * DETAIL_REPLY_DOWN_OFFSET_REF;
            backLayer.setBounds(0f, 0f, getWidth(), getHeight());
            baseLayer.setBounds(0f, 0f, getWidth(), getHeight());
            contentSphere.setBounds(0f, 0f, getWidth(), getHeight());
            thumbSphere.setBounds(0f, 0f, getWidth(), getHeight());

            tmp.set(offX + DETAIL_MAIN_RECT[0] * scale,
                offY + (DETAIL_REF_HEIGHT - (DETAIL_MAIN_RECT[1] + downRef) - DETAIL_MAIN_RECT[3]) * scale);
            if(mapped) stageToLocalCoordinates(tmp);
            mainX = tmp.x;
            mainY = tmp.y;
            mainW = DETAIL_MAIN_RECT[2] * scale;
            mainH = DETAIL_MAIN_RECT[3] * scale;
            back.setBounds(mainX, mainY, mainW, mainH);

            // 主框组内不再做 base/正文的默认二维径向偏移：二者中心与 back 重合在同一主框中心，
            // 抬升后的位置与大小差完全由三维块深度 H 的透视投影产生。
            tmp.set(offX + (DETAIL_MAIN_RECT[0] + DETAIL_MAIN_RECT[2] / 2f) * scale,
                offY + (DETAIL_REF_HEIGHT - (DETAIL_MAIN_RECT[1] + downRef + DETAIL_MAIN_RECT[3] / 2f)) * scale);
            if(mapped) stageToLocalCoordinates(tmp);
            float centerX = tmp.x, centerY = tmp.y;

            float cx = centerX, cy = centerY;
            float bw = mainW * baseScale, bh = mainH * baseScale;
            base.setBounds(cx - bw / 2f, cy - bh / 2f, bw, bh);

            tmp.set(offX + (DETAIL_MAIN_RECT[0] + DETAIL_CONTENT_OFFSET_X) * scale,
                offY + (DETAIL_REF_HEIGHT - (DETAIL_MAIN_RECT[1] + downRef + DETAIL_CONTENT_OFFSET_Y + DETAIL_CONTENT_HEIGHT_REF)) * scale);
            if(mapped) stageToLocalCoordinates(tmp);
            // 正文与 base 处于同一个三维块平面，世界坐标保持原主框内排版，投影后自然一起抬起
            contentX = tmp.x;
            contentY = tmp.y;
            contentW = DETAIL_CONTENT_WIDTH_REF * scale;
            contentH = DETAIL_CONTENT_HEIGHT_REF * scale;
            contentPane.setBounds(contentX, contentY, contentW, contentH);

            // 原信/回信缩略图同一尺寸与位置：高度与主页面信件缩略卡一致、宽度为它的 2/3；
            // 起点位于 main 内上边沿附近，终点位于 main 上方固定间距处（水平居中）。
            float thumbW = DETAIL_REPLY_THUMB_WIDTH;
            float thumbH = DETAIL_REPLY_THUMB_HEIGHT;
            float centerXThumb = mainX + mainW / 2f;
            float mainTop = mainY + mainH;
            float startCenterY = mainTop - DETAIL_REPLY_THUMB_START_INSET_REF * scale - thumbH / 2f;
            float targetCenterY = mainTop + DETAIL_REPLY_THUMB_GAP_REF * scale + thumbH / 2f;
            for(int i = 0; i < thumbnails.length; i++){
                float thumbCenterY = Mathf.lerp(startCenterY, targetCenterY, thumbProgress[i]);
                thumbnails[i].setBounds(centerXThumb - thumbW / 2f, thumbCenterY - thumbH / 2f, thumbW, thumbH);
            }
        }

        /** 详情页缩略卡片：沿用收件箱卡片样式（标题、发件人、分割线、摘要）；原文/回信缩略图共用布局，仅内容不同。 */
        private static class DetailThumbnail extends Table{
            final Cell<?> subjectCell;
            final Cell<?> senderCell;
            final Cell<?> summaryCell;

            DetailThumbnail(String subjectText, String senderText, String summaryText){
                setTransform(true);
                setOrigin(Align.center);
                top().left();
                background(cardBackground());
                setColor(1f, 1f, 1f, 0f);
                touchable = Touchable.disabled;

                Label subject = new Label("[accent]" + (subjectText == null ? "" : subjectText));
                subject.setEllipsis(true);
                subject.setAlignment(Align.topLeft);
                subjectCell = add(subject).top().left().width(1f).height(24f).padLeft(20f).padRight(20f).padTop(12f);
                subjectCell.row();

                Label sender = new Label("[accent]" + (senderText == null ? "" : senderText));
                sender.setEllipsis(true);
                sender.setAlignment(Align.topLeft);
                senderCell = add(sender).top().left().width(1f).height(26f).padLeft(20f).padRight(20f);
                senderCell.row();

                add(divider()).growX().height(DIVIDER_THICKNESS).padLeft(20f).padRight(20f).row();

                Label summary = new Label(summaryText == null ? "" : summaryText);
                summary.setEllipsis(true);
                summary.setAlignment(Align.topLeft);
                summaryCell = add(summary).top().left().width(1f).height(40f).padLeft(20f).padRight(20f).padBottom(12f);
            }

            @Override
            protected void sizeChanged(){
                super.sizeChanged();
                float innerW = Math.max(0f, getWidth() - 40f);
                if(subjectCell != null){
                    subjectCell.width(innerW);
                    senderCell.width(innerW);
                    summaryCell.width(innerW);
                }
            }
        }
    }

    /** 详情页四个按键：esc + 下左/中/右；状态由信件是否具备接收附件/回信能力决定。 */
    private static class DetailButtonLayer extends WidgetGroup{
        final TriMail mail;
        final SideButton esc, left, middle, right;
        /** 当前信件实际可点击的“领取附件”按钮（无附件时为 null）；领取成功后进入置灰/禁用状态。 */
        final SideButton receiveButton;
        final SideButton[] buttons = new SideButton[4];
        final float[][] rects = {DETAIL_ESC_RECT, DETAIL_LEFT_RECT, DETAIL_MIDDLE_RECT, DETAIL_RIGHT_RECT};
        final Vec2 tmp = new Vec2();
        /** 当前整体处于缩略图布局的进度：0=常规位置，1=下移 50、esc 再左移 200。 */
        float replyOffset;

        DetailButtonLayer(TriMail mail, boolean hasAttach, boolean hasReply){
            this.mail = mail;
            touchable = Touchable.childrenOnly;
            Runnable readAction = guarded(() -> {
                TriInbox.markRead(mail);
                TriInbox.markReadBtnClicked(mail);
                requestCloseDetail();
            });
            Runnable receiveAction = guarded(() -> {
                if(!TriInbox.attachmentCollected(mail)){
                    if(TriInbox.collectAttachment(mail)){
                        refreshReadState();
                        showAttachmentReceipt(mail);
                        disableReceiveButton();
                    }
                }
            });
            Runnable replyAction = guarded(this::triggerReply);

            esc = detailButton("esc", "esc", "d-esc-back", "d-esc-bottom", "d-esc-ui", null,
                TriMailDialog::requestCloseDetail, false);
            esc.setSphereEffectScale(DETAIL_ESC_SPHERE_EFFECT_SCALE);

            if(!hasAttach && !hasReply){
                left = detailButton("left", "left", "d-left-back", "d-left", "d-left-ui", null,
                    readAction, true);
                middle = detailButton("middle", "middle", "d-middle-back", "d-middle-bottom", "d-middle-ui-1", null,
                    readAction, false);
                right = detailButton("right", "right", "d-right-back", "d-right-bottom", "d-right-ui-1", null,
                    replyAction, true);
            }else if(hasAttach && !hasReply){
                left = detailButton("left", "left", "d-left-back", "d-left", "d-left-ui", null,
                    readAction, false);
                middle = detailButton("middle", "middle", "d-middle-back", "d-middle-bottom", "d-middle-ui-1", null,
                    receiveAction, true);
                right = detailButton("right", "right", "d-right-back", "d-right-bottom", "d-right-ui-2-base",
                    "d-right-ui-2-back", receiveAction, false);
            }else if(!hasAttach){
                left = detailButton("left", "left", "d-left-back", "d-left", "d-left-ui", null,
                    readAction, false);
                middle = detailButton("middle", "middle", "d-middle-back", "d-middle-bottom", "d-middle-ui-1", null,
                    replyAction, true);
                right = detailButton("right", "right", "d-right-back", "d-right-bottom", "d-right-ui-1", null,
                    replyAction, false);
            }else{
                // 三个行为都有：左键已读、中键接收附件、右键回信
                left = detailButton("left", "left", "d-left-back", "d-left", "d-left-ui", null,
                    readAction, false);
                middle = detailButton("middle", "middle", "d-middle-back", "d-middle-bottom", "d-middle-ui-2", null,
                    receiveAction, false);
                right = detailButton("right", "right", "d-right-back", "d-right-bottom", "d-right-ui-1", null,
                    replyAction, false);
            }

            buttons[0] = esc;
            buttons[1] = left;
            buttons[2] = middle;
            buttons[3] = right;
            // 仅有附件时领取入口在右键（中键为 nosignal），附件+回信同时存在时入口在中键。
            receiveButton = hasAttach ? (hasReply ? middle : right) : null;
            if(receiveButton != null && TriInbox.attachmentCollected(mail)){
                receiveButton.setDisabled(true);
            }
            for(SideButton button : buttons){
                // 外层 buttonGroupSphere 已关闭统一命中反算，每个详情按钮按各自强度自行反算
                button.selfHitTransform = true;
                addChild(button);
            }
        }

        private Runnable guarded(Runnable action){
            return () -> {
                if(detailFrameLayer != null && detailFrameLayer.isReplyBusy()) return;
                action.run();
            };
        }

        private void triggerReply(){
            if(detailFrameLayer == null) return;
            if(detailFrameLayer.isReplyReady() && !TriInbox.isReplied(mail)){
                sendReplyFromButton(mail);
                return;
            }
            detailFrameLayer.triggerReplyTransition();
        }

        /** 领取附件成功后把对应按钮置为“置灰/禁用状态”：不可再点击，m/n 停在启用状态值，整体透明度降低。 */
        void disableReceiveButton(){
            if(receiveButton != null) receiveButton.setDisabled(true);
        }

        /** 回信打字期间右键置灰但保持启用；打完字解除置灰并弹起，bottom 透明度恢复 1。 */
        void setReplyPending(boolean pending){
            right.setDimmed(pending);
        }

        /** 回到来信详情页后，右键恢复“回信”行为（已有回信时再次点击直接进入已完成回信页）。 */
        void setRightReplyMode(){
            right.setAction(guarded(this::triggerReply));
        }

        /** 回信内容播放完成后，右键由“回信”改为“发信”。 */
        void setRightSendMode(){
            right.setAction(guarded(() -> sendReplyFromButton(mail)));
        }

        void setReplyOffset(float value){
            if(Math.abs(replyOffset - value) < 0.00001f) return;
            replyOffset = value;
            invalidate();
        }

        private static SideButton detailButton(String key, String folder, String backFile, String bottomFile,
                                               String uiFile, String uiBackFile, Runnable action, boolean noSignal){
            String root = "Tmail/detals/" + folder + "/";
            SideButton button = new SideButton("detail-" + key, "detail/" + key, root + backFile,
                root + backFile, root + bottomFile, root + uiFile,
                uiBackFile != null ? root + uiBackFile : null, action);
            button.setNoSignal(noSignal);
            return button;
        }

        void startEntrance(){
            clearActions();
            esc.startEntrance(anim(0.16f));
            left.startEntrance(anim(0.22f));
            middle.startEntrance(anim(0.28f));
            right.startEntrance(anim(0.22f));
        }

        /** 反向执行详情按钮入场：按原入场时间线的反向错峰退场。 */
        void startExitReverse(Runnable onDone){
            clearActions();
            float[] delays = {0.16f, 0.22f, 0.28f, 0.22f};
            float maxDelay = 0f, minDelay = Float.MAX_VALUE;
            for(float d : delays){
                maxDelay = Math.max(maxDelay, d);
                minDelay = Math.min(minDelay, d);
            }
            SideButton[] ordered = {esc, left, middle, right};
            float total = 0f;
            for(int i = 0; i < ordered.length; i++){
                float delay = anim(maxDelay - delays[i]);
                ordered[i].startExit(delay, true);
                total = Math.max(total, delay + anim(BUTTON_ENTRANCE_POP_DURATION) + anim(BUTTON_ENTRANCE_FADE_DURATION));
            }
            addAction(Actions.sequence(Actions.delay(total), Actions.run(() -> {
                if(onDone != null) onDone.run();
            })));
        }

        /** 详情按钮反向退场总时长，用于同步详情页整体渐隐。 */
        float exitTotalDuration(){
            float[] delays = {0.16f, 0.22f, 0.28f, 0.22f};
            float maxDelay = 0f, minDelay = Float.MAX_VALUE;
            for(float d : delays){
                maxDelay = Math.max(maxDelay, d);
                minDelay = Math.min(minDelay, d);
            }
            return anim(maxDelay - minDelay) + anim(BUTTON_ENTRANCE_POP_DURATION) + anim(BUTTON_ENTRANCE_FADE_DURATION);
        }

        @Override
        public void layout(){
            float sw = Core.graphics.getWidth(), sh = Core.graphics.getHeight();
            if(sw <= 0f || sh <= 0f) return;
            float scale = Math.min(sw / DETAIL_REF_WIDTH, sh / DETAIL_REF_HEIGHT);
            float offX = (sw - DETAIL_REF_WIDTH * scale) / 2f;
            float offY = (sh - DETAIL_REF_HEIGHT * scale) / 2f;
            boolean mapped = getScene() != null;
            float downRef = DETAIL_PAGE_DOWN_OFFSET_REF + replyOffset * DETAIL_REPLY_DOWN_OFFSET_REF;
            float escLeftRef = replyOffset * DETAIL_REPLY_ESC_LEFT_OFFSET_REF;
            for(int i = 0; i < buttons.length; i++){
                float[] r = rects[i];
                float xRef = r[0] - (i == 0 ? escLeftRef : 0f);
                tmp.set(offX + xRef * scale, offY + (DETAIL_REF_HEIGHT - (r[1] + downRef) - r[3]) * scale);
                if(mapped) stageToLocalCoordinates(tmp);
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