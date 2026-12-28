package triangle.black.TriTerm;

import arc.struct.ObjectMap;
import arc.struct.Seq;
import mindustry.Vars;
import mindustry.game.Team;

/**
 * 一次终端会话：登录状态、当前用户与家目录、环境变量、历史与上一条命令的退出码。
 *
 * <p>调试模式使用 {@code TriSelf}（root）；默认模式使用玩家多人名称，
 * 没有设置名称时使用 {@code someone}。终端打开时无条件自动登录，不再保存密码或登录状态。
 * 身份、uid/gid 与队伍组见 {@link TriTermOwner}。
 */
public class TriTermSession{

    /** root 账号。 */
    public static final String ROOT_USER = "TriSelf";
    /** 默认模式在未设置多人名称时使用的账号。 */
    public static final String DEFAULT_USER = "someone";

    /** 当前登录名（区分大小写）。 */
    public String user = DEFAULT_USER;
    /** 当前用户家目录。 */
    public String home = "/home/" + DEFAULT_USER;
    /** 当前工作目录。 */
    public String cwd = home;
    /** 环境变量。 */
    public final ObjectMap<String, String> env = new ObjectMap<>();
    /** 历史命令（新的在末尾）。 */
    public final Seq<String> history = new Seq<>();
    /** 上一条命令退出码（$?）。 */
    public int lastExit = 0;
    /** root 标记：只有显式 root 登录（调试模式或内部自检）才为 true，不能通过玩家名称伪造。 */
    private boolean root = false;
    /** 当前游戏队伍；登录与换图时刷新。 */
    public Team team = null;
    /** 仅用于自检/模拟跨队伍身份：非空时覆盖玩家队伍。 */
    public Team teamOverride = null;
    /** 待确认的高危写入。 */
    public TriTermConfirm.Pending confirm = null;
    /** echo --raw 越界写入标记，仅单条命令有效。 */
    public boolean rawWrite = false;

    public TriTermSession(){
        setUser(DEFAULT_USER);
    }

    /**
     * 切换普通用户身份，同时重置家目录、环境变量与队伍。
     * 按 Linux 账号规则，保留的超级用户名称不能被普通用户占用，冲突时回落到默认非 root 账号。
     */
    public void setUser(String name){
        applyIdentity(normalizeUserName(name), false);
    }

    /** 显式登录 root 账号；只允许调试模式或内部自检调用，不通过用户名是否等于 root 来判定。 */
    public void loginRoot(){
        applyIdentity(ROOT_USER, true);
    }

    /**
     * 普通账号名规范化：玩家显示名不能变成系统账号，保留名（root / TriSelf）回落到默认非 root 账号。
     */
    public static String normalizeUserName(String name){
        String n = name == null ? "" : name.trim();
        if(n.isEmpty() || n.equalsIgnoreCase("player")) return DEFAULT_USER;
        if(isReservedUserName(n)) return DEFAULT_USER;
        return n;
    }

    /** Linux 风格的保留系统账号名：root 以及本模组根账号 TriSelf（大小写不敏感防冒充）。 */
    public static boolean isReservedUserName(String name){
        if(name == null) return false;
        String n = name.trim();
        return n.equalsIgnoreCase(ROOT_USER) || n.equalsIgnoreCase("root");
    }

    private void applyIdentity(String name, boolean rootLogin){
        user = rootLogin ? ROOT_USER : normalizeUserName(name);
        root = rootLogin && ROOT_USER.equals(user);
        home = "/home/" + user;
        cwd = home;
        clearConfirm();
        history.clear();

        env.put("USER", user);
        env.put("LOGNAME", user);
        env.put("HOME", home);
        env.put("SHELL", "/bin/trish");
        env.put("PATH", "/bin:/content:/dev:/proc:/ui");
        env.put("HOSTNAME", "tri");
        env.put("TERM", "arc-term");
        env.put("LANG", "zh_CN.UTF-8");
        refreshTeam();
    }

    /** 队伍会随玩家重生/换图变化，每次权限判断前刷新。 */
    public void refreshTeam(){
        if(teamOverride != null){
            team = teamOverride;
            return;
        }
        if(Vars.player != null){
            team = Vars.player.team();
        }
    }

    public String prompt(){
        String dir = cwd.equals(home) ? "~" : cwd;
        return user + "@tri:" + dir + (isRoot() ? "# " : "$ ");
    }

    public boolean isRoot(){
        return root && ROOT_USER.equals(user);
    }

    public void addHistory(String line){
        if(line == null || line.trim().isEmpty()) return;
        if(history.size > 0 && history.peek().equals(line)) return;
        history.add(line);
        if(history.size > 500){
            history.remove(0);
        }
    }

    public void clearConfirm(){
        confirm = null;
        rawWrite = false;
    }
}
