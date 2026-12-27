package triangle.black.Subfloor;

import arc.Core;
import arc.Events;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.Lines;
import arc.graphics.g2d.TextureRegion;
import arc.math.Angles;
import arc.math.Mathf;
import arc.math.geom.Vec2;
import arc.struct.IntMap;
import arc.struct.ObjectMap;
import arc.util.Time;
import mindustry.Vars;
import mindustry.core.World;
import mindustry.entities.units.BuildPlan;
import mindustry.game.EventType;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.gen.Groups;
import mindustry.gen.Unit;
import mindustry.graphics.Drawf;
import mindustry.graphics.Layer;
import mindustry.graphics.Pal;
import mindustry.graphics.Shaders;
import mindustry.input.DesktopInput;
import mindustry.input.PlaceMode;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.ConstructBlock.ConstructBuild;
import triangle.content.TriLogistics;

/** 底层物流层渲染：原版覆盖层之上、原版建筑层之下绘制 16 态连通贴图，覆盖格另叠加低透明度纹理。 */
public final class SubfloorRenderer{
    private static final Color highlight = Color.valueOf("ffe08a");
    private static final Color okColor = Color.valueOf("76e08a");
    private static final Color badColor = Color.valueOf("f05d5d");
    private static final Color jobColor = Color.valueOf("ffcb6b");

    private static final ObjectMap<String, TextureRegion> regionCache = new ObjectMap<>();
    private static boolean initialized;
    private static final Vec2 cursorVec = new Vec2();
    private static boolean liveHintDrawn;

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
            Draw.draw(Layer.buildBeam, () -> drawJobBeams());
            Draw.draw(Layer.blockAfterCracks, () -> {
                drawLayer(true);
                drawJobs();
                drawHints();
                drawLiveHints();
                drawPlaceHint();
            });
            Draw.draw(Layer.blockBuilding, () -> drawRetrofitShells());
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
        if(liveHintDrawn) return;
        if(placeHintBlock == null || placeHintText == null || placeHintUntil <= Time.time) return;
        placeHintBlock.drawPlaceText(placeHintText, placeHintX, placeHintY, placeHintValid);
    }

    /** 与 InputHandler.tileX/tileY 一致：减去方块绘制偏移后再取格坐标（偶数尺寸方块锚点偏左下）。 */
    private static int cursorAnchorX(Block block){
        cursorVec.set(Core.input.mouseWorldX(), Core.input.mouseWorldY()).sub(block.offset, block.offset);
        return World.toTile(cursorVec.x);
    }

    private static int cursorAnchorY(Block block){
        cursorVec.set(Core.input.mouseWorldX(), Core.input.mouseWorldY()).sub(block.offset, block.offset);
        return World.toTile(cursorVec.y);
    }

    /** 桌面端按住左键拖放时，当前鼠标位置对应的最后一个连放虚影。 */
    private static BuildPlan currentLineGhost(){
        if(Vars.control != null && Vars.control.input instanceof DesktopInput di){
            if(di.mode == PlaceMode.placing && di.block != null && di.linePlans != null && di.linePlans.size > 0){
                return di.linePlans.peek();
            }
        }
        return null;
    }

    /**
     * 放置虚影悬停/拖放期间的实时提示（替代仅点击时闪一下的提示）：
     * - 手持底置物流管悬停已有建筑：显示“将建造 N 个支撑结构 / 已完成支撑 / 资源不足 / 不支持”；
     * - 手持上层建筑虚影与底层相交但基座不完整：显示“不完整的支撑”，虚影本身由 SubfloorInput.validPlace 标红。
     */
    private static void drawLiveHints(){
        liveHintDrawn = false;
        if(Vars.state == null || !Vars.state.isGame() || Vars.world == null || SubfloorLayer.current == null) return;
        if(Vars.player == null || !Vars.player.isBuilder() || Vars.control == null || Vars.control.input == null || Core.scene == null) return;
        if(Core.scene.hasDialog() || Core.scene.hasKeyboard()) return;
        if(Vars.control.input.isBreaking()) return;
        Block selected = Vars.control.input.block;
        if(selected == null) return;
        Team team = Vars.player.team();

        if(SubfloorRules.isUnderlay(selected)){
            Tile tile = Vars.world.tileWorld(Core.input.mouseWorldX(), Core.input.mouseWorldY());
            if(tile == null) return;
            Building target = tile.build;
            if(target == null || SubfloorRules.isUnderlay(target.block) || target instanceof ConstructBuild) return;

            String key;
            boolean valid;
            Object arg;
            SubfloorRetrofitJob job = SubfloorLayer.current.jobAt(target.tileX(), target.tileY());
            if(job != null){
                boolean working = jobBuilder(job) != null;
                key = working ? "subfloor.toast.retrofitInProgress" : "subfloor.toast.retrofitWaiting";
                valid = working;
                arg = Math.max(0, Math.min(100, Math.round(job.percent())));
            }else if(target.team != team){
                key = "subfloor.toast.retrofitBlocked";
                valid = false;
                arg = -1;
            }else{
                int missing = SubfloorPlanner.countMissing(target, team);
                arg = missing;
                if(missing == 0){
                    key = "subfloor.toast.alreadyFoundation";
                    valid = true;
                }else if(missing > 0 && SubfloorPlanner.canRetrofit(target, team)){
                    if(SubfloorPlanner.canAffordCost(team, TriLogistics.subfloorDuct.requirements, missing)){
                        key = "subfloor.toast.retrofitDone";
                        valid = true;
                    }else{
                        key = "subfloor.toast.noResources";
                        valid = false;
                    }
                }else{
                    key = "subfloor.toast.retrofitBlocked";
                    valid = false;
                }
            }
            target.block.drawPlaceText(Core.bundle.format(key, arg), target.tileX(), target.tileY(), valid);
            liveHintDrawn = true;
            return;
        }

        if(selected.isFloor() || selected.isOverlay()) return;
        BuildPlan ghost = currentLineGhost();
        Block ghostBlock = ghost != null && ghost.block != null ? ghost.block : selected;
        if(SubfloorRules.isUnderlay(ghostBlock)) return;
        int gx, gy;
        if(ghost != null && ghost.block != null){
            gx = ghost.x;
            gy = ghost.y;
        }else{
            gx = cursorAnchorX(ghostBlock);
            gy = cursorAnchorY(ghostBlock);
        }
        if(!SubfloorRules.intersectsFoundation(gx, gy, ghostBlock)) return;
        if(SubfloorRules.hasFullFoundation(team, gx, gy, ghostBlock)) return;
        ghostBlock.drawPlaceText(Core.bundle.get("subfloor.toast.incompleteFoundation"), gx, gy, false);
        liveHintDrawn = true;
    }

    private static TextureRegion white(){
        return Core.atlas != null ? Core.atlas.find("white") : null;
    }

    private static TextureRegion errorRegion(){
        return Core.atlas == null ? null : Core.atlas.find("error");
    }

    private static TextureRegion regionFor(int mask){
        String[] names = new String[]{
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
        TextureRegion reg = regionFor(15);
        if(reg != null) return reg;
        reg = regionFor(0);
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
        TextureRegion reg = regionFor(cell.mask & 15);
        if(reg == null) return;
        Draw.color(1f, 1f, 1f, alpha);
        Draw.rect(reg, cx, cy, s, s);
        if(wh != null && cell.activeUntil > Time.time){
            Draw.color(highlight, 0.35f * alpha);
            Draw.rect(wh, cx, cy, s, s);
        }
    }

    /** 绘制正在进行的补铺施工任务：缺失格高亮、方阵外框与总进度条；实际施工仍由建造单位的建造光束推进。 */
    private static void drawJobs(){
        SubfloorLayer layer = SubfloorLayer.current;
        if(Vars.state == null || !Vars.state.isGame() || Vars.world == null || layer == null || layer.jobs.size == 0) return;
        TextureRegion wh = white();
        if(wh == null) return;
        float s = Vars.tilesize;
        float pulse = 0.10f + 0.05f * Mathf.absin(Time.time, 4f, 1f);
        for(IntMap.Entry<SubfloorRetrofitJob> e : layer.jobs.entries()){
            SubfloorRetrofitJob job = e.value;
            if(job == null || job.upperBlock == null) continue;
            Draw.color(jobColor, pulse);
            for(int x = job.minX; x <= job.maxX; x++){
                for(int y = job.minY; y <= job.maxY; y++){
                    if(layer.get(x, y) == null) Draw.rect(wh, x * s, y * s, s, s);
                }
            }
            float sizePx = job.upperBlock.size * s;
            float cx = job.ox * s + job.upperBlock.offset;
            float cy = job.oy * s + job.upperBlock.offset;
            Draw.color(jobColor, 0.8f);
            Lines.stroke(1.6f);
            Lines.rect(cx - sizePx / 2f, cy - sizePx / 2f, sizePx, sizePx);

            // 整个 N×N 方阵视为一个建筑，只画一条总进度条。
            float w = Math.max(s * 2f, sizePx * 0.85f);
            float h = 4f;
            float barY = cy + sizePx / 2f + 7f;
            Draw.color(Color.black, 0.7f);
            Draw.rect(wh, cx, barY, w + 2f, h + 2f);
            Draw.color(jobColor);
            float fill = w * Mathf.clamp(job.progress);
            if(fill > 0.01f) Draw.rect(wh, cx - w / 2f + fill / 2f, barY, fill, h);
        }
        Draw.color();
        Draw.alpha(1f);
    }

    /** 补铺施工壳：在缺失的下层格上复用原版 ConstructBuild 的 Shaders.blockbuild 施工材质与总进度。 */
    private static void drawRetrofitShells(){
        SubfloorLayer layer = SubfloorLayer.current;
        if(Vars.state == null || !Vars.state.isGame() || Vars.world == null || layer == null || layer.jobs.size == 0) return;
        Block underlay = TriLogistics.subfloorDuct;
        if(underlay == null) return;
        TextureRegion region = iconFor(underlay);
        if(region == null || !region.found()) return;
        float s = Vars.tilesize;
        boolean drew = false;
        for(IntMap.Entry<SubfloorRetrofitJob> e : layer.jobs.entries()){
            SubfloorRetrofitJob job = e.value;
            if(job == null || job.upperBlock == null) continue;
            for(int x = job.minX; x <= job.maxX; x++){
                for(int y = job.minY; y <= job.maxY; y++){
                    if(layer.get(x, y) != null) continue;
                    Tile tile = Vars.world.tile(x, y);
                    if(!SubfloorRules.canPlaceUnderlayOn(tile)) continue;
                    Shaders.blockbuild.region = region;
                    Shaders.blockbuild.time = Time.time;
                    Shaders.blockbuild.progress = Mathf.clamp(job.progress);
                    Draw.color(Pal.accent);
                    Draw.rect(region, x * s, y * s, s, s);
                    Draw.flush();
                    drew = true;
                }
            }
        }
        if(drew){
            Draw.color();
            Draw.reset();
        }
    }

    /** 当前能在目标建造范围内施工的建造单位（玩家单位优先，其次最近同队建造机）。 */
    private static Unit jobBuilder(SubfloorRetrofitJob job){
        if(job == null || job.upperBlock == null || Vars.state == null || !Vars.state.isGame() || Vars.world == null) return null;
        float s = Vars.tilesize;
        float wx = job.ox * s + job.upperBlock.offset;
        float wy = job.oy * s + job.upperBlock.offset;
        Unit preferred = null;
        for(Unit u : Groups.unit){
            if(u != null && u.id == job.builderUnitId){
                preferred = u;
                break;
            }
        }
        if(canJobBuild(preferred, job, wx, wy)) return preferred;
        Unit playerUnit = Vars.player != null ? Vars.player.unit() : null;
        if(canJobBuild(playerUnit, job, wx, wy)) return playerUnit;
        Unit best = null;
        float bestDst = Float.MAX_VALUE;
        for(Unit u : Groups.unit){
            if(!canJobBuild(u, job, wx, wy)) continue;
            float dst = u.dst2(wx, wy);
            if(dst < bestDst){
                bestDst = dst;
                best = u;
            }
        }
        return best;
    }

    private static boolean canJobBuild(Unit u, SubfloorRetrofitJob job, float wx, float wy){
        if(u == null || u.dead() || u.team != job.team || u.type == null) return false;
        if(u.type.buildSpeed <= 0f || u.buildSpeedMultiplier <= 0f) return false;
        float range = Vars.state.rules.infiniteResources ? Float.MAX_VALUE : u.type.buildRange;
        return u.within(wx, wy, range);
    }

    /** 复刻 BuilderComp.drawBuilding 的建造光束：光束从正在施工的建造单位射向补铺目标中心。 */
    private static void drawJobBeams(){
        SubfloorLayer layer = SubfloorLayer.current;
        if(Vars.state == null || !Vars.state.isGame() || Vars.world == null || layer == null || layer.jobs.size == 0) return;
        float s = Vars.tilesize;
        for(IntMap.Entry<SubfloorRetrofitJob> e : layer.jobs.entries()){
            SubfloorRetrofitJob job = e.value;
            if(job == null || job.upperBlock == null) continue;
            Unit builder = jobBuilder(job);
            if(builder == null || !builder.type.drawBuildBeam) continue;
            float wx = job.ox * s + job.upperBlock.offset;
            float wy = job.oy * s + job.upperBlock.offset;
            float focusLen = builder.type.buildBeamOffset + Mathf.absin(Time.time, 3f, 0.6f);
            float px = builder.x + Angles.trnsx(builder.rotation, focusLen);
            float py = builder.y + Angles.trnsy(builder.rotation, focusLen);
            Draw.z(Layer.buildBeam);
            Lines.stroke(1f, Pal.accent);
            Draw.alpha(1f);
            Drawf.buildBeam(px, py, wx, wy, job.upperBlock.size * s / 2f);
            Fill.square(px, py, 1.8f + Mathf.absin(Time.time, 2.2f, 1.1f), builder.rotation + 45f);
            Draw.reset();
        }
        Draw.reset();
    }

    private static void drawHints(){
        if(Vars.state == null || !Vars.state.isGame() || Vars.world == null || SubfloorLayer.current == null) return;
        if(Vars.player == null || !Vars.player.isBuilder() || Vars.control == null || Vars.control.input == null || Core.scene == null) return;
        if(Core.scene.hasDialog() || Core.scene.hasKeyboard()) return;
        Block selected = Vars.control.input.block;
        if(selected == null || Vars.control.input.isBreaking()) return;
        float s = Vars.tilesize;
        Team team = Vars.player.team();

        if(SubfloorRules.isUnderlay(selected)){
            if(SubfloorInput.isMatrixActive()) return;
            Tile tile = Vars.world.tileWorld(Core.input.mouseWorldX(), Core.input.mouseWorldY());
            if(tile == null) return;
            Building target = tile.build;
            if(target != null && !SubfloorRules.isUnderlay(target.block) && !(target instanceof ConstructBuild)){
                int bx = target.tileX(), by = target.tileY(), size = target.block.size;
                SubfloorRetrofitJob job = SubfloorLayer.current.jobAt(bx, by);
                boolean ok = job != null || (target.team == team && SubfloorPlanner.canRetrofit(target, team));
                if(ok && job == null){
                    int missing = SubfloorPlanner.countMissing(target, team);
                    if(missing > 0 && !SubfloorPlanner.canAffordCost(team, TriLogistics.subfloorDuct.requirements, missing)){
                        ok = false;
                    }
                }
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

        // 手持上层方块：与底层相交时预览完整基座结果（拖放时跟随最后一个连放虚影）。
        if(selected.isFloor() || selected.isOverlay()) return;
        BuildPlan ghost = currentLineGhost();
        Block upper = ghost != null && ghost.block != null ? ghost.block : selected;
        if(SubfloorRules.isUnderlay(upper) || upper.isFloor() || upper.isOverlay()) return;
        int x, y;
        if(ghost != null && ghost.block != null){
            x = ghost.x;
            y = ghost.y;
        }else{
            x = cursorAnchorX(upper);
            y = cursorAnchorY(upper);
        }
        int size = upper.size;
        if(!SubfloorRules.intersectsFoundation(x, y, upper)) return;
        boolean ok = SubfloorRules.hasFullFoundation(team, x, y, upper);
        Draw.color(ok ? okColor : badColor);
        Lines.stroke(2f);
        float hx = x * s + upper.offset - size * s / 2f;
        float hy = y * s + upper.offset - size * s / 2f;
        Lines.rect(hx, hy, size * s, size * s);
        Draw.color();
        if(!ok){
            Draw.color(badColor, 0.25f);
            TextureRegion wh = white();
            if(wh != null){
                int minX = SubfloorRules.footprintMinX(x, upper), maxX = SubfloorRules.footprintMaxX(x, upper);
                int minY = SubfloorRules.footprintMinY(y, upper), maxY = SubfloorRules.footprintMaxY(y, upper);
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