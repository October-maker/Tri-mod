package triangle.black.Subfloor;

import arc.math.geom.Point2;
import arc.struct.IntSet;
import arc.struct.Seq;
import arc.util.Log;
import mindustry.Vars;
import mindustry.entities.units.BuildPlan;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.input.DesktopInput;
import mindustry.input.InputHandler;
import mindustry.input.PlaceMode;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.ConstructBlock.ConstructBuild;
import triangle.content.TriLogistics;

/**
 * 桌面端输入处理器包装：
 * - 扩展原版 validPlace，让放置虚影/蓝图预览跟随底置基座是否完整；
 * - 底层物流管改为拖拽矩形放置：updateLine 直接向原版 linePlans 批量放入矩形内
 *   每个格子的原版 BuildPlan 虚影，完全复用原版的虚影预览、合法性标色和松手
 *   flushPlans 提交逻辑。空地格各自成为独立建造任务；碰到已有同队建筑时，
 *   validPlace 放行该格的底层虚影，交给 SubfloorPlanner 转成整栋补铺。
 */
public class SubfloorInput extends DesktopInput{
    public static boolean isMatrixActive(){
        InputHandler input = Vars.control == null ? null : Vars.control.input;
        return input instanceof DesktopInput desktop && desktop.mode == PlaceMode.placing && desktop.block != null
            && SubfloorRules.isUnderlay(desktop.block) && desktop.linePlans != null && !desktop.linePlans.isEmpty();
    }

    public static void resetMatrix(){
        // 矩阵预览直接复用原版 linePlans，无额外状态需要清理。
    }

    @Override
    protected void updateLine(int x1, int y1, int x2, int y2){
        Block type = block;
        if(type != null && SubfloorRules.isUnderlay(type) && Vars.world != null){
            int maxSpan = Math.max(1, Vars.maxSchematicSize - 1);
            int dx = x2 - x1, dy = y2 - y1;
            if(Math.abs(dx) > maxSpan) x2 = x1 + Integer.signum(dx) * maxSpan;
            if(Math.abs(dy) > maxSpan) y2 = y1 + Integer.signum(dy) * maxSpan;

            int minX = Math.max(0, Math.min(x1, x2));
            int maxX = Math.min(Vars.world.width() - 1, Math.max(x1, x2));
            int minY = Math.max(0, Math.min(y1, y2));
            int maxY = Math.min(Vars.world.height() - 1, Math.max(y1, y2));

            linePlans.clear();
            int planRotation = type.rotate ? rotation : 0;
            for(int x = minX; x <= maxX; x++){
                for(int y = minY; y <= maxY; y++){
                    BuildPlan plan = new BuildPlan(x, y, planRotation, type, type.nextConfig());
                    plan.animScale = 1f;
                    linePlans.add(plan);
                }
            }
            return;
        }
        super.updateLine(x1, y1, x2, y2);
    }

    @Override
    protected void flushPlans(Seq<BuildPlan> plans){
        if(plans == linePlans && block != null && SubfloorRules.isUnderlay(block)){
            flushUnderlayPlans(plans, false);
            return;
        }
        super.flushPlans(plans);
    }

    @Override
    protected void flushPlansReverse(Seq<BuildPlan> plans){
        if(plans == linePlans && block != null && SubfloorRules.isUnderlay(block)){
            flushUnderlayPlans(plans, true);
            return;
        }
        super.flushPlansReverse(plans);
    }

    /**
     * 提交矩形的原版虚影批量计划：
     * - 空地/无效格交给原版 flushPlans 逐格校验并独立入队（无效格单格跳过）；
     * - 触及已有同队建筑的格子立即发起整栋补铺请求，不再把底置虚影送进玩家计划队列，
     *   避免原版 BuilderComp 在 Planner 转换前就把建筑格上的无效底置计划清掉。
     */
    private void flushUnderlayPlans(Seq<BuildPlan> plans, boolean reverse){
        if(Vars.player == null || Vars.world == null || SubfloorLayer.current == null || plans == null || plans.size == 0) return;
        Team team = Vars.player.team();
        Block underlay = TriLogistics.subfloorDuct;
        Seq<BuildPlan> accepted = new Seq<>();
        IntSet touchedBuildings = new IntSet();

        if(reverse){
            for(int i = plans.size - 1; i >= 0; i--) collectUnderlayPlan(plans.get(i), team, underlay, accepted, touchedBuildings);
        }else{
            for(int i = 0; i < plans.size; i++) collectUnderlayPlan(plans.get(i), team, underlay, accepted, touchedBuildings);
        }

        if(accepted.size > 0){
            if(reverse){
                super.flushPlansReverse(accepted);
            }else{
                super.flushPlans(accepted);
            }
        }
    }

    private void collectUnderlayPlan(BuildPlan plan, Team team, Block underlay, Seq<BuildPlan> accepted, IntSet touchedBuildings){
        if(plan == null || plan.breaking || plan.block == null || !SubfloorRules.isUnderlay(plan.block)) return;
        Tile tile = Vars.world.tile(plan.x, plan.y);
        if(tile == null) return;
        if(SubfloorLayer.current.get(plan.x, plan.y) != null) return;
        if(!SubfloorRules.canPlaceUnderlayOn(tile)) return;

        Building build = tile.build;
        if(build != null){
            if(SubfloorRules.isUnderlay(build.block) || build instanceof ConstructBuild) return;
            if(build.team != team) return;
            int anchorX = build.tileX(), anchorY = build.tileY();
            if(!touchedBuildings.add(Point2.pack(anchorX, anchorY))) return;
            if(SubfloorSystem.jobForBuilding(build) != null) return;
            int missing = SubfloorPlanner.countMissing(build, team);
            if(missing <= 0) return;
            if(!SubfloorPlanner.canRetrofit(build, team)) return;
            if(!SubfloorPlanner.canAffordCost(team, underlay.requirements, missing)) return;
            SubfloorSystem.requestRetrofit(build, team);
            return;
        }

        accepted.add(plan);
    }

    @Override
    public boolean validPlace(int x, int y, Block type, int rotation, BuildPlan ignore, boolean ignoreUnits){
        if(Vars.world == null) return false;
        if(SubfloorRules.isUnderlay(type)){
            Tile tile = Vars.world.tile(x, y);
            if(tile == null || !SubfloorRules.canPlaceUnderlayOn(tile)) return false;
            if(SubfloorLayer.current != null && SubfloorLayer.current.get(x, y) != null) return false;

            if(super.validPlace(x, y, type, rotation, ignore, ignoreUnits)){
                return true;
            }

            // 已存在的同队建筑：若可补铺整栋缺失支撑，则放行该格的底层计划/虚影。
            // 该计划提交后会由 SubfloorPlanner.enforcePlayerPlans 转成整栋补铺请求。
            if(Vars.player == null || tile.build == null) return false;
            Building target = tile.build;
            if(SubfloorRules.isUnderlay(target.block) || target instanceof ConstructBuild) return false;
            Team team = Vars.player.team();
            if(target.team != team) return false;
            if(SubfloorSystem.jobForBuilding(target) != null) return true;
            int missing = SubfloorPlanner.countMissing(target, team);
            return missing > 0 && SubfloorPlanner.canRetrofit(target, team)
                && SubfloorPlanner.canAffordCost(team, TriLogistics.subfloorDuct.requirements, missing);
        }

        if(!super.validPlace(x, y, type, rotation, ignore, ignoreUnits)) return false;
        if(Vars.player == null) return true;

        // 蓝图批量预览/入队时 selectPlans 里已包含缺失格的底层计划，允许上层保持有效并被 Planner 暂存。
        Iterable<BuildPlan> pending = null;
        if(selectPlans != null){
            for(int i = 0; i < selectPlans.size; i++){
                BuildPlan p = selectPlans.get(i);
                if(p != null && !p.breaking && p.block == type && p.x == x && p.y == y){
                    pending = selectPlans;
                    break;
                }
            }
        }
        return SubfloorRules.foundationAllowsPlacement(Vars.player.team(), x, y, type, pending);
    }

    /** 在客户端加载后替换原版桌面输入器；若已被其他模组替换为自定义子类则保持不动。 */
    public static void install(){
        try{
            if(Vars.control == null) return;
            InputHandler current = Vars.control.input;
            if(current == null || current instanceof SubfloorInput) return;
            if(current.getClass() == DesktopInput.class){
                Vars.control.setInput(new SubfloorInput());
                Log.info("[Subfloor] desktop input wrapper installed");
            }else{
                Log.warn("[Subfloor] input wrapper skipped, current input is @", current.getClass().getName());
            }
        }catch(Throwable t){
            Log.err("[Subfloor] failed to install placement validity hook", t);
        }
    }
}