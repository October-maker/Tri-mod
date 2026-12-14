package triangle.black.TriTerm;

import arc.Core;
import arc.scene.Element;
import arc.scene.Group;
import arc.scene.ui.layout.Cell;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import mindustry.Vars;

/**
 * {@code /ui} 虚拟目录：把当前 {@link arc.scene.Scene} 的整棵界面树暴露成文件系统。
 *
 * <p>路径规则：{@code /ui} 是 Scene 根；{@code /ui/hud} 是 HUD 根；
 * {@code /ui/<数字>} 是父节点的第 n 个子节点；{@code /ui/#名称} 按 name 做广度优先查找。
 * {@link Table} 额外有 {@code cells} 子目录，{@code cells/<行>,<列>} 指向对应单元格的 actor。
 *
 * <p>限制：{@link Cell} 的行列与 colspan 是包级私有字段，只能按 {@code getCells()} 顺序和
 * {@link Cell#isEndRow()} 推导行列；跨列单元格之后的列号会偏移，因此 cells 输出只保证
 * 顺序稳定，不保证与布局器的最终列号完全一致。
 */
public class TriTermUiTree{

    private TriTermUiTree(){
    }

    public static boolean isUiPath(String path){
        return path != null && (path.equals("/ui") || path.startsWith("/ui/"));
    }

    public static Element sceneRoot(){
        return Core.scene == null ? null : Core.scene.root;
    }

    public static Element hudRoot(){
        return Vars.ui == null ? null : Vars.ui.hudGroup;
    }

    /** 解析路径到元素；cells 节点或不存在返回 null。 */
    public static Element resolve(String path){
        String p = TriTermFs.normalize(path);
        if(!isUiPath(p)) return null;
        if(p.equals("/ui") || p.equals("/ui/scene")) return sceneRoot();

        String rest = p.substring(4); // after "/ui/"
        Element cur;
        if(rest.equals("hud")) return hudRoot();
        if(rest.startsWith("hud/")){
            cur = hudRoot();
            rest = rest.substring(4);
        }else if(rest.equals("scene")){
            return sceneRoot();
        }else if(rest.startsWith("scene/")){
            cur = sceneRoot();
            rest = rest.substring(6);
        }else{
            cur = sceneRoot();
        }

        String[] parts = rest.split("/");
        for(String part : parts){
            if(cur == null) return null;
            // self / other 是双桶虚拟目录，解析时透明跳过。
            if(part.equals("self") || part.equals("other")) continue;
            if(part.equals("cells")) return null;
            if(part.startsWith("#")){
                cur = findByName(cur, part.substring(1));
                continue;
            }
            int index;
            try{
                index = Integer.parseInt(part);
            }catch(NumberFormatException e){
                return null;
            }
            cur = child(cur, index);
        }
        return cur;
    }

    /** 路径里最后一个 self/other 段的下标；没有返回 -1。 */
    public static int lastBucketIndex(String path){
        String p = TriTermFs.normalize(path);
        int self = p.lastIndexOf("/self");
        int other = p.lastIndexOf("/other");
        int index = Math.max(self, other);
        if(index < 0) return -1;
        int end = index + (self > other ? 5 : 6);
        if(end != p.length() && p.charAt(end) != '/') return -1;
        return index;
    }

    public static boolean isBucketTail(String path, String bucket){
        String p = TriTermFs.normalize(path);
        return p.endsWith("/" + bucket);
    }

    public static Element child(Element parent, int index){
        if(!(parent instanceof Group)) return null;
        Seq<Element> children = ((Group)parent).getChildren();
        return index >= 0 && index < children.size ? children.get(index) : null;
    }

    public static int indexOf(Element parent, Element child){
        if(parent instanceof Group){
            return ((Group)parent).getChildren().indexOf(child, true);
        }
        return -1;
    }

    public static Element findByName(Element root, String name){
        if(root == null) return null;
        Seq<Element> queue = new Seq<>();
        queue.add(root);
        int guard = 0;
        while(queue.size > 0 && guard++ < 5000){
            Element e = queue.remove(0);
            if(name.equals(e.name)) return e;
            if(e instanceof Group){
                queue.addAll(((Group)e).getChildren());
            }
        }
        return null;
    }

    public static boolean isDir(String path){
        String p = TriTermFs.normalize(path);
        if(!isUiPath(p)) return false;
        if(p.equals("/ui") || p.equals("/ui/scene") || p.equals("/ui/hud")) return true;
        if(p.endsWith("/cells")){
            Element owner = p.substring(0, p.length() - 6).isEmpty() ? null : resolve(p.substring(0, p.length() - 6));
            return owner instanceof Table;
        }
        Element e = resolve(p);
        return e != null;
    }

    /** 目录项名：self/other 双桶、数字索引、hud、scene。 */
    public static Seq<String> list(String path){
        Seq<String> out = new Seq<>();
        String p = TriTermFs.normalize(path);
        if(p.equals("/ui")){
            out.addAll("scene", "hud");
            return out;
        }
        if(p.endsWith("/cells")){
            Element owner = resolve(p.substring(0, p.length() - 6));
            if(owner instanceof Table){
                int row = 0, col = 0;
                for(Cell<?> cell : ((Table)owner).getCells()){
                    out.add(row + "," + col);
                    if(cell.isEndRow()){ row++; col = 0; }
                    else col++;
                }
            }
            return out;
        }
        Element e = resolve(p);
        if(e == null) return out;
        if(p.endsWith("/self")){
            out.addAll(TriTermInstance.selfNames(e));
            return out;
        }
        if(p.endsWith("/other")){
            out.addAll(TriTermInstance.childNames(e));
            return out;
        }
        out.addAll(TriTermInstance.SELF, TriTermInstance.OTHER);
        return out;
    }

    public static String describe(Element e){
        if(e == null) return "(null)";
        String name = e.name == null || e.name.isEmpty() ? "" : "#" + e.name;
        String extra = "";
        if(e instanceof Table){
            Table t = (Table)e;
            extra = " rows=" + t.getRows() + " cols=" + t.getColumns() + " cells=" + t.getCells().size;
        }
        if(e instanceof Group){
            extra += " children=" + ((Group)e).getChildren().size;
        }
        return e.getClass().getSimpleName() + name + " visible=" + e.visible
                + " pos=" + (int)e.x + "," + (int)e.y
                + " size=" + (int)e.getWidth() + "x" + (int)e.getHeight()
                + extra + (self(e) ? " [self]" : "");
    }

    /** 是否为 TriTerm 自己的窗口子树（防止用户把它删掉）。 */
    public static boolean self(Element e){
        TriTermWindow w = TriTerm.window();
        if(w == null || e == null) return false;
        Element cur = e;
        Element root = w.rootElement();
        while(cur != null){
            if(cur == root) return true;
            cur = cur.parent;
        }
        return false;
    }

    /** Table 中按推导行列取 actor；不存在返回 null。 */
    public static Element cellAt(Table table, int row, int col){
        int r = 0, c = 0;
        for(Cell<?> cell : table.getCells()){
            if(r == row && c == col) return cell.get();
            if(cell.isEndRow()){ r++; c = 0; }
            else c++;
        }
        return null;
    }

    /** 列出单元格的详情行。 */
    public static Seq<String> cellLines(Table table){
        Seq<String> out = new Seq<>();
        int row = 0, col = 0, index = 0;
        for(Cell<?> cell : table.getCells()){
            Element actor = cell.get();
            String desc = actor == null ? "(empty)" : describe(actor);
            out.add("[" + row + "," + col + "] cell#" + index + " " + desc);
            index++;
            if(cell.isEndRow()){ row++; col = 0; }
            else col++;
        }
        return out;
    }

    /** 广度遍历整棵 UI 树，最多 max 个节点。 */
    public static Seq<Element> walk(int max){
        Seq<Element> out = new Seq<>();
        Element root = sceneRoot();
        if(root == null) return out;
        Seq<Element> queue = new Seq<>();
        queue.add(root);
        while(queue.size > 0 && out.size < max){
            Element e = queue.remove(0);
            out.add(e);
            if(e instanceof Group){
                queue.addAll(((Group)e).getChildren());
            }
        }
        return out;
    }

    /** 路径字符串：从根到元素的索引链；找不到时回退为 #name。 */
    public static String pathOf(Element target){
        Element root = sceneRoot();
        if(target == null || root == null) return "/ui";
        if(target == root) return "/ui";
        Seq<Element> path = new Seq<>();
        Element cur = target;
        while(cur != null && cur != root){
            path.insert(0, cur);
            cur = cur.parent;
        }
        if(cur != root) return target.name == null ? "/ui" : "/ui/#" + target.name;
        StringBuilder sb = new StringBuilder("/ui");
        Element parent = root;
        for(Element step : path){
            int index = indexOf(parent, step);
            if(index < 0) return target.name == null ? "/ui" : "/ui/#" + target.name;
            sb.append('/').append(index);
            parent = step;
        }
        return sb.toString();
    }
}
