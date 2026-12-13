package triangle.black.TriTerm.command;

import arc.struct.Seq;
import mindustry.gen.Building;
import triangle.black.TriTerm.TriTermAcl;
import triangle.black.TriTerm.TriTermConfirm;
import triangle.black.TriTerm.TriTermDispatch;
import triangle.black.TriTerm.TriTermFs;
import triangle.black.TriTerm.TriTermOwner;
import triangle.black.TriTerm.TriTermProc;
import triangle.black.TriTerm.TriTermSession;

/** 实体类命令：ps / pgrep / kill。 */
public class CoreProcCommands{

    private CoreProcCommands(){}

    public static void register(){
        TriTermDispatch.register("ps", CoreProcCommands::ps);
        TriTermDispatch.register("pgrep", CoreProcCommands::pgrep);
        TriTermDispatch.register("kill", CoreProcCommands::kill);
    }

    private static int ps(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        for(String line : TriTermProc.ps(args.contains("aux", false) || args.contains("-e", false), s.user)){
            out.append(line).append('\n');
        }
        return 0;
    }

    private static int pgrep(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        boolean full = args.contains("-f", false);
        String pattern = null;
        for(String a : args){
            if(!a.startsWith("-")){
                pattern = a;
                break;
            }
        }
        if(pattern == null){
            out.append("pgrep: missing pattern\n");
            return 2;
        }
        Seq<String> pids = TriTermProc.pgrep(pattern, full);
        for(String pid : pids) out.append(pid).append('\n');
        return pids.size > 0 ? 0 : 1;
    }

    /** 信号：TERM（默认，停用方块 / 杀死单位）、KILL、STOP（停用）、CONT（启用）。 */
    private static int kill(TriTermSession s, Seq<String> args, String stdin, StringBuilder out){
        String signal = "TERM";
        String pidArg = null;
        for(int i = 0; i < args.size; i++){
            String a = args.get(i);
            if(a.equals("-s") && i + 1 < args.size){
                signal = args.get(++i);
            }else if(a.equals("-9") || a.equals("-KILL")){
                signal = "KILL";
            }else if(a.equals("-15") || a.equals("-TERM")){
                signal = "TERM";
            }else if(a.equals("-STOP")){
                signal = "STOP";
            }else if(a.equals("-CONT")){
                signal = "CONT";
            }else if(!a.startsWith("-")){
                pidArg = a;
            }
        }
        if(pidArg == null){
            out.append("kill: 用法: kill [-TERM|-KILL|-STOP|-CONT] <pid>\n");
            return 1;
        }
        int pid = TriTermFs.parseInt(pidArg);
        mindustry.gen.Unit u = TriTermProc.findUnit(pid);
        if(u != null){
            return killUnit(s, u, signal, out);
        }
        Building b = TriTermProc.findBuilding(pid);
        if(b == null){
            out.append("kill: (").append(pidArg).append(") - No such process\n");
            return 1;
        }
        return killBuilding(s, b, signal, out);
    }

    private static int killUnit(TriTermSession s, mindustry.gen.Unit u, String signal, StringBuilder out){
        if(!(s.isRoot() || TriTermOwner.ownerName(u).equals(s.user))){
            out.append("kill: (").append(u.id).append(") - Operation not permitted\n");
            return 1;
        }
        if("STOP".equals(signal) || "CONT".equals(signal)){
            out.append("kill: ").append(signal).append(" not supported for units\n");
            return 1;
        }
        u.kill();
        out.append("kill: unit ").append(u.id).append(" killed\n");
        return 0;
    }

    private static int killBuilding(TriTermSession s, Building b, String signal, StringBuilder out){
        if(!(s.isRoot() || (TriTermAcl.mode(s, b) & TriTermAcl.X) != 0)){
            out.append("kill: (").append(TriTermProc.pid(b)).append(") - Operation not permitted\n");
            return 1;
        }
        if("STOP".equals(signal)){
            b.enabled = false;
            out.append("kill: ").append(TriTermProc.pid(b)).append(" stopped\n");
            return 0;
        }
        if("CONT".equals(signal)){
            b.enabled = true;
            out.append("kill: ").append(TriTermProc.pid(b)).append(" continued\n");
            return 0;
        }
        if("KILL".equals(signal)){
            Runnable action = b::kill;
            if(b.block instanceof mindustry.world.blocks.storage.CoreBlock){
                TriTermConfirm.ask(s, "KILL core at " + TriTermFs.pos(b) + "（会摧毁核心，可能直接结束游戏）",
                        () -> {
                            action.run();
                            return TriTermDispatch.result("kill: " + TriTermProc.pid(b) + " killed\n", 0);
                        });
                out.append("KILL core at ").append(TriTermFs.pos(b)).append('\n').append(TriTermConfirm.tip());
                return 0;
            }
            action.run();
            out.append("kill: ").append(TriTermProc.pid(b)).append(" killed\n");
            return 0;
        }

        // TERM：不摧毁方块，只停用。
        b.enabled = false;
        out.append("kill: ").append(TriTermProc.pid(b)).append(" terminated (enabled=false)\n");
        return 0;
    }
}
