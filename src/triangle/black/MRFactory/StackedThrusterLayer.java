package triangle.black.MRFactory;

import arc.Core;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.TextureRegion;
import arc.util.Tmp;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.gen.Building;
import mindustry.graphics.Layer;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.distribution.BufferedItemBridge;
import mindustry.world.blocks.distribution.Conveyor;
import mindustry.world.blocks.distribution.DirectionBridge;
import mindustry.world.blocks.distribution.Duct;
import mindustry.world.blocks.distribution.DuctBridge;
import mindustry.world.blocks.distribution.DuctJunction;
import mindustry.world.blocks.distribution.DuctRouter;
import mindustry.world.blocks.distribution.ItemBridge;
import mindustry.world.blocks.distribution.Junction;
import mindustry.world.blocks.distribution.OverflowDuct;
import mindustry.world.blocks.distribution.OverflowGate;
import mindustry.world.blocks.distribution.Router;
import mindustry.world.blocks.distribution.Sorter;
import mindustry.world.blocks.distribution.StackConveyor;
import mindustry.world.blocks.liquid.Conduit;
import mindustry.world.blocks.liquid.LiquidBridge;
import mindustry.world.blocks.liquid.LiquidJunction;
import mindustry.world.blocks.liquid.LiquidRouter;
import mindustry.world.blocks.power.BeamNode;
import mindustry.world.blocks.power.PowerDiode;
import mindustry.world.blocks.power.PowerDistributor;
import mindustry.world.blocks.power.PowerNode;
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
 * 若对应方向相邻格存在非传送带、液体管道或电力节点类建筑，则改用 {@code xxx1-1} / {@code xxx2-1}
 * 的替代贴图；替代贴图同样支持专有优先、缺失时回退到 {@code mrf-thrusterN-1}。
 */
public class StackedThrusterLayer extends TriDrawLayer{
    /** 四个方向（右、下、左、上）的相邻格偏移，与绘制旋转保持一致。 */
    private static final int[] DX = {1, 0, -1, 0};
    private static final int[] DY = {0, 1, 0, -1};

    /** 贴图中心超出方块边缘的距离（世界单位），可按美术尺寸调整。 */
    public float thrusterOffset = 0f;

    /** 基础工厂的完整内容名（已含 mod 前缀），用于拼接 atlas 键名。 */
    private final String baseName;
    /** [0] = thruster1，[1] = thruster2。 */
    private final TextureRegion[] thrusters = new TextureRegion[2];
    /** [0] = thruster1-1，[1] = thruster2-1。 */
    private final TextureRegion[] alternateThrusters = new TextureRegion[2];

    public StackedThrusterLayer(String baseName){
        super(TriDrawPhase.BODY);
        this.baseName = baseName;
    }

    @Override
    public void load(Block block){
        String modPrefix = modPrefix(block);
        for(int i = 0; i < thrusters.length; i++){
            int index = i + 1;
            String dedicated = baseName + "-thruster" + index;
            String fallback = modPrefix + "mrf-thruster" + index;
            thrusters[i] = resolve(dedicated, fallback);
            alternateThrusters[i] = resolve(dedicated + "-1", fallback + "-1");
        }
    }

    static String modPrefix(Block block){
        return block != null && block.minfo != null && block.minfo.mod != null
            ? block.minfo.mod.name + "-"
            : "";
    }

    static TextureRegion resolve(String dedicated, String fallback){
        if(Core.atlas.has(dedicated)) return Core.atlas.find(dedicated);
        if(Core.atlas.has(fallback)) return Core.atlas.find(fallback);
        // 两者都缺失时返回原版 ohno 错误贴图，便于确认绘制链路是否生效。
        return Core.atlas.find(dedicated);
    }

    @Override
    public void draw(Building build){
        if(build == null || build.block == null) return;

        float prevZ = Draw.z();
        // 抬到方块层之上、效果层之下，保证相邻传送带/管道/电力节点不会盖住夹具贴图。
        Draw.z(Layer.blockOver);
        float length = build.block.size * Vars.tilesize / 2f + thrusterOffset;
        for(int i = 0; i < 4; i++){
            // i: 0 右、1 下、2 左、3 上；左/上使用带对应明暗的 thruster2。
            int index = i >= 2 ? 1 : 0;
            boolean blocked = hasBlockingNeighbor(build, i);
            TextureRegion reg = (blocked ? alternateThrusters : thrusters)[index];
            if(reg == null) continue;

            float rot = i * 90f;
            Tmp.v1.trns(rot, length);
            Draw.rect(reg, build.x + Tmp.v1.x, build.y + Tmp.v1.y, rot);
        }
        Draw.z(prevZ);
    }

    /** 检查指定方向紧邻方块占地的整条边上，是否存在非传送带/管道/电力节点类建筑或地形墙。 */
    static boolean hasBlockingNeighbor(Building build, int direction){
        if(build.tile == null || Vars.world == null) return false;

        Block block = build.block;
        int size = block.size;
        int x0 = build.tile.x + block.sizeOffset;
        int y0 = build.tile.y + block.sizeOffset;
        int x1 = x0 + size - 1;
        int y1 = y0 + size - 1;

        if(DX[direction] != 0){
            int nx = DX[direction] > 0 ? x1 + 1 : x0 - 1;
            for(int y = y0; y <= y1; y++){
                if(isBlockingTile(nx, y)) return true;
            }
        }else{
            int ny = DY[direction] > 0 ? y1 + 1 : y0 - 1;
            for(int x = x0; x <= x1; x++){
                if(isBlockingTile(x, ny)) return true;
            }
        }
        return false;
    }

    private static boolean isBlockingTile(int x, int y){
        Tile tile = Vars.world.tile(x, y);
        if(tile == null) return false;
        if(tile.build != null) return !isTransportInfrastructure(tile.build.block);
        // 没有建筑的静态地形墙也算阻挡；普通地板/矿石的 tile.block 为 air，不会触发。
        Block wall = tile.block();
        return wall != null && wall != Blocks.air;
    }

    /** 低矮的物流/电力连接设施不触发替代贴图。 */
    private static boolean isTransportInfrastructure(Block block){
        if(block == null) return false;
        return block instanceof Conveyor
            || block instanceof StackConveyor
            || block instanceof Duct
            || block instanceof Junction
            || block instanceof DuctJunction
            || block instanceof Router
            || block instanceof DuctRouter
            || block instanceof Sorter
            || block instanceof OverflowGate
            || block instanceof OverflowDuct
            || block instanceof ItemBridge
            || block instanceof BufferedItemBridge
            || block instanceof DirectionBridge
            || block instanceof DuctBridge
            || block instanceof Conduit
            || block instanceof LiquidRouter
            || block instanceof LiquidJunction
            || block instanceof LiquidBridge
            || block instanceof PowerNode
            || block instanceof BeamNode
            || block instanceof PowerDiode
            || block instanceof PowerDistributor;
    }
}