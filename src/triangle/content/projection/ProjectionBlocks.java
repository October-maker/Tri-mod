package triangle.content.projection;

import arc.graphics.Color;
import mindustry.Vars;
import mindustry.gen.Building;
import mindustry.gen.Groups;
import mindustry.type.Category;
import mindustry.type.ItemStack;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.environment.Floor;
import mindustry.world.blocks.storage.CoreBlock;
import mindustry.world.meta.BuildVisibility;
import triangle.black.TriDebugMode;

/**
 * 投影模组的建筑：核心（base）与地板（pane）。
 *
 * <p>行为来自投影模组的 {@code scripts/blocks/moreCore.js}：
 * 同队核心多于 1 个才可拆除、同队核心少于 8 个才可放置。
 * 是否出现在建造菜单由启动时快照的调试模式决定。
 */
public class ProjectionBlocks{

    /** 投影核心：生成效应器，容量 1024。 */
    public static CoreBlock base;
    /** 网格地板：不可挖，用于标记投影区域。 */
    public static Floor pane;

    public static void load(){
        base = new CoreBlock("base"){{
            size = 2;
            health = 128;
            armor = 128;
            itemCapacity = 1024;
            unitCapModifier = 8;
            unitType = ProjectionUnits.effectors;
            buildCostMultiplier = 0.8f;

            requirements(Category.effect, ItemStack.with(ProjectionItems.projectionMatrix, 1024));
            // 不走科技树：调试模式打开时直接可见、可用
            alwaysUnlocked = true;
            buildVisibility = TriDebugMode.contentVisibility();
            hideDatabase = !TriDebugMode.enabled();
        }

            @Override
            public boolean canBreak(Tile tile){
                // 同队核心只剩 1 个时不可拆除
                return Vars.state.teams.cores(tile.team()).size > 1;
            }

            @Override
            public boolean canReplace(Block other){
                return other.alwaysReplace;
            }

            @Override
            public boolean canPlaceOn(Tile tile, mindustry.game.Team team, int rotation){
                return Vars.state.teams.cores(team).size < 8;
            }
        };

        pane = new Floor("pane");
        pane.playerUnmineable = true;
        pane.variants = 1;
        pane.mapColor = Color.valueOf("000000");
        pane.useColor = true;
        pane.alwaysUnlocked = true;
        pane.hideDatabase = !TriDebugMode.enabled();
        // 地板不进建造菜单；即使调试模式打开也保持隐藏
        pane.buildVisibility = BuildVisibility.hidden;
    }

    /** 统计当前地图上某队伍已放置的投影轨道数量（供 {@link ProjectionRail} 使用）。 */
    static int countRails(mindustry.game.Team team, Block block){
        int[] count = {0};
        Groups.build.each((Building b) -> {
            if(b.block == block && b.team == team) count[0]++;
        });
        return count[0];
    }
}
