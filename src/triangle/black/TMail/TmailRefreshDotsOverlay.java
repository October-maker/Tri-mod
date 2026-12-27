package triangle.black.TMail;

import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.Lines;
import arc.math.Interp;
import arc.math.Mathf;
import arc.scene.event.Touchable;
import arc.scene.ui.Label;
import arc.scene.ui.layout.Table;
import arc.scene.ui.layout.WidgetGroup;
import arc.util.Align;
import arc.util.Time;
import mindustry.ui.Styles;

/**
 * 刷新加载时的中央点阵：一行直径 7px 的白色圆点，点列长度由 ROW_LENGTH_FACTOR 控制。
 *
 * <p>同时承担两个职责：
 * <ul>
 *   <li><b>弹跳加载动画</b>：复用旧刷新文字的跳动节奏——每个点短促弹起后按 bounceOut 阻尼落回，
 *       相邻点从左到右依次延迟，形成连续的弹跳波并循环播放。</li>
 *   <li><b>点阵 / 文字入场</b>：进入刷新加载界面后先等待 0.15 秒，再用 0.3 秒把进度线、圆点与提示文字
 *       从左到右依次显示；弹跳从显示开始时开始计时。</li>
 *   <li><b>下载进度条</b>：按当前下载百分比把左侧已完成部分的圆点基准位置整体抬高
 *       PROGRESS_LIFT_HEIGHT（阶梯状进度条），未完成部分留在平衡线上；弹跳叠加在各自基准位置上。
 *       点阵下方另有一条透明度 0.7 的水平线，从左向右随下载进度延长，作为进度条的第二载体；
 *       进度线下方居中显示原来的“正在获取最新模组资讯”提示文字，不做任何动效；
 *       刷新完成时由获取成功/失败结果文字原地替换，并使用纯白 #FFFFFF。</li>
 * </ul>
 */
final class TmailRefreshDotsOverlay extends WidgetGroup{

    /** 圆点直径（像素），与 line 贴图线条粗细一致。 */
    private static final float DOT_DIAMETER = 7f;
    /** 相邻圆点圆心间距（像素）。 */
    private static final float DOT_PITCH = 14f;
    /** 点列长度相对 line 曲线可见范围的比例。 */
    private static final float ROW_LENGTH_FACTOR = 0.7f;

    // ===== 旧刷新文字同款跳动参数 =====
    /** 单个圆点完整弹跳时长（秒）。 */
    private static final float BOUNCE_DURATION = 0.7f;
    /** 单点从基准位置弹到最高点的时间占比。 */
    private static final float BOUNCE_RISE_RATIO = 0.25f;
    /** 弹起高度（像素）。 */
    private static final float BOUNCE_HEIGHT = 25f;
    /** 从最左点到最后一点的启动时间差（秒）；按点序在整行上均匀铺开。 */
    private static final float BOUNCE_STAGGER_SPAN = 1.1f;
    /** 整轮弹跳结束后的静止时间（秒），随后从头循环。 */
    private static final float BOUNCE_REST = 0.3f;

    // ===== 点阵 / 文字从左到右依次显示 =====
    /** 进入刷新加载界面后，等待多久再开始从左到右显示（秒）。 */
    private static final float REVEAL_DELAY = 0.15f;
    /** 点阵、进度线与提示文案从左到右显示的总时长（秒）。 */
    private static final float REVEAL_DURATION = 0.3f;
    /** 单个圆点淡入时长占总显示时长的比例，用于让相邻圆点平滑接力。 */
    private static final float DOT_REVEAL_FADE_RATIO = 0.07f;

    // ===== 下载进度条参数 =====
    /** 已下载部分的圆点基准位置向上抬高的像素。 */
    private static final float PROGRESS_LIFT_HEIGHT = 14f;
    /** 点阵下方进度线的透明度。 */
    private static final float PROGRESS_LINE_ALPHA = 0.7f;
    /** 点阵下方进度线的线宽（像素）。 */
    private static final float PROGRESS_LINE_THICKNESS = 5f;
    /** 进度线位于点阵平衡位置下方的距离（像素）。 */
    private static final float PROGRESS_LINE_BELOW = 18f;
    /** 提示文字顶部与进度线之间的间距（像素）。 */
    private static final float PROGRESS_TEXT_GAP = 12f;

    /** 点阵创建时刻（真实毫秒）；本次加载的点阵/文字显示动画与弹跳都以此为计时基准。 */
    private final long startMs = Time.millis();
    /** 提示文字外层裁剪容器：宽度由 0 增长到完整宽度，实现文字从左到右显示。 */
    private final Table statusReveal;
    /** 进度线下方的静态状态文字：进行中与完成后的结果文字均使用纯白 #FFFFFF，完成后原地替换文案。 */
    private final Label statusLabel;

    TmailRefreshDotsOverlay(){
        touchable = Touchable.disabled;
        statusLabel = new Label(TriMailDialog.bundle("tri.mail.refreshingLatest"),
                new Label.LabelStyle(Styles.defaultt.font, Color.valueOf("FFFFFF")));
        statusLabel.setAlignment(Align.center);
        statusLabel.touchable = Touchable.disabled;
        statusReveal = new Table(){
            @Override
            public void layout(){
                // 不随裁剪容器宽度收缩文字本身，只让外层裁剪框逐步露出完整文案。
                statusLabel.setBounds(0f, 0f, statusLabel.getPrefWidth(), statusLabel.getPrefHeight());
            }
        };
        statusReveal.setClip(true);
        statusReveal.touchable = Touchable.disabled;
        statusReveal.addChild(statusLabel);
        addChild(statusReveal);
    }

    /** 本轮从左到右显示还剩多少秒（包含开始前延迟），供刷新结果移除前等待完整播放。 */
    float revealRemainingSeconds(){
        float elapsed = (Time.millis() - startMs) / 1000f;
        return Mathf.clamp(REVEAL_DELAY + REVEAL_DURATION - elapsed, 0f, REVEAL_DELAY + REVEAL_DURATION);
    }

    /** 刷新完成：用“获取成功 / 获取失败”原地替换正在获取提示，并保持纯白字色，不做额外动效。 */
    void showRefreshResult(boolean success){
        statusLabel.setText(TriMailDialog.bundle(success ? "tri.mail.refreshSuccess" : "tri.mail.refreshFailedShort"));
    }

    /** 把提示文字摆到进度线正下方并水平居中，同时按 reveal 裁剪为从左到右显示。 */
    private void layoutStatusLabel(float width, float height, float reveal){
        float prefW = statusLabel.getPrefWidth();
        float prefH = statusLabel.getPrefHeight();
        float lineTopY = height / 2f - PROGRESS_LINE_BELOW;
        float statusX = (width - prefW) / 2f;
        float statusY = lineTopY - PROGRESS_TEXT_GAP - prefH;
        statusReveal.visible = reveal > 0f;
        statusReveal.setBounds(statusX, statusY, prefW * reveal, prefH);
        statusReveal.invalidate();
    }

    @Override
    public void draw(){
        float w = getWidth(), h = getHeight();
        if(w <= 1f || h <= 1f) return;

        // 点列长度由 line 曲线可见范围与 ROW_LENGTH_FACTOR 决定，整体居中。
        float maxLength = w * TriMailDialog.lineCurveVisibleWidthRatio() * ROW_LENGTH_FACTOR;
        int count = maxLength < DOT_DIAMETER
                ? 1
                : Math.max(1, (int)Math.floor((maxLength - DOT_DIAMETER) / DOT_PITCH) + 1);
        float rowLength = DOT_DIAMETER + (count - 1) * DOT_PITCH;
        float firstX = x + (w - rowLength) / 2f + DOT_DIAMETER / 2f;
        float centerY = y + h / 2f;
        float radius = DOT_DIAMETER / 2f;

        Color old = Draw.getColor();
        float oldR = old.r, oldG = old.g, oldB = old.b, oldA = old.a;

        // 进入刷新加载界面后先停留 REVEAL_DELAY，再在 REVEAL_DURATION 内从左到右显示。
        // 线性推进显示前沿，总时长固定为 0.3 秒；弹跳计时也从显示开始时归零。
        float elapsed = (Time.millis() - startMs) / 1000f;
        float reveal = Mathf.clamp((elapsed - REVEAL_DELAY) / REVEAL_DURATION, 0f, 1f);
        float bounceElapsed = Math.max(0f, elapsed - REVEAL_DELAY);

        // 下载进度：manifest 完成占 10%，其余 90% 按信件完成数推进。
        float progress = Mathf.clamp(TriModInfo.refreshProgress(), 0f, 1f);
        int raisedCount = Mathf.clamp((int)(progress * count), 0, count);

        // 逐点弹跳：与旧刷新文字一致，先短促弹起，再用 bounceOut 阻尼落回。
        float span = Math.max(0f, count - 1f);
        float cycleDuration = BOUNCE_DURATION + (count > 1 ? BOUNCE_STAGGER_SPAN : 0f) + BOUNCE_REST;
        float cycleTime = bounceElapsed % cycleDuration;

        // 点阵下方第二进度载体：透明度 0.7 的水平线，随下载进度和显示前沿一起从左向右延伸。
        float lineLength = Math.min(rowLength * progress, rowLength * reveal);
        if(lineLength > 0.01f){
            float lineStartX = firstX - radius;
            float lineY = centerY - PROGRESS_LINE_BELOW;
            Draw.color(1f, 1f, 1f, PROGRESS_LINE_ALPHA);
            Lines.stroke(PROGRESS_LINE_THICKNESS);
            Lines.line(lineStartX, lineY, lineStartX + lineLength, lineY);
        }

        for(int i = 0; i < count; i++){
            // 圆点按从左到右的顺序淡入，最右点恰好在 reveal=1 时完全显示。
            float appearStart = span > 0f ? (i / span) * (1f - DOT_REVEAL_FADE_RATIO) : 0f;
            float dotAlpha = Mathf.clamp((reveal - appearStart) / DOT_REVEAL_FADE_RATIO, 0f, 1f);
            if(dotAlpha <= 0.001f) continue;

            float delay = count > 1 ? (i / span) * BOUNCE_STAGGER_SPAN : 0f;
            float dotElapsed = cycleTime - delay;
            float bounce = 0f;
            if(dotElapsed >= 0f && dotElapsed <= BOUNCE_DURATION){
                float t = dotElapsed / BOUNCE_DURATION;
                if(t < BOUNCE_RISE_RATIO){
                    bounce = BOUNCE_HEIGHT * Interp.pow2Out.apply(t / BOUNCE_RISE_RATIO);
                }else{
                    bounce = BOUNCE_HEIGHT * (1f - Interp.bounceOut.apply(
                            (t - BOUNCE_RISE_RATIO) / (1f - BOUNCE_RISE_RATIO)));
                }
            }

            // 左侧已下载部分的点基准位置整体向上抬高一档，右侧未下载点仍在平衡线。
            float baseY = centerY + (i < raisedCount ? PROGRESS_LIFT_HEIGHT : 0f);
            Draw.color(1f, 1f, 1f, dotAlpha);
            Fill.circle(firstX + i * DOT_PITCH, baseY + bounce, radius);
        }

        Draw.color(oldR, oldG, oldB, oldA);

        // 绘制子元素：进度线下方的静态提示文字（从左到右逐步露出，不参与弹跳）。
        layoutStatusLabel(w, h, reveal);
        super.draw();
    }
}