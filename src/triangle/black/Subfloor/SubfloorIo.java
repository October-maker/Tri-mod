package triangle.black.Subfloor;

import arc.struct.Seq;
import mindustry.type.Item;
import mindustry.type.Liquid;

/**
 * 自定义机器向底层物流池暴露产物/输入策略的接口。
 * 多配方工厂实现本接口，使传输系统只抽取配方产物并保护所有可能的输入。
 */
public interface SubfloorIo{
    /** 可作为共享库存来源的产物（不包含受保护输入）。 */
    Seq<Item> subfloorOutputItems();

    Seq<Liquid> subfloorOutputLiquids();

    /** 自身配方会消耗的内容，禁止被抽走。 */
    boolean subfloorProtectsItem(Item item);

    boolean subfloorProtectsLiquid(Liquid liquid);
}