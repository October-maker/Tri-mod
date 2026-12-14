package triangle.black.TriTerm;

import arc.Core;
import arc.input.KeyBind;
import arc.input.KeyCode;

import java.lang.reflect.Field;

/**
 * TriTerm 的全部热键，统一用原生 {@link KeyBind#add(String, KeyBind.KeybindValue, String)} 注册。
 *
 * <p>因此三条热键都是普通按键绑定：出现在「设置 → 控制（按键绑定）」里 TriTerm 分组下，
 * 能像原版键位一样录制、取消绑定与重置；修饰键由该版本的按键对话框原生录制，
 * 不再需要模组自绘文本框。
 *
 * <ul>
 *   <li>{@link #toggle}：打开/关闭终端，默认单键 {@code F7}；</li>
 *   <li>{@link #pick}：{@code @} 抓取引用，默认 {@code Ctrl+Alt+鼠标左键}；</li>
 *   <li>{@link #backup}：终端开关备份键，默认 {@code Ctrl+Alt+F8}。</li>
 * </ul>
 */
public final class TriTermKeybinds{

    /** 与原版 {@code KeyBind.modifierShift / modifierCtrl / modifierAlt} 相同的位值。 */
    private static final int MOD_SHIFT = 1, MOD_CTRL = 2, MOD_ALT = 4;
    /** 原版 {@code KeyBind.modifierExact}：要求修饰键完全一致（多按一个修饰键就不匹配）。 */
    private static final int MOD_EXACT = Integer.MIN_VALUE;

    /** 打开/关闭 TriTerm；显示名来自 bundle 的 {@code keybind.tri_term.name}。 */
    public static final KeyBind toggle = KeyBind.add("tri_term", KeyCode.f7, "control");
    /** {@code @} 抓取引用；默认 Ctrl+Alt+左键。 */
    public static final KeyBind pick = KeyBind.add("tri_term_pick", axis(KeyCode.mouseLeft, MOD_CTRL | MOD_ALT), "control");
    /** 终端开关备份键；默认 Ctrl+Alt+F8。 */
    public static final KeyBind backup = KeyBind.add("tri_term_backup", axis(KeyCode.f8, MOD_CTRL | MOD_ALT), "control");

    private static Field modifierField;
    private static boolean modifierFieldResolved;
    /** 该 Arc 是否支持给按键绑定附带修饰键（MindustryX 支持，标准 Arc 不支持）。 */
    private static boolean modifiersSupported;

    private TriTermKeybinds(){
    }

    /** 触发类初始化，确保三条绑定在设置界面构建之前注册完毕。 */
    public static void init(){
    }

    /**
     * 构造带修饰键的 {@link KeyBind.Axis}。
     *
     * <p>MindustryX 的 Arc 提供 {@code Axis(KeyCode, int)} 构造器与 {@code modifiers} 字段，
     * 标准 Arc 只有 {@code Axis(KeyCode)}。这里优先走原生构造器，缺失时退化为单键并标记
     * 不支持修饰键，组合键因此不会在标准 Arc 上退化成“裸键触发”。
     */
    private static KeyBind.Axis axis(KeyCode key, int modifiers){
        if(modifiers != 0){
            try{
                KeyBind.Axis value = KeyBind.Axis.class.getConstructor(KeyCode.class, int.class).newInstance(key, modifiers);
                modifiersSupported = true;
                return value;
            }catch(Throwable ignored){
                // 标准 Arc 不支持修饰键。
            }
        }else{
            modifiersSupported = true;
        }
        return new KeyBind.Axis(key);
    }

    /** 该按键（或鼠标键）是不是这个绑定的触发键，且修饰键匹配。 */
    public static boolean matches(KeyBind bind, KeyCode key){
        if(bind == null || key == null || bind.value == null) return false;
        return bind.value.key == key && modifiersHeld(bind, bind.value);
    }

    /** 绑定当前是否按住（含修饰键）。 */
    public static boolean held(KeyBind bind){
        if(bind == null || bind.value == null) return false;
        return Core.input.keyDown(bind.value.key) && modifiersHeld(bind, bind.value);
    }

    /** 绑定是否在本帧刚按下（含修饰键）。 */
    public static boolean tapped(KeyBind bind){
        if(bind == null || bind.value == null) return false;
        return Core.input.keyTap(bind.value.key) && modifiersHeld(bind, bind.value);
    }

    /** 触发键是否为鼠标键（鼠标键由输入处理器抢先消费，不再走键盘路径）。 */
    public static boolean isMouse(KeyBind bind){
        return bind != null && bind.value != null && bind.value.key != null
            && bind.value.key.name().startsWith("mouse");
    }

    /** 自检用：一条绑定的“名称=修饰键+键位”文本。 */
    public static String describe(KeyBind bind){
        if(bind == null) return "null";
        KeyBind.Axis value = bind.value;
        if(value == null || value.key == null) return bind.name + "=unset";

        int mods = requiredModifiers(value);
        StringBuilder out = new StringBuilder(bind.name).append('=');
        if((mods & MOD_CTRL) != 0) out.append("Ctrl+");
        if((mods & MOD_ALT) != 0) out.append("Alt+");
        if((mods & MOD_SHIFT) != 0) out.append("Shift+");
        return out.append(value.key.name()).toString();
    }

    /**
     * 绑定要求的修饰键是否都已按下。
     *
     * <p>{@code pick} / {@code backup} 按组合键设计：若当前 Arc 不支持修饰键，
     * 它们直接视为未命中，避免退化成裸键触发。
     */
    private static boolean modifiersHeld(KeyBind bind, KeyBind.Axis value){
        int required = requiredModifiers(value);
        if(required == 0 && !modifiersSupported && comboSemantics(bind)) return false;
        if(required != 0 && modifierField() == null) return false;

        boolean exact = (required & MOD_EXACT) != 0;
        required &= ~MOD_EXACT;

        int now = currentModifiers();
        return exact ? now == required : (now & required) == required;
    }

    private static boolean comboSemantics(KeyBind bind){
        return bind == pick || bind == backup;
    }

    private static int currentModifiers(){
        int mask = 0;
        if(Core.input.keyDown(KeyCode.shiftLeft) || Core.input.keyDown(KeyCode.shiftRight)) mask |= MOD_SHIFT;
        if(Core.input.keyDown(KeyCode.controlLeft) || Core.input.keyDown(KeyCode.controlRight)) mask |= MOD_CTRL;
        if(Core.input.keyDown(KeyCode.altLeft) || Core.input.keyDown(KeyCode.altRight)) mask |= MOD_ALT;
        return mask;
    }

    /** 读该绑定要求的修饰键；标准 Arc 没有这个字段时返回 0。 */
    private static int requiredModifiers(KeyBind.Axis value){
        Field field = modifierField();
        if(field == null) return 0;
        try{
            return field.getInt(value);
        }catch(Throwable ignored){
            return 0;
        }
    }

    private static Field modifierField(){
        if(!modifierFieldResolved){
            modifierFieldResolved = true;
            try{
                modifierField = KeyBind.Axis.class.getField("modifiers");
            }catch(Throwable ignored){
                modifierField = null;
            }
        }
        return modifierField;
    }
}