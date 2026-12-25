package triangle.black.TMail;

import arc.Core;
import arc.files.Fi;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Http;
import arc.util.Log;
import arc.util.Time;
import arc.util.serialization.Jval;
import arc.util.serialization.Jval.Jformat;
import triangle.black.TriTerm.vcs.VcsBackends;

/**
 * 远端模组资讯加载器。
 *
 * <p>数据源：
 * <pre>
 * tmail/manifest.json
 * tmail/letters/&lt;letter-id&gt;/&lt;locale&gt;.json
 * </pre>
 *
 * <p>主路径：由 {@link TriTmailRepo} 以 trivcs 服务身份通过 TriVCS（或系统 git）拉取仓库后读取快照，
 * 不按文件大小/扩展名过滤（之后 tmail 目录会包含 README 引用的 PNG 贴图）；
 * VCS 不可用或失败时回退到 raw.githubusercontent.com（{@link #refreshRaw(boolean)}），
 * 再不行则保留现有缓存/内置兜底。
 *
 * <p>只有整份 manifest 及其中全部信件都成功加载后才替换现有资讯。
 */
public final class TriModInfo{

    private static final String RAW_BASE =
        "https://raw.githubusercontent.com/October-maker/Tri-mod/main/tmail/";
    /** 资讯缓存有效期：30 分钟。 */
    private static final long CACHE_TTL_MS = 30 * 60 * 1000L;
    static final int MAX_LETTERS = 64;

    private static volatile boolean refreshing;
    private static boolean forcedRefresh;
    private static long lastRefresh;
    private static boolean cacheLoaded;
    private static String loadedLocale;
    private static String localeCacheKey;
    private static String[] localeCache;

    private TriModInfo(){}

    public static boolean isRefreshing(){
        return refreshing;
    }

    /** 加载当前语言的本地缓存。 */
    public static void init(){
        loadCache();
    }

    /** 资讯页重建/打开时调用；缓存过期才自动刷新。返回当前是否处于刷新加载中。 */
    public static boolean refreshIfStale(){
        loadCache();
        if(refreshing) return true;
        if(lastRefresh > 0 && Time.timeSinceMillis(lastRefresh) < CACHE_TTL_MS) return false;
        refresh(false);
        return true;
    }

    /** @param force 手动点击“获取最新资讯”时为 true，忽略 TTL。 */
    public static void refresh(boolean force){
        if(refreshing) return;
        if(!force && lastRefresh > 0 && Time.timeSinceMillis(lastRefresh) < CACHE_TTL_MS) return;

        refreshing = true;
        forcedRefresh = force;
        TriMailDialog.onModInfoRefreshStarted(force);

        // 在调用线程（渲染线程）读取设置，后台线程只做网络与文件操作
        final String backendId = VcsBackends.backendId();
        final long maxBytes = VcsBackends.maxPackBytes();
        Thread thread = new Thread(() -> {
            try{
                Seq<TriMail> mails = TriTmailRepo.syncAndLoad(backendId, maxBytes);
                Core.app.post(() -> apply(mails));
            }catch(Throwable t){
                Log.warn("[TmailRepo] VCS 同步失败，回退 raw（@）: @", t.getClass().getSimpleName(), t.getMessage());
                Core.app.post(() -> refreshRaw(force));
            }
        }, "Tmail-Repo-Sync");
        thread.setDaemon(true);
        thread.start();
    }

    /** raw.githubusercontent.com 兜底路径：保留原有行为，只在 VCS 路径失败时调用。 */
    private static void refreshRaw(boolean force){
        Http.get(RAW_BASE + "manifest.json", response -> {
            try{
                Jval manifest = Jval.read(response.getResultAsString());
                Core.app.post(() -> fetchLetters(manifest));
            }catch(Throwable t){
                Log.err("Failed to parse Tmail mod info manifest.", t);
                finish(false);
            }
        }, error -> {
            Log.err("Failed to fetch Tmail mod info manifest.", error);
            finish(false);
        });
    }

    private static void fetchLetters(Jval manifest){
        if(manifest == null || !manifest.has("schema") || !"1".equals(manifest.getString("schema"))
            || !manifest.has("letters") || !manifest.get("letters").isArray()){
            finish(false);
            return;
        }

        Jval.JsonArray letters = manifest.get("letters").asArray();
        if(letters.size > MAX_LETTERS){
            Log.warn("Tmail mod info manifest has too many letters (@).", letters.size);
            finish(false);
            return;
        }
        if(letters.size == 0){
            apply(new Seq<>());
            return;
        }

        // 先验证 id/path，避免请求到一半才发现 manifest 非法。
        ObjectSet<String> seen = new ObjectSet<>();
        for(int i = 0; i < letters.size; i++){
            Jval entry = letters.get(i);
            String id = entry == null ? null : entry.getString("id", null);
            String path = entry == null ? null : entry.getString("path", null);
            if(id == null || id.isEmpty() || path == null || !validPath(path)){
                Log.warn("Invalid Tmail mod info letter entry at index @.", i);
                finish(false);
                return;
            }
            String safe = safeId(id);
            if(!seen.add(safe)){
                Log.warn("Duplicate Tmail mod info letter id '@'.", id);
                finish(false);
                return;
            }
        }

        TriMail[] result = new TriMail[letters.size];
        int[] remaining = {letters.size};
        boolean[] failed = {false};

        for(int i = 0; i < letters.size; i++){
            Jval entry = letters.get(i);
            int index = i;
            String id = entry.getString("id");
            String path = entry.getString("path");
            String key = "modinfo-" + safeId(id);

            fetchLetter(path, key, 0, mail -> {
                result[index] = mail;
                done(remaining, failed, result);
            }, () -> {
                // 任意一封失败则整次刷新失败，避免部分替换导致资讯缺失。
                Log.warn("Tmail mod info letter '@' could not be loaded.", id);
                failed[0] = true;
                done(remaining, failed, result);
            });
        }
    }

    private static void done(int[] remaining, boolean[] failed, TriMail[] result){
        if(--remaining[0] > 0) return;
        if(failed[0]){
            finish(false);
        }else{
            apply(compact(result));
        }
    }

    private static Seq<TriMail> compact(TriMail[] mails){
        Seq<TriMail> out = new Seq<>();
        for(TriMail mail : mails){
            if(mail != null) out.add(mail);
        }
        return out;
    }

    static boolean validPath(String path){
        return !path.isEmpty() && !path.startsWith("/") && !path.contains("..")
            && !path.contains("://") && !path.contains("\\");
    }

    private static void fetchLetter(String path, String key, int localeIndex, arc.func.Cons<TriMail> ok, Runnable fail){
        String[] locales = localeCandidates();
        if(localeIndex >= locales.length){
            Core.app.post(fail);
            return;
        }

        String url = RAW_BASE + path + "/" + locales[localeIndex] + ".json";
        Http.get(url, response -> {
            try{
                Jval json = Jval.read(response.getResultAsString());
                String sender = json.getString("sender", "TMail");
                String subject = json.getString("subject", "");
                String body = json.getString("body", "");
                if(subject.isEmpty() && body.isEmpty()) throw new IllegalArgumentException("empty letter");

                MailDoc doc = MailDoc.plain(key, sender, subject, body);
                TriMail mail = new TriMail(key, doc, TriInbox.always(), false);
                Core.app.post(() -> ok.get(mail));
            }catch(Throwable t){
                fetchLetter(path, key, localeIndex + 1, ok, fail);
            }
        }, error -> fetchLetter(path, key, localeIndex + 1, ok, fail));
    }

    static String[] localeCandidates(){
        String locale = Core.bundle.getLocale().toString();
        if(locale.equals(localeCacheKey) && localeCache != null){
            return localeCache;
        }

        String language = locale;
        int underscore = locale.indexOf('_');
        if(underscore != -1) language = locale.substring(0, underscore);

        if(locale.isEmpty() || locale.equals("en")){
            localeCache = new String[]{"en"};
        }else if(language.equals(locale)){
            localeCache = new String[]{locale, "en"};
        }else{
            localeCache = new String[]{locale, language, "en"};
        }
        localeCacheKey = locale;
        return localeCache;
    }

    static String safeId(String id){
        String out = id == null ? "letter" : id.replaceAll("[^a-zA-Z0-9_-]", "-");
        return out.isEmpty() ? "letter" : out;
    }

    private static void apply(Seq<TriMail> mails){
        TriInbox.replaceInfoMails(mails);
        lastRefresh = Time.millis();
        refreshing = false;
        forcedRefresh = false;
        writeCache(mails);
        TriMailDialog.onModInfoRefreshFinished();
        TriMailDialog.onModInfoUpdated();
    }

    private static void finish(boolean success){
        Core.app.post(() -> {
            lastRefresh = Time.millis();
            refreshing = false;
            boolean wasForced = forcedRefresh;
            forcedRefresh = false;
            TriMailDialog.onModInfoRefreshFinished();
            if(success){
                TriMailDialog.onModInfoUpdated();
            }else if(wasForced || TriMailRefreshController.hasLoading()){
                TriMailDialog.onModInfoRefreshFailed();
            }
        });
    }

    private static String currentLocale(){
        return Core.bundle.getLocale().toString();
    }

    private static Fi cacheFile(String locale){
        Fi dir = Core.settings.getDataDirectory().child("tmail");
        dir.mkdirs();
        return dir.child("tmail-modinfo-cache-" + safeId(locale) + ".json");
    }

    private static void writeCache(Seq<TriMail> mails){
        try{
            String locale = currentLocale();
            Jval root = Jval.newObject();
            root.put("locale", locale);
            Jval array = Jval.newArray();
            for(TriMail mail : mails){
                Jval item = Jval.newObject();
                item.put("key", mail.key);
                item.put("sender", mail.sender);
                item.put("subject", mail.subject);
                item.put("body", mail.doc.rawText());
                array.add(item);
            }
            root.put("letters", array);
            cacheFile(locale).writeString(root.toString(Jformat.plain));
        }catch(Throwable t){
            Log.err("Failed to write Tmail mod info cache.", t);
        }
    }

    private static void loadCache(){
        String locale = currentLocale();
        if(cacheLoaded && locale.equals(loadedLocale)) return;
        cacheLoaded = true;
        loadedLocale = locale;

        Fi file = cacheFile(locale);
        if(!file.exists()) return;

        try{
            Jval root = Jval.read(file.readString());
            if(!locale.equals(root.getString("locale", ""))) return;
            if(!root.has("letters") || !root.get("letters").isArray()) return;

            Seq<TriMail> mails = new Seq<>();
            Jval.JsonArray array = root.get("letters").asArray();
            for(int i = 0; i < array.size; i++){
                Jval item = array.get(i);
                String key = item.getString("key", "");
                if(key.isEmpty()) continue;
                String sender = item.getString("sender", "TMail");
                String subject = item.getString("subject", "");
                String body = item.getString("body", "");
                MailDoc doc = MailDoc.plain(key, sender, subject, body);
                mails.add(new TriMail(key, doc, TriInbox.always(), false));
            }
            TriInbox.replaceInfoMails(mails);
            lastRefresh = 0; // 允许资讯页打开时做一次后台更新
        }catch(Throwable t){
            Log.err("Failed to read Tmail mod info cache.", t);
        }
    }
}
