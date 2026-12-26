package triangle.black.TMail;

import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.Lines;
import arc.math.Interp;
import arc.math.Mathf;
import arc.scene.event.Touchable;
import arc.scene.ui.Label;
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

    /** 点阵创建时刻（真实毫秒），保证第一轮从最左点立即开始弹跳。 */
    private final long startMs = Time.millis();
    /** 进度线下方的静态状态文字：进行中与完成后的结果文字均使用纯白 #FFFFFF，完成后原地替换文案。 */
    private final Label statusLabel;

    TmailRefreshDotsOverlay(){
        touchable = Touchable.disabled;
        statusLabel = new Label(TriMailDialog.bundle("tri.mail.refreshingLatest"),
                new Label.LabelStyle(Styles.defaultt.font, Color.valueOf("FFFFFF")));
        statusLabel.setAlignment(Align.center);
        statusLabel.touchable = Touchable.disabled;
        addChild(statusLabel);
    }

    /** 刷新完成：用“获取成功 / 获取失败”原地替换正在获取提示，并保持纯白字色，不做额外动效。 */
    void showRefreshResult(boolean success){
        statusLabel.setText(TriMailDialog.bundle(success ? "tri.mail.refreshSuccess" : "tri.mail.refreshFailedShort"));
    }

    /** 把提示文字摆到进度线正下方并水平居中。 */
    private void layoutStatusLabel(float width, float height){
        float prefW = statusLabel.getPrefWidth();
        float prefH = statusLabel.getPrefHeight();
        statusLabel.setSize(prefW, prefH);
        float lineTopY = height / 2f - PROGRESS_LINE_BELOW;
        statusLabel.setPosition((width - prefW) / 2f, lineTopY - PROGRESS_TEXT_GAP - prefH);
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

        // 下载进度：manifest 完成占 10%，其余 90% 按信件完成数推进。
        float progress = Mathf.clamp(TriModInfo.refreshProgress(), 0f, 1f);
        int raisedCount = Mathf.clamp((int)(progress * count), 0, count);

        // 逐点弹跳：与旧刷新文字一致，先短促弹起，再用 bounceOut 阻尼落回。
        float span = Math.max(0f, count - 1f);
        float cycleDuration = BOUNCE_DURATION + (count > 1 ? BOUNCE_STAGGER_SPAN : 0f) + BOUNCE_REST;
        float cycleTime = ((Time.millis() - startMs) / 1000f) % cycleDuration;

        // 点阵下方第二进度载体：透明度 0.7 的水平线，从左向右随下载进度延长（覆盖整行圆点宽度）。
        float lineLength = rowLength * progress;
        if(lineLength > 0.01f){
            float lineStartX = firstX - radius;
            float lineY = centerY - PROGRESS_LINE_BELOW;
            Draw.color(1f, 1f, 1f, PROGRESS_LINE_ALPHA);
            Lines.stroke(PROGRESS_LINE_THICKNESS);
            Lines.line(lineStartX, lineY, lineStartX + lineLength, lineY);
        }

        Draw.color(1f, 1f, 1f, 1f);
        for(int i = 0; i < count; i++){
            float delay = count > 1 ? (i / span) * BOUNCE_STAGGER_SPAN : 0f;
            float elapsed = cycleTime - delay;
            float bounce = 0f;
            if(elapsed >= 0f && elapsed <= BOUNCE_DURATION){
                float t = elapsed / BOUNCE_DURATION;
                if(t < BOUNCE_RISE_RATIO){
                    bounce = BOUNCE_HEIGHT * Interp.pow2Out.apply(t / BOUNCE_RISE_RATIO);
                }else{
                    bounce = BOUNCE_HEIGHT * (1f - Interp.bounceOut.apply(
                            (t - BOUNCE_RISE_RATIO) / (1f - BOUNCE_RISE_RATIO)));
                }
            }

            // 左侧已下载部分的点基准位置整体向上抬高一档，右侧未下载点仍在平衡线。
            float baseY = centerY + (i < raisedCount ? PROGRESS_LIFT_HEIGHT : 0f);
            Fill.circle(firstX + i * DOT_PITCH, baseY + bounce, radius);
        }

        Draw.color(oldR, oldG, oldB, oldA);

        // 绘制子元素：进度线下方的静态提示文字（位置直接按当前宽高计算，不参与弹跳）。
        layoutStatusLabel(w, h);
        super.draw();
    }
}