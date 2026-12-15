package triangle.black.TriTerm;

import arc.scene.ui.TextButton;
import arc.util.Log;
import mindustry.Vars;
import mindustry.game.Saves;
import mindustry.gen.Icon;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.ui.dialogs.LoadDialog;
import triangle.black.TriTerm.command.TriPkgCommands;

/**
 * 存档列表增强：显示存档记录的 Tri 版本；进入旧版本存档前弹确认并可重写 .msav。
 */
public class TriLoadDialog extends LoadDialog{

    public TriLoadDialog(){
        super();
    }

    @Override
    public void modifyButton(TextButton button, Saves.SaveSlot slot){
        super.modifyButton(button, slot);
        try{
            if(slot != null){
                button.setText(button.getText().toString() + "\n" + TriSaveInfo.label(slot));
            }
        }catch(Throwable t){
            Log.warn("[TriTerm] 存档版本标签失败: @", t.toString());
        }
    }

    @Override
    public void runLoadSave(Saves.SaveSlot slot){
        if(slot == null || slot.file == null){
            super.runLoadSave(slot);
            return;
        }
        if(!TriSaveInfo.outdated(slot)){
            super.runLoadSave(slot);
            return;
        }

        String saved = TriSaveInfo.savedVersion(slot);
        String detail = saved == null
            ? "该存档没有记录 Tri 模组版本（旧存档）。\n当前模组：Tri " + TriSaveInfo.currentVersion()
            : "存档内模组：Tri " + saved + "\n当前模组：Tri " + TriSaveInfo.currentVersion();

        BaseDialog dialog = new BaseDialog("是否更新存档模组版本");
        dialog.cont.add(detail).wrap().width(520f).pad(8f).row();
        dialog.cont.add("「是」会用当前 Tri 模组重写该存档的 .msav：先在旁边生成带时间戳的备份，\n"
                + "再隔离加载并写回。若方块/单位 id 发生位移，重写后的存档仍可能无法读取，\n"
                + "请先备份整个 saves 文件夹。「取消」返回列表，不进入存档。")
            .wrap().width(520f).pad(4f).color(arc.graphics.Color.lightGray).row();

        dialog.buttons.defaults().size(150f, 52f).pad(6f);
        dialog.buttons.button("是", Icon.ok, () -> {
            String error = TriPkgCommands.rewriteSlot(slot);
            if(error != null){
                dialog.hide();
                BaseDialog fail = new BaseDialog("重写失败");
                fail.cont.add(error).wrap().width(520f).pad(8f);
                fail.buttons.button("关闭", fail::hide);
                fail.show();
                return;
            }
            dialog.hide();
            TriLoadDialog.super.runLoadSave(slot);
        });
        dialog.buttons.button("取消", Icon.left, dialog::hide);
        dialog.show();
    }

    /** 客户端加载完成后替换原版存档列表（含暂停菜单缓存的实例）。 */
    public static void install(){
        try{
            TriLoadDialog dialog = new TriLoadDialog();
            Vars.ui.load = dialog;
            java.lang.reflect.Field field = mindustry.ui.dialogs.PausedDialog.class.getDeclaredField("load");
            field.setAccessible(true);
            if(Vars.ui.paused != null) field.set(Vars.ui.paused, dialog);
        }catch(Throwable t){
            Log.warn("[TriTerm] 安装存档列表增强失败: @", t.toString());
        }
    }
}