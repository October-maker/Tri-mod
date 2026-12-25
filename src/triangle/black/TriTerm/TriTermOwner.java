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
 *   <li>root：调试模式下的 {@code TriSelf}，可绕过一切权限（不可变对象除外）。</li>
 *   <li>普通用户：默认模式下的玩家名称；没有 sudo/su，root 专属操作返回 EPERM。</li>
 *   <li>所有者：方块取 {@link Building#lastAccessed}（空则 root），单位取玩家名。</li>
 *   <li>组：方块与单位都属于 {@code team-<队伍名>}；root 另属 {@code root}，普通用户另属 {@code users}。</li>
 *   <li>系统服务账号：按功能域一个账号（命名 {@code tri}+域名，uid/gid 从 900 起），
 *       仅用于后台服务身份，{@code /bin/nologin} 不可登录；本轮只有 {@code trivcs}（Tmail 同步）。</li>
 * </ul>
 */
public class TriTermOwner{

    /** TriVCS 同步服务账号（与 {@code VcsPrincipal.SERVICE_TRIVCS} 对应）。 */
    public static final String VCS_SERVICE_USER = "trivcs";
    /** 服务账号 uid/gid 起始值。 */
    public static final int SERVICE_UID_BASE = 900;

    /** 一个系统服务账号的定义（不建实际目录，也不允许 setUser 登录）。 */
    public static final class ServiceUser{
        public final String name;
        public final int uid;
        public final String gecos;
        public final String home;
        public final String shell = "/bin/nologin";

        ServiceUser(String name, int uid, String gecos, String home){
            this.name = name;
            this.uid = uid;
            this.gecos = gecos;
            this.home = home;
        }
    }

    private static final Seq<ServiceUser> SERVICE_USERS = Seq.with(
        new ServiceUser(VCS_SERVICE_USER, SERVICE_UID_BASE, "TriVCS sync", "/var/lib/tri-vcs")
    );

    private TriTermOwner(){
    }

    public static boolean isServiceUser(String name){
        return serviceUser(name) != null;
    }

    public static ServiceUser serviceUser(String name){
        if(name == null) return null;
        for(ServiceUser u : SERVICE_USERS){
            if(u.name.equals(name)) return u;
        }
        return null;
    }

    public static Seq<ServiceUser> serviceUsers(){
        return SERVICE_USERS;
    }

    public static String ownerName(Building building){
        if(building == null) return "root";
        String name = building.lastAccessed;
        return name == null || name.isEmpty() ? "root" : name;
    }

    public static String ownerName(Unit unit){
        if(unit == null) return "root";
        if(unit.isPlayer() && Vars.player != null) return Vars.player.plainName();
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
            if(name != null && !name.isEmpty() && !out.contains(name)){
                out.add(name);
            }
        }
        for(ServiceUser u : SERVICE_USERS){
            if(!out.contains(u.name)) out.add(u.name);
        }
        return out;
    }

    /** 当前会话可见的组：root/users + 当前队伍组 + 各系统服务账号的同名组。 */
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
        for(ServiceUser u : SERVICE_USERS){
            if(!out.contains(u.name)) out.add(u.name);
        }
        return out;
    }

    public static int gidOf(String group){
        if("root".equals(group)) return 0;
        if("users".equals(group)) return 1000;
        ServiceUser su = serviceUser(group);
        if(su != null) return su.uid;
        if(group != null && group.startsWith("team-")){
            Team team = teamByName(group.substring(5));
            if(team != null) return 2000 + team.id;
        }
        return 2000;
    }

    /** {@code /etc/passwd} 一行。 */
    public static String passwdLine(TriTermSession session, String name){
        ServiceUser su = serviceUser(name);
        if(su != null){
            return su.name + ":x:" + su.uid + ":" + su.uid + ":" + su.gecos + ":" + su.home + ":" + su.shell;
        }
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
