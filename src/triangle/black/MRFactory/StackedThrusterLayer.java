package triangle.black.MRFactory;

import arc.Core;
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
 * 堆叠变体专属的四方向推进器绘制层。
 *
 * <p>贴图按基础工厂名共享，沿用原版核心的 thruster1 / thruster2 约定：
 * thruster1 用于右侧（0°）和下侧（90°），thruster2 用于左侧（180°）和上侧（270°），
 * 以保证各方向使用对应明暗的贴图。与核心喷射器不同，这里始终绘制，不参与着陆收回动画。
 *
 * <p>缺失专有贴图时回退到全局默认的 {@code mrf-thruster1} / {@code mrf-thruster2}。
 */
public class StackedThrusterLayer extends TriDrawLayer{
    /** 贴图中心超出方块边缘的距离（世界单位），可按美术尺寸调整。 */
    public float thrusterOffset = 0f;

    /** 基础工厂的完整内容名（已含 mod 前缀），用于拼接 atlas 键名。 */
    private final String baseName;
    /** [0] = thruster1，[1] = thruster2。 */
    private final TextureRegion[] thrusters = new TextureRegion[2];

    public StackedThrusterLayer(String baseName){
        super(TriDrawPhase.BODY);
        this.baseName = baseName;
    }

    @Override
    public void load(Block block){
        String modPrefix = block != null && block.minfo != null && block.minfo.mod != null
            ? block.minfo.mod.name + "-"
            : "";
        for(int i = 0; i < thrusters.length; i++){
            int index = i + 1;
            String dedicated = baseName + "-thruster" + index;
            String fallback = modPrefix + "mrf-thruster" + index;
            if(Core.atlas.has(dedicated)){
                thrusters[i] = Core.atlas.find(dedicated);
            }else if(Core.atlas.has(fallback)){
                thrusters[i] = Core.atlas.find(fallback);
            }else{
                // 两者都缺失时返回原版 ohno 错误贴图，便于确认绘制链路是否生效。
                thrusters[i] = Core.atlas.find(dedicated);
            }
        }
    }

    @Override
    public void draw(Building build){
        if(build == null || build.block == null) return;

        float length = build.block.size * Vars.tilesize / 2f + thrusterOffset;
        for(int i = 0; i < 4; i++){
            // i: 0 右、1 下、2 左、3 上；左/上使用带对应明暗的 thruster2。
            TextureRegion reg = thrusters[i >= 2 ? 1 : 0];
            if(reg == null) continue;

            float rot = i * 90f;
            Tmp.v1.trns(rot, length);
            Draw.rect(reg, build.x + Tmp.v1.x, build.y + Tmp.v1.y, rot);
        }
    }
}