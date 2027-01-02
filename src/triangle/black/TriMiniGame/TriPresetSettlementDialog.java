package triangle.black.TriMiniGame;

import arc.Core;
import arc.Events;
import arc.input.KeyCode;
import arc.math.Interp;
import arc.math.Mathf;
import arc.scene.Element;
import arc.scene.actions.Actions;
import arc.scene.event.ClickListener;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.ui.Label;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextButton;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Time;
import mindustry.Vars;
import mindustry.game.EventType.ResetEvent;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import triangle.black.TriMiniGame.TriPresetMode.AuditItem;
import triangle.black.TriMiniGame.TriPresetMode.Entry;
import triangle.black.TriMiniGame.TriPresetMode.SettlementData;

/**
 * 特殊模式结算界面：替代原版 {@code GameOverDialog}。
 *
 * <p>展示顺序按用户要求：先显示异常项表格（只列命中的软性反作弊项，未命中项不创建行；
 * 无命中时只显示“未发现异常项”），随后出现“任务完成 / 任务失败”大字，再展开原版统计项、
 * 本模组的击毁敌方建筑计数与开局词条快照，最后给出返回主菜单按钮。
 *
 * <p>整个过程只做展示与动画，不修改胜负、不阻止结算，也不写入任何外部状态。
 */
public class TriPresetSettlementDialog extends BaseDialog{

    private static TriPresetSettlementDialog instance;

    private static final float AUDIT_FADE = 0.25f;
    private static final float AUDIT_ROW_STAGGER = 0.12f;
    private static final float AUDIT_HOLD = 0.75f;
    private static final float TITLE_DUR = 0.42f;
    private static final float BODY_DUR = 0.35f;
    private static final float MENU_DUR = 0.28f;

    private SettlementData data;
    private boolean hudShown;
    private boolean finished;
    private int generation;

    private final Seq<Element> animated = new Seq<>();
    private final Seq<StatRow> statRows = new Seq<>();

    private Table auditPanel, titleWrap, bodyPanel, menuWrap;
    private Label skipHint;

    public static void open(SettlementData data){
        if(instance == null) instance = new TriPresetSettlementDialog();
        if(instance.isShown()) instance.hide();
        instance.data = data;
        instance.show();
    }

    /** 仅当结算界面存在且可见时隐藏；离开对局时调用，避免残留。 */
    public static void closeIfOpen(){
        if(instance != null && instance.isShown()) instance.hide();
    }

    private TriPresetSettlementDialog(){
        super(Core.bundle.get("tri.preset.settle.audit.title", "结算记录"));
        setFillParent(true);
        setBackground(Styles.black8);
        titleTable.remove();
        buttons.clear();

        shown(() -> {
            generation++;
            hudShown = Vars.ui != null && Vars.ui.hudfrag != null && Vars.ui.hudfrag.shown;
            if(Vars.ui != null && Vars.ui.hudfrag != null) Vars.ui.hudfrag.shown = false;
            build(generation);
        });

        hidden(() -> {
            generation++;
            if(Vars.ui != null && Vars.ui.hudfrag != null) Vars.ui.hudfrag.shown = hudShown;
        });

        Events.on(ResetEvent.class, e -> hide());

        // 点击空白/任意非按钮区域跳过动画；动画结束或已有按钮可点时不拦截。
        addListener(new InputListener(){
            @Override
            public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button){
                if(isShown() && !finished){
                    skipAnimation();
                    return true;
                }
                return false;
            }
        });
        keyDown(KeyCode.space, () -> {
            if(isShown() && !finished) skipAnimation();
        });
        keyDown(KeyCode.enter, () -> {
            if(isShown() && !finished) skipAnimation();
        });
    }

    /** 每次显示时重建全部内容与动画，不复用旧元素。 */
    private void build(int gen){
        if(data == null) return;
        finished = false;
        animated.clear();
        statRows.clear();
        auditPanel = null;
        titleWrap = null;
        bodyPanel = null;
        menuWrap = null;
        skipHint = null;

        float sw = Core.graphics.getWidth();
        float bodyW = Math.min(sw * 0.78f, 840f);

        cont.clear();
        cont.margin(10f);
        cont.center();

        Table stage = new Table();
        stage.center();

        // ---------------- 阶段 A：异常项表格（只显示命中项） ----------------
        auditPanel = buildAuditPanel();
        stage.add(auditPanel).width(bodyW).padBottom(4f).row();

        // ---------------- 阶段 B：任务完成 / 任务失败 ----------------
        titleWrap = buildTitle();
        stage.add(titleWrap).width(bodyW).height(70f).padTop(2f).padBottom(2f).row();

        // ---------------- 阶段 C：原版统计 + 本局词条 ----------------
        bodyPanel = buildBody(bodyW);
        stage.add(bodyPanel).width(bodyW).row();

        // ---------------- 阶段 D：返回主菜单 ----------------
        menuWrap = buildMenu();
        stage.add(menuWrap).padTop(8f).row();

        cont.add(stage).center().row();

        skipHint = new Label(Core.bundle.get("tri.preset.settle.skip", "点击跳过动画"), Styles.defaultLabel);
        skipHint.setAlignment(Align.center);
        skipHint.setColor(1f, 1f, 1f, 0.55f);
        cont.add(skipHint).padTop(6f);

        // ---------------- 时间线 ----------------
        Seq<AuditItem> flagged = flaggedAudit();
        float auditEnd = 0.15f + Math.max(1, flagged.size) * AUDIT_ROW_STAGGER + AUDIT_FADE;
        float titleDelay = auditEnd + AUDIT_HOLD;
        float bodyDelay = titleDelay + TITLE_DUR * 0.65f;
        float menuDelay = bodyDelay + BODY_DUR + 0.25f;

        // 表格整体先淡入；表格在停驻后略微上移并保留为低对比度记录。
        fadeIn(auditPanel, 0.05f, AUDIT_FADE);
        auditPanel.addAction(Actions.sequence(
                Actions.delay(titleDelay - 0.22f),
                Actions.parallel(
                        Actions.translateBy(0f, 8f, 0.28f, Interp.pow2Out),
                        Actions.alpha(0.86f, 0.28f, Interp.fade)
                )
        ));

        // 标题在表格出现后弹出。
        titleWrap.setColor(1f, 1f, 1f, 0f);
        titleWrap.setScale(0.74f, 0.74f);
        titleWrap.setTranslation(0f, -16f);
        titleWrap.addAction(Actions.sequence(
                Actions.delay(titleDelay),
                Actions.parallel(
                        Actions.alpha(1f, TITLE_DUR, Interp.pow2Out),
                        Actions.scaleTo(1f, 1f, TITLE_DUR, Interp.pow2Out),
                        Actions.translateBy(0f, 16f, TITLE_DUR, Interp.pow2Out)
                )
        ));
        animated.add(titleWrap);

        // 统计与词条区在标题后展开。
        bodyPanel.setColor(1f, 1f, 1f, 0f);
        bodyPanel.setTranslation(0f, -14f);
        bodyPanel.addAction(Actions.sequence(
                Actions.delay(bodyDelay),
                Actions.parallel(
                        Actions.alpha(1f, BODY_DUR, Interp.pow2Out),
                        Actions.translateBy(0f, 14f, BODY_DUR, Interp.pow2Out)
                )
        ));
        animated.add(bodyPanel);

        // 按钮最后出现。
        menuWrap.setColor(1f, 1f, 1f, 0f);
        menuWrap.touchable = Touchable.disabled;
        menuWrap.addAction(Actions.sequence(
                Actions.delay(menuDelay),
                Actions.run(() -> {
                    if(gen != generation) return;
                    menuWrap.touchable = Touchable.enabled;
                }),
                Actions.alpha(1f, MENU_DUR, Interp.fade)
        ));
        animated.add(menuWrap);

        // 统计行的数字滚动：每行在自身延迟后开始，与整体展开同步。
        for(int i = 0; i < statRows.size; i++){
            statRows.get(i).start(bodyDelay + 0.12f + i * 0.07f);
        }

        // 动画自然结束后隐藏跳过提示。
        skipHint.addAction(Actions.sequence(
                Actions.delay(menuDelay + MENU_DUR),
                Actions.run(() -> {
                    if(gen != generation) return;
                    skipHint.visible = false;
                })
        ));
    }

    private Table buildAuditPanel(){
        Table panel = new Table(Styles.black6);
        panel.margin(10f);
        panel.left().top();

        Label caption = new Label(Core.bundle.get("tri.preset.settle.audit.title", "异常记录"), Styles.outlineLabel);
        caption.setColor(1f, 1f, 1f, 0.9f);
        panel.add(caption).left().padBottom(4f).row();

        Seq<AuditItem> flagged = flaggedAudit();
        if(flagged.isEmpty()){
            Table row = new Table();
            Label clean = new Label(Core.bundle.get("tri.preset.settle.audit.clean", "未发现异常项"), Styles.defaultLabel);
            clean.setColor(Pal.health);
            row.add(clean).left().pad(6f);
            row.setColor(1f, 1f, 1f, 0f);
            row.setTranslation(-14f, 0f);
            row.addAction(Actions.sequence(
                    Actions.delay(0.22f),
                    Actions.parallel(
                            Actions.alpha(1f, AUDIT_FADE, Interp.fade),
                            Actions.translateBy(14f, 0f, AUDIT_FADE, Interp.pow2Out)
                    )
            ));
            panel.add(row).growX().row();
            animated.add(row);
        }else{
            for(int i = 0; i < flagged.size; i++){
                AuditItem item = flagged.get(i);
                Table row = new Table(Styles.black3);
                row.margin(5f);

                Label dot = new Label("●", Styles.outlineLabel);
                dot.setColor(Pal.remove);
                Label name = new Label(item.title(), Styles.outlineLabel);
                name.setColor(Pal.remove);
                Label state = new Label(Core.bundle.get("tri.preset.settle.audit.flagged", "已记录"), Styles.defaultLabel);
                state.setColor(Pal.lightOrange);

                row.add(dot).left().padRight(6f);
                row.add(name).left().growX();
                row.add(state).right().padLeft(12f).row();

                Label detail = new Label(item.detail, Styles.defaultLabel);
                detail.setWrap(true);
                detail.setAlignment(Align.left);
                detail.setColor(1f, 1f, 1f, 0.82f);
                row.add(detail).colspan(3).left().growX().padLeft(20f).padTop(2f).row();

                row.setColor(1f, 1f, 1f, 0f);
                row.setTranslation(-16f, 0f);
                float delay = 0.22f + i * AUDIT_ROW_STAGGER;
                row.addAction(Actions.sequence(
                        Actions.delay(delay),
                        Actions.parallel(
                                Actions.alpha(1f, AUDIT_FADE, Interp.fade),
                                Actions.translateBy(16f, 0f, AUDIT_FADE, Interp.pow2Out)
                        )
                ));
                panel.add(row).growX().padBottom(4f).row();
                animated.add(row);
            }
        }
        return panel;
    }

    private Seq<AuditItem> flaggedAudit(){
        Seq<AuditItem> out = new Seq<>();
        if(data == null || data.audit == null) return out;
        for(AuditItem item : data.audit){
            if(item.flagged) out.add(item);
        }
        return out;
    }

    private Table buildTitle(){
        Table wrap = new Table();
        wrap.setTransform(true);
        wrap.setClip(false);
        Label title = new Label(Core.bundle.get(data.win ? "tri.preset.settle.title.win" : "tri.preset.settle.title.lose",
                data.win ? "任务完成" : "任务失败"), Styles.outlineLabel);
        title.setFontScale(2.2f);
        title.setAlignment(Align.center);
        title.setColor(data.win ? Pal.accent : Pal.remove);
        wrap.add(title).center();
        return wrap;
    }

    private Table buildBody(float bodyW){
        Table panel = new Table(Styles.black6);
        panel.margin(10f);
        panel.left().top();

        Label statsTitle = new Label(Core.bundle.get("tri.preset.settle.stats", "本局数据"), Styles.outlineLabel);
        statsTitle.setColor(Pal.accent);
        panel.add(statsTitle).left().padBottom(4f).row();

        Table grid = new Table();
        float cellW = (bodyW - 56f) / 2f;
        Seq<StatDef> defs = new Seq<>();
        defs.add(new StatDef(Core.bundle.get("stats.wave", "波次"), data.wavesLasted));
        defs.add(new StatDef(Core.bundle.get("stats.unitsCreated", "单位制造"), data.unitsCreated));
        defs.add(new StatDef(Core.bundle.get("stats.enemiesDestroyed", "击毁敌人"), data.enemiesDestroyed));
        defs.add(new StatDef(Core.bundle.get("stats.built", "建造"), data.buildingsBuilt));
        defs.add(new StatDef(Core.bundle.get("stats.destroyed", "摧毁"), data.buildingsDestroyed));
        defs.add(new StatDef(Core.bundle.get("stats.deconstructed", "拆除"), data.buildingsDeconstructed));
        defs.add(new StatDef(Core.bundle.get("tri.preset.settle.stats.enemyBuildingsDestroyed", "击毁敌方建筑"), data.enemyBuildingsDestroyed));

        int col = 0;
        for(StatDef def : defs){
            StatRow row = new StatRow(def.label, def.value);
            statRows.add(row);
            grid.add(row).width(cellW).height(32f).pad(2f);
            if(++col % 2 == 0) grid.row();
        }
        if(data.playtime != null){
            if(col % 2 != 0) grid.row();
            StatRow row = new StatRow(Core.bundle.get("stats.playtime", "游玩时间"), data.playtime);
            statRows.add(row);
            grid.add(row).width(cellW).height(32f).pad(2f);
        }
        panel.add(grid).growX().row();

        Label termsTitle = new Label(Core.bundle.get("tri.preset.settle.terms", "已选词条"), Styles.outlineLabel);
        termsTitle.setColor(Pal.accent);
        panel.add(termsTitle).left().padTop(6f).padBottom(2f).row();

        Table termsContent = new Table();
        termsContent.top().left().margin(4f);
        if(data.entries == null || data.entries.isEmpty()){
            Label none = new Label(Core.bundle.get("tri.preset.settle.terms.none", "未选择词条"), Styles.defaultLabel);
            none.setColor(1f, 1f, 1f, 0.65f);
            termsContent.add(none).left().pad(8f);
        }else{
            for(Entry entry : data.entries){
                Table card = new Table(Styles.black3);
                card.margin(8f);
                Label name = new Label(entry.name, Styles.defaultLabel);
                name.setColor(Pal.accent);
                Label value = new Label("+" + entry.value, Styles.defaultLabel);
                value.setColor(Pal.accent);
                card.add(name).left().growX();
                card.add(value).right().padLeft(10f).row();
                Label detail = new Label(entry.detail, Styles.defaultLabel);
                detail.setWrap(true);
                detail.setAlignment(Align.left);
                detail.setColor(1f, 1f, 1f, 0.78f);
                card.add(detail).colspan(2).left().growX().padTop(2f).row();
                termsContent.add(card).growX().padBottom(4f).row();
            }
        }

        ScrollPane pane = new ScrollPane(termsContent, Styles.noBarPane);
        pane.setScrollingDisabled(true, false);
        pane.setFadeScrollBars(false);
        panel.add(pane).growX().height(84f).row();
        return panel;
    }

    private Table buildMenu(){
        Table wrap = new Table();
        TextButton button = new TextButton(Core.bundle.get("tri.preset.settle.menu", "返回主菜单"), Styles.defaultt);
        button.addListener(new ClickListener(){
            @Override
            public void clicked(InputEvent event, float x, float y){
                hide();
                if(Vars.logic != null) Vars.logic.reset();
            }
        });
        wrap.add(button).size(200f, 44f);
        return wrap;
    }

    private void fadeIn(Element element, float delay, float duration){
        element.setColor(1f, 1f, 1f, 0f);
        element.addAction(Actions.sequence(Actions.delay(delay), Actions.alpha(1f, duration, Interp.fade)));
        animated.add(element);
    }

    /** 跳过当前动画并直接落到最终可见状态；不关闭界面本身。 */
    private void skipAnimation(){
        if(finished) return;
        generation++;
        finished = true;

        cont.clearActions();
        cont.color.a = 1f;
        if(skipHint != null){
            skipHint.clearActions();
            skipHint.visible = false;
        }
        for(Element element : animated){
            element.clearActions();
            element.color.a = 1f;
            element.setTranslation(0f, 0f);
            element.setScale(1f, 1f);
        }
        for(StatRow row : statRows) row.finish();
        if(menuWrap != null){
            menuWrap.touchable = Touchable.enabled;
            menuWrap.color.a = 1f;
        }
        if(auditPanel != null){
            auditPanel.clearActions();
            auditPanel.color.a = 1f;
            auditPanel.setTranslation(0f, 0f);
            auditPanel.setScale(1f, 1f);
        }
    }

    private static final class StatDef{
        final String label;
        final int value;
        StatDef(String label, int value){
            this.label = label;
            this.value = value;
        }
    }

    /** 与原版 GameOverDialog.StatLabel 同风格的统计行：从左侧展开，随后数字滚动到目标值。 */
    private static final class StatRow extends Table{
        final Label valueLabel;
        final int value;
        final boolean numeric;
        float progress;
        boolean started, animate;

        StatRow(String label, int value){
            numeric = true;
            this.value = value;
            setTransform(true);
            setClip(true);
            setBackground(Tex.whiteui);
            setColor(Pal.accent);
            margin(2f);

            Label name = new Label(label, Styles.outlineLabel);
            name.setAlignment(Align.left);
            valueLabel = new Label("0", Styles.outlineLabel);
            valueLabel.setAlignment(Align.right);
            add(name).left().growX().uniformX().padLeft(10f);
            add(valueLabel).right().growX().uniformX().padRight(10f);

            valueLabel.update(() -> {
                if(!started || !animate) return;
                progress = Math.min(1f, progress + Time.delta / 60f);
                valueLabel.setText(String.valueOf((int)Mathf.lerp(0, value, value < 10 ? progress : Interp.slowFast.apply(progress))));
                if(progress >= 1f) animate = false;
            });
        }

        StatRow(String label, String text){
            numeric = false;
            value = 0;
            setTransform(true);
            setClip(true);
            setBackground(Tex.whiteui);
            setColor(Pal.accent);
            margin(2f);

            Label name = new Label(label, Styles.outlineLabel);
            name.setAlignment(Align.left);
            valueLabel = new Label(text, Styles.outlineLabel);
            valueLabel.setAlignment(Align.right);
            add(name).left().growX().uniformX().padLeft(10f);
            add(valueLabel).right().growX().uniformX().padRight(10f);
        }

        void start(float delay){
            setScale(0f, 1f);
            if(numeric){
                progress = 0f;
                valueLabel.setText("0");
                animate = true;
            }else{
                animate = false;
            }
            started = false;
            addAction(Actions.sequence(
                    Actions.delay(delay),
                    Actions.parallel(
                            Actions.scaleTo(1f, 1f, 0.25f, Interp.pow3Out),
                            Actions.color(Pal.darkestGray, 0.25f, Interp.pow3Out)
                    ),
                    Actions.run(() -> {
                        if(numeric) started = true;
                    })
            ));
        }

        void finish(){
            clearActions();
            setScale(1f, 1f);
            setColor(Pal.darkestGray);
            started = false;
            animate = false;
            if(numeric) valueLabel.setText(String.valueOf(value));
        }
    }
}
