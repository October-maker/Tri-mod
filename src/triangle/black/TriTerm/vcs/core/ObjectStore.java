package triangle.black.TriTerm.vcs.core;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.zip.InflaterInputStream;

import triangle.black.TriTerm.vcs.VcsException;

/** 一个 bare 仓库的对象库：多个 pack 文件与松散对象，外加提交树遍历。 */
public final class ObjectStore implements PackReader.ObjectLookup{

    /** 遍历提交树时返回的一条文件记录。 */
    public static final class SnapshotFile{
        public final String path;
        public final String oid;
        public final int mode;

        public SnapshotFile(String path, String oid, int mode){
            this.path = path;
            this.oid = oid;
            this.mode = mode;
        }

        public boolean isSymlink(){
            return (mode & 0170000) == 0120000;
        }
    }

    private static final int MAX_TREE_DEPTH = 64;
    private static final int MAX_TREE_ENTRIES = 200_000;

    private final File repoDir;
    private final List<PackReader> readers = new ArrayList<>();

    public ObjectStore(File repoDir) throws IOException{
        this.repoDir = repoDir;
        reload();
    }

    /** 重新扫描 objects/pack 下的全部 .pack/.idx。 */
    public void reload() throws IOException{
        readers.clear();
        File dir = RepoStore.packDir(repoDir);
        File[] files = dir.isDirectory() ? dir.listFiles() : null;
        if(files == null) return;
        List<File> idxFiles = new ArrayList<>();
        for(File f : files){
            if(f.isFile() && f.getName().endsWith(".idx")) idxFiles.add(f);
        }
        Collections.sort(idxFiles, new Comparator<File>(){
            @Override
            public int compare(File a, File b){
                return a.getName().compareTo(b.getName());
            }
        });
        for(File idx : idxFiles){
            String base = idx.getName().substring(0, idx.getName().length() - 4);
            File pack = new File(dir, base + ".pack");
            if(!pack.isFile()) continue;
            readers.add(new PackReader(pack, PackIndex.read(idx)));
        }
    }

    public List<PackReader> readers(){
        return readers;
    }

    /** 按 40 位 oid 读取对象；不存在返回 null。 */
    @Override
    public VcsObject read(String oid) throws IOException{
        String hex = VcsHash.normalize(oid);
        if(hex == null) throw new VcsException("非法对象 id: " + oid);
        for(PackReader reader : readers){
            long off = reader.offsetOf(hex);
            if(off >= 0) return reader.resolve(off, this);
        }
        return readLoose(hex);
    }

    public boolean has(String oid) throws IOException{
        String hex = VcsHash.normalize(oid);
        if(hex == null) return false;
        for(PackReader reader : readers){
            if(reader.offsetOf(hex) >= 0) return true;
        }
        File f = new File(new File(RepoStore.objectsDir(repoDir), hex.substring(0, 2)), hex.substring(2));
        return f.isFile();
    }

    private VcsObject readLoose(String hex) throws IOException{
        File f = new File(new File(RepoStore.objectsDir(repoDir), hex.substring(0, 2)), hex.substring(2));
        if(!f.isFile()) return null;
        InputStream in = new InflaterInputStream(new BufferedInputStream(new FileInputStream(f)));
        byte[] all;
        try{
            all = IoUtil.readAll(in, (int)(PackReader.MAX_OBJECT_SIZE + 1024));
        }finally{
            in.close();
        }
        int nul = -1;
        for(int i = 0; i < Math.min(all.length, 64); i++){
            if(all[i] == 0){
                nul = i;
                break;
            }
        }
        if(nul <= 0) throw new VcsException("松散对象头损坏: " + hex);
        String header = VcsUtil.str(all, 0, nul);
        int sp = header.indexOf(' ');
        if(sp <= 0) throw new VcsException("松散对象头损坏: " + hex);
        int type = VcsObject.typeFromName(header.substring(0, sp));
        long size;
        try{
            size = Long.parseLong(header.substring(sp + 1));
        }catch(NumberFormatException e){
            throw new VcsException("松散对象长度非法: " + hex);
        }
        if(size < 0 || size != all.length - nul - 1){
            throw new VcsException("松散对象长度不符: " + hex);
        }
        byte[] data = new byte[(int)size];
        System.arraycopy(all, nul + 1, data, 0, data.length);
        return new VcsObject(type, data);
    }

    /**
     * 把已按 oid 校验过的 blob 数据写成松散对象 objects/&lt;2&gt;/&lt;38&gt;（标准 zlib 对象格式）。
     * raw 增量下载的文件走这里入库，不打 pack。
     */
    public static void writeLooseBlob(File dataDir, File repoDir, String expectedOid, byte[] data) throws IOException{
        String hex = VcsHash.normalize(expectedOid);
        if(hex == null) throw new VcsException("非法对象 id: " + expectedOid);
        if(data == null) throw new VcsException("blob 数据为空");
        if(data.length > PackReader.MAX_OBJECT_SIZE) throw new VcsException("blob 超过大小上限: " + data.length);
        String actual = VcsHash.hashObject(VcsObject.BLOB, data);
        if(!actual.equals(hex)) throw new VcsException("blob 哈希不匹配: 期望 " + hex + "，实际 " + actual);
        File target = new File(new File(RepoStore.objectsDir(repoDir), hex.substring(0, 2)), hex.substring(2));
        if(target.isFile()) return;
        byte[] header = VcsUtil.utf8("blob " + data.length + "\0");
        java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream(header.length + data.length / 2 + 64);
        java.util.zip.DeflaterOutputStream out = new java.util.zip.DeflaterOutputStream(buf);
        out.write(header);
        out.write(data);
        out.finish();
        out.close();
        RepoStore.writeAtomic(dataDir, target, buf.toByteArray());
    }

    /** 把临时 pack 建立索引并放进 objects/pack/pack-<校验和>.pack|idx。 */
    public PackIndexer.Result installPack(File stagedPack) throws IOException{
        File stagedIdx = new File(stagedPack.getParentFile(), stagedPack.getName() + ".idx");
        PackIndexer.Result res = PackIndexer.index(stagedPack, stagedIdx);
        if(res.objectCount == 0){
            // 空包（32 字节）不需要入库
            stagedPack.delete();
            stagedIdx.delete();
            return res;
        }
        File dir = RepoStore.packDir(repoDir);
        RepoStore.mkdirs(dir);
        File destPack = new File(dir, "pack-" + res.packChecksumHex + ".pack");
        File destIdx = new File(dir, "pack-" + res.packChecksumHex + ".idx");
        if(destPack.isFile() && destIdx.isFile()){
            stagedPack.delete();
            stagedIdx.delete();
        }else{
            RepoStore.moveFile(stagedPack, destPack);
            RepoStore.moveFile(stagedIdx, destIdx);
            reload();
        }
        return res;
    }

    public VcsObject readCommit(String oid) throws IOException{
        VcsObject obj = read(oid);
        if(obj == null) throw new VcsException("缺少提交对象 " + oid);
        if(obj.type != VcsObject.COMMIT) throw new VcsException("对象不是提交: " + oid);
        return obj;
    }

    public VcsObject readBlob(String oid) throws IOException{
        VcsObject obj = read(oid);
        if(obj == null) throw new VcsException("缺少 blob 对象 " + oid);
        if(obj.type != VcsObject.BLOB) throw new VcsException("对象不是 blob: " + oid);
        return obj;
    }

    /**
     * 递归遍历某个提交的树，收集匹配 prefix 的全部文件（含任意大小的二进制内容）。
     * prefix 为空表示整棵树；否则只返回 path == prefix 或位于 prefix/ 下的文件。
     */
    public List<SnapshotFile> listTree(String commitOid, String prefix) throws IOException{
        String cleanPrefix = prefix == null ? "" : prefix;
        if(!cleanPrefix.isEmpty() && !VcsUtil.validTreePath(cleanPrefix)){
            throw new VcsException("非法路径前缀: " + prefix);
        }
        VcsObject commit = readCommit(commitOid);
        String treeOid = VcsObject.parseCommitTree(commit.data);
        List<SnapshotFile> out = new ArrayList<>();
        walkTree(treeOid, "", cleanPrefix, out, 0);
        Collections.sort(out, new Comparator<SnapshotFile>(){
            @Override
            public int compare(SnapshotFile a, SnapshotFile b){
                return a.path.compareTo(b.path);
            }
        });
        return out;
    }

    private void walkTree(String treeOid, String base, String prefix, List<SnapshotFile> out, int depth) throws IOException{
        if(depth > MAX_TREE_DEPTH) throw new VcsException("目录树过深");
        VcsObject tree = read(treeOid);
        if(tree == null) throw new VcsException("缺少树对象 " + treeOid);
        if(tree.type != VcsObject.TREE) throw new VcsException("对象不是树: " + treeOid);
        List<VcsObject.TreeEntry> entries = VcsObject.parseTree(tree.data);
        for(VcsObject.TreeEntry entry : entries){
            String full = base.isEmpty() ? entry.name : base + "/" + entry.name;
            if(!VcsUtil.validTreePath(full)) throw new VcsException("目录树包含非法路径: " + full);
            if(entry.isDir()){
                if(prefix.isEmpty() || prefix.equals(full) || prefix.startsWith(full + "/") || full.startsWith(prefix + "/")){
                    walkTree(entry.oid, full, prefix, out, depth + 1);
                }
            }else if(entry.isCommitLink()){
                // 子模块不跟随
            }else{
                boolean matches = prefix.isEmpty() || full.equals(prefix) || full.startsWith(prefix + "/");
                if(matches){
                    out.add(new SnapshotFile(full, entry.oid, entry.mode));
                    if(out.size() > MAX_TREE_ENTRIES) throw new VcsException("目录树文件数超过上限 " + MAX_TREE_ENTRIES);
                }
            }
        }
    }
}