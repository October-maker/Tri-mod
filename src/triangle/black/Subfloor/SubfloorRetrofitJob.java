package triangle.black.Subfloor;

import arc.math.Mathf;
import mindustry.Vars;
import mindustry.game.Team;
import mindustry.gen.Unit;
import mindustry.type.ItemStack;
import mindustry.world.Block;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.modules.ItemModule;
import triangle.content.TriLogistics;

/**
 * 事后补铺支撑结构的单个建造任务。
 *
 * <p>由于被补铺的上方建筑仍占据原版 Tile.build（施工期间只是禁用它而不是拆除），
 * 这里用一个平行施工任务复刻原版 ConstructBlock.ConstructBuild 的规则：
 * 需要玩家建造单位在建造范围内，按单位的 buildSpeed 推进一条总进度，
 * 从核心按进度扣除材料；一个任务对应整个 N×N 方阵，完工时所有缺失支撑格同时生效。
 * 材料按缺失格数计算，工期也按缺失格数累加（等价于把 N 格当成同一个建筑一次建完）。
 */
public class SubfloorRetrofitJob{
    public int id;
    public int ox, oy;
    public Team team;
    public Block upperBlock;
    public int minX, maxX, minY, maxY;
    public int missing;
    /** 发起请求的建造单位 id；找不到时回退到玩家当前单位/范围内任意同队建造单位。 */
    public int builderUnitId = -1;
    /** 施工前上方建筑的 enabled 状态，完工/取消时恢复。 */
    public boolean prevEnabled = true;

    public float progress;
    public float buildCost;
    public ItemStack[] requirements = new ItemStack[0];
    public float[] accumulator = new float[0];
    public float[] totalAccumulator = new float[0];
    public int[] itemsLeft = new int[0];

    public SubfloorRetrofitJob(){}

    public static SubfloorRetrofitJob create(int id, int ox, int oy, Team team, Block upperBlock, int missing, int builderUnitId, boolean prevEnabled){
        SubfloorRetrofitJob job = new SubfloorRetrofitJob();
        job.id = id;
        job.ox = ox;
        job.oy = oy;
        job.team = team;
        job.upperBlock = upperBlock;
        job.missing = missing;
        job.builderUnitId = builderUnitId;
        job.prevEnabled = prevEnabled;
        job.minX = SubfloorRules.footprintMinX(ox, upperBlock);
        job.maxX = SubfloorRules.footprintMaxX(ox, upperBlock);
        job.minY = SubfloorRules.footprintMinY(oy, upperBlock);
        job.maxY = SubfloorRules.footprintMaxY(oy, upperBlock);
        float multiplier = Vars.state == null ? 1f : Vars.state.rules.buildCostMultiplier;
        job.buildCost = Math.max(0.0001f, TriLogistics.subfloorDuct.buildTime * multiplier * missing);
        ItemStack[] base = TriLogistics.subfloorDuct.requirements;
        job.requirements = new ItemStack[base.length];
        for(int i = 0; i < base.length; i++){
            job.requirements[i] = new ItemStack(base[i].item, base[i].amount * missing);
        }
        job.initArrays();
        return job;
    }

    public void initArrays(){
        int n = requirements.length;
        accumulator = new float[n];
        totalAccumulator = new float[n];
        itemsLeft = new int[n];
        float multiplier = Vars.state == null ? 1f : Vars.state.rules.buildCostMultiplier;
        for(int i = 0; i < n; i++){
            itemsLeft[i] = Mathf.round(requirements[i].amount * multiplier);
        }
    }

    public float percent(){
        return Mathf.clamp(progress) * 100f;
    }

    /**
     * 推进施工进度，逻辑与原版 {@code ConstructBuild.construct(...)} 保持一致：
     * 先按当前核心库存计算可推进量并扣除，进度满后再检查剩余材料是否足够完工。
     *
     * @return 是否达到完工条件
     */
    public boolean construct(Unit builder, CoreBuild core, float amount){
        if(Vars.state == null || builder == null) return false;
        if(accumulator == null || totalAccumulator == null || itemsLeft == null
            || accumulator.length != requirements.length || totalAccumulator.length != requirements.length || itemsLeft.length != requirements.length){
            initArrays();
        }
        boolean infinite = team.rules().infiniteResources || Vars.state.rules.infiniteResources;
        float maxProgress = core == null || team.rules().infiniteResources ? amount : checkRequired(core.items, amount, false);

        for(int i = 0; i < requirements.length; i++){
            int reqamount = Mathf.round(Vars.state.rules.buildCostMultiplier * requirements[i].amount);
            accumulator[i] += Math.min(reqamount * maxProgress, reqamount - totalAccumulator[i]);
            totalAccumulator[i] = Math.min(totalAccumulator[i] + reqamount * maxProgress, reqamount);
        }

        maxProgress = core == null || team.rules().infiniteResources ? maxProgress : checkRequired(core.items, maxProgress, true);
        progress = Mathf.clamp(progress + maxProgress);

        if(progress >= 1f || Vars.state.rules.infiniteResources){
            boolean canFinish = true;
            if(!infinite){
                for(int i = 0; i < itemsLeft.length; i++){
                    if(itemsLeft[i] > 0){
                        if(core != null && core.items.has(requirements[i].item, itemsLeft[i])){
                            core.items.remove(requirements[i].item, itemsLeft[i]);
                            itemsLeft[i] = 0;
                        }else{
                            canFinish = false;
                            break;
                        }
                    }
                }
            }
            if(canFinish) return true;
        }
        return false;
    }

    private float checkRequired(ItemModule inventory, float amount, boolean remove){
        float maxProgress = amount;
        boolean infinite = team.rules().infiniteResources || Vars.state.rules.infiniteResources;
        for(int i = 0; i < requirements.length; i++){
            if(itemsLeft[i] == 0) continue;
            int sclamount = Mathf.round(Vars.state.rules.buildCostMultiplier * requirements[i].amount);
            int required = (int)accumulator[i];

            if(inventory.get(requirements[i].item) == 0 && sclamount != 0){
                maxProgress = 0f;
            }else if(required > 0){
                int maxUse = Math.min(required, inventory.get(requirements[i].item));
                float fraction = maxUse / (float)required;
                maxProgress = Math.min(maxProgress, maxProgress * fraction);
                accumulator[i] -= maxUse;
                if(remove && !infinite){
                    inventory.remove(requirements[i].item, maxUse);
                    itemsLeft[i] -= maxUse;
                }
            }
        }
        return maxProgress;
    }

    /** 取消任务时把已经按进度扣除的材料退回核心（受核心存储容量限制）。 */
    public void refundConsumed(CoreBuild core){
        if(core == null || Vars.state == null || Vars.state.rules.infiniteResources) return;
        for(int i = 0; i < requirements.length && i < itemsLeft.length; i++){
            int sclamount = Mathf.round(Vars.state.rules.buildCostMultiplier * requirements[i].amount);
            int consumed = Math.max(0, sclamount - itemsLeft[i]);
            if(consumed <= 0) continue;
            int accepting = Math.min(consumed, core.storageCapacity - core.items.get(requirements[i].item));
            if(accepting > 0) core.items.add(requirements[i].item, accepting);
        }
    }
}