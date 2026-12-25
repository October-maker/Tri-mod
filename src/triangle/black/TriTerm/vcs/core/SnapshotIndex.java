package triangle.black.TriTerm.vcs.core;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import triangle.black.TriTerm.vcs.VcsException;

/**
 * TriVCS 轻量快照索引：raw 索引增量路径用同步索引清单（path → blob oid）记录分支快照，
 * 不依赖本地 commit/tree 对象；读取前校验 head 与当前索引修订一致，否则回退遍历版本库对象。
 */
public final class SnapshotIndex{

    private static final String MAGIC = "tri-vcs-snapshot 1";
    private static final int MAX_BYTES = 16 * 1024 * 1024;

    private SnapshotIndex(){
    }

    public static File file(File repoDir, String branch){
        if(!VcsUtil.validBranch(branch)) throw new VcsException("非法分支名: " + branch);
        return new File(new File(repoDir, "snapshots"), branch.replace('/', '_') + ".tsv");
    }

    public static void write(File dataDir, File repoDir, String branch, String head,
                             List<ObjectStore.SnapshotFile> files) throws IOException{
        String h = VcsHash.normalize(head);
        if(h == null) throw new VcsException("非法快照修订号: " + head);
        StringBuilder sb = new StringBuilder();
        sb.append(MAGIC).append('\n');
        sb.append("head ").append(h).append('\n');
        for(ObjectStore.SnapshotFile f : files){
            if(!VcsUtil.validTreePath(f.path) || f.path.indexOf('\t') >= 0
                || f.path.indexOf('\n') >= 0 || f.path.indexOf('\r') >= 0){
                throw new VcsException("非法快照路径: " + f.path);
            }
            String oid = VcsHash.normalize(f.oid);
            if(oid == null) throw new VcsException("非法快照对象 id: " + f.oid);
            sb.append(oid).append('\t').append(Integer.toOctalString(f.mode)).append('\t').append(f.path).append('\n');
        }
        RepoStore.writeAtomic(dataDir, file(repoDir, branch), VcsUtil.utf8(sb.toString()));
    }

    /** 读取与 expectedHead 匹配的快照；文件缺失、损坏或 head 不一致时返回 null。 */
    public static List<ObjectStore.SnapshotFile> read(File repoDir, String branch, String expectedHead){
        try{
            String exp = VcsHash.normalize(expectedHead);
            if(exp == null) return null;
            File f = file(repoDir, branch);
            if(!f.isFile() || f.length() > MAX_BYTES) return null;
            String text = VcsUtil.str(IoUtil.readFile(f, MAX_BYTES));
            String[] lines = text.split("\n");
            if(lines.length < 2 || !MAGIC.equals(lines[0].trim()) || !lines[1].startsWith("head ")) return null;
            if(!exp.equals(VcsHash.normalize(lines[1].substring(5)))) return null;
            List<ObjectStore.SnapshotFile> out = new ArrayList<>();
            for(int i = 2; i < lines.length; i++){
                String line = lines[i];
                if(line.isEmpty()) continue;
                String[] parts = line.split("\t", -1);
                if(parts.length != 3) return null;
                String oid = VcsHash.normalize(parts[0]);
                String path = parts[2];
                int mode;
                try{
                    mode = Integer.parseInt(parts[1], 8);
                }catch(NumberFormatException e){
                    return null;
                }
                if(oid == null || !VcsUtil.validTreePath(path) || mode <= 0) return null;
                out.add(new ObjectStore.SnapshotFile(path, oid, mode));
            }
            return out;
        }catch(Exception e){
            return null;
        }
    }
}