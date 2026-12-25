package triangle.black.TriTerm.vcs.core;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

import triangle.black.TriTerm.vcs.VcsException;

/** 校验收到的 pack 文件并生成 .idx 索引（相当于 index-pack，不做 thin-pack 补全）。 */
public final class PackIndexer{

    public static final class Result{
        public byte[] packChecksum;
        public String packChecksumHex;
        public int objectCount;
        public long uncompressedBytes;
        public PackIndex index;
    }

    private static final int MAX_CACHE_ENTRIES = 32;

    private PackIndexer(){
    }

    public static Result index(File packFile, File idxFile) throws IOException{
        RandomAccessFile raf = new RandomAccessFile(packFile, "r");
        try{
            long len = raf.length();
            if(len < 12 + 20) throw new VcsException("pack 文件过短");
            byte[] head = new byte[12];
            raf.readFully(head);
            if(head[0] != 'P' || head[1] != 'A' || head[2] != 'C' || head[3] != 'K'){
                throw new VcsException("pack 魔数错误");
            }
            int version = ((head[4] & 0xff) << 24) | ((head[5] & 0xff) << 16) | ((head[6] & 0xff) << 8) | (head[7] & 0xff);
            if(version != 2 && version != 3) throw new VcsException("不支持的 pack 版本 " + version);
            int count = ((head[8] & 0xff) << 24) | ((head[9] & 0xff) << 16) | ((head[10] & 0xff) << 8) | (head[11] & 0xff);
            if(count < 0 || count > 2_000_000) throw new VcsException("pack 对象数非法: " + count);

            // 先校验 pack 尾部 SHA-1：内容 [0, len-20) 的摘要应等于最后 20 字节
            raf.seek(len - 20);
            byte[] trailer = new byte[20];
            raf.readFully(trailer);
            MessageDigest md = VcsHash.sha1();
            raf.seek(0);
            byte[] buf = new byte[65536];
            long remain = len - 20;
            while(remain > 0){
                int want = (int)Math.min(buf.length, remain);
                int n = raf.read(buf, 0, want);
                if(n <= 0) throw new VcsException("pack 文件意外结束");
                md.update(buf, 0, n);
                remain -= n;
            }
            byte[] digest = md.digest();
            for(int i = 0; i < 20; i++){
                if(digest[i] != trailer[i]) throw new VcsException("pack 校验和错误");
            }

            final long trailerStart = len - 20;
            final Map<String, Long> offsetByOid = new HashMap<>();
            final Map<Long, VcsObject> cache = new LinkedHashMap<Long, VcsObject>(MAX_CACHE_ENTRIES + 1, 0.75f, true){
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, VcsObject> eldest){
                    return size() > MAX_CACHE_ENTRIES;
                }
            };

            Result result = new Result();
            result.objectCount = count;
            result.packChecksum = trailer;
            result.packChecksumHex = VcsHash.hex(trailer);
            List<PackIndex.Entry> entries = new ArrayList<>(count);

            long pos = 12;
            for(int i = 0; i < count; i++){
                final long start = pos;
                if(start >= trailerStart) throw new VcsException("pack 对象数量超过实际数据");
                PackReader.Raw raw = PackReader.readRawAt(raf, start);
                if(raw.endOffset <= start || raw.endOffset > trailerStart){
                    throw new VcsException("pack 对象越界");
                }
                VcsObject obj = resolve(raf, raw, offsetByOid, cache, 0);
                result.uncompressedBytes += obj.data.length;
                String oid = VcsHash.hashObject(obj.type, obj.data);
                offsetByOid.put(oid, start);
                long crc = crcRange(raf, start, raw.endOffset);
                entries.add(new PackIndex.Entry(VcsHash.parse(oid), crc, start));
                cache.put(start, obj);
                pos = raw.endOffset;
            }
            if(pos != trailerStart){
                throw new VcsException("pack 尾部有多余数据: 结束于 " + pos + "，应为 " + trailerStart);
            }
            PackIndex.write(idxFile, entries, trailer);
            result.index = PackIndex.read(idxFile);
            if(result.index.size() != count) throw new VcsException("写入的 idx 对象数不符");
            return result;
        }finally{
            raf.close();
        }
    }

    private static VcsObject resolve(RandomAccessFile raf, PackReader.Raw raw, Map<String, Long> offsetByOid,
                                     Map<Long, VcsObject> cache, int depth) throws IOException{
        if(depth > PackReader.MAX_DELTA_DEPTH) throw new VcsException("pack delta 链过深");
        if(raw.type >= 1 && raw.type <= 4){
            return new VcsObject(raw.type, raw.data);
        }
        VcsObject base;
        if(raw.type == 6){
            long baseOffset = raw.baseOffset;
            if(baseOffset < 12 || baseOffset >= raw.startOffset){
                throw new VcsException("OFS_DELTA 基础偏移非法");
            }
            base = cache.get(baseOffset);
            if(base == null){
                PackReader.Raw baseRaw = PackReader.readRawAt(raf, baseOffset);
                base = resolve(raf, baseRaw, offsetByOid, cache, depth + 1);
                cache.put(baseOffset, base);
            }
        }else if(raw.type == 7){
            Long baseOffset = offsetByOid.get(raw.baseOid);
            if(baseOffset == null){
                throw new VcsException("REF_DELTA 基础对象不在本包内: " + raw.baseOid);
            }
            base = cache.get(baseOffset);
            if(base == null){
                PackReader.Raw baseRaw = PackReader.readRawAt(raf, baseOffset);
                base = resolve(raf, baseRaw, offsetByOid, cache, depth + 1);
                cache.put(baseOffset, base);
            }
        }else{
            throw new VcsException("未知 pack 对象类型 " + raw.type);
        }
        return new VcsObject(base.type, PackReader.applyDelta(base.data, raw.data));
    }

    private static long crcRange(RandomAccessFile raf, long start, long end) throws IOException{
        CRC32 crc = new CRC32();
        raf.seek(start);
        byte[] buf = new byte[8192];
        long remain = end - start;
        while(remain > 0){
            int want = (int)Math.min(buf.length, remain);
            int n = raf.read(buf, 0, want);
            if(n <= 0) throw new VcsException("pack 文件意外结束");
            crc.update(buf, 0, n);
            remain -= n;
        }
        return crc.getValue();
    }
}