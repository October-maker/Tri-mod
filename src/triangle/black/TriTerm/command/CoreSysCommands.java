package triangle.black.TriTerm.command;

import arc.struct.Seq;
import arc.util.Time;
import mindustry.Vars;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.gen.Unit;
import triangle.black.TriTerm.TriTerm;
import triangle.black.TriTerm.TriTermAcl;
import triangle.black.TriTerm.TriTermConfirm;
import triangle.black.TriTerm.TriTermDispatch;
import triangle.black.TriTerm.TriTermFs;
import triangle.black.TriTerm.TriTermOwner;
import triangle.black.TriTerm.TriTermSession;
import triangle.black.TriTerm.TriTermSystemd;

/** 系统类命令：uname / uptime / id / env / sysctl / systemctl / journalctl / chmod / chown / setfacl / getfacl。 */
public class CoreSysCommands{

    private CoreSysCommands(){}

    public static void register(){
        TriTermDispatch.register("uname", CoreSysCommands::uname);
        TriTermDispatch.register("uptime", CoreSysCommands::uptime);
        TriTermDispatch.register("id", CoreSysCommands::id);
        TriTermDispatch.register("env", CoreSysCommands::env);
        TriTermDispatch.register("sysctl", CoreSysCommands::sysctl);
        TriTermDispatch.register("systemctl", CoreSysCommands::systemctl);
        TriTermDispatch.register("journalctl", CoreSysCommands::journalctl);
        TriTermDispatch.register("chmod", CoreSysCommands::chmod);
        TriTermDispatch.register("chown", CoreSysCommands::chown);
        TriTermDispatch.register("setfacl", CoreSysCommands::setfacl);
        TriTermDispatch.register("getfacl", CoreSysCommands::getfacl);
        TriTermDispatch.register("sudo", CoreSysCommands::sudo);
        TriTermDispatch.register("su", CoreSysCommands::su);
    }

    private static int uname(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        boolean all = args.contains("-a", false);
        String base = "Tri Linux tri 1.3.0 #1 SMP Mindustry 160.8 " + System.getProperty("os.arch");
        out.append(all ? base + " Java " + System.getProperty("java.version") : "Tri Linux").append('\n');
        return 0;
    }

    private static int uptime(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        long seconds = (long)(Vars.state.tick / 60.0);
        long h = seconds / 3600, m = (seconds % 3600) / 60, sec = seconds % 60;
        out.append(String.format(java.util.Locale.ROOT, " %02d:%02d:%02d up %d days, load average: %.2f, %.2f, %.2f\n",
            h, m, sec, seconds / 86400,
            60f / Math.max(Time.delta, 0.001f), (float)Vars.state.serverTps, 60f / Math.max(Time.delta, 0.001f)));
        out.append(" wave ").append(Vars.state.wave)
            .append(", next wave in ").append(String.format(java.util.Locale.ROOT, "%.1fs", Vars.state.wavetime / 60f))
            .append('\n');
        return 0;
    }

    private static int id(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        s.refreshTeam();
        String gid = String.valueOf(TriTermOwner.gidOf(TriTermOwner.primaryGroup(s)));
        out.append("uid=").append(TriTermOwner.uid(s)).append('(').append(s.user).append(')')
            .append(" gid=").append(gid).append('(').append(TriTermOwner.primaryGroup(s)).append(')')
            .append(" groups=");
        Seq<String> groups = TriTermOwner.memberGroups(s);
        for(int i = 0; i < groups.size; i++){
            if(i > 0) out.append(',');
            out.append(TriTermOwner.gidOf(groups.get(i))).append('(').append(groups.get(i)).append(')');
        }
        out.append('\n');
        return 0;
    }

    private static int env(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        if(args.size > 0 && args.first().contains("=")){
            String[] kv = args.first().split("=", 2);
            s.env.put(kv[0], kv.length > 1 ? kv[1] : "");
            return 0;
        }
        s.env.each((k, v) -> out.append(k).append('=').append(v).append('\n'));
        out.append("GAME_WAVE=").append(Vars.state.wave).append('\n');
        out.append("GAME_MAP=").append(Vars.state.map == null ? "none" : Vars.state.map.name()).append('\n');
        return 0;
    }

    private static int sysctl(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        if(args.size == 0){
            for(String k : TriTermFs.RULE_KEYS){
                out.append("rules.").append(k).append(" = ").append(TriTermFs.ruleGet(k)).append('\n');
            }
            out.append("timescale = ").append(String.format(java.util.Locale.ROOT, "%.2f", TriTerm.timescale)).append('\n');
            return 0;
        }

        String key = null, value = null;
        boolean write = false;
        for(int i = 0; i < args.size; i++){
            String a = args.get(i);
            if(a.equals("-w")){
                write = true;
                continue;
            }
            if(a.contains("=")){
                String[] kv = a.split("=", 2);
                key = kv[0];
                value = kv[1];
                write = true;
            }else if(key == null){
                key = a;
            }else if(value == null){
                value = a;
                write = true;
            }
        }
        if(key == null){
            out.append("sysctl: missing key\n");
            return 1;
        }
        String mapped = key.startsWith("rules.") ? "rules/" + key.substring(6) : key;
        if(mapped.equals("zoom")) mapped = "render/zoom";

        if(!write){
            out.append(key).append(" = ").append(TriTermFs.read("/proc/sys/tri/" + mapped)).append('\n');
            return 0;
        }
        TriTermFs.Outcome o = TriTermFs.write(s, "/proc/sys/tri/" + mapped, value, false);
        if(o.code != 0){
            out.append(o.text).append('\n');
            return o.code;
        }
        out.append(key).append(" = ").append(value).append('\n');
        return 0;
    }

    private static int systemctl(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        if(args.size == 0){
            for(String unit : TriTermSystemd.units()){
                out.append(unit).append("  ").append(TriTermSystemd.active(unit)).append('\n');
            }
            return 0;
        }
        if(args.first().equals("status")){
            if(args.size < 2){
                out.append("systemctl: 用法: systemctl status <unit>\n");
                return 1;
            }
            String unit = args.get(1);
            if(!TriTermSystemd.known(unit)){
                out.append("Unit ").append(unit).append(" could not be found.\n");
                return 1;
            }
            out.append(TriTermSystemd.status(unit));
            return 0;
        }
        if(args.first().equals("list-units") || args.first().equals("list-unit-files")){
            for(String unit : TriTermSystemd.units()){
                out.append(unit).append("  ").append(TriTermSystemd.active(unit)).append('\n');
            }
            return 0;
        }
        if(args.size < 2){
            out.append("systemctl: 用法: systemctl start|stop|restart|status <unit>\n");
            return 1;
        }
        if(!s.isRoot()){
            out.append("systemctl: Operation not permitted\n");
            return 1;
        }
        String unit = args.get(1);
        String err = TriTermSystemd.action(unit, args.first());
        if(err != null){
            out.append(err).append('\n');
            return 1;
        }
        out.append("systemctl: ").append(args.first()).append(' ').append(unit).append(" -> ok\n");
        return 0;
    }

    private static int journalctl(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        if(!s.isRoot()){
            out.append("journalctl: Operation not permitted（日志仅 root 可读）\n");
            return 1;
        }
        int n = 20;
        for(int i = 0; i < args.size; i++){
            if(args.get(i).equals("-n") && i + 1 < args.size) n = TriTermFs.parseInt(args.get(i + 1));
        }
        String[] lines = TriTermFs.termLog().split("\n", -1);
        int start = Math.max(0, lines.length - n);
        for(int i = start; i < lines.length; i++){
            if(!lines[i].isEmpty()) out.append(lines[i]).append('\n');
        }
        return 0;
    }

    // ---------------------------------------------------------------- chmod

    private static int chmod(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        if(!s.isRoot()){
            out.append("chmod: Operation not permitted（需要 root 权限）\n");
            return 1;
        }
        boolean recursive = args.contains("-R", false);
        String spec = null, pathArg = null;
        for(String a : args){
            if(a.startsWith("-")) continue;
            if(spec == null) spec = a;
            else pathArg = a;
        }
        if(spec == null || pathArg == null){
            out.append("chmod: 用法: chmod [-R] [ugoa][+-=][rwx] | u:<用户>|g:<组> <op><rwx> <path>\n");
            return 1;
        }
        if(!validModeSpec(spec)){
            out.append("chmod: invalid mode: '").append(spec).append("'（旧式八进制 000/755 已弃用）\n");
            return 1;
        }

        String path = TriTermFs.resolve(s, pathArg);
        TriTermAcl.Target target = TriTermAcl.target(path);
        if(!target.ok){
            out.append("chmod: ").append(target.error).append('\n');
            return 1;
        }
        if(recursive && target.single()){
            out.append("chmod: -R 只用于 /dev/buildings、/dev/units 及其视图\n");
            return 1;
        }
        if(!target.single() && !recursive){
            out.append("chmod: ").append(pathArg).append(": Is a directory （改视图请加 -R）\n");
            return 1;
        }

        if(recursive && ("all".equals(target.scope) || "unit-all".equals(target.scope))){
            final TriTermAcl.Target confirmTarget = target;
            final String confirmSpec = spec;
            String what = "all".equals(target.scope) ? "方块" : "单位";
            String confirmPath = "all".equals(target.scope) ? "/dev/buildings" : "/dev/units";
            TriTermConfirm.ask(s, "chmod -R " + confirmPath + " '" + spec + "'（会改写整张地图所有" + what + "的 ACL）",
                    () -> {
                        String err = applyChmod(s, confirmTarget, confirmSpec, true);
                        return err == null ? TriTermDispatch.result("mode of '" + confirmPath + "' changed to " + confirmSpec + "\n", 0)
                                : TriTermDispatch.result(err + "\n", 1);
                    });
            out.append("chmod -R ").append(confirmPath).append(' ').append(spec).append('\n').append(TriTermConfirm.tip());
            return 0;
        }

        String err = applyChmod(s, target, spec, recursive);
        if(err != null){
            out.append(err).append('\n');
            return 1;
        }
        out.append("mode of '").append(pathArg).append("' changed to ").append(spec).append('\n');
        out.append("team unchanged: ").append(teamSummary(target)).append('\n');
        return 0;
    }

    private static String applyChmod(TriTermSession s, TriTermAcl.Target target, String spec, boolean recursive){
        NamedMode named = parseNamedMode(spec);
        if(named != null){
            TriTermAcl.ensure(target.scope, target.key, target.map, named.principal, named.bits, named.op, false, recursive);
            return null;
        }
        int[] parts = parseMode(spec);
        if(parts == null) return "chmod: invalid mode: " + spec;
        char op = (char)parts[0];
        int who = parts[1];
        int bits = parts[2];

        if((who & 1) != 0) TriTermAcl.ensure(target.scope, target.key, target.map, "owner", bits, op, false, recursive);
        if((who & 2) != 0) TriTermAcl.ensure(target.scope, target.key, target.map, "group", bits, op, false, recursive);
        if((who & 4) != 0) TriTermAcl.ensure(target.scope, target.key, target.map, "other", bits, op, false, recursive);
        return null;
    }

    /** TriTerm 扩展：chmod u:user+rwx / g:team-blue+rwx，把命名主体直接加进扩展开 ACL。 */
    private static class NamedMode{
        char op;
        int bits;
        String principal;
    }

    private static NamedMode parseNamedMode(String spec){
        int colon = spec.indexOf(':');
        if(colon <= 0) return null;
        String kind = spec.substring(0, colon);
        if(!kind.equals("u") && !kind.equals("g")) return null;
        int opIndex = -1;
        for(int i = colon + 1; i < spec.length(); i++){
            char c = spec.charAt(i);
            if(c == '+' || c == '-' || c == '='){
                opIndex = i;
                break;
            }
        }
        if(opIndex < 0 || opIndex == colon + 1) return null;
        String name = spec.substring(colon + 1, opIndex);
        int bits = parseBits(spec.substring(opIndex + 1));
        if(bits < 0) return null;
        NamedMode n = new NamedMode();
        n.op = spec.charAt(opIndex);
        n.bits = bits;
        n.principal = (kind.equals("u") ? "user:" : "grp:") + name;
        return n;
    }

    private static int parseBits(String text){
        int bits = 0;
        for(int i = 0; i < text.length(); i++){
            char c = text.charAt(i);
            if(c == 'r') bits |= TriTermAcl.R;
            else if(c == 'w') bits |= TriTermAcl.W;
            else if(c == 'x' || c == 'X') bits |= TriTermAcl.X;
            else return -1;
        }
        return text.isEmpty() ? -1 : bits;
    }

    /** 返回 {op, whoMask, bits}；whoMask: 1=u 2=g 4=o。 */
    private static int[] parseMode(String spec){
        int i = 0, who = 0;
        while(i < spec.length()){
            char c = spec.charAt(i);
            if(c == 'u') who |= 1;
            else if(c == 'g') who |= 2;
            else if(c == 'o') who |= 4;
            else if(c == 'a') who |= 7;
            else break;
            i++;
        }
        if(who == 0) who = 7;
        if(i >= spec.length()) return null;
        char op = spec.charAt(i++);
        if(op != '+' && op != '-' && op != '=') return null;
        int bits = 0;
        for(; i < spec.length(); i++){
            char c = spec.charAt(i);
            if(c == 'r') bits |= TriTermAcl.R;
            else if(c == 'w') bits |= TriTermAcl.W;
            else if(c == 'x' || c == 'X') bits |= TriTermAcl.X;
            else return null;
        }
        return new int[]{op, who, bits};
    }

    private static boolean validModeSpec(String spec){
        return parseMode(spec) != null || parseNamedMode(spec) != null;
    }

    private static String teamSummary(TriTermAcl.Target target){
        Seq<String> teams = new Seq<>();
        for(Building b : target.buildings){
            if(!teams.contains(b.team.name, false)) teams.add(b.team.name);
        }
        for(Unit u : target.units){
            if(!teams.contains(u.team.name, false)) teams.add(u.team.name);
        }
        return teams.isEmpty() ? "(none)" : teams.toString(", ");
    }

    // ---------------------------------------------------------------- chown

    private static int chown(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        if(!s.isRoot()){
            out.append("chown: Operation not permitted\n");
            return 1;
        }
        boolean recursive = args.contains("-R", false);
        String ownerSpec = null, pathArg = null;
        for(String a : args){
            if(a.startsWith("-")) continue;
            if(ownerSpec == null) ownerSpec = a;
            else pathArg = a;
        }
        if(ownerSpec == null || pathArg == null){
            out.append("chown: 用法: chown [-R] <user>:<team>|:<team>|<user>: <path>\n");
            return 1;
        }
        String user = ownerSpec, teamName = null;
        if(ownerSpec.contains(":")){
            String[] uv = ownerSpec.split(":", 2);
            user = uv[0];
            teamName = uv.length > 1 && !uv[1].isEmpty() ? uv[1] : null;
        }
        if(user.isEmpty() && teamName == null){
            out.append("chown: 需要 user 或 team\n");
            return 1;
        }
        Team team = teamName == null ? null : TriTermOwner.teamByName(teamName);
        if(teamName != null && team == null){
            out.append("chown: unknown team: ").append(teamName).append('\n');
            return 1;
        }

        String path = TriTermFs.resolve(s, pathArg);
        TriTermAcl.Target target = TriTermAcl.target(path);
        if(!target.ok){
            out.append("chown: ").append(target.error).append('\n');
            return 1;
        }
        if(!target.single() && !recursive){
            out.append("chown: ").append(pathArg).append(": Is a directory （改视图请加 -R）\n");
            return 1;
        }
        if(!target.units.isEmpty() && !user.isEmpty()){
            out.append("chown: unit owner 由玩家身份决定，不能修改；单位仅支持 :<team>\n");
            return 1;
        }
        for(Building b : target.buildings){
            if(!user.isEmpty()) b.lastAccessed = user;
            if(team != null) b.team = team;
        }
        for(Unit u : target.units){
            if(team != null) u.team = team;
        }
        out.append("changed ownership of '").append(pathArg).append("' to ");
        out.append(user.isEmpty() ? "(unchanged owner)" : user);
        out.append(':').append(team == null ? "(unchanged team)" : team.name).append('\n');
        out.append("affected: ").append(target.buildings.size).append(" building(s), ")
            .append(target.units.size).append(" unit(s)\n");
        return 0;
    }

    // ---------------------------------------------------------------- ACL

    private static int setfacl(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        if(!s.isRoot()){
            out.append("setfacl: Operation not permitted（需要 root 权限）\n");
            return 1;
        }
        boolean recursive = args.contains("-R", false);
        boolean def = args.contains("-d", false);
        boolean removeAll = args.contains("-b", false);
        boolean remove = args.contains("-x", false);
        String modify = null;
        String pathArg = null;
        for(int i = 0; i < args.size; i++){
            String a = args.get(i);
            if(a.equals("-m") && i + 1 < args.size) modify = args.get(++i);
            else if(a.equals("-x") && i + 1 < args.size) modify = args.get(++i);
            else if(a.startsWith("-")) continue;
            else pathArg = a;
        }
        if(pathArg == null){
            out.append("setfacl: 用法: setfacl [-R] [-d] [-b|-x|-m u:name:rwx,g:name:rwx,o::rwx] <path>\n");
            return 1;
        }
        String path = TriTermFs.resolve(s, pathArg);
        TriTermAcl.Target target = TriTermAcl.target(path);
        if(!target.ok){
            out.append("setfacl: ").append(target.error).append('\n');
            return 1;
        }
        if(!target.single() && !recursive && !def){
            out.append("setfacl: ").append(pathArg).append(": Is a directory （改视图请加 -R 或 -d）\n");
            return 1;
        }

        if(removeAll){
            int n = TriTermAcl.removeExtended(target.scope, target.key, target.map, def);
            out.append("setfacl: ").append(n).append(" extended entr").append(n == 1 ? "y" : "ies").append(" removed\n");
            return 0;
        }
        if(remove){
            if(modify == null){
                out.append("setfacl: -x 需要主体，如 u:alice\n");
                return 1;
            }
            int n = removePrincipals(target, modify, def);
            out.append("setfacl: ").append(n).append(" entr").append(n == 1 ? "y" : "ies").append(" removed\n");
            return 0;
        }
        if(modify == null){
            out.append("setfacl: 需要 -m 或 -x 或 -b\n");
            return 1;
        }
        for(String spec : modify.split(",")){
            String err = aclModify(target, spec, def, recursive);
            if(err != null){
                out.append("setfacl: ").append(err).append('\n');
                return 1;
            }
        }
        out.append("setfacl: '").append(pathArg).append("' updated")
            .append(def ? " (default)" : "").append(recursive ? " recursively" : "").append('\n');
        out.append("team unchanged: ").append(teamSummary(target)).append('\n');
        return 0;
    }

    private static int removePrincipals(TriTermAcl.Target target, String spec, boolean def){
        int removed = 0;
        for(String part : spec.split(",")){
            String principal = principalOf(part);
            if(principal == null){
                continue;
            }
            removed += TriTermAcl.remove(target.scope, target.key, target.map, principal);
        }
        return removed;
    }

    private static String principalOf(String spec){
        String[] parts = spec.split(":", -1);
        if(parts.length < 2) return null;
        if(parts[0].equals("u") && !parts[1].isEmpty()) return "user:" + parts[1];
        if(parts[0].equals("g") && !parts[1].isEmpty()) return "grp:" + parts[1];
        return null;
    }

    private static String aclModify(TriTermAcl.Target target, String spec, boolean def, boolean recursive){
        String[] parts = spec.split(":", -1);
        if(parts.length < 3) return "invalid ACL spec: " + spec;
        String kind = parts[0], name = parts[1], modeText = parts[2];
        int mode = TriTermAcl.parseRwx(modeText);
        if(mode < 0) return "invalid ACL mode: " + modeText;

        String principal;
        if(kind.equals("u") && name.isEmpty()) principal = "owner";
        else if(kind.equals("g") && name.isEmpty()) principal = "group";
        else if(kind.equals("o") && name.isEmpty()) principal = "other";
        else if(kind.equals("u")) principal = "user:" + name;
        else if(kind.equals("g")) principal = "grp:" + name;
        else if(kind.equals("m")) return null; // mask 不支持，忽略
        else return "invalid ACL kind: " + kind;

        TriTermAcl.ensure(target.scope, target.key, target.map, principal, mode, '=', def, recursive);
        return null;
    }

    private static int getfacl(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        boolean recursive = args.contains("-R", false);
        boolean def = args.contains("-d", false);
        String pathArg = null;
        for(String a : args){
            if(!a.startsWith("-")) pathArg = a;
        }
        if(pathArg == null){
            out.append("getfacl: 用法: getfacl [-R] [-d] <path>\n");
            return 1;
        }
        String path = TriTermFs.resolve(s, pathArg);
        if(TriTermFs.isReadDenied(s, path)){
            out.append("getfacl: ").append(pathArg).append(": Permission denied\n");
            return 1;
        }
        TriTermAcl.Target target = TriTermAcl.target(path);
        if(!target.ok){
            out.append("getfacl: ").append(target.error).append('\n');
            return 1;
        }

        if("building".equals(target.scope) && !recursive){
            if(target.buildings.size == 1){
                Building b = target.buildings.first();
                out.append("# file: ").append("/dev/buildings/").append(TriTermFs.pos(b)).append('\n');
                out.append("# owner: ").append(TriTermOwner.ownerName(b)).append('\n');
                out.append("# group: ").append(TriTermOwner.groupName(b)).append('\n');
                out.append(TriTermAcl.bodyFor("building", TriTermFs.pos(b), TriTermAcl.mapKey(), def));
                return 0;
            }
        }
        if("unit".equals(target.scope) && !recursive){
            if(target.units.size == 1){
                Unit u = target.units.first();
                out.append("# file: /dev/units/").append(u.id).append('\n');
                out.append("# owner: ").append(TriTermOwner.ownerName(u)).append('\n');
                out.append("# group: ").append(TriTermOwner.groupName(u)).append('\n');
                out.append(TriTermAcl.bodyFor("unit", String.valueOf(u.id), TriTermAcl.mapKey(), def));
                return 0;
            }
        }
        boolean emitted = false;
        if(!target.units.isEmpty() && target.scope != null && target.scope.startsWith("unit")){
            for(Unit u : target.units){
                if(!TriTermAcl.canRead(s, u)) continue;
                emitted = true;
                out.append("# file: /dev/units/").append(u.id).append('\n');
                out.append("# owner: ").append(TriTermOwner.ownerName(u)).append('\n');
                out.append("# group: ").append(TriTermOwner.groupName(u)).append('\n');
                out.append(TriTermAcl.bodyFor("unit", String.valueOf(u.id), TriTermAcl.mapKey(), def));
                out.append('\n');
            }
            if(!emitted){
                out.append("# file: ").append(target.aclPath()).append('\n');
                out.append("# (no readable entries)\n");
            }
            return 0;
        }
        if(target.buildings.isEmpty() && target.units.isEmpty()){
            out.append("# file: ").append(target.aclPath()).append('\n');
            out.append(TriTermAcl.bodyFor(target.scope, target.key, target.map, def));
            return 0;
        }
        for(Building b : target.buildings){
            if(!TriTermAcl.canRead(s, b)) continue;
            emitted = true;
            out.append("# file: /dev/buildings/").append(TriTermFs.pos(b)).append('\n');
            out.append("# owner: ").append(TriTermOwner.ownerName(b)).append('\n');
            out.append("# group: ").append(TriTermOwner.groupName(b)).append('\n');
            out.append(TriTermAcl.bodyFor("building", TriTermFs.pos(b), TriTermAcl.mapKey(), def));
            out.append('\n');
        }
        if(!emitted){
            out.append("# file: ").append(target.aclPath()).append('\n');
            out.append("# (no readable entries)\n");
        }
        return 0;
    }

    private static int sudo(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        out.append("sudo: command not found\n");
        return 127;
    }

    private static int su(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        out.append("su: command not found\n");
        return 127;
    }
}
