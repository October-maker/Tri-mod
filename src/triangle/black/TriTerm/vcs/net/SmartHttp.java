package triangle.black.TriTerm.vcs.net;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import triangle.black.TriTerm.vcs.VcsException;
import triangle.black.TriTerm.vcs.core.VcsHash;
import triangle.black.TriTerm.vcs.core.VcsUtil;

/**
 * smart HTTP pack 协议 v2 客户端（只读：info/refs、ls-refs、fetch）。
 * 只允许 https；不内嵌任何凭证；默认校验服务端证书。
 */
public final class SmartHttp{

    public static final String AGENT = "TriVCS/1.0";
    public static final int CONNECT_TIMEOUT_MS = 10000;
    public static final int READ_TIMEOUT_MS = 20000;
    private static final int MAX_CONTROL_BYTES = 1024 * 1024;

    public static final class Capabilities{
        public boolean version2;
        public boolean hasFetch;
        public boolean hasLsRefs;
        public boolean shallow;
        public boolean filter;
        public boolean waitForDone;
        public String agent = "";
        public String objectFormat = "";
    }

    public static final class RefInfo{
        public final Map<String, String> refs = new LinkedHashMap<>();
        public final Map<String, String> symrefs = new LinkedHashMap<>();
        public String headOid;
        public String headSymref;
    }

    public static final class FetchResult{
        public long packBytes;
        public boolean gotPackfile;
        public final List<String> shallow = new ArrayList<>();
        public final List<String> unshallow = new ArrayList<>();
    }

    private final String baseUrl;
    private Capabilities capabilities;

    public SmartHttp(String remoteUrl){
        String u = remoteUrl == null ? "" : remoteUrl;
        while(u.endsWith("/")) u = u.substring(0, u.length() - 1);
        if(!VcsUtil.validHttpsRemote(u) || u.indexOf('?') >= 0 || u.indexOf('#') >= 0){
            throw new VcsException("只支持 https 远端地址: " + remoteUrl);
        }
        this.baseUrl = u;
    }

    public String baseUrl(){
        return baseUrl;
    }

    private HttpURLConnection open(String url, String method) throws IOException{
        URL u = new URL(url);
        if(!"https".equalsIgnoreCase(u.getProtocol())) throw new VcsException("只允许 https 远端");
        HttpURLConnection c = (HttpURLConnection)u.openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(CONNECT_TIMEOUT_MS);
        c.setReadTimeout(READ_TIMEOUT_MS);
        c.setUseCaches(false);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", AGENT);
        c.setRequestProperty("Git-Protocol", "version=2");
        c.setRequestProperty("Accept-Encoding", "identity");
        return c;
    }

    /** GET info/refs?service=git-upload-pack，解析 protocol v2 能力广告。 */
    public Capabilities capabilities() throws IOException{
        if(capabilities != null) return capabilities;
        HttpURLConnection c = open(baseUrl + "/info/refs?service=git-upload-pack", "GET");
        c.setRequestProperty("Accept", "application/x-git-upload-pack-advertisement");
        try{
            int code = c.getResponseCode();
            if(code != 200) throw new VcsException("读取远端能力失败: HTTP " + code + errorDetail(c));
            InputStream in = new BufferedInputStream(c.getInputStream());
            Capabilities cp = new Capabilities();
            long total = 0;
            boolean sawService = false;
            boolean afterService = false;
            boolean firstCapability = true;
            try{
                while(true){
                    PktLine.Packet p = PktLine.read(in);
                    if(p == null) break;
                    if(p.kind == PktLine.FLUSH){
                        if(sawService && !afterService){
                            afterService = true;
                            continue;
                        }
                        if(afterService) break;
                        continue;
                    }
                    if(p.kind != PktLine.DATA) continue;
                    total += p.data.length;
                    if(total > MAX_CONTROL_BYTES) throw new VcsException("远端能力广告过大");
                    String line = p.text().trim();
                    if(line.startsWith("# service=")){
                        sawService = true;
                        continue;
                    }
                    if(firstCapability && afterService){
                        firstCapability = false;
                        if(!line.equals("version 2")){
                            // 远端只说 v1：记录后结束解析
                            if(line.startsWith("version ")) cp.agent = "";
                            break;
                        }
                        cp.version2 = true;
                        continue;
                    }
                    if(line.equals("version 2")){
                        cp.version2 = true;
                        continue;
                    }
                    if(line.startsWith("version ")) continue;
                    if(line.startsWith("agent=")){
                        cp.agent = line.substring(6);
                    }else if(line.startsWith("object-format=")){
                        cp.objectFormat = line.substring(14);
                    }else if(line.startsWith("fetch=") || line.equals("fetch")){
                        cp.hasFetch = true;
                        if(line.length() > 6){
                            String[] feats = line.substring(6).split(" ");
                            for(String f : feats){
                                if("shallow".equals(f)) cp.shallow = true;
                                else if("filter".equals(f)) cp.filter = true;
                                else if("wait-for-done".equals(f)) cp.waitForDone = true;
                            }
                        }
                    }else if(line.equals("ls-refs") || line.startsWith("ls-refs=")){
                        cp.hasLsRefs = true;
                    }else if(line.equals("server-option") || line.startsWith("server-option=")
                        || line.startsWith("session-id=")){
                        // 可忽略能力
                    }else if(afterService){
                        // 未知能力行：忽略
                    }
                }
            }finally{
                in.close();
            }
            if(cp.version2 && cp.objectFormat.length() > 0 && !"sha1".equals(cp.objectFormat)){
                throw new VcsException("不支持的 object-format: " + cp.objectFormat);
            }
            capabilities = cp;
            return cp;
        }finally{
            c.disconnect();
        }
    }

    /** 发送 ls-refs 命令，返回指定前缀下的引用。 */
    public RefInfo lsRefs(List<String> prefixes) throws IOException{
        HttpURLConnection c = open(baseUrl + "/git-upload-pack", "POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/x-git-upload-pack-request");
        c.setRequestProperty("Accept", "application/x-git-upload-pack-result");
        try{
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            PktLine.write(body, "command=ls-refs\n");
            PktLine.write(body, "agent=" + AGENT + "\n");
            PktLine.write(body, "object-format=sha1\n");
            PktLine.writeDelim(body);
            PktLine.write(body, "symrefs\n");
            PktLine.write(body, "peel\n");
            if(prefixes != null){
                for(String p : prefixes){
                    if(p == null || p.isEmpty() || p.indexOf(' ') >= 0 || p.indexOf('\n') >= 0) continue;
                    PktLine.write(body, "ref-prefix " + p + "\n");
                }
            }
            PktLine.writeFlush(body);
            byte[] req = body.toByteArray();
            c.setFixedLengthStreamingMode(req.length);
            OutputStream os = c.getOutputStream();
            try{
                os.write(req);
                os.flush();
            }finally{
                os.close();
            }
            int code = c.getResponseCode();
            if(code != 200) throw new VcsException("ls-refs 失败: HTTP " + code + errorDetail(c));
            RefInfo info = new RefInfo();
            long total = 0;
            InputStream in = new BufferedInputStream(c.getInputStream());
            try{
                while(true){
                    PktLine.Packet p = PktLine.read(in);
                    if(p == null || p.kind == PktLine.FLUSH) break;
                    if(p.kind != PktLine.DATA) continue;
                    total += p.data.length;
                    if(total > MAX_CONTROL_BYTES) throw new VcsException("ls-refs 响应过大");
                    String line = p.text().trim();
                    if(line.isEmpty()) continue;
                    String[] parts = line.split(" ");
                    if("unborn".equals(parts[0])) continue;
                    String oid = VcsHash.normalize(parts[0]);
                    if(oid == null || parts.length < 2) throw new VcsException("ls-refs 返回了无法解析的行");
                    String ref = parts[1];
                    if(ref.length() > 512 || ref.indexOf('\0') >= 0) throw new VcsException("ls-refs 引用名非法");
                    info.refs.put(ref, oid);
                    for(int i = 2; i < parts.length; i++){
                        String attr = parts[i];
                        if(attr.startsWith("symref-target:")){
                            String target = attr.substring("symref-target:".length());
                            if(target.length() > 512) throw new VcsException("ls-refs 符号引用过长");
                            info.symrefs.put(ref, target);
                        }
                    }
                }
            }finally{
                in.close();
            }
            info.headOid = info.refs.get("HEAD");
            info.headSymref = info.symrefs.get("HEAD");
            return info;
        }finally{
            c.disconnect();
        }
    }

    /**
     * 发送 fetch 命令，把 sideband 通道 1 的 pack 数据流式写入 packFile。
     * filter 为 null 时不带过滤器；haves/shallow 可为空列表。
     */
    public FetchResult fetch(List<String> wants, List<String> haves, List<String> shallow,
                             boolean deepen1, String filter, File packFile, long maxPackBytes) throws IOException{
        if(wants == null || wants.isEmpty()) throw new VcsException("fetch 缺少 want");
        HttpURLConnection c = open(baseUrl + "/git-upload-pack", "POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/x-git-upload-pack-request");
        c.setRequestProperty("Accept", "application/x-git-upload-pack-result");
        FileOutputStream fout = null;
        boolean ok = false;
        try{
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            PktLine.write(body, "command=fetch\n");
            PktLine.write(body, "agent=" + AGENT + "\n");
            PktLine.write(body, "object-format=sha1\n");
            PktLine.writeDelim(body);
            // 不请求 thin-pack：收到的 pack 必须自包含，便于直接建立索引
            PktLine.write(body, "no-progress\n");
            PktLine.write(body, "ofs-delta\n");
            if(shallow != null){
                for(String s : shallow){
                    String h = VcsHash.normalize(s);
                    if(h != null) PktLine.write(body, "shallow " + h + "\n");
                }
            }
            if(deepen1) PktLine.write(body, "deepen 1\n");
            if(filter != null && !filter.isEmpty()) PktLine.write(body, "filter " + filter + "\n");
            for(String w : wants){
                String h = VcsHash.normalize(w);
                if(h == null) throw new VcsException("fetch want 非法: " + w);
                PktLine.write(body, "want " + h + "\n");
            }
            if(haves != null){
                for(String hv : haves){
                    String h = VcsHash.normalize(hv);
                    if(h != null) PktLine.write(body, "have " + h + "\n");
                }
            }
            PktLine.write(body, "done\n");
            PktLine.writeFlush(body);
            byte[] req = body.toByteArray();
            c.setFixedLengthStreamingMode(req.length);
            OutputStream os = c.getOutputStream();
            try{
                os.write(req);
                os.flush();
            }finally{
                os.close();
            }
            int code = c.getResponseCode();
            if(code != 200) throw new VcsException("fetch 失败: HTTP " + code + errorDetail(c));

            if(packFile != null){
                File parent = packFile.getParentFile();
                if(parent != null && !parent.isDirectory()) parent.mkdirs();
                fout = new FileOutputStream(packFile);
            }
            FetchResult res = new FetchResult();
            boolean inPack = false;
            long control = 0;
            InputStream in = new BufferedInputStream(c.getInputStream());
            try{
                while(true){
                    PktLine.Packet p = PktLine.read(in);
                    if(p == null || p.kind == PktLine.FLUSH) break;
                    if(p.kind != PktLine.DATA) continue;
                    if(inPack){
                        if(p.data.length == 0) continue;
                        int channel = p.data[0] & 0xff;
                        if(channel == 1){
                            long n = p.data.length - 1;
                            res.packBytes += n;
                            if(res.packBytes > maxPackBytes){
                                throw new VcsException("远端 pack 超过大小上限 " + maxPackBytes + " 字节");
                            }
                            if(fout != null) fout.write(p.data, 1, p.data.length - 1);
                        }else if(channel == 2){
                            // 进度信息：已请求 no-progress，收到也直接忽略
                        }else if(channel == 3){
                            String msg = VcsUtil.str(p.data, 1, p.data.length - 1).trim();
                            throw new VcsException("远端错误: " + msg);
                        }else{
                            throw new VcsException("未知 sideband 通道 " + channel);
                        }
                    }else{
                        control += p.data.length;
                        if(control > MAX_CONTROL_BYTES) throw new VcsException("fetch 控制响应过大");
                        String line = p.text().trim();
                        if("packfile".equals(line)){
                            inPack = true;
                            res.gotPackfile = true;
                        }else if(line.startsWith("shallow ")){
                            String h = VcsHash.normalize(line.substring(8));
                            if(h != null) res.shallow.add(h);
                        }else if(line.startsWith("unshallow ")){
                            String h = VcsHash.normalize(line.substring(10));
                            if(h != null) res.unshallow.add(h);
                        }
                        // acknowledgments/shallow-info/wanted-refs 等分节头与协商行忽略
                    }
                }
            }finally{
                in.close();
            }
            if(!res.gotPackfile) throw new VcsException("远端未返回 packfile");
            if(res.packBytes < 32) throw new VcsException("远端 pack 数据不完整");
            ok = true;
            return res;
        }finally{
            if(fout != null){
                try{
                    fout.flush();
                }catch(IOException ignored){
                }
                try{
                    fout.close();
                }catch(IOException ignored){
                }
            }
            if(!ok && packFile != null && packFile.exists()){
                packFile.delete();
            }
            c.disconnect();
        }
    }

    private static String errorDetail(HttpURLConnection c){
        InputStream es = null;
        try{
            es = c.getErrorStream();
            if(es == null) return "";
            byte[] buf = new byte[512];
            int n = 0, r;
            while(n < buf.length && (r = es.read(buf, n, buf.length - n)) > 0) n += r;
            String s = VcsUtil.str(buf, 0, n).trim().replace('\n', ' ').replace('\r', ' ');
            if(s.length() > 200) s = s.substring(0, 200) + "...";
            return s.isEmpty() ? "" : " (" + s + ")";
        }catch(Throwable ignored){
            return "";
        }finally{
            if(es != null) try{ es.close(); }catch(IOException ignored){}
        }
    }
}