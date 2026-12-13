package triangle.black.TriTerm;

import arc.struct.Seq;
import mindustry.Vars;
import mindustry.core.GameState;

/**
 * systemd 风格的四个单元：
 * <ul>
 *   <li>{@code tri-wave.service}：{@code rules.waves}</li>
 *   <li>{@code tri-spawner.service}：{@code rules.waveTimer}</li>
 *   <li>{@code tri-clock.service}：暂停 / 继续游戏时间</li>
 *   <li>{@code tri-weather.service}：地图天气（只能 stop，天气类型由地图决定）</li>
 * </ul>
 * 裸名（wave、spawner…）一律报 {@code Unit xxx could not be found}，不做别名猜测。
 */
public class TriTermSystemd{

    public static final String WAVE = "tri-wave.service";
    public static final String SPAWNER = "tri-spawner.service";
    public static final String CLOCK = "tri-clock.service";
    public static final String WEATHER = "tri-weather.service";

    private TriTermSystemd(){
    }

    public static Seq<String> units(){
        Seq<String> out = new Seq<>();
        out.add(WAVE);
        out.add(SPAWNER);
        out.add(CLOCK);
        out.add(WEATHER);
        return out;
    }

    public static boolean known(String name){
        return WAVE.equals(name) || SPAWNER.equals(name) || CLOCK.equals(name) || WEATHER.equals(name);
    }

    public static String active(String name){
        if(WAVE.equals(name)) return Vars.state.rules.waves ? "active" : "inactive";
        if(SPAWNER.equals(name)) return Vars.state.rules.waveTimer ? "active" : "inactive";
        if(CLOCK.equals(name)) return Vars.state.isPaused() ? "inactive (paused)" : "active";
        if(WEATHER.equals(name)) return Vars.state.rules.weather.size == 0 ? "inactive" : "active";
        return "not-found";
    }

    public static String status(String name){
        StringBuilder sb = new StringBuilder();
        sb.append("● ").append(name).append(" - ").append(active(name)).append('\n');
        if(WAVE.equals(name)){
            sb.append("   waves: ").append(Vars.state.rules.waves).append('\n');
            sb.append("   wave: ").append(Vars.state.wave).append('\n');
            sb.append("   next: ").append(String.format(java.util.Locale.ROOT, "%.1fs", Vars.state.wavetime / 60f)).append('\n');
        }else if(SPAWNER.equals(name)){
            sb.append("   waveTimer: ").append(Vars.state.rules.waveTimer).append('\n');
        }else if(CLOCK.equals(name)){
            sb.append("   state: ").append(Vars.state.getState().name()).append('\n');
            sb.append("   timescale: ").append(String.format(java.util.Locale.ROOT, "%.2f", TriTerm.timescale)).append('\n');
        }else{
            sb.append("   weather: ").append(Vars.state.rules.weather.size).append(" active\n");
            Vars.state.rules.weather.each(w -> sb.append("   - ").append(w.weather.name).append('\n'));
        }
        return sb.toString();
    }

    /** @return null 表示成功，否则为错误文案。 */
    public static String action(String name, String verb){
        if(!known(name)) return "Unit " + name + " could not be found.";
        boolean start = "start".equals(verb) || "restart".equals(verb);
        boolean stop = "stop".equals(verb);
        if(!start && !stop && !"reload".equals(verb)) return "Unknown operation: " + verb;

        if(WAVE.equals(name)) Vars.state.rules.waves = start;
        else if(SPAWNER.equals(name)) Vars.state.rules.waveTimer = start;
        else if(CLOCK.equals(name)){
            if(start && Vars.state.isPaused()) Vars.state.set(GameState.State.playing);
            if(stop && Vars.state.isPlaying()) Vars.state.set(GameState.State.paused);
        }else if(WEATHER.equals(name)){
            if(start) return "Operation not supported: weather 类型由地图规则定义，只能 stop";
            Vars.state.rules.weather.clear();
        }
        return null;
    }
}
