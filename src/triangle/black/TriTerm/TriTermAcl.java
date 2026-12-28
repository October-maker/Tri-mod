package triangle.black.TriTerm;

import arc.Core;
import arc.files.Fi;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.serialization.Jval;
import mindustry.Vars;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.gen.Groups;
import mindustry.gen.Unit;
import mindustry.type.UnitType;

/**
 * 终端级扩展 ACL（POSIX 风格 9 位权限 + 命名用户/组 + 默认继承）。
 *
 * <p>权限位：{@code r=4 w=2 x=1}；基础位按所有者/队伍组/其他三段，默认 {@code u=rwx,g=rwx,o=---}。
 * 普通用户读取方块/单位实例受 ACL 的 {@code r} 位约束（不同用户/队伍可读或不可读）；{@code w}/{@code x}
 * 位仅用于展示和 ACL 记录，任何写入/破坏性操作仍由 root 硬约束。
 * 规则按“范围 + 主体 + 先后”叠加：方块 {@code all < team < type < type-team < building}，
 * 单位 {@code unit-all < unit-team < unit-type < unit-type-team < unit}；同范围内
 * {@code other < group < owner < g:name < u:name}。
 *
 * <p>继承用创建序号而不是“当前集合快照”：地图载入的方块 {@code createdAt=-1}，
 * 新放置的方块从 1 递增。{@code -R} 规则记录 {@code until=当前序号}（只影响现存方块），
 * {@code -d} 规则记录 {@code since=当前序号}（只影响之后放置的方块）。
 */
public class TriTermAcl{

    public static final int R = 4, W = 2, X = 1;

    /** 一条 ACL 规则。 */
    public static class Entry{
        public String scope = "building";      // all / team / type / type-team / building
        public String key = "";                // 类型名、队伍名或 "x,y"
        public String map = "";                // building 规则所属地图
        public String principal = "other";     // owner / group / other / user:name / grp:name
        public int mode = 0;
        public char op = '=';
        public int order = 0;
        public boolean def = false;
        public boolean hasSince = false;
        public boolean hasUntil = false;
        public long since = 0;
        public long until = 0;

        public int scopeRank(){
            switch(scope){
                case "all": return 0;
                case "team": return 1;
                case "type": return 2;
                case "type-team": return 3;
                case "unit-all": return 0;
                case "unit-team": return 1;
                case "unit-type": return 2;
                case "unit-type-team": return 3;
                default: return 4;
            }
        }

        public int principalRank(){
            if("owner".equals(principal)) return 2;
            if("group".equals(principal)) return 1;
            if("other".equals(principal)) return 0;
            if(principal.startsWith("grp:")) return 3;
            return 4;
        }

        public String text(){
            String who = principal;
            return scope + ":" + key + " " + who + " " + (op == '=' ? "=" : "" + op) + rwx(mode) + (def ? " (default)" : "");
        }
    }

    private static final Seq<Entry> entries = new Seq<>();
    /** 当前地图内新放置方块的序号。 */
    private static final ObjectMap<String, Integer> created = new ObjectMap<>();
    private static int counter = 0;
    private static int orderCounter = 0;
    private static boolean loaded = false;

    private TriTermAcl(){
    }

    public static void init(){
        if(loaded) return;
        loaded = true;
        load();
        Log.info("[TriTerm] ACL: @ rule(s) loaded.", entries.size);
    }

    public static String rwx(int mode){
        return "" + ((mode & R) != 0 ? 'r' : '-') + ((mode & W) != 0 ? 'w' : '-') + ((mode & X) != 0 ? 'x' : '-');
    }

    public static String modeString(int u, int g, int o){
        return "" + (u & 7) + (g & 7) + (o & 7);
    }

    public static int parseRwx(String text){
        int mode = 0;
        for(int i = 0; i < text.length(); i++){
            char c = text.charAt(i);
            if(c == 'r') mode |= R;
            else if(c == 'w') mode |= W;
            else if(c == 'x') mode |= X;
            else if(c != '-') return -1;
        }
        return mode;
    }

    public static long createdAt(Building building){
        if(building == null || building.tile == null) return -1;
        Integer value = created.get(pos(building));
        return value == null ? -1 : value;
    }

    public static String pos(Building building){
        return building == null || building.tile == null ? "" : building.tile.x + "," + building.tile.y;
    }

    public static void noteBuild(Building building){
        if(building == null) return;
        counter++;
        created.put(pos(building), counter);
    }

    public static void forgetBuild(Building building){
        if(building == null) return;
        created.remove(pos(building));
    }

    public static void onWorldLoad(){
        created.clear();
        counter = 0;
    }

    public static String mapKey(){
        if(Vars.state == null || Vars.state.map == null) return "none";
        try{
            if(Vars.state.map.file != null && Vars.state.map.file.name() != null){
                return Vars.state.map.file.name();
            }
        }catch(Throwable ignored){
        }
        return Vars.state.map.name() == null ? "none" : Vars.state.map.name();
    }

    /** 求某个方块上当前会话的有效权限（3 位：rwx）。root 恒为 7。 */
    public static int mode(TriTermSession session, Building building){
        if(session == null || building == null) return 0;
        session.refreshTeam();
        if(session.isRoot()) return 7;

        boolean owner = TriTermOwner.isOwner(building, session.user);
        boolean group = TriTermOwner.inGroup(session, building);

        int[] cls = new int[]{7, 7, 0};
        Seq<Entry> named = new Seq<>();

        for(Entry e : entries){
            if(!matches(e, building, session)) continue;
            if("owner".equals(e.principal)) cls[0] = applyOp(cls[0], e.mode, e.op);
            else if("group".equals(e.principal)) cls[1] = applyOp(cls[1], e.mode, e.op);
            else if("other".equals(e.principal)) cls[2] = applyOp(cls[2], e.mode, e.op);
            else named.add(e);
        }

        int eff = owner ? cls[0] : group ? cls[1] : cls[2];
        named.sort((a, b) -> {
            int c = Integer.compare(a.scopeRank(), b.scopeRank());
            if(c != 0) return c;
            c = Integer.compare(a.principalRank(), b.principalRank());
            if(c != 0) return c;
            return Integer.compare(a.order, b.order);
        });
        for(Entry e : named){
            if(e.principal.startsWith("user:") && e.principal.substring(5).equals(session.user)){
                eff = applyOp(eff, e.mode, e.op);
            }else if(e.principal.startsWith("grp:")){
                String g = e.principal.substring(4);
                boolean member = ("root".equals(g) && session.isRoot())
                        || ("users".equals(g) && !session.isRoot())
                        || ("team-" + (session.team == null ? "none" : session.team.name)).equals(g);
                if(member) eff = applyOp(eff, e.mode, e.op);
            }
        }
        return eff & 7;
    }

    /** 普通用户能否读取该方块实例（root 恒可读）；仅检查 ACL 的 r 位。 */
    public static boolean canRead(TriTermSession session, Building building){
        return building != null && (mode(session, building) & R) != 0;
    }

    /** 当前会话是否有权读取单位实例（root 恒可读）。 */
    public static boolean canRead(TriTermSession session, Unit unit){
        return unit != null && (mode(session, unit) & R) != 0;
    }

    private static boolean isUnitScope(String scope){
        return scope != null && scope.startsWith("unit");
    }

    private static boolean principalMatches(Entry e, TriTermSession session){
        if(e.principal.startsWith("user:")){
            return e.principal.substring(5).equals(session.user);
        }
        if(e.principal.startsWith("grp:")){
            String g = e.principal.substring(4);
            return ("root".equals(g) && session.isRoot())
                || ("users".equals(g) && !session.isRoot())
                || ("team-" + (session.team == null ? "none" : session.team.name)).equals(g);
        }
        return false;
    }

    /** 求某个单位上当前会话的有效权限（3 位：rwx）。root 恒为 7。 */
    public static int mode(TriTermSession session, Unit unit){
        if(session == null || unit == null) return 0;
        session.refreshTeam();
        if(session.isRoot()) return 7;

        boolean owner = TriTermOwner.isOwner(unit, session.user);
        boolean group = TriTermOwner.inGroup(session, unit);

        int[] cls = new int[]{7, 7, 0};
        Seq<Entry> named = new Seq<>();
        for(Entry e : entries){
            if(!matches(e, unit, session)) continue;
            if("owner".equals(e.principal)) cls[0] = applyOp(cls[0], e.mode, e.op);
            else if("group".equals(e.principal)) cls[1] = applyOp(cls[1], e.mode, e.op);
            else if("other".equals(e.principal)) cls[2] = applyOp(cls[2], e.mode, e.op);
            else named.add(e);
        }
        int eff = owner ? cls[0] : group ? cls[1] : cls[2];
        return applyNamed(eff, named, session) & 7;
    }

    private static int applyNamed(int eff, Seq<Entry> named, TriTermSession session){
        named.sort((a, b) -> {
            int c = Integer.compare(a.scopeRank(), b.scopeRank());
            if(c != 0) return c;
            c = Integer.compare(a.principalRank(), b.principalRank());
            if(c != 0) return c;
            return Integer.compare(a.order, b.order);
        });
        for(Entry e : named){
            if(principalMatches(e, session)) eff = applyOp(eff, e.mode, e.op);
        }
        return eff;
    }

    /** 基础三段（不看会话），用于 getfacl/ls -l。 */
    public static int[] baseMode(Building building){
        int[] cls = new int[]{7, 7, 0};
        if(building == null) return cls;
        for(Entry e : entries){
            if(!matches(e, building, null)) continue;
            if("owner".equals(e.principal)) cls[0] = applyOp(cls[0], e.mode, e.op);
            else if("group".equals(e.principal)) cls[1] = applyOp(cls[1], e.mode, e.op);
            else if("other".equals(e.principal)) cls[2] = applyOp(cls[2], e.mode, e.op);
        }
        return cls;
    }

    public static int[] baseMode(Unit unit){
        int[] cls = new int[]{7, 7, 0};
        if(unit == null) return cls;
        for(Entry e : entries){
            if(!matches(e, unit, null)) continue;
            if("owner".equals(e.principal)) cls[0] = applyOp(cls[0], e.mode, e.op);
            else if("group".equals(e.principal)) cls[1] = applyOp(cls[1], e.mode, e.op);
            else if("other".equals(e.principal)) cls[2] = applyOp(cls[2], e.mode, e.op);
        }
        return cls;
    }

    private static int applyOp(int current, int bits, char op){
        if(op == '+') return current | bits;
        if(op == '-') return current & ~bits;
        return bits;
    }

    private static boolean matches(Entry e, Building b, TriTermSession session){
        if(b == null) return false;
        if(isUnitScope(e.scope)) return false;
        if(!e.scope.equals("all")){
            if("team".equals(e.scope) && !e.key.equalsIgnoreCase(b.team.name)) return false;
            if("type".equals(e.scope) && !e.key.equalsIgnoreCase(b.block.name)) return false;
            if("type-team".equals(e.scope)
                    && (!e.key.endsWith("|" + b.team.name) || !e.key.startsWith(b.block.name + "|"))) return false;
            if("building".equals(e.scope) && (!e.key.equals(pos(b)) || !e.map.equals(mapKey()))) return false;
        }
        if(e.def){
            return createdAt(b) > e.since;
        }
        if(e.hasUntil){
            long c = createdAt(b);
            return c < 0 || c <= e.until;
        }
        return true;
    }

    private static boolean matches(Entry e, Unit unit, TriTermSession session){
        if(unit == null || !isUnitScope(e.scope)) return false;
        if("unit-team".equals(e.scope) && !e.key.equalsIgnoreCase(unit.team.name)) return false;
        if("unit-type".equals(e.scope) && (unit.type == null || !e.key.equalsIgnoreCase(unit.type.name))) return false;
        if("unit-type-team".equals(e.scope)){
            if(unit.type == null) return false;
            String[] pair = e.key.split("\\|", 2);
            if(pair.length < 2 || !pair[0].equalsIgnoreCase(unit.type.name) || !pair[1].equalsIgnoreCase(unit.team.name)) return false;
        }
        if("unit".equals(e.scope) && (!e.key.equals(String.valueOf(unit.id)) || !e.map.equals(mapKey()))) return false;
        if(e.def){
            return createdAt(unit) > e.since;
        }
        if(e.hasUntil){
            long c = createdAt(unit);
            return c <= e.until;
        }
        return true;
    }

    private static long createdAt(Unit unit){
        return unit == null ? -1 : unit.id;
    }

    /** 增加或替换一条规则（同范围/主体/地图/def 视为同一条）。 */
    public static Entry put(String scope, String key, String map, String principal, int mode, char op, boolean def, boolean recursive){
        Entry e = find(scope, key, map, principal, def);
        if(e == null){
            e = new Entry();
            e.scope = scope;
            e.key = key == null ? "" : key;
            e.map = map == null ? "" : map;
            e.principal = principal;
            e.def = def;
            e.hasSince = false;
            e.hasUntil = false;
            entries.add(e);
            if(entries.size > 1000) entries.remove(0);
        }
        e.mode = mode;
        e.op = op;
        e.order = ++orderCounter;
        if(def) e.hasSince = false;
        if(recursive) e.hasUntil = false;
        return e;
    }

    /** 记录默认继承的起点（-d）。 */
    public static void markDefault(Entry e){
        e.hasSince = true;
        e.since = timeMark(e.scope);
        e.hasUntil = false;
    }

    /** 记录“只影响现存对象”的终点（-R）。 */
    public static void markRecursive(Entry e){
        e.hasUntil = true;
        e.until = timeMark(e.scope);
        e.hasSince = false;
    }

    private static long timeMark(String scope){
        if(!isUnitScope(scope)) return counter;
        long max = -1;
        for(Unit u : Groups.unit){
            max = Math.max(max, u.id);
        }
        return max;
    }

    public static Entry find(String scope, String key, String map, String principal, boolean def){
        for(Entry e : entries){
            if(e.scope.equals(scope) && e.key.equals(key == null ? "" : key)
                    && e.map.equals(map == null ? "" : map)
                    && e.principal.equals(principal) && e.def == def){
                return e;
            }
        }
        return null;
    }

    /** 撤销命名主体（getfacl -x）。 */
    public static int remove(String scope, String key, String map, String principal){
        int removed = 0;
        for(int i = entries.size - 1; i >= 0; i--){
            Entry e = entries.get(i);
            if(e.scope.equals(scope) && e.key.equals(key) && e.map.equals(map)
                    && e.principal.equals(principal) && (e.principal.startsWith("user:") || e.principal.startsWith("grp:"))){
                entries.remove(i);
                removed++;
            }
        }
        if(removed > 0) save();
        return removed;
    }

    /** 清空扩展项（getfacl -b），保留 owner/group/other 基础位。 */
    public static int removeExtended(String scope, String key, String map, boolean def){
        int removed = 0;
        for(int i = entries.size - 1; i >= 0; i--){
            Entry e = entries.get(i);
            if(e.scope.equals(scope) && e.key.equals(key) && e.map.equals(map) && e.def == def
                    && (e.principal.startsWith("user:") || e.principal.startsWith("grp:"))){
                entries.remove(i);
                removed++;
            }
        }
        if(removed > 0) save();
        return removed;
    }

    public static Seq<Entry> namedFor(String scope, String key, String map, boolean def){
        Seq<Entry> out = new Seq<>();
        for(Entry e : entries){
            if(e.scope.equals(scope) && e.key.equals(key) && e.map.equals(map) && e.def == def
                    && (e.principal.startsWith("user:") || e.principal.startsWith("grp:"))){
                out.add(e);
            }
        }
        return out;
    }

    public static Seq<Entry> entries(){
        return entries;
    }

    public static void save(){
        try{
            Jval root = Jval.newObject();
            root.put("version", "3");
            Jval arr = Jval.newArray();
            for(Entry e : entries){
                Jval o = Jval.newObject();
                o.put("scope", e.scope);
                o.put("key", e.key);
                o.put("map", e.map);
                o.put("principal", e.principal);
                o.put("mode", Integer.toString(e.mode));
                o.put("op", String.valueOf(e.op));
                o.put("order", Integer.toString(e.order));
                o.put("def", e.def ? "1" : "0");
                o.put("hasSince", e.hasSince ? "1" : "0");
                o.put("hasUntil", e.hasUntil ? "1" : "0");
                o.put("since", Long.toString(e.since));
                o.put("until", Long.toString(e.until));
                arr.add(o);
            }
            root.put("entries", arr);
            file().writeString(root.toString(Jval.Jformat.plain));
        }catch(Throwable t){
            Log.err("[TriTerm] 保存 ACL 失败", t);
        }
    }

    private static void load(){
        try{
            Fi f = file();
            if(!f.exists()) return;
            Jval root = Jval.read(f.readString());
            if(!root.has("entries") || !root.get("entries").isArray()) return;
            for(Jval o : root.get("entries").asArray()){
                try{
                    Entry e = new Entry();
                    e.scope = o.getString("scope", "building");
                    e.key = o.getString("key", "");
                    e.map = o.getString("map", "");
                    e.principal = o.getString("principal", "other");
                    e.mode = Integer.parseInt(o.getString("mode", "0"));
                    e.op = (o.getString("op", "=")).isEmpty() ? '=' : o.getString("op", "=").charAt(0);
                    e.order = Integer.parseInt(o.getString("order", "0"));
                    e.def = "1".equals(o.getString("def", "0"));
                    e.hasSince = "1".equals(o.getString("hasSince", "0"));
                    e.hasUntil = "1".equals(o.getString("hasUntil", "0"));
                    e.since = Long.parseLong(o.getString("since", "0"));
                    e.until = Long.parseLong(o.getString("until", "0"));
                    entries.add(e);
                    orderCounter = Math.max(orderCounter, e.order);
                }catch(Throwable ignored){
                }
            }
        }catch(Throwable t){
            Log.err("[TriTerm] 读取 ACL 失败", t);
        }
    }

    private static Fi file(){
        return Core.files.local("tri-term-acl.json");
    }

    /** /etc/acl 内容。 */
    public static String dump(){        StringBuilder sb = new StringBuilder();
        sb.append("# TriTerm ACL store (map: ").append(mapKey()).append(")\n");
        if(entries.isEmpty()){
            sb.append("# (empty)\n");
        }
        for(Entry e : entries){
            sb.append(e.text()).append('\n');
        }
        return sb.toString();
    }

    /** getfacl 的正文（不含 # file 头）。 */
    public static String bodyFor(String scope, String key, String map, boolean def){
        int[] cls = scopeBase(scope, key, map, def);
        StringBuilder sb = new StringBuilder();
        sb.append("user::").append(rwx(cls[0])).append('\n');
        sb.append("group::").append(rwx(cls[1])).append('\n');
        sb.append("other::").append(rwx(cls[2])).append('\n');
        for(Entry e : namedFor(scope, key, map, def)){
            String who = e.principal.startsWith("user:") ? "user:" + e.principal.substring(5) : "group:" + e.principal.substring(4);
            sb.append(who).append(':').append(rwx(e.mode)).append('\n');
        }
        return sb.toString();
    }

    private static int[] scopeBase(String scope, String key, String map, boolean def){
        int[] cls = new int[]{7, 7, 0};
        for(Entry e : entries){
            if(!e.scope.equals(scope) || !e.key.equals(key) || !e.map.equals(map) || e.def != def) continue;
            if("owner".equals(e.principal)) cls[0] = applyOp(cls[0], e.mode, e.op);
            else if("group".equals(e.principal)) cls[1] = applyOp(cls[1], e.mode, e.op);
            else if("other".equals(e.principal)) cls[2] = applyOp(cls[2], e.mode, e.op);
        }
        return cls;
    }

    /** stat 里的 ACL 段。 */
    public static String statText(Building b){
        if(b == null) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("# ACL for ").append("/dev/buildings/").append(pos(b)).append('\n');
        sb.append("user::").append(rwx(baseMode(b)[0])).append('\n');
        sb.append("group::").append(rwx(baseMode(b)[1])).append('\n');
        sb.append("other::").append(rwx(baseMode(b)[2])).append('\n');
        for(Entry e : namedFor("building", pos(b), mapKey(), false)){
            String who = e.principal.startsWith("user:") ? "user:" + e.principal.substring(5) : "group:" + e.principal.substring(4);
            sb.append(who).append(':').append(rwx(e.mode)).append('\n');
        }
        return sb.toString();
    }

    /** 单位实例的 ACL 文本（stat 用）。 */
    public static String statText(Unit u){
        if(u == null) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("# ACL for /dev/units/").append(u.id).append('\n');
        sb.append("user::").append(rwx(baseMode(u)[0])).append('\n');
        sb.append("group::").append(rwx(baseMode(u)[1])).append('\n');
        sb.append("other::").append(rwx(baseMode(u)[2])).append('\n');
        for(Entry e : namedFor("unit", String.valueOf(u.id), mapKey(), false)){
            String who = e.principal.startsWith("user:") ? "user:" + e.principal.substring(5) : "group:" + e.principal.substring(4);
            sb.append(who).append(':').append(rwx(e.mode)).append('\n');
        }
        return sb.toString();
    }

    /** 目标解析结果：路径对应的一批方块/单位与规则范围。 */
    public static class Target{
        public boolean ok;
        public String error;
        public String path;
        public String scope;
        public String key = "";
        public String map = "";
        public Seq<Building> buildings = new Seq<>();
        public Seq<Unit> units = new Seq<>();

        public String root(){
            switch(scope){
                case "type": return "/dev/buildings/by-type/" + key;
                case "team": return "/dev/buildings/by-team/" + key;
                case "type-team": {
                    String[] p = key.split("\\|", 2);
                    return "/dev/buildings/by-type/" + p[0] + "/by-team/" + p[1];
                }
                case "all": return "/dev/buildings";
                case "unit-type": return "/dev/units/by-type/" + key;
                case "unit-team": return "/dev/units/by-team/" + key;
                case "unit-type-team": {
                    String[] p = key.split("\\|", 2);
                    return "/dev/units/by-type/" + p[0] + "/by-team/" + p[1];
                }
                case "unit-all": return "/dev/units";
                case "unit": return "/dev/units/" + key;
                default: return path;
            }
        }

        public String aclPath(){
            if("building".equals(scope)){
                return "/dev/buildings/" + key;
            }
            if("unit".equals(scope)){
                return "/dev/units/" + key;
            }
            return root();
        }

        public boolean single(){
            return "building".equals(scope) || "unit".equals(scope);
        }
    }

    /** 解析 chmod/setfacl/getfacl 的目标路径；不支持的范围返回错误说明。 */
    public static Target target(String path){
        Target t = new Target();
        t.path = path;
        t.map = mapKey();
        String p = TriTermFs.alias(TriTermFs.normalize(path));

        if(p.startsWith("/dev/units")){
            return unitTarget(t, p);
        }
        if(!(p.equals("/dev/buildings") || p.startsWith("/dev/buildings/"))){
            t.error = "Operation not supported: ACL 只支持 /dev/buildings、/dev/units 及其视图";
            return t;
        }

        if(p.equals("/dev/buildings")){
            t.scope = "all";
            for(Building b : TriTermFs.allBuildings()){
                t.buildings.add(b);
            }
            t.ok = true;
            return t;
        }

        String rest = p.substring("/dev/buildings/".length());
        String[] parts = rest.split("/");

        if(parts.length == 1 && parts[0].contains(",")){
            int[] xy = TriTermFs.parseCoord(parts[0]);
            Building b = xy == null ? null : TriTermFs.buildingAt(xy[0], xy[1]);
            if(b == null){
                t.error = "No such building: " + p;
                return t;
            }
            t.scope = "building";
            t.key = TriTermFs.pos(b);
            t.buildings.add(b);
            t.ok = true;
            return t;
        }

        if(parts.length >= 2 && "by-type".equals(parts[0])){
            String block = parts[1];
            if(Vars.content.block(block) == null){
                t.error = "No such block type: " + block;
                return t;
            }
            if(parts.length == 2){
                t.scope = "type";
                t.key = Vars.content.block(block).name;
            }else if(parts.length == 4 && "by-team".equals(parts[2])){
                Team team = TriTermOwner.teamByName(parts[3]);
                if(team == null){
                    t.error = "No such team: " + parts[3];
                    return t;
                }
                t.scope = "type-team";
                t.key = Vars.content.block(block).name + "|" + team.name;
            }else{
                t.error = "Not a directory: " + p;
                return t;
            }
        }else if(parts.length >= 2 && "by-team".equals(parts[0])){
            Team team = TriTermOwner.teamByName(parts[1]);
            if(team == null){
                t.error = "No such team: " + parts[1];
                return t;
            }
            if(parts.length == 2){
                t.scope = "team";
                t.key = team.name;
            }else if(parts.length == 4 && "by-type".equals(parts[2])){
                if(Vars.content.block(parts[3]) == null){
                    t.error = "No such block type: " + parts[3];
                    return t;
                }
                t.scope = "type-team";
                t.key = Vars.content.block(parts[3]).name + "|" + team.name;
            }else{
                t.error = "Not a directory: " + p;
                return t;
            }
        }else{
            t.error = "No such building or view: " + p;
            return t;
        }

        t.buildings = TriTermFs.buildingsIn(t.scope, t.key);
        t.ok = true;
        return t;
    }

    /** 解析 /dev/units 及其视图。 */
    private static Target unitTarget(Target t, String p){
        if(p.equals("/dev/units")){
            t.scope = "unit-all";
            t.units = TriTermFs.allUnits();
            t.ok = true;
            return t;
        }
        if(!p.startsWith("/dev/units/")){
            t.error = "No such unit path: " + p;
            return t;
        }
        String rest = p.substring("/dev/units/".length());
        String[] parts = rest.split("/");
        if(parts.length == 1 && !"by-type".equals(parts[0]) && !"by-team".equals(parts[0])){
            int id = TriTermFs.unitId(parts[0]);
            Unit u = id < 0 ? null : TriTermProc.findUnit(id);
            if(u == null){
                t.error = "No such unit: " + p;
                return t;
            }
            t.scope = "unit";
            t.key = String.valueOf(u.id);
            t.units.add(u);
            t.ok = true;
            return t;
        }
        if(parts.length >= 2 && "by-type".equals(parts[0])){
            UnitType type = Vars.content.unit(parts[1]);
            if(type == null){
                t.error = "No such unit type: " + parts[1];
                return t;
            }
            if(parts.length == 2){
                t.scope = "unit-type";
                t.key = type.name;
            }else if(parts.length == 4 && "by-team".equals(parts[2])){
                Team team = TriTermOwner.teamByName(parts[3]);
                if(team == null){
                    t.error = "No such team: " + parts[3];
                    return t;
                }
                t.scope = "unit-type-team";
                t.key = type.name + "|" + team.name;
            }else{
                t.error = "Not a directory: " + p;
                return t;
            }
        }else if(parts.length >= 2 && "by-team".equals(parts[0])){
            Team team = TriTermOwner.teamByName(parts[1]);
            if(team == null){
                t.error = "No such team: " + parts[1];
                return t;
            }
            if(parts.length == 2){
                t.scope = "unit-team";
                t.key = team.name;
            }else if(parts.length == 4 && "by-type".equals(parts[2])){
                UnitType type = Vars.content.unit(parts[3]);
                if(type == null){
                    t.error = "No such unit type: " + parts[3];
                    return t;
                }
                t.scope = "unit-type-team";
                t.key = type.name + "|" + team.name;
            }else{
                t.error = "Not a directory: " + p;
                return t;
            }
        }else{
            t.error = "No such unit or view: " + p;
            return t;
        }
        t.units = TriTermFs.unitsIn(t.scope, t.key);
        t.ok = true;
        return t;
    }

    /** 兼容旧调用：返回方块集合。 */
    public static Seq<Building> targetBuildings(String path){
        Target t = target(path);
        return t.ok ? t.buildings : new Seq<>();
    }

    /** 默认规则落盘入口，供 setfacl 调用。 */
    public static Entry ensure(String scope, String key, String map, String principal, int mode, char op, boolean def, boolean recursive){
        Entry e = put(scope, key, map, principal, mode, op, def, recursive);
        if(def) markDefault(e);
        else if(recursive && !("building".equals(scope) || "unit".equals(scope))) markRecursive(e);
        save();
        return e;
    }
}
