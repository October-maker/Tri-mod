package triangle.black.Subfloor;

import arc.Core;
import arc.struct.Queue;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.entities.units.BuildPlan;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.gen.Unit;
import mindustry.input.Binding;
import mindustry.type.ItemStack;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.ConstructBlock.ConstructBuild;
import triangle.content.TriLogistics;

/** 上层完整基座校验、事后补铺与玩家计划拦截。 */
public final class SubfloorPlanner{
    private SubfloorPlanner(){}

    public static void reset(){
        SubfloorRenderer.clearPlaceHint();
        SubfloorInput.resetMatrix();
    }

    public static void update(){
        if(Vars.state == null || !Vars.state.isGame() || Vars.world == null || SubfloorLayer.current == null) return;
        if(Vars.player == null || Vars.control == null || Vars.control.input == null) return;

        handleRetrofitClick();
        enforcePlayerPlans();

        // 手持底层的补铺/阻挡/资源不足提示与上层方块的“不完整的支撑”提示，
        // 均由 SubfloorRenderer 在虚影悬停/拖放预览期间逐帧绘制；这里只处理点击执行与计划兜底。
    }

    private static void handleRetrofitClick(){
        if(Core.scene == null || Core.scene.hasDialog() || Core.scene.hasKeyboard()) return;
        if(Vars.control.input.isBreaking() || !Vars.control.input.selectedBlock()) return;
        // SubfloorInput 已将底层方块接管为矩形拖拽放置（单击即 1×1 矩形），
        // 补铺统一在松手提交时处理，避免按下鼠标就提前发起任务。
        if(Vars.control.input instanceof SubfloorInput) return;
        Block selected = Vars.control.input.block;
        if(!SubfloorRules.isUnderlay(selected)) return;
        if(!Core.input.keyTap(Binding.select)) return;

        Tile tile = Vars.world.tileWorld(Core.input.mouseWorldX(), Core.input.mouseWorldY());
        if(tile == null) return;
        Building target = tile.build;
        if(target == null || SubfloorRules.isUnderlay(target.block) || target instanceof ConstructBuild) return;
        Team team = Vars.player.team();
        if(target.team != team) return;

        int missing = countMissing(target, team);
        if(missing <= 0) return;
        if(!canRetrofit(target, team)) return;
        if(SubfloorSystem.jobForBuilding(target) != null) return;
        if(!canAffordCost(team, TriLogistics.subfloorDuct.requirements, missing)) return;
        SubfloorSystem.requestRetrofit(target, team);
    }

    private static void enforcePlayerPlans(){
        Unit unit = Vars.player.unit();
        if(unit == null) return;
        Queue<BuildPlan> plans = unit.plans();
        if(plans == null) return;
        Team team = Vars.player.team();
        for(int i = plans.size - 1; i >= 0; i--){
            if(i >= plans.size) continue;
            BuildPlan plan = plans.get(i);
            if(plan == null || plan.breaking || plan.block == null) continue;

            if(SubfloorRules.isUnderlay(plan.block)){
                Tile tile = Vars.world.tile(plan.x, plan.y);
                if(tile == null) continue;
                if(!SubfloorRules.canPlaceUnderlayOn(tile)){
                    // 矿物覆盖层等不可铺设底层的地形：直接丢弃该底层计划。
                    plans.removeIndex(i);
                    continue;
                }
                if(plan.block != TriLogistics.subfloorDuct) plan.block = TriLogistics.subfloorDuct;

                SubfloorCell existing = SubfloorLayer.current.get(plan.x, plan.y);
                if(existing != null){
                    // 该格已有底层，蓝图/重复计划无需再次施工。
                    plans.removeIndex(i);
                    continue;
                }

                // 蓝图/手动计划落在已有建筑上：转成事后补铺的单个建造任务。
                Building target = tile.build;
                if(target != null && !SubfloorRules.isUnderlay(target.block) && !(target instanceof ConstructBuild)){
                    plans.removeIndex(i);
                    if(target.team == team && SubfloorSystem.jobForBuilding(target) == null && canRetrofit(target, team)){
                        int missing = countMissing(target, team);
                        if(missing > 0 && canAffordCost(team, TriLogistics.subfloorDuct.requirements, missing)){
                            SubfloorSystem.requestRetrofit(target, team);
                        }
                    }
                }
                continue;
            }

            int x = plan.x, y = plan.y;
            // 蓝图粘贴：上层计划与底层计划同批入队，先暂存，待底层全部建成后再放行。
            if(SubfloorBlueprint.hasPendingUnderlayFor(plans, team, x, y, plan.block)){
                plans.removeIndex(i);
                SubfloorBlueprint.stageTop(plan);
                continue;
            }
            if(!SubfloorRules.intersectsFoundation(x, y, plan.block)) continue;
            if(SubfloorRules.hasFullFoundation(team, x, y, plan.block)) continue;

            plans.removeIndex(i);
            placeHint(plan.block, x, y, false, "subfloor.toast.incompleteFoundation");
        }
    }

    public static int countMissing(Building target, Team team){
        if(target == null || target.block == null || SubfloorLayer.current == null) return -1;
        int minX = SubfloorRules.footprintMinX(target.tileX(), target.block);
        int maxX = SubfloorRules.footprintMaxX(target.tileX(), target.block);
        int minY = SubfloorRules.footprintMinY(target.tileY(), target.block);
        int maxY = SubfloorRules.footprintMaxY(target.tileY(), target.block);
        int missing = 0;
        for(int x = minX; x <= maxX; x++){
            for(int y = minY; y <= maxY; y++){
                SubfloorCell cell = SubfloorLayer.current.get(x, y);
                if(cell == null){
                    missing++;
                }else if(cell.team != team){
                    return -1;
                }
            }
        }
        return missing;
    }

    public static boolean canRetrofit(Building target, Team team){
        if(target == null || target.block == null || target.block == Blocks.air) return false;
        if(SubfloorRules.isUnderlay(target.block) || target instanceof ConstructBuild) return false;
        if(!SubfloorRules.inWorldFootprint(target.tileX(), target.tileY(), target.block)) return false;
        int minX = SubfloorRules.footprintMinX(target.tileX(), target.block);
        int maxX = SubfloorRules.footprintMaxX(target.tileX(), target.block);
        int minY = SubfloorRules.footprintMinY(target.tileY(), target.block);
        int maxY = SubfloorRules.footprintMaxY(target.tileY(), target.block);
        for(int x = minX; x <= maxX; x++){
            for(int y = minY; y <= maxY; y++){
                SubfloorCell cell = SubfloorLayer.current.get(x, y);
                if(cell != null){
                    if(cell.team != team) return false;
                    continue;
                }
                Tile tile = Vars.world.tile(x, y);
                if(!SubfloorRules.canPlaceUnderlayOn(tile)) return false;
                if(tile.build != null && tile.build != target) return false;
            }
        }
        return true;
    }

    /** 是否有任意核心能一次性支付 multiplier 份造价（不实际扣除，用于放置预览文字与发起施工请求）。 */
    public static boolean canAffordCost(Team team, ItemStack[] requirements, int multiplier){
        if(requirements == null || multiplier <= 0) return true;
        if(Vars.state != null && Vars.state.rules.infiniteResources) return true;
        if(Vars.state == null || Vars.state.teams == null || team == null) return false;
        var cores = Vars.state.teams.cores(team);
        for(var core : cores){
            if(core == null || core.items == null) continue;
            boolean ok = true;
            for(ItemStack stack : requirements){
                if(stack == null || stack.item == null) continue;
                if(core.items.get(stack.item) < stack.amount * multiplier){
                    ok = false;
                    break;
                }
            }
            if(ok) return true;
        }
        return false;
    }

    private static void placeHint(Building target, boolean valid, String key, Object... args){
        if(target == null || target.block == null) return;
        placeHint(target.block, target.tileX(), target.tileY(), valid, key, args);
    }

    private static void placeHint(Block block, int x, int y, boolean valid, String key, Object... args){
        if(block == null) return;
        SubfloorRenderer.showPlaceHint(block, x, y, valid, Core.bundle.format(key, args));
    }
}