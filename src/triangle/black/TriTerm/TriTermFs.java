package triangle.black.TriTerm;

import arc.Core;
import arc.files.Fi;
import arc.scene.Element;
import arc.scene.ui.layout.Table;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Time;
import mindustry.Vars;
import mindustry.game.Rules;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.gen.Bullet;
import mindustry.gen.Groups;
import mindustry.gen.Unit;
import mindustry.type.Item;
import mindustry.type.Liquid;
import mindustry.type.UnitType;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.environment.Floor;
import triangle.black.TriDebugMode;

import java.util.Locale;

/**
 * TriTerm v1.2 虚拟文件系统。
 *
 * <p>挂载点：{@code /proc} 运行时、{@code /proc/sys} 可写开关、{@code /sys} 内核信息、
 * {@code /dev} 实体与 ACL、{@code /world} 地图、{@code /content} 内容注册表、
 * {@code /ui} 整棵 Scene 树、{@code /etc} 账号/组/ACL、{@code /home} 脚本、{@code /var/log} 审计。
 *
 * <p>权限：普通用户读取方块与单位实例受 ACL 的 {@code r} 位约束（默认同队可读、其他队伍不可读）；
 * 所有写入、kill、ACL 修改与存档活化仅 root（调试模式）可用（{@code w}/{@code x} 硬约束为 root）。
 * 读方块/单位/UI/世界/内容等属性不区分身份（方块与单位实例、ps/pgrep、/world/tiles 等对局读取按 ACL 可读集合过滤）。
 */
public class TriTermFs{

    public static final String VERSION = "Tri Linux 1.2";

    public static final Seq<String> DIRS = Seq.with(
        "/", "/proc", "/proc/tri", "/proc/sys", "/proc/sys/tri", "/proc/sys/tri/render", "/proc/sys/tri/rules",
        "/sys", "/sys/kernel",
        "/dev", "/dev/units", "/dev/units/by-type", "/dev/units/by-team", "/dev/buildings", "/dev/buildings/by-type", "/dev/buildings/by-team", "/dev/logic",
        "/world", "/world/buildings", "/world/units", "/world/tiles", "/worlds", "/mnt",
        "/content", "/content/blocks", "/content/items", "/content/units", "/content/liquids",
        "/home", "/var", "/var/log", "/bin", "/tmp", "/etc"
    );

    public static final Seq<String> PROC_FILES = Seq.with("wave", "wavetime", "tps", "entities", "version", "uptime", "tick", "ref");

    public static final Seq<String> RULE_KEYS = Seq.with(
        "waves", "waveTimer", "waveSpacing", "initialWaveSpacing", "unitCap",
        "infiniteResources", "buildSpeedMultiplier", "unitBuildSpeedMultiplier",
        "unitDamageMultiplier", "unitHealthMultiplier", "unitCostMultiplier",
        "solarMultiplier", "blockHealthMultiplier", "blockDamageMultiplier",
        "reactorExplosions", "canGameOver", "fog", "lighting"
    );

    private static final ObjectMap<String, String> homeFiles = new ObjectMap<>();
    private static final Seq<String> homeUsers = Seq.with(TriTermSession.ROOT_USER, TriTermSession.DEFAULT_USER);
    private static final StringBuilder termLog = new StringBuilder();

    static{
        homeFiles.put("/home/TriSelf/.trishrc", "# TriSelf shell rc\n# 支持的命令见 help\n");
        homeFiles.put("/home/someone/.trishrc", "# someone shell rc\n# 支持的命令见 help\n");
    }

    private TriTermFs(){}

    // ---------------------------------------------------------------- 路径

    /** 规范化路径：处理 ~、相对路径、. 与 ..（不依赖会话）；模组开发环境路径保持原样。 */
    public static String normalize(String path){
        if(path == null || path.isEmpty()) return "/";
        if(TriTermDev.isDevPath(path)) return path;
        Seq<String> parts = new Seq<>();
        for(String p : path.split("/")){
            if(p.isEmpty() || p.equals(".")) continue;
            if(p.equals("..")){
                if(parts.size > 0) parts.remove(parts.size - 1);
            }else{
                parts.add(p);
            }
        }
        return "/" + parts.toString("/");
    }

    /** 世界路径别名：/world/buildings/&lt;x,y&gt;... → /dev/buildings/...，/world/units/&lt;id&gt;... → /dev/units/...。 */
    public static String alias(String path){
        if(path == null) return null;
        if(path.startsWith("/world/buildings/")) return "/dev/buildings/" + path.substring("/world/buildings/".length());
        if(path.startsWith("/world/units/")) return "/dev/units/" + path.substring("/world/units/".length());
        return path;
    }

    public static String resolve(TriTermSession session, String path){
        if(path == null || path.isEmpty()) return session.cwd;
        // @ 是当前引用别名：@ 等价于引用路径，@/子路径 等价于在引用对象下继续寻址。
        if(path.equals("@") || path.startsWith("@/")){
            String ref = TriTermRef.path();
            if(ref != null) path = ref + path.substring(1);
        }
        // 模组开发环境路径（pkg.Class#field）不走 cwd 相对路径。
        if(TriTermDev.isDevPath(path)) return path;
        if(path.equals("~")) return session.home;
        if(path.startsWith("~/")) path = session.home + path.substring(1);
        if(!path.startsWith("/")) path = (session.cwd.equals("/") ? "" : session.cwd) + "/" + path;
        return normalize(path);
    }

    public static boolean isHome(String path){
        return path != null && path.startsWith("/home/") && path.indexOf('/', 6) < 0;
    }

    public static void ensureHome(String user){
        if(user == null || user.isEmpty()) return;
        if(!homeUsers.contains(user, false)) homeUsers.add(user);
        String rc = "/home/" + user + "/.trishrc";
        if(!homeFiles.containsKey(rc)) homeFiles.put(rc, "# " + user + " shell rc\n# 支持的命令见 help\n");
    }

    // ---------------------------------------------------------------- 目录判定

    public static boolean isDir(String path){
        String p = alias(normalize(path));
        if(TriTermDev.isDevPath(p)) return TriTermDev.isDir(p);
        if(DIRS.contains(p, false)) return true;
        if(isHome(p)) return true;
        if(TriTermWorlds.isMntPath(p)){
            if(p.equals(TriTermWorlds.MNT)) return true;
            TriTermWorlds.Archive m = TriTermWorlds.mountedArchive();
            return m != null && TriTermWorlds.isDir(TriTermWorlds.MOUNT + "/" + m.name + TriTermWorlds.mntSub(p));
        }
        if(TriTermWorlds.isPath(p)) return TriTermWorlds.isDir(p);
        if(TriTermUiTree.isUiPath(p)) return uiIsDir(p);

        if(p.startsWith("/dev/units/")){
            String[] parts = p.substring("/dev/units/".length()).split("/");
            if(parts.length >= 1 && "by-type".equals(parts[0])){
                if(parts.length == 2) return Vars.content.unit(parts[1]) != null;
                if(parts.length == 3 && "by-team".equals(parts[2])) return Vars.content.unit(parts[1]) != null;
                if(parts.length == 4 && "by-team".equals(parts[2])){
                    return Vars.content.unit(parts[1]) != null && TriTermOwner.teamByName(parts[3]) != null;
                }
                return false;
            }
            if(parts.length >= 1 && "by-team".equals(parts[0])){
                if(parts.length == 2) return TriTermOwner.teamByName(parts[1]) != null;
                if(parts.length == 3 && "by-type".equals(parts[2])) return TriTermOwner.teamByName(parts[1]) != null;
                if(parts.length == 4 && "by-type".equals(parts[2])){
                    return TriTermOwner.teamByName(parts[1]) != null && Vars.content.unit(parts[3]) != null;
                }
                return false;
            }
            Unit u = unit(p);
            return u != null && TriTermInstance.isDir(u, unitRest(p));
        }

        if(p.startsWith("/dev/buildings/")){
            String[] parts = p.substring("/dev/buildings/".length()).split("/");
            if(parts.length >= 1 && "by-type".equals(parts[0])){
                if(parts.length == 2) return Vars.content.block(parts[1]) != null;
                if(parts.length == 3) return Vars.content.block(parts[1]) != null;
                if(parts.length == 4 && "by-team".equals(parts[2])){
                    return Vars.content.block(parts[1]) != null && TriTermOwner.teamByName(parts[3]) != null;
                }
                return false;
            }
            if(parts.length >= 1 && "by-team".equals(parts[0])){
                if(parts.length == 2) return TriTermOwner.teamByName(parts[1]) != null;
                if(parts.length == 3) return TriTermOwner.teamByName(parts[1]) != null;
                if(parts.length == 4 && "by-type".equals(parts[2])){
                    return TriTermOwner.teamByName(parts[1]) != null && Vars.content.block(parts[3]) != null;
                }
                return false;
            }
            if(parts.length == 1){
                int[] xy = parseCoord(parts[0]);
                return xy != null && buildingAt(xy[0], xy[1]) != null;
            }
            int[] xy = parseCoord(parts[0]);
            Building b = xy == null ? null : buildingAt(xy[0], xy[1]);
            return b != null && TriTermInstance.isDir(b, joinFrom(parts, 1));
        }

        if(p.startsWith("/content/")){
            String[] parts = p.substring("/content/".length()).split("/");
            if(parts.length == 2){
                if("blocks".equals(parts[0])) return Vars.content.block(parts[1]) != null;
                if("items".equals(parts[0])) return Vars.content.item(parts[1]) != null;
                if("units".equals(parts[0])) return Vars.content.unit(parts[1]) != null;
                if("liquids".equals(parts[0])) return Vars.content.liquid(parts[1]) != null;
            }
            return false;
        }

        if(p.startsWith("/world/")){
            String[] parts = p.substring("/world/".length()).split("/");
            if(parts.length == 1){
                int[] xy = parseCoord(parts[0]);
                return xy != null && tile(xy[0], xy[1]) != null;
            }
            return false;
        }
        return false;
    }

    public static boolean exists(String path){
        String p = alias(normalize(path));
        if(TriTermDev.isDevPath(p)) return TriTermDev.exists(p);
        if(isDir(p)) return true;
        if(TriTermWorlds.isMntPath(p)){
            if(p.equals(TriTermWorlds.MNT)) return true;
            TriTermWorlds.Archive m = TriTermWorlds.mountedArchive();
            return m != null && TriTermWorlds.exists(TriTermWorlds.MOUNT + "/" + m.name + TriTermWorlds.mntSub(p));
        }
        if(TriTermWorlds.isPath(p)) return TriTermWorlds.exists(p);
        if(homeFiles.containsKey(p)) return true;
        if(p.startsWith("/proc/tri/")) return PROC_FILES.contains(p.substring("/proc/tri/".length()), false);
        if(p.startsWith("/proc/sys/tri/")){
            String rest = p.substring("/proc/sys/tri/".length());
            if(rest.equals("wave") || rest.equals("wavetime") || rest.equals("timescale") || rest.equals("weather")) return true;
            if(rest.equals("render/zoom")) return true;
            if(rest.startsWith("rules/")) return RULE_KEYS.contains(rest.substring(6), false);
            return false;
        }
        if(p.equals("/sys/kernel/version")) return true;
        if(p.equals("/etc/passwd") || p.equals("/etc/group") || p.equals("/etc/acl")) return true;
        if(p.equals("/var/log/term.log") || p.equals("/var/log/journal")) return true;
        if(p.startsWith("/bin/")) return binNames().contains(p.substring(5), false);
        if(TriTermUiTree.isUiPath(p)) return uiExists(p);
        if(p.startsWith("/dev/buildings/")) return buildingFile(p);
        if(p.startsWith("/dev/units/")) return unitFile(p);
        if(p.startsWith("/dev/logic/")) return building(p) != null;
        if(p.startsWith("/world/")){
            if(p.equals("/world/width") || p.equals("/world/height") || p.equals("/world/tile_count")
                    || p.equals("/world/build_count") || p.equals("/world/unit_count")) return true;
            return worldFile(p);
        }
        if(p.startsWith("/content/")) return contentFile(p);
        return false;
    }

    // ---------------------------------------------------------------- 列举

    public static Seq<String> list(TriTermSession session, String path){
        String p = alias(normalize(path));
        Seq<String> out = new Seq<>();
        if(TriTermDev.isDevPath(p)) return TriTermDev.list(p);
        if(p.equals("/")){
            out.addAll("proc", "sys", "dev", "world", "worlds", "mnt", "content", "ui", "etc", "home", "var", "bin", "tmp");
            return out;
        }
        if(p.equals(TriTermWorlds.MNT)){
            // /mnt 默认存在但为空；挂载后就是存档根目录。普通用户只能看到空挂载点。
            if(session != null && !session.isRoot()) return out;
            TriTermWorlds.Archive m = TriTermWorlds.mountedArchive();
            return m == null ? out : TriTermWorlds.list(TriTermWorlds.MOUNT + "/" + m.name);
        }
        if(TriTermWorlds.isMntPath(p)){
            if(session != null && !session.isRoot()) return out;
            TriTermWorlds.Archive m = TriTermWorlds.mountedArchive();
            if(m == null) return out;
            return TriTermWorlds.list(TriTermWorlds.MOUNT + "/" + m.name + TriTermWorlds.mntSub(p));
        }
        if(TriTermWorlds.isPath(p)){
            Seq<String> items = TriTermWorlds.list(p);
            if(session != null && !session.isRoot() && !p.equals(TriTermWorlds.MOUNT)){
                String rest = TriTermWorlds.sub(p);
                if(rest.isEmpty()){
                    Seq<String> filtered = new Seq<>();
                    for(String item : items){
                        if(item.equals("wave") || item.equals("version") || item.equals("loaded")) filtered.add(item);
                    }
                    return filtered;
                }
                return out;
            }
            return items;
        }
        if(p.equals("/proc")){
            out.addAll("tri", "sys");
        }else if(p.equals("/proc/tri")){
            out.addAll(PROC_FILES);
        }else if(p.equals("/proc/sys")){
            out.add("tri");
        }else if(p.equals("/proc/sys/tri")){
            out.addAll("wave", "wavetime", "timescale", "weather", "render", "rules");
        }else if(p.equals("/proc/sys/tri/render")){
            out.add("zoom");
        }else if(p.equals("/proc/sys/tri/rules")){
            out.addAll(RULE_KEYS);
        }else if(p.equals("/sys")){
            out.add("kernel");
        }else if(p.equals("/sys/kernel")){
            out.add("version");
        }else if(p.equals("/dev")){
            out.addAll("units", "buildings", "logic");
        }else if(p.equals("/dev/units")){
            out.addAll("by-type", "by-team");
            int count = 0;
            for(Unit u : readableUnits(session)){
                if(count++ >= 400) break;
                out.add(String.valueOf(u.id));
            }
        }else if(p.equals("/dev/units/by-type")){
            Seq<String> names = new Seq<>();
            for(Unit u : readableUnits(session)){
                if(u.type != null && !names.contains(u.type.name, false)) names.add(u.type.name);
            }
            out.addAll(names);
        }else if(p.startsWith("/dev/units/by-type/")){
            String[] parts = p.substring("/dev/units/by-type/".length()).split("/");
            if(parts.length == 1){
                out.add("by-team");
                for(Unit u : unitsIn(session, "unit-type", parts[0])){
                    out.add(String.valueOf(u.id));
                }
            }else if(parts.length == 3 && "by-team".equals(parts[1])){
                for(Unit u : unitsIn(session, "unit-type-team", parts[0] + "|" + parts[2])){
                    out.add(String.valueOf(u.id));
                }
            }
        }else if(p.equals("/dev/units/by-team")){
            for(Team team : Team.all){
                if(unitTeamActive(session, team)) out.add(team.name);
            }
        }else if(p.startsWith("/dev/units/by-team/")){
            String[] parts = p.substring("/dev/units/by-team/".length()).split("/");
            if(parts.length == 1){
                out.add("by-type");
                for(Unit u : unitsIn(session, "unit-team", parts[0])){
                    out.add(String.valueOf(u.id));
                }
            }else if(parts.length == 3 && "by-type".equals(parts[1])){
                for(Unit u : unitsIn(session, "unit-type-team", parts[2] + "|" + parts[0])){
                    out.add(String.valueOf(u.id));
                }
            }
        }else if(p.startsWith("/dev/units/")){
            Unit u = unit(p);
            if(u != null && TriTermAcl.canRead(session, u)){
                out.addAll(TriTermInstance.list(u, unitRest(p)));
            }
        }else if(p.equals("/dev/buildings")){
            out.addAll("by-type", "by-team");
            int count = 0;
            for(Building b : readableBuildings(session)){
                if(count++ >= 400) break;
                out.add(pos(b));
            }
        }else if(p.equals("/dev/buildings/by-type")){
            Seq<String> names = new Seq<>();
            for(Building b : readableBuildings(session)){
                if(!names.contains(b.block.name, false)) names.add(b.block.name);
            }
            out.addAll(names);
        }else if(p.startsWith("/dev/buildings/by-type/")){
            String[] parts = p.substring("/dev/buildings/by-type/".length()).split("/");
            if(parts.length == 1){
                out.add("by-team");
                for(Building b : buildingsIn(session, "type", parts[0])){
                    out.add(pos(b));
                }
            }else if(parts.length == 3 && "by-team".equals(parts[1])){
                for(Building b : buildingsIn(session, "type-team", parts[0] + "|" + parts[2])){
                    out.add(pos(b));
                }
            }
        }else if(p.equals("/dev/buildings/by-team")){
            for(Team team : Team.all){
                if(teamActive(session, team)) out.add(team.name);
            }
        }else if(p.startsWith("/dev/buildings/by-team/")){
            String[] parts = p.substring("/dev/buildings/by-team/".length()).split("/");
            if(parts.length == 1){
                out.add("by-type");
                for(Building b : buildingsIn(session, "team", parts[0])){
                    out.add(pos(b));
                }
            }else if(parts.length == 3 && "by-type".equals(parts[1])){
                for(Building b : buildingsIn(session, "type-team", parts[2] + "|" + parts[0])){
                    out.add(pos(b));
                }
            }
        }else if(p.startsWith("/dev/buildings/")){
            Building b = building(p);
            if(b != null && TriTermAcl.canRead(session, b)){
                out.addAll(TriTermInstance.list(b, buildingRest(p)));
            }
        }else if(p.equals("/dev/logic")){
            for(Building b : readableBuildings(session)){
                if(b.block instanceof mindustry.world.blocks.logic.LogicBlock) out.add(pos(b));
            }
        }else if(p.equals("/world")){
            out.addAll("width", "height", "tile_count", "build_count", "unit_count", "buildings", "units", "tiles");
        }else if(p.equals("/world/buildings")){
            int count = 0;
            for(Building b : readableBuildings(session)){
                if(count++ >= 400) break;
                out.add(pos(b));
            }
        }else if(p.equals("/world/units")){
            int count = 0;
            for(Unit u : readableUnits(session)){
                if(count++ >= 400) break;
                out.add(String.valueOf(u.id));
            }
        }else if(p.equals("/world/tiles")){
            // 列出完整坐标网格而不是跳过不可读方块所在的格，避免坐标缺口暴露其他队伍方块的位置。
            int count = 0;
            for(int y = 0; y < Vars.world.height() && count < 400; y++){
                for(int x = 0; x < Vars.world.width() && count < 400; x++){
                    out.add(x + "," + y);
                    count++;
                }
            }
        }else if(p.startsWith("/world/")){
            out.addAll("x", "y", "block", "floor", "overlay", "team", "building");
        }else if(p.equals("/content")){
            out.addAll("blocks", "items", "units", "liquids");
        }else if(p.equals("/content/blocks")){
            Vars.content.blocks().each(b -> out.add(b.name));
        }else if(p.equals("/content/items")){
            Vars.content.items().each(i -> out.add(i.name));
        }else if(p.equals("/content/units")){
            Vars.content.units().each(u -> out.add(u.name));
        }else if(p.equals("/content/liquids")){
            Vars.content.liquids().each(l -> out.add(l.name));
        }else if(p.startsWith("/content/")){
            Object target = contentTarget(p);
            if(target != null) out.addAll(TriTermProperty.list(target));
        }else if(p.equals("/etc")){
            out.addAll("passwd", "group", "acl");
        }else if(p.equals("/home")){
            if(session != null && !session.isRoot()){
                if(homeUsers.contains(session.user, false)) out.add(session.user);
            }else{
                out.addAll(homeUsers);
            }
        }else if(isHome(p)){
            if(homeDenied(session, p)) return out;
            ensureHome(p.substring(6));
            String prefix = p + "/";
            out.add(".trishrc");
            homeFiles.each((k, v) -> {
                if(k.startsWith(prefix) && k.indexOf('/', prefix.length()) < 0){
                    out.add(k.substring(prefix.length()));
                }
            });
        }else if(p.equals("/var")){
            out.add("log");
        }else if(p.equals("/var/log")){
            out.addAll("term.log", "journal");
        }else if(p.equals("/bin")){
            out.addAll(binNames());
        }else if(TriTermUiTree.isUiPath(p)){
            out.addAll(TriTermUiTree.list(p));
        }
        return out;
    }

    private static Seq<String> binNames(){
        return Seq.with("sh", "ls", "cat", "echo", "grep", "find", "stat", "chmod", "chown", "setfacl", "getfacl",
                "ps", "pgrep", "kill", "systemctl", "journalctl", "sysctl", "uname", "id", "whoami", "pwd", "cd", "env");
    }

    private static boolean teamActive(TriTermSession session, Team team){
        for(Building b : readableBuildings(session)){
            if(b.team == team) return true;
        }
        return false;
    }

    private static boolean unitTeamActive(TriTermSession session, Team team){
        for(Unit u : readableUnits(session)){
            if(u.team == team) return true;
        }
        return false;
    }

    /** 当前会话按 ACL r 位可读的方块集合（root 为全部）。 */
    public static Seq<Building> readableBuildings(TriTermSession session){
        Seq<Building> out = new Seq<>();
        if(session == null || session.isRoot()){
            return allBuildings();
        }
        for(Building b : allBuildings()){
            if(TriTermAcl.canRead(session, b)) out.add(b);
        }
        return out;
    }

    /** 当前会话按 ACL r 位可读的单位集合（root 为全部）。 */
    public static Seq<Unit> readableUnits(TriTermSession session){
        if(session == null || session.isRoot()) return allUnits();
        Seq<Unit> out = new Seq<>();
        for(Unit u : allUnits()){
            if(TriTermAcl.canRead(session, u)) out.add(u);
        }
        return out;
    }

    public static Seq<Unit> allUnits(){
        Seq<Unit> out = new Seq<>();
        Groups.unit.each(out::add);
        return out;
    }

    /** 非 root 只统计自己队伍的弹丸数量，避免 /proc/tri/entities 暴露敌方火力。 */
    private static int readableBullets(TriTermSession session){
        if(session == null) return 0;
        if(session.isRoot()) return Groups.bullet.size();
        session.refreshTeam();
        int count = 0;
        for(Bullet b : Groups.bullet){
            if(b.team == session.team) count++;
        }
        return count;
    }

    /** 按范围取单位（root/ACL 目标解析用）。 */
    public static Seq<Unit> unitsIn(String scope, String key){
        Seq<Unit> out = new Seq<>();
        if("unit-all".equals(scope)) return allUnits();
        String[] pair = key.split("\\|", 2);
        for(Unit u : allUnits()){
            if("unit-type".equals(scope) && u.type != null && u.type.name.equalsIgnoreCase(pair[0])) out.add(u);
            else if("unit-team".equals(scope) && u.team.name.equalsIgnoreCase(pair[0])) out.add(u);
            else if("unit-type-team".equals(scope) && pair.length == 2 && u.type != null
                    && u.type.name.equalsIgnoreCase(pair[0]) && u.team.name.equalsIgnoreCase(pair[1])) out.add(u);
            else if("unit".equals(scope) && String.valueOf(u.id).equals(pair[0])) out.add(u);
        }
        return out;
    }

    public static Seq<Unit> unitsIn(TriTermSession session, String scope, String key){
        if(session == null || session.isRoot()) return unitsIn(scope, key);
        Seq<Unit> out = new Seq<>();
        for(Unit u : unitsIn(scope, key)){
            if(TriTermAcl.canRead(session, u)) out.add(u);
        }
        return out;
    }

    /**
     * 路径是否因 ACL 缺少 r 权限或非 root 隔离规则而不可读：
     * 方块/单位实例树、/dev/logic、带方块的 /world 地块、/etc/acl、/var/log 日志、
     * 他人的 /home 目录，以及 /worlds 与 /mnt 中需要活化的存档内容。
     * root 与非实例路径不受限制。
     */
    public static boolean isReadDenied(TriTermSession session, String path){
        if(session == null || session.isRoot()) return false;
        String p = alias(normalize(path));
        if(p.equals("/etc/acl") || logDenied(session, p) || homeDenied(session, p) || worldsContentDenied(session, p)){
            return true;
        }
        if(p.startsWith("/dev/buildings/") && concreteBuildingPath(p)){
            Building b = building(p);
            return b == null || !TriTermAcl.canRead(session, b);
        }
        if(p.startsWith("/dev/logic/") && concreteCoordPath(p, "/dev/logic/")){
            Building b = building(p);
            return b == null || !TriTermAcl.canRead(session, b);
        }
        if(p.startsWith("/dev/units/") && concreteUnitPath(p)){
            Unit u = unit(p);
            return u == null || !TriTermAcl.canRead(session, u);
        }
        return false;
    }

    private static boolean concreteBuildingPath(String p){
        return concreteCoordPath(p, "/dev/buildings/");
    }

    private static boolean concreteCoordPath(String p, String prefix){
        if(p == null || !p.startsWith(prefix)) return false;
        String rest = p.substring(prefix.length());
        String first = rest.split("/", 2)[0];
        return parseCoord(first) != null;
    }

    private static boolean concreteUnitPath(String p){
        if(p == null || !p.startsWith("/dev/units/")) return false;
        String rest = p.substring("/dev/units/".length());
        String first = rest.split("/", 2)[0];
        return unitId(first) >= 0;
    }

    /** 非 root 只能读取自己的 /home/<user>；root 可读全部。 */
    private static boolean homeDenied(TriTermSession session, String p){
        if(session == null || session.isRoot() || !p.startsWith("/home/")) return false;
        String home = session.home;
        return !(p.equals(home) || p.startsWith(home + "/"));
    }

    /** 审计日志只允许 root 读取，避免普通用户看到其他身份的命令/路径。 */
    private static boolean logDenied(TriTermSession session, String p){
        if(session == null || session.isRoot()) return false;
        return p.equals("/var/log/term.log") || p.equals("/var/log/journal");
    }

    /** /mnt 下的内容与 /worlds/<存档> 的 map/size/buildings/units 仅 root 可读（普通用户只看存档元数据）。 */
    private static boolean worldsContentDenied(TriTermSession session, String p){
        if(session == null || session.isRoot()) return false;
        if(TriTermWorlds.isMntPath(p)){
            return !p.equals(TriTermWorlds.MNT);
        }
        if(TriTermWorlds.isPath(p)){
            String rest = TriTermWorlds.sub(p);
            return rest.equals("/map") || rest.equals("/size")
                || rest.equals("/buildings") || rest.startsWith("/buildings/")
                || rest.equals("/units") || rest.startsWith("/units/");
        }
        return false;
    }

    private static Building worldBuilding(String p){
        if(!p.startsWith("/world/")) return null;
        String rest = p.substring("/world/".length());
        int slash = rest.indexOf('/');
        String first = slash < 0 ? rest : rest.substring(0, slash);
        if("buildings".equals(first) || "units".equals(first) || "tiles".equals(first)
            || "width".equals(first) || "height".equals(first) || "tile_count".equals(first)
            || "build_count".equals(first) || "unit_count".equals(first)) return null;
        int[] xy = parseCoord(first);
        Tile t = xy == null ? null : tile(xy[0], xy[1]);
        return t == null ? null : buildingOn(t);
    }

    public static boolean tilePickHidden(TriTermSession session, String path){
        if(session == null || session.isRoot()) return false;
        String p = alias(normalize(path));
        if(!p.startsWith("/world/")) return false;
        Building b = worldBuilding(p);
        return b != null && !TriTermAcl.canRead(session, b);
    }

    // ---------------------------------------------------------------- 读取

    public static String read(String path){
        return read(null, path);
    }

    public static String read(TriTermSession session, String path){
        String p = alias(normalize(path));
        try{
            if(session != null && !session.isRoot()
                && (p.equals("/etc/acl") || logDenied(session, p) || homeDenied(session, p) || worldsContentDenied(session, p))){
                return "cat: " + p + ": Permission denied";
            }
            if(TriTermDev.isDevPath(p)) return TriTermDev.read(p);
            if(TriTermUiTree.isUiPath(p)) return readUi(p);
            if(TriTermWorlds.isMntPath(p)){
                TriTermWorlds.Archive m = TriTermWorlds.mountedArchive();
                if(m == null) return "cat: " + p + ": No such file or directory（/mnt 未挂载）";
                return TriTermWorlds.read(TriTermWorlds.MOUNT + "/" + m.name + TriTermWorlds.mntSub(p));
            }
            if(TriTermWorlds.isPath(p)) return TriTermWorlds.read(p);
            if(p.startsWith("/proc/tri/")) return procRead(session, p.substring("/proc/tri/".length()));
            if(p.startsWith("/proc/sys/tri/")) return sysRead(p.substring("/proc/sys/tri/".length()));
            if(p.equals("/sys/kernel/version")) return VERSION + " (Mindustry 160.8)";
            if(p.equals("/etc/passwd")){
                StringBuilder sb = new StringBuilder();
                for(String u : TriTermOwner.users(session)) sb.append(TriTermOwner.passwdLine(session, u)).append('\n');
                return sb.toString();
            }
            if(p.equals("/etc/group")){
                StringBuilder sb = new StringBuilder();
                for(String g : TriTermOwner.groups(session)) sb.append(TriTermOwner.groupLine(g)).append('\n');
                return sb.toString();
            }
            if(p.equals("/etc/acl")){
                if(session == null || !session.isRoot()) return "cat: /etc/acl: Permission denied";
                return TriTermAcl.dump();
            }
            if(p.equals("/var/log/term.log") || p.equals("/var/log/journal")) return termLog.toString();
            if(p.startsWith("/dev/buildings/")){
                Building b = building(p);
                if(b == null) return "cat: " + p + ": No such building";
                if(!TriTermAcl.canRead(session, b)) return "cat: " + p + ": Permission denied";
                String rest = buildingRest(p);
                if(rest.isEmpty()) return describeBuilding(b);
                if(TriTermInstance.isDir(b, rest)) return "cat: " + p + ": Is a directory";
                String value = TriTermInstance.read(b, rest);
                return value == null ? "cat: " + p + ": No such file or directory" : value;
            }
            if(p.startsWith("/dev/units/")){
                Unit u = unit(p);
                if(u == null) return "cat: " + p + ": No such unit";
                if(!TriTermAcl.canRead(session, u)) return "cat: " + p + ": Permission denied";
                String rest = unitRest(p);
                if(rest.isEmpty()) return TriTermProperty.read(u, "pid") + "\n" + TriTermProc.describe(u);
                if(TriTermInstance.isDir(u, rest)) return "cat: " + p + ": Is a directory";
                String value = TriTermInstance.read(u, rest);
                return value == null ? "cat: " + p + ": No such file or directory" : value;
            }
            if(p.startsWith("/dev/logic/")){
                Building b = building(p);
                if(b instanceof mindustry.world.blocks.logic.LogicBlock.LogicBuild){
                    if(!TriTermAcl.canRead(session, b)) return "cat: " + p + ": Permission denied";
                    return ((mindustry.world.blocks.logic.LogicBlock.LogicBuild)b).code;
                }
                return "cat: " + p + ": No such logic processor";
            }
            if(p.startsWith("/world/")){
                String[] parts = p.substring("/world/".length()).split("/");
                if(parts.length == 1 && !parts[0].equals("buildings") && !parts[0].equals("units") && !parts[0].equals("tiles")){
                    if(parts[0].equals("width")) return Integer.toString(Vars.world.width());
                    if(parts[0].equals("height")) return Integer.toString(Vars.world.height());
                    if(parts[0].equals("tile_count")) return Integer.toString(Vars.world.width() * Vars.world.height());
                    if(parts[0].equals("build_count")) return Integer.toString(readableBuildings(session).size);
                    if(parts[0].equals("unit_count")) return Integer.toString(readableUnits(session).size);
                    int[] xy = parseCoord(parts[0]);
                    Tile t = xy == null ? null : tile(xy[0], xy[1]);
                    if(t == null) return "cat: " + p + ": No such tile";
                    return describeTile(t, session);
                }
                if(parts.length == 2){
                    int[] xy = parseCoord(parts[0]);
                    Tile t = xy == null ? null : tile(xy[0], xy[1]);
                    if(t == null) return "cat: " + p + ": No such tile";
                    Building wb = buildingOn(t);
                    if(wb != null && !TriTermAcl.canRead(session, wb)){
                        return hiddenTileProperty(t, parts[1]);
                    }
                    return TriTermProperty.read(t, parts[1]);
                }
                return "cat: " + p + ": Is a directory";
            }
            if(p.startsWith("/content/")){
                Object target = contentTarget(p);
                if(target != null){
                    String[] parts = p.substring("/content/".length()).split("/");
                    if(parts.length == 2) return describeContent(target);
                    return TriTermProperty.read(target, parts[2]);
                }
                return "cat: " + p + ": Is a directory";
            }
            if(homeFiles.containsKey(p)) return homeFiles.get(p);
            if(p.startsWith("/bin/")) return "#!/bin/trish\n# " + p.substring(5) + " is a TriTerm builtin\n";
            if(isDir(p)) return "cat: " + p + ": Is a directory";
            return "cat: " + p + ": No such file or directory";
        }catch(Throwable t){
            return "cat: " + p + ": " + TriTermProperty.shortMessage(t);
        }
    }

    private static String procRead(TriTermSession session, String leaf){
        if(leaf.equals("wave")) return Integer.toString(Vars.state.wave);
        if(leaf.equals("wavetime")) return String.format(Locale.ROOT, "%.1f", Vars.state.wavetime / 60f);
        if(leaf.equals("tps")) return Integer.toString((int)(60f / Math.max(Time.delta, 0.0001f)));
        if(leaf.equals("entities")) return "units=" + readableUnits(session).size + "\nbuildings=" + readableBuildings(session).size + "\nbullets=" + readableBullets(session);
        if(leaf.equals("version")) return VERSION + " (Mindustry 160.8)";
        if(leaf.equals("uptime")){
            long seconds = (long)(Vars.state.tick / 60.0);
            return String.format(Locale.ROOT, "%02d:%02d:%02d up", seconds / 3600, (seconds % 3600) / 60, seconds % 60);
        }
        if(leaf.equals("tick")) return Long.toString((long)Vars.state.tick);
        if(leaf.equals("ref")){
            TriTermRef.Pick p = TriTermRef.lastPick();
            if(p == null || !exists(p.vfsRoot)
                || (session != null && !session.isRoot()
                    && (isReadDenied(session, p.vfsRoot) || tilePickHidden(session, p.vfsRoot)))){
                return "(no reference)";
            }
            return p.text(triangle.black.TriDebugMode.enabled());
        }
        return "No such proc entry";
    }

    private static String sysRead(String leaf){
        if(leaf.equals("wave")) return Integer.toString(Vars.state.wave);
        if(leaf.equals("wavetime")) return String.format(Locale.ROOT, "%.1f", Vars.state.wavetime / 60f);
        if(leaf.equals("timescale")) return String.format(Locale.ROOT, "%.2f", TriTerm.timescale);
        if(leaf.equals("weather")){
            StringBuilder sb = new StringBuilder();
            Vars.state.rules.weather.each(w -> sb.append(w.weather.name).append(' '));
            return sb.length() == 0 ? "(none)" : sb.toString().trim();
        }
        if(leaf.equals("render/zoom")) return String.format(Locale.ROOT, "min=%.2f max=%.2f", Vars.renderer.minZoom, Vars.renderer.maxZoom);
        if(leaf.startsWith("rules/")) return ruleGet(leaf.substring(6));
        return "No such sysctl entry";
    }

    private static String readUi(String p){
        // 双桶路径：/ui/.../<node>/self/<leaf> 或 /ui/.../<node>/other/<i>
        int bucketAt = TriTermUiTree.lastBucketIndex(p);
        if(bucketAt >= 0){
            String base = p.substring(0, bucketAt);
            String rest = p.substring(bucketAt + 1);
            Element owner = TriTermUiTree.resolve(base);
            if(owner == null) return "cat: " + p + ": No such UI node";
            int slash = rest.indexOf('/');
            String bucket = slash < 0 ? rest : rest.substring(0, slash);
            String leaf = slash < 0 ? "" : rest.substring(slash + 1);
            if(leaf.isEmpty()) return "cat: " + p + ": Is a directory";
            if(TriTermInstance.SELF.equals(bucket)){
                if(leaf.equals("cells")) return cellDump(p, owner);
                if(leaf.startsWith("cells/")){
                    String coord = leaf.substring(6);
                    return cellRead(p, owner, coord);
                }
                String value = TriTermInstance.read(owner, "self/" + leaf);
                return value == null ? "cat: " + p + ": No such file or directory" : value;
            }
            Element target = TriTermUiTree.resolve(p);
            if(target == null) return "cat: " + p + ": No such UI node";
            return TriTermUiTree.describe(target);
        }

        if(p.endsWith("/cells")) return cellDump(p, TriTermUiTree.resolve(p.substring(0, p.length() - 6)));
        if(p.contains("/cells/")){
            Element owner = TriTermUiTree.resolve(p.substring(0, p.indexOf("/cells/")));
            return cellRead(p, owner, p.substring(p.indexOf("/cells/") + 7));
        }
        Element e = TriTermUiTree.resolve(p);
        if(e == null) return "cat: " + p + ": No such UI node";
        if(e instanceof Table){
            return TriTermUiTree.describe(e) + "\n" + String.join("\n", TriTermUiTree.cellLines((Table)e));
        }
        return TriTermUiTree.describe(e);
    }

    private static String cellDump(String p, Element owner){
        if(owner instanceof Table){
            StringBuilder sb = new StringBuilder();
            for(String line : TriTermUiTree.cellLines((Table)owner)) sb.append(line).append('\n');
            return sb.toString();
        }
        return "cat: " + p + ": Not a table";
    }

    private static String cellRead(String p, Element owner, String coord){
        if(owner instanceof Table){
            String[] rc = coord.split(",");
            if(rc.length == 2){
                Element actor = TriTermUiTree.cellAt((Table)owner, parseInt(rc[0]), parseInt(rc[1]));
                return actor == null ? "(empty cell)" : TriTermUiTree.describe(actor);
            }
        }
        return "cat: " + p + ": No such cell";
    }

    // ---------------------------------------------------------------- 写入

    public static class Outcome{
        public int code;
        public String text = "";
        public boolean pending;

        public static Outcome ok(String text){
            Outcome o = new Outcome();
            o.text = text;
            return o;
        }

        public static Outcome err(String text){
            Outcome o = new Outcome();
            o.code = 1;
            o.text = text;
            return o;
        }
    }

    /** 写属性；返回 Outcome（pending=true 表示已挂起，等待 yes）。 */
    public static Outcome write(TriTermSession session, String path, String value, boolean append){
        String p = alias(normalize(path));
        if(session == null) return Outcome.err("Permission denied");
        if(!session.isRoot()) return Outcome.err("Operation not permitted: 写入需要 root 权限（启用Tri调试模式）");

        try{
            if(TriTermDev.isDevPath(p)) return Outcome.err("Read-only file system: 开发路径是只读视图");
            if(p.startsWith("/proc/sys/tri/")) return writeSys(session, p.substring("/proc/sys/tri/".length()), value);
            if(p.startsWith("/proc/") || p.startsWith("/sys/")) return Outcome.err("Read-only file system");
            if(p.equals("/etc/passwd") || p.equals("/etc/group") || p.startsWith("/etc/")) return Outcome.err("Read-only file system");

            if(p.startsWith("/dev/buildings/")) return writeBuilding(session, p, value, append);
            if(p.startsWith("/dev/units/")) return writeUnit(session, p, value, append);
            if(p.startsWith("/dev/logic/")) return Outcome.err("Read-only file system");
            if(TriTermWorlds.isMntPath(p)) return Outcome.err("Read-only file system: /mnt 是只读存档快照");
            if(TriTermWorlds.isPath(p)) return Outcome.err("Read-only file system: /worlds 是只读存档快照");
            if(p.startsWith("/world/")) return writeWorld(session, p, value, append);
            if(p.startsWith("/content/")) return writeContent(session, p, value, append);
            if(TriTermUiTree.isUiPath(p)) return writeUi(session, p, value, append);
            if(p.startsWith("/var/log/journal")){
                if(!session.isRoot()) return Outcome.err("Permission denied");
                termLog.append(value).append('\n');
                return Outcome.ok("");
            }
            if(p.startsWith(session.home + "/") || (session.isRoot() && p.startsWith("/home/"))){
                ensureHome(session.user);
                homeFiles.put(p, append && homeFiles.containsKey(p) ? homeFiles.get(p) + value : value);
                return Outcome.ok("");
            }
            if(isDir(p)) return Outcome.err("Is a directory");
            return Outcome.err("Permission denied");
        }catch(Throwable t){
            return Outcome.err(TriTermProperty.shortMessage(t));
        }
    }

    private static Outcome writeSys(TriTermSession session, String leaf, String value){
        if(!session.isRoot()) return Outcome.err("Operation not permitted");
        if(leaf.equals("wave")){
            Vars.state.wave = parseInt(value);
            return Outcome.ok("");
        }
        if(leaf.equals("wavetime")){
            Vars.state.wavetime = parseFloat(value) * 60f;
            return Outcome.ok("");
        }
        if(leaf.equals("timescale")){
            TriTerm.timescale = Math.max(0.05f, Math.min(10f, parseFloat(value)));
            TriTerm.applyTimescale();
            return Outcome.ok("");
        }
        if(leaf.equals("weather")){
            if("none".equalsIgnoreCase(value) || "clear".equalsIgnoreCase(value)){
                Vars.state.rules.weather.clear();
                return Outcome.ok("");
            }
            return Outcome.err("Operation not supported: weather 类型由地图规则定义，只能写入 none/clear");
        }
        if(leaf.equals("render/zoom")){
            float v = Math.max(0.1f, Math.min(50f, parseFloat(value)));
            Vars.renderer.minZoom = v;
            Vars.renderer.maxZoom = Math.max(v, 20f);
            return Outcome.ok("");
        }
        if(leaf.startsWith("rules/")){
            String err = ruleSet(leaf.substring(6), value);
            return err == null ? Outcome.ok("") : Outcome.err(err);
        }
        return Outcome.err("No such sysctl entry");
    }

    private static Outcome writeBuilding(TriTermSession session, String p, String value, boolean append){
        Building b = building(p);
        if(b == null) return Outcome.err("No such building");
        String rest = buildingRest(p);
        if(rest.isEmpty() || TriTermInstance.isDir(b, rest)) return Outcome.err("Is a directory");
        String prop = TriTermInstance.propertyFor(b, rest);
        if(prop == null) return Outcome.err("No such file or directory");
        if(append) return Outcome.err("Operation not supported: 属性写入不支持追加");
        TriTermProperty.Write w = TriTermProperty.plan(session, b, prop, value, session.rawWrite);
        return apply(session, w, p);
    }

    private static Outcome writeUnit(TriTermSession session, String p, String value, boolean append){
        Unit u = unit(p);
        if(u == null) return Outcome.err("No such unit");
        String rest = unitRest(p);
        if(rest.isEmpty() || TriTermInstance.isDir(u, rest)) return Outcome.err("Is a directory");
        String prop = TriTermInstance.propertyFor(u, rest);
        if(prop == null) return Outcome.err("No such file or directory");
        if(append) return Outcome.err("Operation not supported: 属性写入不支持追加");
        TriTermProperty.Write w = TriTermProperty.plan(session, u, prop, value, session.rawWrite);
        return apply(session, w, p);
    }

    private static Outcome writeWorld(TriTermSession session, String p, String value, boolean append){
        if(!session.isRoot()) return Outcome.err("Operation not permitted");
        String[] parts = p.substring("/world/".length()).split("/");
        if(parts.length < 2) return Outcome.err("Is a directory");
        int[] xy = parseCoord(parts[0]);
        Tile t = xy == null ? null : tile(xy[0], xy[1]);
        if(t == null) return Outcome.err("No such tile");
        if(append) return Outcome.err("Operation not supported: 属性写入不支持追加");
        TriTermProperty.Write w = TriTermProperty.plan(session, t, parts[1], value, session.rawWrite);
        return apply(session, w, p);
    }

    private static Outcome writeContent(TriTermSession session, String p, String value, boolean append){
        if(!session.isRoot()) return Outcome.err("Operation not permitted");
        Object target = contentTarget(p);
        if(target == null) return Outcome.err("No such content");
        String[] parts = p.substring("/content/".length()).split("/");
        if(parts.length < 3) return Outcome.err("Is a directory");
        if(append) return Outcome.err("Operation not supported: 属性写入不支持追加");
        TriTermProperty.Write w = TriTermProperty.plan(session, target, parts[2], value, session.rawWrite);
        return apply(session, w, p);
    }

    private static Outcome writeUi(TriTermSession session, String p, String value, boolean append){
        if(!session.isRoot()) return Outcome.err("Operation not permitted");
        if(p.endsWith("/cells")) return Outcome.err("Is a directory");
        if(p.contains("/cells/")) return Outcome.err("Read-only file system: 单元格 actor 需通过属性路径修改");
        String leaf;
        Element e;
        int bucketAt = TriTermUiTree.lastBucketIndex(p);
        if(bucketAt >= 0){
            String rest = p.substring(bucketAt + 1);
            if(rest.startsWith(TriTermInstance.OTHER)) return Outcome.err("Read-only file system: 子节点只读");
            e = TriTermUiTree.resolve(p.substring(0, bucketAt));
            leaf = rest.substring(TriTermInstance.SELF.length() + 1);
        }else{
            e = TriTermUiTree.resolve(p);
            leaf = p.substring(p.lastIndexOf('/') + 1);
        }
        if(e == null) return Outcome.err("No such UI node");
        if(TriTermUiTree.self(e)) return Outcome.err("Operation not permitted: 不允许修改 TriTerm 自身窗口");
        if(append) return Outcome.err("Operation not supported: 属性写入不支持追加");
        TriTermProperty.Write w = TriTermProperty.plan(session, e, leaf, value, session.rawWrite);
        return apply(session, w, p);
    }

    private static Outcome apply(TriTermSession session, TriTermProperty.Write w, String path){
        if(!w.ok) return Outcome.err(w.error);
        if(w.high){
            String warn = w.warning;
            TriTermConfirm.ask(session, warn, () -> {
                w.action.run();
                return TriTermDispatch.result("'" + path + "' 已写入。", 0);
            });
            Outcome o = new Outcome();
            o.pending = true;
            o.text = warn + "\n" + TriTermConfirm.tip();
            return o;
        }
        w.action.run();
        return Outcome.ok(w.result + "\n");
    }

    // ---------------------------------------------------------------- 描述/长格式

    /** `ls` 的一行：普通只给名字，{@code -l} 一行一个名字，{@code -la} 在行末补充当前数值。 */
    public static String lsEntry(TriTermSession session, String dir, String name, boolean longFormat, boolean values){
        String full = (dir.equals("/") ? "" : dir) + "/" + name;
        boolean directory = isDir(full);
        String entryName = directory && !name.endsWith("/") ? name + "/" : name;
        if(!values) return name;
        if(directory) return name + "/";
        if(isReadDenied(session, full)) return entryName + " = Permission denied";
        String value = "";
        try{
            String text = read(session, full);
            if(text != null){
                int nl = text.indexOf('\n');
                value = (nl < 0 ? text : text.substring(0, nl)).trim();
                if(text.indexOf('\n') >= 0) value += " …";
            }
        }catch(Throwable ignored){
        }
        if(value.length() > 72) value = value.substring(0, 72) + "…";
        return value.isEmpty() ? entryName : entryName + " = " + value;
    }

    public static String describeBuilding(Building b){
        StringBuilder sb = new StringBuilder();
        sb.append("pid=").append(b.id).append('\n');
        sb.append("block=").append(b.block.name).append('\n');
        sb.append("team=").append(b.team.name).append('\n');
        sb.append("health=").append(b.health).append('/').append(b.maxHealth).append('\n');
        sb.append("rotation=").append(b.rotation).append('\n');
        sb.append("enabled=").append(b.enabled).append('\n');
        sb.append("config=").append(b.config()).append('\n');
        sb.append("owner=").append(TriTermOwner.ownerName(b)).append('\n');
        sb.append("group=").append(TriTermOwner.groupName(b)).append('\n');
        return sb.toString();
    }

    public static String describeTile(Tile t){
        return describeTile(t, null);
    }

    /** 对非 root 隐藏无读权限方块所在的格，返回与空地一致的脱敏视图，避免坐标探针泄漏方块存在。 */
    public static String describeTile(Tile t, TriTermSession session){
        Building wb = buildingOn(t);
        boolean hide = wb != null && session != null && !session.isRoot()
            && !TriTermAcl.canRead(session, wb);
        if(!hide){
            return "x=" + t.x + "\ny=" + t.y + "\nblock=" + t.block().name + "\nfloor=" + t.floor().name
                + "\noverlay=" + (t.overlay() == null ? "none" : t.overlay().name)
                + "\nteam=" + (t.team() == null ? "none" : t.team().name)
                + "\nbuilding=" + (t.build == null ? "none" : t.build.id);
        }
        return "x=" + t.x + "\ny=" + t.y + "\nblock=air\nfloor=" + t.floor().name
            + "\noverlay=" + (t.overlay() == null ? "none" : t.overlay().name)
            + "\nteam=" + Team.derelict.name + "\nbuilding=none";
    }

    private static Building buildingOn(Tile t){
        if(t == null) return null;
        if(t.build != null) return t.build;
        return Vars.world == null ? null : Vars.world.build(t.x, t.y);
    }

    private static String hiddenTileProperty(Tile t, String prop){
        if("x".equals(prop)) return Integer.toString(t.x);
        if("y".equals(prop)) return Integer.toString(t.y);
        if("block".equals(prop)) return "air";
        if("floor".equals(prop)) return t.floor().name;
        if("overlay".equals(prop)) return t.overlay() == null ? "none" : t.overlay().name;
        if("team".equals(prop)) return Team.derelict.name;
        if("building".equals(prop)) return "none";
        return "(unknown attribute: " + prop + ")";
    }

    public static String describeContent(Object target){
        StringBuilder sb = new StringBuilder();
        for(String prop : TriTermProperty.list(target)){
            sb.append(prop).append('=').append(TriTermProperty.read(target, prop)).append('\n');
        }
        return sb.toString();
    }

    /** stat 的详细输出。 */
    public static String statLines(TriTermSession session, String path){
        String p = alias(normalize(path));
        if(isReadDenied(session, path)) return "stat: " + p + ": Permission denied\n";
        if(TriTermDev.isDevPath(p)) return TriTermDev.stat(p);
        if(p.startsWith("/dev/buildings/") && building(p) != null){
            Building b = building(p);
            int[] cls = TriTermAcl.baseMode(b);
            StringBuilder sb = new StringBuilder();
            sb.append("  File: ").append(p).append('\n');
            sb.append("  Type: building\n");
            sb.append("  Block: ").append(b.block.name).append("  Team: ").append(b.team.name).append('\n');
            sb.append("  Health: ").append(b.health).append('/').append(b.maxHealth).append('\n');
            sb.append("  Access: (").append(String.format(Locale.ROOT, "%03o", (cls[0] << 6) | (cls[1] << 3) | cls[2]))
                    .append('/').append(TriTermAcl.rwx(cls[0])).append(TriTermAcl.rwx(cls[1])).append(TriTermAcl.rwx(cls[2]))
                    .append(")  Uid: (").append("0/").append(TriTermOwner.ownerName(b))
                    .append(")  Gid: (").append(TriTermOwner.gidOf(TriTermOwner.groupName(b))).append('/')
                    .append(TriTermOwner.groupName(b)).append(")\n");
            sb.append(TriTermAcl.statText(b));
            return sb.toString();
        }
        if(p.startsWith("/dev/units/") && unit(p) != null){
            Unit u = unit(p);
            int[] cls = TriTermAcl.baseMode(u);
            StringBuilder sb = new StringBuilder();
            sb.append("  File: ").append(p).append('\n');
            sb.append("  Type: unit\n  Type: ").append(u.type.name).append("\n  Team: ").append(u.team.name).append('\n');
            sb.append("  Health: ").append(u.health).append('/').append(u.maxHealth).append('\n');
            sb.append("  Pos: ").append(u.x).append(',').append(u.y).append('\n');
            sb.append("  Access: (").append(String.format(Locale.ROOT, "%03o", (cls[0] << 6) | (cls[1] << 3) | cls[2]))
                    .append('/').append(TriTermAcl.rwx(cls[0])).append(TriTermAcl.rwx(cls[1])).append(TriTermAcl.rwx(cls[2]))
                    .append(")  Uid: (").append("0/").append(TriTermOwner.ownerName(u))
                    .append(")  Gid: (").append(TriTermOwner.gidOf(TriTermOwner.groupName(u))).append('/')
                    .append(TriTermOwner.groupName(u)).append(")\n");
            sb.append(TriTermAcl.statText(u));
            return sb.toString();
        }
        if(TriTermUiTree.isUiPath(p)){
            Element e = TriTermUiTree.resolve(p);
            return "  File: " + p + "\n  Type: ui\n  " + TriTermUiTree.describe(e) + "\n";
        }
        if(exists(p)){
            boolean dir = isDir(p);
            String content;
            try{
                content = dir ? "" : read(session, p);
            }catch(Throwable t){
                content = "";
            }
            return "  File: " + p + "\n  Type: " + (dir ? "directory" : "regular file")
                    + "\n  Size: " + content.length() + " bytes\n  Lines: " + (content.isEmpty() ? 0 : content.split("\n", -1).length)
                    + "\n  Access: (0644/-rw-r--r--)  Uid: (0/root)  Gid: (0/root)\n";
        }
        return "stat: " + p + ": No such file or directory\n";
    }

    // ---------------------------------------------------------------- 解析器

    public static int[] parseCoord(String coord){
        if(coord == null) return null;
        String[] xy = coord.split(",");
        if(xy.length != 2) return null;
        try{
            return new int[]{Integer.parseInt(xy[0].trim()), Integer.parseInt(xy[1].trim())};
        }catch(Throwable t){
            return null;
        }
    }

    public static Building buildingAt(int x, int y){
        return Vars.world.build(x, y);
    }

    public static Building building(String path){
        String p = alias(normalize(path));
        if(!p.startsWith("/dev/buildings/") && !p.startsWith("/dev/logic/")) return null;
        String rest = p.startsWith("/dev/buildings/") ? p.substring("/dev/buildings/".length()) : p.substring("/dev/logic/".length());
        if(rest.startsWith("by-type") || rest.startsWith("by-team")) return null;
        String coord = rest.split("/")[0];
        int[] xy = parseCoord(coord);
        return xy == null ? null : buildingAt(xy[0], xy[1]);
    }

    public static Unit unit(String path){
        String p = alias(normalize(path));
        if(!p.startsWith("/dev/units/")) return null;
        String[] parts = p.substring("/dev/units/".length()).split("/");
        if(parts.length >= 1 && ("by-type".equals(parts[0]) || "by-team".equals(parts[0]))) return null;
        int id = unitId(parts[0]);
        return id < 0 ? null : TriTermProc.findUnit(id);
    }

    public static int unitId(String text){
        try{
            int id = Integer.parseInt(text.trim());
            return id < 0 ? -1 : id;
        }catch(Throwable t){
            return -1;
        }
    }

    public static Seq<Building> allBuildings(){
        Seq<Building> out = new Seq<>();
        Groups.build.each(out::add);
        // 菜单/预览世界里 Groups.build 可能为空，但地图格上已有方块；补扫一遍避免 /dev/buildings 与 /world 不一致。
        if(out.isEmpty() && Vars.world != null){
            for(int y = 0; y < Vars.world.height(); y++){
                for(int x = 0; x < Vars.world.width(); x++){
                    Tile t = Vars.world.tile(x, y);
                    if(t != null && t.build != null && !out.contains(t.build, true)) out.add(t.build);
                }
            }
        }
        return out;
    }

    /** 按范围取方块（原有语义，供 ACL 目标解析等 root 路径使用）。 */
    public static Seq<Building> buildingsIn(String scope, String key){
        Seq<Building> out = new Seq<>();
        if("all".equals(scope)){
            return allBuildings();
        }
        String[] pair = key.split("\\|", 2);
        for(Building b : allBuildings()){
            if("type".equals(scope) && b.block.name.equalsIgnoreCase(pair[0])) out.add(b);
            else if("team".equals(scope) && b.team.name.equalsIgnoreCase(pair[0])) out.add(b);
            else if("type-team".equals(scope) && pair.length == 2
                    && b.block.name.equalsIgnoreCase(pair[0]) && b.team.name.equalsIgnoreCase(pair[1])) out.add(b);
        }
        return out;
    }

    /** 按范围取当前会话可读的方块（用于列表/查找，非 root 过滤掉无 r 权限的实例）。 */
    public static Seq<Building> buildingsIn(TriTermSession session, String scope, String key){
        if(session == null || session.isRoot()) return buildingsIn(scope, key);
        Seq<Building> out = new Seq<>();
        for(Building b : buildingsIn(scope, key)){
            if(TriTermAcl.canRead(session, b)) out.add(b);
        }
        return out;
    }

    public static String pos(Building b){
        return b.tile.x + "," + b.tile.y;
    }

    private static boolean buildingFile(String p){
        Building b = building(p);
        if(b == null) return false;
        String rest = buildingRest(p);
        if(rest.isEmpty()) return true;
        return TriTermInstance.isDir(b, rest) || TriTermInstance.exists(b, rest);
    }

    private static boolean unitFile(String p){
        Unit u = unit(p);
        if(u == null) return false;
        String rest = unitRest(p);
        if(rest.isEmpty()) return true;
        return TriTermInstance.isDir(u, rest) || TriTermInstance.exists(u, rest);
    }

    /** {@code /dev/buildings/<x,y>} 之后的相对路径（不含前导斜杠）。 */
    public static String buildingRest(String path){
        String p = alias(normalize(path));
        if(!p.startsWith("/dev/buildings/")) return "";
        String tail = p.substring("/dev/buildings/".length());
        if(tail.startsWith("by-type") || tail.startsWith("by-team")) return "";
        int slash = tail.indexOf('/');
        return slash < 0 ? "" : tail.substring(slash + 1);
    }

    public static String unitRest(String path){
        String p = alias(normalize(path));
        if(!p.startsWith("/dev/units/")) return "";
        String tail = p.substring("/dev/units/".length());
        int slash = tail.indexOf('/');
        return slash < 0 ? "" : tail.substring(slash + 1);
    }

    private static String joinFrom(String[] parts, int from){
        StringBuilder sb = new StringBuilder();
        for(int i = from; i < parts.length; i++){
            if(sb.length() > 0) sb.append('/');
            sb.append(parts[i]);
        }
        return sb.toString();
    }

    private static boolean worldFile(String p){
        String[] parts = p.substring("/world/".length()).split("/");
        if(parts.length == 1){
            int[] xy = parseCoord(parts[0]);
            return xy != null && tile(xy[0], xy[1]) != null;
        }
        if(parts.length == 2){
            int[] xy = parseCoord(parts[0]);
            return xy != null && tile(xy[0], xy[1]) != null && TriTermProperty.list(tile(xy[0], xy[1])).contains(parts[1]);
        }
        return false;
    }

    private static Object contentTarget(String p){
        String[] parts = p.substring("/content/".length()).split("/");
        if(parts.length < 2) return null;
        if("blocks".equals(parts[0])) return Vars.content.block(parts[1]);
        if("items".equals(parts[0])) return Vars.content.item(parts[1]);
        if("units".equals(parts[0])) return Vars.content.unit(parts[1]);
        if("liquids".equals(parts[0])) return Vars.content.liquid(parts[1]);
        return null;
    }

    private static boolean contentFile(String p){
        Object target = contentTarget(p);
        if(target == null) return false;
        String[] parts = p.substring("/content/".length()).split("/");
        return parts.length == 2 || (parts.length == 3 && TriTermProperty.list(target).contains(parts[2]));
    }

    private static boolean uiExists(String p){
        String path = normalize(p);
        if(path.endsWith("/cells")) return TriTermUiTree.isDir(path);
        if(path.contains("/cells/")){
            Element owner = TriTermUiTree.resolve(path.substring(0, path.indexOf("/cells/")));
            if(owner instanceof Table){
                String[] rc = path.substring(path.indexOf("/cells/") + 7).split(",");
                return rc.length == 2 && TriTermUiTree.cellAt((Table)owner, parseInt(rc[0]), parseInt(rc[1])) != null;
            }
            return false;
        }
        int bucketAt = TriTermUiTree.lastBucketIndex(path);
        if(bucketAt >= 0){
            Element owner = TriTermUiTree.resolve(path.substring(0, bucketAt));
            if(owner == null) return false;
            String rest = path.substring(bucketAt + 1);
            if(rest.equals(TriTermInstance.SELF) || rest.equals(TriTermInstance.OTHER)) return true;
            int slash = rest.indexOf('/');
            String bucket = slash < 0 ? rest : rest.substring(0, slash);
            String leaf = slash < 0 ? "" : rest.substring(slash + 1);
            if(leaf.isEmpty()) return TriTermUiTree.resolve(path) != null;
            if(TriTermInstance.SELF.equals(bucket)){
                if(leaf.equals("cells") || leaf.startsWith("cells/")) return true;
                return TriTermInstance.exists(owner, "self/" + leaf);
            }
            return TriTermUiTree.resolve(path) != null;
        }
        return TriTermUiTree.resolve(path) != null;
    }

    private static boolean uiIsDir(String p){
        String path = normalize(p);
        if(path.endsWith("/cells")) return true;
        if(path.contains("/cells/")) return false;
        int bucketAt = TriTermUiTree.lastBucketIndex(path);
        if(bucketAt >= 0){
            String rest = path.substring(bucketAt + 1);
            if(rest.equals(TriTermInstance.SELF) || rest.equals(TriTermInstance.OTHER)) return TriTermUiTree.resolve(path.substring(0, bucketAt)) != null;
            if(rest.startsWith(TriTermInstance.SELF + "/")) return false;
            // other/<i>… 仍是节点
            return TriTermUiTree.resolve(path) != null;
        }
        return TriTermUiTree.resolve(path) != null;
    }

    // ---------------------------------------------------------------- 旧兼容/规则

    public static void log(String line){
        termLog.append(line).append('\n');
        if(termLog.length() > 200_000){
            termLog.delete(0, termLog.length() - 150_000);
        }
    }

    public static String termLog(){
        return termLog.toString();
    }

    public static int parseInt(String s){
        try{
            return Integer.parseInt(s.trim());
        }catch(Exception e){
            return 0;
        }
    }

    public static float parseFloat(String s){
        try{
            return Float.parseFloat(s.trim());
        }catch(Exception e){
            return 0f;
        }
    }

    public static String ruleGet(String key){
        Rules r = Vars.state.rules;
        switch(key){
            case "waves": return String.valueOf(r.waves);
            case "waveTimer": return String.valueOf(r.waveTimer);
            case "waveSpacing": return fmt(r.waveSpacing);
            case "initialWaveSpacing": return fmt(r.initialWaveSpacing);
            case "unitCap": return String.valueOf(r.unitCap);
            case "infiniteResources": return String.valueOf(r.infiniteResources);
            case "buildSpeedMultiplier": return fmt(r.buildSpeedMultiplier);
            case "unitBuildSpeedMultiplier": return fmt(r.unitBuildSpeedMultiplier);
            case "unitDamageMultiplier": return fmt(r.unitDamageMultiplier);
            case "unitHealthMultiplier": return fmt(r.unitHealthMultiplier);
            case "unitCostMultiplier": return fmt(r.unitCostMultiplier);
            case "solarMultiplier": return fmt(r.solarMultiplier);
            case "blockHealthMultiplier": return fmt(r.blockHealthMultiplier);
            case "blockDamageMultiplier": return fmt(r.blockDamageMultiplier);
            case "reactorExplosions": return String.valueOf(r.reactorExplosions);
            case "canGameOver": return String.valueOf(r.canGameOver);
            case "fog": return String.valueOf(r.fog);
            case "lighting": return String.valueOf(r.lighting);
            default: return "unknown key: " + key;
        }
    }

    public static String ruleSet(String key, String value){
        Rules r = Vars.state.rules;
        try{
            switch(key){
                case "waves": r.waves = bool(value); break;
                case "waveTimer": r.waveTimer = bool(value); break;
                case "waveSpacing": r.waveSpacing = parseFloat(value) * 60f; break;
                case "initialWaveSpacing": r.initialWaveSpacing = parseFloat(value) * 60f; break;
                case "unitCap": r.unitCap = parseInt(value); break;
                case "infiniteResources": r.infiniteResources = bool(value); break;
                case "buildSpeedMultiplier": r.buildSpeedMultiplier = parseFloat(value); break;
                case "unitBuildSpeedMultiplier": r.unitBuildSpeedMultiplier = parseFloat(value); break;
                case "unitDamageMultiplier": r.unitDamageMultiplier = parseFloat(value); break;
                case "unitHealthMultiplier": r.unitHealthMultiplier = parseFloat(value); break;
                case "unitCostMultiplier": r.unitCostMultiplier = parseFloat(value); break;
                case "solarMultiplier": r.solarMultiplier = parseFloat(value); break;
                case "blockHealthMultiplier": r.blockHealthMultiplier = parseFloat(value); break;
                case "blockDamageMultiplier": r.blockDamageMultiplier = parseFloat(value); break;
                case "reactorExplosions": r.reactorExplosions = bool(value); break;
                case "canGameOver": r.canGameOver = bool(value); break;
                case "fog": r.fog = bool(value); break;
                case "lighting": r.lighting = bool(value); break;
                default: return "sysctl: unknown key: " + key;
            }
            return null;
        }catch(Exception e){
            return "sysctl: invalid value: " + value;
        }
    }

    public static Team teamByName(String name){
        return TriTermOwner.teamByName(name);
    }

    public static boolean bool(String s){
        return s != null && (s.equals("1") || s.equalsIgnoreCase("true") || s.equalsIgnoreCase("on") || s.equalsIgnoreCase("yes"));
    }

    private static String fmt(float f){
        return String.format(Locale.ROOT, "%.3f", f);
    }

    public static boolean isFloor(String name){
        return Vars.content.block(name) instanceof Floor;
    }

    public static Tile tile(int x, int y){
        return Vars.world.tile(x, y);
    }

    public static boolean inside(int x, int y){
        return x >= 0 && y >= 0 && x < Vars.world.width() && y < Vars.world.height();
    }

    public static Fi modFile(String path){
        return Core.files.local(path);
    }
}
