package triangle.black.Subfloor;

import arc.graphics.g2d.TextureRegion;
import arc.struct.ObjectMap;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.type.Item;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.environment.OverlayFloor;

/** 隐藏的覆盖层标记：普通标记与按物品生成的矿脉标记（保留 itemDrop 供钻头读取）。 */
public final class SubfloorMarkers{
    public static Block generic;
    /** item -> 带 itemDrop 的隐藏覆盖标记。 */
    public static final ObjectMap<Item, Block> resourceMarkers = new ObjectMap<>();

    private SubfloorMarkers(){}

    public static class MarkerFloor extends OverlayFloor{
        public MarkerFloor(String name){
            super(name);
            variants = 0;
            supportsOverlay = false;
            supportsBeingOverlaid = true;
            playerUnmineable = false;
        }

        @Override
        public void load(){
            // 标记不显示自身贴图，但保留合法 region 以免其它系统读取贴图字段时报错。
            super.load();
            if(arc.Core.atlas != null){
                region = arc.Core.atlas.find("white");
                fullIcon = region;
                uiIcon = region;
            }
        }

        @Override
        public void drawBase(Tile tile){
        }

        @Override
        public void drawOverlay(Tile tile){
        }

        @Override
        public void createIcons(mindustry.graphics.MultiPacker packer){
        }
    }

    public static void load(){
        generic = new MarkerFloor("subfloor-marker");
        for(Item item : Vars.content.items()){
            resourceMarkers.put(item, markerForItem(item));
        }
    }

    private static Block markerForItem(Item item){
        MarkerFloor marker = new MarkerFloor("subfloor-marker-" + item.name);
        marker.itemDrop = item;
        marker.playerUnmineable = false;
        return marker;
    }

    public static Block generic(){
        return generic == null ? Blocks.air : generic;
    }

    public static Block forItem(Item item){
        if(item == null) return generic();
        Block found = resourceMarkers.get(item);
        // 不在运行时创建 Content：未在加载阶段预注册的物品退回通用标记，避免非法 Content ID。
        return found == null ? generic() : found;
    }

    public static Block markerFor(SubfloorCell cell){
        Block src = cell == null ? null : cell.originalOverlay;
        if(cell != null && cell.resource){
            Item drop = dropOf(src);
            if(drop != null) return forItem(drop);
        }
        return generic();
    }

    public static Item dropOf(Block overlay){
        if(overlay == null || overlay == Blocks.air) return null;
        return overlay.itemDrop;
    }
}