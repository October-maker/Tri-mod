package triangle.black.TriTerm.vcs.core;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import triangle.black.TriTerm.vcs.VcsException;

/** pack 索引（.idx v2）的读取与写出。 */
public final class PackIndex{

    /** 一条索引记录：对象 id、包内 CRC32 与偏移。 */
    public static final class Entry{
        public final byte[] oid;
        public long crc;
        public final long offset;

        public Entry(byte[] oid, long crc, long offset){
            this.oid = oid;
            this.crc = crc;
            this.offset = offset;
        }
    }

    private final byte[][] oids;
    private final long[] offsets;

    private PackIndex(byte[][] oids, long[] offsets){
        this.oids = oids;
        this.offsets = offsets;
    }

    public int size(){
        return oids.length;
    }

    /** 查对象在包内的偏移；不存在返回 -1。 */
    public long offsetOf(String hex){
        if(!VcsHash.isHex(hex)) return -1;
        return offsetOf(VcsHash.parse(hex));
    }

    public long offsetOf(byte[] raw){
        int lo = 0, hi = oids.length - 1;
        while(lo <= hi){
            int mid = (lo + hi) >>> 1;
            int cmp = VcsHash.compare(oids[mid], raw);
            if(cmp == 0) return offsets[mid];
            if(cmp < 0) lo = mid + 1;
            else hi = mid - 1;
        }
        return -1;
    }

    private static int readInt(byte[] b, int off){
        return ((b[off] & 0xff) << 24) | ((b[off + 1] & 0xff) << 16)
            | ((b[off + 2] & 0xff) << 8) | (b[off + 3] & 0xff);
    }

    private static void writeInt(ByteArrayOutputStream out, int v){
        out.write((v >>> 24) & 0xff);
        out.write((v >>> 16) & 0xff);
        out.write((v >>> 8) & 0xff);
        out.write(v & 0xff);
    }

    public static PackIndex read(File idxFile) throws IOException{
        if(idxFile.length() > 64 * 1024 * 1024) throw new VcsException("idx 文件过大: " + idxFile.getName());
        byte[] b = IoUtil.readFile(idxFile, 64 * 1024 * 1024);
        if(b.length < 8 + 1024 + 40) throw new VcsException("idx 文件过短: " + idxFile.getName());
        if((b[0] & 0xff) != 0xff || b[1] != 't' || b[2] != 'O' || b[3] != 'c' || readInt(b, 4) != 2){
            throw new VcsException("只支持 .idx v2: " + idxFile.getName());
        }
        int[] fanout = new int[256];
        for(int i = 0; i < 256; i++){
            fanout[i] = readInt(b, 8 + i * 4);
            if(fanout[i] < 0 || (i > 0 && fanout[i] < fanout[i - 1])) throw new VcsException("idx fanout 非单调: " + idxFile.getName());
        }
        int count = fanout[255];
        if(count < 0) throw new VcsException("idx 对象数非法");
        int oidStart = 8 + 1024;
        int crcStart = oidStart + count * 20;
        int offStart = crcStart + count * 4;
        if(offStart > b.length - 40) throw new VcsException("idx 长度与对象数不符: " + idxFile.getName());
        int largeCount = 0;
        for(int i = 0; i < count; i++){
            if((readInt(b, offStart + i * 4) & 0x80000000) != 0) largeCount++;
        }
        int largeStart = offStart + count * 4;
        int end = largeStart + largeCount * 8 + 40;
        if(end != b.length) throw new VcsException("idx 尾部长度非法: " + idxFile.getName());

        // 校验 idx 自身 SHA-1
        java.security.MessageDigest md = VcsHash.sha1();
        md.update(b, 0, b.length - 20);
        byte[] digest = md.digest();
        for(int i = 0; i < 20; i++){
            if(digest[i] != b[b.length - 20 + i]) throw new VcsException("idx 校验和错误: " + idxFile.getName());
        }

        byte[][] oids = new byte[count][];
        long[] offsets = new long[count];
        for(int i = 0; i < count; i++){
            byte[] raw = new byte[20];
            System.arraycopy(b, oidStart + i * 20, raw, 0, 20);
            oids[i] = raw;
            int first = readInt(b, offStart + i * 4);
            if((first & 0x80000000) == 0){
                offsets[i] = first & 0xffffffffL;
            }else{
                int idx = first & 0x7fffffff;
                if(idx >= largeCount) throw new VcsException("idx 大偏移索引越界");
                long hi = readInt(b, largeStart + idx * 8) & 0xffffffffL;
                long lo = readInt(b, largeStart + idx * 8 + 4) & 0xffffffffL;
                offsets[i] = (hi << 32) | lo;
            }
        }
        return new PackIndex(oids, offsets);
    }

    /** 写出 .idx v2；entries 会被按 oid 排序。 */
    public static void write(File idxFile, List<Entry> entries, byte[] packChecksum) throws IOException{
        List<Entry> sorted = new ArrayList<>(entries);
        Collections.sort(sorted, new Comparator<Entry>(){
            @Override
            public int compare(Entry a, Entry b){
                return VcsHash.compare(a.oid, b.oid);
            }
        });
        int count = sorted.size();
        ByteArrayOutputStream body = new ByteArrayOutputStream(8 + 1024 + count * 28 + 40);
        body.write(0xff);
        body.write('t');
        body.write('O');
        body.write('c');
        writeInt(body, 2);
        int[] fanout = new int[256];
        for(Entry e : sorted){
            int first = e.oid[0] & 0xff;
            for(int i = first; i < 256; i++) fanout[i]++;
        }
        for(int i = 0; i < 256; i++) writeInt(body, fanout[i]);
        for(Entry e : sorted) body.write(e.oid, 0, 20);
        for(Entry e : sorted) writeInt(body, (int)(e.crc & 0xffffffffL));
        for(Entry e : sorted){
            if(e.offset < 0 || e.offset > 0x7fffffffL) throw new VcsException("pack 偏移超过 2GB，不支持");
            writeInt(body, (int)e.offset);
        }
        byte[] all = body.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream(all.length + 20 + 20);
        out.write(all);
        out.write(packChecksum, 0, 20);
        // idx 校验和覆盖它之前的全部内容（包括 pack 校验和）
        byte[] withoutIdx = out.toByteArray();
        java.security.MessageDigest md = VcsHash.sha1();
        md.update(withoutIdx);
        out.write(md.digest());
        IoUtil.writeFile(idxFile, out.toByteArray());
    }
}