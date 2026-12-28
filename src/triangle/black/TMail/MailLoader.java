package triangle.black.TMail;

import arc.Core;
import arc.files.Fi;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Log;
import mindustry.Vars;
import mindustry.mod.Mods.LoadedMod;
import triangle.black.TriDebugMode;
import triangle.triangle;

/**
 * md 信件加载器：扫描 {@code src/triangle/content/mails/}（构建后打包为 jar 内 {@code mails/}），
 * 按语言回退挑选文件，与 {@link MailRegistry} 做严格对应校验后构造 {@link TriMail}。
 *
 * <p>严格模式：md 的 id 必须在 {@code MailMain} 注册过，注册过的 id 也必须有对应 md；
 * 任一不满足都 {@code Log.err} 并跳过该封，方便开发期立刻发现漏配。
 */
public final class MailLoader{

    private MailLoader(){}

    /** 加载全部信件并追加到 {@link TriInbox}。 */
    public static void loadAll(){
        Fi dir = mailsDir();
        if(dir == null){
            Log.err("[TMail] mails directory not found (src/triangle/content/mails or mails).");
            reportMissing(new ObjectSet<>());
            return;
        }

        // id -> (语言后缀 -> 文件)
        ObjectMap<String, ObjectMap<String, Fi>> groups = new ObjectMap<>();
        Seq<Fi> files = new Seq<>();
        try{
            for(Fi file : dir.list()){
                if(file.isDirectory() || !file.name().endsWith(".md")) continue;
                files.add(file);
            }
        }catch(Throwable t){
            Log.err("[TMail] Failed to list mails directory.", t);
        }

        for(Fi file : files){
            String name = file.name().substring(0, file.name().length() - 3);
            String variant = "";
            String id = name;
            if(name.matches(".*_[a-z]{2}_[A-Z]{2}$")){
                variant = name.substring(name.length() - 6);
                id = name.substring(0, name.length() - 6);
            }else if(name.matches(".*_[a-z]{2}$")){
                variant = name.substring(name.length() - 3);
                id = name.substring(0, name.length() - 3);
            }

            ObjectMap<String, Fi> variants = groups.get(id);
            if(variants == null){
                variants = new ObjectMap<>();
                groups.put(id, variants);
            }
            variants.put(variant, file);
        }

        ObjectSet<String> available = new ObjectSet<>();
        int loaded = 0;
        for(String id : groups.keys()){
            // 占位邮件仅调试模式启用时加载；关闭时直接跳过对应 md，避免出现“未注册”报错。
            if(!TriDebugMode.enabled() && id.startsWith("placeholder")) continue;
            MailRegistry.MailDef def = MailRegistry.find(id);
            Fi file = pick(groups.get(id));
            if(def == null){
                Log.err("[TMail] mail '@' is not registered in MailMain; skipped (@).", id, file.name());
                continue;
            }
            if(file == null) continue;
            available.add(id);

            try{
                MailDoc doc = MailParser.parse(id, file.readString());
                if(doc.sender.isEmpty() && doc.subject.isEmpty()){
                    Log.err("[TMail] mail '@' has no sender/subject in front matter; skipped.", id);
                    continue;
                }
                TriInbox.add(new TriMail(id, doc, def.unlocked, def.story));
                loaded++;
            }catch(Throwable t){
                Log.err("[TMail] Failed to parse mail '@'.", id);
                Log.err(t);
            }
        }

        // 按 MailMain 的 order 排序（同序按 id）
        Seq<TriMail> sorted = new Seq<>();
        for(TriMail mail : TriInbox.all()){
            sorted.add(mail);
        }
        sorted.sort((a, b) -> {
            MailRegistry.MailDef da = MailRegistry.find(a.key);
            MailRegistry.MailDef db = MailRegistry.find(b.key);
            int oa = da == null ? 0 : da.order;
            int ob = db == null ? 0 : db.order;
            if(oa != ob) return Integer.compare(oa, ob);
            return a.key.compareTo(b.key);
        });
        TriInbox.sortMails(sorted);

        reportMissing(available);
        Log.info("[TMail] md loaded: @ letters", loaded);
    }

    /** 注册了却找不到 md 的 id：逐条报错。 */
    private static void reportMissing(ObjectSet<String> available){
        for(MailRegistry.MailDef def : MailRegistry.all()){
            if(!available.contains(def.id)){
                Log.err("[TMail] mail '@' is registered in MailMain but has no md file.", def.id);
            }
        }
    }

    /** 按当前语言挑选变体：完整 locale → 语言 → 无后缀 → 任意变体。 */
    private static Fi pick(ObjectMap<String, Fi> variants){
        if(variants == null || variants.size == 0) return null;
        for(String variant : variants()){
            Fi file = variants.get(variant);
            if(file != null) return file;
        }
        for(Fi file : variants.values()){
            return file;
        }
        return null;
    }

    /** 语言后缀候选（含末尾空后缀）。 */
    private static Seq<String> variants(){
        Seq<String> out = new Seq<>();
        String locale = Core.bundle.getLocale().toString();
        if(!locale.isEmpty() && !locale.equals("en")){
            out.add("_" + locale);
            int underscore = locale.indexOf('_');
            if(underscore != -1) out.add("_" + locale.substring(0, underscore));
        }
        out.add("");
        return out;
    }

    private static Fi mailsDir(){
        LoadedMod mod = Vars.mods.getMod(triangle.class);
        if(mod == null) return null;

        for(Fi base : new Fi[]{mod.root, mod.file}){
            for(String root : new String[]{"src/triangle/content/mails", "assets/mails", "mails"}){
                try{
                    Fi dir = resolve(base, root);
                    // 不依赖目录项：有些 zip 不写目录条目，直接尝试 list()
                    Fi[] children = dir.exists() ? dir.list() : null;
                    if(children != null && children.length > 0) return dir;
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
}
