package triangle.black.TriTerm.vcs.core;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import triangle.black.TriTerm.vcs.VcsException;

/** SHA-1 与十六进制 oid 的互转；对象哈希 = SHA1("type size\0" + content)。 */
public final class VcsHash {

    public static final int RAW_LEN = 20;
    public static final int HEX_LEN = 40;

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private VcsHash(){
    }

    public static MessageDigest sha1(){
        try{
            return MessageDigest.getInstance("SHA-1");
        }catch(NoSuchAlgorithmException e){
            throw new VcsException("当前运行环境不支持 SHA-1", e);
        }
    }

    public static String hex(byte[] raw){
        if(raw == null) return null;
        char[] out = new char[raw.length * 2];
        for(int i = 0; i < raw.length; i++){
            int v = raw[i] & 0xff;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0f];
        }
        return new String(out);
    }

    public static byte[] parse(String hex){
        if(!isHex(hex)) throw new VcsException("非法对象 id: " + hex);
        byte[] out = new byte[hex.length() / 2];
        for(int i = 0; i < out.length; i++){
            out[i] = (byte)((hexVal(hex.charAt(i * 2)) << 4) | hexVal(hex.charAt(i * 2 + 1)));
        }
        return out;
    }

    private static int hexVal(char c){
        if(c >= '0' && c <= '9') return c - '0';
        if(c >= 'a' && c <= 'f') return c - 'a' + 10;
        if(c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    }

    public static boolean isHex(String s){
        if(s == null || s.length() != HEX_LEN) return false;
        for(int i = 0; i < s.length(); i++){
            if(hexVal(s.charAt(i)) < 0) return false;
        }
        return true;
    }

    /** 规范化 40 位小写 hex；不合法返回 null。 */
    public static String normalize(String s){
        if(s == null) return null;
        String t = s.trim().toLowerCase(java.util.Locale.ROOT);
        return isHex(t) ? t : null;
    }

    public static String hashObject(int type, byte[] data){
        MessageDigest md = sha1();
        byte[] header = VcsUtil.utf8(VcsObject.typeName(type) + " " + data.length + "\0");
        md.update(header);
        md.update(data);
        return hex(md.digest());
    }

    public static byte[] sha1(byte[] data){
        return sha1().digest(data);
    }

    /** 把一段字节的 SHA-1 摘要继续写入现有 digest（用于分块校验）。 */
    public static byte[] digest(MessageDigest md){
        return md.digest();
    }

    /** 比较两个 20 字节 oid 的无符号大小（用于 idx 排序）。 */
    public static int compare(byte[] a, byte[] b){
        int n = Math.min(a.length, b.length);
        for(int i = 0; i < n; i++){
            int x = a[i] & 0xff, y = b[i] & 0xff;
            if(x != y) return x < y ? -1 : 1;
        }
        return a.length - b.length;
    }

    public static int compareHex(String a, String b){
        return compare(parse(a), parse(b));
    }
}