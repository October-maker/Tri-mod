package triangle.black;

import triangle.black.TriDraw.TriDrawIcon;
import triangle.black.TriTerm.TriTermHotkeys;

import arc.*;
import arc.scene.style.TextureRegionDrawable;
import arc.scene.ui.layout.Table;
import arc.util.Align;
import arc.util.Log;
import mindustry.*;
import mindustry.core.GameState;
import mindustry.game.EventType.*;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.ui.dialogs.SettingsMenuDialog.SettingsTable;
import mindustry.ui.dialogs.SettingsMenuDialog.SettingsTable.Setting;

/**
 * 三角模组的设置逻辑集中入口：仅在游戏设置界面新增“三角”分类页
 * （含“启动时显示欢迎界面”开关，与 TriWelcome 共用 STARTUP_DIALOG_KEY，状态保持同步）。
 * 启动欢迎弹窗（入场动画 + 欢迎内容）由 TriWelcome 负责，与此处解耦。
 */
public class TriSetting{

    /** Tmail 动画速度挡位（1~5，默认3）。 */
    public static final String TMAIL_SPEED_KEY = "tri.tmail.animSpeed";
    /** 游戏中打开 Tmail 时是否暂停游戏（默认开启）。 */
    public static final String TMAIL_PAUSE_KEY = "tri.tmail.pauseGame";
    /** 堆叠工厂配置面板布局：0=跟随各工厂设置，1=全部竖直，2=全部横向。 */
    public static final String STACK_LAYOUT_KEY = "tri.stackLayout";

    /** 当前堆叠工厂配置面板布局模式。 */
    public static int stackLayout(){
        return Math.max(0, Math.min(2, Core.settings.getInt(STACK_LAYOUT_KEY, 0)));
    }

    /** 是否已向设置界面添加“三角”设置页（防止 ClientLoadEvent 重复触发导致重复添加）。 */
    private static boolean settingsAdded = false;
    /** 本次 Tmail 是否由模组主动暂停了游戏（关闭时只恢复自己暂停的状态）。 */
    private static boolean tmailPausedByUs = false;

    private TriSetting(){}

    /** 游戏中打开 Tmail 是否暂停游戏（默认开启）。 */
    public static boolean tmailPauseGame(){
        return Core.settings.getBool(TMAIL_PAUSE_KEY, true);
    }

    /** 打开 Tmail 前调用：仅在游戏内、设置开启且当前未暂停时暂停。 */
    public static void pauseGameForTmail(){
        if(!Vars.state.isPlaying() || !tmailPauseGame()) return;

        Vars.state.set(GameState.State.paused);
        tmailPausedByUs = true;
    }

    /** 关闭 Tmail 后调用：只恢复由 Tmail 触发的暂停。 */
    public static void resumeGameAfterTmail(){
        if(!tmailPausedByUs) return;

        tmailPausedByUs = false;
        if(Vars.state.isPaused()){
            Vars.state.set(GameState.State.playing);
        }
    }

    /** 1~5 挡位对应的动画倍率。 */
    public static float tmailAnimMultiplierForStep(int step){
        switch(Math.max(1, Math.min(5, step))){
            case 1: return 0.5f;
            case 2: return 0.75f;
            case 4: return 1.25f;
            case 5: return 1.5f;
            default: return 1f;
        }
    }

    /** 当前 Tmail 动画倍率。 */
    public static float tmailAnimMultiplier(){
        return tmailAnimMultiplierForStep(Core.settings.getInt(TMAIL_SPEED_KEY, 3));
    }

    /** 调试模式修改后的重启提示。 */
    private static void showDebugRestartDialog(){
        BaseDialog dialog = new BaseDialog(Core.bundle.get("tri.debugMode.restart.title"));

        Table panel = new Table();
        panel.add(Core.bundle.get("tri.debugMode.restart"))
            .wrap().width(460f).pad(16f).center().get().setAlignment(Align.center);
        panel.row();

        panel.button(Core.bundle.get("tri.debugMode.restartNow"), Icon.ok, () -> {
            Log.info("Exiting to apply debug mode.");
            Core.app.exit();
        }).size(170f, 54f).pad(0f).row();

        panel.button("@cancel", dialog::hide).size(170f, 54f).pad(0f);

        dialog.cont.add(panel);
        dialog.show();
    }

    /**
     * 注册“三角”设置页。
     * 在 {@code triangle} 主类构造中调用一次即可。
     */
    public static void init(){
        // 在游戏设置界面新增“三角”设置页，含“启动时显示欢迎界面”开关，可随时重新打开弹窗
        Events.on(ClientLoadEvent.class, e -> {
            if(settingsAdded) return;
            settingsAdded = true;
            // 设置→三角 分类：图标置于分类标题前（与原版“游戏”等分类前的齿轮图标排版一致）
            Vars.ui.settings.addCategory(Core.bundle.get("triSettings"),
                new TextureRegionDrawable(TriDrawIcon.tex("TriSetting")), t -> {
                // checkPref 的第一参既是“设置存储键”又是“bundle 显示文案键”。
                // STARTUP_DIALOG_KEY(=tri.startupDialogToggle) 即 bundle 键，故显示文本自动本地化；
                // 且与弹窗内勾选框读写同一个键，状态保持同步（键为跨语言稳定的标识符）。
                t.checkPref(TriWelcome.STARTUP_DIALOG_KEY, true);
                // Tmail 动画速度：5 挡滑条，默认第 3 挡（1.0x）
                t.sliderPref(TMAIL_SPEED_KEY, 3, 1, 5, 1,
                    value -> String.format(java.util.Locale.ROOT, "%.2f×",
                        tmailAnimMultiplierForStep(value)));
                t.checkPref(TMAIL_PAUSE_KEY, true);

                // 调试模式：只在启动时读取；修改后必须重启，避免运行中内容注册表变化
                t.checkPref(TriDebugMode.KEY, false, value -> showDebugRestartDialog());

                // TriTerm 热键：原生 KeyBind 只能表达单键，组合键放在模组设置里。
                // 修饰键默认 Ctrl+Alt；@ 触发键留空=鼠标左键；终端备份开关键默认 F8。
                t.textPref(TriTermHotkeys.MODIFIER_KEY, TriTermHotkeys.DEFAULT_MODIFIER);
                t.textPref(TriTermHotkeys.REF_KEY, TriTermHotkeys.DEFAULT_REF);
                t.textPref(TriTermHotkeys.OPEN_KEY, TriTermHotkeys.DEFAULT_OPEN);

                // 堆叠工厂配置面板布局：默认 / 全部竖直 / 全部横向
                t.pref(new Setting(STACK_LAYOUT_KEY){
                    @Override
                    public void add(SettingsTable table){
                        table.add(Core.bundle.get("tri.stackLayout.name")).left().padTop(8f).row();
                        table.table(row -> {
                            String[] labels = {
                                Core.bundle.get("tri.stackLayout.default"),
                                Core.bundle.get("tri.stackLayout.vertical"),
                                Core.bundle.get("tri.stackLayout.horizontal")
                            };
                            for(int i = 0; i < labels.length; i++){
                                int value = i;
                                row.button(labels[i], Styles.flatToggleMenut,
                                    () -> Core.settings.put(STACK_LAYOUT_KEY, value))
                                    .size(180f, 40f).pad(2f)
                                    .update(button -> button.setChecked(stackLayout() == value));
                            }
                        }).left().row();
                    }
                });
            });
        });
    }
}
