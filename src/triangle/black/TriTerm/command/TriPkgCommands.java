package triangle.black.TriTerm.command;

import arc.files.Fi;
import mindustry.Vars;
import mindustry.game.Saves;
import mindustry.io.SaveIO;
import mindustry.io.SaveOptions;
import triangle.black.TriDebugMode;
import triangle.black.TriTerm.BuildInfo;
import triangle.black.TriTerm.TriSaveInfo;
import triangle.black.TriTerm.TriTermConfirm;
import triangle.black.TriTerm.TriTermDispatch;
import triangle.black.TriTerm.TriTermSession;
import triangle.black.TriTerm.TriTermWorlds;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code pacman}（存档重写）与 {@code tri --version}。
 *
 * <p>pacman 与 Arch 一样仅 root 可运行：{@code -Syu} 重写版本不一致的存档，
 * {@code -Syy} 强制重写全部目标。重写会先在存档旁生成带时间戳的 {@code .bak-*} 备份，
 * 并用英文明确告知存档损坏风险，要求 {@code [Y/n]} 确认。
 */
public class TriPkgCommands{

    public static void register(){
        TriTermDispatch.register("pacman", TriPkgCommands::pacman);
        TriTermDispatch.register("tri", TriPkgCommands::tri);
    }

    private static int pacman(TriTermSession session, arc.struct.Seq<String> args, String stdin, StringBuilder out){
        if(!session.isRoot()){
            out.append("error: you cannot perform this operation unless you are root.\n");
            return 1;
        }
        boolean sync = false, force = false;
        for(String a : args){
            if(a.startsWith("-")){
                if(a.contains("y")) sync = true;
                if(a.contains("yy")) force = true;
            }
        }
        if(!sync){
            out.append("usage: pacman -Syu | pacman -Syy\n");
            out.append("  -Syu  rewrite saves whose recorded Tri version differs from the current one\n");
            out.append("  -Syy  force rewrite even when the recorded version matches\n");
            return 1;
        }

        List<Saves.SaveSlot> targets = collectSlots();
        if(targets.isEmpty()){
            out.append("error: no save slots found.\n");
            return 1;
        }

        List<Saves.SaveSlot> todo = new ArrayList<>();
        for(Saves.SaveSlot slot : targets){
            if(force || TriSaveInfo.outdated(slot)) todo.add(slot);
        }

        out.append(":: Synchronising package databases...\n");
        out.append(" tri ").append(TriSaveInfo.currentVersion()).append("-").append(BuildInfo.buildId()).append('\n');
        out.append(":: Starting full system upgrade...\n");
        if(todo.isEmpty()){
            out.append(" there is nothing to do\n");
            return 0;
        }

        out.append("resolving dependencies...\n");
        out.append("looking for conflicting packages...\n\n");
        out.append("Packages (").append(todo.size()).append(")\n");
        for(Saves.SaveSlot slot : todo){
            String saved = TriSaveInfo.savedVersion(slot);
            out.append("  ").append(slot.getName()).append("  Tri ")
                .append(saved == null ? "unrecorded" : saved)
                .append(" -> ").append(TriSaveInfo.currentVersion()).append('\n');
        }
        out.append("\nWARNING: pacman will REWRITE the .msav files in place using the currently loaded Tri mod.\n");
        out.append("         If block/unit ids shifted between versions, a rewritten save may become\n");
        out.append("         unreadable. A timestamped backup (<name>.msav.bak-<time>) is created next\n");
        out.append("         to each save before rewriting. It is strongly recommended to back up your\n");
        out.append("         whole saves folder before continuing.\n\n");
        out.append(":: Proceed with rewrite? [Y/n] ");

        String prompt = out.toString();
        TriTermConfirm.ask(session, prompt, () -> {
            StringBuilder done = new StringBuilder();
            int[] counts = {0, 0};
            for(Saves.SaveSlot slot : todo){
                String error = rewriteSlot(slot);
                if(error == null){
                    counts[0]++;
                    done.append("(1/1) rewriting ").append(slot.getName()).append(" ... done\n");
                }else{
                    counts[1]++;
                    done.append("error: ").append(error).append('\n');
                }
            }
            done.append("\nrewritten ").append(counts[0]).append(" save(s)");
            if(counts[1] > 0) done.append(", ").append(counts[1]).append(" failed");
            done.append(".\n");
            return TriTermDispatch.result(done.toString(), counts[1] > 0 ? 1 : 0);
        }, true);

        return 0;
    }

    /**
     * 重写单个存档：先备份，再隔离加载→写临时文件→校验→替换。
     *
     * @return null 成功；否则为错误信息（原存档未被替换）
     */
    public static String rewriteSlot(Saves.SaveSlot slot){
        if(slot == null || slot.file == null) return "no save slot";
        Fi file = slot.file;
        Fi backup = file.sibling(file.name() + ".bak-" + System.currentTimeMillis());
        Fi tmp = file.sibling(file.name() + ".rewrite.tmp");
        try{
            file.copyTo(backup);
            if(tmp.exists()) tmp.delete();

            SaveOptions options = new SaveOptions();
            options.extraTags = TriSaveInfo.rewriteTags();

            String error = TriTermWorlds.rewrite(file, tmp, options);
            if(error != null){
                tmp.delete();
                return "rewrite failed: " + error + " (backup kept: " + backup.name() + ")";
            }
            if(!SaveIO.isSaveValid(tmp)){
                tmp.delete();
                return "rewritten file failed validation (backup kept: " + backup.name() + ")";
            }
            file.delete();
            tmp.moveTo(file);
            slot.meta = SaveIO.getMeta(file);
            return null;
        }catch(Throwable t){
            if(tmp.exists()) tmp.delete();
            return "rewrite failed: " + t.getClass().getSimpleName() + ": " + t.getMessage()
                + " (backup kept: " + backup.name() + ")";
        }
    }

    private static List<Saves.SaveSlot> collectSlots(){
        List<Saves.SaveSlot> out = new ArrayList<>();
        try{
            boolean inGame = Vars.state != null && Vars.state.isGame();
            Saves.SaveSlot current = Vars.control == null || Vars.control.saves == null ? null : Vars.control.saves.getCurrent();
            if(inGame && current != null && current.file != null){
                out.add(current);
                return out;
            }
            for(Saves.SaveSlot slot : Vars.control.saves.getSaveSlots()){
                if(slot == null || slot.file == null) continue;
                String n = slot.file.name();
                if(n.endsWith("-backup.msav") || n.endsWith(".msav.bak")) continue;
                out.add(slot);
            }
        }catch(Throwable ignored){
        }
        return out;
    }

    private static int tri(TriTermSession session, arc.struct.Seq<String> args, String stdin, StringBuilder out){
        boolean version = args.isEmpty();
        for(String a : args){
            if("--version".equals(a) || "-v".equals(a) || "version".equals(a)) version = true;
        }
        if(!version){
            out.append("usage: tri --version\n");
            return 1;
        }
        out.append("Tri ").append(TriSaveInfo.currentVersion()).append('\n');
        if(TriDebugMode.enabled()){
            out.append("build ").append(BuildInfo.buildId()).append('\n');
        }
        return 0;
    }
}