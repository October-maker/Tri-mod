package triangle.content.projection;

import arc.graphics.Color;
import mindustry.type.Item;
import triangle.black.TriDebugMode;

/**
 * 投影模组的物品。
 *
 * <p>内容 id 保持原模组的 {@code 投影基质}，因为地图按内容名/顺序引用方块；
 * 模组名变化后 Mindustry 会自动把内容名转换为 {@code triangle-投影基质}，
 * 贴图 {@code assets/sprites/item/投影基质.png} 也会被打包成同名 region。
 */
public class ProjectionItems{

    /** 投影基质：所有投影建筑的唯一建材。 */
    public static Item projectionMatrix;

    public static void load(){
        projectionMatrix = new Item("投影基质", Color.valueOf("FFFFFF"));
        projectionMatrix.explosiveness = 0f;
        projectionMatrix.flammability = 0f;
        projectionMatrix.radioactivity = 0f;
        projectionMatrix.hardness = 1;
        projectionMatrix.charge = 0f;
        projectionMatrix.cost = 0f;
        // 与投影模组一致：不默认解锁，仅在调试模式打开时通过 buildVisibility 暴露
        projectionMatrix.alwaysUnlocked = false;
        // 调试模式关闭时不出现在核心数据库
        projectionMatrix.hideDatabase = !TriDebugMode.enabled();
    }
}
