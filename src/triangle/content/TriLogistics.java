package triangle.content;

import mindustry.content.Items;
import mindustry.type.Category;
import mindustry.type.ItemStack;
import mindustry.world.meta.BuildVisibility;
import triangle.black.Subfloor.SubfloorDuct;
import triangle.black.Subfloor.SubfloorMarkers;

/** 底置物流管相关内容注册。 */
public final class TriLogistics{
    public static SubfloorDuct subfloorDuct;

    private TriLogistics(){}

    public static void load(){
        SubfloorMarkers.load();

        ItemStack[] req = {
            new ItemStack(TriItems.TiAlloy, 1),
            new ItemStack(TriItems.FeSteel, 1),
            new ItemStack(Items.metaglass, 1)
        };

        subfloorDuct = new SubfloorDuct("subfloorDuct");
        subfloorDuct.requirements(Category.distribution, BuildVisibility.shown, copy(req));
        subfloorDuct.buildTime = 20f;
    }

    private static ItemStack[] copy(ItemStack[] src){
        ItemStack[] out = new ItemStack[src.length];
        for(int i = 0; i < src.length; i++) out[i] = new ItemStack(src[i].item, src[i].amount);
        return out;
    }
}