package triangle.black.TriTerm;

import arc.struct.Seq;
import mindustry.Vars;
import mindustry.gen.Building;
import mindustry.gen.Groups;
import mindustry.gen.Unit;
import mindustry.type.Item;
import mindustry.world.modules.ItemModule;

/**
 * 进程/实体层：把单位与建筑映射成 pid，供 {@code ps/pgrep/kill/stat} 使用。
 *
 * <p>单位 pid = {@code unit.id}；建筑 pid = {@code 2_000_000 + tile.pos()}，
 * 保证两类实体不会撞号。
 */
public class TriTermProc{

    public static final int BUILDING_PID_BASE = 2_000_000;

    private TriTermProc(){}

    public static int pid(Building b){
        return BUILDING_PID_BASE + b.tile.x + b.tile.y * Vars.world.width();
    }

    public static Unit findUnit(int id){
        for(Unit u : Groups.unit){
            if(u.id == id) return u;
        }
        return null;
    }

    public static Building findBuilding(int pid){
        int pos = pid - BUILDING_PID_BASE;
        if(pos < 0) return null;
        int x = pos % Math.max(1, Vars.world.width());
        int y = pos / Math.max(1, Vars.world.width());
        return Vars.world.build(x, y);
    }

    public static String describe(Unit u){
        StringBuilder sb = new StringBuilder();
        sb.append("pid: ").append(u.id).append('\n');
        sb.append("type: ").append(u.type.name).append('\n');
        sb.append("team: ").append(u.team.name).append('\n');
        sb.append("health: ").append((int)u.health).append('/').append((int)u.maxHealth()).append('\n');
        sb.append("pos: ").append(fmt(u.x / Vars.tilesize)).append(',').append(fmt(u.y / Vars.tilesize)).append('\n');
        sb.append("rotation: ").append(fmt(u.rotation)).append('\n');
        return sb.toString();
    }

    public static String describe(Building b){
        StringBuilder sb = new StringBuilder();
        sb.append("pid: ").append(pid(b)).append('\n');
        sb.append("block: ").append(b.block.name).append('\n');
        sb.append("team: ").append(b.team.name).append('\n');
        sb.append("pos: ").append(b.tile.x).append(',').append(b.tile.y).append('\n');
        sb.append("health: ").append((int)b.health).append('/').append((int)b.maxHealth()).append('\n');
        sb.append("enabled: ").append(b.enabled).append('\n');
        sb.append("rotation: ").append(b.rotation).append('\n');
        if(b.power != null){
            sb.append("power: ").append(fmt(b.power.status * 100f)).append("%\n");
        }
        if(b.items != null){
            sb.append("items:");
            boolean any = false;
            for(Item item : Vars.content.items()){
                int amount = b.items.get(item);
                if(amount > 0){
                    sb.append(' ').append(item.name).append('=').append(amount);
                    any = true;
                }
            }
            if(!any) sb.append(" (empty)");
            sb.append('\n');
        }
        Object config = b.config();
        if(config != null){
            sb.append("config: ").append(config).append('\n');
        }
        return sb.toString();
    }

    /** ps 表头 + 当前会话按 ACL 可读的实体行。 */
    public static Seq<String> ps(boolean all, TriTermSession session){
        Seq<String> lines = new Seq<>();
        String user = session == null ? "" : session.user;
        lines.add("  PID USER       TEAM      TYPE                 HP        POS");
        for(Unit u : Groups.unit){
            if(!TriTermAcl.canRead(session, u)) continue;
            lines.add(String.format(java.util.Locale.ROOT,
                "%5d %-10s %-9s %-20s %4d/%-4d %.1f,%.1f",
                u.id, user, u.team.name, u.type.name,
                (int)u.health, (int)u.maxHealth(), u.x / Vars.tilesize, u.y / Vars.tilesize));
        }
        for(Building b : Groups.build){
            if(!TriTermAcl.canRead(session, b)) continue;
            lines.add(String.format(java.util.Locale.ROOT,
                "%5d %-10s %-9s %-20s %4d/%-4d %d,%d",
                pid(b), user, b.team.name, b.block.name,
                (int)b.health, (int)b.maxHealth(), b.tile.x, b.tile.y));
        }
        return lines;
    }

    /** pgrep：按类型/方块名匹配当前会话可读实体的 pid。 */
    public static Seq<String> pgrep(String pattern, boolean full, TriTermSession session){
        Seq<String> out = new Seq<>();
        String p = pattern.toLowerCase(java.util.Locale.ROOT);
        for(Unit u : Groups.unit){
            if(!TriTermAcl.canRead(session, u)) continue;
            if(u.type.name.toLowerCase(java.util.Locale.ROOT).contains(p)){
                out.add(String.valueOf(u.id));
            }
        }
        for(Building b : Groups.build){
            if(!TriTermAcl.canRead(session, b)) continue;
            if(b.block.name.toLowerCase(java.util.Locale.ROOT).contains(p)){
                out.add(String.valueOf(pid(b)));
            }
        }
        return out;
    }

    public static boolean kill(int pid, boolean force){
        Unit u = findUnit(pid);
        if(u != null){
            u.kill();
            return true;
        }
        Building b = findBuilding(pid);
        if(b != null){
            if(force){
                b.kill();
            }else{
                b.enabled = false;
            }
            return true;
        }
        return false;
    }

    public static ItemModule items(Building b){
        return b.items;
    }

    private static String fmt(float f){
        return String.format(java.util.Locale.ROOT, "%.1f", f);
    }
}
