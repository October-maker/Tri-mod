package triangle.black.TriTerm;

import arc.scene.Element;
import arc.scene.Group;
import arc.struct.Seq;
import mindustry.gen.Building;
import mindustry.gen.Unit;
import mindustry.type.Item;
import mindustry.type.Liquid;
import triangle.black.MRFactory.MultiRecipeFactory;
import triangle.black.MRFactory.StackedMultiRecipeFactory;

import java.util.Locale;

/**
 * 实例（方块、单位、UI 元素）的双桶属性层：{@code self}（己）与 {@code other}（非己）。
 *
 * <p>分桶规则：对象自身固有的东西进 {@code self}（血量、类别、队伍、自身的配方/进度/能力）；
 * 由外部施加或与外部交换的东西进 {@code other}（库存、受电、受热、被挂上的状态、被附加的子节点）。
 *
 * <p>同类型多值用 {@code -1}、{@code -2} 后缀区分，编号与逻辑层号一致：
 * MRF 堆叠体的第 n 层就是 {@code progress-n}，单位第 n 个状态是 {@code status-n}。
 *
 * <p>本类只处理 {@code rest}（实例根之后的相对路径），路径挂载与权限仍由 {@link TriTermFs} 负责。
 */
public class TriTermInstance{

    public static final String SELF = "self";
    public static final String OTHER = "other";

    private TriTermInstance(){}

    public static boolean isBucket(String name){
        return SELF.equals(name) || OTHER.equals(name);
    }

    // ---------------------------------------------------------------- 名字表

    public static Seq<String> selfNames(Object t){
        Seq<String> out = new Seq<>();
        if(t instanceof Building b){
            out.addAll("pid", "block", "team", "health", "maxHealth", "rotation", "enabled", "config");
            if(b instanceof MultiRecipeFactory.MultiRecipeFactoryBuild){
                out.addAll("recipe", "progress", "auto");
                if(b instanceof StackedMultiRecipeFactory.StackedBuild){
                    int n = layers((StackedMultiRecipeFactory.StackedBuild)b);
                    out.add("layers");
                    for(int i = 1; i <= n; i++){
                        out.add("progress-" + i);
                        out.add("recipe-" + i);
                        out.add("auto-" + i);
                        out.add("override-" + i);
                    }
                }
            }
        }else if(t instanceof Unit u){
            out.addAll("pid", "type", "team", "health", "maxHealth", "armor", "rotation");
            int abilities = u.abilities == null ? 0 : u.abilities.length;
            out.add("abilities");
            for(int i = 1; i <= abilities; i++) out.add("abilities-" + i);
        }else if(t instanceof Element e){
            out.addAll("name", "class", "visible", "x", "y", "width", "height", "color", "children");
            if(e instanceof arc.scene.ui.layout.Table){
                out.addAll("rows", "cols", "cellCount");
                out.add("cells");
            }
        }
        return out;
    }

    public static Seq<String> otherNames(Object t){
        Seq<String> out = new Seq<>();
        if(t instanceof Building b){
            out.addAll("items", "liquids", "power");
            if(b instanceof MultiRecipeFactory.MultiRecipeFactoryBuild){
                out.addAll("heat", "undervoltage");
            }else if(floatField(b, "heat") != null){
                out.add("heat");
            }
        }else if(t instanceof Unit u){
            out.addAll("x", "y");
            int statuses = activeStatuses(u).size;
            out.add("statuses");
            for(int i = 1; i <= statuses; i++) out.add("status-" + i);
        }
        return out;
    }

    /** 该实例是否拥有这个名字（含 {@code items/copper} 这类二级名字）。 */
    private static boolean inSelf(Object t, String leaf){
        return contains(selfNames(t), leaf);
    }

    private static boolean inOther(Object t, String leaf){
        if(contains(otherNames(t), leaf)) return true;
        int slash = leaf.indexOf('/');
        return slash > 0 && contains(otherNames(t), leaf.substring(0, slash));
    }

    private static boolean contains(Seq<String> names, String leaf){
        for(String n : names){
            if(n.equals(leaf)) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- 目录/文件判定

    /** {@code rest} 相对实例根：空串是实例目录本身。 */
    public static boolean isDir(Object t, String rest){
        String[] p = split(rest);
        if(p.length == 0) return true;
        if(!isBucket(p[0])) return false;
        if(p.length == 1) return true;
        String bucket = p[0];
        String leaf = join(p, 1);
        if(leaf.isEmpty()) return true;
        if(OTHER.equals(bucket)){
            if(t instanceof Building){
                if(leaf.equals("items") || leaf.equals("liquids") || leaf.equals("power")) return true;
                return false;
            }
            if(t instanceof Element){
                // other/<i> 是子节点目录
                return child(t, parseInt(leaf)) != null;
            }
        }
        if(SELF.equals(bucket) && t instanceof Element && leaf.equals("cells")) return true;
        return false;
    }

    public static boolean exists(Object t, String rest){
        String[] p = split(rest);
        if(p.length == 0) return true;
        if(!isBucket(p[0])) return false;
        if(p.length == 1) return true;
        String leaf = join(p, 1);
        if(isDir(t, rest)) return true;
        return resolveName(t, p[0], leaf) != null;
    }

    public static Seq<String> list(Object t, String rest){
        Seq<String> out = new Seq<>();
        String[] p = split(rest);
        if(p.length == 0){
            out.add(SELF);
            out.add(OTHER);
            return out;
        }
        if(!isBucket(p[0])) return out;
        if(p.length == 1){
            if(SELF.equals(p[0])) out.addAll(selfNames(t));
            else out.addAll(otherNames(t));
            return out;
        }
        String bucket = p[0];
        String leaf = join(p, 1);
        if(OTHER.equals(bucket) && t instanceof Building){
            if(leaf.equals("items")) mindustry.Vars.content.items().each(i -> out.add(i.name));
            else if(leaf.equals("liquids")) mindustry.Vars.content.liquids().each(l -> out.add(l.name));
            else if(leaf.equals("power")) out.addAll("status", "efficiency");
            return out;
        }
        if(t instanceof Element e){
            if(SELF.equals(bucket) && leaf.equals("cells") && e instanceof arc.scene.ui.layout.Table){
                int row = 0, col = 0;
                for(arc.scene.ui.layout.Cell<?> cell : ((arc.scene.ui.layout.Table)e).getCells()){
                    out.add(row + "," + col);
                    if(cell.isEndRow()){ row++; col = 0; }
                    else col++;
                }
                return out;
            }
            if(OTHER.equals(bucket)) out.addAll(childNames(e));
        }
        return out;
    }

    // ---------------------------------------------------------------- 读取

    /** @return 文件内容；null 表示没有这个属性。 */
    public static String read(Object t, String rest){
        String[] p = split(rest);
        if(p.length < 2 || !isBucket(p[0])) return null;
        String bucket = p[0];
        String leaf = join(p, 1);
        if(leaf.isEmpty()) return null;

        if(SELF.equals(bucket)) return readSelf(t, leaf);
        return readOther(t, leaf);
    }

    /** 把双桶路径还原成属性名（写操作用）；不是 self/other 结构时返回 null。 */
    public static String propertyFor(Object t, String rest){
        String[] p = split(rest);
        if(p.length < 2 || !isBucket(p[0])) return null;
        String leaf = join(p, 1);
        if(leaf.isEmpty()) return null;
        if(SELF.equals(p[0]) && t instanceof Element && leaf.equals("cells")) return null;
        return leaf;
    }

    private static String readSelf(Object t, String leaf){
        if(t instanceof Building b) return readBuildingSelf(b, leaf);
        if(t instanceof Unit u) return readUnitSelf(u, leaf);
        if(t instanceof Element e) return readElementSelf(e, leaf);
        return null;
    }

    private static String readOther(Object t, String leaf){
        if(t instanceof Building b) return readBuildingOther(b, leaf);
        if(t instanceof Unit u) return readUnitOther(u, leaf);
        return null;
    }

    private static String readBuildingSelf(Building b, String leaf){
        if(leaf.equals("pid")) return Integer.toString(b.id);
        if(leaf.equals("block")) return b.block.name;
        if(leaf.equals("team")) return b.team.name;
        if(leaf.equals("health")) return num(b.health);
        if(leaf.equals("maxHealth")) return num(b.maxHealth);
        if(leaf.equals("rotation")) return Integer.toString(b.rotation);
        if(leaf.equals("enabled")) return Boolean.toString(b.enabled);
        if(leaf.equals("config")){
            Object c = b.config();
            return c == null ? "null" : c.toString();
        }
        MultiRecipeFactory.MultiRecipeFactoryBuild mrf = b instanceof MultiRecipeFactory.MultiRecipeFactoryBuild
            ? (MultiRecipeFactory.MultiRecipeFactoryBuild)b : null;
        if(mrf == null) return null;

        if(leaf.equals("recipe")) return Integer.toString(mrf.recipeIndex);
        if(leaf.equals("progress")) return num(mrf.progress);
        if(leaf.equals("auto")) return mrf instanceof StackedMultiRecipeFactory.StackedBuild
            ? "false" : Boolean.toString(true);

        if(mrf instanceof StackedMultiRecipeFactory.StackedBuild){
            StackedMultiRecipeFactory.StackedBuild sb = (StackedMultiRecipeFactory.StackedBuild)mrf;
            if(leaf.equals("layers")) return Integer.toString(layers(sb));
            int dash = leaf.lastIndexOf('-');
            if(dash > 0){
                String base = leaf.substring(0, dash);
                int index = parseInt(leaf.substring(dash + 1)) - 1;
                if(index < 0 || index >= layers(sb)) return null;
                StackedMultiRecipeFactory.LayerState layer = sb.layers.get(index);
                if(base.equals("progress")) return num(layer.progress);
                if(base.equals("recipe")) return Integer.toString(layer.auto ? layer.recipeIndex : layer.selectedIndex);
                if(base.equals("auto")) return Boolean.toString(layer.auto);
                if(base.equals("override")) return Boolean.toString(layer.logicOverride);
            }
        }
        return null;
    }

    private static String readBuildingOther(Building b, String leaf){
        if(leaf.startsWith("items/")){
            Item item = mindustry.Vars.content.item(leaf.substring(6));
            return item == null || b.items == null ? null : Integer.toString(b.items.get(item));
        }
        if(leaf.startsWith("liquids/")){
            Liquid liquid = mindustry.Vars.content.liquid(leaf.substring(8));
            return liquid == null || b.liquids == null ? null : num(b.liquids.get(liquid));
        }
        if(leaf.equals("power")) return b.power == null ? "none" : num(b.power.status);
        if(leaf.equals("power/status")) return b.power == null ? "none" : (b.status() == null ? "ok" : b.status().name());
        if(leaf.equals("power/efficiency")) return b.power == null ? "none" : num(b.power.status);
        if(leaf.equals("heat")){
            if(b instanceof MultiRecipeFactory.MultiRecipeFactoryBuild){
                return num(((MultiRecipeFactory.MultiRecipeFactoryBuild)b).rawHeat);
            }
            Float v = floatField(b, "heat");
            return v == null ? null : num(v);
        }
        if(leaf.equals("undervoltage")){
            return b instanceof MultiRecipeFactory.MultiRecipeFactoryBuild
                ? num(((MultiRecipeFactory.MultiRecipeFactoryBuild)b).undervoltageLock) : null;
        }
        return null;
    }

    private static String readUnitSelf(Unit u, String leaf){
        if(leaf.equals("pid")) return Integer.toString(u.id);
        if(leaf.equals("type")) return u.type.name;
        if(leaf.equals("team")) return u.team.name;
        if(leaf.equals("health")) return num(u.health);
        if(leaf.equals("maxHealth")) return num(u.maxHealth);
        if(leaf.equals("armor")) return num(u.type.armor);
        if(leaf.equals("rotation")) return num(u.rotation);
        if(leaf.equals("abilities")) return Integer.toString(u.abilities == null ? 0 : u.abilities.length);
        if(leaf.startsWith("abilities-")){
            int index = parseInt(leaf.substring(10)) - 1;
            if(u.abilities == null || index < 0 || index >= u.abilities.length) return null;
            Object ability = u.abilities[index];
            return ability.getClass().getSimpleName();
        }
        return null;
    }

    private static String readUnitOther(Unit u, String leaf){
        if(leaf.equals("x")) return num(u.x);
        if(leaf.equals("y")) return num(u.y);
        if(leaf.equals("statuses")) return Integer.toString(activeStatuses(u).size);
        if(leaf.startsWith("status-")){
            int index = parseInt(leaf.substring(7)) - 1;
            arc.struct.Seq<mindustry.type.StatusEffect> active = activeStatuses(u);
            if(index < 0 || index >= active.size) return null;
            mindustry.type.StatusEffect effect = active.get(index);
            return effect.name + " " + num(u.getDuration(effect));
        }
        return null;
    }

    private static String readElementSelf(Element e, String leaf){
        if(leaf.equals("name")) return e.name == null ? "" : e.name;
        if(leaf.equals("class")) return e.getClass().getSimpleName();
        if(leaf.equals("visible")) return Boolean.toString(e.visible);
        if(leaf.equals("x")) return num(e.x);
        if(leaf.equals("y")) return num(e.y);
        if(leaf.equals("width")) return num(e.getWidth());
        if(leaf.equals("height")) return num(e.getHeight());
        if(leaf.equals("color")) return e.color == null ? "null" : e.color.toString();
        if(leaf.equals("children")) return Integer.toString(e instanceof Group ? ((Group)e).getChildren().size : 0);
        if(e instanceof arc.scene.ui.layout.Table){
            arc.scene.ui.layout.Table t = (arc.scene.ui.layout.Table)e;
            if(leaf.equals("rows")) return Integer.toString(t.getRows());
            if(leaf.equals("cols")) return Integer.toString(t.getColumns());
            if(leaf.equals("cellCount")) return Integer.toString(t.getCells().size);
        }
        return null;
    }

    // ---------------------------------------------------------------- 工具

    /** 当前挂在该单位上的状态效果，按内容注册顺序排列（编号稳定）。 */
    public static arc.struct.Seq<mindustry.type.StatusEffect> activeStatuses(Unit u){
        arc.struct.Seq<mindustry.type.StatusEffect> out = new arc.struct.Seq<>();
        try{
            for(mindustry.type.StatusEffect effect : mindustry.Vars.content.statusEffects()){
                if(u.hasEffect(effect)) out.add(effect);
            }
        }catch(Throwable ignored){
        }
        return out;
    }

    public static int layers(StackedMultiRecipeFactory.StackedBuild build){
        if(build.layers == null || build.block == null) return 0;
        if(!(build.block instanceof StackedMultiRecipeFactory)) return build.layers.size;
        return Math.min(build.layers.size, ((StackedMultiRecipeFactory)build.block).layerCount);
    }

    /** 把一个双桶相对路径解析成 {桶, 叶子}；桶为 null 表示未知。 */
    private static String resolveName(Object t, String bucket, String leaf){
        if(leaf.isEmpty()) return null;
        if(SELF.equals(bucket)) return readSelf(t, leaf) == null ? null : leaf;
        return readOther(t, leaf) == null ? null : leaf;
    }

    public static Seq<String> childNames(Element e){
        Seq<String> out = new Seq<>();
        if(e instanceof Group){
            int size = ((Group)e).getChildren().size;
            for(int i = 0; i < size; i++) out.add(Integer.toString(i));
        }
        return out;
    }

    public static Element child(Object t, int index){
        if(!(t instanceof Group) || index < 0) return null;
        Seq<Element> children = ((Group)t).getChildren();
        return index < children.size ? children.get(index) : null;
    }

    private static String[] split(String rest){
        if(rest == null || rest.isEmpty()) return new String[0];
        return rest.split("/");
    }

    private static String join(String[] parts, int from){
        StringBuilder sb = new StringBuilder();
        for(int i = from; i < parts.length; i++){
            if(sb.length() > 0) sb.append('/');
            sb.append(parts[i]);
        }
        return sb.toString();
    }

    public static int parseInt(String s){
        try{
            return Integer.parseInt(s.trim());
        }catch(Exception e){
            return 0;
        }
    }

    /** 去掉浮点数多余的小数位，读数更接近原值。 */
    public static String num(float f){
        if(f == (long)f) return Long.toString((long)f);
        return String.format(Locale.ROOT, "%.2f", f);
    }

    /** 反射读一个 float 字段（可选属性，例如原版核反应堆的 heat）。 */
    public static Float floatField(Object target, String name){
        try{
            java.lang.reflect.Field f = target.getClass().getField(name);
            if(f.getType() != float.class && f.getType() != Float.class) return null;
            return f.getFloat(target);
        }catch(Throwable t){
            return null;
        }
    }
}