package triangle.black.TriTerm;

import arc.input.KeyBind;
import arc.input.KeyCode;

/**
 * TriTerm 的原生 KeyBind 注册。
 *
 * <p>注册到 {@code control} 分类，因此会出现在 Mindustry「设置 → 控制」中，
 * 不再使用三角设置页的自定义快捷键项。默认 F7，避免与原生 F8 控制台冲突。
 */
public final class TriTermKeybinds{

    /** 打开/关闭 TriTerm；显示名来自 bundle 的 {@code keybind.tri_term}。 */
    public static final KeyBind toggle = KeyBind.add("tri_term", KeyCode.f7, "control");

    private TriTermKeybinds(){}

    /** 触发类加载，确保 KeyBind 在控制页可见。 */
    public static void init(){
    }
}
