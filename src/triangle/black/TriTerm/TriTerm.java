package triangle.black.TriTerm;

import arc.Core;
import arc.Events;
import arc.struct.Seq;
import arc.util.Time;
import mindustry.Vars;
import mindustry.game.EventType.BlockBuildEndEvent;
import mindustry.game.EventType.BlockDestroyEvent;
import mindustry.game.EventType.ClientLoadEvent;
import mindustry.game.EventType.Trigger;
import mindustry.game.EventType.WorldLoadEvent;

/**
 * TriTerm 的入口与全局状态。
 *
 * <p>Linux 风格的自动登录终端：调试模式登录 {@code TriSelf}（root），
 * 默认模式登录玩家多人名称（未设置时为 {@code someone}）。两种模式都没有密码或登录提示。
 * 终端开关是原生 KeyBind（默认 F7），在「设置 → 控制」中修改；三角设置页另有
 * “修饰键 + 触发键”热键（默认 Ctrl+Alt，终端备份键 F8）。Ctrl+Alt+左键由输入处理器抢先消费，
 * 把光标下的方块、单位、地块或 UI 存为 {@code @} 引用，原生游戏收不到这次点击。
 * 终端在游戏内外都可打开，写操作仍只在调试模式 + root 下允许。
 */
public class TriTerm{

    /** 时间倍率（{@code /sys/timescale}）。 */
    public static float timescale = 1f;

    private static TriTermWindow window;
    private static boolean initialized = false;
    private static boolean clearRequested = false;
    private static boolean closeRequested = false;

    private TriTerm(){}

    public static void init(){
        if(initialized) return;
        initialized = true;
        // v1.2.1：移除旧版可关闭自动登录 / root 密码设置，终端始终自动登录。
        Core.settings.remove("tri.term.autoLogin");
        Core.settings.remove("tri.term.password");
        // 终端快捷键迁到原生 KeyBind；旧三角设置页的字符串键不再使用。
        Core.settings.remove("tri.term.hotkey");
        TriTermKeybinds.init();
        TriTermRef.registerInput();
        Events.run(Trigger.update, TriTerm::update);
        Events.on(ClientLoadEvent.class, e -> {
            TriTermRef.registerInput();
            TriTermAcl.init();
        });
        Events.on(WorldLoadEvent.class, e -> {
            TriTermRef.registerInput();
            TriTermAcl.onWorldLoad();
        });
        Events.on(BlockBuildEndEvent.class, e -> {
            if(!e.breaking && e.tile != null && e.tile.build != null){
                TriTermAcl.noteBuild(e.tile.build);
            }
        });
        Events.on(BlockDestroyEvent.class, e -> {
            if(e.tile != null && e.tile.build != null){
                TriTermAcl.forgetBuild(e.tile.build);
            }
        });
        // 开发自检：-Dtri.term.test=true 时启动后直接打开终端，便于无键鼠验证 UI
        if(Boolean.getBoolean("tri.term.test")){
            Events.on(ClientLoadEvent.class, e -> {
                // 无键鼠自检：跑一遍核心命令，确认解析/调度/虚拟文件系统可用
                TriTermSession test = new TriTermSession();
                test.setUser(TriTermSession.ROOT_USER);
                arc.util.Log.info("[TriTermTest] hotkeys modifier=@ ref=@ open=@ inputRegistered=@",
                    TriTermHotkeys.modifierRaw(), TriTermHotkeys.refRaw(), TriTermHotkeys.openRaw(),
                    TriTermRef.inputRegistered());
                // 自检地图：在菜单背景上放一个传送带，验证 /dev/buildings 的属性读写与 ACL。
                String coord = placeTestBuilding();
                String path = coord.equals("none") ? "/dev/buildings/0,0" : "/dev/buildings/" + coord;
                arc.scene.Element table = firstTable();
                String uiTable = table == null ? "/ui/hud" : TriTermUiTree.pathOf(table);
                Seq<String> cmds = Seq.with(
                    "help", "uname -a", "id", "uptime", "env", "sysctl",
                    "ls /", "ls /proc", "ls /proc/sys/tri", "ls /ui", "cat /world/width", "cat /world/height",
                    "cat /proc/sys/tri/wave", "cat /proc/tri/entities", "cat /etc/passwd",
                    "pwd", "cd /dev", "pwd", "stat /world/0,0",
                    "find /world -type b", "find /content -name *conveyor*",
                    "grep -i wave /proc/sys/tri/wave",
                    "ls " + uiTable, "ls -l " + uiTable, "ls " + uiTable + "/cells", "cat " + uiTable + "/cells/0,0",
                    "cat /ui/hud", "stat /ui/hud", "ls /ui/hud/0",
                    "echo 1.0 > /proc/sys/tri/timescale",
                    "echo nope > /etc/group",
                    "echo hello", "history", "journalctl -n 3", "pgrep conveyor",
                    "systemctl status tri-wave.service", "getfacl /dev/buildings",
                    "ls -l /dev/buildings", "ls " + path,
                    "@ " + path, "@", "cat @/health", "ls @",
                    "echo 0.5 > @/health", "cat @/health", "chmod u+w @",
                    "@ " + uiTable, "ls @", "@ -p", "@ -c", "@",
                    "cat " + path + "/health", "echo 100 > " + path + "/health",
                    "echo --raw 99999 > " + path + "/health", "yes",
                    "chmod u+w " + path, "chmod u:someone+rwx " + path, "getfacl " + path,
                    "setfacl -m u:someone:rw " + path, "getfacl " + path,
                    "chmod u+x /dev/buildings", "chmod 755 /dev/buildings", "sudo ls /"
                );
                for(String cmd : cmds){
                    TriTermDispatch.Result r = TriTermDispatch.exec(test, cmd);
                    String out = r.output == null ? "" : r.output.replace("\n", " | ");
                    if(out.length() > 220) out = out.substring(0, 220) + "...";
                    arc.util.Log.info("[TriTermTest] @ -> @ : @", cmd, r.code, out);
                }
                TriTermSession guest = new TriTermSession();
                TriTermDispatch.Result denied = TriTermDispatch.exec(guest, "echo 999 > /proc/sys/tri/wave");
                arc.util.Log.info("[TriTermTest] guest-write -> @ : @", denied.code,
                    denied.output == null ? "" : denied.output.replace("\n", " | "));

                TriTermSession someone = new TriTermSession();
                someone.setUser("someone");
                someone.teamOverride = mindustry.game.Team.blue;
                TriTermDispatch.exec(test, "setfacl -b " + path);
                TriTermDispatch.Result beforeAcl = TriTermDispatch.exec(someone, "echo false > " + path + "/enabled");
                arc.util.Log.info("[TriTermTest] someone-before-acl -> @ : @", beforeAcl.code,
                    beforeAcl.output == null ? "" : beforeAcl.output.replace("\n", " | "));
                TriTermDispatch.exec(test, "setfacl -m u:someone:rw " + path);
                TriTermDispatch.Result afterAcl = TriTermDispatch.exec(someone, "echo false > " + path + "/enabled");
                arc.util.Log.info("[TriTermTest] someone-rw -> @ : @", afterAcl.code,
                    afterAcl.output == null ? "" : afterAcl.output.replace("\n", " | "));
                TriTermDispatch.exec(test, "setfacl -m u:someone:rwx " + path);
                TriTermDispatch.Result afterAclX = TriTermDispatch.exec(someone, "echo false > " + path + "/enabled");
                arc.util.Log.info("[TriTermTest] someone-rwx -> @ : @", afterAclX.code,
                    afterAclX.output == null ? "" : afterAclX.output.replace("\n", " | "));
                arc.util.Log.info("[TriTermTest] legacy block=@ item=@ unit=@",
                    Vars.content.getByName(mindustry.ctype.ContentType.block, "三角三边技术-base"),
                    Vars.content.getByName(mindustry.ctype.ContentType.item, "三角三边技术-投影基质"),
                    Vars.content.getByName(mindustry.ctype.ContentType.unit, "三角三边技术-effectors"));
                ensureWindow();
                window.show();
                arc.util.Log.info("[TriTermTest] window user=@ root=@ visible=@ parentIsSceneRoot=@",
                    window.session.user, window.session.isRoot(), window.visible(),
                    window.rootElement().parent == Core.scene.root);
                try{
                    for(mindustry.ui.dialogs.SettingsMenuDialog.SettingsCategory category : Vars.ui.settings.getCategories()){
                        if(Core.bundle.get("triSettings").equals(category.name)){
                            category.builder.get(category.table);
                            category.table.rebuild();
                            arc.util.Log.info("[TriTermTest] settings tri cells=@", category.table.getCells().size);
                        }
                    }
                }catch(Throwable t){
                    arc.util.Log.err("[TriTermTest] settings tri failed", t);
                }
            });
        }
    }

    /** 自检用：在菜单/测试世界里找一块空地放传送带，返回 "x,y"；失败返回 none。 */
    private static String placeTestBuilding(){
        try{
            int w = Math.min(Vars.world.width(), 30);
            int h = Math.min(Vars.world.height(), 30);
            for(int y = 0; y < h; y++){
                for(int x = 0; x < w; x++){
                    mindustry.world.Tile t = Vars.world.tile(x, y);
                    if(t != null && t.block() != null && t.block().isAir()){
                        t.setBlock(mindustry.content.Blocks.conveyor, mindustry.game.Team.sharded, 0);
                        return x + "," + y;
                    }
                }
            }
        }catch(Throwable ignored){
        }
        return "none";
    }

    /** 自检用：广度找第一个 Table，验证 cells 目录。 */
    private static arc.scene.Element firstTable(){
        for(arc.scene.Element e : TriTermUiTree.walk(4000)){
            if(e instanceof arc.scene.ui.layout.Table && !TriTermUiTree.self(e)) return e;
        }
        return null;
    }

    public static void requestClear(){
        clearRequested = true;
    }

    public static void requestClose(){
        closeRequested = true;
    }

    static boolean consumeClear(){
        boolean v = clearRequested;
        clearRequested = false;
        return v;
    }

    static boolean consumeClose(){
        boolean v = closeRequested;
        closeRequested = false;
        return v;
    }

    private static void update(){
        if(Core.scene == null) return;

        // Ctrl+Alt+左键：输入处理器已消费点击，这里只负责把结果打印到终端/提示。
        String clicked = TriTermRef.consumePending();
        if(clicked != null) notifyPick(clicked);

        // 键盘形式的 @ 抓取键（备份，默认留空；鼠标左键仍由处理器负责）。
        if(TriTermHotkeys.refTap()){
            String picked = TriTermRef.captureCursor();
            if(picked != null) notifyPick(picked);
        }

        // 原生 KeyBind（默认 F7）与三角设置页热键（默认 Ctrl+Alt+F8）并存。
        if((Core.input.keyTap(TriTermKeybinds.toggle) || TriTermHotkeys.openTap())
            && (window == null || !window.inputFocused())){
            ensureWindow();
            window.toggle();
        }

        if(window != null){
            window.update();
        }
    }

    private static void notifyPick(String picked){
        String message = "[@] " + picked;
        if(window != null && window.visible()) window.appendSystem("\n" + message + "\n");
        else Vars.ui.showInfoFade(message);
    }

    private static void ensureWindow(){
        if(window == null) window = new TriTermWindow();
    }

    /** 应用时间倍率；{@code 1.0} 为原速。 */
    public static void applyTimescale(){
        Time.setDeltaProvider(() -> 1000f / 60f * timescale);
    }

    /** 供窗口在隐藏时保存位置。 */
    public static void saveBounds(float x, float y, float w, float h){
        Core.settings.put("tri.term.x", x);
        Core.settings.put("tri.term.y", y);
        Core.settings.put("tri.term.w", w);
        Core.settings.put("tri.term.h", h);
    }

    public static TriTermWindow window(){
        return window;
    }
}
