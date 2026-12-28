package triangle.black.TriTerm;

import arc.Core;
import arc.graphics.Color;
import arc.input.KeyCode;
import arc.scene.Element;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.ui.Label;
import arc.scene.ui.Label.LabelStyle;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextButton;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import mindustry.Vars;
import mindustry.ui.Fonts;
import mindustry.ui.Styles;
import triangle.black.TriDebugMode;

/**
 * Scene 顶层悬浮终端窗口：标题栏可拖动，右下角可缩放，位置与尺寸写入
 * {@code tri.term.x/y/w/h}。
 */
public class TriTermWindow{

    private static final float MIN_W = 460f, MIN_H = 280f;
    private static final Color FG = Color.valueOf("d8dee9");
    private static final Color PROMPT = Color.valueOf("a3be8c");
    private static final Color TITLE = Color.valueOf("88c0d0");

    public final TriTermSession session = new TriTermSession();
    private final TriTermOutput buffer = new TriTermOutput();

    private Table root;
    private Table titleBar;
    private Label titleLabel;
    private Label output;
    private Label prompt;
    private ScrollPane pane;
    private TextField input;
    private Element resizer;

    private boolean visible = false;
    private boolean scrollDirty = false;
    private float dragX, dragY;
    private float resizeX, resizeY, resizeW, resizeH;

    public TriTermWindow(){
        build();
    }

    public boolean visible(){
        return visible;
    }

    /** 供 /ui 识别的 TriTerm 自身窗口根节点。 */
    public Element rootElement(){
        return root;
    }

    /** 输入框是否持有键盘焦点（用于暂停全局快捷键）。 */
    public boolean inputFocused(){
        return Core.scene.getKeyboardFocus() == input;
    }

    private void build(){
        float w = Math.max(MIN_W, Core.settings.getFloat("tri.term.w", 620f));
        float h = Math.max(MIN_H, Core.settings.getFloat("tri.term.h", 360f));
        float x = Core.settings.getFloat("tri.term.x", (Core.graphics.getWidth() - w) / 2f);
        float y = Core.settings.getFloat("tri.term.y", (Core.graphics.getHeight() - h) / 2f);

        root = new Table();
        root.setBackground(Styles.black8);
        root.touchable = Touchable.enabled;
        root.margin(6f);
        root.top().left();
        root.setSize(w, h);
        root.setPosition(x, y);
        root.visible = false;

        // 标题栏（拖动区）
        titleBar = new Table();
        titleBar.setBackground(Styles.black6);
        titleLabel = new Label("TriTerm — tri", new LabelStyle(Fonts.monospace, TITLE));
        titleBar.add(titleLabel).left().growX().padLeft(4f);
        TextButton close = new TextButton("X", Styles.defaultt);
        close.clicked(this::hide);
        titleBar.add(close).size(24f).right().padRight(2f);
        root.add(titleBar).growX().height(28f).row();

        // 输出区
        output = new Label("", new LabelStyle(Fonts.monospace, FG));
        output.setWrap(false);
        pane = new ScrollPane(output, Styles.defaultPane);
        pane.setScrollingDisabled(false, false);
        pane.setFadeScrollBars(false);
        root.add(pane).grow().row();

        // 输入区
        Table inputRow = new Table();
        prompt = new Label("", new LabelStyle(Fonts.monospace, PROMPT));
        inputRow.add(prompt).left();
        input = new TextField("");
        input.setMaxLength(400);
        input.keyDown(KeyCode.enter, this::submitInput);
        input.keyDown(KeyCode.up, this::historyUp);
        inputRow.add(input).growX().height(30f).padLeft(2f);
        root.add(inputRow).growX().height(32f);

        // 拖动标题栏
        titleBar.addListener(new InputListener(){
            @Override
            public boolean touchDown(InputEvent event, float px, float py, int pointer, KeyCode button){
                dragX = event.stageX - root.x;
                dragY = event.stageY - root.y;
                return true;
            }

            @Override
            public void touchDragged(InputEvent event, float px, float py, int pointer){
                float nx = event.stageX - dragX;
                float ny = event.stageY - dragY;
                root.setPosition(nx, ny);
                syncResizer();
            }

            @Override
            public void touchUp(InputEvent event, float px, float py, int pointer, KeyCode button){
                saveBounds();
            }
        });

        // 右下角缩放
        resizer = new Element();
        resizer.touchable = Touchable.enabled;
        resizer.setBounds(x + w - 14f, y + 2f, 12f, 12f);
        resizer.addListener(new InputListener(){
            @Override
            public boolean touchDown(InputEvent event, float px, float py, int pointer, KeyCode button){
                resizeX = event.stageX;
                resizeY = event.stageY;
                resizeW = root.getWidth();
                resizeH = root.getHeight();
                return true;
            }

            @Override
            public void touchDragged(InputEvent event, float px, float py, int pointer){
                float nw = Math.max(MIN_W, resizeW + (event.stageX - resizeX));
                float nh = Math.max(MIN_H, resizeH - (event.stageY - resizeY));
                root.setSize(nw, nh);
                syncResizer();
            }

            @Override
            public void touchUp(InputEvent event, float px, float py, int pointer, KeyCode button){
                saveBounds();
            }
        });
        resizer.visible = false;

        Core.scene.root.addChild(root);
        Core.scene.root.addChild(resizer);

        appendRaw("Input \"help\" to view commands. \n Ctrl + Alt + LeftButton to use @\n\n");
        loginAs(defaultLoginName());
    }

    /** 默认登录名：调试模式为 root 账号 TriSelf；否则为规范化后的普通玩家账号，未设置或与保留账号重名时为 someone。 */
    public static String defaultLoginName(){
        if(TriDebugMode.enabled()) return TriTermSession.ROOT_USER;

        String name = Core.settings.getString("name", "").trim();
        if(Vars.player != null){
            String plain = Vars.player.plainName();
            if(plain != null && !plain.trim().isEmpty()) name = plain.trim();
        }
        return TriTermSession.normalizeUserName(name);
    }

    /** 以指定身份自动登录；root 仅由调试模式显式进入，不通过用户名匹配。不写任何登录日志。 */
    private void loginAs(String name){
        if(TriDebugMode.enabled()){
            session.loginRoot();
        }else{
            session.setUser(name);
        }
        TriTermFs.ensureHome(session.user);
        appendRaw("Welcome to Tri Linux\n");
        appendRaw(session.user + " is logged in\n\n");
        updateTitle();
        updatePrompt();
    }

    private void updateTitle(){
        if(titleLabel != null){
            titleLabel.setText("TriTerm — " + session.user + "@tri");
        }
    }

    private void saveBounds(){
        TriTerm.saveBounds(root.x, root.y, root.getWidth(), root.getHeight());
    }

    private void syncResizer(){
        resizer.setBounds(root.x + root.getWidth() - 14f, root.y + 2f, 12f, 12f);
    }

    public void show(){
        if(!visible){
            visible = true;
            root.visible = true;
            resizer.visible = true;
            syncResizer();
            String expected = defaultLoginName();
            if(!expected.equals(session.user) || TriDebugMode.enabled() != session.isRoot()){
                loginAs(expected);
            }else{
                updatePrompt();
            }
            input.setText("");
            Core.scene.setKeyboardFocus(input);
        }
    }

    public void hide(){
        if(visible){
            visible = false;
            root.visible = false;
            resizer.visible = false;
            session.clearConfirm();
            saveBounds();
            Core.scene.setKeyboardFocus(null);
        }
    }

    public void toggle(){
        if(visible) hide();
        else show();
    }

    public void update(){
        if(TriTerm.consumeClear()){
            buffer.clear();
            output.setText("");
        }
        if(TriTerm.consumeClose()){
            hide();
            return;
        }
        if(!visible) return;

        // 调试模式开关或玩家身份变化时立即同步登录身份，避免旧 root 会话继续保留权限。
        String expected = defaultLoginName();
        if(!expected.equals(session.user) || TriDebugMode.enabled() != session.isRoot()){
            loginAs(expected);
        }

        // Esc 关闭
        if(Core.input.keyTap(KeyCode.escape) && Core.scene.getKeyboardFocus() == input){
            hide();
        }

        if(scrollDirty){
            scrollDirty = false;
            pane.layout();
            pane.setScrollPercentY(1f);
        }
    }

    public void appendSystem(String text){
        if(text != null) appendRaw(text);
    }

    private void appendRaw(String text){
        buffer.append(text);
        output.setText(buffer.text().replace("[", "[["));
        scrollDirty = true;
    }

    private void updatePrompt(){
        prompt.setText(session.prompt());
    }

    private void submitInput(){
        String line = input.getText();
        input.setText("");

        appendRaw(session.prompt() + line + "\n");
        session.addHistory(line);

        TriTermDispatch.Result result = TriTermDispatch.exec(session, line);
        if(result.output != null && !result.output.isEmpty()){
            appendRaw(result.output);
        }
        updatePrompt();
    }

    private void historyUp(){
        if(session.history.size == 0) return;
        input.setText(session.history.peek());
        input.setCursorPosition(input.getText().length());
    }
}
