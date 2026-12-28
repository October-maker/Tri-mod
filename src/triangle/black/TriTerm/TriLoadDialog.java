package triangle.black.TriTerm;

import arc.scene.ui.TextButton;
import arc.util.Log;
import mindustry.Vars;
import mindustry.game.Saves;
import mindustry.ui.dialogs.LoadDialog;

/**
 * 存档列表增强：显示存档记录的 Tri 版本；不修改存档读取流程。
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