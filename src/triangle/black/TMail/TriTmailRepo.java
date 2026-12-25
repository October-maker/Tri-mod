package triangle.black.TMail;

import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.serialization.Jval;

import triangle.black.TriTerm.vcs.VcsBackend;
import triangle.black.TriTerm.vcs.VcsBackends;
import triangle.black.TriTerm.vcs.VcsEngine;
import triangle.black.TriTerm.vcs.VcsException;
import triangle.black.TriTerm.vcs.VcsRemote;
import triangle.black.TriTerm.vcs.access.VcsPrincipal;
import triangle.black.TriTerm.vcs.core.VcsUtil;

/**
 * Tmail 模组资讯的 VCS 仓库同步与快照读取。
 *
 * <p>以 {@code trivcs} 系统服务账号身份，按「配置的后端 → 另一后端」顺序执行 pull（系统 git → TriVCS），
 * 再从本地快照读取 {@code tmail/manifest.json} 与各语言信件。任意一步失败都抛异常，
 * 由 {@link TriModInfo} 回退到 raw 路径；不按文件大小或扩展名过滤（PNG 贴图同样随快照同步）。
 */
public final class TriTmailRepo{

    private TriTmailRepo(){
    }

    /**
     * 后台线程调用：先依次尝试后端 pull，再读取整份资讯快照。
     *
     * @param preferredBackend 调用线程上读取的后端设置（tri / system）
     * @param maxPackBytes     单次拉取下载上限
     */
    public static Seq<TriMail> syncAndLoad(String preferredBackend, long maxPackBytes) throws Exception{
        VcsPrincipal service = VcsPrincipal.service(VcsPrincipal.SERVICE_TRIVCS);
        VcsRemote remote = VcsRemote.tmail();
        String first = VcsBackends.BACKEND_SYSTEM.equals(preferredBackend)
            ? VcsBackends.BACKEND_SYSTEM : VcsBackends.BACKEND_TRI;
        String second = VcsBackends.BACKEND_SYSTEM.equals(first)
            ? VcsBackends.BACKEND_TRI : VcsBackends.BACKEND_SYSTEM;
        Throwable last = null;
        for(String id : new String[]{first, second}){
            VcsBackend backend = VcsBackends.byId(id);
            if(!backend.isAvailable()){
                Log.warn("[TmailRepo] VCS 后端 @ 不可用: @", id, backend.unavailableReason());
                continue;
            }
            try{
                VcsEngine.PullResult r = backend.pull(service, remote, maxPackBytes, null);
                Log.info("[TmailRepo] 后端 @ 拉取完成: @（@ 个文件，@ 字节）", id, r.message, r.fileCount, r.downloadedBytes);
                return loadSnapshot(backend, service, remote.repoName, remote.snapshotPrefix);
            }catch(Throwable t){
                last = t;
                Log.warn("[TmailRepo] VCS 后端 @ 失败: @", id, t.getMessage());
            }
        }
        throw new VcsException("VCS 同步失败" + (last == null ? "：无可用后端" : "：" + last.getMessage()), last);
    }

    /**
     * 从后端当前 HEAD 快照读取 manifest 与全部信件；全部成功才返回，任意一封失败整次失败。
     * 信件语言候选与 raw 路径完全一致（当前 locale → language → en）。
     */
    public static Seq<TriMail> loadSnapshot(VcsBackend backend, VcsPrincipal actor, String repoName, String prefix) throws Exception{
        String manifestPath = prefix + "/manifest.json";
        byte[] manifestBytes = backend.readBytes(actor, repoName, manifestPath);
        if(manifestBytes == null) throw new VcsException("快照缺少 " + manifestPath);

        Jval manifest;
        try{
            manifest = Jval.read(new String(manifestBytes, VcsUtil.UTF8));
        }catch(Throwable t){
            throw new VcsException("manifest.json 解析失败: " + t.getMessage(), t);
        }
        if(manifest == null || !manifest.has("schema") || !"1".equals(manifest.getString("schema"))
            || !manifest.has("letters") || !manifest.get("letters").isArray()){
            throw new VcsException("manifest.json 格式非法（需要 schema=1 与 letters 数组）");
        }
        Jval.JsonArray letters = manifest.get("letters").asArray();
        if(letters.size > TriModInfo.MAX_LETTERS){
            throw new VcsException("manifest.json 信件数超过上限 " + TriModInfo.MAX_LETTERS);
        }

        // 先验证全部 id/path 与去重，再读取文件
        ObjectSet<String> seen = new ObjectSet<>();
        for(int i = 0; i < letters.size; i++){
            Jval entry = letters.get(i);
            String id = entry == null ? null : entry.getString("id", null);
            String path = entry == null ? null : entry.getString("path", null);
            if(id == null || id.isEmpty() || path == null || !TriModInfo.validPath(path) || !VcsUtil.validTreePath(path)){
                throw new VcsException("manifest.json 第 " + i + " 项 id/path 非法");
            }
            if(!seen.add(TriModInfo.safeId(id))){
                throw new VcsException("manifest.json 存在重复信件 id: " + id);
            }
        }

        Seq<TriMail> mails = new Seq<>();
        for(int i = 0; i < letters.size; i++){
            Jval entry = letters.get(i);
            String id = entry.getString("id");
            String path = entry.getString("path");
            String key = "modinfo-" + TriModInfo.safeId(id);
            String base = prefix + "/" + path + "/";
            TriMail mail = null;
            for(String locale : TriModInfo.localeCandidates()){
                String file = base + locale + ".json";
                if(!VcsUtil.validTreePath(file)) continue;
                byte[] bytes = backend.readBytes(actor, repoName, file);
                if(bytes == null) continue;
                try{
                    Jval json = Jval.read(new String(bytes, VcsUtil.UTF8));
                    String sender = json.getString("sender", "TMail");
                    String subject = json.getString("subject", "");
                    String body = json.getString("body", "");
                    if(subject.isEmpty() && body.isEmpty()) throw new IllegalArgumentException("empty letter");
                    MailDoc doc = MailDoc.plain(key, sender, subject, body);
                    mail = new TriMail(key, doc, TriInbox.always(), false);
                    break;
                }catch(Throwable broken){
                    // 该语言文件损坏时继续尝试下一种候选语言
                }
            }
            if(mail == null){
                throw new VcsException("信件无法加载: " + id + "（" + path + "）");
            }
            mails.add(mail);
        }
        return mails;
    }
}