import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * 生成 TriVCS raw 增量同步索引 {@code <dir>/.trivcs-index.json}。
 *
 * <p>用法（在项目根目录）：{@code java tools/TriVcsIndex.java tmail}
 * 可选参数：{@code --prefix <name>}（默认取目录名）、{@code --check}（只校验不写入，已一致返回 0，不一致返回 1）。
 * 索引列出该目录下全部普通文件（不按扩展名/大小过滤，README、PNG 贴图等都会包含）的相对路径、
 * Git blob SHA-1（与 {@code git hash-object} 一致）、字节数与文件模式；索引自身不列入。
 * 只要目录内容不变，输出字节完全一致；TriVCS 以索引内容的 Git blob 哈希作为快照修订号。
 */
public final class TriVcsIndex{

    public static final String INDEX_NAME = ".trivcs-index.json";

    private static final class Entry{
        String path;
        String oid;
        long size;
        String mode;
    }

    public static void main(String[] args) throws Exception{
        if(args == null || args.length == 0){
            System.err.println("用法: java tools/TriVcsIndex.java <目录> [--prefix 名称] [--check]");
            System.exit(2);
        }
        String dirArg = null;
        String prefix = null;
        boolean check = false;
        for(int i = 0; i < args.length; i++){
            String a = args[i];
            if("--check".equals(a)){
                check = true;
            }else if("--prefix".equals(a)){
                if(i + 1 >= args.length){
                    System.err.println("--prefix 缺少参数");
                    System.exit(2);
                }
                prefix = args[++i];
            }else if(a.startsWith("--")){
                System.err.println("未知参数: " + a);
                System.exit(2);
            }else if(dirArg == null){
                dirArg = a;
            }else{
                System.err.println("只能指定一个目录: " + a);
                System.exit(2);
            }
        }
        if(dirArg == null){
            System.err.println("缺少目录参数");
            System.exit(2);
        }
        Path dir = Paths.get(dirArg).toAbsolutePath().normalize();
        if(!Files.isDirectory(dir)){
            System.err.println("目录不存在: " + dir);
            System.exit(2);
        }
        if(prefix == null || prefix.isEmpty()){
            Path name = dir.getFileName();
            prefix = name == null ? "" : name.toString();
        }
        Path indexFile = dir.resolve(INDEX_NAME);
        byte[] wanted = buildIndex(dir, prefix);
        boolean exists = Files.isRegularFile(indexFile);
        byte[] current = exists ? Files.readAllBytes(indexFile) : null;
        boolean same = current != null && java.util.Arrays.equals(current, wanted);
        if(check){
            if(same){
                System.out.println("索引已是最新: " + indexFile);
                return;
            }
            System.err.println("索引需要更新: " + indexFile + "（运行 java tools/TriVcsIndex.java " + dirArg + "）");
            System.exit(1);
        }
        if(!same){
            Path tmp = dir.resolve(INDEX_NAME + ".tmp");
            Files.write(tmp, wanted);
            try{
                Files.move(tmp, indexFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            }catch(java.nio.file.AtomicMoveNotSupportedException e){
                Files.move(tmp, indexFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }
        System.out.println((same ? "索引未变化: " : "索引已更新: ") + indexFile);
    }

    private static byte[] buildIndex(Path dir, String prefix) throws Exception{
        final List<Entry> entries = new ArrayList<>();
        try(Stream<Path> walk = Files.walk(dir)){
            walk.filter(Files::isRegularFile).forEach(p -> {
                Path rel = dir.relativize(p);
                String relPath = rel.toString().replace(File.separatorChar, '/');
                if(INDEX_NAME.equals(relPath) || relPath.endsWith(".tmp") && relPath.startsWith(INDEX_NAME + ".")) return;
                try{
                    Entry e = new Entry();
                    e.path = relPath;
                    byte[] data = Files.readAllBytes(p);
                    e.oid = blobOid(data);
                    e.size = data.length;
                    e.mode = (File.separatorChar == '/' && p.toFile().canExecute()) ? "100755" : "100644";
                    entries.add(e);
                }catch(Exception ex){
                    throw new RuntimeException("读取文件失败: " + p + "（" + ex.getMessage() + "）", ex);
                }
            });
        }catch(RuntimeException re){
            throw re;
        }
        Collections.sort(entries, new Comparator<Entry>(){
            @Override
            public int compare(Entry a, Entry b){
                return a.path.compareTo(b.path);
            }
        });
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"schema\": 1,\n");
        sb.append("  \"prefix\": \"").append(jsonEscape(prefix)).append("\",\n");
        if(entries.isEmpty()){
            sb.append("  \"files\": []\n");
        }else{
            sb.append("  \"files\": [\n");
            for(int i = 0; i < entries.size(); i++){
                Entry e = entries.get(i);
                sb.append("    {\"path\": \"").append(jsonEscape(e.path))
                    .append("\", \"oid\": \"").append(e.oid)
                    .append("\", \"size\": ").append(e.size)
                    .append(", \"mode\": \"").append(e.mode).append("\"}");
                if(i + 1 < entries.size()) sb.append(',');
                sb.append('\n');
            }
            sb.append("  ]\n");
        }
        sb.append("}\n");
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String blobOid(byte[] data){
        MessageDigest md;
        try{
            md = MessageDigest.getInstance("SHA-1");
        }catch(java.security.NoSuchAlgorithmException e){
            throw new RuntimeException("当前 Java 不支持 SHA-1", e);
        }
        md.update(("blob " + data.length + "\0").getBytes(StandardCharsets.US_ASCII));
        md.update(data);
        byte[] hash = md.digest();
        StringBuilder sb = new StringBuilder(hash.length * 2);
        for(byte b : hash){
            sb.append(Character.forDigit((b >>> 4) & 0xf, 16));
            sb.append(Character.forDigit(b & 0xf, 16));
        }
        return sb.toString();
    }

    private static String jsonEscape(String s){
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for(int i = 0; i < s.length(); i++){
            char c = s.charAt(i);
            switch(c){
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if(c < 0x20){
                        sb.append(String.format("\\u%04x", (int)c));
                    }else{
                        sb.append(c);
                    }
            }
        }
        return sb.toString();
    }
}