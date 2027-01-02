package triangle.black.TriMiniGame;

import arc.Core;
import arc.Events;
import arc.math.Mathf;
import arc.struct.ObjectFloatMap;
import arc.util.Nullable;
import arc.util.Timer;
import arc.func.Cons;
import arc.struct.Seq;
import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.content.Items;
import mindustry.content.StatusEffects;
import mindustry.core.GameState.State;
import mindustry.core.Version;
import mindustry.entities.bullet.BulletType;
import mindustry.entities.bullet.LaserBulletType;
import mindustry.entities.bullet.RailBulletType;
import mindustry.entities.bullet.ShrapnelBulletType;
import mindustry.game.EventType.BlockBuildEndEvent;
import mindustry.game.EventType.BlockDestroyEvent;
import mindustry.game.EventType.GameOverEvent;
import mindustry.game.EventType.LoseEvent;
import mindustry.game.EventType.RulesLoadEvent;
import mindustry.game.EventType.StateChangeEvent;
import mindustry.game.EventType.Trigger;
import mindustry.game.EventType.UnitCreateEvent;
import mindustry.game.EventType.UnitDamageEvent;
import mindustry.game.EventType.WinEvent;
import mindustry.game.EventType.WorldLoadEndEvent;
import mindustry.game.Gamemode;
import mindustry.game.GameStats;
import mindustry.game.Rules;
import mindustry.game.SpawnGroup;
import mindustry.game.Team;
import mindustry.io.SaveFileReader.CustomChunk;
import mindustry.io.SaveVersion;
import mindustry.gen.Building;
import mindustry.gen.Bullet;
import mindustry.gen.Groups;
import mindustry.gen.Unit;
import mindustry.maps.Map;
import mindustry.mod.Mods;
import mindustry.mod.Mods.LoadedMod;
import mindustry.type.ItemStack;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.campaign.LandingPad;
import mindustry.world.blocks.campaign.LaunchPad;
import mindustry.world.blocks.storage.CoreBlock;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.blocks.storage.StorageBlock;
import mindustry.world.modules.ItemModule;
import triangle.content.TriUnits;
import triangle.black.TriMoreCore;
import triangle.black.MRFactory.MultiRecipeFactory;

/**
 * “特殊模式”的启动入口与词条状态。
 *
 * <p>词条按类别分组：同一类别的选项按钮纵向排列，同类选项中至多选中一个
 * （选中一个即清除同类其它选项），都不选中时该项不生效——例如出怪倍率的两个选项都不选即为默认 1x。
 *
 * <p>词条是<b>数据驱动</b>的：每个 {@link Option} 自带一个 {@code apply}，选中后由
 * {@link #applyModifiers(Rules)} 统一执行，新增词条只需往 {@code categories} 里加一项，
 * 不必再改任何分支代码；右侧信息栏通过 {@link #selectedDetails()} 逐条列出已选项的总效果。
 *
 * <p>敌方数值走<b>事件钩子 + 实例级改写</b>（本构建里 {@code Rules.unitHealthMultiplier}
 * 等乘子没有被战斗逻辑读取）：词条只把倍率写进静态配置，真正生效在 {@link #init()} 注册的
 * {@code UnitCreateEvent}（单位血量/伤害）、{@code Trigger.update} 里的子弹逐帧扫描（炮台与
 * 单位子弹伤害）、{@code BlockBuildEndEvent} / {@code WorldLoadEndEvent}（建筑耐久）里。
 * 建筑没有 per-team 装甲（{@code Block.armor} 是类型级、双方共用），故只能抬耐久。
 *
 * <p>地图文件位于 {@code assets/maps/battleplan-planetaryTerminal.msav}。
 */
public final class TriPresetMode{

    public static final String MAP_NAME = "battleplan-planetaryTerminal";
    public static final String MAP_TITLE = "Planetary Launch Terminal";

    /**
     * 增援词条：起止波次与每波额外数量。
     *
     * <p>注意波次编号的口径：{@code Logic.runWave()} 是先 {@code spawnEnemies()}、后 {@code state.wave++}，
     * 而 {@code WaveSpawner.spawnEnemies()} 传给 {@code SpawnGroup.getSpawned()} 的参数是
     * {@code state.wave - 1}。也就是说界面显示“第 1 波”时，getSpawned 收到的是 0。
     * 想让界面上的第 1~10 波生效，begin/end 必须写 0/9；写成 1/10 会整体推迟一波。
     */
    private static final int REINFORCE_BEGIN = 0, REINFORCE_END = 9, REINFORCE_AMOUNT = 5;

    /** 敌方强化配置：由词条的 apply 写入，事件钩子读取；1f / 0f 表示不强化。每次开局前由 start() 重置。 */
    private static float enemyUnitHealth = 1f, enemyUnitDamage = 1f, enemyUnitArmor = 0f;
    private static float enemyBlockHealth = 1f, enemyTurretDamage = 1f;

    /** 我方削弱配置：同上，1f 表示不削弱。 */
    private static float playerUnitHealth = 1f, playerUnitDamage = 1f;
    private static float playerBlockHealth = 1f, playerTurretDamage = 1f;

    /**
     * “游戏难度”词条附带的两个乘子。
     *
     * <p>原版 {@code Difficulty} 的 {@code enemyHealthMultiplier / enemySpawnMultiplier /
     * waveTimeMultiplier} 只在战役里生效：{@code WaveSpawner} 与 {@code Logic} 都是先判
     * {@code state.isCampaign()}，为真才去读 {@code state.getPlanet().campaignRules.difficulty}
     * （{@code Rules} 本身并不继承 {@code CampaignRules}）。本模式是自定义局，planet 为 null，
     * 所以这三项要由模组自己实现：
     * <ul>
     *   <li>单位生命：{@code difficultyUnitHealth} 与敌方单位生命词条的倍率<b>相乘</b>后写进实例；</li>
     *   <li>每波敌军数量：{@code difficultySpawn} 在 {@link RulesLoadEvent} 里乘到各生成组的
     *       {@code unitAmount/max} 上（生成组的写入在那里才不会被 {@code retainContentFields} 覆盖）；</li>
     *   <li>波次间隔：词条的 apply 里直接 {@code waveSpacing *= …}，自然与出怪间隔词条相乘叠加。</li>
     * </ul>
     */
    /**
     * 未选任何难度时的默认基线：对齐原版 {@code Difficulty.casual}（“休闲”）——
     * 敌方单位生命 ×0.5、每波敌军数量 ×0.5、波次间隔 ×2（原版实证常量见类注释）。
     * 选了“正常”才回到 1/1/1 的基准。
     */
    private static final float DEFAULT_DIFFICULTY_HEALTH = 0.5f, DEFAULT_DIFFICULTY_SPAWN = 0.5f,
            DEFAULT_DIFFICULTY_TIME = 2f;

    private static float difficultyUnitHealth = 1f,
            difficultySpawn = 1f;
    /** 生成组是否已按难度放大过（同一局只放大一次，避免重复乘）。 */
    private static boolean spawnScaled;

    /**
     * 增援词条是否被选中。
     *
     * <p>选中只置这个标记，真正往波次表追加生成组要等 {@link RulesLoadEvent}：
     * 载入前那份 {@code Rules} 的 {@code spawns} 会在加载地图时被整个替换掉（原因见
     * {@link #applyReinforce(Rules)}）。
     */
    private static boolean reinforceEnabled = false;

    /**
     * “禁用任何发射台/接收台”词条是否被选中。
     *
     * <p>与增援同理，这里只置标记：真正的拉黑要等 {@link RulesLoadEvent}，
     * 因为 {@code retainContentFields} 在地图载入时可能把 {@code bannedBlocks} 整份换成地图自带的那份。
     */
    private static boolean launchPadsDisabled = false;

    /**
     * “不完整数据库”词条是否被选中。
     *
     * <p>默认（未选中）时，多配方工厂里所有“需要研究”的配方都直接可用；选中后恢复原版行为——
     * 未研究出来（或额外解锁条件没满足）的配方不能生产，对应的配置面板条目也会变灰。
     */
    private static boolean recipesLockedByResearch = false;

    /**
     * “砂石地貌”词条是否被选中。
     *
     * <p>默认（未选中）时多配方工厂可以堆叠，且叠层上限无视堆叠研究节点（直接到 {@code stackLimit}）；
     * 选中后所有堆叠入口一并关闭。
     */
    private static boolean factoryStackingDisabled = false;

    /**
     * “精兵强将”词条是否被选中：波次敌方单位常驻超频（{@code StatusEffects.overclock}）。
     *
     * <p>状态效果本身只有一条计时，所谓“永续”是靠逐帧检查：剩余时间低于
     * {@link #STATUS_REFRESH_BELOW} 就补满到 {@link #STATUS_DURATION}，任何一帧都不会缺状态。
     */
    private static boolean enemyOverclock = false;

    /** “特攻队配装”词条是否被选中：波次敌方单位出生时携带满的爆炸混合物（坠落时按易燃物起火的逻辑照旧生效）。 */
    private static boolean enemyBlastPayload = false;

    /** “应急生产”词条是否被选中：我方单位常驻弱化（{@code StatusEffects.sapped}）。 */
    private static boolean playerSapped = false;

    /**
     * “先锋军”档位：{@code -1} = 未选（初始资源铺满）、{@code 0} = 一半、{@code 1} = 清零、
     * {@code 2} = 储备上限降到 1/4。真正改写核心物品与容量要在第一帧（地图载入 + 原版 loadout
     * 结算之后）做一次，见 {@link #applyStartingSetup()}。
     */
    private static int vanguardTier = -1;

    /** “轻步兵”档位：{@code -1} = 未选、{@code 0} = 次代核心 core-foundation、{@code 1} = 初代核心 core-shard。 */
    private static int coreSwapTier = -1;

    /** 初始资源 / 核心替换是否已在本局结算过（第一帧做一次，之后不再覆盖玩家自己的存取）。 */
    private static boolean startingSetupDone;

    /**
     * 状态效果每次补给时给的持续时间（秒）。
     *
     * <p>取远大于一帧的值：即使帧率极低、{@code Time.delta} 很大，也不会在两帧之间耗尽。
     * 补充时机由 {@link #refreshStatusBuffs(Unit)} 逐帧判断，而不是按固定秒数重给。
     */
    private static final float STATUS_DURATION = 90f;

    /** 状态剩余时间低于该值就补满；保证状态图标/染色不会走到空，也就不会闪。 */
    private static final float STATUS_REFRESH_BELOW = 30f;

    /** 基础设置里默认放开的原版发射台/接收台（不含旧版 3x3 发射台）。 */
    private static final String[] PAD_NAMES = {"advanced-launch-pad", "landing-pad"};
    /** 禁用词条要拉黑的对象：任何发射台/接收台，旧版发射台也算在内。 */
    private static final String[] ALL_PAD_NAMES = {"advanced-launch-pad", "landing-pad", "launch-pad"};

    /**
     * 建筑耐久的强化范围是否包含“中立（derelict）”等非玩家队伍的建筑。
     * 地图自带的废墟/墙/电池常常是 derelict，只认 waveTeam 会把它们漏掉。
     */
    private static final boolean BUFF_NON_PLAYER_BUILDS = true;

    /** “先锋军 · 上限 1/4”档的资源储备上限系数；口径是核心的单件上限（storageCapacity）。 */
    private static final float CORE_CAP_SCALE = 0.25f;

    /** 特殊模式存档块版本；v2 增加强化建筑/单位的血量比例记录，v3 增加本局建造/击毁计数与审计命中记录；旧版本存档仍可读取。 */
    private static final int PRESET_SAVE_VERSION = 3;
    /** 软性反作弊命中位：非官方客户端。 */
    private static final int AUDIT_CUSTOM_CLIENT = 1;
    /** 软性反作弊命中位：除本模组外还加载了其他模组。 */
    private static final int AUDIT_IMPURE_ENV = 1 << 1;
    /** 本模组在 mod.hjson 中的稳定 name；环境检测时排除自身。 */
    private static final String SELF_MOD_NAME = "triangle";
    /** 本局开局时的词条快照，结算时按它展示，避免局内状态变化影响结果。 */
    private static final Seq<Entry> runEntries = new Seq<>();
    /** 本局玩家阵营建造完成的建筑数（不含拆除与地图预置建筑）。 */
    private static int runBuiltCount;
    /** 本局击毁的敌方建筑数（不含玩家建筑与中立/废弃建筑）。 */
    private static int runDestroyedCount;
    /** 本局已经记录到的软性反作弊命中位；读档时从 v3 块恢复并与当前环境合并。 */
    private static int runAuditMask;
    /** 本次对局是否已经触发过结算界面，防止 GameOverEvent / WinEvent / LoseEvent 重复弹窗。 */
    private static boolean settlementShown;
    /** 存档块是否已经注册（init 只调用一次，这里再做一层幂等保护）。 */
    private static boolean saveChunkRegistered;
    /** 读档后是否跳过紧跟的一次 RulesLoadEvent：存档里的 rules 已包含生成组倍率/增援，不能再算一遍。 */
    private static boolean skipNextRulesLoad;

    /** 本模式启动的对局标记；存档时据此写入 tri-preset 块，读档后恢复特殊模式逻辑。 */
    private static boolean presetSession, enteredPlaying;
    /** 接收台 Build 实现的覆写是否已经打过补丁（内容加载后只能成功一次，之后幂等跳过）。 */
    private static boolean padPatched;
    /** 已强化过的敌方单位 id，保证同一只单位只乘一次（创建钩子与兜底扫描都走它）。 */
    private static final arc.struct.IntSet buffedUnits = new arc.struct.IntSet();
    /** 已经发过“爆炸混合物”载荷的单位 id，避免每秒兜底扫描反复往同一个单位背包里加物品。 */
    private static final arc.struct.IntSet payloadUnits = new arc.struct.IntSet();
    /** 已经乘过伤害的“这一次生成”的子弹（子弹池化复用，需要按生成周期区分）。 */
    private static final java.util.IdentityHashMap<Bullet, Boolean> scaledBullets = new java.util.IdentityHashMap<>();
    /** 玩家方建筑的上一帧血量，用于给“生成即结算”的弹种做受击端补差额。 */
    private static final ObjectFloatMap<Building> prevBuildingHealth = new ObjectFloatMap<>();
    /** 单位上一帧的血量（按 {@code unit.id}），用于减伤方向的反推补偿。 */
    private static final arc.struct.IntFloatMap prevUnitHealth = new arc.struct.IntFloatMap();
    /** 本帧收集到的“生成即结算”弹道，逐帧重建（复用同一个 Seq，避免每帧分配对象）。 */
    private static final Seq<Bullet> instantBeams = new Seq<>();

    /**
     * 词条前置条件：必须先选中“另一个词条组里的某一档”，本词条才可选。
     *
     * <p>前置组是复数选项时有两种解锁模式：
     * {@link #any(String)} 选中其中任意一档即开放；{@link #every(String)} 必须整组全选才开放
     * （“全选开放”）；{@link #is(String, int)} 精确要求某一档，例如“毁灭”难度。
     */
    private static final class Req{
        /** 前置词条组的 {@link Category#key}。 */
        final String category;
        /** 需要的选项下标；{@code -1} 表示“任一选项”。 */
        final int option;
        /** 仅当 {@code option < 0} 时有效：true = 该组全部选项都必须选中。 */
        final boolean all;
        /**
         * 白名单：除 {@link #option} 之外，这些选项也算满足。
         *
         * <p>只影响“是否解锁”，不改变主选项在提示里的地位；典型用途是“轻步兵”这种
         * “零储量能开、但上限档也不能把它锁回去”的互斥组（见 {@link #or(int...)}）。
         */
        final arc.struct.IntSeq allowed = new arc.struct.IntSeq();

        private Req(String category, int option, boolean all){
            this.category = category;
            this.option = option;
            this.all = all;
        }

        /** “选择一种就开放”：前置组有任何一档被选中即可。 */
        static Req any(String category){
            return new Req(category, -1, false);
        }

        /** “全选开放”：前置组的全部选项都必须被选中。 */
        static Req every(String category){
            return new Req(category, -1, true);
        }

        /** 精确要求前置组选中某一档。 */
        static Req is(String category, int option){
            return new Req(category, option, false);
        }

        /** 追加白名单选项：这些档位被选中时同样算作满足（只对 {@link #option} 形式生效）。 */
        Req or(int... options){
            for(int o : options) allowed.add(o);
            return this;
        }

        boolean satisfied(){
            Category c = byKey(category);
            // 配置了不存在的前置：按“不锁”处理，避免一处笔误让整片词条永久不可用
            if(c == null) return true;

            if(all){
                for(int i = 0; i < c.options.size; i++){
                    if(c.selected != i) return false;
                }
                return true;
            }
            if(option < 0) return c.selected >= 0;
            return c.selected == option || (c.selected >= 0 && allowed.contains(c.selected));
        }

        /** 供“需要先选择：X”提示使用的文案（白名单存在时写成“A 或 B”）。 */
        String requirementText(){
            if(option < 0) return Core.bundle.get("tri.preset.lock.anyOption", "该组任意一项");
            Category c = byKey(category);
            if(c == null || option >= c.options.size) return "";

            StringBuilder sb = new StringBuilder(c.options.get(option).text());
            for(int i = 0; i < allowed.size; i++){
                int idx = allowed.get(i);
                if(idx < 0 || idx >= c.options.size || idx == option) continue;
                sb.append(' ').append(Core.bundle.get("tri.preset.lock.or", "或")).append(' ')
                        .append(c.options.get(idx).text());
            }
            return sb.toString();
        }
    }

    /** 类别中的一个可选项：显示文案 + 详情文案 + 选中时施加的改动。 */
    private static final class Option{
        final String label;
        final boolean literal;
        final String detailKey;
        /** 选中该项时执行：可直接改 rules，也可写敌方强化的静态配置（由事件钩子读取）。 */
        final Cons<Rules> apply;
        /** 自定义词条价值；{@code -1} 表示未指定，按“选项档位”取（同类第 1/2/3 个选项记 1/2/3）。 */
        final int customValue;
        /** 该项自身的前置；{@code null} 表示无前置，始终可选。 */
        final Req req;

        Option(String label, boolean literal, String detailKey, Cons<Rules> apply){
            this(label, literal, detailKey, apply, -1, null);
        }

        /** 带自定义价值的构造：{@code value} 为该词条的显示价值（1~3 等任意整数，-1 表示按档位）。 */
        Option(String label, boolean literal, String detailKey, Cons<Rules> apply, int value){
            this(label, literal, detailKey, apply, value, null);
        }

        /** 带前置条件的构造：{@code req} 未满足时该词条整格变灰且不可点。 */
        Option(String label, boolean literal, String detailKey, Cons<Rules> apply, int value, Req req){
            this.label = label;
            this.literal = literal;
            this.detailKey = detailKey;
            this.apply = apply;
            this.customValue = value;
            this.req = req;
        }

        String text(){
            return literal ? label : Core.bundle.get(label, label);
        }

        String detail(){
            return Core.bundle.get(detailKey, detailKey);
        }
    }

    /**
     * 已选词条的结构化条目：名称 / 价值 / 描述，供右侧详情逐条渲染“名称 + 价值数字 + 描述”的排版。
     *
     * <p>价值取值：优先用 {@link Option#customValue}（若 ≥ 0），否则按该选项在本类别中的档位
     * （同类第 1/2/3 个选项分别记 1/2/3；单选项记 1）。
     */
    public static final class Entry{
        public final String name;
        public final int value;
        public final String detail;
        /** 所属类别下标与选项下标：两者组合即该词条的唯一标识，供界面按 key 复用已渲染的词条框。 */
        public final int category, option;

        Entry(String name, int value, String detail, int category, int option){
            this.name = name;
            this.value = value;
            this.detail = detail;
            this.category = category;
            this.option = option;
        }
    }

    /**
     * 一条软性反作弊检测结果。{@code flagged} 为 false 的项不会出现在结算表格里，
     * 保留在数据中只是为了让检测逻辑与未来扩展保持统一。
     */
    public static final class AuditItem{
        public final String key;
        public final String titleKey;
        public final String detail;
        public final boolean flagged;

        AuditItem(String key, String titleKey, String detail, boolean flagged){
            this.key = key;
            this.titleKey = titleKey;
            this.detail = detail;
            this.flagged = flagged;
        }

        public String title(){
            return Core.bundle.get(titleKey, titleKey);
        }
    }

    /** 特殊模式结算界面所需的完整快照；由 {@link #buildSettlementData(Team)} 在结算时一次性生成。 */
    public static final class SettlementData{
        public final boolean win;
        public final Seq<Entry> entries;
        public final Seq<AuditItem> audit;
        public final int wavesLasted;
        public final int unitsCreated;
        public final int enemiesDestroyed;
        public final int buildingsBuilt;
        public final int buildingsDestroyed;
        public final int buildingsDeconstructed;
        public final int enemyBuildingsDestroyed;
        public final @Nullable String playtime;

        SettlementData(boolean win, Seq<Entry> entries, Seq<AuditItem> audit,
                       int wavesLasted, int unitsCreated, int enemiesDestroyed,
                       int buildingsBuilt, int buildingsDestroyed, int buildingsDeconstructed,
                       int enemyBuildingsDestroyed, @Nullable String playtime){
            this.win = win;
            this.entries = entries;
            this.audit = audit;
            this.wavesLasted = wavesLasted;
            this.unitsCreated = unitsCreated;
            this.enemiesDestroyed = enemiesDestroyed;
            this.buildingsBuilt = buildingsBuilt;
            this.buildingsDestroyed = buildingsDestroyed;
            this.buildingsDeconstructed = buildingsDeconstructed;
            this.enemyBuildingsDestroyed = enemyBuildingsDestroyed;
            this.playtime = playtime;
        }
    }

    /** 一个词条类别；selected 为当前选中的选项下标，-1 表示同类选项都未选中（该类不生效）。 */
    private static final class Category{
        /** 稳定标识：前置条件按 key 引用类别，避免用下标（增删词条组会让下标整体漂移）。 */
        final String key;
        final Seq<Option> options;
        int selected = -1;
        /** 类别级前置：需全部满足，本组任何一档才可选（{@link #lockClass(Req)} 声明）。 */
        final Seq<Req> locks = new Seq<>();

        Category(String key, Option... options){
            this.key = key;
            this.options = Seq.with(options);
        }

        /** 给整组挂一条前置（可链式写在 {@link #categories} 的字面里）。 */
        Category lockClass(Req req){
            locks.add(req);
            return this;
        }

        /** 本组是否被前置锁住（整组变灰）。 */
        boolean locked(){
            for(Req r : locks){
                if(!r.satisfied()) return true;
            }
            return false;
        }
    }

    /** 按 {@link Category#key} 查类别；找不到返回 null。 */
    private static Category byKey(String key){
        for(Category c : categories){
            if(c.key.equals(key)) return c;
        }
        return null;
    }

    /** 词条类别。顺序即界面上的列顺序与右侧详情列表的先后；只有<b>一个</b>选项的类别同样占一列（列里只有一格）。
     *
     * - 出怪间隔：0.8x / 0.66x / 0.5x（waveSpacing 乘以对应倍率；都不选为原版默认间隔）；
     * - 精兵强将 / 特攻队配装 / 人工智能：三者并成同一列（第一个未选位置就在“出怪间隔”右边）——
     *   精兵强将让波次敌方单位常驻超频；特攻队配装让敌方单位出生携带爆炸混合物且坠落伤害 +200%；
     *   人工智能打开原版“不可预测波次 AI”与波次敌方的“RTS 进攻 AI”；
     * - 游戏难度：正常 / 困难 / 毁灭（对应原版战役难度：单位生命 ×1/×1.25/×1.5、
     *   每波敌军数量 ×1/×1.5/×2、波次间隔 ×1/×0.8/×0.6；与本模式其它词条相乘叠加）；
     *   一个都不选 = 原版“休闲”（×0.5 / ×0.5 / ×2，见 {@link #DEFAULT_DIFFICULTY_HEALTH}）；
     * - 观测阻断（原“迷雾”）：fog/staticFog（单选项，收进最右网格）；
     * - 敌方单位生命 / 敌方单位伤害：各三段式 ×2 / ×3 / ×5（实例级，互相独立）；
     * - 敌方建筑生命：+100% / +200% / +400%（实例级耐久）；
     * - 敌方炮台伤害：+100% / +200% / +400%（敌方建筑发射的子弹实例级）；
     * - 不完整数据库 / 应急生产 / 亚轨道压制：三者并成同一列——需要研究的配方重新变回不可生产
     *   （默认全部放开）；我方单位常驻弱化；亚轨道压制禁用发射台/接收台（价值固定 3 分，
     *   {@link Option#customValue}）；
     * - 三面受击（原“增援”）：第 1~10 波每波额外 5 个 triangle-coreUnit（单选项，收进最右网格）；
     * - 我方单位伤害 / 我方炮台伤害 / 我方建筑生命 / 我方单位生命：各三段式 -25% / -50% / -75%；
     * - 砂石地貌：单选项——多配方工厂无法堆叠（默认可以叠满，且无视堆叠研究节点；收进最右网格）；
     * - 先锋军：一半储量 / 零储量 / 上限 1/4——初始核心的每种资源铺成 13000（都不选）、
     *   6500（一半）、0（零）；“上限 1/4”把 {@code storageCapacity} 压到 1/4 并清空所有携带资源
     *   （第一帧结算，见 {@link #applyStartingSetup()}）；
     *   “上限 1/4”只有在轻步兵选中“初代核心”后才能选（零储量 → 初代核心 → 上限 1/4 的链）；
     * - 轻步兵：次代核心 core-foundation / 初代核心 core-shard——第一帧把初始核心原地换掉；
     *   两档都要求先选“零储量”，白名单里另放“上限 1/4”（{@link Req#or}）；
     * - 不稳定地质：支链核心（{@link TriMoreCore}）无法被部署。
     *
     * <p>前置（{@link Req}）：各三段式数值词条的<b>第三档</b>（+400% / -75%）按方向分两组——
     * 敌方提升类（敌方单位生命/伤害、敌方建筑生命、敌方炮台伤害）要求先选中“毁灭”难度；
     * 我方削弱类（我方单位伤害/生命、我方炮台伤害、我方建筑生命）要求先选中“亚轨道压制”词条。
     * 前置未满足时该格整格变灰、不可点；把前置取消后依赖项会被自动清除（见 {@link #pruneLocks()}）。
     */
    private static final Seq<Category> categories = Seq.with(
            new Category("waveInterval",
                    new Option("0.8x", true, "tri.preset.detail.waveInterval.x08", r -> r.waveSpacing *= 0.8f),
                    new Option("0.66x", true, "tri.preset.detail.waveInterval.x066", r -> r.waveSpacing *= 0.66f),
                    new Option("0.5x", true, "tri.preset.detail.waveInterval.x05", r -> r.waveSpacing *= 0.5f)),
            // ---- 单选项：位置由 SINGLE_COLUMN_GROUPS 决定（并成列的随列首渲染，其余收进最右网格）----
            // 精兵强将 —— 波次敌方单位常驻超频（速度×1.15 / 伤害×1.15 / 装填×1.25）
            new Category("overclock",
                    new Option("tri.preset.value.overclock", false, "tri.preset.detail.overclock.on",
                            r -> enemyOverclock = true)),
            // 特攻队配装 —— 敌方单位出生携带满的爆炸混合物 + 该阵营坠落伤害 ×3
            new Category("blastPayload",
                    new Option("tri.preset.value.blastPayload", false, "tri.preset.detail.blastPayload.on",
                            r -> {
                                enemyBlastPayload = true;
                                applyCrashBoost(r);
                            })),
            // 人工智能 —— 只打开原版地图设置里的“不可预测波次 AI”（不再开启敌方的“RTS 进攻 AI”）
            new Category("ai",
                    new Option("tri.preset.value.ai", false, "tri.preset.detail.ai.on",
                            TriPresetMode::applySmartAI)),
            new Category("difficulty",
                    new Option("tri.preset.value.difficulty.normal", false, "tri.preset.detail.difficulty.normal",
                            r -> applyDifficulty(r, 1f, 1f, 1f)),
                    new Option("tri.preset.value.difficulty.hard", false, "tri.preset.detail.difficulty.hard",
                            r -> applyDifficulty(r, 1.25f, 1.5f, 0.8f)),
                    new Option("tri.preset.value.difficulty.eradication", false, "tri.preset.detail.difficulty.eradication",
                            r -> applyDifficulty(r, 1.5f, 2f, 0.6f))),
            new Category("fog",
                    new Option("tri.preset.value.fog", false, "tri.preset.detail.fog.on", r -> {
                        r.fog = true;
                        r.staticFog = true;
                    })),
            new Category("unitHealth",
                    new Option("+100%", true, "tri.preset.detail.unitHealth.x1", r -> enemyUnitHealth = 2f),
                    new Option("+200%", true, "tri.preset.detail.unitHealth.x2", r -> enemyUnitHealth = 3f),
                    new Option("+400%", true, "tri.preset.detail.unitHealth.x3", r -> enemyUnitHealth = 5f,
                            -1, Req.is("difficulty", 2))),
            new Category("unitDamage",
                    new Option("+100%", true, "tri.preset.detail.unitDamage.x1", r -> enemyUnitDamage = 2f),
                    new Option("+200%", true, "tri.preset.detail.unitDamage.x2", r -> enemyUnitDamage = 3f),
                    new Option("+400%", true, "tri.preset.detail.unitDamage.x3", r -> enemyUnitDamage = 5f,
                            -1, Req.is("difficulty", 2))),
            new Category("blockHealth",
                    new Option("+100%", true, "tri.preset.detail.blockHealth.x1", r -> enemyBlockHealth = 2f),
                    new Option("+200%", true, "tri.preset.detail.blockHealth.x2", r -> enemyBlockHealth = 3f),
                    new Option("+400%", true, "tri.preset.detail.blockHealth.x3", r -> enemyBlockHealth = 5f,
                            -1, Req.is("difficulty", 2))),
            new Category("turretDamage",
                    new Option("+100%", true, "tri.preset.detail.turret.x1", r -> enemyTurretDamage = 2f),
                    new Option("+200%", true, "tri.preset.detail.turret.x2", r -> enemyTurretDamage = 3f),
                    new Option("+400%", true, "tri.preset.detail.turret.x3", r -> enemyTurretDamage = 5f,
                            -1, Req.is("difficulty", 2))),
            // 不完整数据库 —— 需要研究的配方重新变回“不能生产”（默认是全部放开）
            new Category("database",
                    new Option("tri.preset.value.database", false, "tri.preset.detail.database.off",
                            r -> recipesLockedByResearch = true)),
            // 应急生产 —— 我方单位常驻弱化（速度×0.7 / 生命×0.8）
            new Category("sapped",
                    new Option("tri.preset.value.sapped", false, "tri.preset.detail.sapped.on",
                            r -> playerSapped = true)),
            new Category("reinforce",
                    new Option("tri.preset.value.reinforce", false, "tri.preset.detail.reinforce.on",
                            TriPresetMode::applyReinforce)),
            new Category("playerUnitDamage",
                    new Option("-25%", true, "tri.preset.detail.playerUnitDamage.x1", r -> playerUnitDamage = 0.75f),
                    new Option("-50%", true, "tri.preset.detail.playerUnitDamage.x2", r -> playerUnitDamage = 0.5f),
                    new Option("-75%", true, "tri.preset.detail.playerUnitDamage.x3", r -> playerUnitDamage = 0.25f,
                            -1, Req.is("pads", 0))),
            new Category("playerTurret",
                    new Option("-25%", true, "tri.preset.detail.playerTurret.x1", r -> playerTurretDamage = 0.75f),
                    new Option("-50%", true, "tri.preset.detail.playerTurret.x2", r -> playerTurretDamage = 0.5f),
                    new Option("-75%", true, "tri.preset.detail.playerTurret.x3", r -> playerTurretDamage = 0.25f,
                            -1, Req.is("pads", 0))),
            new Category("playerBlockHealth",
                    new Option("-25%", true, "tri.preset.detail.playerBlockHealth.x1", r -> playerBlockHealth = 0.75f),
                    new Option("-50%", true, "tri.preset.detail.playerBlockHealth.x2", r -> playerBlockHealth = 0.5f),
                    new Option("-75%", true, "tri.preset.detail.playerBlockHealth.x3", r -> playerBlockHealth = 0.25f,
                            -1, Req.is("pads", 0))),
            new Category("playerUnitHealth",
                    new Option("-25%", true, "tri.preset.detail.playerUnitHealth.x1", r -> playerUnitHealth = 0.75f),
                    new Option("-50%", true, "tri.preset.detail.playerUnitHealth.x2", r -> playerUnitHealth = 0.5f),
                    new Option("-75%", true, "tri.preset.detail.playerUnitHealth.x3", r -> playerUnitHealth = 0.25f,
                            -1, Req.is("pads", 0))),
            // 亚轨道压制（禁用任何发射台/接收台）。价值固定 3 分
            new Category("pads",
                    new Option("tri.preset.value.pads", false, "tri.preset.detail.pads.off",
                            r -> launchPadsDisabled = true, 3)),
            // 砂石地貌 —— 多配方工厂无法堆叠（默认可以叠满）
            new Category("geology",
                    new Option("tri.preset.value.geology", false, "tri.preset.detail.geology.off",
                            r -> factoryStackingDisabled = true)),
            // ---- 先锋军：初始核心里的资源（都不选 = 按终代核心单件上限铺满）----
            new Category("vanguard",
                    new Option("tri.preset.value.vanguard.half", false, "tri.preset.detail.vanguard.half",
                            r -> vanguardTier = 0),
                    new Option("tri.preset.value.vanguard.zero", false, "tri.preset.detail.vanguard.zero",
                            r -> vanguardTier = 1),
                    // “上限 1/4”只和“初代核心”搭配：必须先选轻步兵的 core-shard 才放行
                    new Option("tri.preset.value.vanguard.quarter", false, "tri.preset.detail.vanguard.quarter",
                            r -> vanguardTier = 2, -1, Req.is("lightInfantry", 1))),
            // ---- 轻步兵：把初始核心换成低代核心。两档都要求“零储量”，并把“上限降低”列入白名单，
            //      这样选上限档时不会把本组锁死、也就不会反过来把上限档拖回锁定状态 ----
            new Category("lightInfantry",
                    new Option("tri.preset.value.lightInfantry.foundation", false,
                            "tri.preset.detail.lightInfantry.foundation",
                            r -> coreSwapTier = 0, -1, Req.is("vanguard", 1).or(2)),
                    new Option("tri.preset.value.lightInfantry.shard", false,
                            "tri.preset.detail.lightInfantry.shard",
                            r -> coreSwapTier = 1, -1, Req.is("vanguard", 1).or(2))),
            // ---- 不稳定地质：支链核心（TriMoreCore）无法被部署 ----
            new Category("unstableGeology",
                    new Option("tri.preset.value.unstableGeology", false,
                            "tri.preset.detail.unstableGeology.off",
                            r -> TriMoreCore.deploymentDisabled = true))
    );

    private TriPresetMode(){}

    /** 注册特殊模式的自定义存档块；只在模组启动时调用，之后读/写存档都由原版 SaveIO 接管。 */
    private static void registerSaveChunk(){
        if(saveChunkRegistered) return;
        SaveVersion.addCustomChunk("tri-preset", new PresetChunk());
        saveChunkRegistered = true;
    }

    /** 注册敌方/我方数值的事件钩子；由 triangle 主类在启动时调用一次。 */
    public static void init(){
        registerSaveChunk();
        // 接收台的 accessible() 覆写要等内容加载完才做得成（见 patchLandingPad），开局时再补。
        patchLandingPad();

        // 单位（双方）：创建瞬间改写实例数值。maxHealth/health 是字段（不会随倍率自动重算），
        // damageMultiplier 会在其武器的伤害结算中被读取。状态类词条也在创建瞬间补一次，
        // 单位出场的第一个渲染帧就带着状态。
        Events.on(UnitCreateEvent.class, e -> {
            applyUnitBuff(e.unit);
            refreshStatusBuffs(e.unit);
        });

        // 首帧即结算的弹种（激光/轨道/榴霰）对“单位”的受击补偿：
        // Damage 在命中每个单位后都会 fire UnitDamageEvent，带上被击单位与那颗子弹，
        // 已经结算的基础伤害就是 b.damage()，这里把缺的 (倍率-1) 倍补上。
        Events.on(UnitDamageEvent.class, e -> {
            if(e.unit == null || e.bullet == null) return;
            Bullet b = e.bullet;
            if(b.type == null || !isInstantHitType(b.type)) return;
            if(b.team == null || b.team == Vars.state.rules.defaultTeam) return;
            float mult = b.owner instanceof Building ? enemyTurretDamage : enemyUnitDamage;
            if(mult <= 1f) return;
            e.unit.damage(b.damage() * (mult - 1f));
        });

        // 兜底：每秒扫一遍实体组，把“没走创建事件”的单位（引擎内部生成 / 换队后的单位）补上
        Timer.schedule(() -> {
            if(Vars.state == null || !Vars.state.isGame()) return;

            if(unitBuffActive()){
                for(Unit u : Groups.unit){
                    applyUnitBuff(u);
                }
            }
            // “特攻队配装”的载荷只发一次，按 payloadUnits 去重，放在每秒扫描里即可
            if(enemyBlastPayload){
                for(Unit u : Groups.unit){
                    applyPayloadBuff(u);
                }
            }
            // “上限 1/4”档：原版在邻近方块变化时会重算 storageCapacity，这里每秒压回 1/4
            if(vanguardTier == 2 && Vars.state.rules != null){
                applyCoreCapacity();
            }
        }, 1f, 1f);

        // 状态类词条：逐帧检查剩余时间，低于 STATUS_REFRESH_BELOW 就补满。
        // 不按固定秒数重给，因此无论帧率高低、时间步进多大，状态在每一帧都存在，
        // 不会出现“时长为零、一闪一闪”的断档。
        Events.run(Trigger.update, () -> {
            if(!statusBuffActive()) return;
            if(Vars.state == null || !Vars.state.isGame() || Vars.state.rules == null) return;
            for(Unit u : Groups.unit){
                refreshStatusBuffs(u);
            }
        });

        // 初始资源 / 初始核心：原版 Logic.play() 会在载入后清空核心物品、再按地图自带的
        // rules.loadout 发货，所以这一步必须晚于它 —— 放在第一帧做一次，之后不再覆盖玩家自己的存取。
        Events.run(Trigger.update, () -> {
            if(!presetSession || startingSetupDone) return;
            if(Vars.state == null || !Vars.state.isGame() || Vars.state.rules == null) return;
            if(applyStartingSetup()) startingSetupDone = true;
        });

        // 子弹（双方）：BulletCreateEvent 在炮台/单位的开火路径上不会触发（只有 BulletType.createBullet 这个
        // 逻辑/网络专用工具方法才 fire），所以改为逐帧扫描 Groups.bullet，按“阵营 + owner 类型”取倍率：
        // - 非玩家阵营 · owner 是建筑（炮台）→ 敌方炮台倍率；owner 是其它（敌方单位）→ 敌方单位倍率；
        // - 玩家阵营：同理取我方炮台 / 我方单位倍率（削弱时倍率 < 1）。
        // 去重：子弹对象是池化复用的，且 `justSpawned` 在 Bullet.update() 开头就被清掉
        // （Trigger.update 在实体更新之后才 fire，永远看不到它），所以不能按“年龄”判定。
        // 改为幂等式判定：以 BulletType.damage 为基础值，只有“当前伤害仍等于基础值”时才缩一次；
        // 缩放之后 damage ≠ 基础值（放大或缩小都是），自然跳过；池化复用时会 create 把 damage
        // 重置回基础值，于是又能被识别为“新的一发”。注意判定必须是“接近基础值”而不是
        // “不超过基础值”，否则减伤会被每帧重复乘，几下就归零。
        Events.run(Trigger.update, () -> {
            if(Vars.state == null || !Vars.state.isGame()) return;
            if(!bulletBuffActive()) return;

            for(Bullet b : Groups.bullet){
                if(b == null || b.type == null || b.team == null) continue;

                boolean buildingOwner = b.owner instanceof Building;
                float mult = b.team == Vars.state.rules.defaultTeam
                        ? (buildingOwner ? playerTurretDamage : playerUnitDamage)
                        : (buildingOwner ? enemyTurretDamage : enemyUnitDamage);
                if(mult == 1f) continue;

                // 激光 / 轨道 / 榴霰：伤害在 Bullet.add() 调 type.init(b) 时就结算完了，
                // 逐帧改 b.damage 对它们没有任何意义，交给受击端补偿。
                if(isInstantHitType(b.type)) continue;

                float base = b.type.damage;
                float cur = b.damage();
                if(base > 0f){
                    // 仍处于基础伤害 → 这一发生命周期还没缩放
                    if(cur > base * 1.01f || cur < base * 0.99f) continue;
                }else{
                    // 没有基础伤害参考的弹种，退回身份去重（一次性）
                    if(scaledBullets.put(b, Boolean.TRUE) != null) continue;
                }

                b.damage(cur * mult);
            }

            // 生成即结算弹种的受击端补偿：单位目标（双方）与建筑目标（双方）
            compensateInstantHits();
        });

        // 建筑（双方）：AI 新建 / 重建成时按各自阵营的倍率改耐久（建筑无法按队伍改装甲，耐久是等效手段）。
        Events.on(BlockBuildEndEvent.class, e -> {
            if(!e.breaking && presetSession && enteredPlaying && Vars.state != null && Vars.state.rules != null
                    && e.team == Vars.state.rules.defaultTeam){
                runBuiltCount++;
            }
            if(e.breaking || e.tile == null || e.tile.build == null) return;
            scaleBuilding(e.tile.build);
            // “上限 1/4”档：新造出来的核心也要立刻压回 1/4（否则会有一秒的满容量空档）
            if(vanguardTier == 2 && e.tile.build instanceof CoreBuild) applyCoreCapacity();
        });

        // 本局击毁的敌方建筑数：只统计被摧毁瞬间属于敌方部队的方块，玩家自己的建筑与中立/废弃方块不计入。
        Events.on(BlockDestroyEvent.class, e -> {
            if(!presetSession || !enteredPlaying || e.tile == null || Vars.state == null || Vars.state.rules == null) return;
            Building build = e.tile.build;
            Team team = build != null ? build.team : e.tile.team();
            if(team != null && team != Vars.state.rules.defaultTeam && team != Team.derelict){
                runDestroyedCount++;
            }
        });

        // 波次增援：这个事件在 Control.playMap 里“state.rules = rules”之后才 fire，
        // 此时 rules.spawns 就是本局最终使用的那份波次表，追加不会再被 retainContentFields 覆盖。
        Events.on(RulesLoadEvent.class, e -> {
            if(!presetSession) return;
            if(skipNextRulesLoad){
                skipNextRulesLoad = false;
                return;
            }
            applySpawnMultiplier(e.rules);
            applyReinforceGroups(e.rules);
            applyLaunchPads(e.rules);
            // 坠落伤害是队伍级规则项，和 spawns/bannedBlocks 一样会被地图载入整份替换，
            // 所以放到这里再写一次（applyCrashBoost 是幂等的，重复调用不会叠乘）。
            applyCrashBoost(e.rules);
        });

        // 建筑（双方）：地图自带的存量建筑，世界加载完成后遍历一次。
        // 这里先按当前选择重算一遍静态配置：playMap 内部（Logic.reset / 切状态）会触发
        // StateChangeEvent，把我们前面写好的强化清空——若不在此重算，钩子读到的永远是 1f 的空配置。
        //
        // 覆盖面：先遍历 Groups.build，再遍历世界瓦片（{@code Vars.world.tiles}）补齐
        // 那些存在于瓦片上却没有进实体组的方块（墙、电力设施这类地图预置方块最容易出现这种差异）。
        Events.on(WorldLoadEndEvent.class, e -> {
            applyEnemyConfig();

            // 存量建筑：Groups.build 与瓦片两路都扫（墙、电力设施这类地图预置方块
            // 有时只存在于瓦片上、没进实体组），同一座多格建筑用 IdentityHashMap 去重。
            if(enemyBlockHealth != 1f || playerBlockHealth != 1f){
                java.util.IdentityHashMap<Building, Boolean> seen = new java.util.IdentityHashMap<>();

                for(Building b : Groups.build){
                    if(b == null) continue;
                    seen.put(b, Boolean.TRUE);
                    scaleBuilding(b);
                }

                for(Tile t : Vars.world.tiles){
                    Building b = t.build;
                    if(b == null) continue;
                    if(seen.put(b, Boolean.TRUE) != null) continue;   // 已在实体组里处理过
                    scaleBuilding(b);
                }
            }

            // 地图预置的单位在加载时就存在，创建钩子那一刻静态配置可能还是 1f，这里补一次
            for(Unit u : Groups.unit){
                applyUnitBuff(u);
            }
            if(statusBuffActive()){
                for(Unit u : Groups.unit){
                    refreshStatusBuffs(u);
                }
            }
        });

        // 进入对局：标记本模式的局已真正开始。存档槽完全交给原版逻辑管理：
        // 是否自动创建由设置 savecreate 决定，有槽时退出自动保存，没有槽时可手动保存。
        // 离开对局：清空强化（没有 per-team 的 Rules 血量乘子可用）。
        Events.on(StateChangeEvent.class, e -> {
            if(e.to == State.playing){
                enteredPlaying = presetSession;
                return;
            }
            if(e.to == State.paused) return;
            if(!presetSession || !enteredPlaying) return;

            presetSession = false;
            enteredPlaying = false;
            TriPresetSettlementDialog.closeIfOpen();
            resetEnemyBuff();
            clearRunState();
        });

        // 结算：仅特殊模式局接管原版 GameOverDialog。Control 在 GameOverEvent 中会调用 Call.gameOver，
        // 原版 GameOverDialog.show() 又会依次触发 WinEvent / LoseEvent；这里同时监听三者：
        // - GameOverEvent 拿准确的 winner；
        // - WinEvent / LoseEvent 用来同步隐藏原版对话框（避免它残留一帧）；
        // 真正的自定义结算延后到下一帧打开，避免在原版事件回调栈里重建场景。
        Events.on(GameOverEvent.class, e -> {
            if(!presetSession || !enteredPlaying) return;
            runAuditMask |= detectAuditMask();
            scheduleSettlement(e.winner);
        });
        Events.on(WinEvent.class, e -> {
            if(!presetSession || !enteredPlaying) return;
            hideVanillaGameOver();
            Team winner = Vars.player != null ? Vars.player.team()
                    : (Vars.state != null && Vars.state.rules != null ? Vars.state.rules.defaultTeam : null);
            scheduleSettlement(winner);
        });
        Events.on(LoseEvent.class, e -> {
            if(!presetSession || !enteredPlaying) return;
            hideVanillaGameOver();
            Team winner = Vars.state != null && Vars.state.rules != null ? Vars.state.rules.waveTeam : null;
            scheduleSettlement(winner);
        });
    }

    /** 隐藏原版 GameOverDialog（UI 字段名是 {@code ui.restart}），防止它和自定义结算同时出现。 */
    private static void hideVanillaGameOver(){
        if(Vars.ui != null && Vars.ui.restart != null && Vars.ui.restart.isShown()){
            Vars.ui.restart.hide();
        }
    }

    /** 安排下一帧打开自定义结算界面；同一次对局只允许触发一次。 */
    private static void scheduleSettlement(Team winner){
        if(settlementShown || !presetSession || !enteredPlaying) return;
        settlementShown = true;
        if(Vars.state != null) Vars.state.afterGameOver = true;
        hideVanillaGameOver();
        Team finalWinner = winner;
        Core.app.post(() -> {
            if(!presetSession || !settlementShown || Vars.state == null) return;
            hideVanillaGameOver();
            TriPresetSettlementDialog.open(buildSettlementData(finalWinner));
        });
    }

    /** 清空本局统计与结算状态；离开对局、新开一局、读档恢复时调用。 */
    private static void clearRunState(){
        runEntries.clear();
        runBuiltCount = 0;
        runDestroyedCount = 0;
        runAuditMask = 0;
        settlementShown = false;
    }

    /** 检测当前环境的软性反作弊命中位：只记录，不修改任何游戏行为。 */
    private static int detectAuditMask(){
        int mask = 0;
        if(Version.build < 0 || Version.type == null || !"official".equals(Version.type)){
            mask |= AUDIT_CUSTOM_CLIENT;
        }
        if(otherModNames().size > 0){
            mask |= AUDIT_IMPURE_ENV;
        }
        return mask;
    }

    /** 已启用且不是本模组的其它模组显示名列表。 */
    private static Seq<String> otherModNames(){
        Seq<String> names = new Seq<>();
        if(Vars.mods == null) return names;
        for(LoadedMod mod : Vars.mods.list()){
            if(mod == null || !mod.enabled()) continue;
            if(SELF_MOD_NAME.equalsIgnoreCase(mod.name) || "triangle-mod".equalsIgnoreCase(mod.name)) continue;
            String name = mod.meta != null && mod.meta.displayName != null && !mod.meta.displayName.trim().isEmpty()
                    ? mod.meta.displayName : (mod.name != null ? mod.name : "?");
            if(!names.contains(name)) names.add(name);
        }
        return names;
    }

    /** 根据命中位生成检测项列表；对话框只展示其中的命中项。 */
    private static Seq<AuditItem> createAuditItems(int mask){
        Seq<AuditItem> out = new Seq<>();
        out.add(new AuditItem(
                "customClient",
                "tri.preset.settle.audit.customClient",
                Core.bundle.get("tri.preset.settle.audit.customClient.detail", "Detected a non-official client identifier"),
                (mask & AUDIT_CUSTOM_CLIENT) != 0
        ));

        Seq<String> extraMods = otherModNames();
        String impureDetail = extraMods.size > 0
                ? Core.bundle.format("tri.preset.settle.audit.impureEnv.detail", extraMods.toString(", "))
                : Core.bundle.get("tri.preset.settle.audit.impureEnv.detailEmpty", "Detected mods other than this mod");
        out.add(new AuditItem(
                "impureEnv",
                "tri.preset.settle.audit.impureEnv",
                impureDetail,
                (mask & AUDIT_IMPURE_ENV) != 0
        ));
        return out;
    }

    /** 生成结算界面数据快照：原版 stats 与模组自己的统计、词条快照、反作弊记录。 */
    public static SettlementData buildSettlementData(Team winner){
        GameStats stats = Vars.state != null ? Vars.state.stats : null;
        int waves = stats != null && stats.wavesLasted != 0 ? stats.wavesLasted
                : (Vars.state != null ? Vars.state.wave : 0);
        int unitsCreated = stats != null ? stats.unitsCreated : 0;
        int enemiesDestroyed = stats != null ? stats.enemyUnitsDestroyed : 0;
        int buildingsBuilt = Math.max(runBuiltCount, stats != null ? stats.buildingsBuilt : 0);
        int buildingsDestroyed = stats != null ? stats.buildingsDestroyed : 0;
        int buildingsDeconstructed = stats != null ? stats.buildingsDeconstructed : 0;

        String playtime = null;
        if(Vars.control != null && Vars.control.saves != null && Vars.control.saves.getCurrent() != null){
            playtime = Vars.control.saves.getCurrent().getPlayTime();
        }

        int auditMask = runAuditMask | detectAuditMask();
        Seq<Entry> entries = runEntries.size > 0 ? runEntries.copy() : selectedEntries();
        boolean win = winner != null && Vars.player != null && winner == Vars.player.team();
        return new SettlementData(
                win,
                entries,
                createAuditItems(auditMask),
                waves,
                unitsCreated,
                enemiesDestroyed,
                buildingsBuilt,
                buildingsDestroyed,
                buildingsDeconstructed,
                runDestroyedCount,
                playtime
        );
    }

    /**
     * 所有接收台（原版 {@code landing-pad} 与模组自带的 {@code SerTriLandingPad}，两者都是
     * {@code LandingPad} 的子类）在非战役局里都“不可用”：原版 {@code LandingPadBuild.accessible()}
     * 只在战役 / 编辑器 / {@code infiniteResources}（沙盒）下返回 true。它一旦为 false，玩家既不能
     * 给接收台配置物品，{@code updateTile} 里“仓空 → 请求落地”那段也就永远走不到。
     *
     * <p>做法是按类型遍历内容，给每个 {@code LandingPad} 方块换一个 Build 实现，
     * 在 {@code presetSession} 期间放开 {@code accessible()}：配置好物品后，非战役下
     * {@code isFake()} 恒为 true → 空仓就 {@code Call.landingPadLanded} 直接补满
     * {@code itemCapacity}，再 dump 给相邻方块，和沙盒是同一条原版代码路径。
     * {@code presetSession} 之外仍交回 super，战役与其它自定义局的行为一律不变。
     *
     * <p>按类型而不是按名字表，是因为模组 JSON 方块的 name 就是文件名（大小写原样保留，
     * 如 {@code SerTriLandingPad}），写死名字既容易笔误也经不起改名。
     *
     * <p>时机：{@code Blocks} 的字段是在 {@code ContentList.load()} 里赋值的，mod 的 init 跑在那之前，
     * 那时内容还是空的，所以在 init 里只做一次尝试（多半是空转），真正生效放在 {@link #start()}。
     */
    private static void patchLandingPad(){
        if(padPatched || Vars.content == null) return;

        int patched = 0;
        for(Block block : Vars.content.blocks()){
            if(!(block instanceof LandingPad)) continue;

            LandingPad pad = (LandingPad)block;
            pad.buildType = () -> pad.new LandingPadBuild(){
                @Override
                public boolean accessible(){
                    return super.accessible() || presetSession;
                }
            };
            patched++;
        }

        // 一个都没找到说明内容还没加载，不置标记，下次进来再试
        if(patched > 0) padPatched = true;
    }

    /** 预设模式使用的自带地图；每次调用重新查找（地图可能被重载）。 */
    public static Map map(){
        return Vars.maps == null ? null : Vars.maps.moddedMaps()
                .find(m -> MAP_NAME.equals(m.file.nameWithoutExtension())
                        || MAP_TITLE.equals(m.name()));
    }

    public static int categoryCount(){
        return categories.size;
    }

    public static int optionCount(int category){
        return categories.get(category).options.size;
    }

    /**
     * 单选项“合并列”的布局表：每组里的单选项类别在界面上合并成同一列，列内按这里给的顺序从上往下排，
     * 整列渲染在该组<b>首个成员</b>在 {@link #categories} 里的位置。不属于任何组的单选项
     * 仍收进最右侧的定高网格 table。
     */
    private static final Seq<Seq<String>> SINGLE_COLUMN_GROUPS = new Seq<Seq<String>>()
            // 精兵强将 / 特攻队配装 / 人工智能 —— 放在“出怪间隔”与“游戏难度”之间
            .add(Seq.with("overclock", "blastPayload", "ai"))
            // 不完整数据库 / 应急生产 / 亚轨道压制 —— 放在“敌方炮台伤害”与“三面受击”之间
            .add(Seq.with("database", "sapped", "pads"));

    /** 该类别属于哪个合并列；-1 表示不属于任何合并列。 */
    public static int mergedGroupOf(int category){
        if(category < 0 || category >= categories.size) return -1;
        String key = categories.get(category).key;
        for(int g = 0; g < SINGLE_COLUMN_GROUPS.size; g++){
            if(SINGLE_COLUMN_GROUPS.get(g).contains(key)) return g;
        }
        return -1;
    }

    /**
     * 某个合并列的成员类别下标，按 {@link #categories} 里的顺序排列；
     * 首个元素就是“列首”，由它负责在列流里渲染整列。
     */
    public static int[] mergedGroupMembers(int group){
        if(group < 0 || group >= SINGLE_COLUMN_GROUPS.size) return new int[0];
        Seq<String> keys = SINGLE_COLUMN_GROUPS.get(group);
        arc.struct.IntSeq out = new arc.struct.IntSeq();
        for(int c = 0; c < categories.size; c++){
            if(keys.contains(categories.get(c).key)) out.add(c);
        }
        return out.toArray();
    }

    /** 该类别是否是其所在合并列的列首（只有列首在列流里占位，其余成员随它一起渲染）。 */
    public static boolean isMergedHead(int category){
        int group = mergedGroupOf(category);
        if(group < 0) return false;
        int[] members = mergedGroupMembers(group);
        return members.length > 0 && members[0] == category;
    }

    /** 该类别是否只有一个选项。 */
    public static boolean isSingleCategory(int category){
        return optionCount(category) == 1;
    }

    /** 是否收进右侧网格的单选项：单选项且没有并进某个合并列。 */
    public static boolean isGridSingle(int category){
        return isSingleCategory(category) && mergedGroupOf(category) < 0;
    }

    /** 右侧网格里的单选项类别个数。 */
    public static int gridSingleCount(){
        int n = 0;
        for(int c = 0; c < categories.size; c++){
            if(isGridSingle(c)) n++;
        }
        return n;
    }

    /** 右侧网格里第 {@code index} 个单选项类别在 {@link #categories} 里的下标（先竖后横编号）。 */
    public static int gridSingle(int index){
        int n = 0;
        for(int c = 0; c < categories.size; c++){
            if(isGridSingle(c) && n++ == index) return c;
        }
        throw new IndexOutOfBoundsException("grid single index " + index);
    }

    public static String optionLabel(int category, int option){
        return categories.get(category).options.get(option).text();
    }

    public static boolean isSelected(int category, int option){
        return categories.get(category).selected == option;
    }

    /** 当前所有已选中词条的详情文案（按类别顺序），供右侧“总效果”逐条显示。 */
    public static Seq<String> selectedDetails(){
        Seq<String> out = new Seq<>();
        for(Category c : categories){
            if(c.selected >= 0) out.add(c.options.get(c.selected).detail());
        }
        return out;
    }

    /**
     * 当前所有已选中词条的结构化条目（名称 / 价值 / 描述，按类别顺序）。
     * 价值默认按选项档位（同类第 1/2/3 个选项记 1/2/3，单选项记 1），除非该选项设了自定义价值。
     */
    public static Seq<Entry> selectedEntries(){
        Seq<Entry> out = new Seq<>();
        for(int i = 0; i < categories.size; i++){
            Category c = categories.get(i);
            if(c.selected < 0) continue;
            if(optionLocked(c, c.selected)) continue;   // 失去前置的残留选择不计入
            Option o = c.options.get(c.selected);
            int value = o.customValue >= 0 ? o.customValue : (c.selected + 1);
            out.add(new Entry(o.text(), value, o.detail(), i, c.selected));
        }
        return out;
    }

    /** 所有已选词条的价值总和（用于详情右上角“总价值”统计）。 */
    public static int selectedValueTotal(){
        int sum = 0;
        for(Entry e : selectedEntries()) sum += e.value;
        return sum;
    }

    /**
     * 切换某个选项：已选中则取消（回到该类默认状态）；未选中则选中，同时清除同类其它选项
     * （同类选项互斥，任何时刻至多一个生效）。
     *
     * <p>前置未满足时直接忽略点击（与界面上的灰化状态一致）。取消前置后会连带清掉依赖它的选择，
     * 见 {@link #pruneLocks()}。
     */
    public static void toggle(int category, int option){
        if(isOptionLocked(category, option)) return;

        Category c = categories.get(category);
        c.selected = c.selected == option ? -1 : option;
        pruneLocks();
    }

    /**
     * 清除“失去前置”的已选词条。
     *
     * <p>取消前置（例如把难度从“毁灭”改回“困难”）时，依赖它的最高档词条必须一起失效，
     * 否则会出现“没选毁灭却留着 +400%”。清除可能级联（A 依赖 B、B 依赖 C），所以循环到稳定。
     */
    private static void pruneLocks(){
        boolean changed = true;
        while(changed){
            changed = false;
            for(Category c : categories){
                if(c.selected < 0) continue;
                if(!c.locked() && !optionLocked(c, c.selected)) continue;
                c.selected = -1;
                changed = true;
            }
        }
    }

    /** 该词条组是否整组被前置锁住。 */
    public static boolean isLocked(int category){
        return categories.get(category).locked();
    }

    /** 该选项当前是否不可选（整组被锁，或自身前置未满足）。 */
    public static boolean isOptionLocked(int category, int option){
        return optionLocked(categories.get(category), option);
    }

    private static boolean optionLocked(Category category, int option){
        if(category.locked()) return true;
        Option o = category.options.get(option);
        return o.req != null && !o.req.satisfied();
    }

    /** 该选项的详情文案（供界面悬停提示使用）。 */
    public static String optionDetail(int category, int option){
        return categories.get(category).options.get(option).detail();
    }

    /**
     * 该选项不可选的原因（已本地化的“需要先选择：X”），可选时返回 null，供界面提示使用。
     */
    public static String lockReason(int category, int option){
        Category c = categories.get(category);
        Option o = c.options.get(option);
        Req req = null;

        for(Req r : c.locks){
            if(!r.satisfied()){
                req = r;
                break;
            }
        }
        if(req == null && o.req != null && !o.req.satisfied()) req = o.req;
        if(req == null) return null;

        Category pre = byKey(req.category);
        if(pre == null) return null;

        String label = req.requirementText();
        return Core.bundle.format("tri.preset.lock.requires", label);
    }

    /** 是否有任一词条被选中；全未选中时界面回到地图缩略图。 */
    public static boolean hasSelection(){
        for(Category c : categories){
            if(c.selected >= 0) return true;
        }
        return false;
    }

    /** 以当前词条状态新建一局自定义游戏。 */
    public static void start(){
        patchLandingPad();

        Map map = map();
        // 地图缺失时不启动（避免 playMap(null) 抛异常）；界面侧无需额外提示
        if(map == null) return;

        resetEnemyBuff();
        clearRunState();
        runEntries.addAll(selectedEntries());
        runAuditMask = detectAuditMask();
        Rules rules = map.applyRules(Gamemode.survival).copy();
        applyModifiers(rules);

        // 本模式的局：由 tri-preset 存档块记录；进入 playing 后只标记本局已开始，不改动存档槽。
        presetSession = true;
        enteredPlaying = false;

        Vars.control.playMap(map, rules, false);
    }

    /** 数据驱动：只执行当前选中项的 apply；加词条不需要改这里。 */
    private static void applyModifiers(Rules rules){
        // 难度组一个都没选 → 落在原版“休闲”基线（敌军更弱更少、波次更慢）
        Category diff = byKey("difficulty");
        if(diff != null && diff.selected < 0){
            difficultyUnitHealth = DEFAULT_DIFFICULTY_HEALTH;
            difficultySpawn = DEFAULT_DIFFICULTY_SPAWN;
            if(rules != null) rules.waveSpacing *= DEFAULT_DIFFICULTY_TIME;
        }

        for(Category c : categories){
            if(c.selected < 0 || c.locked()) continue;
            Option o = c.options.get(c.selected);
            if(o.req != null && !o.req.satisfied()) continue;
            if(o.apply != null) o.apply.get(rules);
        }

        syncFactorySwitches();
    }

    /**
     * 开局第一帧结算“先锋军 / 轻步兵”：换初始核心、写初始物品、压资源储备上限。
     *
     * <p>时机必须是原版 {@code Logic.play()} 之后：那一步会先 {@code core.items.clear()}、
     * 再按地图自带的 {@code rules.loadout} 发放初始资源（见 {@code Logic.play()} 的 loadout 分支），
     * 提前写会被整份覆盖，所以实际调用点在第一帧的 {@code Trigger.update}。
     *
     * <p>口径（用户确认）：以终代核心 {@code core-nucleus} 的单件上限为准——都不选 = 每件 13000（铺满）、
     * 一半 = 每件 6500、零 = 0、上限档 = 把容量压到 1/4（13000 → 3250）并<b>清空所有携带资源</b>。
     *
     * @return 核心是否已经就绪并完成结算（未就绪时返回 false，下一帧再试）
     */
    private static boolean applyStartingSetup(){
        Team team = Vars.state.rules.defaultTeam;
        CoreBuild core = team == null ? null : team.core();
        if(core == null) return false;

        // 1) 轻步兵：原地换成低代核心（保留朝向与已有物品，随后统一改写）
        if(coreSwapTier >= 0){
            Block target = coreSwapTier == 0 ? Blocks.coreFoundation : Blocks.coreShard;
            if(core.block != target){
                ItemModule carried = core.items == null ? null : core.items.copy();
                // 先把旧核心的资源清空：CoreBuild.onRemoved() 会把 items 分给邻近仓储（detachStorage），
                // 留着只会把这份初始资源漏进旁边的容器里
                if(core.items != null) core.items.clear();
                Tile tile = core.tile;
                tile.setBlock(target, team, core.rotation);
                core = (CoreBuild)tile.build;
                if(core == null) return false;
                if(carried != null && core.items != null) core.items.set(carried);
                if(core.storageCapacity <= 0) core.storageCapacity = core.block.itemCapacity;
                // Tile.setBlock 不调 placed()，队伍的核心清单得自己补登记（否则 team.core() 仍指向旧核心）
                if(!Vars.state.teams.cores(team).contains(core)) core.placed();
                // created() 同样不会被 setBlock 调用，补一次以 fire CoreChangeEvent（原版建核心时会走这里）
                core.created();
            }
        }

        // 2) 先锋军：初始资源 + 储备上限
        int perItemFull = Blocks.coreNucleus.itemCapacity;  // 终代核心的单件上限 13000
        int cap = core.block.itemCapacity;
        if(vanguardTier == 2) cap = Math.max(1, (int)(cap * CORE_CAP_SCALE));

        Seq<ItemStack> loadout = Vars.state.rules.loadout;
        if(core.items != null){
            if(vanguardTier == 1 || vanguardTier == 2){
                // 零储量 / 上限 1/4：都清空携带资源（上限档随后再把容量压到 1/4）
                core.items.clear();
            }else{
                // 一半 = 每件 6500；都不选 = 每件 13000（铺满）
                int amount = Math.min(vanguardTier == 0 ? perItemFull / 2 : perItemFull, cap);
                core.items.clear();
                if(loadout != null){
                    for(int i = 0; i < loadout.size; i++){
                        ItemStack stack = loadout.get(i);
                        if(stack == null || stack.item == null) continue;
                        core.items.set(stack.item, amount);
                    }
                }
            }
        }
        if(vanguardTier == 2) core.storageCapacity = cap;
        return true;
    }

    /**
     * “上限 1/4”档的持续生效：{@code CoreBuild.onProximityUpdate()} 在邻近方块变化时会重算
     * {@code storageCapacity}，所以每秒按“方块自身单件上限 + 已挂到它身上的仓储”压回 1/4。
     */
    private static void applyCoreCapacity(){
        Team team = Vars.state.rules.defaultTeam;
        if(team == null || Vars.state.teams == null) return;

        for(CoreBuild core : Vars.state.teams.cores(team)){
            if(core == null) continue;
            core.storageCapacity = Math.max(1, (int)(coreBaseCapacity(core) * CORE_CAP_SCALE));
        }
    }

    /** 核心的“原始”容量：方块自身的单件上限 + 挂在它身上的仓储方块（与原版 onProximityUpdate 同口径）。 */
    private static int coreBaseCapacity(CoreBuild core){
        int cap = core.block.itemCapacity;
        if(core.proximity != null){
            for(Building b : core.proximity){
                if(!(b instanceof StorageBlock.StorageBuild)) continue;
                if(((StorageBlock.StorageBuild)b).linkedCore != core) continue;
                cap += b.block.itemCapacity;
            }
        }
        return cap;
    }

    /**
     * 把“多配方工厂”的两个开关同步到数据层：两者都是“默认放开、选中对应词条才恢复原版限制”，
     * 所以这里统一按标记取反写入，而不依赖某个词条的 apply 是否跑过。
     *
     * <p>开关是静态的全局状态，因此离开本模式时必须由 {@link #resetEnemyBuff()} 复位，
     * 否则会影响战役/其它自定义局里的配方与堆叠行为。
     */
    private static void syncFactorySwitches(){
        MultiRecipeFactory.ignoreRecipeResearch = !recipesLockedByResearch;
        MultiRecipeFactory.ignoreStackResearch = !factoryStackingDisabled;
        MultiRecipeFactory.stackingDisabled = factoryStackingDisabled;
    }

    /**
     * “游戏难度”词条的落地：三个乘子写进静态配置，波次间隔直接乘到 {@code waveSpacing}。
     *
     * <p>写成“乘”而不是“赋值”是刻意的：难度与其它词条是叠加关系——例如“毁灭”的单位生命 ×1.5
     * 与敌方单位生命 +400%（×5）叠加后是 ×7.5，而不是谁覆盖谁；波次间隔同理
     * （难度 ×0.6 与出怪间隔 ×0.5 叠加 = ×0.3）。
     */
    private static void applyDifficulty(Rules rules, float unitHealth, float spawn, float waveTime){
        difficultyUnitHealth = unitHealth;
        difficultySpawn = spawn;
        if(rules != null && waveTime != 1f) rules.waveSpacing *= waveTime;
    }

    /**
     * 把“每波敌军数量”倍率乘到本局最终的生成组上。
     *
     * <p>落点必须是 {@link RulesLoadEvent}：地图载入时 {@code retainContentFields} 会把
     * {@code rules.spawns} 整份换成地图自带那份，之前改的生成组会全部丢失（见
     * {@link #applyReinforce(Rules)} 的说明）。
     *
     * <p>缩放口径对齐 {@code SpawnGroup.getSpawned()}：
     * {@code spawned = min(unitAmount + (int)(((wave-begin)/spacing) / unitScaling), max)}。
     * 所以放大 {@code unitAmount}、并把<b>除数</b> {@code unitScaling} 缩小同样的倍数，
     * 才能让每一波的数量都按倍率放大；{@code max} 表示“同时在场上限”，默认 -1（不限），只对正数上限放大。
     */
    private static void applySpawnMultiplier(Rules rules){
        if(spawnScaled || rules == null || rules.spawns == null) return;
        if(difficultySpawn == 1f) return;

        Seq<SpawnGroup> spawns = new Seq<>(rules.spawns);
        for(SpawnGroup group : spawns){
            if(group == null) continue;
            group.unitAmount = Math.max(1, Mathf.round(group.unitAmount * difficultySpawn));
            if(group.unitScaling > 0f) group.unitScaling = group.unitScaling / difficultySpawn;
            if(group.max > 0) group.max = Math.max(1, Mathf.round(group.max * difficultySpawn));
        }
        rules.spawns = spawns;
        spawnScaled = true;
    }

    /**
     * 只重算敌方强化的静态配置，不改任何 rules 值：用一个临时 Rules 跑一遍各选中项的 apply，
     * 出怪倍率/迷雾那几项落在临时对象上随即丢弃，单位/建筑/炮台强化则落回静态字段。
     *
     * <p>只在 {@code presetSession} 为真时重算：普通自定义局载入时不能继承上一次特殊模式留下的词条；
     * 特殊模式读档时，map region 读完会先触发一次 {@code WorldLoadEndEvent}，此时自定义块还没读、
     * {@code presetSession} 仍为 false，必须先清空而不是按旧词条给已加载建筑再缩放一次。
     */
    private static void applyEnemyConfig(){
        resetEnemyBuff();
        if(!presetSession) return;
        applyModifiers(new Rules());
    }

    /**
     * 发射台/接收台的基础设置：默认放开，选中“禁用”词条时整组拉黑。
     *
     * <p>原版把这两类方块的可见性绑在战役上（{@code BuildVisibility.notLegacyLaunchPadOnly}：
     * 只有“不在对局中 / 沙盒无限资源 / 战役且未启用旧版发射台机制”才可见），
     * 所以在自定义生存里 {@code Block.isHidden()} 会返回 true，建造菜单里根本选不到。
     * {@code Block.isHidden()} 的第二个判据是 {@code state.rules.revealedBlocks.contains(this)}，
     * 因此把它们塞进 {@code revealedBlocks} 就等于“已揭示”，无需改原版类。
     *
     * <p>禁用走 {@code bannedBlocks} + {@code hideBannedBlocks}：前者让 {@code Block.isBanned()} 为真
     * （放不下去），后者让 {@code Block.isVisible()} 为假（菜单里彻底不显示）。
     */
    private static void applyLaunchPads(Rules rules){
        if(rules == null || Vars.content == null) return;

        for(String name : PAD_NAMES){
            Block pad = Vars.content.block(name);
            if(pad != null && rules.revealedBlocks != null) rules.revealedBlocks.add(pad);
        }

        // 接收台按类型兜底揭示：模组自带的 SerTriLandingPad 名字保留大小写，不适合走名字表，
        // 按 instanceof 处理既不依赖命名，也顺带覆盖以后再加的同类方块。
        if(rules.revealedBlocks != null){
            for(Block b : Vars.content.blocks()){
                if(b instanceof LandingPad) rules.revealedBlocks.add(b);
            }
        }

        if(!launchPadsDisabled) return;
        for(String name : ALL_PAD_NAMES){
            Block pad = Vars.content.block(name);
            if(pad != null && rules.bannedBlocks != null) rules.bannedBlocks.add(pad);
        }
        // 同上：任何发射台/接收台（含模组那对发射台、接收台）都按类型拉黑，不依赖方块名字。
        if(rules.bannedBlocks != null){
            for(Block b : Vars.content.blocks()){
                if(b instanceof LandingPad || b instanceof LaunchPad) rules.bannedBlocks.add(b);
            }
        }
        rules.hideBannedBlocks = true;
    }

    /**
     * “人工智能”词条：只打开原版地图设置里的“不可预测波次 AI”（{@code rules.randomWaveAI}，
     * 原版规则项 {@code rules.randomwaveai}）。
     *
     * <p>“RTS 进攻 AI”（按队伍存的 {@code Rules.TeamRules#get(team).rtsAi}，原版规则项 {@code rules.rtsai}）
     * 的开启代码已按要求注释掉：本词条不再让波次敌方队伍走 RTS 进攻 AI。
     */
    private static void applySmartAI(Rules rules){
        if(rules == null) return;
        rules.randomWaveAI = true;
        // 不再开启“RTS 进攻 AI”：波次敌方单位保持原版波次 AI 的进攻方式（仅受上面的不可预测波次 AI 影响）。
        // if(rules.teams != null && rules.waveTeam != null){
        //     Rules.TeamRule rule = rules.teams.get(rules.waveTeam);
        //     if(rule != null) rule.rtsAi = true;
        // }
    }

    /**
     * 波次增援词条：这一步只置标记，不碰传入的 {@code Rules}。
     *
     * <p>为什么不能在这里追加生成组：{@code Control.playMap} 的流程是
     * {@code Logic.reset()} → {@code world.loadMap(map, rules)} →
     * {@code rules.retainContentFields(state.rules)} → {@code state.rules = rules}。
     * 而 {@code retainContentFields} 的第一条字节码就是 {@code this.spawns = other.spawns}
     * （偏移 0~5），也就是把整个波次表换回地图自带的那份，
     * 载入前往 {@code rules.spawns} 里追加的生成组必然被丢弃。
     * 因此真正写入放在 {@link RulesLoadEvent}（它在 {@code state.rules = rules} 之后 fire）。
     */
    private static void applyReinforce(Rules ignored){
        reinforceEnabled = true;
    }

    /**
     * 把增援生成组追加进本局最终的波次表。
     *
     * <p>先复制一份 {@code Seq} 再追加，避免直接改动可能被默认波次表/地图规则共用的那个实例
     * （否则本局结束后，默认波次表会永久多出一条 coreUnit 生成组）。
     */
    private static void applyReinforceGroups(Rules rules){
        if(!reinforceEnabled || rules == null || TriUnits.core == null) return;

        Seq<SpawnGroup> spawns = rules.spawns == null ? new Seq<>() : new Seq<>(rules.spawns);

        SpawnGroup group = new SpawnGroup(TriUnits.core);
        group.begin = REINFORCE_BEGIN;
        group.end = REINFORCE_END;
        group.spacing = 1;              // 每个波次都刷
        group.unitAmount = REINFORCE_AMOUNT;
        group.max = REINFORCE_AMOUNT;   // getSpawned 末尾 Math.min(…, max)
        // unitScaling 保持默认的极大值（它是除数，设 0 会得到 +∞），这样每波固定 5 只
        spawns.add(group);
        rules.spawns = spawns;
    }

    /**
     * 强化 / 削弱一个单位：血量上限与当前血量按倍率改写，伤害乘子累乘，护甲做加法（只有敌方有护甲词条）。
     * 用 {@link #buffedUnits} 记录已处理过的单位 id，避免“创建钩子 + 加载补扫 + 每秒兜底”把同一只单位算多次。
     */
    private static void applyUnitBuff(Unit unit){
        applyUnitBuff(unit, false);
    }

    /**
     * 强化 / 削弱一个单位，口径见 {@link #applyUnitBuff(Unit)}。
     *
     * @param keepHealth 读档恢复时为 true：{@code maxHealth / damageMultiplier / armor} 在
     *   本构建里是 transient，不会随实体存档保存，必须按当前词条重新乘算；但 {@code health}
     *   是存档里的绝对值，不能像新单位那样补满，否则会把残血单位治满。
     */
    private static void applyUnitBuff(Unit unit, boolean keepHealth){
        if(unit == null) return;

        if(unit.team != Vars.state.rules.waveTeam && unit.team != Vars.state.rules.defaultTeam){
            return;   // 中立等其它队伍的单位不在词条范围内
        }

        float health = unitHealthMultiplier(unit);
        float damage = unit.team == Vars.state.rules.waveTeam ? enemyUnitDamage : playerUnitDamage;
        float armor = unit.team == Vars.state.rules.waveTeam ? enemyUnitArmor : 0f;
        if(health == 1f && damage == 1f && armor == 0f) return;
        if(!buffedUnits.add(unit.id)) return;

        float max = unit.maxHealth() * health;
        unit.maxHealth(max);
        unit.health(keepHealth ? Math.min(unit.health(), max) : max);
        if(damage != 1f) unit.damageMultiplier(unit.damageMultiplier() * damage);
        if(armor != 0f) unit.armor(unit.armor() + armor);
    }

    /**
     * 单位当前吃到的最大生命倍率；与 {@link #applyUnitBuff(Unit, boolean)} 使用同一口径，
     * 供存档写血量比例时判断哪些单位需要记录。
     */
    private static float unitHealthMultiplier(Unit unit){
        if(unit == null || Vars.state == null || Vars.state.rules == null) return 1f;
        if(unit.team == Vars.state.rules.waveTeam) return enemyUnitHealth * difficultyUnitHealth;
        if(unit.team == Vars.state.rules.defaultTeam) return playerUnitHealth;
        return 1f;
    }

    /** 状态类 / 载荷类词条是否有任何一项被选中（决定逐帧状态检查与每秒载荷扫描要不要扫）。 */
    private static boolean statusBuffActive(){
        return enemyOverclock || enemyBlastPayload || playerSapped;
    }

    /**
     * 状态类词条的<b>逐帧</b>检查。
     *
     * <p>引擎的状态里只有一条计时，靠“给足了再补”的方式维持常驻：每次检查剩余时间，
     * 低于 {@link #STATUS_REFRESH_BELOW} 就补满到 {@link #STATUS_DURATION}。相比“每秒定时重给一次”，
     * 它不依赖刷新间隔与游戏时间步进的比例，任何一帧都不会出现状态已经掉光、界面上闪一下的情况。
     *
     * <p>调用点：{@link #init()} 里的 {@code Trigger.update}（逐帧）与 {@code UnitCreateEvent}（出场瞬间），
     * 以及地图载入完成时对存量单位补一次。
     *
     * <ul>
     *   <li>“精兵强将”：敌方单位 {@code overclock}（速度×1.15 / 伤害×1.15 / 装填×1.25）；</li>
     *   <li>“应急生产”：我方单位 {@code sapped}（速度×0.8）。</li>
     * </ul>
     */
    private static void refreshStatusBuffs(Unit unit){
        if(unit == null || Vars.state == null || Vars.state.rules == null) return;
        boolean enemy = unit.team == Vars.state.rules.waveTeam;
        boolean ours = unit.team == Vars.state.rules.defaultTeam;

        if(enemy && enemyOverclock) refreshStatus(unit, StatusEffects.overclock);
        if(ours && playerSapped) refreshStatus(unit, StatusEffects.sapped);
    }

    /** 剩余时间不足（或根本不在状态里）时重新给满，避免任何情况下状态断档。 */
    private static void refreshStatus(Unit unit, mindustry.type.StatusEffect effect){
        if(!unit.hasEffect(effect) || unit.getDuration(effect) < STATUS_REFRESH_BELOW){
            unit.apply(effect, STATUS_DURATION);
        }
    }

    /** 载荷类词条：敌方单位只发一次满的爆炸混合物（{@link #payloadUnits} 去重，避免反复往背包里叠加）。 */
    private static void applyPayloadBuff(Unit unit){
        if(unit == null || Vars.state == null || Vars.state.rules == null) return;
        if(!enemyBlastPayload || unit.team != Vars.state.rules.waveTeam) return;
        if(!payloadUnits.add(unit.id)) return;
        // 战斗单位的 UnitType.itemCapacity 多为 0；"满"至少给 1，hasItem() 与坠落起火的判定才成立。
        unit.addItem(Items.blastCompound, Math.max(1, unit.type.itemCapacity));
    }

    /**
     * “特攻队配装”的坠落伤害部分。
     *
     * <p>原版坠落伤害 =
     * {@code hitSize^0.75 * UnitType.crashDamageMultiplier * 2.5 * Rules.unitCrashDamage(team)}，
     * 最后一项读的是<b>按队伍</b>存的 {@code TeamRule.unitCrashDamageMultiplier}，
     * 所以把波次敌方队伍的那一份抬到 3（= 额外 +200%），我方与中立队伍完全不受影响。
     *
     * <p>用赋值而不是乘法：这个函数会在 {@code start()}（写入待用 Rules）与
     * {@link RulesLoadEvent}（地图载入后真正生效的那份 Rules）各跑一次，
     * 前者若恰好就是后者同一对象，乘法会把 3 叠成 9。
     */
    private static void applyCrashBoost(Rules rules){
        if(!enemyBlastPayload || rules == null || rules.teams == null || rules.waveTeam == null) return;
        Rules.TeamRule rule = rules.teams.get(rules.waveTeam);
        if(rule != null && rule.unitCrashDamageMultiplier < 3f) rule.unitCrashDamageMultiplier = 3f;
    }

    /** 按该建筑所属阵营的倍率改写耐久上限并补满；倍率为 1 时不动。 */
    private static void scaleBuilding(Building build){
        scaleBuilding(build, false);
    }

    /**
     * @param keepHealth 读档恢复时为 true：{@code maxHealth} 是 transient，不会随建筑存档保存，
     *   必须按当前词条重新乘算；{@code health} 是存档里的绝对值，不能补满，否则残血建筑会满血复活。
     */
    private static void scaleBuilding(Building build, boolean keepHealth){
        if(build == null) return;
        float mult = blockMultiplier(build.team);
        if(mult == 1f) return;

        float max = build.maxHealth() * mult;
        build.maxHealth(max);
        build.health(keepHealth ? Math.min(build.health(), max) : max);
    }

    /**
     * 建筑耐久的作用范围：玩家阵营走我方倍率，波次阵营走敌方倍率；
     * 中立（derelict）等其它队伍在 {@link #BUFF_NON_PLAYER_BUILDS} 打开时跟随敌方倍率。
     * 地图自带的墙、电池常常是 derelict，只认 waveTeam 会把它们整片漏掉。
     */
    private static float blockMultiplier(Team team){
        if(team == Vars.state.rules.defaultTeam) return playerBlockHealth;
        if(team == Vars.state.rules.waveTeam) return enemyBlockHealth;
        return BUFF_NON_PLAYER_BUILDS ? enemyBlockHealth : 1f;
    }

    /**
     * 是否为“生成瞬间就结算伤害”的弹种。
     *
     * <p>这类子弹的伤害发生在 {@code Bullet.add()} 里的 {@code type.init(b)} 阶段，
     * 也就是开火当帧、任何逐帧钩子之前；事后改 {@code Bullet.damage} 已经无效。
     * 目前内核里属于这一类的是激光（{@link LaserBulletType}）、轨道（{@link RailBulletType}）
     * 与榴霰（{@link ShrapnelBulletType}）。连续光束（Continuous*）每帧读 {@code b.damage}，
     * 仍走子弹层缩放。
     */
    private static boolean isInstantHitType(BulletType type){
        return type instanceof LaserBulletType || type instanceof RailBulletType || type instanceof ShrapnelBulletType;
    }

    /**
     * “生成即结算”类弹种的受击端补偿（双方通用：建筑与单位都算）。
     *
     * <p>这类弹种在 {@code Bullet.add()} 当帧就结算完伤害，子弹层改不动；而 {@code EventType} 里
     * 只有 {@link UnitDamageEvent}，它只告诉我们“哪颗子弹命中了谁”，拿不到实际扣血量
     * （护甲、倍率都在 {@code Damage} 内部消化）。所以这里用两个可观测量反推：
     * <ol>
     *   <li>本帧收集场上仍存在的“生成即结算”弹道（起点、角度、{@code fdata} 记录的命中长度）；</li>
     *   <li>每个目标（单位/建筑）每帧留一次血量快照，掉落量就是这一帧实际被扣的血。</li>
     * </ol>
     *
     * <p>结算规则（同帧混有其它伤害时的统一口径）：以当前帧所有命中该目标的敌方弹道的
     * {@code type.damage} 之和作为“可归因份额”——掉落不超过该份额时，说明这一帧基本就是这几条
     * 弹道造成的，直接按整份掉落结算（护甲已经被扣进掉落里，最准）；掉落明显大于该份额时，
     * 说明同帧还有普通炮弹（它们已在子弹层缩放过），只对可归因份额结算，避免二次缩放。
     * 增伤与减伤走同一套公式（减伤时段额为负，表现为回血），并且追加量不会超过本帧掉落、
     * 也不会越过目标的生命区间。
     */
    private static void compensateInstantHits(){
        if(Vars.state == null || !Vars.state.isGame()) return;
        if(enemyTurretDamage == 1f && enemyUnitDamage == 1f
                && playerTurretDamage == 1f && playerUnitDamage == 1f) return;

        instantBeams.clear();
        for(Bullet b : Groups.bullet){
            if(b == null || b.type == null || b.team == null) continue;
            if(isInstantHitType(b.type)) instantBeams.add(b);
        }

        // 建筑：快照每帧都更新，否则倍率启用那一刻 prev 会退回很久以前的值，被误判成巨额伤害
        if(prevBuildingHealth.size > Groups.build.size() + 64) prevBuildingHealth.clear();
        for(Building bd : Groups.build){
            if(bd == null) continue;
            float now = bd.health();
            float prev = prevBuildingHealth.get(bd, -1f);
            prevBuildingHealth.put(bd, now);
            if(prev <= 0f || prev <= now) continue;

            float drop = prev - now;
            if(drop <= 0.5f || !attributeBeam(bd.x, bd.y, bd.block.size * 4f + 4f, bd.team)) continue;
            if(beamMult == 1f) continue;

            float portion = drop <= beamSum + 0.5f ? drop : beamSum;
            applyDelta(bd, portion * (beamMult - 1f), drop);
        }

        // 单位：增伤方向已有 UnitDamageEvent 的精确逐发路径，这里只处理减伤方向，避免重复补
        if(playerUnitDamage == 1f && playerTurretDamage == 1f) return;
        if(prevUnitHealth.size > Groups.unit.size() + 64) prevUnitHealth.clear();
        for(Unit u : Groups.unit){
            if(u == null) continue;
            float now = u.health();
            float prev = prevUnitHealth.get(u.id, -1f);
            prevUnitHealth.put(u.id, now);
            if(prev <= 0f || prev <= now) continue;

            float drop = prev - now;
            if(drop <= 0.5f) continue;
            if(!attributeBeam(u.x, u.y, u.type.hitSize * 0.5f + 6f, u.team)) continue;
            if(beamMult >= 1f) continue;

            float portion = drop <= beamSum + 0.5f ? drop : beamSum;
            applyDelta(u, portion * (beamMult - 1f), drop);
        }
    }

    /** 本帧可归因的弹道份额（各弹道 {@code type.damage} 之和）与按伤害加权的倍率，由 {@link #attributeBeam} 写入。 */
    private static float beamSum, beamMult;

    /**
     * 统计落在 (x, y, radius) 上、且不属于 {@code targetTeam} 的“生成即结算”弹道：
     * 返回 false 表示这一帧没有可归因的敌方弹道，调用方应跳过补偿。
     */
    private static boolean attributeBeam(float x, float y, float radius, Team targetTeam){
        beamSum = 0f;
        float weighted = 0f;
        for(Bullet b : instantBeams){
            if(b.team == targetTeam) continue;      // 自己人的弹道不算
            if(!beamHits(b, x, y, radius)) continue;
            float base = b.type.damage > 0f ? b.type.damage : 1f;
            beamSum += base;
            weighted += base * instantBeamMult(b);
        }
        if(beamSum <= 0f) return false;
        beamMult = weighted / beamSum;
        return true;
    }

    /** 该弹道所属阵营与 owner 类型对应的伤害倍率。 */
    private static float instantBeamMult(Bullet b){
        boolean buildingOwner = b.owner instanceof Building;
        if(b.team == Vars.state.rules.defaultTeam){
            return buildingOwner ? playerTurretDamage : playerUnitDamage;
        }
        return buildingOwner ? enemyTurretDamage : enemyUnitDamage;
    }

    /** 该点（半径 radius 内）是否落在一条“生成即结算”弹道的射线上。 */
    private static boolean beamHits(Bullet b, float x, float y, float radius){
        float angle = b.rotation();
        // collideLaser 会把实际命中长度写进 fdata，没有时退回一个宽松的默认长度
        float len = b.fdata > 0f ? b.fdata : 400f;
        float cos = Mathf.cos(angle), sin = Mathf.sin(angle);
        float dx = x - b.x, dy = y - b.y;
        float along = dx * cos + dy * sin;
        if(along < -4f || along > len + 4f) return false;
        return Math.abs(dy * cos - dx * sin) <= radius;
    }

    /**
     * 追加一份伤害（正）或回血（负）：不超过本帧掉落，也不越过生命区间。
     *
     * <p>回血必须直接写 {@code health()} 而不是 {@code damage(负数)}：{@code Unit.damage} 会走
     * {@code Damage.applyArmor(amount, armor)}，其实现是 {@code max(amount - armor, 0.1 * amount)}
     * —— 对负数来说两个候选值都被压成“负得更少”，实际只回 10% 左右。
     */
    private static void applyDelta(Building bd, float delta, float drop){
        if(delta > 0f){
            bd.damage(Math.min(delta, bd.health()));
        }else if(delta < 0f){
            float heal = Math.min(-delta, Math.min(drop, bd.maxHealth() - bd.health()));
            if(heal > 0f) bd.health(bd.health() + heal);
        }
    }

    /** 追加一份伤害（正）或回血（负）：同上，供单位复用。 */
    private static void applyDelta(Unit unit, float delta, float drop){
        if(delta > 0f){
            unit.damage(Math.min(delta, unit.health()));
        }else if(delta < 0f){
            float heal = Math.min(-delta, Math.min(drop, unit.maxHealth() - unit.health()));
            if(heal > 0f) unit.health(unit.health() + heal);
        }
    }

    /** 是否有任何单位倍率生效（双方），用于跳过每秒兜底扫描。 */
    private static boolean unitBuffActive(){
        return enemyUnitHealth != 1f || enemyUnitDamage != 1f || enemyUnitArmor != 0f
                || difficultyUnitHealth != 1f
                || playerUnitHealth != 1f || playerUnitDamage != 1f;
    }

    /** 是否有任何子弹倍率生效（双方），用于跳过逐帧子弹扫描。 */
    private static boolean bulletBuffActive(){
        return enemyTurretDamage != 1f || enemyUnitDamage != 1f
                || playerTurretDamage != 1f || playerUnitDamage != 1f;
    }

    /**
     * 从 tri-preset 块恢复本局：先让特殊模式标记生效，再按存档里的词条重算静态配置。
     *
     * <p>这里刻意不碰存档里的 {@code state.rules}：波次间隔、spawns、bannedBlocks、迷雾等已经随
     * meta/rules 持久化，重新跑一遍 {@code applyModifiers(state.rules)} 会重复乘算/重复追加。
     */
    private static void restoreSession(Seq<HealthRecord> savedBuildingHealth, Seq<HealthRecord> savedUnitHealth,
                                       int savedBuiltCount, int savedDestroyedCount, int savedAuditMask){
        presetSession = true;
        enteredPlaying = false;
        settlementShown = false;
        runEntries.clear();
        runBuiltCount = Math.max(0, savedBuiltCount);
        runDestroyedCount = Math.max(0, savedDestroyedCount);
        runAuditMask = savedAuditMask | detectAuditMask();

        applyEnemyConfig();

        // 这两步在 applyEnemyConfig 的 resetEnemyBuff 之后设置，避免被复位：
        // 初始核心/资源已经写进存档，不能再跑一次 applyStartingSetup；
        // spawns 也已经按难度放大过，不能再让 RulesLoadEvent 乘一次。
        startingSetupDone = true;
        spawnScaled = true;
        // 读档后的 RulesLoadEvent 会再次追加增援组；存档里的 spawns 已经含它，跳过一次。
        skipNextRulesLoad = true;

        // 先把 maxHealth 按词条恢复，再应用存档里的血量比例；顺序反了会把比例乘到基础上限上。
        restoreLoadedBuildings();
        restoreLoadedUnits();
        applySavedBuildingHealth(savedBuildingHealth);
        applySavedUnitHealth(savedUnitHealth);

        // 词条已经在调用方恢复并 pruneLocks；按恢复后的选择重新拍一份结算快照。
        runEntries.addAll(selectedEntries());
    }

    /**
     * 读档后修复已存在的建筑：{@code maxHealth} 是 transient，不会随存档保存；必须按当前词条重新乘算，
     * 同时保留存档里的 {@code health} 绝对值（残血建筑不会因为读档回满）。
     */
    private static void restoreLoadedBuildings(){
        if(Vars.state == null || Vars.state.rules == null) return;
        if(enemyBlockHealth == 1f && playerBlockHealth == 1f) return;

        java.util.IdentityHashMap<Building, Boolean> seen = new java.util.IdentityHashMap<>();

        for(Building b : Groups.build){
            if(b == null) continue;
            seen.put(b, Boolean.TRUE);
            scaleBuilding(b, true);
        }

        for(Tile t : Vars.world.tiles){
            Building b = t.build;
            if(b == null) continue;
            if(seen.put(b, Boolean.TRUE) != null) continue;
            scaleBuilding(b, true);
        }
    }

    /**
     * 读档后修复已存在的单位：{@code maxHealth / damageMultiplier / armor} 是 transient，不会随存档保存，
     * 必须按当前词条重新乘算；{@code health} 用存档里的绝对值，不能补满。已经带载荷的单位登记进
     * {@code payloadUnits}，避免每秒兜底扫描再塞一次爆炸混合物。
     */
    private static void restoreLoadedUnits(){
        if(Vars.state == null || Vars.state.rules == null) return;

        for(Unit u : Groups.unit){
            if(u == null) continue;
            applyUnitBuff(u, true);
            // 已经带载荷的单位不能再塞一次；没带的留给下一次每秒扫描补一次（applyPayloadBuff 自己会登记）
            if(enemyBlastPayload && u.team == Vars.state.rules.waveTeam
                    && u.stack != null && u.stack.item == Items.blastCompound && u.stack.amount > 0){
                payloadUnits.add(u.id);
            }
        }
    }

    /** 一条读档血量记录：建筑用中心格 packed pos，单位用 unit id；ratio 为 health / maxHealth。 */
    private static final class HealthRecord{
        final int id;
        final float ratio;

        HealthRecord(int id, float ratio){
            this.id = id;
            this.ratio = ratio;
        }
    }

    /** 安全的血量比例；上限无效时返回 -1，调用方跳过该实体。 */
    private static float healthRatio(Building build){
        if(build == null || build.maxHealth() <= 0f) return -1f;
        return Mathf.clamp(build.health() / build.maxHealth(), 0f, 1f);
    }

    private static float healthRatio(Unit unit){
        if(unit == null || unit.maxHealth() <= 0f) return -1f;
        return Mathf.clamp(unit.health() / unit.maxHealth(), 0f, 1f);
    }

    /** 收集所有被当前词条改过最大生命的建筑；Groups.build 与瓦片两路都扫，按实体去重。 */
    private static Seq<HealthRecord> collectBuffedBuildingHealth(){
        Seq<HealthRecord> out = new Seq<>();
        if(Vars.world == null) return out;

        java.util.IdentityHashMap<Building, Boolean> seen = new java.util.IdentityHashMap<>();

        for(Building b : Groups.build){
            if(b == null) continue;
            seen.put(b, Boolean.TRUE);
            addBuildingHealth(b, out);
        }

        for(Tile t : Vars.world.tiles){
            Building b = t.build;
            if(b == null) continue;
            if(seen.put(b, Boolean.TRUE) != null) continue;
            addBuildingHealth(b, out);
        }
        return out;
    }

    private static void addBuildingHealth(Building build, Seq<HealthRecord> out){
        if(build == null || build.tile == null) return;
        if(blockMultiplier(build.team) == 1f) return;

        float ratio = healthRatio(build);
        if(ratio >= 0f) out.add(new HealthRecord(build.tile.pos(), ratio));
    }

    /** 收集所有最大生命被词条改过的单位。 */
    private static Seq<HealthRecord> collectBuffedUnitHealth(){
        Seq<HealthRecord> out = new Seq<>();
        if(Vars.state == null || Vars.state.rules == null) return out;

        for(Unit u : Groups.unit){
            if(u == null || unitHealthMultiplier(u) == 1f) continue;
            float ratio = healthRatio(u);
            if(ratio >= 0f) out.add(new HealthRecord(u.id, ratio));
        }
        return out;
    }

    private static Seq<HealthRecord> readHealthRecords(DataInput stream) throws IOException{
        int count = stream.readInt();
        if(count < 0 || count > 20_000_000){
            throw new IOException("Invalid tri-preset health record count: " + count);
        }

        Seq<HealthRecord> out = new Seq<>();
        for(int i = 0; i < count; i++){
            int id = stream.readInt();
            float ratio = stream.readFloat();
            if(Float.isNaN(ratio) || Float.isInfinite(ratio)) continue;
            out.add(new HealthRecord(id, ratio));
        }
        return out;
    }

    /** 在 maxHealth 已恢复后按比例写回建筑血量；找不到实体（例如地图变化）直接跳过。 */
    private static void applySavedBuildingHealth(Seq<HealthRecord> records){
        if(records == null || records.isEmpty() || Vars.world == null) return;

        for(HealthRecord r : records){
            Building b = Vars.world.build(r.id);
            if(b == null || b.maxHealth() <= 0f) continue;
            b.health(Mathf.clamp(r.ratio, 0f, 1f) * b.maxHealth());
        }
    }

    /** 在 maxHealth 已恢复后按 id 找回单位并写回血量比例。 */
    private static void applySavedUnitHealth(Seq<HealthRecord> records){
        if(records == null || records.isEmpty()) return;

        java.util.HashMap<Integer, Unit> byId = new java.util.HashMap<>();
        for(Unit u : Groups.unit){
            if(u != null) byId.put(u.id, u);
        }

        for(HealthRecord r : records){
            Unit u = byId.get(r.id);
            if(u == null || u.maxHealth() <= 0f) continue;
            u.health(Mathf.clamp(r.ratio, 0f, 1f) * u.maxHealth());
        }
    }

    /**
     * 原版 {@code SaveVersion} 的自定义存档块：记录特殊模式标记、词条选择，
     * v2 还记录强化建筑/单位的当前血量比例，v3 记录结算用的本局建造/击毁建筑计数与审计命中位。
     *
     * <p>用 {@link Category#key} 而不是类别下标保存，增删词条组时旧存档不会整体错位；
     * 读档时找不到的 key 直接忽略，越界的选项按下标非法处理为未选。
     */
    private static final class PresetChunk implements CustomChunk{
        @Override
        public void write(DataOutput stream) throws IOException{
            stream.writeInt(PRESET_SAVE_VERSION);
            stream.writeInt(categories.size);
            for(Category c : categories){
                stream.writeUTF(c.key);
                stream.writeInt(c.selected);
            }

            Seq<HealthRecord> buildingHealth = collectBuffedBuildingHealth();
            stream.writeInt(buildingHealth.size);
            for(HealthRecord r : buildingHealth){
                stream.writeInt(r.id);
                stream.writeFloat(r.ratio);
            }

            Seq<HealthRecord> unitHealth = collectBuffedUnitHealth();
            stream.writeInt(unitHealth.size);
            for(HealthRecord r : unitHealth){
                stream.writeInt(r.id);
                stream.writeFloat(r.ratio);
            }

            // v3：本局建造/击毁建筑计数与软性反作弊命中位（与当前环境合并后再保存）。
            stream.writeInt(runBuiltCount);
            stream.writeInt(runDestroyedCount);
            stream.writeInt(runAuditMask | detectAuditMask());
        }

        @Override
        public void read(DataInput stream) throws IOException{
            int version = stream.readInt();
            if(version < 1 || version > PRESET_SAVE_VERSION){
                throw new IOException("Unsupported tri-preset chunk version: " + version);
            }

            int count = stream.readInt();
            if(count < 0 || count > 4096){
                throw new IOException("Invalid tri-preset category count: " + count);
            }

            for(Category c : categories) c.selected = -1;
            for(int i = 0; i < count; i++){
                String key = stream.readUTF();
                int selected = stream.readInt();
                Category c = byKey(key);
                if(c == null) continue;
                c.selected = selected >= 0 && selected < c.options.size ? selected : -1;
            }

            // v1 只存词条选择，没有血量记录；v2 才有下面两个区段。
            Seq<HealthRecord> buildingHealth = new Seq<>();
            Seq<HealthRecord> unitHealth = new Seq<>();
            if(version >= 2){
                buildingHealth = readHealthRecords(stream);
                unitHealth = readHealthRecords(stream);
            }

            // v3 追加本局统计与审计命中位；旧版本按 0 与当前环境重新检测处理。
            int builtCount = 0, destroyedCount = 0, auditMask = 0;
            if(version >= 3){
                builtCount = stream.readInt();
                destroyedCount = stream.readInt();
                auditMask = stream.readInt();
            }

            pruneLocks();
            restoreSession(buildingHealth, unitHealth, builtCount, destroyedCount, auditMask);
        }

        @Override
        public boolean shouldWrite(){
            return presetSession;
        }
    }

    /** 清空强化 / 削弱配置（1f / 0f 表示不生效），并丢弃各类去重标记。 */
    private static void resetEnemyBuff(){
        enemyUnitHealth = 1f;
        enemyUnitDamage = 1f;
        enemyUnitArmor = 0f;
        enemyBlockHealth = 1f;
        enemyTurretDamage = 1f;
        playerUnitHealth = 1f;
        playerUnitDamage = 1f;
        playerBlockHealth = 1f;
        playerTurretDamage = 1f;
        difficultyUnitHealth = 1f;
        difficultySpawn = 1f;
        spawnScaled = false;
        reinforceEnabled = false;
        launchPadsDisabled = false;
        recipesLockedByResearch = false;
        factoryStackingDisabled = false;
        enemyOverclock = false;
        enemyBlastPayload = false;
        playerSapped = false;
        vanguardTier = -1;
        coreSwapTier = -1;
        startingSetupDone = false;
        skipNextRulesLoad = false;
        // 支链核心的部署开关是方块上的静态标记，离开本模式必须放开，否则会影响其它对局
        TriMoreCore.deploymentDisabled = false;
        syncFactorySwitches(); // 回到“全部放开 / 可堆叠”，不影响本模式之外的对局
        buffedUnits.clear();
        payloadUnits.clear();
        scaledBullets.clear();
        prevBuildingHealth.clear();
        prevUnitHealth.clear();
        instantBeams.clear();
    }
}
