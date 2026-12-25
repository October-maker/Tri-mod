package triangle.black.TriTerm.vcs.net;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

import triangle.black.TriTerm.vcs.VcsException;

/** pkt-line 分帧的读写。 */
public final class PktLine{

    public static final int MAX_PACKET = 65520;
    public static final int MAX_PAYLOAD = MAX_PACKET - 4;

    public static final int DATA = 0;
    public static final int FLUSH = 1;
    public static final int DELIM = 2;
    public static final int RESPONSE_END = 3;

    public static final class Packet{
        public final int kind;
        public final byte[] data;

        Packet(int kind, byte[] data){
            this.kind = kind;
            this.data = data;
        }

        public boolean isData(){
            return kind == DATA;
        }

        public String text(){
            return triangle.black.TriTerm.vcs.core.VcsUtil.str(data);
        }
    }

    private PktLine(){
    }

    /** 读一个包；流在包边界处直接结束时返回 null。 */
    public static Packet read(InputStream in) throws IOException{
        int h0 = in.read();
        if(h0 < 0) return null;
        int h1 = in.read();
        int h2 = in.read();
        int h3 = in.read();
        if(h1 < 0 || h2 < 0 || h3 < 0) throw new VcsException("pkt-line 头部被截断");
        int len = (hex(h0) << 12) | (hex(h1) << 8) | (hex(h2) << 4) | hex(h3);
        if(len == 0) return new Packet(FLUSH, new byte[0]);
        if(len == 1) return new Packet(DELIM, new byte[0]);
        if(len == 2) return new Packet(RESPONSE_END, new byte[0]);
        if(len < 4 || len > MAX_PACKET) throw new VcsException("pkt-line 长度非法: " + len);
        byte[] data = new byte[len - 4];
        int done = 0;
        while(done < data.length){
            int n = in.read(data, done, data.length - done);
            if(n < 0) throw new VcsException("pkt-line 数据被截断");
            done += n;
        }
        return new Packet(DATA, data);
    }

    private static int hex(int c){
        if(c >= '0' && c <= '9') return c - '0';
        if(c >= 'a' && c <= 'f') return c - 'a' + 10;
        if(c >= 'A' && c <= 'F') return c - 'A' + 10;
        throw new VcsException("pkt-line 长度不是十六进制");
    }

    public static void write(OutputStream out, String line) throws IOException{
        writeBytes(out, line.getBytes(triangle.black.TriTerm.vcs.core.VcsUtil.UTF8));
    }

    public static void writeBytes(OutputStream out, byte[] payload) throws IOException{
        if(payload.length > MAX_PAYLOAD) throw new VcsException("pkt-line 负载过长: " + payload.length);
        int len = payload.length + 4;
        out.write("0123456789abcdef".charAt((len >>> 12) & 0xf));
        out.write("0123456789abcdef".charAt((len >>> 8) & 0xf));
        out.write("0123456789abcdef".charAt((len >>> 4) & 0xf));
        out.write("0123456789abcdef".charAt(len & 0xf));
        out.write(payload);
    }

    public static void writeFlush(OutputStream out) throws IOException{
        out.write('0');
        out.write('0');
        out.write('0');
        out.write('0');
    }

    public static void writeDelim(OutputStream out) throws IOException{
        out.write('0');
        out.write('0');
        out.write('0');
        out.write('1');
    }
}