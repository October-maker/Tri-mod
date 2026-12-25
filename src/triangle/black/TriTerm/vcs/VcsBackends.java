package triangle.black.TriTerm.vcs;

import java.io.File;

import arc.Core;
import triangle.black.TriTerm.vcs.core.RepoStore;

/**
 * 后端注册表与 VCS 相关设置项（只写 Core.settings，不直接碰文件）。
 * 设置值在首次访问时读入 volatile 缓存，之后后台线程读取不触碰 Core.settings。
 */
public final class VcsBackends{

    public static final String KEY_BACKEND = "tri.term.vcs.backend";
    public static final String KEY_TOOL_PATH = "tri.term.vcs.toolPath";
    public static final String KEY_MAX_PACK_MB = "tri.term.vcs.maxPackMb";

    public static final String BACKEND_TRI = "tri";
    public static final String BACKEND_SYSTEM = "system";

    public static final int DEFAULT_MAX_PACK_MB = 64;

    private static final TriVcsBackend TRI = new TriVcsBackend();
    private static final SystemVcsBackend SYSTEM = new SystemVcsBackend();

    private static volatile boolean loaded;
    private static volatile String backendId = BACKEND_TRI;
    private static volatile String toolPath = "";
    private static volatile int maxPackMb = DEFAULT_MAX_PACK_MB;

    private VcsBackends(){
    }

    private static void ensureLoaded(){
        if(loaded) return;
        synchronized(VcsBackends.class){
            if(loaded) return;
            try{
                String id = Core.settings.getString(KEY_BACKEND, BACKEND_TRI);
                backendId = BACKEND_SYSTEM.equals(id) ? BACKEND_SYSTEM : BACKEND_TRI;
                String p = Core.settings.getString(KEY_TOOL_PATH, "");
                toolPath = p == null ? "" : p.trim();
                int mb = Core.settings.getInt(KEY_MAX_PACK_MB, DEFAULT_MAX_PACK_MB);
                maxPackMb = (mb < 4 || mb > 512) ? DEFAULT_MAX_PACK_MB : mb;
            }catch(Throwable ignored){
            }
            loaded = true;
        }
    }

    /** TriVCS 数据根目录：{@code <游戏数据目录>/tri-vcs}。 */
    public static File dataDir(){
        return Core.settings.getDataDirectory().child(RepoStore.DIR_NAME).file();
    }

    public static VcsBackend tri(){
        return TRI;
    }

    public static VcsBackend system(){
        return SYSTEM;
    }

    /** 已配置的后端 id（默认 tri）。 */
    public static String backendId(){
        ensureLoaded();
        return backendId;
    }

    public static void setBackendId(String id){
        ensureLoaded();
        backendId = BACKEND_SYSTEM.equals(id) ? BACKEND_SYSTEM : BACKEND_TRI;
        Core.settings.put(KEY_BACKEND, backendId);
    }

    /** 终端手动拉取使用的后端（按配置返回，即使当前不可用也不静默换后端）。 */
    public static VcsBackend selected(){
        return BACKEND_SYSTEM.equals(backendId()) ? SYSTEM : TRI;
    }

    public static VcsBackend byId(String id){
        return BACKEND_SYSTEM.equals(id) ? SYSTEM : TRI;
    }

    /** 系统 git 可执行文件路径设置；空串或 auto 表示自动探测（后台线程安全）。 */
    public static String toolPathSetting(){
        ensureLoaded();
        return toolPath;
    }

    public static void setToolPathSetting(String path){
        ensureLoaded();
        if(path == null || path.isEmpty() || "auto".equalsIgnoreCase(path)){
            toolPath = "";
            Core.settings.put(KEY_TOOL_PATH, "");
        }else{
            toolPath = path.trim();
            Core.settings.put(KEY_TOOL_PATH, toolPath);
        }
    }

    /** 单次拉取总下载上限（默认 64 MB，范围 4~512）。 */
    public static int maxPackMb(){
        ensureLoaded();
        return maxPackMb;
    }

    public static long maxPackBytes(){
        return maxPackMb() * 1024L * 1024L;
    }
}