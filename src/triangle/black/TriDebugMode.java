package triangle.black;

import arc.Core;
import arc.Events;
import arc.files.Fi;
import arc.util.Log;
import mindustry.Vars;
import mindustry.game.EventType.ClientLoadEvent;
import mindustry.io.MapIO;
import mindustry.maps.Map;
import mindustry.world.meta.BuildVisibility;

/**
 * 调试模式（{@code tri.debugMode}）。
 *
 * <p>只在启动时读一次：设置页改值后弹「需要重启」提示，不热切换。
 * 启动快照决定：投影方块是否进建造菜单、投影内容是否进数据库、
 * {@code testland} 地图是否可见、TriTerm 是否自动登录 {@code TriSelf}(root)。
 * 终端本身在默认模式下也可打开。
 */
public class TriDebugMode{

    /** 设置键，同时也是 bundle 前缀。 */
    public static final String KEY = "tri.debugMode";
    /** 投影地图的文件名（不含扩展名）。 */
    public static final String MAP_NAME = "testland";
    /** 不放进 assets/maps，避免原版自动扫描；调试模式启动时手动加入地图列表。 */
    public static final String MAP_PATH = "tri-debug-maps/testland.msav";

    private static boolean enabled = false;
    private static boolean initialized = false;

    private TriDebugMode(){}

    /** 在 {@code triangle} 构造中调用一次，读取启动快照。 */
    public static void init(){
        if(initialized) return;
        initialized = true;
        String override = System.getProperty("tri.debug");
        enabled = override != null
            ? Boolean.parseBoolean(override)
            : Core.settings.getBool(KEY, false);
        // 地图列表就绪后再过滤，避免在构造期访问未初始化的 Vars.maps
        Events.on(ClientLoadEvent.class, e -> applyMapVisibility());
    }

    /** 启动快照：调试模式是否开启。 */
    public static boolean enabled(){
        return enabled;
    }

    /** 投影方块在建造菜单里的可见性。 */
    public static BuildVisibility contentVisibility(){
        return enabled ? BuildVisibility.shown : BuildVisibility.hidden;
    }

    /** 调试模式打开时把投影地图加入地图列表；关闭时只从列表移除（不删文件）。 */
    public static void applyMapVisibility(){
        if(Vars.maps == null) return;

        if(enabled){
            ensureDebugMap();
            writeStartupLog();
        }else{
            clearStartupLog();
            try{
                for(int i = Vars.maps.all().size - 1; i >= 0; i--){
                    Map map = Vars.maps.all().get(i);
                    if(map.file != null && MAP_NAME.equals(map.file.nameWithoutExtension())
                        && map.file.path().replace('\\', '/').contains("tri-debug-maps")){
                        Vars.maps.all().remove(i);
                    }
                }
            }catch(Throwable t){
                Log.err("[TriDebugMode] 移除投影地图失败: @", t.getMessage());
            }
        }
    }

    /** 调试模式的日志固定写到游戏数据目录的 log.txt，避免受启动工作目录影响。 */
    private static Fi logFile(){
        return Vars.dataDirectory != null ? Vars.dataDirectory.child("log.txt") : Core.files.local("log.txt");
    }

    /** 调试模式启用时向 log.txt 写一条记录；先移除上一次本模组写的行，保留游戏自己的日志。 */
    private static void writeStartupLog(){
        try{
            String time = java.time.LocalDateTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            Fi log = logFile();
            String old = log.exists() ? log.readString() : "";
            String cleaned = old.replaceAll("(?m)^.*\\[TriDebugMode\\].*\\R?", "");
            log.writeString(cleaned + "[" + time + "] [TriDebugMode] 调试模式已启用；投影内容、testland、TriSelf(root) 终端已激活\n");
        }catch(Throwable t){
            Log.err("[TriDebugMode] 写 log.txt 失败: @", t.getMessage());
        }
    }

    /** 关闭调试模式时只移除本模组写的那一行，保留游戏自己的日志。 */
    private static void clearStartupLog(){
        try{
            Fi log = logFile();
            if(!log.exists()) return;
            String text = log.readString();
            if(!text.contains("[TriDebugMode]")) return;
            String cleaned = text.replaceAll("(?m)^.*\\[TriDebugMode\\].*\\R?", "");
            if(cleaned.isEmpty()) log.delete();
            else log.writeString(cleaned);
        }catch(Throwable ignored){
        }
    }

    /** 从模组包内读取 tri-debug-maps/testland.msav，解到游戏数据目录后加入地图列表。 */
    private static void ensureDebugMap(){
        try{
            for(Map map : Vars.maps.all()){
                if(map.file != null && map.file.path().replace('\\', '/').contains("tri-debug-maps")) return;
            }

            // 模组包在运行时是 zip，不能直接用 Fi 读取内部路径；先解压到数据目录
            java.io.InputStream in = TriDebugMode.class.getResourceAsStream("/" + MAP_PATH);
            if(in == null){
                in = TriDebugMode.class.getClassLoader().getResourceAsStream(MAP_PATH);
            }
            if(in == null){
                Log.warn("[TriDebugMode] 模组包内找不到地图: @", MAP_PATH);
                return;
            }

            Fi cache = Core.files.local("tri-debug-maps/testland.msav");
            cache.parent().mkdirs();
            cache.write(in, false);
            in.close();

            Map map = MapIO.createMap(cache, true);
            Vars.maps.all().add(map);
        }catch(Throwable t){
            Log.err("[TriDebugMode] 载入投影地图失败: @", t);
        }
    }

    /** 终端是否可用（供 TriTerm 使用）。 */
    public static boolean terminalEnabled(){
        return enabled;
    }
}
