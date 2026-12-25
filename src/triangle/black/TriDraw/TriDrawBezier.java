package triangle.black.TriDraw;

import arc.graphics.g2d.Lines;
import arc.math.Mathf;
import arc.math.geom.Vec2;
import arc.struct.FloatSeq;

/**
 * 三次贝塞尔曲线工具集：点求值、一阶导数/切线、折线采样、弧长参数化与直接绘制。
 *
 * <p>所有方法均为无状态静态 API，不缓存跨调用数据，可直接用于 UI 动效或世界绘制。
 * 参数 t 统一取值 [0, 1]，超出范围会被夹到端点。
 */
public final class TriDrawBezier{

    private TriDrawBezier(){}

    // ===== 坐标求值 =====

    public static float x(float x0, float x1, float x2, float x3, float t){
        t = Mathf.clamp(t, 0f, 1f);
        float u = 1f - t;
        return u * u * u * x0 + 3f * u * u * t * x1 + 3f * u * t * t * x2 + t * t * t * x3;
    }

    public static float y(float y0, float y1, float y2, float y3, float t){
        t = Mathf.clamp(t, 0f, 1f);
        float u = 1f - t;
        return u * u * u * y0 + 3f * u * u * t * y1 + 3f * u * t * t * y2 + t * t * t * y3;
    }

    /** 计算 t 处的点；out 可为 null（为 null 时返回新对象）。 */
    public static Vec2 point(Vec2 p0, Vec2 p1, Vec2 p2, Vec2 p3, float t, Vec2 out){
        if(out == null) out = new Vec2();
        return out.set(x(p0.x, p1.x, p2.x, p3.x, t), y(p0.y, p1.y, p2.y, p3.y, t));
    }

    /** 以 8 个标量坐标计算 t 处的点；out 可为 null。 */
    public static Vec2 point(float x0, float y0, float x1, float y1,
                             float x2, float y2, float x3, float y3, float t, Vec2 out){
        if(out == null) out = new Vec2();
        return out.set(x(x0, x1, x2, x3, t), y(y0, y1, y2, y3, t));
    }

    // ===== 导数与切线 =====

    public static float derivativeX(float x0, float x1, float x2, float x3, float t){
        t = Mathf.clamp(t, 0f, 1f);
        float u = 1f - t;
        return 3f * u * u * (x1 - x0) + 6f * u * t * (x2 - x1) + 3f * t * t * (x3 - x2);
    }

    public static float derivativeY(float y0, float y1, float y2, float y3, float t){
        t = Mathf.clamp(t, 0f, 1f);
        float u = 1f - t;
        return 3f * u * u * (y1 - y0) + 6f * u * t * (y2 - y1) + 3f * t * t * (y3 - y2);
    }

    /** 一阶导数向量（非单位长度）；out 可为 null。 */
    public static Vec2 derivative(Vec2 p0, Vec2 p1, Vec2 p2, Vec2 p3, float t, Vec2 out){
        if(out == null) out = new Vec2();
        return out.set(derivativeX(p0.x, p1.x, p2.x, p3.x, t),
            derivativeY(p0.y, p1.y, p2.y, p3.y, t));
    }

    /** 单位切线向量；在退化点（导数为 0）返回 (0,0)。out 可为 null。 */
    public static Vec2 tangent(Vec2 p0, Vec2 p1, Vec2 p2, Vec2 p3, float t, Vec2 out){
        if(out == null) out = new Vec2();
        float dx = derivativeX(p0.x, p1.x, p2.x, p3.x, t);
        float dy = derivativeY(p0.y, p1.y, p2.y, p3.y, t);
        float len = (float)Math.sqrt(dx * dx + dy * dy);
        if(len <= 0.000001f){
            out.set(0f, 0f);
        }else{
            out.set(dx / len, dy / len);
        }
        return out;
    }

    /** t 处切线方向角（弧度）。 */
    public static float angleRad(Vec2 p0, Vec2 p1, Vec2 p2, Vec2 p3, float t){
        float dx = derivativeX(p0.x, p1.x, p2.x, p3.x, t);
        float dy = derivativeY(p0.y, p1.y, p2.y, p3.y, t);
        return (float)Math.atan2(dy, dx);
    }

    /** t 处切线方向角（角度）。 */
    public static float angleDeg(Vec2 p0, Vec2 p1, Vec2 p2, Vec2 p3, float t){
        return (float)Math.toDegrees(angleRad(p0, p1, p2, p3, t));
    }

    // ===== 采样与绘制 =====

    /** 把曲线按等参数间隔采样为 Vec2 数组（包含两端点）。 */
    public static Vec2[] sample(Vec2 p0, Vec2 p1, Vec2 p2, Vec2 p3, int segments){
        int n = Math.max(1, segments);
        Vec2[] points = new Vec2[n + 1];
        for(int i = 0; i <= n; i++){
            points[i] = point(p0, p1, p2, p3, i / (float)n, new Vec2());
        }
        return points;
    }

    /**
     * 追加折线采样点到 FloatSeq（每点写入 x、y 两个 float），可直接传给
     * {@code Lines.polyline(FloatSeq, boolean)}。会先清空 out。
     */
    public static FloatSeq samplePolyline(Vec2 p0, Vec2 p1, Vec2 p2, Vec2 p3,
                                          int segments, FloatSeq out){
        if(out == null) out = new FloatSeq();
        out.clear();
        int n = Math.max(1, segments);
        for(int i = 0; i <= n; i++){
            float t = i / (float)n;
            out.add(x(p0.x, p1.x, p2.x, p3.x, t));
            out.add(y(p0.y, p1.y, p2.y, p3.y, t));
        }
        return out;
    }

    /** 使用当前 Draw 颜色与 Lines 线宽绘制三次贝塞尔折线（默认 32 段）。 */
    public static void draw(Vec2 p0, Vec2 p1, Vec2 p2, Vec2 p3){
        draw(p0, p1, p2, p3, 32);
    }

    /** 使用当前 Draw 颜色与 Lines 线宽绘制三次贝塞尔折线。 */
    public static void draw(Vec2 p0, Vec2 p1, Vec2 p2, Vec2 p3, int segments){
        FloatSeq points = samplePolyline(p0, p1, p2, p3, segments, new FloatSeq());
        if(points.size >= 4){
            Lines.polyline(points, false);
        }
    }

    // ===== 弧长 =====

    /** 近似弧长（默认 64 段折线逼近）。 */
    public static float arcLength(Vec2 p0, Vec2 p1, Vec2 p2, Vec2 p3){
        return arcLength(p0, p1, p2, p3, 64);
    }

    /** 以指定段数折线逼近弧长。 */
    public static float arcLength(Vec2 p0, Vec2 p1, Vec2 p2, Vec2 p3, int segments){
        int n = Math.max(1, segments);
        float total = 0f;
        float px = p0.x, py = p0.y;
        for(int i = 1; i <= n; i++){
            float t = i / (float)n;
            float nx = x(p0.x, p1.x, p2.x, p3.x, t);
            float ny = y(p0.y, p1.y, p2.y, p3.y, t);
            float dx = nx - px, dy = ny - py;
            total += (float)Math.sqrt(dx * dx + dy * dy);
            px = nx;
            py = ny;
        }
        return total;
    }

    /** 曲线在指定弧长进度（0~1）处的参数 t，默认 64 段逼近。 */
    public static float tAtArcProgress(Vec2 p0, Vec2 p1, Vec2 p2, Vec2 p3, float progress){
        return tAtArcProgress(p0, p1, p2, p3, progress, 64);
    }

    public static float tAtArcProgress(Vec2 p0, Vec2 p1, Vec2 p2, Vec2 p3,
                                       float progress, int segments){
        progress = Mathf.clamp(progress, 0f, 1f);
        if(progress <= 0f) return 0f;
        if(progress >= 1f) return 1f;

        int n = Math.max(1, segments);
        float total = 0f;
        float px = p0.x, py = p0.y;
        // 先求总弧长，再按目标弧长定位所在折线段。
        for(int i = 1; i <= n; i++){
            float t = i / (float)n;
            float nx = x(p0.x, p1.x, p2.x, p3.x, t);
            float ny = y(p0.y, p1.y, p2.y, p3.y, t);
            float dx = nx - px, dy = ny - py;
            total += (float)Math.sqrt(dx * dx + dy * dy);
            px = nx;
            py = ny;
        }
        if(total <= 0.000001f) return 0f;

        float target = total * progress;
        px = p0.x;
        py = p0.y;
        float traversed = 0f;
        for(int i = 1; i <= n; i++){
            float t = i / (float)n;
            float nx = x(p0.x, p1.x, p2.x, p3.x, t);
            float ny = y(p0.y, p1.y, p2.y, p3.y, t);
            float dx = nx - px, dy = ny - py;
            float len = (float)Math.sqrt(dx * dx + dy * dy);
            if(traversed + len >= target){
                float frac = len <= 0.000001f ? 0f : (target - traversed) / len;
                return (i - 1 + frac) / n;
            }
            traversed += len;
            px = nx;
            py = ny;
        }
        return 1f;
    }

    /** 曲线在指定弧长进度（0~1）处的点，默认 64 段逼近。out 可为 null。 */
    public static Vec2 pointAtArcProgress(Vec2 p0, Vec2 p1, Vec2 p2, Vec2 p3,
                                          float progress, Vec2 out){
        return pointAtArcProgress(p0, p1, p2, p3, progress, out, 64);
    }

    public static Vec2 pointAtArcProgress(Vec2 p0, Vec2 p1, Vec2 p2, Vec2 p3,
                                          float progress, Vec2 out, int segments){
        return point(p0, p1, p2, p3, tAtArcProgress(p0, p1, p2, p3, progress, segments), out);
    }
}