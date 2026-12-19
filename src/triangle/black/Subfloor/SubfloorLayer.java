package triangle.black.Subfloor;

import arc.struct.IntMap;
import arc.struct.IntSeq;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.math.geom.Point2;
import mindustry.Vars;
import mindustry.game.Team;
import mindustry.type.Item;
import mindustry.type.Liquid;
import mindustry.world.Tile;
import mindustry.world.modules.ItemModule;

/**
 * 与世界同生命周期的独立底层建筑层。
 * 所有底层物流格的增删、连通分量、共享库存与覆盖状态都以本层为唯一权威来源。
 */
public class SubfloorLayer{
    public static SubfloorLayer current;

    public final IntMap<SubfloorCell> cells = new IntMap<>();
    public final Seq<SubfloorCell> all = new Seq<>();
    public final IntMap<SubfloorComponent> components = new IntMap<>();
    public int nextComponentId = 1;
    /** 正在进行的补铺支撑结构施工任务，按上方建筑锚点格打包值索引。 */
    public final IntMap<SubfloorRetrofitJob> jobs = new IntMap<>();
    public int nextJobId = 1;

    public IntMap<SubfloorCell> rawCells(){
        return cells;
    }

    public SubfloorRetrofitJob jobAt(int ox, int oy){
        return jobs.get(Point2.pack(ox, oy));
    }

    /** 指定格是否由某个同队施工任务覆盖（用于蓝图/计划等待判断）。 */
    public boolean hasActiveJobCovering(Team team, int x, int y){
        if(jobs.size == 0) return false;
        for(IntMap.Entry<SubfloorRetrofitJob> e : jobs.entries()){
            SubfloorRetrofitJob job = e.value;
            if(job == null || job.team != team) continue;
            if(x >= job.minX && x <= job.maxX && y >= job.minY && y <= job.maxY) return true;
        }
        return false;
    }

    public SubfloorCell get(int x, int y){
        return cells.get(Point2.pack(x, y));
    }

    public boolean contains(int x, int y){
        return cells.containsKey(Point2.pack(x, y));
    }

    public int size(){
        return all.size;
    }

    /** 建立新格并合并四向相邻的同队分量；不修改世界格子。 */
    public SubfloorCell addCell(int x, int y, Team team, boolean resource){
        int pos = Point2.pack(x, y);
        SubfloorCell existing = cells.get(pos);
        if(existing != null) return existing;

        SubfloorCell cell = new SubfloorCell(x, y, team, resource);
        cells.put(pos, cell);
        all.add(cell);

        ObjectSet<SubfloorComponent> nearby = new ObjectSet<>();
        checkNeighborComp(nearby, x, y + 1, team);
        checkNeighborComp(nearby, x + 1, y, team);
        checkNeighborComp(nearby, x, y - 1, team);
        checkNeighborComp(nearby, x - 1, y, team);

        if(nearby.size == 0){
            SubfloorComponent comp = new SubfloorComponent(nextComponentId++, team);
            comp.cells.add(cell);
            comp.recalc();
            cell.comp = comp;
            components.put(comp.id, comp);
        }else{
            SubfloorComponent base = null;
            for(SubfloorComponent c : nearby){
                if(base == null || c.cells.size > base.cells.size) base = c;
            }
            // 先把所有相邻分量并入 base，并累加库存快照。
            int[] itemSums = new int[Vars.content.items().size];
            float[] liquidSums = new float[Vars.content.liquids().size];
            collectInventory(base, itemSums, liquidSums);
            for(SubfloorComponent other : nearby){
                if(other == base) continue;
                collectInventory(other, itemSums, liquidSums);
                for(SubfloorCell c : other.cells){
                    c.comp = base;
                    base.cells.add(c);
                }
                components.remove(other.id);
                other.cells.clear();
            }
            cell.comp = base;
            base.cells.add(cell);
            base.recalc();
            applyInventory(base, itemSums, liquidSums);
        }
        refreshMasksAround(x, y);
        if(SubfloorSystem.ready()) SubfloorSystem.rebindAllShells();
        return cell;
    }

    private void checkNeighborComp(ObjectSet<SubfloorComponent> set, int x, int y, Team team){
        SubfloorCell n = get(x, y);
        if(n != null && n.team == team && n.comp != null) set.add(n.comp);
    }

    private void collectInventory(SubfloorComponent comp, int[] itemSums, float[] liquidSums){
        comp.items.each((item, amount) -> {
            if(item != null && item.id < itemSums.length) itemSums[item.id] += amount;
        });
        comp.liquids.each((liquid, amount) -> {
            if(liquid != null && liquid.id < liquidSums.length) liquidSums[liquid.id] += amount;
        });
    }

    private void applyInventory(SubfloorComponent comp, int[] itemSums, float[] liquidSums){
        comp.items.clear();
        for(int i = 0; i < itemSums.length; i++){
            if(itemSums[i] > 0) comp.items.set(Vars.content.item(i), Math.min(itemSums[i], comp.itemCap));
        }
        comp.liquids.clear();
        for(int i = 0; i < liquidSums.length; i++){
            if(liquidSums[i] > 0.0001f) comp.liquids.set(Vars.content.liquid(i), Math.min(liquidSums[i], comp.liquidCap));
        }
    }

    /** 移除一格，按容量比例将原分量库存分配给剩余子分量；被移除格的份额废弃。 */
    public SubfloorCell removeCell(int x, int y){
        int pos = Point2.pack(x, y);
        SubfloorCell cell = cells.remove(pos);
        if(cell == null) return null;
        all.remove(cell, true);
        SubfloorComponent old = cell.comp;
        cell.comp = null;

        if(old == null){
            refreshMasksAround(x, y);
            return cell;
        }

        int oldItemCap = old.itemCap;
        float oldLiquidCap = old.liquidCap;
        int[] oldItems = new int[Vars.content.items().size];
        float[] oldLiquids = new float[Vars.content.liquids().size];
        collectInventory(old, oldItems, oldLiquids);

        old.cells.remove(cell, true);
        components.remove(old.id);
        if(old.cells.size == 0){
            old.items.clear();
            old.liquids.clear();
        }else{
            // 找出剩余格组成的各连通子分量。
            ObjectSet<SubfloorCell> visited = new ObjectSet<>();
            Seq<SubfloorComponent> splits = new Seq<>();
            for(SubfloorCell start : old.cells){
                if(visited.contains(start)) continue;
                SubfloorComponent comp = new SubfloorComponent(nextComponentId++, old.team);
                flood(start, old, visited, comp);
                comp.recalc();
                // 按容量比例分配旧库存。
                float iratio = oldItemCap <= 0 ? 0f : comp.itemCap / (float)oldItemCap;
                float lratio = oldLiquidCap <= 0f ? 0f : comp.liquidCap / oldLiquidCap;
                for(int i = 0; i < oldItems.length; i++){
                    if(oldItems[i] > 0){
                        int share = (int)Math.floor(oldItems[i] * iratio);
                        if(share > 0) comp.items.set(Vars.content.item(i), Math.min(share, comp.itemCap));
                    }
                }
                for(int i = 0; i < oldLiquids.length; i++){
                    if(oldLiquids[i] > 0.0001f){
                        float share = oldLiquids[i] * lratio;
                        if(share > 0.0001f) comp.liquids.set(Vars.content.liquid(i), Math.min(share, comp.liquidCap));
                    }
                }
                components.put(comp.id, comp);
                splits.add(comp);
            }
        }
        refreshMasksAround(x, y);
        if(SubfloorSystem.ready()) SubfloorSystem.rebindAllShells();
        return cell;
    }

    private void flood(SubfloorCell start, SubfloorComponent old, ObjectSet<SubfloorCell> visited, SubfloorComponent target){
        Seq<SubfloorCell> queue = new Seq<>();
        queue.add(start);
        visited.add(start);
        while(queue.size > 0){
            SubfloorCell cur = queue.remove(0);
            cur.comp = target;
            target.cells.add(cur);
            int[][] dirs = {{0, 1}, {1, 0}, {0, -1}, {-1, 0}};
            for(int[] d : dirs){
                SubfloorCell n = get(cur.x + d[0], cur.y + d[1]);
                if(n != null && n.comp == old && !visited.contains(n)){
                    visited.add(n);
                    queue.add(n);
                }
            }
        }
    }

    public void refreshMasksAround(int x, int y){
        updateMask(x, y);
        updateMask(x, y + 1);
        updateMask(x + 1, y);
        updateMask(x, y - 1);
        updateMask(x - 1, y);
    }

    public void updateMask(int x, int y){
        SubfloorCell c = get(x, y);
        if(c == null) return;
        int m = 0;
        SubfloorCell n;
        if((n = get(x, y + 1)) != null && n.team == c.team) m |= 1; // 上
        if((n = get(x + 1, y)) != null && n.team == c.team) m |= 2; // 右
        if((n = get(x, y - 1)) != null && n.team == c.team) m |= 4; // 下
        if((n = get(x - 1, y)) != null && n.team == c.team) m |= 8; // 左
        c.mask = m;
    }

    public void refreshAllMasks(){
        for(int i = 0; i < all.size; i++) updateMask(all.get(i).x, all.get(i).y);
    }

    public void clear(){
        cells.clear();
        all.clear();
        components.clear();
        jobs.clear();
        nextComponentId = 1;
        nextJobId = 1;
    }

    /** 重新计算全部分量（读档/外部修改后使用）。 */
    public void rebuildComponentsFromCells(){
        components.clear();
        nextComponentId = 1;
        ObjectSet<SubfloorCell> visited = new ObjectSet<>();
        for(SubfloorCell start : all){
            start.comp = null;
            if(visited.contains(start)) continue;
            SubfloorComponent comp = new SubfloorComponent(nextComponentId++, start.team);
            Seq<SubfloorCell> queue = new Seq<>();
            queue.add(start);
            visited.add(start);
            while(queue.size > 0){
                SubfloorCell cur = queue.remove(0);
                cur.comp = comp;
                comp.cells.add(cur);
                int[][] dirs = {{0, 1}, {1, 0}, {0, -1}, {-1, 0}};
                for(int[] d : dirs){
                    SubfloorCell n = get(cur.x + d[0], cur.y + d[1]);
                    if(n != null && n.team == cur.team && !visited.contains(n)){
                        visited.add(n);
                        queue.add(n);
                    }
                }
            }
            comp.recalc();
            components.put(comp.id, comp);
        }
        refreshAllMasks();
    }

    /** 新世界初始化时扫描已存在的底层外壳方块。 */
    public void scanExistingShells(){
        if(Vars.world == null) return;
        for(int x = 0; x < Vars.world.width(); x++){
            for(int y = 0; y < Vars.world.height(); y++){
                Tile tile = Vars.world.tile(x, y);
                if(tile == null || !(tile.block() instanceof SubfloorDuct duct)) continue;
                boolean resource = duct instanceof SubfloorResourceDuct;
                SubfloorCell cell = get(x, y);
                if(cell == null){
                    cell = addCell(x, y, tile.team(), resource);
                    cell.originalOverlay = normalizeOverlay(tile.overlay());
                }
                if(tile.build instanceof SubfloorDuct.SubfloorShellBuild shell){
                    shell.cell = cell;
                    shell.bindModule();
                }
            }
        }
    }

    public static mindustry.world.Block normalizeOverlay(mindustry.world.Block overlay){
        if(overlay == null || overlay == mindustry.content.Blocks.air) return null;
        if(overlay instanceof SubfloorMarkers.MarkerFloor) return null;
        return overlay;
    }

    /** 安全收集一格四向相邻格位置（不含自身）。 */
    public IntSeq neighborPositions(int x, int y){
        IntSeq out = new IntSeq(4);
        out.add(Point2.pack(x, y + 1));
        out.add(Point2.pack(x + 1, y));
        out.add(Point2.pack(x, y - 1));
        out.add(Point2.pack(x - 1, y));
        return out;
    }
}