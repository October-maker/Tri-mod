package triangle.black.Subfloor;

import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.game.Team;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.environment.Floor;
import mindustry.world.blocks.production.Drill;

/** 底置物流管相关的固定数值与完整基座/补铺规则。 */
public final class SubfloorRules{
    public static final int ordinaryItemCap = 25;
    public static final int ordinaryLiquidCap = 10;
    public static final int resourceItemCap = 15;
    public static final int resourceLiquidCap = 5;

    public static final float transferInterval = 0.25f;
    public static final float itemRate = 16f;
    public static final float liquidRate = 60f;

    private SubfloorRules(){}

    public static boolean isUnderlay(Block block){
        return block instanceof SubfloorDuct;
    }

    public static boolean isResourceTile(Tile tile){
        if(tile == null) return false;
        if(tile.drop() != null) return true;
        if(tile.overlay() != null && tile.overlay() != Blocks.air && tile.overlay().itemDrop != null) return true;
        Floor floor = tile.floor();
        return floor != null && (floor.isLiquid || floor.liquidDrop != null);
    }

    public static int itemCap(SubfloorCell cell){
        return cell.resource ? resourceItemCap : ordinaryItemCap;
    }

    public static int liquidCap(SubfloorCell cell){
        return cell.resource ? resourceLiquidCap : ordinaryLiquidCap;
    }

    /*
     * 原版放置坐标约定（Build.validPlaceIgnoreUnits / Tile.setBlock / Tile.getLinkedTilesAs）：
     * BuildPlan.x/y、Building.tileX()/tileY() 以及构建事件里的 tile 都是“锚点格”，
     * 实际 N×N 足迹为 [anchor + sizeOffset, anchor + sizeOffset + size - 1]，
     * 其中 sizeOffset = -((size - 1) / 2)（与 Block.sizeOffset 完全一致，奇数尺寸锚点即中心格，
     * 偶数尺寸锚点是左/下偏中格）。这里一律复用 Block.sizeOffset，避免模组自行按 x..x+size-1 推算。
     */
    public static int footprintMinX(int anchorX, Block block){
        return anchorX + block.sizeOffset;
    }

    public static int footprintMinY(int anchorY, Block block){
        return anchorY + block.sizeOffset;
    }

    public static int footprintMaxX(int anchorX, Block block){
        return anchorX + block.sizeOffset + block.size - 1;
    }

    public static int footprintMaxY(int anchorY, Block block){
        return anchorY + block.sizeOffset + block.size - 1;
    }

    public static boolean inWorldFootprint(int x, int y, Block block){
        if(Vars.world == null || block == null) return false;
        int minX = footprintMinX(x, block), maxX = footprintMaxX(x, block);
        int minY = footprintMinY(y, block), maxY = footprintMaxY(y, block);
        return minX >= 0 && minY >= 0 && maxX < Vars.world.width() && maxY < Vars.world.height();
    }

    /** 上层放置范围是否完整命中同队底层（每一格都是底层）。 */
    public static boolean hasFullFoundation(Team team, int x, int y, Block upper){
        if(Vars.world == null || SubfloorLayer.current == null || upper == null) return false;
        if(!inWorldFootprint(x, y, upper)) return false;
        SubfloorLayer layer = SubfloorLayer.current;
        int minX = footprintMinX(x, upper), maxX = footprintMaxX(x, upper);
        int minY = footprintMinY(y, upper), maxY = footprintMaxY(y, upper);
        for(int cx = minX; cx <= maxX; cx++){
            for(int cy = minY; cy <= maxY; cy++){
                SubfloorCell cell = layer.get(cx, cy);
                if(cell == null || cell.team != team) return false;
            }
        }
        return true;
    }

    /** 放置范围是否与任意底层格相交（同队或异队都算“相交”）。 */
    public static boolean intersectsFoundation(int x, int y, Block upper){
        if(SubfloorLayer.current == null || upper == null) return false;
        SubfloorLayer layer = SubfloorLayer.current;
        int minX = footprintMinX(x, upper), maxX = footprintMaxX(x, upper);
        int minY = footprintMinY(y, upper), maxY = footprintMaxY(y, upper);
        for(int cx = minX; cx <= maxX; cx++){
            for(int cy = minY; cy <= maxY; cy++){
                if(layer.get(cx, cy) != null) return true;
            }
        }
        return false;
    }

    public static boolean validUpperPlacement(Team team, int x, int y, Block upper){
        if(!intersectsFoundation(x, y, upper)) return true;
        return hasFullFoundation(team, x, y, upper);
    }

    /**
     * 放置虚影/计划的有效性：与原版 InputHandler.validPlace 组合使用。
     * 当放置位置与底层相交但不完整时视为不可建造；若当前批次（如注入过底层的蓝图预览）
     * 已为所有缺失格排入底层计划，则允许上层计划保持可预览/可入队，由 SubfloorPlanner 暂存到基座完工。
     */
    public static boolean foundationAllowsPlacement(Team team, int x, int y, Block block, Iterable<mindustry.entities.units.BuildPlan> pendingPlans){
        if(team == null || block == null || block.isFloor() || block.isOverlay()) return true;
        if(isUnderlay(block)) return true;
        if(!intersectsFoundation(x, y, block)) return true;
        if(hasFullFoundation(team, x, y, block)) return true;
        return pendingPlans != null && SubfloorBlueprint.hasPendingUnderlayFor(pendingPlans, team, x, y, block);
    }

    /** 检查锚点 x,y 对应的原版足迹内没有其他非法上建筑（补铺用：允许该足迹当前的上方建筑）。 */
    public static boolean canHostBuilding(Team team, int x, int y, Block replacing){
        if(Vars.world == null || replacing == null || !inWorldFootprint(x, y, replacing)) return false;
        int minX = footprintMinX(x, replacing), maxX = footprintMaxX(x, replacing);
        int minY = footprintMinY(y, replacing), maxY = footprintMaxY(y, replacing);
        for(int cx = minX; cx <= maxX; cx++){
            for(int cy = minY; cy <= maxY; cy++){
                Tile tile = Vars.world.tile(cx, cy);
                if(tile == null || tile.floor() == null) return false;
                if(tile.floor().isDeep()) return false;
                if(tile.overlay() != null && tile.overlay().isLiquid) return false;
                if(tile.block() != Blocks.air && (replacing == null || tile.block() != replacing)) return false;
                if(tile.build != null && (replacing == null || tile.build.block != replacing)) return false;
            }
        }
        return true;
    }

    /** 该格是否可在给定上方建筑下方补铺底层（允许目标建筑自身占格）。 */
    public static boolean cellFreeForRetrofit(int x, int y, Team team, mindustry.gen.Building target){
        Tile tile = Vars.world.tile(x, y);
        if(tile == null || tile.floor() == null || tile.floor().isDeep()) return false;
        if(tile.overlay() != null && tile.overlay().isLiquid) return false;
        if(tile.build != null && tile.build != target && tile.build.team != team) return false;
        if(tile.build == null || tile.build == target || tile.build.block == Blocks.air) return true;
        Tile origin = target == null ? null : target.tile;
        // 多格建筑的其它足迹格可能持有同一建筑引用；若引用不同，只要是同队目标足迹内的格也允许。
        return target != null && target.block != null && target.team == team
            && tile.build.team == team && tile.build.block == target.block;
    }

    public static boolean isDrill(Block block){
        return block instanceof Drill;
    }
}