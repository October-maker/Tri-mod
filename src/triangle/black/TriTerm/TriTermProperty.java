package triangle.black.TriTerm;

import arc.graphics.Color;
import arc.scene.Element;
import arc.util.Log;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.ctype.Content;
import mindustry.gen.Building;
import mindustry.gen.Unit;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.meta.BlockStatus;
import mindustry.type.Item;
import mindustry.type.Liquid;
import mindustry.type.UnitType;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Locale;

/**
 * {@code cat}/{@code echo}/{@code ls} 的通用属性层。
 *
 * <p>对象包括方块实例、单位、地图格、内容原型（Block/Item/UnitType）以及 UI 元素。
 * 写入分两档：普通属性（血量、库存、朝向、可见性）立即生效；
 * 可能让世界或存档崩溃的属性（maxHealth、config、地图格方块/地板、内容原型数值、
 * UI 元素坐标/尺寸）走 {@link TriTermConfirm}，必须输入 {@code yes}。
 */
public class TriTermProperty{

    public static class Write{
        public boolean ok;
        public String error;
        public boolean high;
        public String warning;
        public String result;
        public Runnable action;

        static Write fail(String message){
            Write w = new Write();
            w.error = message;
            return w;
        }

        static Write now(String result, Runnable action){
            Write w = new Write();
            w.ok = true;
            w.result = result;
            w.action = action;
            return w;
        }

        static Write high(String warning, Runnable action){
            Write w = new Write();
            w.ok = true;
            w.high = true;
            w.warning = warning;
            w.action = action;
            return w;
        }

        static Write highIf(boolean high, String text, Runnable action){
            return high ? high(text + "（越界写入，需确认）", action) : now(text, action);
        }
    }

    private TriTermProperty(){
    }

    public static boolean isPropertyTarget(Object target){
        return target instanceof Building || target instanceof Unit || target instanceof Tile
                || target instanceof Block || target instanceof Item || target instanceof UnitType
                || target instanceof Element;
    }

    public static String kind(Object target){
        if(target instanceof Building) return "building";
        if(target instanceof Unit) return "unit";
        if(target instanceof Tile) return "tile";
        if(target instanceof Block) return "block";
        if(target instanceof Item) return "item";
        if(target instanceof UnitType) return "unittype";
        if(target instanceof Element) return "ui";
        return "object";
    }

    /** 该属性是否可写；仅做静态判断，运行期错误由 plan 返回。 */
    public static boolean editable(Object target, String prop){
        if(prop == null) return false;
        if(target instanceof Building){
            if(prop.equals("health") || prop.equals("maxHealth") || prop.equals("config") || prop.equals("rotation")) return true;
            if(prop.equals("enabled")) return true;
            if(prop.startsWith("items/") || prop.startsWith("liquids/")) return true;
            return false;
        }
        if(target instanceof Unit){
            return prop.equals("health") || prop.equals("rotation") || prop.equals("x") || prop.equals("y");
        }
        if(target instanceof Tile){
            return prop.equals("block") || prop.equals("floor") || prop.equals("overlay");
        }
        if(target instanceof Element){
            return prop.equals("visible") || prop.equals("color") || prop.equals("x") || prop.equals("y")
                    || prop.equals("width") || prop.equals("height") || prop.equals("name");
        }
        if(target instanceof Block){
            return !(prop.equals("size") || prop.equals("name") || prop.equals("id"));
        }
        if(target instanceof Item || target instanceof UnitType) return true;
        return false;
    }

    public static java.util.List<String> list(Object target){
        java.util.List<String> out = new java.util.ArrayList<>();
        if(target instanceof Building){
            out.add("pid"); out.add("health"); out.add("maxHealth"); out.add("enabled");
            out.add("team"); out.add("block"); out.add("rotation"); out.add("config");
            out.add("power"); out.add("items"); out.add("liquids");
        }else if(target instanceof Unit){
            out.add("pid"); out.add("health"); out.add("maxHealth"); out.add("team");
            out.add("type"); out.add("x"); out.add("y"); out.add("rotation");
        }else if(target instanceof Tile){
            out.add("x"); out.add("y"); out.add("block"); out.add("floor");
            out.add("overlay"); out.add("team"); out.add("building");
        }else if(target instanceof Block){
            out.add("name"); out.add("health"); out.add("armor"); out.add("size");
            out.add("solid"); out.add("range"); out.add("reload"); out.add("itemCapacity");
        }else if(target instanceof Item){
            out.add("name"); out.add("color"); out.add("hardness"); out.add("explosiveness");
            out.add("flammability"); out.add("radioactivity");
        }else if(target instanceof UnitType){
            out.add("name"); out.add("health"); out.add("armor"); out.add("speed");
            out.add("range"); out.add("hitSize");
        }else if(target instanceof Element){
            out.add("name"); out.add("visible"); out.add("x"); out.add("y");
            out.add("width"); out.add("height"); out.add("color");
        }
        return out;
    }

    public static String read(Object target, String prop){
        try{
            if(target instanceof Building) return readBuilding((Building)target, prop);
            if(target instanceof Unit) return readUnit((Unit)target, prop);
            if(target instanceof Tile) return readTile((Tile)target, prop);
            if(target instanceof Element) return readElement((Element)target, prop);
            if(target instanceof Block) return readBlock((Block)target, prop);
            if(target instanceof Item) return readItem((Item)target, prop);
            if(target instanceof UnitType) return readUnitType((UnitType)target, prop);
        }catch(Throwable t){
            return "(error: " + shortMessage(t) + ")";
        }
        return "(unsupported)";
    }

    private static String readBuilding(Building b, String prop){
        if(prop.equals("pid")) return Integer.toString(b.id);
        if(prop.equals("health")) return Float.toString(b.health);
        if(prop.equals("maxHealth")) return Float.toString(b.maxHealth);
        if(prop.equals("enabled")) return Boolean.toString(b.enabled);
        if(prop.equals("team")) return b.team.name;
        if(prop.equals("block")) return b.block.name;
        if(prop.equals("rotation")) return Integer.toString(b.rotation);
        if(prop.equals("config")){
            Object c = b.config();
            return c == null ? "null" : c.toString();
        }
        if(prop.equals("power")){
            BlockStatus status = b.status();
            return status == null ? "ok" : status.name();
        }
        if(prop.startsWith("items/")){
            Item item = Vars.content.item(prop.substring(6));
            return item == null ? "(unknown item)" : Integer.toString(b.items.get(item));
        }
        if(prop.startsWith("liquids/")){
            Liquid liquid = Vars.content.liquid(prop.substring(8));
            return liquid == null ? "(unknown liquid)" : Float.toString(b.liquids.get(liquid));
        }
        Object v = fieldValue(b, prop);
        return v == null ? "(unknown attribute: " + prop + ")" : v.toString();
    }

    private static String readUnit(Unit u, String prop){
        if(prop.equals("pid")) return Integer.toString(u.id);
        if(prop.equals("health")) return Float.toString(u.health);
        if(prop.equals("maxHealth")) return Float.toString(u.maxHealth);
        if(prop.equals("team")) return u.team.name;
        if(prop.equals("type")) return u.type.name;
        if(prop.equals("x")) return Float.toString(u.x);
        if(prop.equals("y")) return Float.toString(u.y);
        if(prop.equals("rotation")) return Float.toString(u.rotation);
        return "(unknown attribute: " + prop + ")";
    }

    private static String readTile(Tile t, String prop){
        if(prop.equals("x")) return Integer.toString(t.x);
        if(prop.equals("y")) return Integer.toString(t.y);
        if(prop.equals("block")) return t.block().name;
        if(prop.equals("floor")) return t.floor().name;
        if(prop.equals("overlay")) return t.overlay() == null ? "none" : t.overlay().name;
        if(prop.equals("team")) return t.team() == null ? "none" : t.team().name;
        if(prop.equals("building")) return t.build == null ? "none" : Integer.toString(t.build.id);
        return "(unknown attribute: " + prop + ")";
    }

    private static String readElement(Element e, String prop){
        if(prop.equals("name")) return e.name == null ? "" : e.name;
        if(prop.equals("visible")) return Boolean.toString(e.visible);
        if(prop.equals("x")) return Float.toString(e.x);
        if(prop.equals("y")) return Float.toString(e.y);
        if(prop.equals("width")) return Float.toString(e.getWidth());
        if(prop.equals("height")) return Float.toString(e.getHeight());
        if(prop.equals("color")) return e.color.toString();
        return "(unknown attribute: " + prop + ")";
    }

    private static String readBlock(Block b, String prop){
        if(prop.equals("name")) return b.name;
        if(prop.equals("health")) return Float.toString(b.health);
        if(prop.equals("armor")) return Float.toString(b.armor);
        if(prop.equals("size")) return Integer.toString(b.size);
        if(prop.equals("solid")) return Boolean.toString(b.solid);
        if(prop.equals("range") || prop.equals("reload")){
            Object v = fieldValue(b, prop);
            return v == null ? "(unknown attribute: " + prop + ")" : v.toString();
        }
        if(prop.equals("itemCapacity")) return Integer.toString(b.itemCapacity);
        Object v = fieldValue(b, prop);
        return v == null ? "(unknown attribute: " + prop + ")" : v.toString();
    }

    private static String readItem(Item i, String prop){
        if(prop.equals("name")) return i.name;
        if(prop.equals("color")) return i.color.toString();
        if(prop.equals("hardness")) return Integer.toString(i.hardness);
        if(prop.equals("explosiveness")) return Float.toString(i.explosiveness);
        if(prop.equals("flammability")) return Float.toString(i.flammability);
        if(prop.equals("radioactivity")) return Float.toString(i.radioactivity);
        Object v = fieldValue(i, prop);
        return v == null ? "(unknown attribute: " + prop + ")" : v.toString();
    }

    private static String readUnitType(UnitType u, String prop){
        if(prop.equals("name")) return u.name;
        if(prop.equals("health")) return Float.toString(u.health);
        if(prop.equals("armor")) return Float.toString(u.armor);
        if(prop.equals("speed")) return Float.toString(u.speed);
        if(prop.equals("range")) return Float.toString(u.range);
        if(prop.equals("hitSize")) return Float.toString(u.hitSize);
        Object v = fieldValue(u, prop);
        return v == null ? "(unknown attribute: " + prop + ")" : v.toString();
    }

    /**
     * 生成写入计划。
     *
     * @param raw echo --raw：允许血量等越过软上限
     */
    public static Write plan(TriTermSession session, Object target, String prop, String value, boolean raw){
        try{
            if(target instanceof Building) return planBuilding((Building)target, prop, value, raw);
            if(target instanceof Unit) return planUnit((Unit)target, prop, value);
            if(target instanceof Tile) return planTile((Tile)target, prop, value, session);
            if(target instanceof Element) return planElement((Element)target, prop, value);
            if(target instanceof Block) return planBlock((Block)target, prop, value);
            if(target instanceof Item) return planItem((Item)target, prop, value);
            if(target instanceof UnitType) return planUnitType((UnitType)target, prop, value);
        }catch(Throwable t){
            return Write.fail(shortMessage(t));
        }
        return Write.fail("Operation not supported: 不是可写属性对象");
    }

    private static Write planBuilding(Building b, String prop, String value, boolean raw){
        if(prop.equals("health")){
            float v = parseFloat(value);
            float old = b.health;
            if(!raw && v > b.maxHealth){
                return Write.fail("value " + v + " exceeds maxHealth " + b.maxHealth + " (use echo --raw to force)");
            }
            return Write.highIf(v > b.maxHealth,
                    "health: " + old + " -> " + v + " (maxHealth " + b.maxHealth + ")",
                    () -> {
                        b.health = v;
                        if(!raw) b.clampHealth();
                    });
        }
        if(prop.equals("maxHealth")){
            float v = parseFloat(value);
            if(v < 0) return Write.fail("maxHealth must be >= 0");
            float old = b.maxHealth;
            return Write.high("maxHealth: " + old + " -> " + v + "（会改变血条上限，可能导致存档异常）",
                    () -> {
                        b.maxHealth = v;
                        b.clampHealth();
                    });
        }
        if(prop.equals("enabled")){
            boolean v = parseBool(value);
            boolean old = b.enabled;
            return Write.now("enabled: " + old + " -> " + v, () -> b.enabled = v);
        }
        if(prop.equals("rotation")){
            int v = parseInt(value);
            if(v < 0 || v > 3) return Write.fail("rotation must be 0..3");
            int old = b.rotation;
            return Write.now("rotation: " + old + " -> " + v, () -> b.rotation = v);
        }
        if(prop.equals("config")){
            Object parsed = parseConfig(b, value);
            if(parsed == null && !"null".equalsIgnoreCase(value)){
                return Write.fail("cannot parse config value for " + b.block.name);
            }
            String old = String.valueOf(b.config());
            return Write.high("config: " + old + " -> " + value + "（方块配置变更可能立即改变世界状态）",
                    () -> b.configure(parsed));
        }
        if(prop.startsWith("items/")){
            Item item = Vars.content.item(prop.substring(6));
            if(item == null) return Write.fail("No such item: " + prop.substring(6));
            int v = parseInt(value);
            if(v < 0) return Write.fail("item amount must be >= 0");
            int old = b.items.get(item);
            return Write.now("items/" + item.name + ": " + old + " -> " + v, () -> b.items.set(item, v));
        }
        if(prop.startsWith("liquids/")){
            Liquid liquid = Vars.content.liquid(prop.substring(8));
            if(liquid == null) return Write.fail("No such liquid: " + prop.substring(8));
            float v = parseFloat(value);
            if(v < 0) return Write.fail("liquid amount must be >= 0");
            float old = b.liquids.get(liquid);
            return Write.now("liquids/" + liquid.name + ": " + old + " -> " + v, () -> b.liquids.set(liquid, v));
        }
        if(prop.equals("team") || prop.equals("block") || prop.equals("tile") || prop.equals("pid")){
            return Write.fail("Read-only file system: " + prop + "（队伍请用 chown）");
        }
        Field f = field(b, prop);
        if(f == null) return Write.fail("Read-only file system: " + prop);
        Object oldValue = fieldValue(b, prop);
        Object parsed = convert(f.getType(), value);
        if(parsed == null) return Write.fail("cannot parse " + value + " as " + f.getType().getSimpleName());
        return Write.high("building " + b.block.name + " " + prop + ": " + oldValue + " -> " + parsed
                + "（反射写入实例字段，可能破坏逻辑/存档）", () -> setField(b, f, parsed));
    }

    private static Write planUnit(Unit u, String prop, String value){
        if(prop.equals("health")){
            float v = parseFloat(value);
            float old = u.health;
            return Write.highIf(v > u.maxHealth, "health: " + old + " -> " + v + " (maxHealth " + u.maxHealth + ")",
                    () -> {
                        u.health = v;
                        u.clampHealth();
                    });
        }
        if(prop.equals("rotation")){
            float v = parseFloat(value);
            return Write.now("rotation: " + u.rotation + " -> " + v, () -> u.rotation = v);
        }
        if(prop.equals("x")){
            float v = parseFloat(value);
            return Write.high("x: " + u.x + " -> " + v + "（移动单位可能撞墙/掉出地图）", () -> u.x = v);
        }
        if(prop.equals("y")){
            float v = parseFloat(value);
            return Write.high("y: " + u.y + " -> " + v + "（移动单位可能撞墙/掉出地图）", () -> u.y = v);
        }
        return Write.fail("Read-only file system: " + prop);
    }

    private static Write planTile(Tile t, String prop, String value, TriTermSession session){
        if(prop.equals("block")){
            Block block = Vars.content.block(value);
            if(block == null) return Write.fail("No such block: " + value);
            if(block.isAir()) return Write.fail("cannot set air as block (use a real block)");
            if(block.isMultiblock()) return Write.fail("cannot place multiblock " + block.name + " via attribute write");
            return Write.high("tile " + t.x + "," + t.y + " block " + t.block().name + " -> " + block.name
                    + "（会重建方块并可能覆盖现有建筑）", () -> {
                mindustry.game.Team team = session != null && session.team != null ? session.team : t.team();
                if(team == null) team = mindustry.game.Team.sharded;
                t.setBlock(block, team, 0);
            });
        }
        if(prop.equals("floor")){
            Block block = Vars.content.block(value);
            if(block == null || !(block instanceof mindustry.world.blocks.environment.Floor)){
                return Write.fail("No such floor: " + value);
            }
            return Write.high("tile " + t.x + "," + t.y + " floor " + t.floor().name + " -> " + block.name
                    + "（会改变地形与通行）", () -> t.setFloor((mindustry.world.blocks.environment.Floor)block));
        }
        if(prop.equals("overlay")){
            if("none".equalsIgnoreCase(value) || "null".equalsIgnoreCase(value)){
                return Write.high("tile " + t.x + "," + t.y + " overlay -> none", () -> t.setOverlay(null));
            }
            Block block = Vars.content.block(value);
            if(block == null) return Write.fail("No such overlay: " + value);
            return Write.high("tile " + t.x + "," + t.y + " overlay -> " + block.name, () -> t.setOverlay(block));
        }
        return Write.fail("Read-only file system: " + prop);
    }

    private static Write planElement(Element e, String prop, String value){
        if(prop.equals("visible")){
            boolean v = parseBool(value);
            return Write.now("visible: " + e.visible + " -> " + v, () -> e.visible = v);
        }
        if(prop.equals("name")){
            String v = value;
            return Write.now("name: " + (e.name == null ? "" : e.name) + " -> " + v, () -> e.name = v);
        }
        if(prop.equals("color")){
            Color c = Color.valueOf(value);
            String old = e.color.toString();
            return Write.now("color: " + old + " -> " + c, () -> e.color.set(c));
        }
        if(prop.equals("x") || prop.equals("y") || prop.equals("width") || prop.equals("height")){
            float v = parseFloat(value);
            return Write.high("UI " + prop + " -> " + v + "（直接改 Scene 元素布局可能导致界面错位）", () -> {
                if(prop.equals("x")) e.x = v;
                else if(prop.equals("y")) e.y = v;
                else if(prop.equals("width")) e.setWidth(v);
                else e.setHeight(v);
            });
        }
        return Write.fail("Read-only file system: " + prop);
    }

    private static Write planBlock(Block b, String prop, String value){
        if(prop.equals("size") || prop.equals("name") || prop.equals("id")){
            return Write.fail("Read-only file system: " + prop + " 不允许修改（会破坏世界/网络同步）");
        }
        Field f = field(b, prop);
        if(f == null) return Write.fail("No such attribute: " + prop);
        Object old = fieldValue(b, prop);
        Object parsed = convert(f.getType(), value);
        if(parsed == null) return Write.fail("cannot parse " + value + " as " + f.getType().getSimpleName());
        return Write.high("content " + b.name + " " + prop + ": " + old + " -> " + parsed
                + "（改内容原型会影响所有同类方块，可能破坏平衡/存档）", () -> setField(b, f, parsed));
    }

    private static Write planItem(Item i, String prop, String value){
        if(prop.equals("name")) return Write.fail("Read-only file system: name");
        if(prop.equals("color")){
            Color c = Color.valueOf(value);
            return Write.high("content " + i.name + " color -> " + c, () -> i.color.set(c));
        }
        Field f = field(i, prop);
        if(f == null) return Write.fail("No such attribute: " + prop);
        Object old = fieldValue(i, prop);
        Object parsed = convert(f.getType(), value);
        if(parsed == null) return Write.fail("cannot parse " + value + " as " + f.getType().getSimpleName());
        return Write.high("content " + i.name + " " + prop + ": " + old + " -> " + parsed,
                () -> setField(i, f, parsed));
    }

    private static Write planUnitType(UnitType u, String prop, String value){
        if(prop.equals("name")) return Write.fail("Read-only file system: name");
        Field f = field(u, prop);
        if(f == null) return Write.fail("No such attribute: " + prop);
        Object old = fieldValue(u, prop);
        Object parsed = convert(f.getType(), value);
        if(parsed == null) return Write.fail("cannot parse " + value + " as " + f.getType().getSimpleName());
        return Write.high("content " + u.name + " " + prop + ": " + old + " -> " + parsed,
                () -> setField(u, f, parsed));
    }

    private static Object parseConfig(Building b, String value){
        Object current = b.config();
        if("null".equalsIgnoreCase(value)) return null;
        if(current instanceof Boolean) return parseBool(value);
        if(current instanceof Integer){
            Integer i = tryInt(value);
            return i == null ? value : i;
        }
        if(current instanceof Float){
            Float f = tryFloat(value);
            return f == null ? value : f;
        }
        if(current instanceof mindustry.world.Block) return Vars.content.block(value);
        if(current instanceof Item) return Vars.content.item(value);
        if(current instanceof Liquid) return Vars.content.liquid(value);
        return value;
    }

    private static Field field(Object target, String name){
        Class<?> cls = target.getClass();
        while(cls != null){
            try{
                Field f = cls.getField(name);
                if(Modifier.isStatic(f.getModifiers()) || Modifier.isFinal(f.getModifiers())) return null;
                Class<?> type = f.getType();
                if(type == float.class || type == int.class || type == boolean.class || type == Color.class) return f;
            }catch(NoSuchFieldException ignored){
            }
            cls = cls.getSuperclass();
        }
        return null;
    }

    private static Object fieldValue(Object target, String name){
        Field f = field(target, name);
        if(f == null) return null;
        try{
            return f.get(target);
        }catch(Throwable t){
            return null;
        }
    }

    private static void setField(Object target, Field f, Object value){
        try{
            f.set(target, value);
        }catch(Throwable t){
            throw new RuntimeException(shortMessage(t));
        }
    }

    private static Object convert(Class<?> type, String value){
        try{
            if(type == float.class) return Float.parseFloat(value);
            if(type == int.class) return Integer.parseInt(value);
            if(type == boolean.class) return parseBool(value);
            if(type == Color.class) return Color.valueOf(value);
        }catch(Throwable ignored){
        }
        return null;
    }

    private static boolean parseBool(String value){
        String v = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        return v.equals("1") || v.equals("true") || v.equals("yes") || v.equals("on");
    }

    private static float parseFloat(String value){
        return Float.parseFloat(value.trim());
    }

    private static int parseInt(String value){
        return Integer.parseInt(value.trim());
    }

    private static Integer tryInt(String value){
        try{
            return Integer.parseInt(value.trim());
        }catch(Throwable t){
            return null;
        }
    }

    private static Float tryFloat(String value){
        try{
            return Float.parseFloat(value.trim());
        }catch(Throwable t){
            return null;
        }
    }

    public static String shortMessage(Throwable t){
        String m = t.getMessage();
        return m == null || m.isEmpty() ? t.getClass().getSimpleName() : m;
    }
}
