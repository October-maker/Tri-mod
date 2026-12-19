package triangle.black.Subfloor;

import arc.util.Log;
import mindustry.Vars;
import mindustry.entities.units.BuildPlan;
import mindustry.input.DesktopInput;
import mindustry.input.InputHandler;
import mindustry.world.Block;

/**
 * 桌面端输入处理器包装：只扩展原版 InputHandler.validPlace 的有效性判断，
 * 让原版放置虚影（drawPlan）、箭头、蓝图预览与 flushPlans 全部跟随底置基座是否完整。
 * 其余输入行为完全继承原版 DesktopInput。
 */
public class SubfloorInput extends DesktopInput{
    @Override
    public boolean validPlace(int x, int y, Block type, int rotation, BuildPlan ignore, boolean ignoreUnits){
        if(!super.validPlace(x, y, type, rotation, ignore, ignoreUnits)) return false;
        if(Vars.player == null) return true;
        // 注意：蓝图批量预览/入队时 selectPlans 里已包含缺失格的底层计划，允许上层保持有效并被 Planner 暂存。
        // 只有当前验证的确实是 selectPlans 中的计划时才把蓝图批次作为待建底层依据，避免影响单块虚影。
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
            }
        }catch(Throwable t){
            Log.err("[Subfloor] failed to install placement validity hook", t);
        }
    }
}