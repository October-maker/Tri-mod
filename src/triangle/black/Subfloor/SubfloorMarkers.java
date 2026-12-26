package triangle.black.Subfloor;

import arc.graphics.g2d.TextureRegion;
import mindustry.content.Blocks;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.environment.OverlayFloor;

/** 隐藏的覆盖层标记。 */
public final class SubfloorMarkers{
    public static Block generic;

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
    }

    public static Block generic(){
        return generic == null ? Blocks.air : generic;
    }

    public static Block markerFor(SubfloorCell cell){
        return generic();
    }
}