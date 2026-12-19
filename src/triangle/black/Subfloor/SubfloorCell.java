package triangle.black.Subfloor;

import mindustry.game.Team;
import mindustry.world.Block;

/** 独立底层建筑层中的单格记录。 */
public class SubfloorCell{
    public int x, y;
    public Team team;
    public boolean resource;
    /** bit0 上, bit1 右, bit2 下, bit3 左。 */
    public int mask;
    public SubfloorComponent comp;

    public static final int UNCOVERED = 0;
    public static final int PENDING_CONSTRUCT = 1;
    public static final int COVERED = 2;
    public int state = UNCOVERED;

    /** 被底层替换前的原版覆盖层（可能为 null/air）。 */
    public Block originalOverlay;
    /** 已覆盖/施工中的上方方块。 */
    public Block upperBlock;
    public int upperOriginX = -1, upperOriginY = -1;
    /** 最近一次调运时间，用于渲染高亮。 */
    public float activeUntil;

    public SubfloorCell(int x, int y, Team team, boolean resource){
        this.x = x;
        this.y = y;
        this.team = team;
        this.resource = resource;
    }

    public int pos(){
        return arc.math.geom.Point2.pack(x, y);
    }

    public boolean covered(){
        return state == COVERED || state == PENDING_CONSTRUCT;
    }
}