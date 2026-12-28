package triangle.black.TriTerm.command;

import arc.scene.Element;
import arc.scene.Group;
import arc.struct.Seq;
import mindustry.Vars;
import mindustry.gen.Building;
import mindustry.gen.Groups;
import mindustry.gen.Unit;
import mindustry.world.Block;
import mindustry.world.Tile;
import triangle.black.TriTerm.TriTermAcl;
import triangle.black.TriTerm.TriTermDispatch;
import triangle.black.TriTerm.TriTermFs;
import triangle.black.TriTerm.TriTermRef;
import triangle.black.TriTerm.TriTermSession;
import triangle.black.TriTerm.TriTermUiTree;
import triangle.black.TriTerm.TriTermWorlds;

/** 文件与世界类命令：ls / cd / pwd / cat / stat / find / grep / echo。 */
public class CoreFsCommands{

    private CoreFsCommands(){}

    public static void register(){
        TriTermDispatch.register("ls", CoreFsCommands::ls);
        TriTermDispatch.register("cd", CoreFsCommands::cd);
        TriTermDispatch.register("pwd", CoreFsCommands::pwd);
        TriTermDispatch.register("cat", CoreFsCommands::cat);
        TriTermDispatch.register("stat", CoreFsCommands::stat);
        TriTermDispatch.register("find", CoreFsCommands::find);
        TriTermDispatch.register("grep", CoreFsCommands::grep);
        TriTermDispatch.register("echo", CoreFsCommands::echo);
        TriTermDispatch.register("mount", CoreFsCommands::mount);
        TriTermDispatch.register("umount", CoreFsCommands::umount);
        TriTermDispatch.register("@", CoreFsCommands::reference);
    }

    private static int ls(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        boolean longFormat = false;
        boolean values = false;
        String path = null;
        for(String a : args){
            if(a.startsWith("-") && a.length() > 1){
                for(int i = 1; i < a.length(); i++){
                    char c = a.charAt(i);
                    if(c == 'l' || c == 'L') longFormat = true;
                    else if(c == 'a' || c == 'A') values = true;
                }
            }else if(!a.startsWith("-")){
                path = a;
            }
        }
        path = TriTermFs.resolve(s, path == null ? "." : path);

        if(TriTermFs.isReadDenied(s, path)){
            out.append("ls: cannot access '").append(path).append("': Permission denied\n");
            return 2;
        }
        String gate = TriTermWorlds.gate(path);
        if(gate != null){
            TriTermDispatch.Result mounted = TriTermWorlds.autoMount(s, gate);
            out.append(mounted.output).append('\n');
            return mounted.code;
        }

        if(!TriTermFs.exists(path)){
            out.append("ls: cannot access '").append(path).append("': No such file or directory\n");
            return 2;
        }
        if(!TriTermFs.isDir(path)){
            out.append(TriTermFs.lsEntry(s, parentOf(path), leafOf(path), longFormat, values)).append('\n');
            return 0;
        }
        Seq<String> names = TriTermFs.list(s, path);
        for(String name : names){
            out.append(TriTermFs.lsEntry(s, path, name, longFormat, values)).append('\n');
        }
        return 0;
    }

    private static int cd(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        String target = args.size == 0 ? s.home : args.first();
        if(target.equals("-")) target = s.env.get("OLDPWD", s.home);
        String path = TriTermFs.resolve(s, target);
        if(TriTermFs.isReadDenied(s, path)){
            out.append("cd: ").append(target).append(": Permission denied\n");
            return 2;
        }
        if(!TriTermFs.exists(path)){
            out.append("cd: ").append(target).append(": No such file or directory\n");
            return 2;
        }
        if(!TriTermFs.isDir(path)){
            out.append("cd: ").append(target).append(": Not a directory\n");
            return 2;
        }
        s.env.put("OLDPWD", s.cwd);
        s.cwd = path;
        s.env.put("PWD", path);
        return 0;
    }

    private static int pwd(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        out.append(s.cwd).append('\n');
        return 0;
    }

    private static int cat(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        if(args.size == 0){
            out.append(stdin);
            return 0;
        }
        int code = 0;
        for(String arg : args){
            String path = TriTermFs.resolve(s, arg);
            if(TriTermFs.isReadDenied(s, path)){
                out.append("cat: ").append(arg).append(": Permission denied\n");
                code = 1;
                continue;
            }
            String gate = TriTermWorlds.gate(path);
            if(gate != null){
                TriTermDispatch.Result mounted = TriTermWorlds.autoMount(s, gate);
                out.append(mounted.output).append('\n');
                code = mounted.code;
                continue;
            }
            if(!TriTermFs.exists(path)){
                out.append("cat: ").append(arg).append(": No such file or directory\n");
                code = 1;
                continue;
            }
            if(TriTermFs.isDir(path)){
                out.append("cat: ").append(arg).append(": Is a directory\n");
                code = 1;
                continue;
            }
            String text = TriTermFs.read(s, path);
            out.append(text);
            if(out.length() == 0 || out.charAt(out.length() - 1) != '\n') out.append('\n');
        }
        return code;
    }

    private static int stat(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        if(args.size == 0){
            out.append("stat: missing operand\n");
            return 1;
        }
        String path = TriTermFs.resolve(s, args.first());
        if(TriTermFs.isReadDenied(s, path)){
            out.append("stat: cannot statx '").append(args.first()).append("': Permission denied\n");
            return 1;
        }
        String gate = TriTermWorlds.gate(path);
        if(gate != null){
            TriTermDispatch.Result mounted = TriTermWorlds.autoMount(s, gate);
            out.append(mounted.output).append('\n');
            return mounted.code;
        }
        if(!TriTermFs.exists(path)){
            out.append("stat: cannot statx '").append(args.first()).append("': No such file or directory\n");
            return 1;
        }
        out.append(TriTermFs.statLines(s, path));
        return 0;
    }

    private static int find(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        String root = ".";
        String type = null, name = null, group = null;
        for(int i = 0; i < args.size; i++){
            String a = args.get(i);
            if(a.equals("-type") && i + 1 < args.size) type = args.get(++i);
            else if(a.equals("-name") && i + 1 < args.size) name = args.get(++i);
            else if(a.equals("-group") && i + 1 < args.size) group = args.get(++i);
            else if(!a.startsWith("-")) root = a;
        }
        String path = TriTermFs.resolve(s, root);
        if(TriTermFs.isReadDenied(s, path)){
            out.append("find: '").append(root).append("': Permission denied\n");
            return 1;
        }
        String regex = name == null ? null : glob(name);
        int found = 0;

        if(path.startsWith("/ui")){
            for(Element e : TriTermUiTree.walk(5000)){
                if(type != null && !"d".equals(type)) continue;
                if(type != null && "d".equals(type) && !(e instanceof Group)) continue;
                if(regex != null && !matches(regex, e.name == null ? e.getClass().getSimpleName() : e.name)) continue;
                out.append(TriTermUiTree.pathOf(e)).append(' ').append(TriTermUiTree.describe(e)).append('\n');
                if(++found >= 500) break;
            }
            if(found == 0) out.append("find: no match\n");
            return 0;
        }

        if(path.equals("/ui") || path.startsWith("/ui/")) return 0;
        if(path.equals("/world") || path.startsWith("/world/")){
            String kind = type == null ? "t" : type;
            if("u".equals(kind)){
                for(Unit u : Groups.unit){
                    if(!TriTermAcl.canRead(s, u)) continue;
                    if(group != null && !u.team.name.equalsIgnoreCase(group)) continue;
                    if(regex != null && !matches(regex, u.type.name)) continue;
                    out.append("/world/units/").append(u.id).append(' ').append(u.type.name)
                        .append(" team=").append(u.team.name).append('\n');
                    if(++found >= 400) break;
                }
            }else if("b".equals(kind)){
                for(Building b : TriTermFs.allBuildings()){
                    if(!TriTermAcl.canRead(s, b)) continue;
                    if(group != null && !b.team.name.equalsIgnoreCase(group)) continue;
                    if(regex != null && !matches(regex, b.block.name)) continue;
                    out.append("/dev/buildings/").append(TriTermFs.pos(b)).append(' ').append(b.block.name)
                        .append(" team=").append(b.team.name).append('\n');
                    if(++found >= 400) break;
                }
            }else{
                for(int y = 0; y < Vars.world.height() && found < 400; y++){
                    for(int x = 0; x < Vars.world.width() && found < 400; x++){
                        Tile t = Vars.world.tile(x, y);
                        if(t == null) continue;
                        if(t.block() == null || t.block().isAir()) continue;
                        Building wb = TriTermFs.buildingAt(x, y);
                        if(wb != null && !TriTermAcl.canRead(s, wb)) continue;
                        if(group != null && (wb == null || !wb.team.name.equalsIgnoreCase(group))) continue;
                        if(regex != null && !matches(regex, t.block().name)) continue;
                        out.append(x).append(',').append(y).append(' ').append(t.block().name).append('\n');
                        found++;
                    }
                }
            }
            if(found == 0) out.append("find: no match\n");
            return 0;
        }

        if(path.startsWith("/dev/buildings")){
            for(Building b : TriTermFs.allBuildings()){
                if(!TriTermAcl.canRead(s, b)) continue;
                if(group != null && !b.team.name.equalsIgnoreCase(group)) continue;
                if(regex != null && !matches(regex, b.block.name)) continue;
                out.append("/dev/buildings/").append(TriTermFs.pos(b)).append(' ').append(b.block.name)
                    .append(" team=").append(b.team.name);
                out.append('\n');
                if(++found >= 400) break;
            }
            if(found == 0) out.append("find: no match\n");
            return 0;
        }

        if(path.startsWith("/dev/units")){
            for(Unit u : TriTermFs.readableUnits(s)){
                if(group != null && !u.team.name.equalsIgnoreCase(group)) continue;
                if(regex != null && !matches(regex, u.type.name)) continue;
                out.append("/dev/units/").append(u.id).append(' ').append(u.type.name)
                    .append(" team=").append(u.team.name).append('\n');
                if(++found >= 400) break;
            }
            if(found == 0) out.append("find: no match\n");
            return 0;
        }

        if(path.startsWith("/content")){
            if(regex == null){
                out.append("find: /content 需要 -name 过滤条件\n");
                return 1;
            }
            for(Block b : Vars.content.blocks()){
                if(matches(regex, b.name)){
                    out.append("/content/blocks/").append(b.name).append('\n');
                    found++;
                }
            }
            for(mindustry.type.Item i : Vars.content.items()){
                if(matches(regex, i.name)){
                    out.append("/content/items/").append(i.name).append('\n');
                    found++;
                }
            }
            for(mindustry.type.UnitType u : Vars.content.units()){
                if(matches(regex, u.name)){
                    out.append("/content/units/").append(u.name).append('\n');
                    found++;
                }
            }
            if(found == 0) out.append("find: no match\n");
            return 0;
        }

        out.append("find: ").append(path).append(": 需要 -name，或先 cd /world、/ui、/dev/buildings、/dev/units、/content\n");
        return 1;
    }

    private static int grep(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        boolean ignoreCase = args.contains("-i", false);
        boolean lineNo = args.contains("-n", false);
        Seq<String> rest = new Seq<>();
        for(String a : args) if(!a.startsWith("-")) rest.add(a);
        if(rest.size == 0){
            out.append("grep: missing pattern\n");
            return 2;
        }
        String pattern = rest.first();
        String text;
        if(rest.size > 1){
            String path = TriTermFs.resolve(s, rest.get(1));
            if(TriTermFs.isReadDenied(s, path)){
                out.append("grep: ").append(rest.get(1)).append(": Permission denied\n");
                return 2;
            }
            if(!TriTermFs.exists(path)){
                out.append("grep: ").append(rest.get(1)).append(": No such file or directory\n");
                return 2;
            }
            if(TriTermFs.isDir(path)){
                out.append("grep: ").append(rest.get(1)).append(": Is a directory\n");
                return 2;
            }
            text = TriTermFs.read(s, path);
        }else{
            text = stdin;
        }

        String needle = ignoreCase ? pattern.toLowerCase(java.util.Locale.ROOT) : pattern;
        String[] lines = text.split("\n", -1);
        int code = 1;
        for(int i = 0; i < lines.length; i++){
            String hay = ignoreCase ? lines[i].toLowerCase(java.util.Locale.ROOT) : lines[i];
            if(hay.contains(needle)){
                if(lineNo) out.append(i + 1).append(':');
                out.append(lines[i]).append('\n');
                code = 0;
            }
        }
        return code;
    }

    private static int echo(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        boolean newline = true;
        s.rawWrite = false;
        int start = 0;
        while(start < args.size){
            String a = args.get(start);
            if(a.equals("-n")){
                newline = false;
                start++;
            }else if(a.equals("--raw")){
                s.rawWrite = true;
                start++;
            }else{
                break;
            }
        }
        for(int i = start; i < args.size; i++){
            if(i > start) out.append(' ');
            out.append(args.get(i));
        }
        if(newline) out.append('\n');
        return 0;
    }

    private static int mount(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        Seq<String> ops = new Seq<>();
        for(String a : args){
            if(!a.startsWith("-")) ops.add(a);
        }
        if(ops.size == 0){
            TriTermWorlds.Archive m = TriTermWorlds.mountedArchive();
            if(m == null){
                out.append("nothing mounted on /mnt\n");
            }else{
                out.append("/worlds/").append(m.name).append(" on /mnt type tri-save (ro)\n");
            }
            return 0;
        }
        String src = ops.first();
        if(!s.isRoot()){
            out.append("mount: Operation not permitted（活化/挂载存档需要 root 权限）\n");
            return 1;
        }
        if(ops.size > 1 && !TriTermFs.normalize(ops.get(1)).equals(TriTermWorlds.MNT)){
            out.append("mount: only /mnt is supported as target\n");
            return 1;
        }
        if(TriTermWorlds.isMntPath(TriTermFs.normalize(src))){
            out.append("mount: /mnt 不能挂到自己身上\n");
            return 1;
        }
        String p = TriTermFs.normalize(src);
        if(p.startsWith(TriTermWorlds.MOUNT + "/")) p = p.substring(TriTermWorlds.MOUNT.length() + 1);
        int slash = p.indexOf('/');
        if(slash >= 0) p = p.substring(0, slash);
        if(p.isEmpty()){
            out.append("mount: missing archive\n");
            return 1;
        }
        out.append(TriTermWorlds.mountPrompt(s, p)).append('\n');
        return 0;
    }

    private static int umount(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        if(!s.isRoot()){
            out.append("umount: Operation not permitted（需要 root 权限）\n");
            return 1;
        }
        if(args.size > 0){
            String p = TriTermFs.normalize(args.first());
            if(!p.equals(TriTermWorlds.MNT) && !p.equals("/")){
                out.append("umount: ").append(args.first()).append(": not mounted\n");
                return 1;
            }
        }
        out.append(TriTermWorlds.umount()).append('\n');
        return 0;
    }

    private static int reference(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        boolean pathOnly = false;
        boolean clear = false;
        Seq<String> operands = new Seq<>();
        for(String a : args){
            if(a.equals("-p")) pathOnly = true;
            else if(a.equals("-c") || a.equals("--clear")) clear = true;
            else if(!a.startsWith("-")) operands.add(a);
        }

        if(clear){
            TriTermRef.clear();
            out.append("@: cleared\n");
            return 0;
        }

        if(operands.size == 0){
            String current = TriTermRef.path();
            if(current == null){
                out.append("@: no reference\n");
                return 1;
            }
            if(TriTermFs.isReadDenied(s, current) || TriTermFs.tilePickHidden(s, current)){
                out.append("@: Permission denied\n");
                return 1;
            }
            out.append(pathOnly ? current : TriTermRef.describe(current)).append('\n');
            return 0;
        }

        String raw = operands.first();
        String path = TriTermFs.resolve(s, raw);
        if(TriTermFs.isReadDenied(s, path)){
            out.append("@: ").append(raw).append(": Permission denied\n");
            return 1;
        }
        if(!TriTermFs.exists(path)){
            out.append("@: ").append(raw).append(": No such file or directory\n");
            return 2;
        }
        TriTermRef.setPath(path);
        out.append(pathOnly ? path : TriTermRef.describe(path)).append('\n');
        return 0;
    }

    private static String parentOf(String path){
        int idx = path.lastIndexOf('/');
        return idx <= 0 ? "/" : path.substring(0, idx);
    }

    private static String leafOf(String path){
        int idx = path.lastIndexOf('/');
        return idx < 0 ? path : path.substring(idx + 1);
    }

    /** 通配符转正则：* → .*，? → .，其余按字面。 */
    public static String glob(String pattern){
        StringBuilder sb = new StringBuilder("^");
        for(int i = 0; i < pattern.length(); i++){
            char c = pattern.charAt(i);
            if(c == '*') sb.append(".*");
            else if(c == '?') sb.append('.');
            else if("\\.[]{}()+-^$|".indexOf(c) >= 0) sb.append('\\').append(c);
            else sb.append(c);
        }
        return sb.append('$').toString();
    }

    public static boolean matches(String regex, String text){
        try{
            return text != null && text.matches(regex);
        }catch(Throwable t){
            return false;
        }
    }
}
