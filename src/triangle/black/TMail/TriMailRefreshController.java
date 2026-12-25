package triangle.black.TMail;

import arc.Core;
import arc.graphics.Color;
import arc.math.Interp;
import arc.scene.actions.Actions;
import arc.scene.event.Touchable;
import arc.scene.ui.Label;
import arc.scene.ui.layout.Table;
import arc.util.Time;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

/**
 * Tmail 主界面“获取最新资讯”的过渡与加载状态。
 *
 * <p>从 {@link TriMailDialog} 中抽出的刷新流程控制器，负责：
 * <ul>
 *   <li>手动刷新时让旧 content 向下移出并删除；</li>
 *   <li>在屏幕右 3/4 处显示“正在获取模组最新资讯”；</li>
 *   <li>获取完成/失败时删除加载提示并触发 content 重建；</li>
 *   <li>记录刷新期间到达的成功/失败回调，避免网络快于动画时丢失事件。</li>
 * </ul>
 */
final class TriMailRefreshController{

    private static TmailRefreshDotsOverlay loadingDots;
    private static Table statusTable;
    private static boolean transitionActive;
    private static boolean pendingUpdate;
    private static boolean pendingFailure;

    private TriMailRefreshController(){}

    static boolean hasLoading(){
        return loadingDots != null;
    }

    /** 清除加载提示引用（页面 clearChildren 后调用，元素本身已被父节点移除）。 */
    static void clearLoadingReference(){
        loadingDots = null;
    }

    /** 收件箱关闭：清掉残留的刷新过渡状态与提示引用，避免旧页面动画被取消后状态卡住。 */
    static void onInboxHidden(){
        transitionActive = false;
        pendingUpdate = false;
        pendingFailure = false;
        loadingDots = null;
        statusTable = null;
    }

    static void removeLoading(){
        if(loadingDots != null){
            loadingDots.remove();
            loadingDots = null;
        }
    }

    /** 清除成功/失败提示。 */
    private static void removeStatus(){
        if(statusTable != null){
            statusTable.remove();
            statusTable = null;
        }
    }

    /**
     * 刷新结束后显示结果文字：点阵继续显示在结果文字下方，结果停留 1 秒后移除点阵，
     * 并就地播放与战役页刷新一致的新列表 + line 入场动画。
     */
    private static void showRefreshResult(boolean success, boolean rebuildContent){
        removeStatus();

        BaseDialog inbox = TriMailDialog.inbox;
        if(inbox == null || !inbox.isShown()) return;

        Label result = new Label(
                TriMailDialog.bundle(success ? "tri.mail.refreshSuccess" : "tri.mail.refreshFailedShort"),
                new Label.LabelStyle(Styles.defaultt.font,
                        success ? Color.valueOf("FFD37F") : Color.valueOf("FF5A5A")));

        Table status = new Table();
        status.touchable = Touchable.disabled;
        status.add(result)
                .padLeft(Core.graphics.getWidth() * 0.5f)
                .center();
        inbox.addChild(status);
        status.setFillParent(true);
        statusTable = status;

        Time.runTask(30f, () -> {
            if(statusTable != status) return;

            // 点阵保留到新列表与 line 们开始入场前的最后一刻再移除。
            removeLoading();
            if(rebuildContent){
                TriMailDialog.rebuildListForRefresh();
            }
            status.actions(
                    Actions.alpha(0f, 0.3f, Interp.pow2In),
                    Actions.remove()
            );
            statusTable = null;
        });
    }

    /** 开启一次手动刷新过渡；自动刷新不触发该动画。 */
    static void onRefreshStarted(boolean forced){
        removeStatus();
        if(TriMailDialog.latestInfoButton != null){
            TriMailDialog.latestInfoButton.setDisabled(true);
        }

        if(!forced || TriMailDialog.storyScope || TriMailDialog.inbox == null
                || !TriMailDialog.inbox.isShown() || TriMailDialog.exitAnimating || transitionActive){
            return;
        }

        transitionActive = true;
        pendingUpdate = false;
        pendingFailure = false;

        Table content = TriMailDialog.lastContent;
        if(content == null){
            transitionActive = false;
            if(loadingDots == null){
                showLoadingTable(false);
            }
            return;
        }

        TriMailDialog.playContentExitAnimation(() -> {
            if(TriMailDialog.lastContent != content) return;

            showLoadingTable(false);
            transitionActive = false;
            finishPending();
        });
    }

    /** 在屏幕中央显示一行圆点作为加载提示；点列使用与 line 贴图相同的天球景深参数。 */
    static void showLoadingTable(boolean slideIn){
        removeLoading();
        removeStatus();
        BaseDialog inbox = TriMailDialog.inbox;
        if(inbox == null || !inbox.isShown()) return;

        TmailRefreshDotsOverlay dots = new TmailRefreshDotsOverlay();
        TriMailDialog.installRefreshDots(dots);
        loadingDots = dots;
    }

    /** 刷新结束（成功或失败）后恢复按钮。 */
    static void onRefreshFinished(){
        if(TriMailDialog.latestInfoButton != null){
            TriMailDialog.latestInfoButton.setDisabled(false);
        }
    }

    static void onRefreshFailed(){
        if(transitionActive){
            pendingFailure = true;
            return;
        }

        if(!TriMailDialog.storyScope && TriMailDialog.inbox != null
                && TriMailDialog.inbox.isShown()){
            showRefreshResult(false, TriMailDialog.activeDetail == null);
        }
    }

    static void onUpdated(){
        if(TriMailDialog.storyScope || TriMailDialog.inbox == null
                || !TriMailDialog.inbox.isShown() || TriMailDialog.exitAnimating){
            return;
        }

        if(transitionActive){
            pendingUpdate = true;
            return;
        }

        showRefreshResult(true, TriMailDialog.activeDetail == null);
    }

    private static void finishPending(){
        if(!pendingUpdate && !pendingFailure) return;

        boolean success = pendingUpdate;
        pendingUpdate = false;
        pendingFailure = false;

        if(TriMailDialog.inbox != null && TriMailDialog.inbox.isShown() && !TriMailDialog.storyScope){
            showRefreshResult(success, true);
        }
    }
}
