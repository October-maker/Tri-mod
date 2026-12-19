package triangle.black.Subfloor;

import arc.Core;
import arc.graphics.g2d.TextureRegion;
import arc.scene.ui.layout.Table;
import arc.util.Strings;
import mindustry.content.Blocks;
import mindustry.gen.Building;
import mindustry.graphics.MultiPacker;
import mindustry.type.Item;
import mindustry.type.Liquid;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.ConstructBlock;

/**
 * 普通底置物流管。每格提供每种物品 25、每种液体 10 的共享容量。
 * 未覆盖时作为真实 1×1 方块存在（仅作层的外壳），被覆盖后上方方块占据 Tile.build，层数据继续保留。
 */
public class SubfloorDuct extends Block{
    public SubfloorDuct(String name){
        super(name);
        size = 1;
        health = 160;
        itemCapacity = SubfloorRules.ordinaryItemCap;
        liquidCapacity = SubfloorRules.ordinaryLiquidCap;
        hasItems = true;
        hasLiquids = true;
        outputsLiquid = false;
        solid = false;
        rotate = false;
        placeableLiquid = true;
        replaceable = true;
        update = true;
        saveConfig = false;
        copyConfig = false;
        configurable = true;
        breakable = true;
        rebuildable = false;
        buildType = SubfloorShellBuild::new;
    }

    @Override
    public boolean canPlaceOn(Tile tile, mindustry.game.Team team, int rotation){
        if(tile == null || tile.floor() == null) return false;
        if(tile.floor().isDeep()) return false;
        if(tile.overlay() != null && tile.overlay().isLiquid) return false;
        return true;
    }

    @Override
    public boolean canReplace(Block existing){
        // 参数是目标格上已有的方块。保留原版规则：允许覆盖空气/可替换地形，不允许直接替换已有建筑；
        // 已建建筑的事后补铺由 SubfloorPlanner 处理，未覆盖外壳被上层替换由 canBeReplaced 放行。
        return super.canReplace(existing);
    }

    @Override
    public void load(){
        super.load();
        // 缺少手绘连通贴图时使用游戏自带的 error/ohno 贴图，便于直观看出底层位置。
        region = Core.atlas.find("error");
        fullIcon = region;
        uiIcon = region;
    }

    @Override
    public void drawBase(Tile tile){
    }

    @Override
    protected TextureRegion[] icons(){
        return new TextureRegion[]{SubfloorRenderer.iconFor(this)};
    }

    public static class SubfloorShellBuild extends Building{
        public transient SubfloorCell cell;

        @Override
        public void created(){
            super.created();
            if(SubfloorLayer.current != null && tile != null){
                cell = SubfloorLayer.current.get(tile.x, tile.y);
                if(cell == null){
                    boolean resource = block instanceof SubfloorResourceDuct;
                    cell = SubfloorLayer.current.addCell(tile.x, tile.y, team, resource);
                    cell.originalOverlay = SubfloorLayer.normalizeOverlay(tile.overlay());
                }
                cell.team = team;
                bindModule();
            }
        }

        public void bindModule(){
            if(cell != null && cell.comp != null){
                items = cell.comp.items;
                liquids = cell.comp.liquids;
            }
        }

        @Override
        public void updateTile(){
            if(cell == null || cell.comp == null || items != cell.comp.items || liquids != cell.comp.liquids){
                if(SubfloorLayer.current != null && tile != null){
                    SubfloorCell found = SubfloorLayer.current.get(tile.x, tile.y);
                    if(found != null){
                        cell = found;
                        bindModule();
                    }
                }
            }
        }

        @Override
        public int getMaximumAccepted(Item item){
            if(cell == null || cell.comp == null) return 0;
            return Math.max(0, cell.comp.itemCap - cell.comp.items.get(item));
        }

        @Override
        public boolean acceptItem(Building source, Item item){
            return cell != null && cell.comp != null && cell.comp.items.get(item) < cell.comp.itemCap;
        }

        @Override
        public void handleItem(Building source, Item item){
            if(cell == null || cell.comp == null || item == null) return;
            int current = cell.comp.items.get(item);
            if(current < cell.comp.itemCap){
                cell.comp.items.add(item, 1);
                cell.comp.markActive(arc.util.Time.time + 0.35f);
                SubfloorSystem.markDirty();
            }
        }

        @Override
        public boolean acceptLiquid(Building source, Liquid liquid){
            return cell != null && cell.comp != null && cell.comp.liquidCap > 0f
                && cell.comp.liquids.get(liquid) < cell.comp.liquidCap;
        }

        @Override
        public void handleLiquid(Building source, Liquid liquid, float amount){
            if(cell == null || cell.comp == null || liquid == null || amount <= 0f) return;
            float room = cell.comp.liquidCap - cell.comp.liquids.get(liquid);
            if(room > 0f){
                cell.comp.liquids.add(liquid, Math.min(amount, room));
                cell.comp.markActive(arc.util.Time.time + 0.35f);
                SubfloorSystem.markDirty();
            }
        }

        @Override
        public boolean canBeReplaced(Block replacement){
            // 上层规划由 SubfloorPlanner 统一校验完整基座；这里只阻止用底层自身互相替换。
            return replacement != null && !SubfloorRules.isUnderlay(replacement);
        }

        @Override
        public void buildConfiguration(Table table){
            if(cell == null || cell.comp == null) return;
            SubfloorComponent comp = cell.comp;
            table.add(Core.bundle.format("subfloor.ui.cells", comp.cells.size)).left().row();
            table.add(Core.bundle.format("subfloor.ui.itemsCap", comp.itemCap)).left().row();
            table.add(Core.bundle.format("subfloor.ui.liquidsCap", (int)comp.liquidCap)).left().row();
            final int[] count = {0};
            comp.items.each((item, amount) -> {
                if(amount > 0){
                    table.add("  " + item.localizedName + ": " + amount + " / " + comp.itemCap).left().row();
                    count[0]++;
                }
            });
            if(count[0] == 0){
                table.add("  " + Core.bundle.get("subfloor.ui.noItems")).left().row();
            }
            final int[] liquidCount = {0};
            comp.liquids.each((liquid, amount) -> {
                if(amount > 0.0001f){
                    table.add("  " + liquid.localizedName + ": " + Strings.fixed(amount, 1) + " / " + (int)comp.liquidCap).left().row();
                    liquidCount[0]++;
                }
            });
            if(liquidCount[0] == 0){
                table.add("  " + Core.bundle.get("subfloor.ui.noLiquids")).left().row();
            }
        }

        @Override
        public void onRemoved(){
            // 被上方施工替换或拆除时，SubfloorLayer 负责覆盖/恢复与拆并；外壳不删除格子。
            super.onRemoved();
        }
    }
}