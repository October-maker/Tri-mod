package triangle.black.Subfloor;

import arc.Core;
import arc.Events;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Lines;
import arc.graphics.g2d.TextureRegion;
import arc.struct.ObjectMap;
import arc.util.Time;
import mindustry.Vars;
import mindustry.core.World;
import mindustry.game.EventType;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.graphics.Layer;
import mindustry.world.Block;
import mindustry.world.Tile;

/** 底层物流层渲染：原版覆盖层之上、原版建筑层之下绘制 16 态连通贴图，覆盖格另叠加低透明度纹理。 */
public final class SubfloorRenderer{
    private static final Color highlight = Color.valueOf("ffe08a");
    private static final Color okColor = Color.valueOf("76e08a");
    private static final Color badColor = Color.valueOf("f05d5d");

    private static final ObjectMap<String, TextureRegion> regionCache = new ObjectMap<>();
    private static boolean initialized;

    // 与 MRF 堆叠上限提示同款的世界悬浮文字（直接复用原版 Block.drawPlaceText）。
    private static Block placeHintBlock;
    private static int placeHintX, placeHintY;
    private static String placeHintText;
    private static boolean placeHintValid;
    private static float placeHintUntil = -1f;
    private static final float placeHintDuration = 2.2f;

    private SubfloorRenderer(){}

    public static void init(){
        if(initialized) return;
        initialized = true;
        Events.run(EventType.Trigger.draw, () -> {
            Draw.draw(Layer.blockUnder, () -> drawLayer(false));
            Draw.draw(Layer.blockAfterCracks, () -> {
                drawLayer(true);
                drawHints();
                drawPlaceHint();
            });
        });
    }

    /** 在指定方块/放置计划的上方显示与原版放置提示同样式的悬浮文字。 */
    public static void showPlaceHint(Block anchorBlock, int x, int y, boolean valid, String text){
        if(anchorBlock == null || text == null || text.isEmpty()) return;
        placeHintBlock = anchorBlock;
        placeHintX = x;
        placeHintY = y;
        placeHintValid = valid;
        placeHintText = text;
        placeHintUntil = Time.time + placeHintDuration;
    }

    public static void clearPlaceHint(){
        placeHintBlock = null;
        placeHintText = null;
        placeHintUntil = -1f;
    }

    private static void drawPlaceHint(){
        if(placeHintBlock == null || placeHintText == null || placeHintUntil <= Time.time) return;
        placeHintBlock.drawPlaceText(placeHintText, placeHintX, placeHintY, placeHintValid);
    }

    private static TextureRegion white(){
        return Core.atlas != null ? Core.atlas.find("white") : null;
    }

    private static TextureRegion errorRegion(){
        return Core.atlas == null ? null : Core.atlas.find("error");
    }

    private static TextureRegion regionFor(boolean resource, int mask){
        String[] names = resource
            ? new String[]{
                "logistics/subfloor/subfloorResourceDuct-" + mask,
                "triangle-logistics/subfloor/subfloorResourceDuct-" + mask,
                "subfloorResourceDuct-" + mask,
                "triangle-subfloorResourceDuct-" + mask
            }
            : new String[]{
                "logistics/subfloor/subfloorDuct-" + mask,
                "triangle-logistics/subfloor/subfloorDuct-" + mask,
                "subfloorDuct-" + mask,
                "triangle-subfloorDuct-" + mask
            };
        for(String name : names){
            if(regionCache.containsKey(name)) return regionCache.get(name);
            if(Core.atlas != null && Core.atlas.has(name)){
                TextureRegion reg = Core.atlas.find(name);
                if(reg != null){
                    regionCache.put(name, reg);
                    return reg;
                }
            }
        }
        // 未绘制连通贴图时显示游戏自带的 error/ohno 贴图，提示该格是底层物流格。
        return errorRegion();
    }

    public static TextureRegion iconFor(Block block){
        TextureRegion reg = regionFor(block instanceof SubfloorResourceDuct, 15);
        if(reg != null) return reg;
        reg = regionFor(block instanceof SubfloorResourceDuct, 0);
        if(reg != null) return reg;
        return errorRegion();
    }

    private static void drawLayer(boolean coveredPass){
        SubfloorLayer layer = SubfloorLayer.current;
        if(layer == null || Vars.world == null || layer.all.size == 0) return;
        if(Core.camera == null) return;
        float s = Vars.tilesize;
        // 遍历层内全部格子；格子数量大时由图层稀疏性保证开销可控。
        TextureRegion wh = white();
        for(int i = 0; i < layer.all.size; i++){
            SubfloorCell cell = layer.all.get(i);
            boolean covered = cell.state == SubfloorCell.COVERED || cell.state == SubfloorCell.PENDING_CONSTRUCT;
            // 底层绘制全部格（被覆盖格随后在建筑层之上再叠低透明度连通纹理）。
            if(coveredPass && !covered) continue;
            drawCell(cell, covered ? 0.38f : 1f, wh);
        }
        Draw.color();
        Draw.alpha(1f);
    }

    private static void drawCell(SubfloorCell cell, float alpha, TextureRegion wh){
        float s = Vars.tilesize;
        // 与 Tile.worldx()/worldy() 一致：格坐标中心为 x * tilesize、y * tilesize。
        float cx = cell.x * s;
        float cy = cell.y * s;
        TextureRegion reg = regionFor(cell.resource, cell.mask & 15);
        if(reg == null) return;
        Draw.color(1f, 1f, 1f, alpha);
        Draw.rect(reg, cx, cy, s, s);
        if(wh != null && cell.activeUntil > Time.time){
            Draw.color(highlight, 0.35f * alpha);
            Draw.rect(wh, cx, cy, s, s);
        }
    }

    private static void drawHints(){
        if(Vars.state == null || !Vars.state.isGame() || Vars.world == null || SubfloorLayer.current == null) return;
        if(Vars.player == null || Vars.control == null || Vars.control.input == null || Core.scene == null) return;
        if(Core.scene.hasDialog() || Core.scene.hasKeyboard()) return;
        Block selected = Vars.control.input.block;
        if(selected == null || Vars.control.input.isBreaking()) return;
        Tile tile = Vars.world.tileWorld(Core.input.mouseWorldX(), Core.input.mouseWorldY());
        if(tile == null) return;
        Team team = Vars.player.team();
        float s = Vars.tilesize;

        if(SubfloorRules.isUnderlay(selected)){
            Building target = tile.build;
            if(target != null && !SubfloorRules.isUnderlay(target.block) && !(target instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild)){
                int bx = target.tileX(), by = target.tileY(), size = target.block.size;
                boolean ok = target.team == team && SubfloorPlanner.canRetrofit(target, team);
                Draw.color(ok ? okColor : badColor);
                Lines.stroke(2f);
                float hx = bx * s + target.block.offset - size * s / 2f;
                float hy = by * s + target.block.offset - size * s / 2f;
                Lines.rect(hx, hy, size * s, size * s);
                Draw.color();
                if(!ok){
                    Draw.color(badColor, 0.25f);
                    TextureRegion wh = white();
                    if(wh != null){
                        int minX = SubfloorRules.footprintMinX(bx, target.block), maxX = SubfloorRules.footprintMaxX(bx, target.block);
                        int minY = SubfloorRules.footprintMinY(by, target.block), maxY = SubfloorRules.footprintMaxY(by, target.block);
                        for(int x = minX; x <= maxX; x++){
                            for(int y = minY; y <= maxY; y++){
                                if(SubfloorLayer.current.get(x, y) == null){
                                    Draw.rect(wh, x * s, y * s, s, s);
                                }
                            }
                        }
                    }
                }
                Draw.color();
                Draw.alpha(1f);
            }
            return;
        }

        // 手持上层方块：与底层相交时预览完整基座结果。
        if(selected.isFloor() || selected.isOverlay()) return;
        int x = tile.x, y = tile.y, size = selected.size;
        if(!SubfloorRules.intersectsFoundation(x, y, selected)) return;
        boolean ok = SubfloorRules.hasFullFoundation(team, x, y, selected);
        Draw.color(ok ? okColor : badColor);
        Lines.stroke(2f);
        float hx = x * s + selected.offset - size * s / 2f;
        float hy = y * s + selected.offset - size * s / 2f;
        Lines.rect(hx, hy, size * s, size * s);
        Draw.color();
        if(!ok){
            Draw.color(badColor, 0.25f);
            TextureRegion wh = white();
            if(wh != null){
                int minX = SubfloorRules.footprintMinX(x, selected), maxX = SubfloorRules.footprintMaxX(x, selected);
                int minY = SubfloorRules.footprintMinY(y, selected), maxY = SubfloorRules.footprintMaxY(y, selected);
                for(int cx = minX; cx <= maxX; cx++){
                    for(int cy = minY; cy <= maxY; cy++){
                        SubfloorCell c = SubfloorLayer.current.get(cx, cy);
                        if(c == null || c.team != team){
                            Draw.rect(wh, cx * s, cy * s, s, s);
                        }
                    }
                }
            }
        }
        Draw.color();
        Draw.alpha(1f);
    }
}