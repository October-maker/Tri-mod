package triangle.black.MRFactory;

import arc.Core;
import arc.Events;
import arc.func.Boolp;
import arc.graphics.Color;
import arc.math.Mathf;
import arc.scene.Element;
import arc.scene.event.ClickListener;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.ui.Button;
import arc.scene.ui.Image;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.Label;
import arc.scene.ui.TextButton;
import arc.scene.ui.Tooltip;
import arc.scene.ui.layout.Cell;
import arc.scene.ui.layout.Table;
import arc.struct.IntMap;
import arc.struct.IntSeq;
import arc.struct.IntSet;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Strings;
import arc.util.Time;
import arc.util.Tmp;
import arc.util.io.Reads;
import arc.util.io.Writes;
import mindustry.Vars;
import mindustry.core.World;
import mindustry.entities.units.BuildPlan;
import mindustry.game.EventType.BlockBuildEndEvent;
import mindustry.game.EventType.SaveWriteEvent;
import mindustry.game.EventType.Trigger;
import mindustry.game.EventType.WorldLoadEvent;
import mindustry.game.Schematic;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.gen.Groups;
import mindustry.input.Binding;
import mindustry.input.DesktopInput;
import mindustry.input.PlaceMode;
import mindustry.input.Placement;
import mindustry.logic.LAccess;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.gen.Unit;
import mindustry.graphics.Pal;
import mindustry.io.SaveFileReader;
import mindustry.io.SaveVersion;
import mindustry.type.Item;
import mindustry.type.ItemStack;
import mindustry.type.Liquid;
import mindustry.type.LiquidStack;
import mindustry.ui.Fonts;
import mindustry.ui.Styles;
import mindustry.world.Build;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.ConstructBlock;
import mindustry.world.blocks.production.GenericCrafter;
import mindustry.world.draw.DrawBlock;
import mindustry.world.draw.DrawDefault;
import triangle.black.TriDraw.TriDrawChain;
import triangle.black.TriDraw.TriDrawLayer;
import triangle.black.TriSetting;
import triangle.content.TriItems;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

/**
 * 固定层数的多配方工厂方块。
 *
 * <p>基础 {@link MultiRecipeFactory} 只保留一层；当玩家把同实例工厂覆盖到已有工厂上时，
 * 放置计划会被替换成这里的 2 层 / 3 层 / ... 变体。每个变体是一个独立 Block，
 * 容量、生产线程数和配置面板数在方块属性中静态确定。
 */
public class StackedMultiRecipeFactory extends MultiRecipeFactory{

    /** 每次堆叠建造固定追加的铝需求数量；不随层数倍增。 */
    public static final int stackAlCost = 30;

    /** 基础工厂 -> 全部堆叠变体。 */
    private static final ObjectMap<MultiRecipeFactory, Seq<StackedMultiRecipeFactory>> variants = new ObjectMap<>();
    /**
     * 待迁移的旧建筑状态（纯数据快照）。
     * 这里刻意不持有 Building 实例：静态表一旦残留，就会让整个建筑、物品模块和电网节点都无法回收。
     */
    private static final IntMap<Snapshot> pending = new IntMap<>();
    /**
     * 正在进行“降层拆除”的格子：格子号 -> 期望被拆掉的方块。
     * 只对这些格子的拆除结果做换层；玩家自己拆同格时方块对不上，不会被误判。
     */
    private static final IntMap<Block> downPending = new IntMap<>();
    /**
     * 降层拆除已完成、等待换块的目标状态。
     * 正常情况下换块在 {@code Core.app.post} 的下一帧执行；但如果玩家恰好在这一帧存档，
     * 就必须在 {@link SaveWriteEvent} 里同步落地，否则存档写到的会是一个空洞。
     */
    private static final IntMap<DowngradePlacement> pendingPlacements = new IntMap<>();
    /** 降层进行中但原建筑引用已随读档丢失：位置 -> 存档里保存的旧建筑快照。 */
    private static final IntMap<Snapshot> downSnapshots = new IntMap<>();
    /** 升层施工进行中：位置 -> 存档里保存的旧建筑快照，等施工完成事件到达时补迁移。 */
    private static final IntMap<Snapshot> restoredUpgradeSnapshots = new IntMap<>();
    /** 降层标记的容量上限；超过说明有标记再也不会被消费，直接整表清空。 */
    private static final int downPendingLimit = 256;
    /** MRF 升降层进度存档块版本。 */
    private static final int stackSaveVersion = 1;
    /** 自定义存档块名称；保存降层意图、旧建筑快照与进行中的升层快照。 */
    private static final String stackSaveChunk = "triangle-mrf-stack-progress";
    /** 自定义存档块读出的待恢复数据；自定义块在 WorldLoadEvent 之后才读，需等下一帧再应用。 */
    private static RestoreData pendingRestore;

    /** 复制蓝图期间临时放行 isVisible()；只在 {@link #schematicCopy()} 的同步调用窗口内为真。 */
    private static boolean schematicCopyAllowed;
    /** 按住 F（Binding.schematicSelect）的起点格子；-1 表示当前没有进行中的选取。 */
    private static int schematicStartX = -1, schematicStartY = -1;

    /** 旧建筑的状态快照：库存 + 各层配方状态，全部是纯数据，不含任何实体引用。 */
    public static class Snapshot{
        public final Seq<ItemStack> items = new Seq<>();
        public final Seq<LiquidStack> liquids = new Seq<>();
        public final Seq<LayerState> layers = new Seq<>();
    }

    /** 一次已确认完成的降层：目标方块、朝向与旧建筑快照。 */
    private static final class DowngradePlacement{
        final Block target;
        final Team team;
        final int rotation;
        final Snapshot snapshot;

        DowngradePlacement(Block target, Team team, int rotation, Snapshot snapshot){
            this.target = target;
            this.team = team;
            this.rotation = rotation;
            this.snapshot = snapshot;
        }
    }

    /** 存档里的一条降层记录。 */
    private static final class DowngradeSave{
        final int pos;
        final Block expected;
        final Snapshot snapshot;

        DowngradeSave(int pos, Block expected, Snapshot snapshot){
            this.pos = pos;
            this.expected = expected;
            this.snapshot = snapshot;
        }
    }

    /** 存档里的一条升层施工记录（旧建筑状态快照）。 */
    private static final class UpgradeSave{
        final int pos;
        final Snapshot snapshot;

        UpgradeSave(int pos, Snapshot snapshot){
            this.pos = pos;
            this.snapshot = snapshot;
        }
    }

    /** 从自定义存档块读出的待恢复状态。 */
    private static final class RestoreData{
        final Seq<DowngradeSave> downgrades = new Seq<>();
        final IntMap<Snapshot> upgrades = new IntMap<>();
    }

    static{
        registerStackSaveChunk();

        // 降层：原版拆除完成（deconstructFinish 触发本事件，随后才 tile.remove()）后，
        // 就地换成少一层的变体，并迁移原建筑的库存与各层配方状态。
        Events.on(BlockBuildEndEvent.class, event -> {
            if(event.tile == null) return;

            if(!event.breaking){
                // 读档前进行中的升层施工：旧建筑没有随 ConstructBlock.prevBuild 恢复，完工后补做状态迁移。
                int pos = event.tile.pos();
                Snapshot snap = restoredUpgradeSnapshots.remove(pos);
                if(snap != null && event.tile.build instanceof MultiRecipeFactoryBuild build
                    && build.block instanceof StackedMultiRecipeFactory){
                    applyRestoredUpgradeSnapshot(build, snap);
                }
                return;
            }

            int pos = event.tile.pos();
            Block expected = downPending.remove(pos);
            if(expected == null) return;

            Tile tile = event.tile;
            Building current = tile.build;
            if(!(current instanceof ConstructBlock.ConstructBuild construct)) return;
            Block previous = construct.previous;
            if(previous == null || previous != expected) return;

            // 原建筑：本次会话内仍可拿到；读档后 prevBuild 为空，则使用存档快照。
            Building old = firstPrev(construct);
            Snapshot restored = downSnapshots.remove(pos);
            Snapshot snap = old != null ? snapshotOf(old) : restored;
            DowngradePlacement placement = downgradePlacement(previous, construct.rotation, event.team, snap);
            if(placement == null) return;

            pendingPlacements.put(pos, placement);
            Core.app.post(() -> applyDowngradePlacement(pos));
        });

        // 存档前只落地已经拆完、只差下一帧换块的降层；仍在拆除中的状态交给自定义存档块与
        // 原版 ConstructBuild 进度一起保存，不再强行把降层进度清零。
        Events.on(SaveWriteEvent.class, event -> flushPendingPlacementsForSave());

        // 换地图/读档时清掉内存中的升降层标记；自定义存档块会在 WorldLoadEvent 之后重新填入待恢复数据。
        Events.on(WorldLoadEvent.class, event -> {
            downPending.clear();
            downSnapshots.clear();
            pending.clear();
            pendingPlacements.clear();
            restoredUpgradeSnapshots.clear();
            pendingRestore = null;
            schematicStartX = schematicStartY = -1;
        });

        // 自定义存档块读完后恢复 MRF 升降层的运行时标记与快照。
        Events.run(Trigger.update, StackedMultiRecipeFactory::applyPendingRestore);

        // 中键吸取：原版 PlacementFragment.updatePick 要求 tryBlock.isVisible()，
        // 而堆叠变体必须对建造菜单永久不可见，所以这里单独复刻同一套取块逻辑。
        Events.run(Trigger.update, StackedMultiRecipeFactory::middlePick);

        // 按住 F 复制蓝图（复制端）：原版 Schematics.create 也按 isVisible() 过滤，
        // 堆叠变体会被整块丢掉；选区里含变体时由这里接管，其余情况仍交给原版。
        // 读取端（useSchematic -> toPlans）的同一过滤由 inSchematicConversion() 放行。
        Events.run(Trigger.update, StackedMultiRecipeFactory::schematicCopy);
    }

    /**
     * 原版中键吸取（{@code PlacementFragment.updatePick}）的等价实现，只处理堆叠变体。
     *
     * <p>基础 MRF 的 isVisible() 为真，仍由原版处理；这里不抢它的活，
     * 只有取到的方块是堆叠变体时才接管，避免一次中键被处理两遍。
     */
    private static void middlePick(){
        if(Vars.state == null || !Vars.state.isGame() || Vars.world == null || Vars.player == null
            || Vars.player.unit() == null || Vars.control == null || Vars.control.input == null){
            return;
        }
        if(Core.scene == null || Core.scene.hasDialog()) return;
        if(Vars.control.input.commandMode || !Vars.player.isBuilder()) return;
        if(!Core.input.keyTap(Binding.pick)) return;

        Tile tile = Vars.world.tileWorld(Core.input.mouseWorldX(), Core.input.mouseWorldY());
        if(tile == null) return;

        Building build = tile.build;
        // 雾里的建筑不能吸取。
        if(build != null && build.inFogTo(Vars.player.team())){
            build = null;
        }

        Block tryBlock = build == null ? null : build instanceof ConstructBlock.ConstructBuild construct ? construct.current : build.block;
        Object tryConfig = build == null || !build.block.copyConfig ? null : build.config();

        // 与 updatePick 一致：鼠标下的建造计划优先于实际方块。
        for(BuildPlan req : Vars.player.unit().plans()){
            if(!req.breaking && req.block.bounds(req.x, req.y, Tmp.r1).contains(Core.input.mouseWorld())){
                tryBlock = req.block;
                tryConfig = req.config;
                break;
            }
        }

        if(!(tryBlock instanceof StackedMultiRecipeFactory stacked) || stacked.baseFactory == null) return;

        // tryBlock.lastConfig 先赋值，再选中方块：后续放置计划会通过 nextConfig() 取到这份配置。
        stacked.lastConfig = tryConfig;
        Vars.control.input.block = stacked;
        stacked.onPicked(tile);
    }

    /**
     * 原版“按住 F 复制蓝图”（{@code DesktopInput.pollInputPlayer} + {@code Schematics.create}）的补充实现。
     *
     * <p>原版 {@code create} 与 {@code toPlans} 都用 {@code isVisible()} 过滤方块，
     * 而堆叠变体必须对建造菜单永久隐藏，于是整块变体会被丢掉。这里只在
     * “选区里确实含堆叠变体”时接管，其余情况完全交给原版，避免影响普通复制。
     *
     * <p>接管时把 {@code create} 与 {@code useSchematic} 放进同一个同步窗口里临时放行
     * {@code isVisible()}（窗口不跨帧，UI 重建拿不到它），这样变体既能算进选区边界，
     * 也能通过 {@code toPlans} 的隐藏过滤进入放置计划；其它隐藏方块仍按原版规则被过滤。
     */
    private static void schematicCopy(){
        if(Core.scene == null) return;

        // 记录起点。不依赖原版的 schemX/schemY，避免本监听器与 DesktopInput.update 的先后顺序影响结果。
        if(Core.input.keyTap(Binding.schematicSelect)
            && !Core.scene.hasKeyboard()
            && Vars.state != null && Vars.state.isGame()
            && Vars.world != null && Vars.player != null && !Vars.player.dead()
            && Vars.control != null && Vars.control.input instanceof DesktopInput desktop
            && desktop.mode != PlaceMode.breaking){
            schematicStartX = World.toTile(Core.input.mouseWorld().x);
            schematicStartY = World.toTile(Core.input.mouseWorld().y);
        }

        if(!Core.input.keyRelease(Binding.schematicSelect) || schematicStartX == -1 || schematicStartY == -1) return;

        int x = schematicStartX, y = schematicStartY;
        schematicStartX = schematicStartY = -1;

        if(Vars.state == null || !Vars.state.isGame() || Vars.world == null || Vars.player == null
            || Vars.player.dead() || Vars.control == null || !(Vars.control.input instanceof DesktopInput input)) return;
        if(Core.scene.hasDialog() || Core.scene.hasKeyboard() || input.locked()) return;
        // 与原版一致：正在拉线放置/拆除时不抢这次释放。
        if(input.selectX != -1 || input.selectY != -1) return;

        int x2 = World.toTile(Core.input.mouseWorld().x);
        int y2 = World.toTile(Core.input.mouseWorld().y);

        Placement.NormalizeResult area = Placement.normalizeArea(x, y, x2, y2, 0, false, Vars.maxSchematicSize);
        if(!containsStackedVariant(area.x, area.y, area.x2, area.y2)) return;

        // 清掉原版的选取起点：若本监听器先于 DesktopInput.update 执行，原版就不会再生成一份不含变体的蓝图。
        input.schemX = -1;
        input.schemY = -1;

        // create() 与 useSchematic() 都是同步调用，窗口不跨帧；窗口内只放行堆叠变体，
        // 其它隐藏方块仍按原版 checkHidden 规则被过滤掉。
        schematicCopyAllowed = true;
        try{
            Schematic schem = Vars.schematics.create(x, y, x2, y2);
            input.lastSchematic = schem.tiles.isEmpty() ? null : schem;
            if(input.lastSchematic != null){
                input.useSchematic(schem, true);
            }
        }finally{
            schematicCopyAllowed = false;
        }
    }

    /** 选区里是否至少有一个“对玩家可见”的堆叠变体建筑（含建造中的 ConstructBuild）。 */
    private static boolean containsStackedVariant(int x, int y, int x2, int y2){
        Team team = Vars.player.team();
        for(int cx = x; cx <= x2; cx++){
            for(int cy = y; cy <= y2; cy++){
                Building build = Vars.world.build(cx, cy);
                if(build == null || !build.isDiscovered(team) || !build.wasVisible) continue;
                Block block = build instanceof ConstructBlock.ConstructBuild construct ? construct.current : build.block;
                if(block instanceof StackedMultiRecipeFactory) return true;
            }
        }
        return false;
    }

    public final MultiRecipeFactory baseFactory;
    public final int layerCount;

    @SuppressWarnings("this-escape")
    public StackedMultiRecipeFactory(MultiRecipeFactory base, int layerCount){
        super(base.plainName() + "-stack" + layerCount);
        this.baseFactory = base;
        this.layerCount = layerCount;
        copyBase(base);
        // 基础工厂的 ConsumePowerRecipe 只统计“当前配方”的耗电；
        // 堆叠体需要把所有层的耗电相加后交给电网。
        // 基础构造已经往 consumers 里登记过一个按单配方结算的电力消费器，必须先移除，
        // 否则它会按最后一层配方把整栋 efficiency 压成 0，带动所有层停摆。
        ConsumePowerRecipe inheritedPower = powerConsumer;
        powerConsumer = new StackedPowerConsume();
        removeConsumer(inheritedPower);
        consume(powerConsumer);
    }

    /** 堆叠工厂的电力需求 = 所有层当前配方的 powerUse 之和。 */
    public static class StackedPowerConsume extends ConsumePowerRecipe{
        public StackedPowerConsume(){
            super(build -> null);
        }

        @Override
        public float requestedPower(Building build){
            return build instanceof StackedMultiRecipeFactory.StackedBuild stacked
                ? stacked.totalPowerUse()
                : super.requestedPower(build);
        }

        @Override
        public float efficiency(Building build){
            // 只按整栋供电比例缩放；某层“欠压即停”由逐层 canProduceLayer 拦截，
            // 不能让一层的门槛把整栋 efficiency 直接压成 0（否则其他层也不产）。
            return build.power == null ? 1f : build.power.status;
        }

        @Override
        public boolean isUndervoltage(Building build){
            if(build instanceof StackedMultiRecipeFactory.StackedBuild stacked){
                return stacked.hasUndervoltageLayer();
            }
            return super.isUndervoltage(build);
        }
    }

    /** 为基础工厂预生成 2..stackLimit 层变体；可重复调用以补齐后增加的上限。 */
    public static void registerVariants(MultiRecipeFactory base){
        if(base == null || !base.stackable) return;
        Seq<StackedMultiRecipeFactory> list = variants.get(base);
        if(list == null){
            list = new Seq<>();
            variants.put(base, list);
        }
        int max = Math.max(2, base.stackLimit);
        for(int i = 2; i <= max; i++){
            int layer = i;
            if(!list.contains(v -> v.layerCount == layer)){
                list.add(new StackedMultiRecipeFactory(base, layer));
            }
        }
        for(StackedMultiRecipeFactory variant : list){
            variant.stackable = variant.layerCount < max;
            variant.replaceable = variant.stackable && base.replaceable;
        }
    }

    /** 根据放置目标选择下一层变体；只接受链上的同实例工厂。 */
    public static Block nextVariant(MultiRecipeFactory current, BuildPlan req){
        if(current == null || req == null || Vars.world == null) return null;
        Tile tile = Vars.world.tile(req.x, req.y);
        if(tile == null || tile.build == null) return null;

        MultiRecipeFactory currentBase = baseOf(current);
        MultiRecipeFactory existingBase = baseOf(tile.build.block);
        if(currentBase == null || currentBase != existingBase) return null;

        int next = layersOf(tile.build.block) + 1;
        if(next > currentBase.stackLimitNow()) return null;
        Seq<StackedMultiRecipeFactory> list = variants.get(currentBase);
        if(list == null) return null;
        for(StackedMultiRecipeFactory variant : list){
            if(variant.layerCount == next) return variant;
        }
        return null;
    }

    /** 达到上限时返回当前顶层方块，防止放置计划落回基础方块。 */
    public static Block topVariant(MultiRecipeFactory current, BuildPlan req){
        if(current == null || req == null || Vars.world == null) return null;
        Tile tile = Vars.world.tile(req.x, req.y);
        if(tile == null || tile.build == null) return null;
        MultiRecipeFactory currentBase = baseOf(current);
        MultiRecipeFactory existingBase = baseOf(tile.build.block);
        if(currentBase == null || currentBase != existingBase) return null;
        return tile.build.block;
    }

    /** 当前格子的工厂链是否已达到上限。 */
    public static boolean atStackLimit(MultiRecipeFactory current, int x, int y){
        if(current == null || Vars.world == null) return false;
        Tile tile = Vars.world.tile(x, y);
        if(tile == null || tile.build == null) return false;
        MultiRecipeFactory base = baseOf(current);
        if(base == null || baseOf(tile.build.block) != base) return false;
        return layersOf(tile.build.block) >= Math.max(1, base.stackLimitNow());
    }

    /** 取基础工厂的某一层变体；不存在时返回 null。 */
    public static StackedMultiRecipeFactory variantOf(MultiRecipeFactory base, int layerCount){
        if(base == null) return null;
        Seq<StackedMultiRecipeFactory> list = variants.get(base);
        if(list == null) return null;
        for(StackedMultiRecipeFactory variant : list){
            if(variant.layerCount == layerCount) return variant;
        }
        return null;
    }

    /** 该方块所属链当前允许的叠层上限；不可堆叠时返回 0。 */
    public static int stackLimitFor(Block block){
        MultiRecipeFactory base = baseOf(block);
        if(base == null || !base.stackAllowed()) return 0;
        return base.stackLimitNow();
    }

    /** 该方块是否还能再叠一层（配置面板按钮用）。 */
    public static boolean canStackUp(Block block){
        MultiRecipeFactory base = baseOf(block);
        if(base == null || !base.stackAllowed()) return false;
        return layersOf(block) + 1 <= base.stackLimitNow();
    }

    /** 该方块是否能减一层（最低保持 1 层基础工厂）。 */
    public static boolean canStackDown(Block block){
        MultiRecipeFactory base = baseOf(block);
        if(base == null) return false;
        return layersOf(block) > 1;
    }

    /**
     * 让一个已建成的工厂向上叠一层（配置面板“堆叠”按钮）。
     * 走原版建造队列：把“上一层变体”作为普通放置计划压进玩家单位的计划队列，
     * 由原版 {@code Unit.updateBuildLogic()} 依次完成 beginPlace → 逐帧 construct → 完工，
     * 于是自动获得原版的扣料、建造时间和建造进度条。
     *
     * <p>注意：直接调 {@link Build#beginPlace} 只会生成一个 progress 恒为 0 的
     * ConstructBuild（进度推进完全由单位的建造计划驱动，见 v150 的 Unit.updateBuildLogic），
     * 所以这里必须入队 BuildPlan 而不是直接放置。
     */
    public static boolean stackUp(Building build){
        if(build == null || build.tile == null || Vars.player == null || Vars.player.unit() == null) return false;
        if(!Vars.player.isBuilder()) return false;
        MultiRecipeFactory base = baseOf(build.block);
        if(base == null || !base.stackAllowed()) return false;
        int next = layersOf(build.block) + 1;
        if(next > base.stackLimitNow()) return false;
        StackedMultiRecipeFactory target = variantOf(base, next);
        if(target == null) return false;

        Tile tile = build.tile;
        Vars.player.unit().addBuild(new BuildPlan(tile.x, tile.y, build.rotation, target, build.config()));
        return true;
    }

    /** 供基础工厂（1 层）在 created() 里取回被替换的旧建筑状态（只读，不移除）。 */
    static Snapshot pendingSnapshot(int pos){
        return pending.get(pos);
    }

    /** 堆叠体在 created() 里取走并清掉该格的旧建筑状态。 */
    static Snapshot takeSnapshot(int pos){
        return pending.remove(pos);
    }

    /** 迁移完成后清掉该格的旧建筑状态。 */
    static void clearPending(int pos){
        pending.remove(pos);
    }

    /** 采集旧建筑的库存与各层配方状态；旧建筑为 null 时返回 null。 */
    static Snapshot snapshotOf(Building old){
        if(old == null) return null;
        Snapshot snap = new Snapshot();
        if(old.items != null){
            old.items.each((item, amount) -> {
                if(amount > 0) snap.items.add(new ItemStack(item, amount));
            });
        }
        if(old.liquids != null){
            old.liquids.each((liquid, amount) -> {
                if(amount > 0) snap.liquids.add(new LiquidStack(liquid, amount));
            });
        }
        if(old instanceof StackedBuild stacked){
            for(LayerState src : stacked.layers) snap.layers.add(copyLayer(src));
        }else if(old instanceof MultiRecipeFactoryBuild base){
            LayerState copy = new LayerState();
            copy.recipeIndex = base.recipeIndex;
            copy.selectedIndex = base.selectedIndex;
            copy.auto = base.auto;
            copy.progress = base.progress;
            copy.logicOverride = base.logicOverride;
            snap.layers.add(copy);
        }
        return snap;
    }

    static LayerState copyLayer(LayerState src){
        LayerState copy = new LayerState();
        copy.recipeIndex = src.recipeIndex;
        copy.selectedIndex = src.selectedIndex;
        copy.auto = src.auto;
        copy.progress = src.progress;
        copy.logicOverride = src.logicOverride;
        return copy;
    }

    /** 取旧建筑的第一层配方状态（旧建筑为堆叠体时才有）。 */
    static LayerState stateOf(Building old){
        if(old instanceof StackedBuild stacked && stacked.layers.size > 0) return stacked.layers.first();
        return null;
    }

    /**
     * 清掉再也不会被消费的降层标记：建造计划被取消、格子已经换人等情况下，
     * 标记留在表里就会永久滞留，这里按“计划队列里是否还有对应拆除计划”回收。
     */
    static void pruneDownPending(){
        if(downPending.size == 0) return;
        if(Vars.world == null || Vars.player == null || Vars.player.unit() == null || downPending.size > downPendingLimit){
            downPending.clear();
            return;
        }
        var plans = Vars.player.unit().plans();
        if(plans == null || plans.isEmpty()){
            downPending.clear();
            return;
        }
        IntSet alive = new IntSet();
        for(BuildPlan plan : plans){
            if(!plan.breaking) continue;
            Tile tile = Vars.world.tile(plan.x, plan.y);
            if(tile != null) alive.add(tile.pos());
        }
        IntSeq stale = new IntSeq();
        for(IntMap.Entry<Block> entry : downPending){
            if(!alive.contains(entry.key)) stale.add(entry.key);
        }
        for(int i = 0; i < stale.size; i++) downPending.remove(stale.get(i));
    }

    /**
     * 让一个已建成的工厂降一层（配置面板“降层”按钮）。
     * 复用原版拆除流程：与 {@code InputHandler.breakBlock} 完全一致——只往玩家单位的
     * 计划队列里压一个 breaking 的 BuildPlan，由原版 {@code Unit.updateBuildLogic()}
     * 调 beginBreak 生成 ConstructBuild、逐帧 deconstruct(...) 推进进度，并按
     * {@code rules.deconstructRefundMultiplier} 把那一层的材料逐步退回核心。
     * 拆除完成的 BlockBuildEndEvent 里再把该格换成少一层的变体（见静态监听器）。
     */
    public static boolean stackDown(Building build){
        if(build == null || build.tile == null || Vars.player == null || Vars.player.unit() == null) return false;
        if(!Vars.player.isBuilder()) return false;
        MultiRecipeFactory base = baseOf(build.block);
        if(base == null) return false;
        if(layersOf(build.block) - 1 < 1) return false;

        Tile tile = build.tile;
        if(!Build.validBreak(build.team, tile.x, tile.y)) return false;

        // 顺手回收已经不可能被消费的降层标记，避免静态表无限增长。
        pruneDownPending();

        // 记录“本格这次拆除要换成少一层”，方块对不上就说明是别的原因导致的拆除。
        downPending.put(tile.pos(), build.block);
        Vars.player.unit().addBuild(new BuildPlan(tile.x, tile.y));
        return true;
    }

    /** 由被拆掉的旧方块与已采集的旧状态快照生成降层目标；目标非法时返回 null。 */
    private static DowngradePlacement downgradePlacement(Block previous, int rotation, Team team, Snapshot snapshot){
        MultiRecipeFactory base = baseOf(previous);
        if(base == null) return null;
        int targetLayers = layersOf(previous) - 1;
        if(targetLayers < 1) return null;
        Block target = targetLayers <= 1 ? base : variantOf(base, targetLayers);
        if(target == null) return null;
        return new DowngradePlacement(target, team, rotation, snapshot);
    }

    private static Building firstPrev(ConstructBlock.ConstructBuild construct){
        return construct.prevBuild != null && construct.prevBuild.size > 0 ? construct.prevBuild.first() : null;
    }

    /** 把已确认完成的降层同步落成目标变体，并带入旧建筑快照。 */
    private static void applyDowngradePlacement(int pos){
        DowngradePlacement placement = pendingPlacements.remove(pos);
        if(placement == null || Vars.world == null) return;
        Tile at = Vars.world.tile(pos);
        if(at == null || at.build != null) return;
        if(placement.snapshot != null) pending.put(pos, placement.snapshot);
        at.setBlock(placement.target, placement.team, placement.rotation);
    }

    /** 存档写入前落地已经拆完、只差下一帧换块的降层；进行中的拆除保持原样写入存档。 */
    private static void flushPendingPlacementsForSave(){
        if(Vars.world == null || pendingPlacements.size == 0) return;

        IntSeq queued = new IntSeq();
        for(IntMap.Entry<DowngradePlacement> entry : pendingPlacements){
            queued.add(entry.key);
        }
        for(int i = 0; i < queued.size; i++){
            applyDowngradePlacement(queued.get(i));
        }
    }

    private static void registerStackSaveChunk(){
        SaveVersion.addCustomChunk(stackSaveChunk, new SaveFileReader.CustomChunk(){
            @Override
            public void write(DataOutput out) throws IOException{
                writeStackSave(out);
            }

            @Override
            public void read(DataInput in) throws IOException{
                pendingRestore = readStackSave(in);
            }

            @Override
            public boolean shouldWrite(){
                return Vars.world != null;
            }
        });
    }

    private static void writeStackSave(DataOutput out) throws IOException{
        out.writeInt(stackSaveVersion);

        Seq<DowngradeSave> downs = collectDowngradeSaves();
        out.writeInt(downs.size);
        for(DowngradeSave d : downs){
            out.writeInt(d.pos);
            out.writeShort(d.expected.id);
            writeSnapshot(out, d.snapshot);
        }

        Seq<UpgradeSave> ups = collectUpgradeSaves();
        out.writeInt(ups.size);
        for(UpgradeSave u : ups){
            out.writeInt(u.pos);
            writeSnapshot(out, u.snapshot);
        }
    }

    private static Seq<DowngradeSave> collectDowngradeSaves(){
        Seq<DowngradeSave> out = new Seq<>();
        if(Vars.world == null) return out;

        for(IntMap.Entry<Block> entry : downPending){
            int pos = entry.key;
            Block expected = entry.value;
            Tile tile = Vars.world.tile(pos);
            if(expected == null || tile == null) continue;

            // 直接按世界里的方块状态判断是否仍在降层流程中，不依赖玩家单位的建造计划队列：
            // 读档后计划队列可能尚未与单位/世界同步，但降层标记与 ConstructBuild 状态本身是可靠的。
            Snapshot snap;
            if(tile.build instanceof ConstructBlock.ConstructBuild construct
                && construct.previous == expected && construct.current == expected
                && !construct.wasConstructing){
                // 活跃拆除：优先读本次会话里的旧建筑；读档后再次保存时回退到存档快照。
                Building old = firstPrev(construct);
                snap = old != null ? snapshotOf(old) : downSnapshots.get(pos);
            }else if(tile.build != null && tile.build.block == expected){
                // 降层标记已建立、拆除尚未真正开始（例如排队中）。
                snap = snapshotOf(tile.build);
            }else{
                continue;
            }

            if(snap == null) snap = downSnapshots.get(pos);
            if(snap == null) snap = pending.get(pos); // 极少数情况下旧建筑已被替换但状态快照仍在迁移表中
            out.add(new DowngradeSave(pos, expected, snap));
        }
        return out;
    }

    private static Seq<UpgradeSave> collectUpgradeSaves(){
        Seq<UpgradeSave> out = new Seq<>();
        IntMap<Snapshot> ups = new IntMap<>();
        if(Vars.world == null) return out;

        // 升层施工直接扫描世界中的 ConstructBuild：不依赖玩家单位的计划队列，
        // 任一进行中的堆叠 MRF 升层都能把旧建筑快照写入存档。
        for(Building b : Groups.build){
            if(!(b instanceof ConstructBlock.ConstructBuild construct)) continue;
            Tile tile = construct.tile;
            if(tile == null || tile.build != construct) continue;
            if(!(construct.current instanceof StackedMultiRecipeFactory)) continue;
            if(construct.previous == construct.current) continue;

            Building old = firstPrev(construct);
            Snapshot snap = old != null ? snapshotOf(old) : restoredUpgradeSnapshots.get(tile.pos());
            if(snap != null) ups.put(tile.pos(), snap);
        }

        // 兜底保留已从自定义存档块恢复、但当前帧还未被扫描到的升层快照。
        for(IntMap.Entry<Snapshot> entry : restoredUpgradeSnapshots){
            if(ups.containsKey(entry.key) || entry.value == null) continue;
            Tile tile = Vars.world.tile(entry.key);
            if(tile == null || !(tile.build instanceof ConstructBlock.ConstructBuild construct)) continue;
            if(!(construct.current instanceof StackedMultiRecipeFactory)) continue;
            if(construct.previous == construct.current) continue;
            ups.put(entry.key, entry.value);
        }

        for(IntMap.Entry<Snapshot> entry : ups){
            out.add(new UpgradeSave(entry.key, entry.value));
        }
        return out;
    }

    private static RestoreData readStackSave(DataInput in) throws IOException{
        RestoreData data = new RestoreData();
        int version = in.readInt();
        if(version < 1 || version > stackSaveVersion){
            throw new IOException("Unsupported MRF stack save chunk version: " + version);
        }

        int downCount = readCount(in, "downgrade", 4096);
        for(int i = 0; i < downCount; i++){
            int pos = in.readInt();
            int blockId = in.readUnsignedShort();
            Snapshot snap = readSnapshot(in);
            Block expected = Vars.content.block(blockId);
            if(expected != null) data.downgrades.add(new DowngradeSave(pos, expected, snap));
        }

        int upCount = readCount(in, "upgrade", 4096);
        for(int i = 0; i < upCount; i++){
            int pos = in.readInt();
            Snapshot snap = readSnapshot(in);
            if(snap != null) data.upgrades.put(pos, snap);
        }
        return data;
    }

    private static int readCount(DataInput in, String label, int max) throws IOException{
        int count = in.readInt();
        if(count < 0 || count > max){
            throw new IOException("Invalid MRF stack save " + label + " count: " + count);
        }
        return count;
    }

    private static void writeSnapshot(DataOutput out, Snapshot snap) throws IOException{
        out.writeBoolean(snap != null);
        if(snap == null) return;

        out.writeInt(snap.items.size);
        for(ItemStack stack : snap.items){
            out.writeShort(stack.item.id);
            out.writeInt(stack.amount);
        }

        out.writeInt(snap.liquids.size);
        for(LiquidStack stack : snap.liquids){
            out.writeShort(stack.liquid.id);
            out.writeFloat(stack.amount);
        }

        out.writeInt(snap.layers.size);
        for(LayerState layer : snap.layers){
            out.writeInt(layer.recipeIndex);
            out.writeInt(layer.selectedIndex);
            out.writeBoolean(layer.auto);
            out.writeFloat(layer.progress);
            out.writeBoolean(layer.logicOverride);
        }
    }

    private static Snapshot readSnapshot(DataInput in) throws IOException{
        if(!in.readBoolean()) return null;
        Snapshot snap = new Snapshot();

        int itemCount = readCount(in, "snapshot item", 256);
        for(int i = 0; i < itemCount; i++){
            int id = in.readUnsignedShort();
            int amount = in.readInt();
            Item item = Vars.content.item(id);
            if(item != null && amount > 0) snap.items.add(new ItemStack(item, amount));
        }

        int liquidCount = readCount(in, "snapshot liquid", 256);
        for(int i = 0; i < liquidCount; i++){
            int id = in.readUnsignedShort();
            float amount = in.readFloat();
            Liquid liquid = Vars.content.liquid(id);
            if(liquid != null && amount > 0f) snap.liquids.add(new LiquidStack(liquid, amount));
        }

        int layerCount = readCount(in, "snapshot layer", 64);
        for(int i = 0; i < layerCount; i++){
            LayerState layer = new LayerState();
            layer.recipeIndex = in.readInt();
            layer.selectedIndex = in.readInt();
            layer.auto = in.readBoolean();
            layer.progress = in.readFloat();
            layer.logicOverride = in.readBoolean();
            snap.layers.add(layer);
        }
        return snap;
    }

    /**
     * 自定义存档块在 WorldLoadEvent 之后才读取；等游戏状态与玩家单位就绪后，
     * 再把降层标记、旧建筑快照与升层快照恢复进运行时表。
     */
    private static void applyPendingRestore(){
        if(pendingRestore == null || Vars.state == null || !Vars.state.isGame()
            || Vars.player == null || Vars.player.unit() == null || Vars.world == null){
            return;
        }
        RestoreData data = pendingRestore;
        pendingRestore = null;

        for(DowngradeSave d : data.downgrades){
            Tile tile = Vars.world.tile(d.pos);
            if(tile == null) continue;

            if(tile.build instanceof ConstructBlock.ConstructBuild construct){
                // 原版读档后 ConstructBuild 保留 previous/current/progress，但 prevBuild 为空。
                if(construct.previous != d.expected || construct.current != d.expected
                    || construct.wasConstructing) continue;
                downPending.put(d.pos, d.expected);
                if(d.snapshot != null) downSnapshots.put(d.pos, d.snapshot);
            }else if(tile.build != null && tile.build.block == d.expected){
                // 计划尚未真正开工：旧建筑仍在，等开始拆除时正常采集快照即可，只需恢复标记与快照兜底。
                downPending.put(d.pos, d.expected);
                if(d.snapshot != null) downSnapshots.put(d.pos, d.snapshot);
            }
        }

        for(IntMap.Entry<Snapshot> entry : data.upgrades){
            Tile tile = Vars.world.tile(entry.key);
            if(tile == null || !(tile.build instanceof ConstructBlock.ConstructBuild construct)) continue;
            if(entry.value == null || !(construct.current instanceof StackedMultiRecipeFactory)) continue;
            if(construct.previous == construct.current) continue;
            restoredUpgradeSnapshots.put(entry.key, entry.value);
        }
    }

    /** 读档前进行中的升层施工完成后，用存档里的旧建筑快照补做完工迁移。 */
    private static void applyRestoredUpgradeSnapshot(MultiRecipeFactoryBuild build, Snapshot snap){
        if(build instanceof StackedBuild stacked){
            stacked.applyRestoredSnapshot(snap);
        }
    }

    private static MultiRecipeFactory baseOf(Block block){
        if(block instanceof StackedMultiRecipeFactory stacked) return stacked.baseFactory;
        if(block instanceof MultiRecipeFactory factory) return factory;
        return null;
    }

    public static int layersOf(Block block){
        if(block instanceof StackedMultiRecipeFactory stacked) return stacked.layerCount;
        return block instanceof MultiRecipeFactory ? 1 : 0;
    }

    /**
     * 生成堆叠变体独立的建造需求表：复制基础需求并追加固定数量的铝。
     * 新数组与其中的 ItemStack 均为独立实例，后续覆盖列表项目不会影响基础工厂。
     */
    public static ItemStack[] stackRequirements(MultiRecipeFactory base){
        ItemStack[] src = base.requirements == null ? ItemStack.empty : base.requirements;
        ItemStack[] out = new ItemStack[src.length + 1];
        for(int i = 0; i < src.length; i++){
            out[i] = src[i].copy();
        }
        out[src.length] = new ItemStack(TriItems.Al, stackAlCost);
        return out;
    }

    private void copyBase(MultiRecipeFactory base){
        size = base.size;
        health = base.health;
        armor = base.armor;
        // 未初始化时基础工厂可能仍是 -1，init() 后会再次按层数修正。
        buildTime = base.buildTime >= 0f ? base.buildTime * layerCount : base.buildTime;
        itemCapacity = base.itemCapacity * layerCount;
        liquidCapacity = base.liquidCapacity * layerCount;
        requirements = stackRequirements(base);
        category = base.category;
        // 不能设为 hidden：原版 validPlace 会拒绝不可放置方块。
        // placeablePlayer 必须为 true：原版 PlacementFragment.unlocked() 会检查该字段，
        // 顶栏的方块名、“?” 按钮都依赖它；建造菜单的隐藏由下面的 isVisible() 负责
        // （除了复制蓝图那一次同步调用，恒为 false）。
        buildVisibility = base.buildVisibility;
        placeablePlayer = true;
        rotate = base.rotate;
        rotateDraw = base.rotateDraw;
        invertFlip = base.invertFlip;
        drawer = base.drawer;
        useStateOverlay = base.useStateOverlay;
        hideVanillaBlockStatus = base.hideVanillaBlockStatus;
        update = base.update;
        hasItems = base.hasItems;
        hasLiquids = base.hasLiquids;
        hasPower = base.hasPower;
        consumesPower = base.consumesPower;
        configurable = true;
        checkItemOutputFullness = base.checkItemOutputFullness;
        checkLiquidOutputFullness = base.checkLiquidOutputFullness;
        verticalStackPanels = base.verticalStackPanels;
        stackable = layerCount < Math.max(2, base.stackLimit);
        // 顶层变体不能再被覆盖替换，否则会绕过堆叠上限。
        replaceable = stackable && base.replaceable;
        registerResearch = false;
        hideDatabase = true;
        databaseTabs.clear();
        recipes.addAll(base.recipes);

        String baseName = base.localizedName == null ? base.name : base.localizedName;
        localizedName = baseName + " ×" + layerCount;
        description = base.description;
        uiIcon = base.uiIcon;
    }

    /**
     * 堆叠变体不进入建造菜单，只在“蓝图相关”的同步调用窗口里临时放行。
     *
     * <p>原版 {@code getUnlockedByCategory} / {@code getByCategory} 都以 {@code isVisible()} 为过滤条件，
     * 恒为 false 就不会把变体插进分类表；{@code PlacementFragment} 的顶栏名称显示只走
     * {@code unlocked()}（不检查该字段），所以隐藏之后仍能正常显示“基础名 ×N”。
     *
     * <p>原版 {@code updatePick} 也要求该值为真，因此中键吸取改由 {@link #middlePick()} 自行处理。
     *
     * <p>蓝图有两处会被 {@code isVisible()} 过滤，必须分别放行，否则复制/分享出去的蓝图会缺块：
     * <ul>
     *   <li>复制端：{@code Schematics.create} 采样世界时按可见性取块 —— 由 {@link #schematicCopy()}
     *       的同步窗口 {@link #schematicCopyAllowed} 覆盖；</li>
     *   <li>读取端：蓝图码导入后，在蓝图列表里点选会走 {@code useSchematic -> Schematics.toPlans(checkHidden=true)}，
     *       第 301 行的 {@code !block.isVisible()} 会把变体整块剔除 —— 由 {@link #inSchematicConversion()} 覆盖。</li>
     * </ul>
     * 两个窗口都不跨越帧，{@code rebuildCategory} 不会在窗口内执行。
     */
    @Override
    public boolean isVisible(){
        return schematicCopyAllowed || inSchematicConversion();
    }

    /**
     * 当前调用栈是否正处于“蓝图 → 放置计划”的转换里。
     *
     * <p>原版 {@code Schematics.toPlans(schem, x, y, true)} 用 {@code !block.isVisible()} 过滤隐藏方块，
     * 而堆叠变体为了不进建造菜单必须恒隐藏，于是“复制蓝图码 → 粘贴 → 列表点选”时整块丢失（空块）。
     * 原版只有 {@code InputHandler.useSchematic} 会调用 {@code toPlans}，因此这里只在
     * {@code useSchematic} / {@code toPlans} 的同步调用栈内临时放行；菜单重建、顶栏、中键拾取
     * 都不在这条栈里，变体仍然不可见。
     *
     * <p>同时匹配 {@code useSchematic} 与 {@code toPlans} 两个锚点：JIT 内联掉其中一帧时另一个仍能命中。
     * 只按类名/方法名匹配，不依赖具体行号。
     */
    private static boolean inSchematicConversion(){
        StackTraceElement[] stack = new Throwable().getStackTrace();
        int limit = Math.min(stack.length, 24);
        for(int i = 0; i < limit; i++){
            StackTraceElement frame = stack[i];
            String cls = frame.getClassName();
            String method = frame.getMethodName();
            if(cls.equals("mindustry.game.Schematics")
                && (method.equals("toPlans") || method.startsWith("lambda$toPlans"))){
                return true;
            }
            if(cls.startsWith("mindustry.input.") && method.equals("useSchematic")){
                return true;
            }
        }
        return false;
    }

    /**
     * 堆叠体不通过 {@link #isVisible()} 暴露在菜单里，但仍然是合法的放置目标：
     * 升级替换会直接把 BuildPlan 换成变体，原版 validPlace 只认 isPlaceable()。
     * 这里跳过 isVisible()，保留原版的封禁与环境判定。
     */
    @Override
    public boolean isPlaceable(){
        if(Vars.state == null) return super.isPlaceable();
        return (!isBanned() || Vars.state.rules.editor) && supportsEnv(Vars.state.rules.env);
    }

    /** 变体没有走研究解锁；中键吸取的 unlocked() 需要跟基础工厂保持一致。 */
    @Override
    public boolean unlockedNowHost(){
        return baseFactory != null ? baseFactory.unlockedNowHost() : super.unlockedNowHost();
    }

    /**
     * 蓝图转放置计划时（{@code Schematics.toPlans}）会用 {@code unlockedNow()} 过滤，
     * 变体是运行时生成的独立内容对象，必须显式跟随基础工厂，否则战役模式下会被整块丢掉。
     */
    @Override
    public boolean unlockedNow(){
        return baseFactory != null ? baseFactory.unlockedNow() : super.unlockedNow();
    }

    /** 同 {@link #unlockedNow()}：蓝图保存/装载等路径读的是 unlocked()。 */
    @Override
    public boolean unlocked(){
        return baseFactory != null ? baseFactory.unlocked() : super.unlocked();
    }

    @Override
    public boolean environmentBuildable(){
        return baseFactory != null ? baseFactory.environmentBuildable() : super.environmentBuildable();
    }

    @Override
    public boolean supportsEnv(int env){
        return baseFactory != null ? baseFactory.supportsEnv(env) : super.supportsEnv(env);
    }

    @Override
    public void init(){
        super.init();
        if(baseFactory != null){
            // 单层建造时间 × 层数；基础工厂尚未初始化时用变体自己算出的单层时间。
            float single = baseFactory.buildTime >= 0f ? baseFactory.buildTime : buildTime;
            buildTime = single * layerCount;
        }
    }

    @Override
    public void load(){
        // 不要用变体名重新加载基础工厂的 drawer：
        // DrawFlame 等会寻找 “变体名-flame” 贴图，找不到就回退成 ohno。
        DrawBlock baseDrawer = baseFactory == null ? null : baseFactory.drawer;
        drawer = new DrawDefault();
        super.load();
        // 基础工厂的 drawer 此时可能已经被包装成相位链；优先取它的最新引用，
        // 否则变体会停留在包装前的旧 DrawMulti 上，状态叠加层对堆叠体失效。
        drawer = baseFactory != null ? baseFactory.drawer : baseDrawer;
        if(baseFactory != null){
            region = baseFactory.region;
            fullIcon = baseFactory.fullIcon;
            uiIcon = baseFactory.uiIcon;

            // 每个堆叠变体使用独立的相位链，不向基础工厂共享链追加层。
            // 摊平基础链并重新挂状态层，使状态色块位于变体链的 OVERLAY 相位
            StackedThrusterLayer thrusters = new StackedThrusterLayer(baseFactory.name);
            thrusters.load(this);
            StackedThrusterUnderLayer underThrusters = new StackedThrusterUnderLayer(baseFactory.name);
            underThrusters.load(this);
            TriDrawChain baseChain = TriDrawChain.of(baseFactory.drawer);
            TriDrawChain variantChain = new TriDrawChain();
            for(DrawBlock baseBlock : baseChain.blocks){
                variantChain.add(baseBlock);
            }
            for(TriDrawLayer layer : baseChain.layers){
                if(layer instanceof RecipeStateLayer) continue;
                variantChain.add(layer);
            }
            variantChain.add(underThrusters);
            variantChain.add(thrusters);
            if(useStateOverlay){
                variantChain.add(new RecipeStateLayer());
            }
            drawer = variantChain;
        }
    }

    /**
     * 不再在 placeBegan 里捕获“旧建筑”：此时 tile.build 已经是被放上来的 ConstructBuild，
     * 捕获它只会把空库存当成旧建筑来迁移。旧建筑由原版 constructFinish 通过
     * {@code overwrote(prevBuild)} 交回来（beginPlace / beginBreak 都会填充 prevBuild）。
     */

    @Override
    public boolean canPlaceOn(Tile tile, Team team, int rotation){
        // 特殊模式“砂石地质”：堆叠被禁用时，变体本身也不再允许被放置（含蓝图粘贴）
        if(MultiRecipeFactory.stackingDisabled) return false;
        if(tile != null && tile.build != null && sameChain(tile.build.block)
            && layersOf(tile.build.block) + 1 == layerCount
            && layerCount <= baseFactory.stackLimitNow()){
            return true;
        }
        return super.canPlaceOn(tile, team, rotation);
    }

    @Override
    public boolean canReplace(Block other){
        if(MultiRecipeFactory.stackingDisabled) return false;
        if(other != null && sameChain(other)){
            // 只允许相邻层互相覆盖：上一层覆盖下一层（向上堆叠），
            // 下一层覆盖上一层（配置面板的降层按钮）。
            // 顶层变体仍可作为新方块覆盖 7 层，但它自己不能再被更高层覆盖。
            int otherLayers = layersOf(other);
            return layerCount == otherLayers + 1 || layerCount == otherLayers - 1;
        }
        return super.canReplace(other);
    }

    private boolean sameChain(Block block){
        if(block == null) return false;
        if(block == baseFactory) return true;
        return block instanceof StackedMultiRecipeFactory stacked && stacked.baseFactory == baseFactory;
    }

    public static class LayerState{
        public int recipeIndex = -1;
        public int selectedIndex = -1;
        public boolean auto = true;
        public float progress;
        /** 该层最近一次被逻辑 {@code control config} 驱动的时刻；< 0 表示从未被逻辑控制。 */
        public float logicControlTime = -1f;
        /** true = 该层处于超控：忽略逻辑对该层的控制（随配置/蓝图/存档保存）。 */
        public boolean logicOverride = false;

        /** 该层当前是否处于逻辑控制下（时间窗内收到过控制，且该层未超控）。 */
        public boolean logicControlled(){
            return !logicOverride && logicControlTime >= 0f
                && Time.time - logicControlTime <= MultiRecipeFactory.MultiRecipeFactoryBuild.logicControlWindow;
        }
    }

    /**
     * 单层提示按钮：显示“第 N 层：被逻辑处理器控制 / 处于超控状态”，点击切换该层超控。
     * 外观与基础工厂一致：样式固定、悬停描述浮于面板之上、宽度按实测文字适配。
     */
    public static class LayerHint{
        public final Table box = new Table();
        public final TextButton button;
        private final Table panel;
        private final LayerState layer;
        private final int layerNo;
        private final Runnable onToggle;
        private final TextButton.TextButtonStyle styleNormal;
        private final TextButton.TextButtonStyle styleOverride;
        private final Tooltip tip;
        private final boolean[] hover = {false};
        private final Runnable[] sync = {null};
        private Cell<?> cell;
        private boolean shown;
        private boolean sizeDirty = true;
        private String lastText;

        public LayerHint(Table panel, LayerState layer, int layerNo, Runnable onToggle){
            this.panel = panel;
            this.layer = layer;
            this.layerNo = layerNo;
            this.onToggle = onToggle;

            TextButton.TextButtonStyle normal = new TextButton.TextButtonStyle(Styles.defaultt);
            normal.up = Tex.buttonDisabled;
            normal.over = Tex.buttonOver;      // 悬停暂时高亮
            normal.down = Tex.buttonDisabled;
            normal.disabled = Tex.buttonDisabled;
            normal.fontColor = Color.valueOf("a020f0");
            normal.disabledFontColor = Color.valueOf("a020f0");
            TextButton.TextButtonStyle over = new TextButton.TextButtonStyle(normal);
            over.fontColor = Color.valueOf("ffa500");
            over.disabledFontColor = Color.valueOf("ffa500");
            styleNormal = normal;
            styleOverride = over;

            button = new TextButton("", normal);
            button.getLabel().setWrap(false);

            tip = new Tooltip(t -> {
                t.background(Styles.black8);
                t.margin(4f);
                t.touchable = Touchable.disabled;
            }){
                {
                    // 已打开时只同步文案与位置，绝不再次 show
                    sync[0] = () -> {
                        refill();
                        setContainerPosition(button, 0f, 0f);
                    };
                    // 该层提示按钮离开场景（面板关闭）时自行收起浮框
                    container.update(() -> {
                        if(!button.hasParent() && container.hasParent()) hide();
                    });
                }

                @Override
                public void show(Element target, float x, float y){
                    refill();
                    super.show(target, x, y);
                }

                @Override
                protected void setContainerPosition(Element target, float x, float y){
                    targetActor = target;
                    // 垂直贴住按钮下边缘；水平以本层面板的中点为锚
                    float yPos = target.localToStageCoordinates(Tmp.v1.set(0f, 0f)).y;
                    container.pack();
                    Tmp.v1.set(panel.getWidth() / 2f, 0f);
                    float centerX = panel.localToStageCoordinates(Tmp.v1).x;
                    container.setPosition(centerX - container.getWidth() / 2f, yPos, Align.left | Align.top);
                    container.setOrigin(0f, target.getHeight());
                }
            };
            tip.allowMobile = true;

            button.addListener(new InputListener(){
                @Override
                public void enter(InputEvent event, float x, float y, int pointer, Element fromActor){
                    if(pointer == -1) hover[0] = true;
                }

                @Override
                public void exit(InputEvent event, float x, float y, int pointer, Element toActor){
                    if(pointer == -1) hover[0] = false;
                }
            });
            button.update(() -> {
                if(!button.hasParent()){
                    if(tip.container.hasParent()) tip.hide();
                    return;
                }
                if(hover[0]){
                    if(!tip.container.hasParent()) tip.show(button, 0f, 0f);
                    else if(sync[0] != null) sync[0].run();
                }else if(tip.container.hasParent()){
                    tip.hide();
                }
            });
            button.addListener(new ClickListener(){
                @Override
                public void clicked(InputEvent event, float x, float y){
                    // 显式限定：ClickListener 自带 int 字段 button，会遮蔽外部同名字段
                    if(!LayerHint.this.button.hasParent()) return;
                    layer.logicOverride = !layer.logicOverride;
                    onToggle.run();
                }
            });
        }

        private String text(){
            String state = layer.logicOverride ? Core.bundle.get("tri.stack.logicOverrideOn") : Core.bundle.get("tri.stack.logicControlled");
            return Core.bundle.format("tri.stack.hintPrefix", Core.bundle.format("tri.stack.layer", layerNo)) + state;
        }

        private String desc(){
            return layer.logicOverride ? Core.bundle.get("tri.stack.logicOverrideDesc") : Core.bundle.get("tri.stack.logicControlledDesc");
        }

        private void refill(){
            Table c = tip.container;
            String d = desc();
            if(c.getChildren().size == 1 && c.getChildren().first() instanceof Label
                && d.contentEquals(((Label)c.getChildren().first()).getText())) return;
            c.clearChildren();
            c.add(d);
            if(c.hasParent()) c.pack();
        }

        /** 同步显隐、文字、样式与按钮宽度；由该层面板的 refresh 调用。 */
        public void refresh(){
            boolean show = layer.logicControlled() || layer.logicOverride;
            if(show != shown){
                shown = show;
                if(!show) hover[0] = false;
                box.clearChildren();
                cell = null;
                if(show){
                    cell = box.add(button).center().padBottom(6f);
                    sizeDirty = true;
                }else if(tip.container.hasParent()){
                    tip.hide();
                }
            }
            String t = text();
            if(!t.equals(lastText) || sizeDirty){
                lastText = t;
                button.setStyle(layer.logicOverride ? styleOverride : styleNormal);
                button.setText(t);
                if(cell != null) cell.width(button.getPrefWidth());
                sizeDirty = false;
            }
        }
    }

    public class StackedBuild extends MultiRecipeFactoryBuild{
        public Seq<LayerState> layers = new Seq<>();
        /** 竖直滚动配置面板；关闭面板时用于把残留的滚动/键盘焦点清掉。 */
        private ScrollPane verticalScrollPane;

        public StackedBuild(){
            super();
            for(int i = 0; i < layerCount; i++) layers.add(new LayerState());
        }

        @Override
        public void onConfigureClosed(){
            if(verticalScrollPane != null){
                if(Core.scene != null) Core.scene.unfocus(verticalScrollPane);
                verticalScrollPane = null;
            }
            super.onConfigureClosed();
        }

        private void ensureLayers(){
            while(layers.size < layerCount) layers.add(new LayerState());
            while(layers.size > layerCount) layers.remove(layers.size - 1);
        }

        @Override
        public void created(){
            super.created();
            ensureLayers();

            Snapshot snap = takeSnapshot(tile.pos());
            if(snap != null){
                migrateFrom(snap);
                for(int i = 0; i < Math.min(layers.size, snap.layers.size); i++){
                    LayerState src = snap.layers.get(i);
                    LayerState dst = layers.get(i);
                    dst.recipeIndex = src.recipeIndex;
                    dst.selectedIndex = src.selectedIndex;
                    dst.auto = src.auto;
                    dst.progress = src.progress;
                    dst.logicOverride = src.logicOverride;
                }
            }
            clampStorage();
            // 只有“换块”（带着旧建筑状态）才需要重新登记网络；
            // 读档时每个建筑都会跑 created()，那里由原版自行建图，不做多余的重建。
            if(snap != null) Core.app.post(this::refreshNetworks);
        }

        /**
         * 读档前进行中的升层施工完成后，用存档里的旧建筑快照补做迁移。
         * 正常升层时旧建筑由 {@code constructFinish} 的 overwrote(prev) 传入；
         * 但原版不保存 ConstructBlock.prevBuild，因此跨存档这条路径需要单独补。
         */
        void applyRestoredSnapshot(Snapshot snap){
            if(snap == null) return;
            migrateFrom(snap);
            ensureLayers();
            for(int i = 0; i < Math.min(layers.size, snap.layers.size); i++){
                LayerState src = snap.layers.get(i);
                LayerState dst = layers.get(i);
                dst.recipeIndex = src.recipeIndex;
                dst.selectedIndex = src.selectedIndex;
                dst.auto = src.auto;
                dst.progress = src.progress;
                dst.logicOverride = src.logicOverride;
            }
            clampStorage();
            Core.app.post(this::refreshNetworks);
        }

        /**
         * 原版 constructFinish 会带着 ConstructBlock.prevBuild 调用本方法，
         * 这是“放置覆盖 / 配置面板堆叠”时拿到真正旧建筑的地方。
         * 库存在 super 里迁移，这里补齐每一层的配方状态。
         */
        @Override
        public void overwrote(Seq<Building> previous){
            Building old = previousFactory(previous);
            super.overwrote(previous);
            ensureLayers();
            if(old instanceof StackedBuild stacked){
                for(int i = 0; i < Math.min(layers.size, stacked.layers.size); i++){
                    LayerState src = stacked.layers.get(i);
                    LayerState dst = layers.get(i);
                    dst.recipeIndex = src.recipeIndex;
                    dst.selectedIndex = src.selectedIndex;
                    dst.auto = src.auto;
                    dst.progress = src.progress;
                    dst.logicOverride = src.logicOverride;
                }
            }else if(old instanceof MultiRecipeFactoryBuild base){
                LayerState dst = layers.first();
                dst.recipeIndex = base.recipeIndex;
                dst.selectedIndex = base.selectedIndex;
                dst.auto = base.auto;
                dst.progress = base.progress;
                dst.logicOverride = base.logicOverride;
            }
            clampStorage();
        }

        @Override
        public void onProximityUpdate(){
            super.onProximityUpdate();
            // 邻近方块变化后重新登记电网；这里只做 add/update，不能再调 updateProximity（会递归）
            syncPowerGraph(false);
        }

        /** 所有层当前实际运行配方的电力需求总和。 */
        public float totalPowerUse(){
            ensureLayers();
            float total = 0f;
            for(LayerState layer : layers){
                // 自动模式只统计已实际选中的配方；手动模式的目标配方本身就是
                // 即将执行的配方，可在首次 updateTile 前提供正确需求。
                int index = layer.auto ? layer.recipeIndex : layer.selectedIndex;
                if(index < 0 || index >= recipes.size) continue;
                Recipe recipe = recipes.get(index);
                // 空输入/输出满/低温停机的层不参与耗电：它们本来就不会生产，
                // 若仍按配方满额请求电力，会把整栋的 power.status 拉低，
                // 反过来让其他“可生产”的层因欠压而停摆。
                if(layerRunnable(recipe)){
                    total += recipe.powerUse;
                }
            }
            return total;
        }

        /** 任意一层处于欠压即停状态。 */
        public boolean hasUndervoltageLayer(){
            if(power == null || power.status >= 1f) return false;
            for(LayerState layer : layers){
                int index = layer.auto ? layer.recipeIndex : layer.selectedIndex;
                if(index >= 0 && index < recipes.size){
                    Recipe recipe = recipes.get(index);
                    // 同样排除本来就不会生产的层：没有输入/输出已满时不该触发全栋跳闸。
                    if(layerRunnable(recipe) && recipe.powerUse > 0 && recipe.stopUndervoltage) return true;
                }
            }
            return false;
        }

        private boolean lockUpdatedThisTick;

        @Override
        protected void updateUndervoltageLock(){
            // 基类会在每层 super.updateTile() 里各调一次；这里保证一帧只结算一次，
            // 否则锁计时会按层数成倍衰减，跳闸持续时间被缩短。
            if(lockUpdatedThisTick) return;
            lockUpdatedThisTick = true;

            if(hasUndervoltageLayer()){
                undervoltageLock = UNDERVOLTAGE_LOCK_TIME;
            }else if(undervoltageLock > 0f){
                undervoltageLock = Math.max(0f, undervoltageLock - Time.delta);
            }
        }

        @Override
        public void updateTile(){
            ensureLayers();
            // 本帧的真实热量先算一次：逐层门槛要用它判断低温跳闸，
            // 不能等每层 super.updateTile() 里再算（第一层会读到上一帧的旧值）。
            // 欠压锁的 hasUndervoltageLayer() 也会用 layerRunnable() 排除低温停机的层，
            // 所以热量必须先于锁计时更新。
            rawHeat = calculateHeat(sideHeat);
            // 欠压跳闸计时必须先更新：某一层被门槛拦住、不再走 super.updateTile() 时，
            // 锁计时不能因此冻结，否则电力恢复后仍会永久卡在锁上。
            lockUpdatedThisTick = false;
            updateUndervoltageLock();

            boolean anyLayerUpdated = false;
            // warmup 是整栋共享字段：多层的 super.updateTile() 会依次改写它。
            // 先记住本帧起点，最后按“所有生产层里最高的目标值”统一推进一次，
            // 避免低效层把高效层刚抬起来的预热值又压下去。
            float frameWarmupStart = vanillaWarmup();
            float maxWarmupTarget = 0f;
            for(LayerState layer : layers){
                recipeIndex = layer.recipeIndex;
                selectedIndex = layer.selectedIndex;
                auto = layer.auto;
                progress = layer.progress;

                // 手动模式下 selectedIndex 才是本层目标配方；recipeIndex 可能还是切换前那一帧的旧值。
                // 门槛、效率和液体都必须按目标配方算，否则旧配方不可产时会把新配方一起挡在 super.updateTile() 之外。
                Recipe activeRecipe = layerRecipe(layer);

                // 逐层门槛：引擎每帧只算一次整栋的 efficiency(shouldConsume)，
                // 没法表达“这一层停了、那一层还在产”。这里按本层自己的配方判定：
                // 缺输入 / 低温跳闸 / 欠压 / 输出满 时不推进、不消耗，其他层继续。
                if(activeRecipe != null && !canProduceLayer(activeRecipe)){
                    if(auto){
                        // 输出满/缺输入不该把这一层锁在死配方上：先换一条还能产的；
                        // 换不到时保留原配方，等条件恢复（与单层自动模式同一套重选逻辑）
                        if(reselectRecipe()) progress = 0f;
                    }
                    // 仍然把已有产出往外倒，腾出空间后本层会自动恢复
                    dumpOutputs();

                    layer.recipeIndex = recipeIndex;
                    layer.selectedIndex = selectedIndex;
                    layer.auto = auto;
                    layer.progress = progress;
                    continue;
                }

                // 引擎的 efficiency 是按“最后一层配方”算的整栋值，不能拿来驱动所有层：
                // 最后一层缺输入/满输出时它会是 0，导致上面这些明明可产的行也一起停。
                // 这里按本层配方算一次效率，临时写进共享字段，让原版 updateTile 按本层速度推进。
                float layerEff = layerEfficiency(activeRecipe);
                consumeLayerLiquids(activeRecipe, layerEff);

                float savedEfficiency = efficiency;
                // warmup 是父类共享字段，每一层的 super.updateTile() 都会改它。
                // 空闲层（layerEff=0）会把正在生产层刚抬起来的 warmup 又压回去，
                // 导致“某一层在产、另一层空闲”时 DrawFlame 始终不亮。
                // 空闲层结束后恢复它进入前的值，整帧的 warmup 只由真正生产的层推进。
                float savedVanillaWarmup = vanillaWarmup();
                float savedTotalProgress = totalProgress;
                efficiency = layerEff;
                super.updateTile();
                float layerWarmupTarget = layerEff > 0f ? warmupTarget() : 0f;
                efficiency = savedEfficiency;
                if(layerEff > 0f){
                    anyLayerUpdated = true;
                    maxWarmupTarget = Math.max(maxWarmupTarget, layerWarmupTarget);
                }else{
                    // 空闲层不参与共享 warmup/totalProgress，避免把正在生产层的视觉效果和统计压回去。
                    setVanillaWarmup(savedVanillaWarmup);
                    totalProgress = savedTotalProgress;
                }

                layer.recipeIndex = recipeIndex;
                layer.selectedIndex = selectedIndex;
                layer.auto = auto;
                layer.progress = progress;
            }

            // 所有层都停时补一次衰减；有生产层时用本帧起点的 warmup 向最高目标统一推进一次，
            // 这样低效层不会把高效层抬起的预热值压回去，DrawFlame 能如实反映整栋仍在生产。
            if(anyLayerUpdated){
                float speed = block instanceof GenericCrafter crafter ? crafter.warmupSpeed : 0.019f;
                setVanillaWarmup(Mathf.approachDelta(frameWarmupStart, maxWarmupTarget, speed));
            }else{
                fadeVanillaWarmup();
            }
        }

        /**
         * 单层在不考虑电力时是否具备运行条件：配方有效、输入在、热量门槛过、输出放得下。
         * 与 {@link #canProduceLayer(Recipe)} 共用，避免“能不能产”和“该不该请求电”两套口径漂移。
         */
        private boolean layerRunnable(Recipe recipe){
            if(recipe == null) return false;
            if(MultiRecipeFactory.isLocked(recipe)) return false;
            if(!recipe.inputsPresent(this)) return false;

            if(recipe.heatEnabled && recipe.heatRequirement > 0 && recipe.stopLowTemperature
                && rawHeat < recipe.heatRequirement){
                return false;
            }

            return canOutputForRecipe(recipe);
        }

        /**
         * 单层是否允许生产：输入、热量/电力门槛与输出空间都满足才返回 true。
         * 口径与 {@link MultiRecipeFactoryBuild#validRecipe()} 一致，只是把“当前配方”换成指定配方、
         * 热量用真实热量 rawHeat 判定（stopLowTemperature=false 的低速工作由 heat 抬升另行处理）。
         */
        protected boolean canProduceLayer(Recipe recipe){
            if(!layerRunnable(recipe)) return false;

            if(recipe.powerUse > 0 && (power == null || power.status <= 0 || (recipe.stopUndervoltage && power.status < 1f))){
                return false;
            }

            return true;
        }

        /**
         * 堆叠体的当前配方是否可产：逐层口径允许“液体还有存量”时低速工作，
         * 不能沿用基类按整周期液体用量判定的 inputsAvailable，否则会被打回自动重选。
         */
        @Override
        public boolean validRecipe(){
            if(undervoltageLock > 0f) return false;
            Recipe recipe = getRecipe();
            return recipe != null && canProduceLayer(recipe);
        }

        @Override
        public void updateEfficiencyMultiplier(){
            // 热量曲线在逐层 layerEfficiency() 里按各自配方应用；
            // 全局 efficiency 只用于电力请求/统计，不能再按最后一层配方缩放一次。
        }

        @Override
        protected float stackedInputEfficiency(){
            ensureLayers();
            float max = 0f;
            for(LayerState layer : layers){
                Recipe recipe = layerRecipe(layer);
                // 用 layerRunnable 而不是 canProduceLayer：电力不足时也要让整栋保持
                // 非零输入效率，这样 shouldConsumePower 才不会把电力需求抹掉。
                if(recipe == null || !layerRunnable(recipe)) continue;
                max = Math.max(max, inputEfficiency(recipe));
            }
            return max;
        }

        @Override
        protected boolean handlesOwnLiquidInput(){
            return true;
        }

        /** 按本层配方与效率扣除本帧液体输入（ConsumeRecipe.update 对堆叠体不再做事）。 */
        private void consumeLayerLiquids(Recipe recipe, float efficiency){
            if(recipe == null || efficiency <= 0f || recipe.inputLiquid.isEmpty() || liquids == null) return;
            float delta = delta();
            if(delta <= 0f) return;

            for(int i = 0; i < recipe.inputLiquid.size; i++){
                LiquidStack stack = recipe.inputLiquid.get(i);
                liquids.remove(stack.liquid, stack.amount * delta * efficiency);
            }
        }

        /**
         * 引擎每帧只问一次“整栋要不要消耗”。堆叠体有多条独立生产线程，
         * 只要还有任意一层可生产就返回 true，否则某一层输出满会把其他层一起停掉。
         * （逐层的“可不可以产”由 {@link #canProduceLayer(Recipe)} 在 updateTile 里落实。）
         */
        @Override
        public boolean shouldConsume(){
            if(!enabled) return false;
            ensureLayers();
            for(LayerState layer : layers){
                // 只问“这一层有没有料/有没有输出空间”，电力门槛交给逐层 canProduceLayer：
                // 若这里也按 power.status 判定，欠压时整栋 shouldConsume=false，
                // 引擎会把电力需求一起抹掉，电网永远恢复不了。
                if(layerRunnable(layerRecipe(layer))) return true;
            }
            return false;
        }

        /** 该层当前所选配方（自动模式取实际运行配方，手动模式取选定配方）。 */
        private Recipe layerRecipe(LayerState layer){
            int index = layer.auto ? layer.recipeIndex : layer.selectedIndex;
            return index >= 0 && index < recipes.size ? recipes.get(index) : null;
        }

        /**
         * 每层当前配方的输出满状态（true = 这一层因输出放不下而停）。
         * 供之后在配置面板按层标注“输出满”，索引与 {@link #layers} 对齐。
         */
        public boolean[] layerOutputFullStates(){
            ensureLayers();
            boolean[] states = new boolean[layers.size];
            for(int i = 0; i < layers.size; i++){
                Recipe recipe = layerRecipe(layers.get(i));
                states[i] = recipe != null && !canOutputForRecipe(recipe);
            }
            return states;
        }

        @Override
        public int getMaximumAccepted(Item item){
            return itemCapacity;
        }

        @Override
        public boolean acceptItem(Building source, Item item){
            return items != null && items.get(item) < itemCapacity && super.acceptItem(source, item);
        }

        @Override
        public boolean acceptLiquid(Building source, Liquid liquid){
            // 多液体输入时按目标液体自身容量判断；原版 LiquidModule 的
            // liquidCapacity 也是“每种液体”的上限。若这里用 liquidTotal()
            // 先卡总容量，一种液体占满后另一种即使自身为空也无法输入。
            return liquids != null && super.acceptLiquid(source, liquid);
        }

        private float liquidTotal(){
            if(liquids == null) return 0f;
            float total = 0f;
            for(Liquid liquid : Vars.content.liquids()){
                total += liquids.get(liquid);
            }
            return total;
        }

        /** 缩容/替换时销毁超出容量的部分；物品按每种独立计算。 */
        public void clampStorage(){
            // 快速路径：没有超容量时不做任何集合分配。
            if(items != null && items.total() > itemCapacity){
                for(Item item : Vars.content.items()){
                    int amount = items.get(item);
                    if(amount > itemCapacity){
                        items.remove(item, amount - itemCapacity);
                    }
                }
            }

            if(liquids == null) return;
            float total = liquidTotal();
            if(total <= liquidCapacity + 0.0001f) return;

            float excess = total - liquidCapacity;
            for(Liquid liquid : Vars.content.liquids()){
                if(excess <= 0.0001f) break;
                float amount = liquids.get(liquid);
                if(amount <= 0f) continue;

                float remove = Math.min(amount, excess);
                liquids.remove(liquid, remove);
                excess -= remove;
            }
        }

        /** 堆叠载荷：基座 5 个字段 + 每层 2 个 int（层标志 + 选择索引）。 */
        @Override
        public int[] configPayload(){
            ensureLayers();
            int count = layers.size;
            int[] modes = new int[count];
            int[] selections = new int[count];
            for(int i = 0; i < count; i++){
                LayerState layer = layers.get(i);
                modes[i] = (layer.auto ? MrfConfig.layerAuto : 0)
                    | (layer.logicOverride ? MrfConfig.layerOverride : 0);
                selections[i] = layer.selectedIndex;
            }
            LayerState first = layers.isEmpty() ? null : layers.first();
            return MrfConfig.encode(
                first == null ? -1 : first.selectedIndex,
                first == null || first.auto,
                logicOverride,
                liquidMirror,
                modes,
                selections);
        }

        /** 解码单层：兼容旧值（< logicOverrideBase）、新值（带该层超控位）。 */
        private void decodeLayer(LayerState layer, int raw){
            if(raw >= logicOverrideBase){
                layer.logicOverride = true;
                int value = raw - logicOverrideBase;
                setSelection(layer, value == 0 ? -1 : value - 1);
            }else{
                layer.logicOverride = false;
                setSelection(layer, raw);
            }
        }

        @Override
        public void configured(Unit unit, Object value){
            if(value instanceof int[] payload){
                applyPayload(payload);
                return;
            }
            applyLegacyConfig(unit, value);
        }

        /** 新载荷：整机超控 + 镜像位 + 每层选择/超控；层数不足的层回到自动。 */
        @Override
        protected void applyPayload(int[] payload){
            if(!MrfConfig.valid(payload)) return;
            ensureLayers();
            logicOverride = MrfConfig.override(payload);
            liquidMirror = MrfConfig.mirror(payload);
            if(MrfConfig.stacked(payload)){
                int count = Math.min(MrfConfig.layerCount(payload), layers.size);
                for(int i = 0; i < count; i++){
                    LayerState layer = layers.get(i);
                    layer.logicOverride = MrfConfig.layerOverride(payload, i);
                    setConfigSelection(layer, MrfConfig.layerRecipe(payload, i));
                }
                for(int i = count; i < layers.size; i++){
                    setConfigSelection(layers.get(i), -1);
                }
            }else{
                // 基座载荷贴到堆叠体：第一层承接，其余层回到自动
                setConfigSelection(layers.first(), MrfConfig.recipe(payload));
                for(int i = 1; i < layers.size; i++){
                    setConfigSelection(layers.get(i), -1);
                }
            }
            if(!layers.isEmpty()){
                auto = layers.first().auto;
                selectedIndex = layers.first().selectedIndex;
            }
        }

        /**
         * 旧格式兼容的唯一入口（只在 value 不是 int[] 时进入）：
         * String 是旧蓝图 {@code "a,b#1#f<mask>"}，Integer 是基座整数编码。
         */
        @Override
        protected void applyLegacyConfig(Unit unit, Object value){
            if(value instanceof String text){
                boolean override = false;
                int mirror = 0;
                int hash = text.indexOf('#');
                if(hash >= 0){
                    // 尾部可带多个标记：旧格式 "#1" 表示全局超控，"#f<mask>" 表示液体输出镜像
                    for(String token : text.substring(hash + 1).split("#")){
                        String tag = token.trim();
                        if(tag.equals("1")){
                            override = true;
                        }else if(tag.startsWith("f")){
                            try{
                                mirror |= Integer.parseInt(tag.substring(1).trim());
                            }catch(NumberFormatException ignored){
                            }
                        }
                    }
                    text = text.substring(0, hash);
                }
                logicOverride = override;
                liquidMirror = mirror & 3;
                String[] parts = text.isEmpty() ? new String[0] : text.split(",");
                ensureLayers();
                for(int i = 0; i < parts.length && i < layers.size; i++){
                    try{
                        decodeLayer(layers.get(i), Integer.parseInt(parts[i].trim()));
                    }catch(NumberFormatException ignored){
                        setSelection(layers.get(i), -1);
                    }
                }
            }else if(value instanceof Integer integer){
                // 基础工厂格式（含超控偏移）：粘贴到变体时按同一编码解码到第一层，
                // 其中偏移位表示“整机超控”（与基础工厂语义一致）
                int raw = integer;
                if(raw >= logicOverrideBase){
                    logicOverride = true;
                    int v = raw - logicOverrideBase;
                    setSelection(layers.first(), v == 0 ? -1 : v - 1);
                }else{
                    logicOverride = false;
                    setSelection(layers.first(), raw);
                }
            }else{
                super.applyLegacyConfig(unit, value);
            }
        }

        private void setSelection(LayerState layer, int value){
            if(value < 0 || value >= recipes.size){
                layer.auto = true;
                layer.selectedIndex = -1;
            }else{
                layer.auto = false;
                layer.selectedIndex = value;
                // 配置/蓝图直接指定配方时同步生效配方，避免第一帧仍按旧 recipeIndex 算门槛、效率和热量。
                layer.recipeIndex = value;
            }
        }

        /** 配置载荷改选择时丢弃旧配方进度；读档路径仍用 setSelection，随后会恢复存档进度。 */
        private void setConfigSelection(LayerState layer, int value){
            boolean selectAuto = value < 0 || value >= recipes.size;
            int selected = selectAuto ? -1 : value;
            if(layer.auto != selectAuto || layer.selectedIndex != selected){
                layer.progress = 0f;
            }
            setSelection(layer, value);
        }

        /** 存档版本：5 起基座字段 + 完整 int[] 载荷（层表在内），再逐层写生产进度。 */
        @Override
        public byte version(){
            return 5;
        }

        @Override
        public void write(Writes write){
            ensureLayers();
            super.write(write);   // 通用字段 + 覆写后的完整载荷（含每层选择与超控）
            for(LayerState layer : layers){
                write.f(layer.progress);
            }
        }

        @Override
        public void read(Reads read, byte revision){
            if(revision >= 5){
                super.read(read, revision);   // 通用字段 + 载荷（applyPayload 会重建层状态）
                int count = layers.size;
                for(int i = 0; i < count; i++){
                    layers.get(i).progress = read.f();
                }
                ensureLayers();
            }else{
                // 旧存档（版本 <= 4）沿用原字节布局，保证老存档能继续读
                readLegacyBase(read, revision);
                if(revision >= 4) liquidMirror = read.b() & 3;
                if(revision >= 2){
                    int count = Math.max(1, read.i());
                    layers.clear();
                    for(int i = 0; i < count; i++){
                        LayerState layer = new LayerState();
                        int value = read.i();
                        layer.progress = read.f();
                        // 版本 2 的条目没有该层超控位，保持默认 false
                        if(revision >= 3) layer.logicOverride = read.bool();
                        decodeLayer(layer, value);
                        layers.add(layer);
                    }
                }else{
                    layers.clear();
                    LayerState layer = new LayerState();
                    layer.auto = auto;
                    layer.selectedIndex = selectedIndex;
                    layer.progress = progress;
                    layers.add(layer);
                }
                ensureLayers();
            }
            // 读档发生在 created() 之后；created() 里的 clampStorage 看不到
            // 存档中恢复的液体。若旧容量下的存档液体总量超过当前容量，
            // 不在这里收缩会让 acceptLiquid 的 liquidTotal() < capacity 永远为 false。
            clampStorage();
        }

        // ---- 每层逻辑控制 / 超控 ----

        /** 任一层处于逻辑控制中（“全部超控”按钮据此决定是否占位显示）。 */
        public boolean anyLayerControlled(){
            for(LayerState layer : layers) if(layer.logicControlled()) return true;
            return false;
        }

        /** 任一层处于超控状态。 */
        public boolean anyLayerOverridden(){
            for(LayerState layer : layers) if(layer.logicOverride) return true;
            return false;
        }

        /** 是否所有层都已超控（“全部超控”按钮据此决定这一下是全部开启还是全部取消）。 */
        public boolean allLayersOverridden(){
            if(layers.isEmpty()) return false;
            for(LayerState layer : layers) if(!layer.logicOverride) return false;
            return true;
        }

        /** 一键切换所有层：当前全为超控则全部取消，否则全部开启。 */
        public void toggleAllLayerOverride(){
            boolean all = allLayersOverridden();
            for(LayerState layer : layers) layer.logicOverride = !all;
        }

        /** "全部超控"按钮的悬停描述：已全部超控时说明超控含义，否则说明按下会发生什么。 */
        @Override
        protected String logicHintDesc(){
            return Core.bundle.get(allLayersOverridden() || logicOverride
                ? "tri.stack.logicOverrideAllDesc"
                : "tri.stack.logicOverrideAllEnable");
        }

        /**
         * 逻辑 {@code control config} 入口。
         * 数值编码：整数部分 = 层号（1 基），小数部分 = 配方号（按位拼成整数，1 基）。
         * 例：{@code 3.1} = 第 3 层锁定 1 号配方；{@code 3.0} = 第 3 层切回自动匹配配方。
         * 注意：逻辑里写整数 {@code 3} 与 {@code 3.0} 是同一个 double，无法区分，因此也按“该层切自动”处理。
         */
        @Override
        public void control(LAccess access, double p1, double p2, double p3, double p4){
            if(logicOverride) return;   // 整机（全部层）超控：忽略一切逻辑控制
            if(access == LAccess.config){
                // 只有成功应用了分层控制才立刻重刷面板，无效指令不打扰界面
                if(applyLayerConfig(p1)){
                    Runnable refresh = this.panelRefresh;
                    if(refresh != null) refresh.run();
                }
                return;
            }
            super.control(access, p1, p2, p3, p4);
        }

        /** 解析并应用一次分层控制；返回是否真的应用了（层号非法等无效指令返回 false）。 */
        private boolean applyLayerConfig(double p1){
            // Double.toString 给出人类书写的最短表示（3.1 -> "3.1"），比浮点取余更稳
            String text = Double.toString(p1);
            int dot = text.indexOf('.');
            if(dot < 0) return false;   // 理论上不会出现，Double.toString 总会带小数位
            int layerNo;
            int recipeNo;
            try{
                layerNo = Integer.parseInt(text.substring(0, dot).trim());
                // 小数部分按位拼成整数：3.1 -> 1，3.12 -> 12，3.0 -> 0
                recipeNo = Integer.parseInt(text.substring(dot + 1).trim());
            }catch(NumberFormatException ignored){
                return false;
            }
            if(layerNo <= 0 || layerNo > layers.size) return false;
            applyLayerSelection(layers.get(layerNo - 1), recipeNo);
            return true;
        }

        /** 对单层应用逻辑选择：配方号 1 基，<=0 切自动；该层已超控则忽略。 */
        private void applyLayerSelection(LayerState layer, int recipeNo){
            if(layer.logicOverride) return;
            layer.logicControlTime = Time.time;
            if(recipeNo <= 0){
                if(!layer.auto || layer.selectedIndex != -1) layer.progress = 0f;
                layer.auto = true;
                layer.selectedIndex = -1;
                return;
            }
            int idx = recipeNo - 1;
            if(idx >= 0 && idx < recipes.size && !MultiRecipeFactory.isLocked(recipes.get(idx))){
                if(layer.auto || layer.selectedIndex != idx) layer.progress = 0f;
                layer.auto = false;
                layer.selectedIndex = idx;
                // 同步已解析的配方号：电力需求统计在下次 updateTile 前就用新配方
                layer.recipeIndex = idx;
            }
        }

        @Override
        public void buildConfiguration(Table table){
            table.clearChildren();

            // 所有受“逻辑控制”影响的顶部按钮（堆叠/降层）：逻辑接管时统一置灰
            Seq<Button> logicButtons = new Seq<>();
            Seq<Boolp> baseDisabled = new Seq<>();
            // 逻辑控制提示：包在一个不可点击的按钮里，紫色文字突出显示；
            // 背景贴图沿用“置灰按钮”的 Tex.buttonDisabled，外观与被禁用的按钮一致
            TextButton.TextButtonStyle hintStyle = new TextButton.TextButtonStyle(Styles.defaultt);
            hintStyle.up = Tex.buttonDisabled;
            hintStyle.over = Tex.buttonOver;          // 悬停暂时高亮，与配方选择按钮的 over 一致
            hintStyle.down = Tex.buttonDisabled;
            hintStyle.disabled = Tex.buttonDisabled;
            hintStyle.fontColor = Color.valueOf("a020f0");
            hintStyle.disabledFontColor = Color.valueOf("a020f0");
            TextButton logicHint = new TextButton("", hintStyle);
            // 超控状态专用样式：文字改为橙色 #ffa500（其余贴图与紫色态一致）
            TextButton.TextButtonStyle hintStyleOverride = new TextButton.TextButtonStyle(hintStyle);
            hintStyleOverride.fontColor = Color.valueOf("ffa500");
            hintStyleOverride.disabledFontColor = Color.valueOf("ffa500");
            // 提示行容器：只在受控或超控时挂上按钮；移除后容器为空，行高为 0，不会留下空行
            Table hintBox = new Table();
            // 悬停描述：浮于控制面板之上的 tooltip（不参与面板布局，显示/隐藏不会改变面板尺寸）
            // 样式对齐设置界面的条目描述：Styles.black8 黑底 + 4 边距；位置贴在提示按钮左下角的下方
            final Runnable[] tipSync = {null};
            Tooltip hintTooltip = new Tooltip(t -> {
                t.background(Styles.black8);
                t.margin(4f);
                t.touchable = Touchable.disabled;
            }){
                {
                    // 已打开时只同步文案与位置，绝不再次 show（避免重复打开或被重新排布导致收起）
                    tipSync[0] = () -> {
                        refillHintTooltip(this);
                        setContainerPosition(logicHint, 0f, 0f);
                    };
                    // 面板关闭、按钮离开场景后浮框若还挂着就自行收起，避免残留在屏幕上
                    container.update(() -> {
                        if(!logicHint.hasParent() && container.hasParent()) hide();
                    });
                }

                @Override
                public void show(Element target, float x, float y){
                    // 每次显示前重填文案，保证与当前“受控 / 超控”状态一致
                    refillHintTooltip(this);
                    super.show(target, x, y);
                }

                @Override
                protected void setContainerPosition(Element target, float x, float y){
                    targetActor = target;
                    // 垂直位置：贴住提示按钮的下边缘
                    float yPos = target.localToStageCoordinates(Tmp.v1.set(0f, 0f)).y;
                    container.pack();
                    // 水平位置：以配置面板的水平中点为锚（按钮本身也是居中的）
                    Tmp.v1.set(table.getWidth() / 2f, 0f);
                    float centerX = table.localToStageCoordinates(Tmp.v1).x;
                    container.setPosition(centerX - container.getWidth() / 2f, yPos, Align.left | Align.top);
                    container.setOrigin(0f, target.getHeight());
                }
            };
            hintTooltip.allowMobile = true;
            logicHint.getLabel().setWrap(false);
            // 提示按钮所在的单元格（用于按文案实测宽度适配）；按钮显示/隐藏时整格重建，避免残留空单元格
            Cell<?>[] hintCell = {null};
            boolean[] hintShown = {false};
            final boolean[] hintHover = {false};
            String[] lastHintText = {null};
            boolean[] hintSizeDirty = {true};
            // 每层面板的刷新回调集合：全部超控 / 单层超控变化后统一重刷
            Seq<Runnable> layerRefreshes = new Seq<>();
            // 刷新按钮状态前，先按“即将显示的文案”实测宽度并适配单元格，避免用旧宽度排版导致换行
            Runnable applyHintText = () -> {
                // “全部超控”按钮：开启态 = 所有层都已超控（或旧的整机超控位仍为 true）
                boolean on = allLayersOverridden() || logicOverride;
                String text = Core.bundle.get(on ? "tri.stack.logicOverrideAllOn" : "tri.stack.logicOverrideAll");
                if(text.equals(lastHintText[0]) && !hintSizeDirty[0]) return;
                lastHintText[0] = text;
                logicHint.setStyle(on ? hintStyleOverride : hintStyle);
                logicHint.setText(text);
                if(hintCell[0] != null){
                    hintCell[0].width(logicHint.getPrefWidth());
                }
                hintSizeDirty[0] = false;
            };
            Runnable refreshStack = () -> {
                // 只有“全部超控”按钮需要占位：任一层被逻辑控制、任一层已单独超控，或旧的整机超控
                boolean logic = anyLayerControlled();
                boolean show = logic || anyLayerOverridden() || logicOverride;
                // 只在“显示/隐藏”状态真正翻转时重建该行，避免反复 remove 留下的空单元格把按钮挤偏
                if(show != hintShown[0]){
                    hintShown[0] = show;
                    hintBox.clearChildren();
                    hintCell[0] = null;
                    if(show){
                        hintCell[0] = hintBox.add(logicHint).center().padBottom(6f);
                        hintSizeDirty[0] = true;
                    }else{
                        // 逻辑结束、按钮撤下时同时收起悬停描述，避免浮框残留
                        hintHover[0] = false;
                        hintTooltip.hide();
                    }
                }
                // 同步按钮文字/样式（内部按实测宽度适配单元格）
                applyHintText.run();
                for(int b = 0; b < logicButtons.size; b++){
                    logicButtons.get(b).setDisabled(logic || baseDisabled.get(b).get());
                }
                // 各层面板一起刷新（层号文案、指示灯、灰显）
                for(int i = 0; i < layerRefreshes.size; i++){
                    layerRefreshes.get(i).run();
                }
            };

            // 悬停状态自己维护：不挂 Tooltip 监听器（它的 touchDown 会先把浮框摘掉再重开，表现为“收回”）
            logicHint.addListener(new InputListener(){
                @Override
                public void enter(InputEvent event, float x, float y, int pointer, Element fromActor){
                    if(pointer == -1) hintHover[0] = true;
                }

                @Override
                public void exit(InputEvent event, float x, float y, int pointer, Element toActor){
                    if(pointer == -1) hintHover[0] = false;
                }
            });
            // 浮框开关的唯一入口：只要鼠标在按钮上就尝试打开；已经打开时只同步文案/位置，不重复打开
            logicHint.update(() -> {
                if(!logicHint.hasParent()){
                    if(hintTooltip.container.hasParent()) hintTooltip.hide();
                    return;
                }
                if(hintHover[0]){
                    if(!hintTooltip.container.hasParent()){
                        hintTooltip.show(logicHint, 0f, 0f);
                    }else if(tipSync[0] != null){
                        tipSync[0].run();
                    }
                }else if(hintTooltip.container.hasParent()){
                    hintTooltip.hide();
                }
            });
            // 点击“全部超控”：一键切换所有层的超控状态（全部开启 / 全部取消）
            logicHint.addListener(new ClickListener(){
                @Override
                public void clicked(InputEvent event, float x, float y){
                    if(!logicHint.hasParent()) return;
                    // 逐层超控统一生效；旧的整机超控位一并清掉，避免两套状态叠加
                    logicOverride = false;
                    toggleAllLayerOverride();
                    configure(config());
                    applyHintText.run();
                    refreshStack.run();
                    // 若 tooltip 正在显示，就地换成切换后的描述（不重新显示、不影响布局）
                    refillHintTooltip(hintTooltip);
                }
            });

            // “全部超控”按钮：位于堆叠 / 降层按钮组之上，水平居中；无事发生时整行高度为 0
            table.add(hintBox).growX().row();
            // 变体同样允许继续向上堆叠 / 降层（按钮逻辑与基础工厂共用）
            addStackButtons(table, logicButtons, baseDisabled);
            refreshStack.run();
            // 有逻辑控制指令到达时用它立刻重刷面板
            panelRefresh = refreshStack;
            boolean[] lastStackLogic = {anyLayerControlled()};
            boolean[] lastStackShow = {anyLayerControlled() || anyLayerOverridden() || logicOverride};
            table.update(() -> {
                boolean logic = anyLayerControlled();
                boolean show = logic || anyLayerOverridden() || logicOverride;
                if(logic != lastStackLogic[0] || show != lastStackShow[0]){
                    lastStackLogic[0] = logic;
                    lastStackShow[0] = show;
                    refreshStack.run();
                }
            });

            int mode = TriSetting.stackLayout();
            boolean factoryVertical = baseFactory != null ? baseFactory.verticalStackPanels : verticalStackPanels;
            boolean vertical = mode == 1 || (mode == 0 && factoryVertical);
            float panelWidth = 560f;

            Table content = new Table();
            content.top().left();

            for(int i = 0; i < layers.size; i++){
                final int index = i;
                LayerState layer = layers.get(i);
                Table panel = new Table(Tex.button);
                panel.top().left().margin(4f);
                Label layerLabel = new Label(Core.bundle.format("tri.stack.layer", i + 1));
                layerLabel.touchable = Touchable.disabled;
                panel.add(layerLabel).left().pad(4).row();

                // 该层的提示 / 超控按钮（徽标文案带层号）；点击切该层超控并保存
                Runnable[] layerRefresh = {null};
                LayerHint hint = new LayerHint(panel, layer, i + 1, () -> {
                    configure(config());
                    if(layerRefresh[0] != null) layerRefresh[0].run();
                    refreshStack.run();
                });

                TextButton.TextButtonStyle autoActive = new TextButton.TextButtonStyle(Styles.defaultt);
                autoActive.up = Tex.buttonOver;
                autoActive.over = Tex.buttonOver;
                autoActive.down = Tex.buttonOver;
                autoActive.fontColor = Color.white;

                TextButton.TextButtonStyle autoInactive = new TextButton.TextButtonStyle(Styles.defaultt);
                autoInactive.up = Tex.buttonTrans;
                autoInactive.over = Tex.buttonTrans;
                autoInactive.down = Tex.buttonTrans;
                autoInactive.fontColor = Color.white;

                Seq<Button> recipeRows = new Seq<>();
                Seq<Image> checks = new Seq<>();
                TextButton autoBtn = new TextButton("", autoActive);

                Runnable refresh = () -> {
                    if(layer.auto){
                        autoBtn.setStyle(autoActive);
                        autoBtn.setText("[white]" + Core.bundle.get("autoRecipe") + "[lightgray]" + Core.bundle.get("onRe"));
                    }else{
                        autoBtn.setStyle(autoInactive);
                        autoBtn.setText("[white]" + Core.bundle.get("autoRecipe") + "[lightgray]" + Core.bundle.get("offRe"));
                    }
                    for(int r = 0; r < recipeRows.size; r++){
                        recipeRows.get(r).setDisabled(layer.logicControlled() || isLocked(recipes.get(r)));
                        boolean selected = !layer.auto && layer.selectedIndex == r;
                        checks.get(r).setDrawable(selected ? Tex.checkOnOver : Tex.checkOff);
                    }
                    autoBtn.setDisabled(layer.logicControlled());
                    hint.refresh();
                };

                autoBtn.clicked(() -> {
                    if(layer.logicControlled()) return;
                    // 切回自动也要丢弃上一配方残余进度，避免自动选到同一配方时沿用错误进度。
                    if(!layer.auto || layer.selectedIndex != -1) layer.progress = 0f;
                    layer.auto = true;
                    layer.selectedIndex = -1;
                    configure(config());
                    refresh.run();
                });
                // 该层的生产进度条：读取 layer.progress(0..1)，放在 AUTO 按钮上方；
                // 每层独立一条，与各自的生产线程一一对应；文字同样取当前配方的生产时长。
                MultiRecipeFactory.LoopingBar progressBar = new MultiRecipeFactory.LoopingBar(() -> {
                    int idx = layer.auto ? layer.recipeIndex : layer.selectedIndex;
                    Recipe current = idx >= 0 && idx < recipes.size
                        ? recipes.get(idx)
                        : (recipes.isEmpty() ? null : recipes.first());
                    return current == null ? "" : MultiRecipeFactory.craftTimeText(current.craftTime);
                }, Pal.accent, () -> layer.progress);
                progressBar.touchable = Touchable.disabled;
                panel.add(progressBar).size(240f, 24f).padBottom(4f).row();
                panel.add(autoBtn).size(240f, 46f).padBottom(6f).row();
                // 该层提示按钮位于 AUTO 与配方列表之间，不占用高度时整行为 0
                panel.add(hint.box).growX().row();

                panel.table(cont -> {
                    for(int r = 0; r < recipes.size; r++){
                        Recipe recipe = recipes.get(r);
                        int finalR = r;
                        Button recipeRow = new Button(Styles.defaultb);
                        recipeRow.left();
                        recipeRow.add("[accent][" + (finalR + 1) + "]:[]").width(48f);
                        recipeRow.table(inner -> {
                            inner.table(left -> {
                                left.left();
                                recipe.inputItem.each(stack -> left.add(MultiRecipeFactory.displayIcon(stack.item)));
                                recipe.inputLiquid.each(stack -> left.add(MultiRecipeFactory.displayIcon(stack.liquid)));
                                recipe.inputPayload.each(stack -> left.add(MultiRecipeFactory.displayIcon(stack.item)));
                                if(recipe.powerUse > 0){
                                    left.table(pow -> {
                                        pow.image(Icon.power);
                                        pow.add("[stat]" + Strings.autoFixed(recipe.powerUse * 60f, 2));
                                    }).row();
                                }
                            }).growX();
                            inner.table(right -> {
                                right.left();
                                right.image(Icon.right).size(32f).padLeft(8f).padRight(12f);
                                recipe.outputItem.each(stack -> right.add(MultiRecipeFactory.displayIcon(stack.item)));
                                recipe.outputLiquid.each(stack -> right.add(MultiRecipeFactory.displayIcon(stack.liquid)));
                                recipe.outputPayload.each(stack -> right.add(MultiRecipeFactory.displayIcon(stack.item)));
                            }).growX();
                        }).growX();

                        recipeRow.clicked(() -> {
                            if(layer.logicControlled() || isLocked(recipe)) return;
                            if(!layer.auto && layer.selectedIndex == finalR){
                                layer.progress = 0f;
                                layer.auto = true;
                                layer.selectedIndex = -1;
                            }else{
                                if(layer.auto || layer.selectedIndex != finalR) layer.progress = 0f;
                                layer.auto = false;
                                layer.selectedIndex = finalR;
                                // 和逻辑控制/配置路径一致：立刻把生效配方同步到 recipeIndex，
                                // 否则本帧的逐层门槛、效率、热量与 warmup 仍会按旧配方计算。
                                layer.recipeIndex = finalR;
                            }
                            configure(config());
                            refresh.run();
                        });

                        recipeRows.add(recipeRow);
                        Image check = new Image(Tex.checkOff);
                        checks.add(check);
                        cont.table(c -> {
                            c.add(recipeRow).growX();
                            c.add(check).size(32f).padLeft(8f);
                        }).fillX().row();
                    }
                }).growX();

                refresh.run();
                // 供“全部超控”等外部动作统一切换后重刷本层
                layerRefresh[0] = refresh;
                layerRefreshes.add(refresh);
                boolean[] lastAuto = {layer.auto};
                int[] lastSelected = {layer.selectedIndex};
                boolean[] lastLogic = {layer.logicControlled()};
                boolean[] lastOverride = {layer.logicOverride};
                panel.update(() -> {
                    boolean logic = layer.logicControlled();
                    if(layer.auto != lastAuto[0] || layer.selectedIndex != lastSelected[0]
                        || logic != lastLogic[0] || layer.logicOverride != lastOverride[0]){
                        lastAuto[0] = layer.auto;
                        lastSelected[0] = layer.selectedIndex;
                        lastLogic[0] = logic;
                        lastOverride[0] = layer.logicOverride;
                        refresh.run();
                    }
                });

                if(vertical){
                    // 不固定宽度，让面板收缩到配方列表的自然宽度。
                    content.add(panel).top().left().pad(4f).row();
                }else{
                    content.add(panel).top().left().pad(4f);
                }
            }

            if(vertical){
                ScrollPane pane = new ScrollPane(content);
                // 竖直排列保留固定高度和纵向滚动；宽度由内部面板列表的自然宽度决定。
                pane.setScrollingDisabled(true, false);
                pane.setFadeScrollBars(false);
                pane.setOverscroll(false, false);
                // 与载荷源 ItemSelection 一致：鼠标离开面板时只释放滚轮焦点，
                // 不调用 Scene.unfocus，避免连带取消 ScrollPane 正在使用的 touch focus。
                pane.exited(() -> {
                    if(Core.scene != null && pane.hasScroll()){
                        Core.scene.setScrollFocus(null);
                    }
                });
                verticalScrollPane = pane;
                table.add(pane).height(600f);
            }else{
                // 横向排列回退到旧版：不使用 ScrollPane，全部面板直接展开。
                table.add(content).grow();
            }
        }

        @Override
        public void draw(){
            super.draw();
            if(layerCount <= 1 || Fonts.outline == null) return;
            float cx = x + size * 4f;
            float cy = y + size * 8f - 8f;
            // 只画带描边的数字，不画背景块，保持透明底。
            Fonts.outline.draw(String.valueOf(layerCount), cx, cy, Color.white, 0.45f, false, arc.util.Align.center);
        }
    }
}
