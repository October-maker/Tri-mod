package triangle.black.TriTerm;

import arc.struct.Seq;
import mindustry.Vars;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.gen.Unit;

/**
 * 身份与所有者模型。
 *
 * <ul>
 *   <li>root：仅调试模式下显式登录的 {@code TriSelf} 账号（UID 0）；普通玩家名称即使与保留账号同名，也会按 Linux 账号规则回落为普通账号，无法获得 root。</li>
 *   <li>普通用户：默认模式下的玩家名称（保留名 root/TriSelf 回落 someone）；没有 sudo/su，root 专属操作返回 EPERM。</li>
 *   <li>所有者：方块取 {@link Building#lastAccessed}（空则 root），单位取玩家名。</li>
 *   <li>组：方块与单位都属于 {@code team-<队伍名>}；root 另属 {@code root}，普通用户另属 {@code users}。</li>
 * </ul>
 */
public class TriTermOwner{

    private TriTermOwner(){
    }

    public static String ownerName(Building building){
        if(building == null) return "root";
        String name = building.lastAccessed;
        if(name == null || name.isEmpty()) return "root";
        return TriTermSession.normalizeUserName(name);
    }

    public static String ownerName(Unit unit){
        if(unit == null) return "root";
        if(Vars.player != null && unit == Vars.player.unit()){
            return TriTermSession.normalizeUserName(Vars.player.plainName());
        }
        return "root";
    }

    public static String groupName(Building building){
        return building == null ? "team-none" : "team-" + building.team.name;
    }

    public static String groupName(Unit unit){
        return unit == null ? "team-none" : "team-" + unit.team.name;
    }

    public static boolean isOwner(Building building, String user){
        return user != null && user.equals(ownerName(building));
    }

    public static boolean isOwner(Unit unit, String user){
        return user != null && user.equals(ownerName(unit));
    }

    /** 会话是否属于方块所在的队伍组。 */
    public static boolean inGroup(TriTermSession session, Building building){
        if(session == null || building == null) return false;
        session.refreshTeam();
        return session.team == building.team;
    }

    public static boolean inGroup(TriTermSession session, Unit unit){
        if(session == null || unit == null) return false;
        session.refreshTeam();
        return session.team == unit.team;
    }

    public static String uid(TriTermSession session){
        return session != null && session.isRoot() ? "0" : "1000";
    }

    public static String gid(TriTermSession session){
        return session != null && session.isRoot() ? "0" : "1000";
    }

    /** {@code id} 与 {@code /etc/passwd} 共用的用户列表。 */
    public static Seq<String> users(TriTermSession session){
        Seq<String> out = new Seq<>();
        out.add(TriTermSession.ROOT_USER);
        out.add(TriTermSession.DEFAULT_USER);
        if(session != null && session.user != null && !out.contains(session.user)){
            out.add(session.user);
        }
        if(Vars.player != null){
            String name = Vars.player.plainName();
            if(name != null && !name.trim().isEmpty()){
                name = TriTermSession.normalizeUserName(name);
                if(!out.contains(name)) out.add(name);
            }
        }
        return out;
    }

    /** 当前会话可见的组：root/users + 当前队伍组。 */
    public static Seq<String> groups(TriTermSession session){
        Seq<String> out = new Seq<>();
        out.add("root");
        out.add("users");
        if(session != null){
            session.refreshTeam();
            if(session.team != null && !out.contains("team-" + session.team.name)){
                out.add("team-" + session.team.name);
            }
        }
        return out;
    }

    public static int gidOf(String group){
        if("root".equals(group)) return 0;
        if("users".equals(group)) return 1000;
        if(group != null && group.startsWith("team-")){
            Team team = teamByName(group.substring(5));
            if(team != null) return 2000 + team.id;
        }
        return 2000;
    }

    /** {@code /etc/passwd} 一行。 */
    public static String passwdLine(TriTermSession session, String name){
        boolean root = TriTermSession.ROOT_USER.equals(name);
        int uid = root ? 0 : 1000;
        int gid = root ? 0 : 1000;
        return name + ":x:" + uid + ":" + gid + ":" + (root ? "/root" : "/home/" + name) + ":/bin/trish";
    }

    /** {@code /etc/group} 一行。 */
    public static String groupLine(String group){
        return group + ":x:" + gidOf(group) + ":";
    }

    public static Team teamByName(String name){
        if(name == null) return null;
        for(Team team : Team.all){
            if(team.name.equalsIgnoreCase(name)) return team;
        }
        return null;
    }

    /** 当前会话的组名（主组）。 */
    public static String primaryGroup(TriTermSession session){
        if(session == null) return "users";
        if(session.isRoot()) return "root";
        session.refreshTeam();
        return session.team == null ? "users" : "team-" + session.team.name;
    }

    /** 所有组名（含主组）。 */
    public static Seq<String> memberGroups(TriTermSession session){
        Seq<String> out = new Seq<>();
        out.add(primaryGroup(session));
        if(session != null && session.isRoot()){
            out.add("users");
        }
        return out;
    }
}
