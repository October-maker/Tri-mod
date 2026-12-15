package triangle.black.TriTerm;

import arc.Core;
import arc.files.Fi;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import mindustry.Vars;
import mindustry.core.World;
import mindustry.game.Rules;
import mindustry.gen.Building;
import mindustry.gen.Entityc;
import mindustry.gen.Groups;
import mindustry.gen.Unit;
import mindustry.io.SaveIO;
import mindustry.io.SaveMeta;
import mindustry.io.SaveOptions;
import mindustry.world.Tile;
import mindustry.world.Tiles;
import mindustry.world.WorldContext;

/**
 * {@code /worlds} 挂载：把磁盘上的存档当成只读归档暴露给终端。
 *
 * <p>为什么需要确认：读取存档里的方块/单位必须真正跑一遍存档解析流程，等于把一份“死”的存档
 * 临时活化。解析在隔离的 {@link World} 上完成，结束时会还原实体组与游戏规则引用，但存档内的
 * 数据补丁仍可能影响当前内容，因此首次访问必须输入 {@code yes}。
 *
 * <p>限制：解析只在主菜单进行（存档解析会改写 {@code Vars.state.rules}，在游戏内解析等于破坏
 * 当前对局）；所有路径只读，写入返回 {@code Read-only file system}。
 */
public class TriTermWorlds{

    public static final String MOUNT = "/worlds";
    /** 临时挂载点：存档要读实例/尺寸时先挂到这里，`/mnt` 本身永远存在且默认为空。 */
    public static final String MNT = "/mnt";

    private static final ObjectMap<String, Archive> cache = new ObjectMap<>();

    /** 当前挂在 /mnt 的存档；同一时刻只允许一个。 */
    private static Archive mounted;

    public static class Archive{
        public final String name;
        public final Fi file;
        public SaveMeta meta;
        public boolean loaded;
        public String error;
        public int width, height;
        public final Seq<Building> buildings = new Seq<>();
        public final Seq<String> buildNames = new Seq<>();
        public final ObjectMap<String, Building> byPos = new ObjectMap<>();
        public final Seq<Unit> units = new Seq<>();
        public final Seq<String> unitNames = new Seq<>();
        public final ObjectMap<String, Unit> byId = new ObjectMap<>();

        Archive(String name, Fi file){
            this.name = name;
            this.file = file;
        }
    }

    /** 路径解析结果：实例根之后的相对路径。 */
    public static class Ref{
        public Archive archive;
        public Object target;
        public String rest;
    }

    private TriTermWorlds(){}

    public static boolean isPath(String path){
        return path != null && (path.equals(MOUNT) || path.startsWith(MOUNT + "/"));
    }

    // ---------------------------------------------------------------- 存档列表

    public static Seq<String> saveNames(){
        Seq<String> out = new Seq<>();
        for(Archive a : archives()){
            out.add(a.name);
        }
        return out;
    }

    public static Seq<Archive> archives(){
        Seq<Archive> out = new Seq<>();
        Fi dir = Vars.saveDirectory == null ? Core.files.local("saves") : Vars.saveDirectory;
        if(dir == null || !dir.exists()) return out;
        for(Fi f : dir.list()){
            if(!f.extEquals("msav")) continue;
            // 0.msav-backup.msav 这类自动备份不是独立存档，排除。
            if(f.name().contains("-backup")) continue;
            String name = f.nameWithoutExtension();
            Archive a = cache.get(name);
            if(a == null || !a.file.absolutePath().equals(f.absolutePath())){
                a = new Archive(name, f);
                cache.put(name, a);
            }
            out.add(a);
        }
        out.sort((x, y) -> x.name.compareToIgnoreCase(y.name));
        return out;
    }

    public static Archive archive(String name){
        for(Archive a : archives()){
            if(a.name.equals(name)) return a;
        }
        return null;
    }

    /** 首次读取实例/尺寸时返回需要挂载的存档名，否则 null。 */
    public static String gate(String path){
        if(!isPath(path)) return null;
        String name = saveName(path);
        if(name == null) return null;
        Archive a = archive(name);
        if(a == null || a.loaded) return null;
        String rest = path.substring((MOUNT + "/" + name).length());
        if(rest.equals("/size") || rest.equals("/map")) return name;
        if(rest.startsWith("/buildings") || rest.startsWith("/units")) return name;
        return null;
    }

    /**
     * 读一个还没活化的存档时调用：弹 yes 提示，确认后活化、挂到 /mnt，再自动重跑原命令。
     * 若 /mnt 已被别的存档占用，先弹一次“是否替换”的 yes，替换后再走活化提示（共两次 yes）。
     */
    public static TriTermDispatch.Result autoMount(TriTermSession session, String name){
        Archive a = archive(name);
        if(a == null) return TriTermDispatch.result("mount: /worlds/" + name + ": No such save", 1);

        if(mounted != null && !mounted.name.equals(name)){
            String prompt = "[mnt] /mnt 当前挂着 \"" + mounted.name + "\"。\n"
                + "  要卸载它并挂载 \"" + name + "\" 吗？";
            TriTermConfirm.ask(session, prompt, () -> {
                umount();
                if(a.loaded){
                    mounted = a;
                    return rerun(session, "[mnt] 已切换到 \"" + name + "\"（此前已活化）：" + summary(a) + "。");
                }
                // 替换只是第一步；真正解析存档仍要单独一次 yes。
                return TriTermDispatch.result(askActivation(session, a), 0);
            });
            return TriTermDispatch.result(prompt + "\n" + TriTermConfirm.tip(), 0);
        }

        if(a.loaded){
            mounted = a;
            return rerun(session, "[mnt] 已挂载 \"" + name + "\"（此前已活化）：" + summary(a) + "。");
        }

        return TriTermDispatch.result(askActivation(session, a), 0);
    }

    /** 活化提示 + yes 确认；确认后活化、挂到 /mnt 并重跑原命令。 */
    private static String askActivation(TriTermSession session, Archive a){
        String prompt = "[mnt] /worlds/" + a.name + "/... 需要先活化并存到 /mnt：\n"
            + (Vars.state.isMenu()
                ? "  将在隔离世界里重放一遍存档解析，结束后还原实体组与规则引用。\n"
                : "  当前正在游戏内：会临时重放该存档并覆盖规则引用，结束后还原；\n  但存档内的数据补丁、模组方块的 created() 副作用仍可能影响当前对局。\n")
            + "  活化后是只读快照，写入一律拒绝。";
        TriTermConfirm.ask(session, prompt, () -> mountAndRerun(session, a, null));
        return prompt + "\n" + TriTermConfirm.tip();
    }

    /** 挂载前的风险说明 + yes 确认；确认后活化并挂到 /mnt。 */
    public static String mountPrompt(TriTermSession session, String name){
        Archive a = archive(name);
        if(a == null) return "mount: /worlds/" + name + ": No such save";
        if(mounted != null){
            return "mount: /mnt 已被 \"" + mounted.name + "\" 占用，先执行 umount /mnt。";
        }
        if(a.loaded){
            mounted = a;
            return "[mnt] 已重新挂载 \"" + name + "\"（此前已活化）：" + summary(a) + "。路径 /mnt。";
        }
        String prompt = "[mnt] 即将把存档 \"" + name + "\" 活化并挂到 /mnt：\n"
            + (Vars.state.isMenu()
                ? "  将在隔离世界里重放一遍存档解析，结束后还原实体组与规则引用。\n"
                : "  当前正在游戏内：会临时重放该存档并覆盖规则引用，结束后还原；\n  但存档内的数据补丁、模组方块的 created() 副作用仍可能影响当前对局。\n")
            + "  挂载后是只读快照，写入一律拒绝。";
        TriTermConfirm.ask(session, prompt, () -> mountNow(a));
        return prompt + "\n" + TriTermConfirm.tip();
    }

    private static TriTermDispatch.Result mountNow(Archive a){
        String err = load(a);
        if(err != null) return TriTermDispatch.result(err, 1);
        mounted = a;
        return TriTermDispatch.result("[mnt] 已挂载 \"" + a.name + "\"：" + summary(a) + "。路径 /mnt，umount /mnt 卸载。", 0);
    }

    /** 活化 + 挂载 + 重跑原命令，把结果拼在提示后面。 */
    private static TriTermDispatch.Result mountAndRerun(TriTermSession session, Archive a, String prefix){
        String err = load(a);
        if(err != null) return TriTermDispatch.result(err, 1);
        mounted = a;
        String header = prefix != null ? prefix : "[mnt] 已挂载 \"" + a.name + "\"：" + summary(a) + "。";
        return rerun(session, header);
    }

    private static TriTermDispatch.Result rerun(TriTermSession session, String header){
        String cmd = TriTermDispatch.currentCommand;
        if(cmd == null || cmd.trim().isEmpty()){
            return TriTermDispatch.result(header, 0);
        }
        TriTermDispatch.Result again = TriTermDispatch.exec(session, cmd);
        String out = again.output == null ? "" : again.output;
        return TriTermDispatch.result(out.isEmpty() ? header : header + "\n" + out, again.code);
    }

    /** 卸载；返回给终端的文案。 */
    public static String umount(){
        if(mounted == null) return "umount: /mnt: not mounted";
        String name = mounted.name;
        mounted = null;
        return "[mnt] 已卸载 \"" + name + "\"。";
    }

    public static Archive mountedArchive(){
        return mounted;
    }

    public static boolean isMntPath(String path){
        return path != null && (path.equals(MNT) || path.startsWith(MNT + "/"));
    }

    /** /mnt 下的相对路径，以 / 开头（根为空串）。 */
    public static String mntSub(String path){
        if(!isMntPath(path)) return "";
        return path.length() <= MNT.length() ? "" : path.substring(MNT.length());
    }

    private static String virtual(String sub){
        return mounted == null ? null : MOUNT + "/" + mounted.name + sub;
    }

    private static String summary(Archive a){
        String size = a.width == 0 ? "?x?" : a.width + "x" + a.height;
        return size + "，方块 " + a.buildings.size + " / 单位 " + a.units.size;
    }

    // ---------------------------------------------------------------- 解析

    private static String load(Archive a){
        if(a.loaded) return null;
        if(!a.file.exists()) return "cat: /worlds/" + a.name + ": No such save";
        try{
            a.meta = SaveIO.getMeta(a.file);
        }catch(Throwable t){
            return "[worlds] 无法读取存档头: " + TriTermProperty.shortMessage(t);
        }
        // 游戏内也允许活化别的存档；唯一拒绝的是“正在玩的这一张”——它的实例在 /dev 里已经能看，
// 重放没有收益，却会把当前对局的实体组整体搬一次，风险不对等。
        if(!Vars.state.isMenu() && Vars.state.map != null && Vars.state.map.file != null
            && Vars.state.map.file.absolutePath().equals(a.file.absolutePath())){
            return "[mnt] 这是当前正在玩的存档，请直接用 /dev 查看；重放它没有收益。";
        }

        World scratch = new World();
        WorldContext context = archiveContext(scratch);
        if(context == null) return "[worlds] 当前版本没有可用的世界上下文，无法解包。";

        Seq<Building> snapBuild = new Seq<>();
        for(Building b : Groups.build) snapBuild.add(b);
        Seq<Unit> snapUnit = new Seq<>();
        for(Unit u : Groups.unit) snapUnit.add(u);
        Seq<Entityc> snapAll = new Seq<>();
        for(Entityc e : Groups.all) snapAll.add(e);
        Seq<mindustry.gen.PowerGraphUpdaterc> snapPower = new Seq<>();
        for(mindustry.gen.PowerGraphUpdaterc p : Groups.powerGraph) snapPower.add(p);
        Rules rules = Vars.state.rules;
        mindustry.maps.Map map = Vars.state.map;
        // 模组方块在 created() 里常用 Vars.world 找格子（例如油污 puddle），
        // 解包期间把 Vars.world 指向隔离世界，结束再换回来。
        World previousWorld = Vars.world;
        Vars.world = scratch;

        try{
            SaveIO.load(a.file, context);
            a.width = scratch.width();
            a.height = scratch.height();

            Tiles tiles = scratch.tiles;
            if(tiles != null){
                for(Tile t : tiles){
                    if(t == null || t.build == null) continue;
                    Building build = t.build;
                    a.buildings.add(build);
                    // 同一格可能叠着多个建筑（例如堆叠 MRF），用 #2 #3 区分。
                    String key = t.x + "," + t.y;
                    if(a.byPos.containsKey(key)){
                        int k = 2;
                        while(a.byPos.containsKey(key + "#" + k)) k++;
                        key = key + "#" + k;
                    }
                    a.byPos.put(key, build);
                    a.buildNames.add(key);
                }
            }
            for(Unit u : Groups.unit){
                boolean known = false;
                for(Unit s : snapUnit){
                    if(s == u){ known = true; break; }
                }
                if(known) continue;
                a.units.add(u);
                String key = (u.type == null ? "unit" : u.type.name) + "-" + u.id;
                a.byId.put(key, u);
                a.unitNames.add(key);
            }
            a.loaded = true;
            a.error = null;
            return null;
        }catch(Throwable t){
            arc.util.Log.err("[worlds] load failed: " + a.name, t);
            a.error = rootCause(t);
            return "[worlds] 解包失败: " + a.error;
        }finally{
            // 先在隔离世界的坐标系里拆掉这次解包产生的实体（Puddle 之类按
            // Vars.world.width 计算索引，必须趁 Vars.world 还指向 scratch 时移除），
            // 再切回原世界恢复实体组，避免污染主菜单。
            if(Vars.world == scratch){
                Seq<Entityc> extra = new Seq<>();
                for(Entityc e : Groups.all){
                    if(!snapAll.contains(e, true)) extra.add(e);
                }
                for(Entityc e : extra){
                    try{
                        e.remove();
                    }catch(Throwable ignored){
                    }
                }
                // 只拆这次解包产生的建筑/单位，原世界的实体保持不动，
                // 等切回原世界后再统一恢复。
                Seq<Building> extraBuild = new Seq<>();
                for(Building b : Groups.build){
                    if(!snapBuild.contains(b, true)) extraBuild.add(b);
                }
                for(Building b : extraBuild){
                    try{
                        b.remove();
                    }catch(Throwable ignored){
                    }
                }
                Seq<Unit> extraUnit = new Seq<>();
                for(Unit u : Groups.unit){
                    if(!snapUnit.contains(u, true)) extraUnit.add(u);
                }
                for(Unit u : extraUnit){
                    try{
                        u.remove();
                    }catch(Throwable ignored){
                    }
                }
            }
            Vars.world = previousWorld;
            Groups.build.clear();
            for(Building b : snapBuild) Groups.build.add(b);
            Groups.unit.clear();
            for(Unit u : snapUnit) Groups.unit.add(u);
            Groups.all.clear();
            for(Entityc e : snapAll) Groups.all.add(e);
            Groups.powerGraph.clear();
            for(mindustry.gen.PowerGraphUpdaterc p : snapPower) Groups.powerGraph.add(p);
            Vars.state.rules = rules;
            Vars.state.map = map;
        }
    }

    /**
     * 用当前模组把存档重写到另一个文件（pacman 重写 .msav 用）。
     *
     * <p>在隔离的 {@link World} 与全新 {@link mindustry.core.GameState} 里加载原存档，
     * 再用 {@link SaveIO#write(Fi, SaveOptions)} 写到 {@code target}；调用方负责先备份、
     * 校验 target 并替换原文件。结束后还原 {@code Vars.state}/{@code Vars.world} 与实体组。
     *
     * @return null 表示成功，否则为可展示的错误原因
     */
    public static String rewrite(Fi file, Fi target, SaveOptions options){
        if(!file.exists()) return "No such save: " + file.name();
        World scratch = new World();
        WorldContext context = archiveContext(scratch);
        if(context == null) return "当前版本没有可用的世界上下文，无法重写。";

        Seq<Building> snapBuild = new Seq<>();
        for(Building b : Groups.build) snapBuild.add(b);
        Seq<Unit> snapUnit = new Seq<>();
        for(Unit u : Groups.unit) snapUnit.add(u);
        Seq<Entityc> snapAll = new Seq<>();
        for(Entityc e : Groups.all) snapAll.add(e);
        Seq<mindustry.gen.PowerGraphUpdaterc> snapPower = new Seq<>();
        for(mindustry.gen.PowerGraphUpdaterc p : Groups.powerGraph) snapPower.add(p);

        mindustry.core.GameState oldState = Vars.state;
        World oldWorld = Vars.world;
        Vars.state = new mindustry.core.GameState();
        Vars.world = scratch;
        try{
            SaveIO.load(file, context);
            SaveIO.write(target, options);
            return null;
        }catch(Throwable t){
            arc.util.Log.err("[worlds] rewrite failed: " + file.name(), t);
            return rootCause(t);
        }finally{
            if(Vars.world == scratch){
                Seq<Entityc> extra = new Seq<>();
                for(Entityc e : Groups.all){
                    if(!snapAll.contains(e, true)) extra.add(e);
                }
                for(Entityc e : extra){
                    try{
                        e.remove();
                    }catch(Throwable ignored){
                    }
                }
                Seq<Building> extraBuild = new Seq<>();
                for(Building b : Groups.build){
                    if(!snapBuild.contains(b, true)) extraBuild.add(b);
                }
                for(Building b : extraBuild){
                    try{
                        b.remove();
                    }catch(Throwable ignored){
                    }
                }
                Seq<Unit> extraUnit = new Seq<>();
                for(Unit u : Groups.unit){
                    if(!snapUnit.contains(u, true)) extraUnit.add(u);
                }
                for(Unit u : extraUnit){
                    try{
                        u.remove();
                    }catch(Throwable ignored){
                    }
                }
            }
            Vars.world = oldWorld;
            Vars.state = oldState;
            Groups.build.clear();
            for(Building b : snapBuild) Groups.build.add(b);
            Groups.unit.clear();
            for(Unit u : snapUnit) Groups.unit.add(u);
            Groups.all.clear();
            for(Entityc e : snapAll) Groups.all.add(e);
            Groups.powerGraph.clear();
            for(mindustry.gen.PowerGraphUpdaterc p : snapPower) Groups.powerGraph.add(p);
        }
    }

    /**
     * 自建世界上下文：只负责造瓦片，begin/end 完全空转。
     *
     * <p>原版 {@code World$Context.end()} 会 {@code world.endMapLoad()}，进而触发
     * {@code WorldLoadEvent}、{@code AsyncCore}/{@code PhysicsProcess} 初始化（它们读的是
     * {@code Vars.world}），在解包一份“死”存档时既没必要也会污染当前进程。这里把副作用去掉，
     * 存档只落到隔离的 {@code scratch} 世界里。
     */
    public static WorldContext archiveContext(World scratch){
        try{
            scratch.tiles = new Tiles(1, 1);
        }catch(Throwable t){
            return null;
        }
        return new WorldContext(){
            @Override
            public Tile tile(int position){
                if(scratch.tiles == null || position < 0) return null;
                int w = scratch.width();
                if(w <= 0) return null;
                if(position >= scratch.tiles.width * scratch.tiles.height){
                    // 存档里偶尔出现超出头部声明尺寸的位置（多为旧版本/模组存档），
                    // 按需加高而不是直接抛 IndexOutOfBounds；宽度保持不变，
                    // 因为 Tile.array() 依赖宽度，改宽会让已有索引全部错位。
                    grow(scratch, w, position / w + 1);
                }
                return scratch.tiles.geti(position);
            }

            @Override
            public void resize(int width, int height){
                // 不用 World.resize：它会 clearBuildings()（连带 Groups.all.clear()），
                // 在主菜单里清实体组会让原世界的 Puddle 按错误宽度重算索引而崩。
                scratch.tiles = new Tiles(Math.max(1, width), Math.max(1, height));
            }

            @Override
            public Tile create(int x, int y, int floor, int overlay, int wall){
                // 存档头里的尺寸不总是可靠；但 World.resize 会清空已有瓦片，
                // 所以这里用保留内容的扩容，避免把已经读进来的地图抹掉。
                grow(scratch, x + 1, y + 1);
                Tile tile = new Tile(x, y, floor, overlay, wall);
                scratch.tiles.set(x, y, tile);
                return tile;
            }

            @Override
            public boolean isGenerating(){
                return false;
            }

            @Override
            public void begin(){
            }

            @Override
            public void end(){
            }
        };
    }

    /**
     * 保留内容的扩容：{@code World.resize} 会 {@code clearBuildings()} 并重新分配 {@code Tiles}，
     * 在解包中途调用会把已读进来的地图抹掉，所以这里自己搬家。
     */
    private static void grow(World world, int needWidth, int needHeight){
        Tiles old = world.tiles;
        int ow = old == null ? 0 : old.width;
        int oh = old == null ? 0 : old.height;
        int nw = Math.max(ow, needWidth), nh = Math.max(oh, needHeight);
        if(old != null && nw == ow && nh == oh) return;
        Tiles next = new Tiles(nw, nh);
        for(int y = 0; y < oh; y++){
            for(int x = 0; x < ow; x++){
                Tile t = old.geti(x + y * ow);
                if(t != null) next.set(x, y, t);
            }
        }
        world.tiles = next;
    }

    /** 取最内层异常，避免只看到外层 “Error reading region”。 */
    private static String rootCause(Throwable t){
        Throwable cur = t;
        int guard = 0;
        while(cur.getCause() != null && guard++ < 8){
            cur = cur.getCause();
        }
        String message = cur.getMessage() == null ? "" : cur.getMessage();
        return cur.getClass().getSimpleName() + (message.isEmpty() ? "" : ": " + message);
    }

    // ---------------------------------------------------------------- 路径

    public static String saveName(String path){
        if(!isPath(path) || path.equals(MOUNT)) return null;
        String rest = path.substring(MOUNT.length() + 1);
        int slash = rest.indexOf('/');
        return slash < 0 ? rest : rest.substring(0, slash);
    }

    /** {@code /worlds/<name>} 下的相对路径（以 / 开头，根为空串）。 */
    public static String sub(String path){
        String name = saveName(path);
        if(name == null) return "";
        String prefix = MOUNT + "/" + name;
        return path.length() <= prefix.length() ? "" : path.substring(prefix.length());
    }

    /** 解析实例节点：buildings/<x,y> 或 units/<id>，其余返回 null。 */
    public static Ref ref(String path){
        Archive a = archive(saveName(path));
        if(a == null) return null;
        String rest = sub(path);
        Ref ref = new Ref();
        ref.archive = a;
        if(rest.startsWith("/buildings/")){
            String after = rest.substring("/buildings/".length());
            int slash = after.indexOf('/');
            String key = slash < 0 ? after : after.substring(0, slash);
            ref.target = a.byPos.get(key);
            ref.rest = slash < 0 ? "" : after.substring(slash + 1);
            return ref.target == null ? null : ref;
        }
        if(rest.startsWith("/units/")){
            String after = rest.substring("/units/".length());
            int slash = after.indexOf('/');
            String key = slash < 0 ? after : after.substring(0, slash);
            ref.target = a.byId.get(key);
            ref.rest = slash < 0 ? "" : after.substring(slash + 1);
            return ref.target == null ? null : ref;
        }
        return null;
    }

    // ---------------------------------------------------------------- 目录/文件

    public static boolean isDir(String path){
        if(!isPath(path)) return false;
        if(path.equals(MOUNT)) return true;
        String name = saveName(path);
        Archive a = archive(name);
        if(a == null) return false;
        String rest = sub(path);
        if(rest.isEmpty()) return true;
        if(rest.equals("/buildings") || rest.equals("/units")) return true;
        Ref ref = ref(path);
        if(ref != null) return TriTermInstance.isDir(ref.target, ref.rest);
        return false;
    }

    public static boolean exists(String path){
        if(!isPath(path)) return false;
        if(path.equals(MOUNT)) return true;
        Archive a = archive(saveName(path));
        if(a == null) return false;
        String rest = sub(path);
        if(rest.isEmpty()) return true;
        if(rest.equals("/map") || rest.equals("/wave") || rest.equals("/size") || rest.equals("/version") || rest.equals("/loaded")){
            return true;
        }
        if(rest.equals("/buildings") || rest.equals("/units")) return true;
        // 未活化前只保证结构存在，真实节点在激活后再校验。
        if(rest.startsWith("/buildings/") || rest.startsWith("/units/")) return true;
        Ref ref = ref(path);
        return ref != null && TriTermInstance.exists(ref.target, ref.rest);
    }

    public static Seq<String> list(String path){
        Seq<String> out = new Seq<>();
        if(path.equals(MOUNT)){
            out.addAll(saveNames());
            return out;
        }
        Archive a = archive(saveName(path));
        if(a == null) return out;
        String rest = sub(path);
        if(rest.isEmpty()){
            out.addAll("wave", "version", "loaded");
            if(a.loaded) out.addAll("map", "size", "buildings", "units");
            return out;
        }
        if(rest.equals("/buildings")){
            int count = 0;
            for(int i = 0; i < a.buildings.size; i++){
                if(count++ >= 400) break;
                out.add(i < a.buildNames.size ? a.buildNames.get(i) : a.buildings.get(i).tile.x + "," + a.buildings.get(i).tile.y);
            }
            return out;
        }
        if(rest.equals("/units")){
            int count = 0;
            for(int i = 0; i < a.units.size; i++){
                if(count++ >= 400) break;
                out.add(i < a.unitNames.size ? a.unitNames.get(i) : "unit-" + a.units.get(i).id);
            }
            return out;
        }
        Ref ref = ref(path);
        if(ref != null) out.addAll(TriTermInstance.list(ref.target, ref.rest));
        return out;
    }

    public static String read(String path){
        Archive a = archive(saveName(path));
        if(a == null) return "cat: " + path + ": No such save";
        String rest = sub(path);
        if(rest.isEmpty()) return "cat: " + path + ": Is a directory";
        if(rest.equals("/map")) return a.meta == null || a.meta.map == null ? "(unknown)" : a.meta.map.name();
        if(rest.equals("/wave")) return a.meta == null ? "0" : Integer.toString(a.meta.wave);
        if(rest.equals("/size")){
            int w = a.width, h = a.height;
            if(w == 0 && a.meta != null && a.meta.map != null){
                w = a.meta.map.width;
                h = a.meta.map.height;
            }
            return (w == 0 ? "?" : Integer.toString(w)) + "x" + (h == 0 ? "?" : Integer.toString(h));
        }
        if(rest.equals("/version")) return a.meta == null ? "(unknown)" : Integer.toString(a.meta.version);
        if(rest.equals("/loaded")) return a.loaded ? "true" : "false";
        Ref ref = ref(path);
        if(ref == null) return "cat: " + path + ": No such file or directory";
        if(TriTermInstance.isDir(ref.target, ref.rest)) return "cat: " + path + ": Is a directory";
        String value = TriTermInstance.read(ref.target, ref.rest);
        return value == null ? "cat: " + path + ": No such file or directory" : value;
    }
}