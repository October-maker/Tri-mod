package triangle.black.TriTerm.vcs.core;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

import triangle.black.TriTerm.vcs.VcsException;

/** 读取 pack 文件中的对象，并处理 OFS_DELTA / REF_DELTA 还原。 */
public final class PackReader{

    /** 单个对象解压后的上限（64 MB）。 */
    public static final long MAX_OBJECT_SIZE = 64L * 1024 * 1024;
    /** delta 链最大深度。 */
    public static final int MAX_DELTA_DEPTH = 64;

    /** 外部对象来源：REF_DELTA 的基础对象不在本包时用它回退查询。 */
    public interface ObjectLookup{
        VcsObject read(String oid) throws IOException;
    }

    /** 包内一条原始记录（delta 尚未还原）。 */
    public static final class Raw{
        public int type;
        public byte[] data;
        public long baseOffset = -1;
        public String baseOid;
        public long startOffset;
        public long dataStart;
        public long endOffset;
    }

    private static final class InflateResult{
        byte[] data;
        long consumed;
    }

    private final File packFile;
    private final PackIndex index;

    public PackReader(File packFile, PackIndex index){
        this.packFile = packFile;
        this.index = index;
    }

    public File packFile(){
        return packFile;
    }

    public PackIndex index(){
        return index;
    }

    public long offsetOf(String oid){
        return index.offsetOf(oid);
    }

    public VcsObject resolve(long offset, ObjectLookup lookup) throws IOException{
        return resolve(offset, lookup, 0);
    }

    private VcsObject resolve(long offset, ObjectLookup lookup, int depth) throws IOException{
        if(depth > MAX_DELTA_DEPTH) throw new VcsException("pack delta 链过深");
        RandomAccessFile raf = new RandomAccessFile(packFile, "r");
        try{
            return resolve(raf, offset, lookup, depth);
        }finally{
            raf.close();
        }
    }

    private VcsObject resolve(RandomAccessFile raf, long offset, ObjectLookup lookup, int depth) throws IOException{
        Raw raw = readRawAt(raf, offset);
        return resolveRaw(raf, raw, lookup, depth);
    }

    private VcsObject resolveRaw(RandomAccessFile raf, Raw raw, ObjectLookup lookup, int depth) throws IOException{
        if(raw.type >= 1 && raw.type <= 4){
            return new VcsObject(raw.type, raw.data);
        }
        VcsObject base;
        if(raw.type == 6){
            if(raw.baseOffset < 12 || raw.baseOffset >= raw.startOffset){
                throw new VcsException("OFS_DELTA 基础偏移非法");
            }
            base = resolve(raf, raw.baseOffset, lookup, depth + 1);
        }else if(raw.type == 7){
            long local = raw.baseOid == null ? -1 : index.offsetOf(raw.baseOid);
            if(local >= 0 && local != raw.startOffset){
                base = resolve(raf, local, lookup, depth + 1);
            }else if(lookup != null){
                base = lookup.read(raw.baseOid);
            }else{
                throw new VcsException("REF_DELTA 缺少基础对象 " + raw.baseOid);
            }
        }else{
            throw new VcsException("未知 pack 对象类型 " + raw.type);
        }
        byte[] result = applyDelta(base.data, raw.data);
        return new VcsObject(base.type, result);
    }

    /** 从 pack 的 offset 处读取对象头与解压数据（delta 不还原）。 */
    public static Raw readRawAt(RandomAccessFile raf, long offset) throws IOException{
        raf.seek(offset);
        Raw raw = new Raw();
        raw.startOffset = offset;
        int c = raf.read();
        if(c < 0) throw new VcsException("pack 对象被截断");
        raw.type = (c >>> 4) & 7;
        long size = c & 0x0f;
        int shift = 4;
        while((c & 0x80) != 0){
            c = raf.read();
            if(c < 0) throw new VcsException("pack 对象头被截断");
            size |= ((long)(c & 0x7f)) << shift;
            shift += 7;
            if(shift > 62) throw new VcsException("pack 对象长度非法");
        }
        if(raw.type == 6){
            c = raf.read();
            if(c < 0) throw new VcsException("OFS_DELTA 偏移被截断");
            long off = c & 0x7f;
            while((c & 0x80) != 0){
                c = raf.read();
                if(c < 0) throw new VcsException("OFS_DELTA 偏移被截断");
                off = ((off + 1) << 7) | (c & 0x7f);
                if(off < 0 || off > MAX_OBJECT_SIZE * 16L) throw new VcsException("OFS_DELTA 偏移过大");
            }
            raw.baseOffset = offset - off;
        }else if(raw.type == 7){
            byte[] base = new byte[VcsHash.RAW_LEN];
            raf.readFully(base);
            raw.baseOid = VcsHash.hex(base);
        }else if(raw.type < 1 || raw.type > 4){
            throw new VcsException("未知 pack 对象类型 " + raw.type);
        }
        if(size < 0 || size > MAX_OBJECT_SIZE){
            throw new VcsException("pack 对象解压后超过上限 " + MAX_OBJECT_SIZE + " 字节");
        }
        raw.dataStart = raf.getFilePointer();
        InflateResult inf = inflate(raf, raw.dataStart, (int)size);
        raw.data = inf.data;
        raw.endOffset = raw.dataStart + inf.consumed;
        return raw;
    }

    private static InflateResult inflate(RandomAccessFile raf, long start, int expectedSize) throws IOException{
        raf.seek(start);
        Inflater inf = new Inflater();
        byte[] in = new byte[8192];
        byte[] out = new byte[expectedSize];
        long readFromFile = 0;
        int outPos = 0;
        try{
            while(outPos < expectedSize){
                if(inf.needsInput()){
                    int n = raf.read(in);
                    if(n <= 0) throw new VcsException("pack 压缩数据被截断");
                    inf.setInput(in, 0, n);
                    readFromFile += n;
                }
                int k = inf.inflate(out, outPos, expectedSize - outPos);
                if(k > 0){
                    outPos += k;
                    continue;
                }
                if(inf.finished()) throw new VcsException("pack 对象实际长度小于声明");
                if(inf.needsDictionary()) throw new VcsException("pack 使用了不支持的 zlib 字典");
                if(!inf.needsInput()) throw new VcsException("zlib 解压停滞");
            }
            byte[] probe = new byte[1];
            while(!inf.finished()){
                if(inf.needsInput()){
                    int n = raf.read(in);
                    if(n <= 0) throw new VcsException("pack 压缩数据被截断");
                    inf.setInput(in, 0, n);
                    readFromFile += n;
                }
                int k = inf.inflate(probe, 0, 1);
                if(k > 0) throw new VcsException("pack 对象实际长度大于声明");
                if(inf.needsDictionary()) throw new VcsException("pack 使用了不支持的 zlib 字典");
                if(!inf.needsInput() && k == 0 && !inf.finished()) throw new VcsException("zlib 解压停滞");
            }
            InflateResult result = new InflateResult();
            result.data = out;
            result.consumed = readFromFile - inf.getRemaining();
            if(result.consumed <= 0) throw new VcsException("pack 压缩数据长度非法");
            return result;
        }catch(DataFormatException e){
            throw new VcsException("pack 数据损坏: " + e.getMessage());
        }finally{
            inf.end();
        }
    }

    /** 把 delta 指令应用到基础对象内容上。 */
    public static byte[] applyDelta(byte[] base, byte[] delta){
        int[] pos = {0};
        long baseSize = readDeltaVarint(delta, pos);
        if(baseSize != base.length){
            throw new VcsException("delta 基础对象长度不匹配: 期望 " + baseSize + " 实际 " + base.length);
        }
        long resultSize = readDeltaVarint(delta, pos);
        if(resultSize < 0 || resultSize > MAX_OBJECT_SIZE){
            throw new VcsException("delta 结果超过上限 " + MAX_OBJECT_SIZE + " 字节");
        }
        byte[] out = new byte[(int)resultSize];
        int outPos = 0;
        while(pos[0] < delta.length){
            int cmd = delta[pos[0]++] & 0xff;
            if((cmd & 0x80) != 0){
                long cpOff = 0;
                long cpSize = 0;
                if((cmd & 0x01) != 0) cpOff |= readDeltaByte(delta, pos);
                if((cmd & 0x02) != 0) cpOff |= readDeltaByte(delta, pos) << 8;
                if((cmd & 0x04) != 0) cpOff |= readDeltaByte(delta, pos) << 16;
                if((cmd & 0x08) != 0) cpOff |= readDeltaByte(delta, pos) << 24;
                if((cmd & 0x10) != 0) cpSize |= readDeltaByte(delta, pos);
                if((cmd & 0x20) != 0) cpSize |= readDeltaByte(delta, pos) << 8;
                if((cmd & 0x40) != 0) cpSize |= readDeltaByte(delta, pos) << 16;
                if(cpSize == 0) cpSize = 0x10000;
                if(cpOff < 0 || cpSize < 0 || cpOff + cpSize > base.length){
                    throw new VcsException("delta 复制区间越界");
                }
                if(outPos + cpSize > out.length) throw new VcsException("delta 结果超出声明长度");
                System.arraycopy(base, (int)cpOff, out, outPos, (int)cpSize);
                outPos += (int)cpSize;
            }else if(cmd != 0){
                if(pos[0] + cmd > delta.length || outPos + cmd > out.length){
                    throw new VcsException("delta 插入区间越界");
                }
                System.arraycopy(delta, pos[0], out, outPos, cmd);
                pos[0] += cmd;
                outPos += cmd;
            }else{
                throw new VcsException("delta 指令为 0，非法");
            }
        }
        if(outPos != out.length) throw new VcsException("delta 结果长度与声明不符");
        return out;
    }

    private static int readDeltaByte(byte[] d, int[] pos){
        if(pos[0] >= d.length) throw new VcsException("delta 指令被截断");
        return d[pos[0]++] & 0xff;
    }

    private static long readDeltaVarint(byte[] d, int[] pos){
        long v = 0;
        int shift = 0;
        int c;
        do{
            if(pos[0] >= d.length) throw new VcsException("delta 头部被截断");
            c = d[pos[0]++] & 0xff;
            v |= (long)(c & 0x7f) << shift;
            shift += 7;
            if(shift > 63) throw new VcsException("delta 变长整数过大");
        }while((c & 0x80) != 0);
        return v;
    }
}