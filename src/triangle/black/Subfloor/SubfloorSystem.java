package triangle.black.Subfloor;

import arc.Events;
import arc.math.geom.Point2;
import arc.struct.IntMap;
import arc.struct.ObjectSet;
import arc.struct.Queue;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Time;
import arc.util.io.Reads;
import arc.util.io.Writes;
import mindustry.Vars;
import mindustry.ai.UnitCommand;
import mindustry.ai.types.BuilderAI;
import mindustry.ai.types.CommandAI;
import mindustry.content.Blocks;
import mindustry.core.GameState;
import mindustry.entities.units.BuildPlan;
import mindustry.game.EventType;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.gen.Groups;
import mindustry.gen.Sounds;
import mindustry.gen.Unit;
import mindustry.io.SaveFileReader;
import mindustry.io.SaveVersion;
import mindustry.net.Net;
import mindustry.net.NetConnection;
import mindustry.net.Packet;
import mindustry.type.Item;
import mindustry.type.ItemStack;
import mindustry.type.Liquid;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.ConstructBlock;
import mindustry.world.blocks.ConstructBlock.ConstructBuild;
import mindustry.world.blocks.production.Drill;
import mindustry.world.blocks.production.GenericCrafter;
import mindustry.world.blocks.production.Pump;
import mindustry.world.blocks.production.SolidPump;
import mindustry.world.blocks.storage.StorageBlock;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.modules.ItemModule;
import triangle.content.TriLogistics;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/** 底置物流管运行时系统：层生命周期、覆盖对账、共享库存传输、存档与联网同步。 */
public final class SubfloorSystem{
    private static boolean initialized;
    private static boolean networkInit;
    private static float transferAccumulator;
    private static float syncAccumulator;
    private static boolean dirty;
    private static long revision;
    private static Snapshot pendingSnapshot;
    private static boolean clientRequested;
    /** 同队自动建造单位 id -> 其正在响应的整栋补铺任务 id（仅运行时，不写入存档）。 */
    private static final HashMap<Integer, Integer> retrofitAssignments = new HashMap<>();

    private SubfloorSystem(){}

    public static void init(){
        if(initialized) return;
        initialized = true;

        SaveVersion.addCustomChunk("triangle-subfloor-ducts", new SaveFileReader.CustomChunk(){
            @Override
            public void write(DataOutput out) throws IOException{
                writeSnapshot(out);
            }

            @Override
            public void read(DataInput in) throws IOException{
                pendingSnapshot = readSnapshot(in);
                tryApplyPending();
            }

            @Override
            public void read(DataInput in, int version) throws IOException{
                pendingSnapshot = readSnapshot(in);
                tryApplyPending();
            }

            @Override
            public boolean shouldWrite(){
                return SubfloorLayer.current != null && (SubfloorLayer.current.size() > 0 || SubfloorLayer.current.jobs.size > 0);
            }
        });

        Events.on(EventType.ClientLoadEvent.class, e -> SubfloorInput.install());
        Events.on(EventType.WorldLoadEvent.class, e -> {
            SubfloorInput.install();
            onWorldLoad();
        });
        Events.on(EventType.ResetEvent.class, e -> onReset());
        Events.on(EventType.BlockBuildBeginEvent.class, e -> {
            if(!e.breaking && e.tile != null && e.tile.build instanceof ConstructBuild cb){
                onConstructBegin(e.tile, cb);
            }
        });
        Events.on(EventType.BlockBuildEndEvent.class, e -> {
            if(SubfloorLayer.current != null && Vars.world != null) reconcile();
        });
        Events.run(EventType.Trigger.update, SubfloorSystem::update);

        SubfloorRenderer.init();
    }

    private static void ensureNetwork(){
        if(networkInit || Vars.net == null) return;
        try{
            Net.registerPacket(SubfloorSyncPacket::new);
            Net.registerPacket(SubfloorRequestPacket::new);
            Vars.net.handleClient(SubfloorSyncPacket.class, p -> applySnapshotBytes(p.payload));
            Vars.net.handleServer(SubfloorSyncPacket.class, (con, p) -> {
                if(p.request){
                    try{
                        Seq<NetConnection> one = new Seq<>();
                        one.add(con);
                        Vars.net.send(new SubfloorSyncPacket(false, encodeSnapshot()), one, true);
                    }catch(Throwable t){
                        Log.err("[Subfloor] snapshot request failed", t);
                    }
                }else if(p.payload != null && p.payload.length > 0){
                    // 客户端只汇报状态，不信任客户端覆盖服务端库存。
                }
            });
            Vars.net.handleClient(SubfloorRequestPacket.class, p -> {});
            Vars.net.handleServer(SubfloorRequestPacket.class, (con, p) -> {
                try{
                    handleRetrofitRequest(Team.get(p.teamId), p.x, p.y, p.unitId);
                }catch(Throwable t){
                    Log.err("[Subfloor] retrofit request failed", t);
                }
            });
            networkInit = true;
        }catch(Throwable t){
            Log.err("[Subfloor] network init failed", t);
        }
    }

    public static boolean ready(){
        return initialized;
    }

    public static void markDirty(){
        dirty = true;
        revision++;
    }

    public static long revision(){
        return revision;
    }

    /** 新世界由 WorldLoadEvent 调用；若测试/编辑器需要可手动调用。 */
    public static void createLayer(){
        SubfloorLayer.current = new SubfloorLayer();
        SubfloorLayer.current.scanExistingShells();
    }

    private static void onWorldLoad(){
        ensureNetwork();
        createLayer();
        transferAccumulator = 0f;
        syncAccumulator = 0f;
        dirty = false;
        clientRequested = false;
        retrofitAssignments.clear();
        SubfloorPlanner.reset();
        SubfloorBlueprint.reset();
        if(pendingSnapshot != null){
            tryApplyPending();
        }else if(Vars.net != null && Vars.net.active() && Vars.net.client()){
            requestSnapshot();
        }
    }

    private static void onReset(){
        SubfloorLayer.current = null;
        pendingSnapshot = null;
        retrofitAssignments.clear();
        SubfloorPlanner.reset();
        SubfloorBlueprint.reset();
    }

    public static void requestSnapshot(){
        if(Vars.net == null || !Vars.net.active() || !Vars.net.client()) return;
        try{
            Vars.net.send(new SubfloorSyncPacket(true, null), true);
            clientRequested = true;
        }catch(Throwable ignored){
        }
    }

    private static void tryApplyPending(){
        if(pendingSnapshot == null || Vars.world == null || Vars.state == null || !Vars.state.isGame()) return;
        if(SubfloorLayer.current == null) createLayer();
        Snapshot snap = pendingSnapshot;
        pendingSnapshot = null;
        applySnapshot(snap);
    }

    public static void update(){
        if(Vars.state == null || !Vars.state.isGame() || Vars.world == null) return;
        // 读档顺序：readMap 先触发 WorldLoadEvent，之后才读自定义存档块；此时 state 仍是 menu，
        // 只能暂存 pendingSnapshot。等 state 切回 playing 后的第一帧再应用，避免覆盖格随快照丢失。
        tryApplyPending();
        ensureNetwork();
        if(SubfloorLayer.current == null) createLayer();

        reconcile();

        boolean client = Vars.net != null && Vars.net.active() && Vars.net.client();
        if(client){
            enforceJobsDisabled();
        }else{
            reconcileJobs();
            syncRetrofitRequests(SubfloorLayer.current);
            updateRetrofitJobs();
        }

        SubfloorPlanner.update();
        SubfloorBlueprint.update();

        if(!client){
            transferAccumulator += Time.delta;
            if(transferAccumulator >= SubfloorRules.transferInterval){
                float dt = Math.min(transferAccumulator, 0.5f);
                transferAccumulator = 0f;
                runTransfer(dt);
            }
        }

        if(Vars.net != null && Vars.net.active()){
            if(Vars.net.server()){
                syncAccumulator += Time.delta;
                if(dirty && syncAccumulator >= 0.25f){
                    syncAccumulator = 0f;
                    dirty = false;
                    try{
                        Vars.net.send(new SubfloorSyncPacket(false, encodeSnapshot()), true);
                    }catch(Throwable t){
                        Log.err("[Subfloor] snapshot send failed", t);
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // 事后补铺：单个建造请求 / 单个施工任务
    // ---------------------------------------------------------------------

    public static SubfloorRetrofitJob jobForBuilding(Building target){
        if(target == null || SubfloorLayer.current == null) return null;
        return SubfloorLayer.current.jobAt(target.tileX(), target.tileY());
    }

    /**
     * 发起一次补铺支撑结构的建造请求。
     * 单机直接交给本地施工任务；联机时从客户端发送请求包，由服务端校验并创建任务。
     */
    public static void requestRetrofit(Building target, Team team){
        if(target == null || team == null || Vars.state == null || !Vars.state.isGame()) return;
        int ox = target.tileX(), oy = target.tileY();
        Unit requester = Vars.player != null ? Vars.player.unit() : null;
        int unitId = requester == null ? -1 : requester.id;
        if(Vars.net != null && Vars.net.active() && Vars.net.client()){
            Vars.net.send(new SubfloorRequestPacket(ox, oy, team.id, unitId), true);
        }else{
            handleRetrofitRequest(team, ox, oy, unitId);
        }
    }

    /** 服务端处理补铺请求：把整个 N×N 支撑方阵登记为一个施工任务，并禁用上方建筑。 */
    public static void handleRetrofitRequest(Team team, int ox, int oy, int builderUnitId){
        if(Vars.state == null || !Vars.state.isGame() || Vars.world == null || SubfloorLayer.current == null || team == null) return;
        SubfloorLayer layer = SubfloorLayer.current;
        Building target = Vars.world.build(ox, oy);
        if(target == null || target.team != team || target.block == null) return;
        if(SubfloorRules.isUnderlay(target.block) || target instanceof ConstructBuild) return;
        if(layer.jobAt(ox, oy) != null) return;
        int missing = SubfloorPlanner.countMissing(target, team);
        if(missing <= 0) return;
        if(!SubfloorPlanner.canRetrofit(target, team)) return;
        if(!SubfloorPlanner.canAffordCost(team, TriLogistics.subfloorDuct.requirements, missing)) return;
        SubfloorRetrofitJob job = SubfloorRetrofitJob.create(layer.nextJobId++, ox, oy, team, target.block, missing, builderUnitId, target.enabled);
        layer.jobs.put(Point2.pack(ox, oy), job);
        target.enabled = false;
        markDirty();
    }

    private static void enforceJobsDisabled(){
        SubfloorLayer layer = SubfloorLayer.current;
        if(layer == null || Vars.world == null || layer.jobs.size == 0) return;
        for(IntMap.Entry<SubfloorRetrofitJob> e : layer.jobs.entries()){
            SubfloorRetrofitJob job = e.value;
            if(job == null) continue;
            Building target = Vars.world.build(job.ox, job.oy);
            if(target != null && target.team == job.team && target.block == job.upperBlock){
                target.enabled = false;
            }
        }
    }

    /** 服务端每帧核对施工任务：目标失效则取消并退款；目标仍在则保持禁用。 */
    private static void reconcileJobs(){
        SubfloorLayer layer = SubfloorLayer.current;
        if(layer == null || Vars.world == null || layer.jobs.size == 0) return;
        Seq<SubfloorRetrofitJob> cancel = new Seq<>();
        Seq<SubfloorRetrofitJob> alreadyDone = new Seq<>();
        for(IntMap.Entry<SubfloorRetrofitJob> e : layer.jobs.entries()){
            SubfloorRetrofitJob job = e.value;
            if(job == null) continue;
            Building target = Vars.world.build(job.ox, job.oy);
            if(target == null || target.team != job.team || target.block != job.upperBlock || target instanceof ConstructBuild){
                cancel.add(job);
                continue;
            }
            if(!SubfloorPlanner.canRetrofit(target, job.team)){
                cancel.add(job);
                continue;
            }
            if(SubfloorPlanner.countMissing(target, job.team) == 0){
                alreadyDone.add(job);
                continue;
            }
            target.enabled = false;
        }
        for(int i = 0; i < alreadyDone.size; i++){
            SubfloorRetrofitJob job = alreadyDone.get(i);
            if(layer.jobs.get(Point2.pack(job.ox, job.oy)) != job) continue;
            layer.jobs.remove(Point2.pack(job.ox, job.oy));
            clearRetrofitRequest(job);
            Building target = Vars.world.build(job.ox, job.oy);
            if(target != null && target.block == job.upperBlock && target.team == job.team){
                target.enabled = job.prevEnabled;
            }
            markDirty();
        }
        for(int i = 0; i < cancel.size; i++){
            cancelJob(cancel.get(i));
        }
    }

    /** 收集并按任务 id 排序，保证多个补铺任务之间分配/推进顺序稳定。 */
    private static java.util.ArrayList<SubfloorRetrofitJob> collectJobs(SubfloorLayer layer){
        java.util.ArrayList<SubfloorRetrofitJob> list = new java.util.ArrayList<>();
        if(layer == null) return list;
        for(IntMap.Entry<SubfloorRetrofitJob> e : layer.jobs.entries()){
            if(e.value != null) list.add(e.value);
        }
        list.sort((a, b) -> Integer.compare(a.id, b.id));
        return list;
    }

    /** 创建给原版 BuilderComp/BuilderAI 使用的代理 BuildPlan：立即标记 initialized，避免落进真正的 beginPlace。 */
    private static BuildPlan createProxyPlan(SubfloorRetrofitJob job){
        BuildPlan plan = new BuildPlan(job.ox, job.oy, 0, TriLogistics.subfloorRetrofitRequest, null);
        plan.initialized = true;
        return plan;
    }

    /** 只有处于原版自动/协助建造控制下的单位才承接补铺请求；玩家自己当前控制的单位不注入计划队列。 */
    private static boolean isAutoBuilderUnit(Unit unit){
        Object ctrl = unit.controller();
        if(ctrl instanceof BuilderAI) return true;
        if(ctrl instanceof CommandAI commandAI){
            UnitCommand command = commandAI.currentCommand();
            return command == UnitCommand.rebuildCommand || command == UnitCommand.assistCommand;
        }
        return false;
    }

    private static boolean hasNonProxyPlans(Unit unit){
        Queue<BuildPlan> plans = unit.plans();
        if(plans == null || plans.size == 0) return false;
        Block proxy = TriLogistics.subfloorRetrofitRequest;
        for(int i = 0; i < plans.size; i++){
            BuildPlan plan = plans.get(i);
            if(plan != null && plan.block != proxy) return true;
        }
        return false;
    }

    private static boolean hasAnyProxyPlan(Unit unit){
        Queue<BuildPlan> plans = unit.plans();
        if(plans == null || plans.size == 0) return false;
        Block proxy = TriLogistics.subfloorRetrofitRequest;
        for(int i = 0; i < plans.size; i++){
            BuildPlan plan = plans.get(i);
            if(plan != null && plan.block == proxy) return true;
        }
        return false;
    }

    private static void removeProxyPlans(Unit unit, SubfloorRetrofitJob job){
        if(unit == null) return;
        Queue<BuildPlan> plans = unit.plans();
        if(plans == null || plans.size == 0) return;
        Block proxy = TriLogistics.subfloorRetrofitRequest;
        for(int i = plans.size - 1; i >= 0; i--){
            BuildPlan plan = plans.get(i);
            if(plan == null || plan.block != proxy) continue;
            if(job == null || (plan.x == job.ox && plan.y == job.oy)){
                plans.removeIndex(i);
            }
        }
    }

    /** 这是同队建造单位正在响应的整栋补铺请求；返回该单位是否仍保持响应。 */
    private static boolean ensureUnitProxyPlan(Unit unit, SubfloorRetrofitJob job){
        Queue<BuildPlan> plans = unit.plans();
        if(plans == null) return false;
        Block proxy = TriLogistics.subfloorRetrofitRequest;
        BuildPlan match = null;
        for(int i = plans.size - 1; i >= 0; i--){
            BuildPlan plan = plans.get(i);
            if(plan == null || plan.block != proxy) continue;
            if(match == null && plan.x == job.ox && plan.y == job.oy){
                match = plan;
                plan.initialized = true;
            }else{
                plans.removeIndex(i);
            }
        }
        if(match != null) return true;
        // 已在建造范围内时原版 BuilderComp 会逐帧消耗该代理计划；重新补回以保持单位停在目标旁
        //（plan.initialized=true，因此 BuilderComp 只会丢弃它而不会触发真实 beginPlace）。
        if(!inBuilderRange(unit, job)) return false;
        unit.addBuild(createProxyPlan(job), false);
        return true;
    }

    private static void clearRetrofitRequest(SubfloorRetrofitJob job){
        if(job == null) return;
        retrofitAssignments.entrySet().removeIf(e -> e.getValue() == job.id);
        if(Groups.unit != null){
            for(Unit unit : Groups.unit){
                removeProxyPlans(unit, job);
            }
        }
    }

    private static void clearAllRetrofitRequests(){
        retrofitAssignments.clear();
        if(Groups.unit != null){
            for(Unit unit : Groups.unit){
                removeProxyPlans(unit, null);
            }
        }
    }

    /**
     * 把正在进行的整栋补铺任务作为建造请求投递给同队自动建造单位：
     * 给空闲的 BuilderAI/重建命令单位放入一个原版 BuildPlan（代理方块 + initialized=true），
     * 让原版 BuilderAI 负责寻路移动、BuilderComp 负责朝向/光束/音效表现；
     * 实际进度仍由 updateRetrofitJobs 按原版建造公式推进。
     */
    private static void syncRetrofitRequests(SubfloorLayer layer){
        if(layer == null || Vars.world == null || layer.jobs.size == 0){
            if(!retrofitAssignments.isEmpty()) clearAllRetrofitRequests();
            return;
        }
        java.util.ArrayList<SubfloorRetrofitJob> jobs = collectJobs(layer);
        HashMap<Integer, SubfloorRetrofitJob> byId = new HashMap<>();
        java.util.HashSet<Integer> assignedJobs = new java.util.HashSet<>();
        for(int i = 0; i < jobs.size(); i++){
            byId.put(jobs.get(i).id, jobs.get(i));
        }

        Iterator<Map.Entry<Integer, Integer>> it = retrofitAssignments.entrySet().iterator();
        while(it.hasNext()){
            Map.Entry<Integer, Integer> entry = it.next();
            Unit unit = findUnitById(entry.getKey());
            SubfloorRetrofitJob job = byId.get(entry.getValue());
            if(unit == null || unit.dead() || job == null || unit.team != job.team || !isAutoBuilderUnit(unit)){
                removeProxyPlans(unit, job);
                it.remove();
                continue;
            }
            if(hasNonProxyPlans(unit) || !ensureUnitProxyPlan(unit, job)){
                removeProxyPlans(unit, job);
                it.remove();
                continue;
            }
            assignedJobs.add(job.id);
        }

        // 为还没有单位响应的补铺任务挑选最近的一个空闲同队自动建造单位。
        for(int j = 0; j < jobs.size(); j++){
            SubfloorRetrofitJob job = jobs.get(j);
            if(job == null || assignedJobs.contains(job.id)) continue;
            float wx = job.ox * Vars.tilesize + job.upperBlock.offset;
            float wy = job.oy * Vars.tilesize + job.upperBlock.offset;
            Unit best = null;
            float bestDst = Float.MAX_VALUE;
            for(Unit unit : Groups.unit){
                if(unit == null || unit.dead() || unit.team != job.team || unit.type == null) continue;
                if(Vars.player != null && unit == Vars.player.unit()) continue;
                if(retrofitAssignments.containsKey(unit.id)) continue;
                if(!isAutoBuilderUnit(unit)) continue;
                if(unit.type.buildSpeed <= 0f || unit.buildSpeedMultiplier <= 0f) continue;
                if(hasNonProxyPlans(unit) || hasAnyProxyPlan(unit)) continue;
                float dst = unit.dst2(wx, wy);
                if(dst < bestDst){
                    bestDst = dst;
                    best = unit;
                }
            }
            if(best != null){
                retrofitAssignments.put(best.id, job.id);
                assignedJobs.add(job.id);
                best.addBuild(createProxyPlan(job), false);
            }
        }
    }

    /** 按原版建造速度公式，用玩家/同队建造单位推进所有补铺施工任务。 */
    private static void updateRetrofitJobs(){
        SubfloorLayer layer = SubfloorLayer.current;
        if(layer == null || Vars.world == null || layer.jobs.size == 0) return;
        java.util.ArrayList<SubfloorRetrofitJob> list = collectJobs(layer);
        ObjectSet<Unit> busy = new ObjectSet<>();
        for(int i = 0; i < list.size(); i++){
            SubfloorRetrofitJob job = list.get(i);
            if(layer.jobAt(job.ox, job.oy) != job) continue;
            // 必须有一台真实的建造单位（玩家单位或同队建造机）在目标建造范围内才会施工。
            Unit builder = resolveBuilder(job, busy);
            if(builder == null) continue;
            CoreBuild core = builder.core();
            if(core == null) continue;
            // 与 BuilderComp/UnitEntity 一致：ls = 1/buildCost * buildSpeed * 倍率 * 规则倍率，按 Time.delta 推进。
            float amount = (1f / job.buildCost) * builder.type.buildSpeed * builder.buildSpeedMultiplier * Vars.state.rules.buildSpeed(builder.team) * Time.delta;
            if(amount <= 0f) continue;
            busy.add(builder);
            if(!Vars.headless && Vars.control != null && Vars.control.sound != null){
                Tile soundTile = Vars.world.tile(job.ox, job.oy);
                if(soundTile != null) Vars.control.sound.loop(Sounds.loopBuild, soundTile, 1.3f);
            }
            boolean done = job.construct(builder, core, amount);
            markDirty();
            if(done){
                finishRetrofitJob(job);
            }
        }
    }

    private static Unit findUnitById(int id){
        if(id < 0) return null;
        for(Unit u : Groups.unit){
            if(u != null && u.id == id) return u;
        }
        return null;
    }

    private static float builderRange(Unit u){
        return Vars.state.rules.infiniteResources ? Float.MAX_VALUE : u.type.buildRange;
    }

    private static boolean inBuilderRange(Unit u, SubfloorRetrofitJob job){
        float wx = job.ox * Vars.tilesize + job.upperBlock.offset;
        float wy = job.oy * Vars.tilesize + job.upperBlock.offset;
        return u.within(wx, wy, builderRange(u));
    }

    private static boolean usableBuilder(Unit u, SubfloorRetrofitJob job, ObjectSet<Unit> busy){
        if(u == null || u.dead() || busy.contains(u) || u.team != job.team || u.type == null) return false;
        if(u.type.buildSpeed <= 0f || u.buildSpeedMultiplier <= 0f) return false;
        return inBuilderRange(u, job);
    }

    private static Unit resolveBuilder(SubfloorRetrofitJob job, ObjectSet<Unit> busy){
        Unit preferred = findUnitById(job.builderUnitId);
        if(usableBuilder(preferred, job, busy)) return preferred;
        Unit playerUnit = Vars.player != null ? Vars.player.unit() : null;
        if(usableBuilder(playerUnit, job, busy)) return playerUnit;
        // 服务端/玩家不在场时：使用范围内最近的同队建造机（例如指挥/待命的建造单位）。
        float wx = job.ox * Vars.tilesize + job.upperBlock.offset;
        float wy = job.oy * Vars.tilesize + job.upperBlock.offset;
        Unit best = null;
        float bestDst = Float.MAX_VALUE;
        for(Unit u : Groups.unit){
            if(!usableBuilder(u, job, busy)) continue;
            float dst = u.dst2(wx, wy);
            if(dst < bestDst){
                best = u;
                bestDst = dst;
            }
        }
        return best;
    }

    /** 进度达到 100%：一次性把整个支撑方阵登记为被覆盖底层，并恢复上方建筑。 */
    public static void finishRetrofitJob(SubfloorRetrofitJob job){
        SubfloorLayer layer = SubfloorLayer.current;
        if(layer == null || Vars.world == null || job == null) return;
        Building target = Vars.world.build(job.ox, job.oy);
        if(target == null || target.team != job.team || target.block != job.upperBlock || target instanceof ConstructBuild){
            cancelJob(job);
            return;
        }
        if(!SubfloorPlanner.canRetrofit(target, job.team)){
            cancelJob(job);
            return;
        }
        Team team = job.team;
        int bx = job.ox, by = job.oy;
        for(int x = job.minX; x <= job.maxX; x++){
            for(int y = job.minY; y <= job.maxY; y++){
                if(layer.get(x, y) != null) continue;
                Tile tile = Vars.world.tile(x, y);
                if(tile == null) continue;
                if(!SubfloorRules.canPlaceUnderlayOn(tile)) continue;
                SubfloorCell cell = layer.addCell(x, y, team);
                cell.originalOverlay = SubfloorLayer.normalizeOverlay(tile.overlay());
                coverCell(cell, tile, job.upperBlock, bx, by);
            }
        }
        // 整个 N×N 足迹统一登记为已覆盖，已有格/新补格都挂到同一上方建筑下。
        finishCover(job.upperBlock, bx, by, team);
        rebindAllShells();
        layer.jobs.remove(Point2.pack(bx, by));
        clearRetrofitRequest(job);
        target.enabled = job.prevEnabled;
        markDirty();
    }

    private static void cancelJob(SubfloorRetrofitJob job){
        SubfloorLayer layer = SubfloorLayer.current;
        if(layer == null || job == null) return;
        layer.jobs.remove(Point2.pack(job.ox, job.oy));
        clearRetrofitRequest(job);
        if(Vars.world != null){
            Building target = Vars.world.build(job.ox, job.oy);
            if(target != null && target.block == job.upperBlock && target.team == job.team){
                target.enabled = job.prevEnabled;
            }
        }
        if(Vars.state != null && Vars.state.teams != null){
            var cores = Vars.state.teams.cores(job.team);
            if(cores.size > 0) job.refundConsumed(cores.first());
        }
        markDirty();
    }

    // ---------------------------------------------------------------------
    // 覆盖状态机与对账
    // ---------------------------------------------------------------------

    /** 上方方块开始施工：把完整足迹内的底层格标记为 pending。 */
    public static void onConstructBegin(Tile tile, ConstructBuild cb){
        SubfloorLayer layer = SubfloorLayer.current;
        if(layer == null || cb == null || cb.current == null) return;
        Block target = cb.current;
        if(SubfloorRules.isUnderlay(target)) return;
        int ox = cb.tileX(), oy = cb.tileY();
        if(!SubfloorRules.hasFullFoundation(cb.team, ox, oy, target)) return;
        int minX = SubfloorRules.footprintMinX(ox, target), maxX = SubfloorRules.footprintMaxX(ox, target);
        int minY = SubfloorRules.footprintMinY(oy, target), maxY = SubfloorRules.footprintMaxY(oy, target);
        for(int x = minX; x <= maxX; x++){
            for(int y = minY; y <= maxY; y++){
                SubfloorCell cell = layer.get(x, y);
                if(cell == null || cell.team != cb.team) continue;
                if(cell.state == SubfloorCell.COVERED) continue;
                captureOriginalOverlay(cell);
                cell.state = SubfloorCell.PENDING_CONSTRUCT;
                cell.upperBlock = target;
                cell.upperOriginX = ox;
                cell.upperOriginY = oy;
            }
        }
        markDirty();
    }

    public static void reconcile(){
        SubfloorLayer layer = SubfloorLayer.current;
        if(layer == null || Vars.world == null) return;
        for(int i = layer.all.size - 1; i >= 0; i--){
            if(i >= layer.all.size) continue;
            SubfloorCell cell = layer.all.get(i);
            Tile tile = Vars.world.tile(cell.x, cell.y);
            if(tile == null) continue;
            Block tb = tile.block();
            Building build = tile.build;

            if(cell.state == SubfloorCell.UNCOVERED){
                if(tb instanceof SubfloorDuct){
                    if(build instanceof SubfloorDuct.SubfloorShellBuild shell && shell.cell != cell){
                        shell.cell = cell;
                        shell.bindModule();
                    }
                    // 确保未被莫名其妙标记覆盖的底层仍显示原始覆盖层。
                    if(tile.overlay() instanceof SubfloorMarkers.MarkerFloor) restoreOverlay(tile, cell);
                }else if(tb == Blocks.air || build == null){
                    // 外壳被拆除/摧毁
                    restoreOverlay(tile, cell);
                    layer.removeCell(cell.x, cell.y);
                    markDirty();
                    rebindAllShells();
                }else if(build instanceof ConstructBuild cb && cb.current != null && cb.current != Blocks.air){
                    if(!SubfloorRules.isUnderlay(cb.current) && SubfloorRules.hasFullFoundation(cell.team, cb.tileX(), cb.tileY(), cb.current)){
                        onConstructBegin(tile, cb);
                    }
                }else if(tb != null && tb != Blocks.air && !SubfloorRules.isUnderlay(tb)){
                    // 建筑已在底层上完工但事件未覆盖（例如读档/蓝图/编辑器）
                    int ox = build != null ? build.tileX() : cell.x;
                    int oy = build != null ? build.tileY() : cell.y;
                    if(SubfloorRules.hasFullFoundation(cell.team, ox, oy, tb)){
                        finishCover(tb, ox, oy, cell.team);
                    }
                }
            }else if(cell.state == SubfloorCell.PENDING_CONSTRUCT){
                if(build instanceof ConstructBuild cb && cb.current == cell.upperBlock){
                    // 仍在施工
                }else if(tb == cell.upperBlock && build != null && !(build instanceof ConstructBuild)){
                    finishCover(cell.upperBlock, cell.upperOriginX, cell.upperOriginY, cell.team);
                }else if(tb instanceof SubfloorDuct){
                    cell.state = SubfloorCell.UNCOVERED;
                    cell.upperBlock = null;
                    cell.upperOriginX = cell.upperOriginY = -1;
                    restoreOverlay(tile, cell);
                    if(build instanceof SubfloorDuct.SubfloorShellBuild shell){
                        shell.cell = cell;
                        shell.bindModule();
                    }
                }else{
                    cell.state = SubfloorCell.UNCOVERED;
                    cell.upperBlock = null;
                    cell.upperOriginX = cell.upperOriginY = -1;
                    restoreOverlay(tile, cell);
                    if(tb == Blocks.air || build == null){
                        restoreShellAt(cell, tile);
                    }
                }
            }else{ // COVERED
                if(tb instanceof SubfloorDuct){
                    // 异常：覆盖格的底层外壳重新出现，按未覆盖处理并恢复覆盖层。
                    cell.state = SubfloorCell.UNCOVERED;
                    cell.upperBlock = null;
                    cell.upperOriginX = cell.upperOriginY = -1;
                    restoreOverlay(tile, cell);
                    if(build instanceof SubfloorDuct.SubfloorShellBuild shell){
                        shell.cell = cell;
                        shell.bindModule();
                    }
                }else if(tb instanceof ConstructBlock || build instanceof ConstructBuild){
                    // 上方建筑正在拆除或被替换，保持覆盖态等待最终结果。
                }else if(tb == Blocks.air || build == null){
                    // 上方建筑被拆除/摧毁；恢复覆盖层与底层外壳。
                    cell.state = SubfloorCell.UNCOVERED;
                    cell.upperBlock = null;
                    cell.upperOriginX = cell.upperOriginY = -1;
                    restoreOverlay(tile, cell);
                    restoreShellAt(cell, tile);
                }else if(tb == cell.upperBlock){
                    ensureMarker(tile, cell);
                }else{
                    // 上方换成了另一个建筑
                    int ox = build != null ? build.tileX() : cell.x;
                    int oy = build != null ? build.tileY() : cell.y;
                    coverCell(cell, tile, tb, ox, oy);
                }
            }
        }
        // 多格建筑足迹可能包含尚未标记的格（读档时只存在 origin 格）；补齐覆盖。
        for(int i = 0; i < layer.all.size; i++){
            SubfloorCell cell = layer.all.get(i);
            if(cell.state != SubfloorCell.COVERED || Vars.world == null) continue;
            Tile tile = Vars.world.tile(cell.x, cell.y);
            if(tile == null) continue;
            Building build = tile.build;
            if(build != null && build.block == cell.upperBlock && !(build instanceof ConstructBuild)){
                int ox = build.tileX(), oy = build.tileY();
                if(ox != cell.upperOriginX || oy != cell.upperOriginY){
                    cell.upperOriginX = ox;
                    cell.upperOriginY = oy;
                }
            }
        }
    }

    public static void finishCover(Block upper, int ox, int oy, Team team){
        SubfloorLayer layer = SubfloorLayer.current;
        if(layer == null || Vars.world == null || upper == null) return;
        // ox/oy 是原版锚点（Building.tileX()/tileY()，即 Build.beginPlace 收到的 x/y），
        // 足迹必须加 upper.sizeOffset，不能直接按 ox..ox+size-1 计算。
        int minX = SubfloorRules.footprintMinX(ox, upper), maxX = SubfloorRules.footprintMaxX(ox, upper);
        int minY = SubfloorRules.footprintMinY(oy, upper), maxY = SubfloorRules.footprintMaxY(oy, upper);
        for(int x = minX; x <= maxX; x++){
            for(int y = minY; y <= maxY; y++){
                SubfloorCell cell = layer.get(x, y);
                if(cell == null || cell.team != team) continue;
                Tile tile = Vars.world.tile(x, y);
                if(tile == null) continue;
                coverCell(cell, tile, upper, ox, oy);
            }
        }
        markDirty();
    }

    public static void coverCell(SubfloorCell cell, Tile tile, Block upper, int ox, int oy){
        captureOriginalOverlay(cell);
        cell.state = SubfloorCell.COVERED;
        cell.upperBlock = upper;
        cell.upperOriginX = ox;
        cell.upperOriginY = oy;
        Block marker = SubfloorMarkers.markerFor(cell);
        if(tile.overlay() != marker){
            tile.setOverlay(marker);
        }
    }

    private static void captureOriginalOverlay(SubfloorCell cell){
        Tile tile = Vars.world == null ? null : Vars.world.tile(cell.x, cell.y);
        if(tile == null) return;
        Block ov = tile.overlay();
        if(ov != null && ov != Blocks.air && !(ov instanceof SubfloorMarkers.MarkerFloor)){
            cell.originalOverlay = ov;
        }
    }

    private static void ensureMarker(Tile tile, SubfloorCell cell){
        Block marker = SubfloorMarkers.markerFor(cell);
        if(tile.overlay() != marker){
            captureOriginalOverlay(cell);
            tile.setOverlay(marker);
        }
    }

    public static void restoreOverlay(Tile tile, SubfloorCell cell){
        if(tile == null) return;
        Block ov = tile.overlay();
        if(cell != null && cell.originalOverlay != null && cell.originalOverlay != Blocks.air){
            if(ov != cell.originalOverlay) tile.setOverlay(cell.originalOverlay);
        }else if(ov instanceof SubfloorMarkers.MarkerFloor){
            tile.clearOverlay();
        }
    }

    public static void restoreShellAt(SubfloorCell cell, Tile tile){
        if(tile == null) return;
        Block shellBlock = triangle.content.TriLogistics.subfloorDuct;
        if(tile.block() != shellBlock){
            tile.setBlock(shellBlock, cell.team, 0);
        }
        restoreOverlay(tile, cell);
        if(tile.build instanceof SubfloorDuct.SubfloorShellBuild shell){
            shell.cell = cell;
            shell.bindModule();
        }
    }

    public static void rebindAllShells(){
        SubfloorLayer layer = SubfloorLayer.current;
        if(layer == null || Vars.world == null) return;
        for(int i = 0; i < layer.all.size; i++){
            SubfloorCell cell = layer.all.get(i);
            if(cell.state != SubfloorCell.UNCOVERED) continue;
            Tile tile = Vars.world.tile(cell.x, cell.y);
            if(tile != null && tile.build instanceof SubfloorDuct.SubfloorShellBuild shell){
                shell.cell = cell;
                shell.bindModule();
            }
        }
    }

    // ---------------------------------------------------------------------
    // 共享库存传输
    // ---------------------------------------------------------------------

    static class SubfloorSource extends Building{
        SubfloorSource(Team team){
            super();
            this.team = team;
            this.block = Blocks.air;
        }
    }

    private static boolean isProducer(Building b){
        if(b == null || b.block == null) return false;
        if(b instanceof SubfloorIo) return true;
        Block bl = b.block;
        return bl instanceof Drill || bl instanceof GenericCrafter || bl instanceof Pump || bl instanceof SolidPump;
    }

    private static boolean isProductionLiquidBlock(Block bl){
        return bl instanceof Pump || bl instanceof SolidPump || bl instanceof GenericCrafter;
    }

    private static boolean isStorage(Building b){
        if(b == null || b.block == null) return false;
        if(b.block instanceof StorageBlock) return true;
        return b.block instanceof mindustry.world.blocks.liquid.LiquidRouter && b.block.liquidCapacity >= 60f;
    }

    private static boolean wantsItem(Building b, Item item){
        if(b == null || b.block == null || item == null) return false;
        if(isStorage(b)) return false;
        if(b instanceof SubfloorIo io) return io.subfloorProtectsItem(item) || io.subfloorOutputItems().contains(item);
        return b.block.consumesItem(item);
    }

    private static boolean wantsLiquid(Building b, Liquid liquid){
        if(b == null || b.block == null || liquid == null) return false;
        if(isStorage(b)) return false;
        if(b instanceof SubfloorIo io) return io.subfloorProtectsLiquid(liquid) || io.subfloorOutputLiquids().contains(liquid);
        return b.block.consumesLiquid(liquid);
    }

    private static boolean producerAllowsItem(Building b, Item item){
        if(b instanceof SubfloorIo io){
            if(io.subfloorProtectsItem(item)) return false;
            return io.subfloorOutputItems().contains(item);
        }
        if(b.block instanceof Drill || b.block instanceof GenericCrafter || b.block instanceof Pump || b.block instanceof SolidPump){
            return !b.block.consumesItem(item);
        }
        return false;
    }

    private static boolean producerAllowsLiquid(Building b, Liquid liquid){
        if(b instanceof SubfloorIo io){
            if(io.subfloorProtectsLiquid(liquid)) return false;
            return io.subfloorOutputLiquids().contains(liquid);
        }
        if(isProductionLiquidBlock(b.block)) return !b.block.consumesLiquid(liquid);
        return false;
    }

    private static void runTransfer(float dt){
        SubfloorLayer layer = SubfloorLayer.current;
        if(layer == null || Vars.world == null) return;
        Seq<SubfloorComponent> comps = new Seq<>();
        for(arc.struct.IntMap.Entry<SubfloorComponent> e : layer.components.entries()){
            if(e.value != null && e.value.cells.size > 0) comps.add(e.value);
        }
        for(SubfloorComponent comp : comps){
            transferComponent(layer, comp, dt);
        }
    }

    private static void transferComponent(SubfloorLayer layer, SubfloorComponent comp, float dt){
        if(comp.itemCap <= 0 && comp.liquidCap <= 0f) return;
        // 注意：Arc 的 ObjectSet 迭代器不支持嵌套，这里用 Seq + 下标遍历作为端点列表。
        ObjectSet<Building> endpointSet = new ObjectSet<>();
        Seq<Building> endpoints = new Seq<>();
        for(SubfloorCell cell : comp.cells){
            if(cell.state != SubfloorCell.COVERED) continue;
            Tile tile = Vars.world.tile(cell.x, cell.y);
            if(tile == null || tile.build == null) continue;
            Building b = tile.build;
            if(b instanceof SubfloorDuct.SubfloorShellBuild || b instanceof ConstructBuild) continue;
            if(!b.enabled) continue;
            if(b.block == null || b.block == Blocks.air) continue;
            if(cell.upperBlock != null && b.block != cell.upperBlock) continue;
            if(endpointSet.add(b)) endpoints.add(b);
        }
        if(endpoints.size == 0) return;

        SubfloorSource source = new SubfloorSource(comp.team);
        int itemBudget = Math.max(1, Math.round(SubfloorRules.itemRate * dt));
        float liquidBudget = Math.max(1f, SubfloorRules.liquidRate * dt);
        boolean moved = false;

        // ---- 1. 拉取（进入共享库存） ----
        for(int ei = 0; ei < endpoints.size; ei++){
            Building b = endpoints.get(ei);
            if(b.items != null){
                boolean storage = isStorage(b);
                boolean producer = isProducer(b);
                if(storage || producer){
                    int itemN = Vars.content.items().size;
                    int[] amounts = new int[itemN];
                    b.items.each((item, amount) -> {
                        if(item != null && item.id < itemN) amounts[item.id] = amount;
                    });
                    for(int i = 0; i < itemN && itemBudget > 0; i++){
                        int count = amounts[i];
                        if(count <= 0) continue;
                        Item item = Vars.content.item(i);
                        int room = comp.itemCap - comp.items.get(item);
                        if(room <= 0) continue;
                        if(storage){
                            if(!hasConsumerDemandItem(endpoints, item, source)) continue;
                        }else{
                            if(!producerAllowsItem(b, item)) continue;
                        }
                        int move = Math.min(Math.min(count, room), itemBudget);
                        if(move <= 0) continue;
                        b.items.remove(item, move);
                        comp.items.add(item, move);
                        itemBudget -= move;
                        moved = true;
                    }
                }
            }
            if(b.liquids != null && b.block != null && (b.block.liquidCapacity > 0f || b instanceof SubfloorIo)){
                boolean storage = isStorage(b);
                boolean producer = isProducer(b);
                if(storage || producer){
                    int liquidN = Vars.content.liquids().size;
                    float[] amounts = new float[liquidN];
                    b.liquids.each((liquid, amount) -> {
                        if(liquid != null && liquid.id < liquidN) amounts[liquid.id] = amount;
                    });
                    for(int i = 0; i < liquidN && liquidBudget > 0.001f; i++){
                        float amount = amounts[i];
                        if(amount <= 0.0001f) continue;
                        Liquid liquid = Vars.content.liquid(i);
                        float room = comp.liquidCap - comp.liquids.get(liquid);
                        if(room <= 0.0001f) continue;
                        if(storage){
                            if(!hasConsumerDemandLiquid(endpoints, liquid, source)) continue;
                        }else{
                            if(!producerAllowsLiquid(b, liquid)) continue;
                        }
                        float move = Math.min(Math.min(amount, room), liquidBudget);
                        if(move <= 0.0001f) continue;
                        b.liquids.remove(liquid, move);
                        comp.liquids.add(liquid, move);
                        liquidBudget -= move;
                        moved = true;
                    }
                }
            }
        }

        // ---- 2. 优先供给真正消耗该内容的机器 ----
        int itemN = Vars.content.items().size;
        for(int i = 0; i < itemN && itemBudget > 0; i++){
            Item item = Vars.content.item(i);
            int available = comp.items.get(item);
            if(available <= 0) continue;
            for(int ei = 0; ei < endpoints.size && itemBudget > 0 && available > 0; ei++){
                Building b = endpoints.get(ei);
                if(!wantsItem(b, item)) continue;
                if(!b.acceptItem(source, item)) continue;
                int max = b.getMaximumAccepted(item);
                int room = max - b.items.get(item);
                if(room <= 0) continue;
                int move = Math.min(Math.min(available, room), itemBudget);
                if(move <= 0) continue;
                comp.items.remove(item, move);
                for(int k = 0; k < move; k++) b.handleItem(source, item);
                available -= move;
                itemBudget -= move;
                moved = true;
            }
        }

        // ---- 3. 再送入仓储/核心与其他可接收端 ----
        for(int i = 0; i < itemN && itemBudget > 0; i++){
            Item item = Vars.content.item(i);
            int available = comp.items.get(item);
            if(available <= 0) continue;
            for(int ei = 0; ei < endpoints.size && itemBudget > 0 && available > 0; ei++){
                Building b = endpoints.get(ei);
                if(wantsItem(b, item)) continue;
                if(b.items == null || !b.acceptItem(source, item)) continue;
                int max = b.getMaximumAccepted(item);
                int room = max - b.items.get(item);
                if(room <= 0) continue;
                int move = Math.min(Math.min(available, room), itemBudget);
                if(move <= 0) continue;
                comp.items.remove(item, move);
                for(int k = 0; k < move; k++) b.handleItem(source, item);
                available -= move;
                itemBudget -= move;
                moved = true;
            }
        }

        // ---- 4. 液体：先消费者，后仓储/核心/其他接收端 ----
        int liquidN = Vars.content.liquids().size;
        for(int i = 0; i < liquidN && liquidBudget > 0.001f; i++){
            Liquid liquid = Vars.content.liquid(i);
            float available = comp.liquids.get(liquid);
            if(available <= 0.0001f) continue;
            for(int ei = 0; ei < endpoints.size && liquidBudget > 0.001f && available > 0.0001f; ei++){
                Building b = endpoints.get(ei);
                if(!wantsLiquid(b, liquid)) continue;
                if(b.liquids == null || !b.acceptLiquid(source, liquid)) continue;
                float room = b.block.liquidCapacity - b.liquids.get(liquid);
                if(room <= 0.0001f) continue;
                float move = Math.min(Math.min(available, room), liquidBudget);
                if(move <= 0.0001f) continue;
                comp.liquids.remove(liquid, move);
                b.handleLiquid(source, liquid, move);
                available -= move;
                liquidBudget -= move;
                moved = true;
            }
        }
        for(int i = 0; i < liquidN && liquidBudget > 0.001f; i++){
            Liquid liquid = Vars.content.liquid(i);
            float available = comp.liquids.get(liquid);
            if(available <= 0.0001f) continue;
            for(int ei = 0; ei < endpoints.size && liquidBudget > 0.001f && available > 0.0001f; ei++){
                Building b = endpoints.get(ei);
                if(wantsLiquid(b, liquid)) continue;
                if(b.liquids == null || b.block.liquidCapacity <= 0f || !b.acceptLiquid(source, liquid)) continue;
                float room = b.block.liquidCapacity - b.liquids.get(liquid);
                if(room <= 0.0001f) continue;
                float move = Math.min(Math.min(available, room), liquidBudget);
                if(move <= 0.0001f) continue;
                comp.liquids.remove(liquid, move);
                b.handleLiquid(source, liquid, move);
                available -= move;
                liquidBudget -= move;
                moved = true;
            }
        }

        if(moved){
            comp.markActive(Time.time + 0.35f);
            markDirty();
        }
    }

    private static boolean hasConsumerDemandItem(Seq<Building> endpoints, Item item, Building source){
        for(int ei = 0; ei < endpoints.size; ei++){
            Building b = endpoints.get(ei);
            if(!b.enabled || isStorage(b) || b.items == null) continue;
            if(wantsItem(b, item) && b.acceptItem(source, item) && b.getMaximumAccepted(item) - b.items.get(item) > 0) return true;
        }
        return false;
    }

    private static boolean hasConsumerDemandLiquid(Seq<Building> endpoints, Liquid liquid, Building source){
        for(int ei = 0; ei < endpoints.size; ei++){
            Building b = endpoints.get(ei);
            if(!b.enabled || isStorage(b) || b.liquids == null) continue;
            float room = b.block.liquidCapacity - b.liquids.get(liquid);
            if(room > 0.0001f && wantsLiquid(b, liquid) && b.acceptLiquid(source, liquid)) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------------
    // 存档 / 网络快照
    // ---------------------------------------------------------------------

    static class Snapshot{
        int nextCompId = 1;
        int nextJobId = 1;
        Seq<CellRec> cells = new Seq<>();
        Seq<CompRec> comps = new Seq<>();
        Seq<JobRec> jobs = new Seq<>();
    }

    static class JobRec{
        int id, ox, oy, teamId, upperId, missing, builderUnitId;
        boolean prevEnabled;
        float progress, buildCost;
        ItemStack[] requirements = new ItemStack[0];
        float[] accumulator = new float[0];
        float[] totalAccumulator = new float[0];
        int[] itemsLeft = new int[0];
    }

    static class CellRec{
        int x, y, teamId, mask, state, origId, upperId, ox, oy, compId;
    }

    static class CompRec{
        int id, teamId, itemCap;
        float liquidCap;
        Seq<int[]> items = new Seq<>();
        Seq<float[]> liquids = new Seq<>();
    }

    private static Snapshot captureSnapshot(){
        Snapshot snap = new Snapshot();
        SubfloorLayer layer = SubfloorLayer.current;
        if(layer == null) return snap;
        snap.nextCompId = layer.nextComponentId;
        snap.nextJobId = layer.nextJobId;
        for(SubfloorCell c : layer.all){
            CellRec r = new CellRec();
            r.x = c.x; r.y = c.y;
            r.teamId = c.team == null ? 0 : c.team.id;
            r.mask = c.mask;
            r.state = c.state;
            r.origId = c.originalOverlay == null ? -1 : c.originalOverlay.id;
            r.upperId = c.upperBlock == null ? -1 : c.upperBlock.id;
            r.ox = c.upperOriginX; r.oy = c.upperOriginY;
            r.compId = c.comp == null ? -1 : c.comp.id;
            snap.cells.add(r);
        }
        int[] compIds = new int[layer.components.size];
        int idx = 0;
        for(arc.struct.IntMap.Entry<SubfloorComponent> e : layer.components.entries()){
            SubfloorComponent comp = e.value;
            if(comp == null || comp.cells.size == 0) continue;
            CompRec cr = new CompRec();
            cr.id = comp.id;
            cr.teamId = comp.team == null ? 0 : comp.team.id;
            cr.itemCap = comp.itemCap;
            cr.liquidCap = comp.liquidCap;
            comp.items.each((item, amount) -> {
                if(item != null && amount > 0) cr.items.add(new int[]{item.id, amount});
            });
            comp.liquids.each((liquid, amount) -> {
                if(liquid != null && amount > 0.0001f) cr.liquids.add(new float[]{liquid.id, amount});
            });
            snap.comps.add(cr);
            idx++;
        }
        for(IntMap.Entry<SubfloorRetrofitJob> e : layer.jobs.entries()){
            SubfloorRetrofitJob job = e.value;
            if(job == null) continue;
            JobRec jr = new JobRec();
            jr.id = job.id;
            jr.ox = job.ox;
            jr.oy = job.oy;
            jr.teamId = job.team == null ? 0 : job.team.id;
            jr.upperId = job.upperBlock == null ? -1 : job.upperBlock.id;
            jr.missing = job.missing;
            jr.builderUnitId = job.builderUnitId;
            jr.prevEnabled = job.prevEnabled;
            jr.progress = job.progress;
            jr.buildCost = job.buildCost;
            int n = job.requirements == null ? 0 : job.requirements.length;
            jr.requirements = new ItemStack[n];
            jr.accumulator = new float[n];
            jr.totalAccumulator = new float[n];
            jr.itemsLeft = new int[n];
            for(int i = 0; i < n; i++){
                jr.requirements[i] = job.requirements[i] == null ? null : job.requirements[i].copy();
                jr.accumulator[i] = job.accumulator != null && i < job.accumulator.length ? job.accumulator[i] : 0f;
                jr.totalAccumulator[i] = job.totalAccumulator != null && i < job.totalAccumulator.length ? job.totalAccumulator[i] : 0f;
                jr.itemsLeft[i] = job.itemsLeft != null && i < job.itemsLeft.length ? job.itemsLeft[i] : 0;
            }
            snap.jobs.add(jr);
        }
        return snap;
    }

    static void writeSnapshot(DataOutput out) throws IOException{
        Snapshot snap = captureSnapshot();
        out.writeInt(3);
        out.writeInt(snap.nextCompId);
        out.writeInt(snap.nextJobId);
        out.writeInt(snap.cells.size);
        for(CellRec r : snap.cells){
            out.writeInt(r.x); out.writeInt(r.y); out.writeInt(r.teamId);
            out.writeInt(r.mask); out.writeInt(r.state);
            out.writeInt(r.origId); out.writeInt(r.upperId);
            out.writeInt(r.ox); out.writeInt(r.oy); out.writeInt(r.compId);
        }
        out.writeInt(snap.comps.size);
        for(CompRec cr : snap.comps){
            out.writeInt(cr.id); out.writeInt(cr.teamId);
            out.writeInt(cr.itemCap); out.writeFloat(cr.liquidCap);
            out.writeInt(cr.items.size);
            for(int[] p : cr.items){ out.writeInt(p[0]); out.writeInt(p[1]); }
            out.writeInt(cr.liquids.size);
            for(float[] p : cr.liquids){ out.writeInt((int)p[0]); out.writeFloat(p[1]); }
        }
        out.writeInt(snap.jobs.size);
        for(JobRec jr : snap.jobs){
            out.writeInt(jr.id); out.writeInt(jr.ox); out.writeInt(jr.oy);
            out.writeInt(jr.teamId); out.writeInt(jr.upperId);
            out.writeInt(jr.missing); out.writeInt(jr.builderUnitId);
            out.writeBoolean(jr.prevEnabled);
            out.writeFloat(jr.progress); out.writeFloat(jr.buildCost);
            int n = jr.requirements == null ? 0 : jr.requirements.length;
            out.writeInt(n);
            for(int i = 0; i < n; i++){
                ItemStack s = jr.requirements[i];
                out.writeInt(s == null || s.item == null ? -1 : s.item.id);
                out.writeInt(s == null ? 0 : s.amount);
                out.writeFloat(i < jr.accumulator.length ? jr.accumulator[i] : 0f);
                out.writeFloat(i < jr.totalAccumulator.length ? jr.totalAccumulator[i] : 0f);
                out.writeInt(i < jr.itemsLeft.length ? jr.itemsLeft[i] : 0);
            }
        }
    }

    static Snapshot readSnapshot(DataInput in) throws IOException{
        Snapshot snap = new Snapshot();
        int version = in.readInt();
        if(version != 1 && version != 2 && version != 3) throw new IOException("Unknown subfloor snapshot version " + version);
        snap.nextCompId = in.readInt();
        snap.nextJobId = version >= 2 ? in.readInt() : 1;
        int cellN = in.readInt();
        for(int i = 0; i < cellN; i++){
            CellRec r = new CellRec();
            r.x = in.readInt(); r.y = in.readInt(); r.teamId = in.readInt();
            if(version <= 2) in.readBoolean(); // 旧版矿脉变体标记，已废弃。
            r.mask = in.readInt(); r.state = in.readInt();
            r.origId = remapBlockId(in.readInt());
            r.upperId = remapBlockId(in.readInt());
            r.ox = in.readInt(); r.oy = in.readInt(); r.compId = in.readInt();
            snap.cells.add(r);
        }
        int compN = in.readInt();
        for(int i = 0; i < compN; i++){
            CompRec cr = new CompRec();
            cr.id = in.readInt(); cr.teamId = in.readInt();
            cr.itemCap = in.readInt(); cr.liquidCap = in.readFloat();
            int itemN = in.readInt();
            for(int k = 0; k < itemN; k++){
                int id = remapItemId(in.readInt()), amount = in.readInt();
                cr.items.add(new int[]{id, amount});
            }
            int liquidN = in.readInt();
            for(int k = 0; k < liquidN; k++){
                int id = remapLiquidId(in.readInt());
                float amount = in.readFloat();
                cr.liquids.add(new float[]{id, amount});
            }
            snap.comps.add(cr);
        }
        if(version >= 2){
            int jobN = in.readInt();
            for(int i = 0; i < jobN; i++){
                JobRec jr = new JobRec();
                jr.id = in.readInt();
                jr.ox = in.readInt();
                jr.oy = in.readInt();
                jr.teamId = in.readInt();
                jr.upperId = remapBlockId(in.readInt());
                jr.missing = in.readInt();
                jr.builderUnitId = in.readInt();
                jr.prevEnabled = in.readBoolean();
                jr.progress = in.readFloat();
                jr.buildCost = in.readFloat();
                int n = in.readInt();
                jr.requirements = new ItemStack[n];
                jr.accumulator = new float[n];
                jr.totalAccumulator = new float[n];
                jr.itemsLeft = new int[n];
                for(int k = 0; k < n; k++){
                    int itemId = in.readInt();
                    int amount = in.readInt();
                    jr.requirements[k] = itemId >= 0 && itemId < Vars.content.items().size ? new ItemStack(Vars.content.item(itemId), amount) : null;
                    jr.accumulator[k] = in.readFloat();
                    jr.totalAccumulator[k] = in.readFloat();
                    jr.itemsLeft[k] = in.readInt();
                }
                snap.jobs.add(jr);
            }
        }
        return snap;
    }

    /** 存档内容 ID 可能因模组内容增删而变化；读档时立即通过临时映射换算为当前内容 ID。 */
    private static int remapBlockId(int savedId){
        if(savedId < 0) return -1;
        Block block = Vars.content.block(savedId);
        return block == null ? -1 : block.id;
    }

    private static int remapItemId(int savedId){
        if(savedId < 0) return -1;
        var item = Vars.content.item(savedId);
        return item == null ? -1 : item.id;
    }

    private static int remapLiquidId(int savedId){
        if(savedId < 0) return -1;
        var liquid = Vars.content.liquid(savedId);
        return liquid == null ? -1 : liquid.id;
    }

    public static byte[] encodeSnapshot(){
        try{
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bos);
            writeSnapshot(out);
            out.flush();
            return bos.toByteArray();
        }catch(Throwable t){
            Log.err("[Subfloor] encode snapshot failed", t);
            return new byte[0];
        }
    }

    public static void applySnapshotBytes(byte[] bytes){
        if(bytes == null || bytes.length == 0) return;
        try{
            Snapshot snap = readSnapshot(new DataInputStream(new ByteArrayInputStream(bytes)));
            if(Vars.world == null || Vars.state == null || !Vars.state.isGame()){
                pendingSnapshot = snap;
                return;
            }
            if(SubfloorLayer.current == null) createLayer();
            applySnapshot(snap);
        }catch(Throwable t){
            Log.err("[Subfloor] apply snapshot failed", t);
        }
    }

    private static void applySnapshot(Snapshot snap){
        if(Vars.world == null) {
            pendingSnapshot = snap;
            return;
        }
        if(SubfloorLayer.current == null) createLayer();
        SubfloorLayer layer = SubfloorLayer.current;
        clearAllRetrofitRequests();
        Seq<SubfloorRetrofitJob> oldJobs = new Seq<>();
        for(IntMap.Entry<SubfloorRetrofitJob> e : layer.jobs.entries()){
            if(e.value != null) oldJobs.add(e.value);
        }
        layer.clear();
        layer.nextComponentId = Math.max(1, snap.nextCompId);
        layer.nextJobId = Math.max(1, snap.nextJobId);

        for(CellRec r : snap.cells){
            Team team = Team.get(r.teamId);
            SubfloorCell cell = new SubfloorCell(r.x, r.y, team);
            cell.mask = r.mask & 15;
            cell.state = r.state;
            cell.upperOriginX = r.ox;
            cell.upperOriginY = r.oy;
            cell.originalOverlay = r.origId >= 0 ? Vars.content.block(r.origId) : null;
            cell.upperBlock = r.upperId >= 0 ? Vars.content.block(r.upperId) : null;
            layer.cells.put(cell.pos(), cell);
            layer.all.add(cell);
        }

        // 先建分量并挂格，再按快照精确恢复库存。
        java.util.HashMap<Integer, SubfloorComponent> compMap = new java.util.HashMap<>();
        for(CompRec cr : snap.comps){
            Team team = Team.get(cr.teamId);
            SubfloorComponent comp = new SubfloorComponent(cr.id, team);
            comp.itemCap = cr.itemCap;
            comp.liquidCap = cr.liquidCap;
            comp.liquids.capPerType = cr.liquidCap;
            layer.components.put(cr.id, comp);
            layer.nextComponentId = Math.max(layer.nextComponentId, cr.id + 1);
            compMap.put(cr.id, comp);
        }
        for(CellRec r : snap.cells){
            SubfloorCell cell = layer.get(r.x, r.y);
            SubfloorComponent comp = compMap.get(r.compId);
            if(cell != null && comp != null){
                cell.comp = comp;
                comp.cells.add(cell);
            }
        }
        for(CompRec cr : snap.comps){
            SubfloorComponent comp = compMap.get(cr.id);
            if(comp == null) continue;
            comp.recalc();
            for(int[] p : cr.items){
                if(p[0] >= 0 && p[0] < Vars.content.items().size && p[1] > 0){
                    comp.items.set(Vars.content.item(p[0]), Math.min(p[1], comp.itemCap));
                }
            }
            for(float[] p : cr.liquids){
                if((int)p[0] >= 0 && (int)p[0] < Vars.content.liquids().size && p[1] > 0f){
                    comp.liquids.set(Vars.content.liquid((int)p[0]), Math.min(p[1], comp.liquidCap));
                }
            }
        }
        layer.refreshAllMasks();

        // 恢复施工任务（若服务端正在补铺），并校正上方建筑的禁用状态。
        for(JobRec jr : snap.jobs){
            Team team = Team.get(jr.teamId);
            Block upper = jr.upperId >= 0 && jr.upperId < Vars.content.blocks().size ? Vars.content.block(jr.upperId) : null;
            if(team == null || upper == null) continue;
            SubfloorRetrofitJob job = new SubfloorRetrofitJob();
            job.id = jr.id;
            job.ox = jr.ox;
            job.oy = jr.oy;
            job.team = team;
            job.upperBlock = upper;
            job.missing = jr.missing;
            job.builderUnitId = jr.builderUnitId;
            job.prevEnabled = jr.prevEnabled;
            job.progress = jr.progress;
            job.buildCost = jr.buildCost;
            job.minX = SubfloorRules.footprintMinX(jr.ox, upper);
            job.maxX = SubfloorRules.footprintMaxX(jr.ox, upper);
            job.minY = SubfloorRules.footprintMinY(jr.oy, upper);
            job.maxY = SubfloorRules.footprintMaxY(jr.oy, upper);
            job.requirements = jr.requirements == null ? new ItemStack[0] : jr.requirements;
            job.accumulator = jr.accumulator == null ? new float[0] : jr.accumulator;
            job.totalAccumulator = jr.totalAccumulator == null ? new float[0] : jr.totalAccumulator;
            job.itemsLeft = jr.itemsLeft == null ? new int[0] : jr.itemsLeft;
            layer.jobs.put(Point2.pack(jr.ox, jr.oy), job);
            layer.nextJobId = Math.max(layer.nextJobId, jr.id + 1);
        }
        for(int i = 0; i < oldJobs.size; i++){
            SubfloorRetrofitJob old = oldJobs.get(i);
            SubfloorRetrofitJob now = layer.jobAt(old.ox, old.oy);
            if(now != null && now.id == old.id) continue;
            Building target = Vars.world.build(old.ox, old.oy);
            if(target != null && target.block == old.upperBlock && target.team == old.team){
                target.enabled = old.prevEnabled;
            }
        }
        for(IntMap.Entry<SubfloorRetrofitJob> e : layer.jobs.entries()){
            SubfloorRetrofitJob job = e.value;
            if(job == null) continue;
            Building target = Vars.world.build(job.ox, job.oy);
            if(target != null && target.team == job.team && target.block == job.upperBlock){
                target.enabled = false;
            }
        }

        // 补全/校正世界中的外壳、覆盖标记与覆盖层。
        for(SubfloorCell cell : layer.all){
            Tile tile = Vars.world.tile(cell.x, cell.y);
            if(tile == null) continue;
            if(cell.state == SubfloorCell.UNCOVERED){
                if(tile.block() == Blocks.air || tile.build == null || tile.block() instanceof SubfloorDuct || tile.build instanceof ConstructBuild){
                    if(tile.block() != triangle.content.TriLogistics.subfloorDuct){
                        restoreShellAt(cell, tile);
                    }else{
                        restoreOverlay(tile, cell);
                        if(tile.build instanceof SubfloorDuct.SubfloorShellBuild shell){
                            shell.cell = cell;
                            shell.bindModule();
                        }
                    }
                }
            }else{
                if(tile.overlay() == null || tile.overlay() == Blocks.air || !(tile.overlay() instanceof SubfloorMarkers.MarkerFloor)){
                    if(tile.overlay() != null && tile.overlay() != Blocks.air) cell.originalOverlay = tile.overlay();
                    tile.setOverlay(SubfloorMarkers.markerFor(cell));
                }else{
                    tile.setOverlay(SubfloorMarkers.markerFor(cell));
                }
            }
        }
        rebindAllShells();
        markDirty();
    }

    /** 联网同步包：服务端广播完整层快照；客户端可发送请求。 */
    public static class SubfloorSyncPacket extends Packet{
        public boolean request;
        public byte[] payload;

        public SubfloorSyncPacket(){}

        public SubfloorSyncPacket(boolean request, byte[] payload){
            this.request = request;
            this.payload = payload;
        }

        @Override
        public void write(arc.util.io.Writes write){
            write.bool(request);
            int len = payload == null ? 0 : payload.length;
            write.i(len);
            if(len > 0) write.b(payload);
        }

        @Override
        public void read(arc.util.io.Reads read){
            request = read.bool();
            int len = read.i();
            payload = len > 0 ? read.b(len) : new byte[0];
        }

        @Override
        public void handleClient(){
            if(!request) SubfloorSystem.applySnapshotBytes(payload);
        }

        @Override
        public void handleServer(NetConnection con){
            // 由 SubfloorSystem 中注册的 handleServer 处理，以便按连接回复。
        }
    }

    /** 客户端发往服务端的补铺建造请求：只携带上方建筑锚点与请求单位，合法性由服务端重新校验。 */
    public static class SubfloorRequestPacket extends Packet{
        public int x, y, teamId, unitId;

        public SubfloorRequestPacket(){}

        public SubfloorRequestPacket(int x, int y, int teamId, int unitId){
            this.x = x;
            this.y = y;
            this.teamId = teamId;
            this.unitId = unitId;
        }

        @Override
        public void write(Writes write){
            write.i(x);
            write.i(y);
            write.i(teamId);
            write.i(unitId);
        }

        @Override
        public void read(Reads read){
            x = read.i();
            y = read.i();
            teamId = read.i();
            unitId = read.i();
        }

        @Override
        public void handleClient(){
            // 仅客户端 -> 服务端，不需要客户端处理回包。
        }

        @Override
        public void handleServer(NetConnection con){
            // 由 SubfloorSystem 注册的 handleServer 处理。
        }
    }
}