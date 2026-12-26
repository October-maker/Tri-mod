package triangle.black.Subfloor;

import arc.struct.Seq;
import mindustry.game.Team;
import mindustry.world.modules.ItemModule;

/** 一个四向连通分量：共享物品与多液种库存，容量按格子累加。 */
public class SubfloorComponent{
    public int id;
    public Team team;
    public final Seq<SubfloorCell> cells = new Seq<>();
    public final ItemModule items = new ItemModule();
    public final SharedLiquidModule liquids = new SharedLiquidModule();
    /** 每种物品的独立上限。 */
    public int itemCap;
    /** 每种液体的独立上限。 */
    public float liquidCap;
    public float activeUntil;

    public SubfloorComponent(int id, Team team){
        this.id = id;
        this.team = team;
    }

    public void recalc(){
        int ic = 0;
        float lc = 0f;
        for(SubfloorCell cell : cells){
            ic += SubfloorRules.itemCapPerCell;
            lc += SubfloorRules.liquidCapPerCell;
        }
        itemCap = ic;
        liquidCap = lc;
        liquids.capPerType = lc;
    }

    public void markActive(float until){
        activeUntil = Math.max(activeUntil, until);
        for(SubfloorCell cell : cells) cell.activeUntil = Math.max(cell.activeUntil, until);
    }
}