package triangle.black.TriTerm;

import arc.Core;
import arc.input.KeyCode;

import java.util.Locale;

/**
 * TriTerm 热键：三角设置页里的“修饰键 + 触发键”。
 *
 * <p>原生 KeyBind 只能表达单键，因此组合键放在模组设置里：
 * <ul>
 *   <li>{@link #MODIFIER_KEY}：修饰键，默认 {@code Ctrl+Alt}；</li>
 *   <li>{@link #REF_KEY}：{@code @} 抓取键，默认空，表示鼠标左键；</li>
 *   <li>{@link #OPEN_KEY}：终端开关备份键，默认 {@code F8}。</li>
 * </ul>
 * 实际热键是“修饰键 + 触发键”。修饰键为空时触发键单独生效。
 */
public final class TriTermHotkeys{

    public static final String MODIFIER_KEY = "tri.term.hotkeyModifier";
    public static final String REF_KEY = "tri.term.hotkeyRef";
    public static final String OPEN_KEY = "tri.term.hotkeyOpen";

    public static final String DEFAULT_MODIFIER = "Ctrl+Alt";
    public static final String DEFAULT_REF = "";
    public static final String DEFAULT_OPEN = "F8";

    private static final int CTRL = 1, ALT = 2, SHIFT = 4;

    private static String modifierRawCache, refRawCache, openRawCache;
    private static int modifierMask;
    private static KeyCode refKey = KeyCode.mouseLeft, openKey = KeyCode.f8;

    private TriTermHotkeys(){
    }

    public static String modifierRaw(){
        return Core.settings.getString(MODIFIER_KEY, DEFAULT_MODIFIER);
    }

    public static String refRaw(){
        return Core.settings.getString(REF_KEY, DEFAULT_REF);
    }

    public static String openRaw(){
        return Core.settings.getString(OPEN_KEY, DEFAULT_OPEN);
    }

    /** 当前修饰键是否全部按下。修饰键留空时恒为 true（触发键单独生效）。 */
    public static boolean modifierDown(){
        int mask = mask();
        if((mask & CTRL) != 0 && !(Core.input.keyDown(KeyCode.controlLeft) || Core.input.keyDown(KeyCode.controlRight))) return false;
        if((mask & ALT) != 0 && !(Core.input.keyDown(KeyCode.altLeft) || Core.input.keyDown(KeyCode.altRight))) return false;
        if((mask & SHIFT) != 0 && !(Core.input.keyDown(KeyCode.shiftLeft) || Core.input.keyDown(KeyCode.shiftRight))) return false;
        return true;
    }

    /** {@code @} 触发键；空值回退为鼠标左键。 */
    public static KeyCode refKey(){
        String raw = refRaw();
        if(!raw.equals(refRawCache)){
            refRawCache = raw;
            refKey = parseKey(raw, KeyCode.mouseLeft);
        }
        return refKey;
    }

    /** 终端开关备份键；非法值回退 F8。 */
    public static KeyCode openKey(){
        String raw = openRaw();
        if(!raw.equals(openRawCache)){
            openRawCache = raw;
            openKey = parseKey(raw, KeyCode.f8);
        }
        return openKey;
    }

    /** 备份开关键是否在本帧按下（含修饰键），文本框聚焦时不触发。 */
    public static boolean openTap(){
        KeyCode key = openKey();
        return key != KeyCode.mouseLeft && Core.scene != null && !Core.scene.hasKeyboard()
            && modifierDown() && Core.input.keyTap(key);
    }

    /** 键盘形式的 {@code @} 抓取键是否按下；鼠标左键交给点击拦截器处理。 */
    public static boolean refTap(){
        KeyCode key = refKey();
        return key != KeyCode.mouseLeft && Core.scene != null && !Core.scene.hasKeyboard()
            && modifierDown() && Core.input.keyTap(key);
    }

    private static int mask(){
        String raw = modifierRaw();
        if(!raw.equals(modifierRawCache)){
            modifierRawCache = raw;
            modifierMask = parseModifiers(raw);
        }
        return modifierMask;
    }

    private static int parseModifiers(String raw){
        if(raw == null || raw.trim().isEmpty()) return 0;
        int mask = 0;
        for(String token : raw.split("\\+")){
            String t = token.trim().toLowerCase(Locale.ROOT);
            if(t.equals("ctrl") || t.equals("control")) mask |= CTRL;
            else if(t.equals("alt")) mask |= ALT;
            else if(t.equals("shift")) mask |= SHIFT;
        }
        return mask;
    }

    private static KeyCode parseKey(String raw, KeyCode fallback){
        if(raw == null) return fallback;
        String s = raw.trim();
        if(s.isEmpty()) return fallback;
        String lower = s.toLowerCase(Locale.ROOT);
        if(lower.equals("mouse") || lower.equals("mouseleft")) return KeyCode.mouseLeft;
        if(lower.equals("mouseright")) return KeyCode.mouseRight;
        if(lower.equals("mousemiddle")) return KeyCode.mouseMiddle;
        if(lower.length() == 1){
            char c = lower.charAt(0);
            if(c >= 'a' && c <= 'z') return KeyCode.valueOf(String.valueOf(c));
            if(c >= '0' && c <= '9') return KeyCode.valueOf("num" + c);
        }
        try{
            return KeyCode.valueOf(lower);
        }catch(IllegalArgumentException ignored){
            return fallback;
        }
    }
}
