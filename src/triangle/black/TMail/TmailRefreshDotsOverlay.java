package triangle.black.TMail;

import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.scene.event.Touchable;
import arc.scene.ui.layout.WidgetGroup;

/**
 * 刷新加载时的中央点列：一行直径 7px 的白色圆点，总长度不超过 line 曲线可见横向范围的一半。
 * 暂不包含动效，仅静态显示；等待后续设计。
 */
final class TmailRefreshDotsOverlay extends WidgetGroup{

    /** 圆点直径（像素），与 line 贴图线条粗细一致。 */
    private static final float DOT_DIAMETER = 7f;
    /** 相邻圆点圆心间距（像素）：直径 7 + 间隙 7。 */
    private static final float DOT_PITCH = DOT_DIAMETER * 2f;
    /** 点列长度相对 line 曲线可见范围的比例（砍半）。 */
    private static final float ROW_LENGTH_FACTOR = 0.5f;

    TmailRefreshDotsOverlay(){
        touchable = Touchable.disabled;
    }

    @Override
    public void draw(){
        float w = getWidth(), h = getHeight();
        if(w <= 1f || h <= 1f) return;

        // 点列总长度不超过 line 曲线可见范围的一半，且整体居中。
        float maxLength = w * TriMailDialog.lineCurveVisibleWidthRatio() * ROW_LENGTH_FACTOR;
        int count = maxLength < DOT_DIAMETER
                ? 1
                : Math.max(1, (int)Math.floor((maxLength - DOT_DIAMETER) / DOT_PITCH) + 1);
        float rowLength = DOT_DIAMETER + (count - 1) * DOT_PITCH;
        float startX = x + (w - rowLength) / 2f + DOT_DIAMETER / 2f;
        float centerY = y + h / 2f;
        float radius = DOT_DIAMETER / 2f;

        Color old = Draw.getColor();
        float oldR = old.r, oldG = old.g, oldB = old.b, oldA = old.a;

        Draw.color(1f, 1f, 1f, 1f);
        for(int i = 0; i < count; i++){
            Fill.circle(startX + i * DOT_PITCH, centerY, radius);
        }

        Draw.color(oldR, oldG, oldB, oldA);
    }
}