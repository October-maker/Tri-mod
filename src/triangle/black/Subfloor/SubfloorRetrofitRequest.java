package triangle.black.Subfloor;

import arc.util.Eachable;
import arc.math.geom.Rect;
import mindustry.Vars;
import mindustry.entities.units.BuildPlan;
import mindustry.game.Team;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.meta.BuildVisibility;

/**
 * 补铺施工的代理建造请求方块。
 *
 * <p>原版 BuilderAI/BuilderComp 需要一个真实 BuildPlan，而补铺目标格被上方建筑占用，
 * 不能直接放入 ConstructBuild。这个方块不会被实际放置：它只用来让原版 Build.validPlace
 * 在“已有补铺任务”的上方建筑格上返回有效，从而让同队建造单位的原版寻路、光束与音效
 * 完整接管移动表现；真正的进度仍由 {@link SubfloorRetrofitJob} 推进。
 */
public class SubfloorRetrofitRequest extends Block{
    public SubfloorRetrofitRequest(String name){
        super(name);
        size = 1;
        health = 1;
        update = false;
        solid = false;
        hasItems = false;
        hasLiquids = false;
        placeableLiquid = true;
        rotate = false;
        breakable = false;
        rebuildable = false;
        saveConfig = false;
        copyConfig = false;
        configurable = false;
        buildVisibility = BuildVisibility.hidden;
    }

    @Override
    public boolean canPlaceOn(Tile tile, Team team, int rotation){
        if(tile == null || tile.build == null || team == null || SubfloorLayer.current == null) return false;
        var target = tile.build;
        if(target.team != team || SubfloorRules.isUnderlay(target.block)) return false;
        SubfloorRetrofitJob job = SubfloorLayer.current.jobAt(target.tileX(), target.tileY());
        return job != null && job.team == team && job.upperBlock == target.block;
    }

    @Override
    public boolean canReplace(Block other){
        return true;
    }

    @Override
    public Rect bounds(int x, int y, Rect rect){
        // Build.validPlace 会检查 1×1 放置范围是否包含目标建筑完整足迹；
        // 代理请求需要覆盖任意尺寸的上方建筑，因此返回一个足够大的包围盒。
        float tilesize = Vars.tilesize;
        return rect.setSize(128f * tilesize).setCenter(x * tilesize + offset, y * tilesize + offset);
    }

    @Override
    public boolean isPlaceable(){
        // 让 Build.validPlace / BuilderComp 放行该代理请求；是否真的有效由 canPlaceOn 按活动任务把关。
        return true;
    }

    @Override
    public boolean isHidden(){
        // 永远不进入建筑栏、内容数据库或蓝图列表。
        return true;
    }

    @Override
    public boolean environmentBuildable(){
        return true;
    }

    @Override
    public void drawPlan(BuildPlan plan, Eachable<BuildPlan> list, boolean valid){
    }

    @Override
    public void drawPlan(BuildPlan plan, Eachable<BuildPlan> list, boolean valid, float alpha){
    }

    @Override
    public void drawPlanConfigTop(BuildPlan plan, Eachable<BuildPlan> list){
    }
}