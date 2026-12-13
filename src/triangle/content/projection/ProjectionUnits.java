package triangle.content.projection;

import mindustry.type.UnitType;
import triangle.black.TriDebugMode;

/** 投影模组的单位：效应器（effectors）。 */
public class ProjectionUnits{

    /** 效应器：由投影核心生成的小型飞行建造/采矿单位。 */
    public static UnitType effectors;

    public static void load(){
        effectors = new UnitType("effectors");
        effectors.flying = true;
        effectors.speed = 8f;
        effectors.rotateSpeed = 64f;
        effectors.hitSize = 8f;
        effectors.health = 128f;
        effectors.armor = 4f;
        effectors.itemCapacity = 48;
        effectors.engineSize = 4f;
        effectors.engineOffset = 4f;
        effectors.targetAir = false;
        effectors.range = 128f;
        effectors.circleTarget = true;
        effectors.mineTier = 2;
        effectors.mineSpeed = 1f;
        effectors.buildSpeed = 1f;
        // 不可被选为目标、不可被击中：纯建造单位
        effectors.targetable = false;
        effectors.hittable = false;
        effectors.alwaysUnlocked = false;
        effectors.hideDatabase = !TriDebugMode.enabled();
    }
}
