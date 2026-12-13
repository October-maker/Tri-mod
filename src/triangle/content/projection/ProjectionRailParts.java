package triangle.content.projection;

import arc.graphics.Color;
import mindustry.entities.part.DrawPart.PartMove;
import mindustry.entities.part.DrawPart.PartProgress;
import mindustry.entities.part.HaloPart;
import mindustry.entities.part.RegionPart;
import mindustry.world.draw.DrawTurret;

/**
 * 投影轨道的 19 个部件（原 JSON {@code drawer.parts}）。
 *
 * <p>10 个顶层部件 + 9 个子件：9 个 {@code -父级} 各带 1 个子件，最后 1 个是
 * {@code 遮盖} 光环。镜像部件保持原 JSON 的 {@code mirror=true} + {@code suffix}，
 * 引擎会自动按 {@code <内容名><suffix>-l/-r} 搜索左右贴图，不拆成两个部件。
 *
 * <p>本类只负责结构，不改任何数值；后续调炮塔外观直接改这里。
 */
public class ProjectionRailParts{

    private static final Color HEAT_PARENT = Color.valueOf("FF7055A8");
    private static final Color HEAT_CHILD = Color.valueOf("FF7055");

    private ProjectionRailParts(){}

    public static DrawTurret build(){
        DrawTurret turret = new DrawTurret();

        // 1 侧装饰（镜像）
        turret.parts.add(parent(true, 0f, -3f, child(true, "-侧装饰", -5f, 13f, 5f, -13f)));
        // 2 击针（非镜像）
        turret.parts.add(parent(false, 0f, -3f, child(false, "-击针", 0f, -7f, 0f, 7f)));
        // 3 头装饰（镜像，带横向后坐）
        turret.parts.add(parent(true, 1f, -4f, child(true, "-头装饰", -3f, -5f, 3f, 5f)));
        // 4 夹具（镜像）
        turret.parts.add(parent(true, 2f, -6f, child(true, "-夹具", -7f, -7f, 7f, 7f)));
        // 5 卡榫（镜像）
        turret.parts.add(parent(true, 5f, -10f, child(true, "-卡榫", -10f, 8f, 10f, -8f)));
        // 6 前装饰（镜像）
        turret.parts.add(parent(true, 0f, -3f, child(true, "-前装饰", -3f, 0f, 3f, 0f)));
        // 7 保险（镜像，斜向后坐）
        turret.parts.add(parent(true, -1f, -2.5f, child(true, "-保险", -1.5f, 7f, 1.5f, -7f)));
        // 8 保险转接（非镜像）
        turret.parts.add(parent(false, 0f, -0.5f, child(false, "-保险转接", 0f, 7f, 0f, -7f)));
        // 9 撞锤（非镜像）
        turret.parts.add(parent(false, 0f, 0.5f, child(false, "-撞锤", 0f, 10f, 0f, -10f)));

        // 10 遮盖：预热时展开的三角光环
        HaloPart halo = new HaloPart();
        halo.shapeRotation = 180f;
        halo.progress = PartProgress.warmup;
        halo.sides = 3;
        halo.shapes = 4;
        halo.y = 0f;
        halo.color = Color.valueOf("FFFFFF");
        halo.colorTo = Color.valueOf("FFFFFF");
        halo.layer = 110f;
        halo.tri = true;
        halo.radius = 20f;
        halo.radiusTo = 0f;
        halo.triLength = 10f;
        halo.triLengthTo = 0f;
        halo.haloRadius = 10f;
        halo.haloRadiusTo = 100f;
        halo.haloRotateSpeed = 0f;
        turret.parts.add(halo);

        return turret;
    }

    /** 顶层 -父级 部件：后坐位移 + 热度。 */
    private static RegionPart parent(boolean mirror, float moveX, float moveY, RegionPart child){
        RegionPart p = new RegionPart();
        p.mirror = mirror;
        p.suffix = "-父级";
        p.x = 0f;
        p.y = 0f;
        p.moves.add(new PartMove(PartProgress.recoil, moveX, moveY, 0f));
        p.heatProgress = PartProgress.recoil;
        p.heatColor = HEAT_PARENT;
        p.children.add(child);
        return p;
    }

    /** 子件：预热位移 + 热度层偏移。 */
    private static RegionPart child(boolean mirror, String suffix, float x, float y, float moveX, float moveY){
        RegionPart p = new RegionPart();
        p.mirror = mirror;
        p.suffix = suffix;
        p.under = true;
        p.x = x;
        p.y = y;
        p.moves.add(new PartMove(PartProgress.warmup, moveX, moveY, 0f));
        p.heatLayerOffset = 0.01f;
        p.heatProgress = PartProgress.recoil;
        p.heatColor = HEAT_CHILD;
        return p;
    }
}
