package triangle.black.TMail;

import arc.Core;
import arc.graphics.g2d.TextureRegion;
import triangle.black.TriDraw.TriDrawIcon;

/**
 * md 图片路径策略与加载入口。
 *
 * <p>只负责把 Markdown / 附件中的图片路径解析为候选文件与兜底来源，贴图读取、
 * 缓存和释放统一交给 {@link TriDrawIcon}：
 * <ol>
 *   <li>{@code @TriUI/xxx} → {@link TriDrawIcon#tex(String)}（复用模组 UI 独立纹理）</li>
 *   <li>其他相对路径 → {@code src/triangle/content/mails/images/}（源码）、{@code assets/mails/images/}
 *       或 jar 内 {@code mails/images/}</li>
 *   <li>回退 {@code Core.atlas.find(path)}</li>
 * </ol>
 */
public final class MailAssets{

    /** Markdown 图片在模组内的根目录，按优先级排列。 */
    private static final String[] MAIL_ROOTS = {
        "src/triangle/content/mails/images",
        "assets/mails/images",
        "mails/images"
    };

    private MailAssets(){}

    /** 取图片；找不到返回 null（调用方显示占位）。 */
    public static TextureRegion get(String path){
        if(path == null || path.isEmpty()) return null;
        String clean = path.trim();

        if(clean.startsWith("@TriUI/")){
            return TriDrawIcon.tex(clean.substring("@TriUI/".length()));
        }

        for(String candidate : extensionsFor(clean)){
            TextureRegion region = TriDrawIcon.modTexture("mail-image:" + candidate, MAIL_ROOTS, candidate);
            if(region != null) return region;
        }

        // 兜底：图集里已有的图标（如 ui/ 下的原版素材）
        String atlasName = clean.startsWith("@") ? clean.substring(1) : clean;
        if(Core.atlas.has(atlasName)) return Core.atlas.find(atlasName);
        return null;
    }

    /** 无扩展名时依次尝试 png / jpg / jpeg。 */
    private static String[] extensionsFor(String path){
        String lower = path.toLowerCase(java.util.Locale.ROOT);
        if(lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")){
            return new String[]{path};
        }
        return new String[]{path + ".png", path + ".jpg", path + ".jpeg"};
    }
}
