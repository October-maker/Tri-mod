package triangle.black.TriTerm;

import arc.struct.Seq;
import mindustry.Vars;
import mindustry.ctype.Content;
import mindustry.mod.Mods;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Enumeration;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 模组开发环境路径：{@code pkg.Class#field}（也接受 {@code pkg.Class/field}）以及其下的属性子路径。
 *
 * <p>路径没有前导斜杠，类名形如 {@code triangle.content.TriFactory}。{@code #field} 指向该类的静态字段
 * （通常是内容定义，例如 {@code triangle.content.TriFactory#BulletFactory}），此时该节点与
 * {@code /content/blocks/<name>} 一样列出并读取 {@link TriTermProperty} 属性；单独的类节点列出该类
 * 声明的 Content 静态字段。开发路径只读，由 {@link TriTermFs} 在各入口路由到这里。
 *
 * <p>反向映射 {@link #definition(Object)} 扫描原版内容持有类与所有已加载模组 jar 的静态 Content 字段，
 * 把方块/物品/单位等对象定位回 {@code 类#字段}；找不到时退回运行期类名（例如原版找不到静态字段时的类全名）。
 */
public final class TriTermDev{

    private static final Object MISS = new Object();
    private static final java.util.HashMap<String, Object> classCache = new java.util.HashMap<>();
    private static IdentityHashMap<Object, String> defs;
    private static boolean defsBuilt;

    private TriTermDev(){
    }

    // ---------------------------------------------------------------- 语法

    public static boolean looksLikeDev(String path){
        if(path == null || path.isEmpty() || path.startsWith("/")) return false;
        for(int i = 0; i < path.length(); i++){
            char c = path.charAt(i);
            if(Character.isWhitespace(c)) return false;
        }
        int slash = path.indexOf('/');
        String head = slash < 0 ? path : path.substring(0, slash);
        int hash = head.indexOf('#');
        String cls = hash < 0 ? head : head.substring(0, hash);
        if(!validClassName(cls)) return false;
        if(hash >= 0 && !validIdent(head.substring(hash + 1))) return false;
        return true;
    }

    /** 语法像开发路径且类能被加载。 */
    public static boolean isDevPath(String path){
        if(!looksLikeDev(path)) return false;
        return resolveClass(classNameOf(path)) != null;
    }

    public static String classNameOf(String path){
        int slash = path.indexOf('/');
        String head = slash < 0 ? path : path.substring(0, slash);
        int hash = head.indexOf('#');
        return hash < 0 ? head : head.substring(0, hash);
    }

    private static boolean validClassName(String name){
        if(name == null || name.isEmpty()) return false;
        String[] segs = name.split("\\.", -1);
        if(segs.length < 2) return false;
        for(String seg : segs){
            if(!validIdent(seg)) return false;
        }
        char first = segs[0].charAt(0);
        // 包名首字母小写，避免把 NOTES.MD 这类带点文件名当成类名。
        return Character.isLowerCase(first) || first == '_';
    }

    private static boolean validIdent(String s){
        if(s == null || s.isEmpty()) return false;
        if(!Character.isJavaIdentifierStart(s.charAt(0))) return false;
        for(int i = 1; i < s.length(); i++){
            if(!Character.isJavaIdentifierPart(s.charAt(i))) return false;
        }
        return true;
    }

    // ---------------------------------------------------------------- 类解析

    public static Class<?> resolveClass(String name){
        if(name == null || name.isEmpty()) return null;
        Object cached = classCache.get(name);
        if(cached != null) return cached == MISS ? null : (Class<?>)cached;
        Class<?> found = null;
        try{
            found = Class.forName(name, false, mainLoader());
        }catch(Throwable ignored){
        }
        if(found == null){
            try{
                found = Class.forName(name, false, TriTermDev.class.getClassLoader());
            }catch(Throwable ignored){
            }
        }
        classCache.put(name, found == null ? MISS : found);
        return found;
    }

    private static ClassLoader mainLoader(){
        try{
            if(Vars.mods != null){
                ClassLoader loader = Vars.mods.mainLoader();
                if(loader != null) return loader;
            }
        }catch(Throwable ignored){
        }
        ClassLoader own = TriTermDev.class.getClassLoader();
        return own != null ? own : ClassLoader.getSystemClassLoader();
    }

    // ---------------------------------------------------------------- 节点解析

    private static final class Target{
        Class<?> cls;
        Field field;
        Object value;
        String sub = "";
    }

    private static Target parse(String path){
        if(path == null || path.isEmpty() || path.startsWith("/")) return null;
        String head;
        String tail = "";
        int slash = path.indexOf('/');
        if(slash >= 0){
            head = path.substring(0, slash);
            tail = path.substring(slash + 1);
        }else{
            head = path;
        }
        String clsName;
        String fieldName = "";
        int hash = head.indexOf('#');
        if(hash >= 0){
            clsName = head.substring(0, hash);
            fieldName = head.substring(hash + 1);
            if(fieldName.isEmpty()) return null;
        }else{
            clsName = head;
            if(!tail.isEmpty()){
                int next = tail.indexOf('/');
                fieldName = next < 0 ? tail : tail.substring(0, next);
                tail = next < 0 ? "" : tail.substring(next + 1);
                if(fieldName.isEmpty()) return null;
            }
        }
        if(!validClassName(clsName)) return null;
        Class<?> cls = resolveClass(clsName);
        if(cls == null) return null;
        Target target = new Target();
        target.cls = cls;
        target.sub = tail;
        if(fieldName.isEmpty()) return target;
        Field field = findField(cls, fieldName);
        if(field == null || !Modifier.isStatic(field.getModifiers())
            || !Content.class.isAssignableFrom(field.getType())) return null;
        try{
            field.setAccessible(true);
            target.field = field;
            target.value = field.get(null);
        }catch(Throwable ignored){
            return null;
        }
        return target;
    }

    private static Field findField(Class<?> cls, String name){
        try{
            return cls.getDeclaredField(name);
        }catch(Throwable ignored){
            return null;
        }
    }

    private static boolean isProperty(Object value){
        return value != null && TriTermProperty.isPropertyTarget(value);
    }

    private static Seq<Field> contentFields(Class<?> cls){
        Seq<Field> out = new Seq<>();
        try{
            for(Field f : cls.getDeclaredFields()){
                int m = f.getModifiers();
                if(!Modifier.isStatic(m) || f.isSynthetic()) continue;
                if(!Content.class.isAssignableFrom(f.getType())) continue;
                try{
                    f.setAccessible(true);
                    Object v = f.get(null);
                    if(v != null) out.add(f);
                }catch(Throwable ignored){
                }
            }
        }catch(Throwable ignored){
        }
        return out;
    }

    // ---------------------------------------------------------------- 文件系统操作

    public static boolean isDir(String path){
        Target t = parse(path);
        if(t == null) return false;
        if(!t.sub.isEmpty()) return false;
        if(t.field == null) return true;
        return isProperty(t.value);
    }

    public static boolean exists(String path){
        Target t = parse(path);
        if(t == null) return false;
        if(t.field == null) return t.sub.isEmpty();
        if(t.sub.isEmpty()) return true;
        return isProperty(t.value) && TriTermProperty.list(t.value).contains(t.sub);
    }

    public static Seq<String> list(String path){
        Seq<String> out = new Seq<>();
        Target t = parse(path);
        if(t == null || !t.sub.isEmpty()) return out;
        if(t.field == null){
            for(Field f : contentFields(t.cls)){
                out.add(f.getName());
            }
        }else if(isProperty(t.value)){
            out.addAll(TriTermProperty.list(t.value));
        }
        return out;
    }

    public static String read(String path){
        Target t = parse(path);
        if(t == null) return "cat: " + path + ": No such file or directory";
        if(t.field == null){
            if(!t.sub.isEmpty()) return "cat: " + path + ": No such file or directory";
            return classText(t.cls);
        }
        if(t.sub.isEmpty()){
            if(t.value == null) return "(null)";
            if(isProperty(t.value)) return TriTermFs.describeContent(t.value);
            return String.valueOf(t.value);
        }
        if(isProperty(t.value) && TriTermProperty.list(t.value).contains(t.sub)){
            return TriTermProperty.read(t.value, t.sub);
        }
        return "cat: " + path + ": No such file or directory";
    }

    public static String stat(String path){
        Target t = parse(path);
        if(t == null) return "stat: " + path + ": No such file or directory\n";
        StringBuilder sb = new StringBuilder();
        sb.append("  File: ").append(path).append('\n');
        sb.append("  Type: dev ").append(t.field == null ? "class" : "field").append('\n');
        sb.append("  Class: ").append(t.cls.getName()).append('\n');
        if(t.field != null) sb.append("  Field: ").append(t.field.getName()).append('\n');
        if(!t.sub.isEmpty()) sb.append("  Property: ").append(t.sub).append('\n');
        sb.append("  Access: (0444/r--r--r--)  Uid: (0/root)  Gid: (0/root)\n");
        return sb.toString();
    }

    public static String classText(Class<?> cls){
        int fields = contentFields(cls).size;
        return "class=" + cls.getName() + "\n"
            + "kind=" + (cls.isInterface() ? "interface" : cls.isEnum() ? "enum" : "class") + "\n"
            + "content_fields=" + fields + "\n";
    }

    // ---------------------------------------------------------------- 反向定位（对象 → 类#字段）

    /** 把方块/物品/单位等内容对象定位成 {@code 类#字段}；找不到时退回运行期类名。 */
    public static String definition(Object content){
        if(content == null) return "";
        try{
            ensureDefs();
            String found = defs.get(content);
            if(found != null) return found;
        }catch(Throwable ignored){
        }
        return content.getClass().getName();
    }

    private static void ensureDefs(){
        if(defsBuilt) return;
        defsBuilt = true;
        defs = new IdentityHashMap<>();
        scanHolder("mindustry.content.Blocks");
        scanHolder("mindustry.content.Liquids");
        scanHolder("mindustry.content.Items");
        scanHolder("mindustry.content.UnitTypes");
        scanHolder("mindustry.content.StatusEffects");
        try{
            if(Vars.mods != null){
                for(Mods.LoadedMod mod : Vars.mods.list()){
                    scanJar(mod);
                }
            }
        }catch(Throwable ignored){
        }
    }

    private static void scanHolder(String name){
        try{
            Class<?> cls = Class.forName(name, false, mainLoader());
            scanStaticContent(cls);
        }catch(Throwable ignored){
        }
    }

    private static void scanJar(Mods.LoadedMod mod){
        if(mod == null || mod.file == null) return;
        String fileName = mod.file.name().toLowerCase(Locale.ROOT);
        if(!fileName.endsWith(".jar")) return;
        ClassLoader loader = mod.loader != null ? mod.loader : mainLoader();
        try(ZipFile zip = new ZipFile(mod.file.file())){
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while(entries.hasMoreElements()){
                ZipEntry entry = entries.nextElement();
                String ename = entry.getName();
                if(!ename.endsWith(".class") || ename.startsWith("META-INF/")) continue;
                String cn = ename.substring(0, ename.length() - 6).replace('/', '.');
                if(cn.endsWith("module-info") || cn.endsWith("package-info")) continue;
                try{
                    Class<?> cls = Class.forName(cn, false, loader);
                    if(hasStaticContentField(cls)) scanStaticContent(cls);
                }catch(Throwable ignored){
                }
            }
        }catch(Throwable ignored){
        }
    }

    private static boolean hasStaticContentField(Class<?> cls){
        try{
            for(Field f : cls.getDeclaredFields()){
                if(Modifier.isStatic(f.getModifiers()) && !f.isSynthetic()
                    && Content.class.isAssignableFrom(f.getType())) return true;
            }
        }catch(Throwable ignored){
        }
        return false;
    }

    private static void scanStaticContent(Class<?> cls){
        try{
            for(Field f : cls.getDeclaredFields()){
                int m = f.getModifiers();
                if(!Modifier.isStatic(m) || f.isSynthetic()) continue;
                if(!Content.class.isAssignableFrom(f.getType())) continue;
                try{
                    f.setAccessible(true);
                    Object value = f.get(null);
                    if(value != null && !defs.containsKey(value)){
                        defs.put(value, cls.getName() + "#" + f.getName());
                    }
                }catch(Throwable ignored){
                }
            }
        }catch(Throwable ignored){
        }
    }
}