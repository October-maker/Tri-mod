package triangle.black.MRFactory;

import arc.graphics.g2d.Draw;
import arc.graphics.g2d.TextureRegion;
import arc.util.Tmp;
import mindustry.Vars;
import mindustry.gen.Building;
import mindustry.graphics.Layer;
import mindustry.world.Block;
import triangle.black.TriDraw.TriDrawLayer;
import triangle.black.TriDraw.TriDrawPhase;

/**
 * 堆叠变体在相邻检测触发时，于 UNDER 相位绘制的底层 -2 夹具贴图。
 *
 * <p>高度位于 {@link Layer#blockUnder}：高于地板和水洼层，低于方块主体及所有实体层。
 * 仅在对应方向存在阻挡邻居时绘制，贴图命名同样为 {@code xxx1-2} / {@code xxx2-2}。
 */
public class StackedThrusterUnderLayer extends TriDrawLayer{
    /** 贴图中心超出方块边缘的距离（世界单位），可按美术尺寸调整。 */
    public float thrusterOffset = 0f;

    private final String baseName;
    /** [0] = thruster1-2，[1] = thruster2-2。 */
    private final TextureRegion[] underThrusters = new TextureRegion[2];

    public StackedThrusterUnderLayer(String baseName){
        super(TriDrawPhase.UNDER);
        this.baseName = baseName;
    }

    @Override
    public void load(Block block){
        String modPrefix = StackedThrusterLayer.modPrefix(block);
        for(int i = 0; i < underThrusters.length; i++){
            int index = i + 1;
            String dedicated = baseName + "-thruster" + index;
            String fallback = modPrefix + "mrf-thruster" + index;
            underThrusters[i] = StackedThrusterLayer.resolve(dedicated + "-2", fallback + "-2");
        }
    }

    @Override
    public void draw(Building build){
        if(build == null || build.block == null) return;

        float prevZ = Draw.z();
        // 高于地板/水洼，低于全部方块实体。
        Draw.z(Layer.blockUnder);
        float length = build.block.size * Vars.tilesize / 2f + thrusterOffset;
        for(int i = 0; i < 4; i++){
            if(!StackedThrusterLayer.hasBlockingNeighbor(build, i)) continue;

            // i: 0 右、1 下、2 左、3 上；左/上使用带对应明暗的 thruster2。
            TextureRegion reg = underThrusters[i >= 2 ? 1 : 0];
            if(reg == null) continue;

            float rot = i * 90f;
            Tmp.v1.trns(rot, length);
            Draw.rect(reg, build.x + Tmp.v1.x, build.y + Tmp.v1.y, rot);
        }
        Draw.z(prevZ);
    }
}