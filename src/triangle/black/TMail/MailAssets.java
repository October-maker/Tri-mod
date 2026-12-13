package triangle.black.TMail;

import arc.Core;
import arc.files.Fi;
import arc.graphics.Pixmap;
import arc.graphics.Texture;
import arc.graphics.g2d.TextureRegion;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import mindustry.Vars;
import mindustry.mod.Mods.LoadedMod;
import triangle.black.TriDraw.TriDrawIcon;
import triangle.triangle;

/**
 * md 图片加载器。
 *
 * <p>路径解析顺序：
 * <ol>
 *   <li>{@code @TriUI/xxx} → {@link TriDrawIcon#tex(String)}（复用模组 UI 独立纹理）</li>
 *   <li>其他相对路径 → {@code src/triangle/content/mails/images/}（源码）、{@code assets/mails/images/}
 *       或 jar 内 {@code mails/images/}</li>
 *   <li>回退 {@code Core.atlas.find(path)}</li>
 * </ol>
 *
 * <p>从文件读出的纹理由本类持有，模组卸载时 {@link #dispose()} 统一释放。
 */
public final class MailAssets{

    private static final ObjectMap<String, TextureRegion> cache = new ObjectMap<>();
    private static final ObjectSet<String> missing = new ObjectSet<>();
    private static final Seq<Texture> owned = new Seq<>();

    private MailAssets(){}

    /** 取图片；找不到返回 null（调用方显示占位）。 */
    public static TextureRegion get(String path){
        if(path == null || path.isEmpty()) return null;
        TextureRegion cached = cache.get(path);
        if(cached != null) return cached;
        if(missing.contains(path)) return null;

        TextureRegion region = load(path);
        if(region == null){
            missing.add(path);
            return null;
        }
        cache.put(path, region);
        return region;
    }

    /** 释放本类创建的独立纹理。 */
    public static void dispose(){
        for(Texture texture : owned){
            if(texture != null) texture.dispose();
        }
        owned.clear();
        cache.clear();
        missing.clear();
    }

    private static TextureRegion load(String path){
        String clean = path.trim();

        if(clean.startsWith("@TriUI/")){
            return TriDrawIcon.tex(clean.substring("@TriUI/".length()));
        }

        for(String candidate : extensionsFor(clean)){
            Fi file = findFile(candidate);
            if(file != null){
                TextureRegion region = texture(file);
                if(region != null) return region;
            }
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

    /** 在 src/triangle/content/mails/images、assets/mails/images 与 jar 内 mails/images 中查找文件。 */
    private static Fi findFile(String path){
        LoadedMod mod = Vars.mods.getMod(triangle.class);
        if(mod == null) return null;

        for(Fi base : new Fi[]{mod.root, mod.file}){
            for(String root : new String[]{"src/triangle/content/mails/images", "assets/mails/images", "mails/images"}){
                try{
                    Fi file = resolve(base, root + "/" + path);
                    if(file.exists()) return file;
                }catch(Throwable ignored){
                    // 压缩包句柄异常：继续尝试下一个来源
                }
            }
        }
        return null;
    }

    /** 逐级拼接 Fi 路径，兼容 ZipFi 不解析带斜杠的 child。 */
    private static Fi resolve(Fi base, String path){
        Fi current = base;
        for(String part : path.replace('\\', '/').split("/")){
            if(!part.isEmpty()) current = current.child(part);
        }
        return current;
    }

    private static TextureRegion texture(Fi file){
        try{
            Pixmap pixmap = new Pixmap(file);
            try{
                Texture texture = new Texture(pixmap);
                owned.add(texture);
                return new TextureRegion(texture);
            }finally{
                pixmap.dispose();
            }
        }catch(Throwable t){
            return null;
        }
    }
}
