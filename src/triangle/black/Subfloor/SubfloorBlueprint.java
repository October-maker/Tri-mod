package triangle.black.Subfloor;

import arc.Core;
import arc.math.geom.Point2;
import arc.struct.Queue;
import arc.struct.Seq;
import arc.util.Log;
import mindustry.Vars;
import mindustry.core.World;
import mindustry.entities.units.BuildPlan;
import mindustry.game.Schematic;
import mindustry.game.Team;
import mindustry.gen.Unit;
import mindustry.input.Binding;
import mindustry.input.DesktopInput;
import mindustry.input.PlaceMode;
import mindustry.input.Placement;
import mindustry.world.Block;
import mindustry.world.Tile;
import triangle.content.TriLogistics;

/**
 * 蓝图支持：复制时把被上层建筑遮盖的底层格作为额外的底层 Stile 注入蓝图，
 * 粘贴时底层计划随蓝图一起生成；SubfloorPlanner 会把上方建筑暂存到等待队列，
 * 待其 N×N 足迹的底层全部建成后再交还原版施工队列，保证先底后上。
 * 底层变体在计划阶段按落点地形重算，避免在普通地面凭空生成矿脉。
 */
public final class SubfloorBlueprint{
    public static final String tagKey = "triangle-subfloor-v1";

    private static int startX = -1, startY = -1;

    private static class Staged{
        BuildPlan plan;
        Team team;
        int life;
    }

    private static final Seq<Staged> staged = new Seq<>();

    private SubfloorBlueprint(){}

    public static void reset(){
        startX = startY = -1;
        staged.clear();
    }

    public static void stageTop(BuildPlan plan){
        if(plan == null) return;
        for(Staged s : staged){
            if(s.plan.x == plan.x && s.plan.y == plan.y && s.plan.block == plan.block && s.plan.rotation == plan.rotation){
                return;
            }
        }
        Staged s = new Staged();
        s.plan = plan;
        s.team = Vars.player != null ? Vars.player.team() : Team.sharded;
        s.life = 0;
        staged.add(s);
    }

    public static void update(){
        if(Vars.state == null || !Vars.state.isGame() || Vars.world == null || SubfloorLayer.current == null) return;
        if(Vars.player == null || Vars.control == null || Vars.control.input == null || Core.scene == null) return;
        captureSchematic();
        promoteStaged();
    }

    private static void promoteStaged(){
        if(staged.size == 0) return;
        Unit unit = Vars.player.unit();
        if(unit == null){
            staged.clear();
            return;
        }
        Queue<BuildPlan> plans = unit.plans();
        for(int i = staged.size - 1; i >= 0; i--){
            Staged s = staged.get(i);
            int x = s.plan.x, y = s.plan.y;
            Block block = s.plan.block;
            if(SubfloorRules.hasFullFoundation(s.team, x, y, block)){
                staged.remove(i);
                plans.addLast(s.plan);
            }else{
                s.life++;
                // 若底层计划已被取消或失败（且没有新的底层计划，地基仍不完整），丢弃等待中的上层计划。
                boolean hasPending = hasPendingUnderlayFor(plans, s.team, x, y, block);
                boolean hasAnyMissingScheduled = false;
                int minX = SubfloorRules.footprintMinX(x, block), maxX = SubfloorRules.footprintMaxX(x, block);
                int minY = SubfloorRules.footprintMinY(y, block), maxY = SubfloorRules.footprintMaxY(y, block);
                for(int cx = minX; cx <= maxX; cx++){
                    for(int cy = minY; cy <= maxY; cy++){
                        if(SubfloorLayer.current.get(cx, cy) != null) continue;
                        for(BuildPlan p : plans){
                            if(!p.breaking && SubfloorRules.isUnderlay(p.block) && p.x == cx && p.y == cy){
                                hasAnyMissingScheduled = true;
                                break;
                            }
                        }
                    }
                }
                if(!hasPending && !hasAnyMissingScheduled && s.life > 30){
                    staged.remove(i);
                }
            }
        }
    }

    private static boolean underlaySite(Tile tile){
        return tile != null && tile.build instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild cb
            && cb.current != null && SubfloorRules.isUnderlay(cb.current);
    }

    /** 队列中是否已为 footprint 的所有缺失格排入底层计划（含已开工但尚未完工的外壳工地）。 */
    public static boolean hasPendingUnderlayFor(Iterable<BuildPlan> plans, Team team, int x, int y, Block upper){
        SubfloorLayer layer = SubfloorLayer.current;
        if(layer == null || plans == null || upper == null) return false;
        boolean anyMissing = false;
        int minX = SubfloorRules.footprintMinX(x, upper), maxX = SubfloorRules.footprintMaxX(x, upper);
        int minY = SubfloorRules.footprintMinY(y, upper), maxY = SubfloorRules.footprintMaxY(y, upper);
        for(int cx = minX; cx <= maxX; cx++){
            for(int cy = minY; cy <= maxY; cy++){
                SubfloorCell cell = layer.get(cx, cy);
                if(cell != null){
                    if(cell.team != team) return false;
                    continue;
                }
                anyMissing = true;
                if(underlaySite(Vars.world.tile(cx, cy))) continue;
                if(layer.hasActiveJobCovering(team, cx, cy)) continue;
                boolean found = false;
                for(BuildPlan p : plans){
                    if(p != null && !p.breaking && SubfloorRules.isUnderlay(p.block) && p.x == cx && p.y == cy){
                        found = true;
                        break;
                    }
                }
                if(!found) return false;
            }
        }
        return anyMissing;
    }

    /** footprint 内是否至少有一个底层计划在等待施工（用于蓝图等待超时判断）。 */
    public static boolean hasAnyUnderlayPlan(Queue<BuildPlan> plans, int x, int y, Block upper){
        if(plans == null || upper == null) return false;
        int minX = SubfloorRules.footprintMinX(x, upper), maxX = SubfloorRules.footprintMaxX(x, upper);
        int minY = SubfloorRules.footprintMinY(y, upper), maxY = SubfloorRules.footprintMaxY(y, upper);
        for(int cx = minX; cx <= maxX; cx++){
            for(int cy = minY; cy <= maxY; cy++){
                for(BuildPlan p : plans){
                    if(p != null && !p.breaking && SubfloorRules.isUnderlay(p.block) && p.x == cx && p.y == cy) return true;
                }
            }
        }
        return false;
    }

    private static void captureSchematic(){
        if(Vars.control.input == null || Vars.player == null || Vars.player.dead()) return;
        if(!(Vars.control.input instanceof DesktopInput desktop)) return;

        if(Core.input.keyTap(Binding.schematicSelect)
            && !Core.scene.hasKeyboard()
            && desktop.mode != PlaceMode.breaking
            && !desktop.locked()){
            startX = World.toTile(Core.input.mouseWorld().x);
            startY = World.toTile(Core.input.mouseWorld().y);
        }

        if(!Core.input.keyRelease(Binding.schematicSelect) || startX == -1 || startY == -1) return;
        int x = startX, y = startY;
        startX = startY = -1;
        if(Core.scene.hasDialog() || Core.scene.hasKeyboard() || desktop.locked()) return;
        if(desktop.selectX != -1 || desktop.selectY != -1) return;

        int x2 = World.toTile(Core.input.mouseWorld().x);
        int y2 = World.toTile(Core.input.mouseWorld().y);
        Placement.NormalizeResult area = Placement.normalizeArea(x, y, x2, y2, 0, false, Vars.maxSchematicSize);
        if(!selectionHasLayer(area.x, area.y, area.x2, area.y2)) return;

        desktop.schemX = -1;
        desktop.schemY = -1;
        try{
            Schematic schem = Vars.schematics.create(area.x, area.y, area.x2, area.y2);
            if(schem == null || schem.tiles.isEmpty()) return;
            injectUnderlay(schem, area.x, area.y, area.x2, area.y2);
            desktop.lastSchematic = schem;
            desktop.useSchematic(schem, true);
        }catch(Throwable t){
            Log.err("[Subfloor] schematic copy failed", t);
        }
    }

    private static boolean selectionHasLayer(int x, int y, int x2, int y2){
        SubfloorLayer layer = SubfloorLayer.current;
        if(layer == null) return false;
        for(int cx = x; cx <= x2; cx++){
            for(int cy = y; cy <= y2; cy++){
                if(layer.get(cx, cy) != null) return true;
                Tile tile = Vars.world.tile(cx, cy);
                if(tile != null && tile.block() instanceof SubfloorDuct) return true;
            }
        }
        return false;
    }

    private static void injectUnderlay(Schematic schem, int x, int y, int x2, int y2){
        SubfloorLayer layer = SubfloorLayer.current;
        Seq<Schematic.Stile> under = new Seq<>();
        int width = Math.max(1, schem.width > 0 ? schem.width : x2 - x + 1);
        int height = Math.max(1, schem.height > 0 ? schem.height : y2 - y + 1);
        // 复现 Schematics.create 对多格建筑越界的边界扩展，得到蓝图坐标原点。
        int ox = x, oy = y;
        arc.struct.ObjectSet<mindustry.gen.Building> seen = new arc.struct.ObjectSet<>();
        for(int cx = x; cx <= x2; cx++){
            for(int cy = y; cy <= y2; cy++){
                mindustry.gen.Building b = Vars.world.build(cx, cy);
                if(b == null || b.block == null || !seen.add(b)) continue;
                Block realBlock = b instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild cb && cb.current != null ? cb.current : b.block;
                if(realBlock == null || (!realBlock.isVisible() && !(realBlock instanceof mindustry.world.blocks.storage.CoreBlock))) continue;
                // 与原版 Schematics.create 一致：以建筑锚点 + Block.sizeOffset 扩选最小坐标。
                int minTileX = b.tileX() + realBlock.sizeOffset;
                int minTileY = b.tileY() + realBlock.sizeOffset;
                ox = Math.min(ox, minTileX);
                oy = Math.min(oy, minTileY);
            }
        }
        for(int cx = x; cx <= x2; cx++){
            for(int cy = y; cy <= y2; cy++){
                SubfloorCell cell = layer.get(cx, cy);
                if(cell == null) continue;
                Tile tile = Vars.world.tile(cx, cy);
                if(tile == null) continue;
                // 未覆盖且可见的底层外壳已经由原版 Schematics.create 收进蓝图，避免重复；
// 隐藏的矿脉变体以及被上方方块遮盖的底层格需要手动注入。
                if(tile.block() instanceof SubfloorDuct && tile.block().isVisible()) continue;
                int rx = cx - ox;
                int ry = cy - oy;
                if(rx < 0 || ry < 0 || rx >= width || ry >= height) continue;
                under.add(new Schematic.Stile(TriLogistics.subfloorDuct, rx, ry, null, (byte)0));
            }
        }
        if(under.size > 0){
            Seq<Schematic.Stile> merged = new Seq<>();
            merged.addAll(under);
            merged.addAll(schem.tiles);
            schem.tiles.clear();
            schem.tiles.addAll(merged);
        }
        if(schem.tags == null) schem.tags = new arc.struct.StringMap();
        schem.tags.put(tagKey, "underlay=" + under.size + ";w=" + width + ";h=" + height);
    }
}