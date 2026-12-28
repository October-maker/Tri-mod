package triangle.black.TriTerm;

import arc.Core;
import arc.input.InputProcessor;
import arc.input.KeyCode;
import arc.math.geom.Vec2;
import arc.scene.Element;
import arc.scene.ui.Button;
import arc.scene.ui.CheckBox;
import arc.scene.ui.Dialog;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.Slider;
import arc.scene.ui.TextField;
import mindustry.Vars;
import mindustry.gen.Building;
import mindustry.gen.Groups;
import mindustry.gen.Unit;
import mindustry.world.Tile;
import triangle.black.TriDebugMode;

/**
 * TriTerm 的当前对象引用（{@code @}）与选中结果。
 *
 * <p>引用本身只保存一条规范 VFS 路径（选中世界实例时即其世界绝对路径），因此方块、单位、地块、UI 元素
 * 和普通虚拟文件都能用同一套路径命令操作。Ctrl+Alt+左键用于从场景中抓取引用；{@code TriTermFs.resolve}
 * 会把 {@code @} 和 {@code @/子路径} 展开成这条路径。
 *
 * <p>每次抓取都会生成一个 {@link Pick}，同时携带三条绝对路径：世界路径、虚拟文件系统实例根、
 * 模组开发环境路径（{@code 类#字段}）。终端显示的第三行仅调试模式可见，但 {@link Pick} 本身
 * 始终完整保留，非玩家读取可经 {@link #lastPick()} 或 {@code /proc/tri/ref} 取得。
 */
public final class TriTermRef{

    /** 一次选中的结构化结果，可被终端以外的代码读取。 */
    public static final class Pick{
        /** building / unit / tile / ui / content / file。 */
        public final String kind;
        /** 世界中对应实例的绝对路径（方块 /world/buildings/x,y，单位 /dev/units/id，地块 /world/x,y，UI /ui/...）。 */
        public final String worldPath;
        /** 虚拟文件系统中对应实例的源文件/根目录（/dev/buildings/x,y、/dev/units/id、/ui/...）。 */
        public final String vfsRoot;
        /** 模组开发环境路径（如 triangle.content.TriFactory#BulletFactory，UI 为元素类名）；未知时为空串。 */
        public final String devPath;

        public Pick(String kind, String worldPath, String vfsRoot, String devPath){
            this.kind = kind;
            this.worldPath = worldPath;
            this.vfsRoot = vfsRoot;
            this.devPath = devPath == null ? "" : devPath;
        }

        /** 终端三行文案：第 1 行世界路径，第 2 行 VFS 源文件，第 3 行开发路径（仅调试模式）。 */
        public String text(boolean debug){
            StringBuilder sb = new StringBuilder();
            sb.append(worldPath == null ? "" : worldPath).append('\n');
            sb.append(vfsRoot == null ? "" : vfsRoot);
            if(debug && devPath != null && !devPath.isEmpty()){
                sb.append('\n').append(devPath);
            }
            return sb.toString();
        }

        @Override
        public String toString(){
            return text(true);
        }
    }

    private static String path;
    private static Pick lastPick;
    private static Pick pendingPick;
    private static boolean denied;
    private static TriTermPickProcessor processor;

    private TriTermRef(){
    }

    /** 当前引用路径；目标已被销毁或 UI 已移除时自动清除并返回 null。 */
    public static String path(){
        if(path == null) return null;
        if(!TriTermFs.exists(path)){
            path = null;
            return null;
        }
        return path;
    }

    public static boolean has(){
        return path() != null;
    }

    public static void clear(){
        path = null;
        lastPick = null;
        pendingPick = null;
    }

    /** 设置引用；路径必须存在，失败时保留旧引用。 */
    public static String setPath(String value){
        if(value == null || value.isEmpty()) return null;
        String normalized = TriTermFs.normalize(value);
        if(!TriTermFs.exists(normalized)) return null;
        path = normalized;
        lastPick = pickOf(normalized);
        return path;
    }

    /** 最近一次选中/设置的引用（供终端显示与 {@code /proc/tri/ref} 等非玩家读取）。 */
    public static Pick lastPick(){
        return lastPick;
    }

    /** 把任意路径规范成 Pick；无法识别具体实例时三类路径都退化为该路径本身。 */
    public static Pick pickOf(String value){
        if(value == null || value.isEmpty()) return null;
        String v = TriTermFs.normalize(value);
        try{
            if(v.startsWith("/world/buildings/") || v.startsWith("/dev/buildings/")){
                String rest = v.startsWith("/world/buildings/")
                    ? v.substring("/world/buildings/".length()) : v.substring("/dev/buildings/".length());
                String coord = rest.split("/")[0];
                Building b = TriTermFs.building("/dev/buildings/" + coord);
                if(b != null){
                    return new Pick("building", "/world/buildings/" + rest, "/dev/buildings/" + rest,
                        TriTermDev.definition(b.block));
                }
            }
            if(v.startsWith("/dev/units/") || v.startsWith("/world/units/")){
                String rest = v.startsWith("/dev/units/")
                    ? v.substring("/dev/units/".length()) : v.substring("/world/units/".length());
                Unit u = TriTermFs.unit("/dev/units/" + rest);
                String dev = u == null ? "" : TriTermDev.definition(u.type);
                return new Pick("unit", v, "/dev/units/" + rest, dev);
            }
            if(v.startsWith("/ui/")){
                Element e = TriTermUiTree.resolve(v);
                return new Pick("ui", v, v, e == null ? "" : e.getClass().getName());
            }
            if(v.startsWith("/world/") && !v.startsWith("/worlds/")){
                String[] parts = v.substring("/world/".length()).split("/");
                int[] xy = TriTermFs.parseCoord(parts[0]);
                Tile t = xy == null ? null : TriTermFs.tile(xy[0], xy[1]);
                if(t != null){
                    return new Pick("tile", v, v, TriTermDev.definition(t.block()));
                }
            }
            if(v.startsWith("/content/")){
                String[] parts = v.substring("/content/".length()).split("/");
                if(parts.length >= 2){
                    Object target = null;
                    if("blocks".equals(parts[0])) target = Vars.content.block(parts[1]);
                    else if("items".equals(parts[0])) target = Vars.content.item(parts[1]);
                    else if("units".equals(parts[0])) target = Vars.content.unit(parts[1]);
                    else if("liquids".equals(parts[0])) target = Vars.content.liquid(parts[1]);
                    if(target != null) return new Pick("content", v, v, TriTermDev.definition(target));
                }
            }
        }catch(Throwable ignored){
            // 无法识别实例时退回纯路径。
        }
        return new Pick("file", v, v, "");
    }

    /** 供 {@code @} 命令打印的三行文案（第三行仅调试模式）。 */
    public static String describe(String value){
        if(value == null) return "@: no reference";
        Pick p = pickOf(value);
        return p.text(TriDebugMode.enabled());
    }

    /** 把 {@code Ctrl+Alt+左键} 的抓取处理器插到输入链最前；重复调用无副作用。 */
    public static void registerInput(){
        if(processor == null) processor = new TriTermPickProcessor();
        try{
            if(!Core.input.getInputProcessors().contains(processor)){
                Core.input.getInputProcessors().insert(0, processor);
            }
        }catch(Exception ignored){
            // 输入链尚未就绪时忽略，下次 ClientLoadEvent/世界加载再试。
        }
    }

    /** 输入处理器是否已挂在输入链上（自检用）。 */
    public static boolean inputRegistered(){
        return processor != null && Core.input.getInputProcessors().contains(processor);
    }

    /** 输入处理器抓到的选中结果，等待 {@link TriTerm#update()} 打印；没有则为 null。 */
    public static Pick consumePending(){
        Pick value = pendingPick;
        pendingPick = null;
        return value;
    }

    /** 最近一次抓取是否因 ACL 读权限被拒绝（不修改引用、不复制剪贴板、不输出路径）。 */
    public static boolean consumeDenied(){
        boolean value = denied;
        denied = false;
        return value;
    }

    /** 按当前鼠标位置抓取引用。 */
    public static Pick captureCursor(){
        return captureAt(Core.input.mouseX(), Core.input.mouseY());
    }

    /**
     * 按屏幕坐标抓取引用；点击拦截器和键盘热键共用。
     *
     * <p>场景内优先找可交互 UI；找不到时回退到世界：方块 &gt; 单位 &gt; 地块。
     * 菜单中任意 UI 都可抓取；游戏 HUD 抓可交互控件或 Label/Image 等叶子控件，避免普通容器干扰点选世界。
     * 点在 TriTerm 自身窗口上时返回 null，不抓取。
     */
    public static Pick captureAt(int screenX, int screenY){
        return captureAt(screenX, screenY, TriTerm.captureSession());
    }

    public static Pick captureAt(int screenX, int screenY, TriTermSession session){
        denied = false;
        if(Core.scene == null) return null;

        Vec2 stage = Core.scene.screenToStageCoordinates(new Vec2(screenX, screenY));
        Element hit = Core.scene.hit(stage.x, stage.y, true);
        if(hit != null && TriTermUiTree.self(hit)){
            return null;
        }

        if(hit != null){
            Element widget = interactiveAncestor(hit);
            Element chosen = widget == null ? hit : widget;
            String uiPath = TriTermUiTree.pathOf(chosen);
            // 菜单里任意非终端 UI 都可引用；游戏内优先可交互控件，其次 Label/Image 等叶子控件，
            // 避免把全屏容器误当成 UI 引用而挡住世界方块/单位/地块拾取。
            boolean pickUi = uiPath != null && !uiPath.equals("/ui")
                && (isMenu() || widget != null || isLeafWidget(hit));
            if(pickUi){
                return setPickPath(uiPath);
            }
        }

        if(Vars.world != null && Vars.world.width() > 0 && Vars.world.height() > 0){
            Vec2 world = Core.input.mouseWorld(screenX, screenY);
            float wx = world.x, wy = world.y;
            Tile tile = Vars.world.tileWorld(wx, wy);
            if(tile != null){
                Building building = tile.build != null ? tile.build : Vars.world.build(tile.x, tile.y);
                if(building != null){
                    if(!TriTermAcl.canRead(session, building)){
                        denied = true;
                        return null;
                    }
                    return setPickPath("/world/buildings/" + TriTermFs.pos(building));
                }
                Unit unit = nearestUnit(wx, wy, session);
                if(unit != null){
                    return setPickPath("/dev/units/" + unit.id);
                }
                if(hasUnreadableUnit(wx, wy, session)){
                    denied = true;
                    return null;
                }
                return setPickPath("/world/" + tile.x + "," + tile.y);
            }
        }
        return null;
    }

    private static Pick setPickPath(String value){
        String p = setPath(value);
        return p == null ? null : lastPick;
    }

    /** 抢先消费组合键点击：原生 InputHandler 与场景 UI 都收不到这次按下/抬起。 */
    private static final class TriTermPickProcessor implements InputProcessor{
        private static final int MAX_POINTERS = 8;
        private final boolean[] swallowed = new boolean[MAX_POINTERS];

        @Override
        public boolean touchDown(int screenX, int screenY, int pointer, KeyCode button){
            if(pointer < 0 || pointer >= MAX_POINTERS) return false;
            // 触发键与修饰键都来自原生 KeyBind（默认 Ctrl+Alt+鼠标左键），不支持修饰键的 Arc 上不会命中。
            if(!TriTermKeybinds.matches(TriTermKeybinds.pick, button)) return false;
            if(Core.scene != null){
                Vec2 stage = Core.scene.screenToStageCoordinates(new Vec2(screenX, screenY));
                Element hit = Core.scene.hit(stage.x, stage.y, true);
                if(hit != null && TriTermUiTree.self(hit)){
                    return false; // 终端自身窗口照常交互：选中文本、滚动、按钮。
                }
            }
            swallowed[pointer] = true;
            try{
                Pick picked = captureAt(screenX, screenY);
                if(picked != null) pendingPick = picked;
            }catch(Throwable t){
                arc.util.Log.err("TriTerm pick failed", t);
            }
            return true;
        }

        @Override
        public boolean touchUp(int screenX, int screenY, int pointer, KeyCode button){
            if(pointer >= 0 && pointer < MAX_POINTERS && swallowed[pointer]){
                swallowed[pointer] = false;
                return true;
            }
            return false;
        }

        @Override
        public boolean touchDragged(int screenX, int screenY, int pointer){
            return pointer >= 0 && pointer < MAX_POINTERS && swallowed[pointer];
        }
    }

    private static boolean isMenu(){
        return Vars.state == null || !Vars.state.isGame();
    }

    private static Element interactiveAncestor(Element element){
        Element current = element;
        for(int i = 0; i < 8 && current != null; i++){
            if(current instanceof Button || current instanceof TextField || current instanceof Slider
                || current instanceof CheckBox || current instanceof ScrollPane || current instanceof Dialog
                || !current.getListeners().isEmpty()){
                return current;
            }
            if(current == Core.scene.root) break;
            current = current.parent;
        }
        return null;
    }

    /** 非容器叶子控件（Label/Image 等）可直接作为 UI 引用；空 Table/Group 不拦截世界拾取。 */
    private static boolean isLeafWidget(Element element){
        return element != null && !(element instanceof arc.scene.Group);
    }

    private static Unit nearestUnit(float x, float y, TriTermSession session){
        Unit best = null;
        float bestDistance = Float.MAX_VALUE;
        for(Unit unit : Groups.unit){
            if(unit.type == null) continue;
            if(!TriTermAcl.canRead(session, unit)) continue;
            float radius = Math.max(4f, unit.type.hitSize * 0.5f + 2f);
            float dx = unit.x - x, dy = unit.y - y;
            float distance = dx * dx + dy * dy;
            if(distance <= radius * radius && distance < bestDistance){
                best = unit;
                bestDistance = distance;
            }
        }
        return best;
    }

    private static boolean hasUnreadableUnit(float x, float y, TriTermSession session){
        for(Unit unit : Groups.unit){
            if(unit.type == null) continue;
            if(TriTermAcl.canRead(session, unit)) continue;
            float radius = Math.max(4f, unit.type.hitSize * 0.5f + 2f);
            float dx = unit.x - x, dy = unit.y - y;
            if(dx * dx + dy * dy <= radius * radius) return true;
        }
        return false;
    }
}