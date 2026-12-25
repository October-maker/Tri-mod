package triangle.black.TriTerm;

import arc.files.Fi;
import arc.struct.StringMap;
import mindustry.Vars;
import mindustry.game.Saves;
import mindustry.mod.Mods;
import triangle.black.TriDebugMode;

import java.util.ArrayList;
import java.util.List;

/**
 * 存档里的 Tri 模组信息。
 *
 * <p>不再使用旁挂 zip：版本直接读原版存档头 {@link mindustry.io.SaveMeta#mods}
 * （格式 {@code 模组名:版本}）；pacman 重写存档时会把编译 id 写进原版 {@code tags}。
 */
public class TriSaveInfo{

    public static final String MOD_NAME = "triangle";
    public static final String TAG_VERSION = "tri.version";
    public static final String TAG_BUILD = "tri.build";

    private TriSaveInfo(){}

    public static String currentVersion(){
        try{
            Mods.LoadedMod mod = Vars.mods == null ? null : Vars.mods.getMod(MOD_NAME);
            if(mod != null && mod.meta != null && mod.meta.version != null) return mod.meta.version;
        }catch(Throwable ignored){
        }
        return BuildInfo.TERM_VERSION;
    }

    /** 存档头里记录的 Tri 版本；没有该模组时返回 null。 */
    public static String savedVersion(Saves.SaveSlot slot){
        if(slot == null || slot.meta == null || slot.meta.mods == null) return null;
        for(String entry : slot.meta.mods){
            if(entry == null) continue;
            int colon = entry.indexOf(':');
            String name = colon < 0 ? entry : entry.substring(0, colon);
            if(MOD_NAME.equals(name)){
                return colon < 0 ? "" : entry.substring(colon + 1);
            }
        }
        return null;
    }

    /** pacman 重写时写入 tags 的编译 id；旧存档没有时返回 null。 */
    public static String savedBuild(Saves.SaveSlot slot){
        if(slot == null || slot.meta == null || slot.meta.tags == null) return null;
        return slot.meta.tags.get(TAG_BUILD);
    }

    /** 存档记录的 Tri 版本与当前不一致（或根本没记录）时需要更新。 */
    public static boolean outdated(Saves.SaveSlot slot){
        String version = savedVersion(slot);
        return version == null || !version.equals(currentVersion());
    }

    /** 存档列表按钮上的一行版本文本。 */
    public static String label(Saves.SaveSlot slot){
        String version = savedVersion(slot);
        String text = version == null ? "Tri: 未记录" : "Tri " + version;
        if(TriDebugMode.enabled()){
            String build = savedBuild(slot);
            text += build != null ? " · build " + build : " · 本机 build " + BuildInfo.buildId();
        }
        return text;
    }

    public static List<Fi> allSaves(){
        List<Fi> out = new ArrayList<>();
        try{
            for(Saves.SaveSlot slot : Vars.control.saves.getSaveSlots()){
                if(slot == null || slot.file == null) continue;
                String n = slot.file.name();
                if(n.endsWith("-backup.msav") || n.endsWith(".msav.bak")) continue;
                out.add(slot.file);
            }
        }catch(Throwable ignored){
        }
        return out;
    }

    /** 重写存档时写入原版 tags 的附加字段。 */
    public static StringMap rewriteTags(){
        StringMap tags = new StringMap();
        tags.put(TAG_VERSION, currentVersion());
        tags.put(TAG_BUILD, String.valueOf(BuildInfo.buildId()));
        return tags;
    }
}