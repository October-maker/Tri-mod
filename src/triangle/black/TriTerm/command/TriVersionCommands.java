package triangle.black.TriTerm.command;

import triangle.black.TriDebugMode;
import triangle.black.TriTerm.BuildInfo;
import triangle.black.TriTerm.TriSaveInfo;
import triangle.black.TriTerm.TriTermDispatch;
import triangle.black.TriTerm.TriTermSession;

/**
 * {@code tri --version}：显示 Tri 版本；调试模式下额外显示编译 id。
 */
public class TriVersionCommands{

    public static void register(){
        TriTermDispatch.register("tri", TriVersionCommands::tri);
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