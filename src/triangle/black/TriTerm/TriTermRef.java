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

/**
 * TriTerm 的当前对象引用（{@code @}）。
 *
 * <p>引用本身只保存一条规范 VFS 路径，因此方块、单位、地块、UI 元素和普通虚拟文件
 * 都能用同一套路径命令操作。Ctrl+Alt+左键用于从场景中抓取引用；{@code TriTermFs.resolve}
 * 会把 {@code @} 和 {@code @/子路径} 展开成这条路径。
 */
public final class TriTermRef{

    private static String path;
    private static String pending;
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
    }

    /** 设置引用；路径必须存在，失败时保留旧引用。 */
    public static String setPath(String value){
        if(value == null || value.isEmpty()) return null;
        String normalized = TriTermFs.normalize(value);
        if(!TriTermFs.exists(normalized)) return null;
        path = normalized;
        return path;
    }

    /** 供 {@code @} 命令打印的简要说明。 */
    public static String describe(String value){
        if(value == null) return "@: no reference";
        StringBuilder out = new StringBuilder("@ -> ").append(value);
        try{
            if(value.startsWith("/dev/buildings/")){
                Building b = TriTermFs.building(value);
                if(b != null){
                    out.append("\n  building ").append(b.block.name)
                       .append(" team=").append(b.team.name)
                       .append(" health=").append(Math.round(b.health)).append('/').append(Math.round(b.maxHealth));
                }
            }else if(value.startsWith("/dev/units/")){
                Unit u = TriTermFs.unit(value);
                if(u != null){
                    out.append("\n  unit ").append(u.type.name)
                       .append(" team=").append(u.team.name)
                       .append(" id=").append(u.id)
                       .append(" health=").append(Math.round(u.health)).append('/').append(Math.round(u.maxHealth));
                }
            }else if(value.startsWith("/world/")){
                String[] xy = value.substring("/world/".length()).split(",");
                if(xy.length == 2){
                    Tile t = TriTermFs.tile(Integer.parseInt(xy[0].trim()), Integer.parseInt(xy[1].trim()));
                    if(t != null){
                        out.append("\n  tile ").append(t.x).append(',').append(t.y)
                           .append(" block=").append(t.block() == null ? "empty" : t.block().name);
                    }
                }
            }else if(value.startsWith("/ui/")){
                Element e = TriTermUiTree.resolve(value);
                if(e != null){
                    out.append("\n  ui ").append(TriTermUiTree.describe(e));
                }
            }
        }catch(Exception ignored){
            // 说明只是附加信息，引用路径本身仍然有效。
        }
        return out.toString();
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

    /** 输入处理器抓到的引用，等待 {@link TriTerm#update()} 打印；没有则为 null。 */
    public static String consumePending(){
        String value = pending;
        pending = null;
        return value;
    }

    /** 按当前鼠标位置抓取引用。 */
    public static String captureCursor(){
        return captureAt(Core.input.mouseX(), Core.input.mouseY());
    }

    /**
     * 按屏幕坐标抓取引用；点击拦截器和键盘热键共用。
     *
     * <p>场景内优先找可交互 UI；找不到时回退到世界：方块 &gt; 单位 &gt; 地块。
     * 菜单中任意 UI 都可抓取；游戏 HUD 抓可交互控件或 Label/Image 等叶子控件，避免普通容器干扰点选世界。
     * 点在 TriTerm 自身窗口上时返回 null，不抓取。
     */
    public static String captureAt(int screenX, int screenY){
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
                return setPath(uiPath);
            }
        }

        if(Vars.world != null && Vars.world.width() > 0 && Vars.world.height() > 0){
            Vec2 world = Core.input.mouseWorld(screenX, screenY);
            float wx = world.x, wy = world.y;
            Tile tile = Vars.world.tileWorld(wx, wy);
            if(tile != null){
                if(tile.build != null){
                    return setPath("/dev/buildings/" + TriTermFs.pos(tile.build));
                }
                Unit unit = nearestUnit(wx, wy);
                if(unit != null){
                    return setPath("/dev/units/" + unit.id);
                }
                return setPath("/world/" + tile.x + "," + tile.y);
            }
        }
        return null;
    }

    /** 抢先消费组合键点击：原生 InputHandler 与场景 UI 都收不到这次按下/抬起。 */
    private static final class TriTermPickProcessor implements InputProcessor{
        private static final int MAX_POINTERS = 8;
        private final boolean[] swallowed = new boolean[MAX_POINTERS];

        @Override
        public boolean touchDown(int screenX, int screenY, int pointer, KeyCode button){
            if(pointer < 0 || pointer >= MAX_POINTERS) return false;
            // 触发键与修饰键都来自原生 KeyBind（默认 Ctrl+Alt+左键），不支持修饰键的 Arc 上不会命中。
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
                String picked = captureAt(screenX, screenY);
                if(picked != null) pending = picked;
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

    private static Unit nearestUnit(float x, float y){
        Unit best = null;
        float bestDistance = Float.MAX_VALUE;
        for(Unit unit : Groups.unit){
            if(unit.type == null) continue;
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
}
