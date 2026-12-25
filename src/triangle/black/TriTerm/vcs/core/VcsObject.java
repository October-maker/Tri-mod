package triangle.black.TriTerm.vcs.core;

import java.util.ArrayList;
import java.util.List;

import triangle.black.TriTerm.vcs.VcsException;

/** 版本库对象（commit/tree/blob/tag）以及 tree、commit 内容的解析。 */
public final class VcsObject {

    public static final int COMMIT = 1;
    public static final int TREE = 2;
    public static final int BLOB = 3;
    public static final int TAG = 4;

    public final int type;
    public final byte[] data;

    public VcsObject(int type, byte[] data){
        this.type = type;
        this.data = data == null ? new byte[0] : data;
    }

    public static String typeName(int type){
        switch(type){
            case COMMIT: return "commit";
            case TREE: return "tree";
            case BLOB: return "blob";
            case TAG: return "tag";
            default: return "unknown";
        }
    }

    public static int typeFromName(String name){
        if("commit".equals(name)) return COMMIT;
        if("tree".equals(name)) return TREE;
        if("blob".equals(name)) return BLOB;
        if("tag".equals(name)) return TAG;
        throw new VcsException("未知对象类型: " + name);
    }

    /** tree 的一行：模式、名字与对象 id。 */
    public static final class TreeEntry{
        public final int mode;
        public final String name;
        public final String oid;

        public TreeEntry(int mode, String name, String oid){
            this.mode = mode;
            this.name = name;
            this.oid = oid;
        }

        public boolean isDir(){
            return (mode & 0170000) == 0040000;
        }

        public boolean isSymlink(){
            return (mode & 0170000) == 0120000;
        }

        public boolean isCommitLink(){
            return (mode & 0170000) == 0160000;
        }

        public boolean isRegular(){
            return (mode & 0170000) == 0100000;
        }
    }

    public static List<TreeEntry> parseTree(byte[] data){
        List<TreeEntry> out = new ArrayList<>();
        int i = 0;
        while(i < data.length){
            int sp = -1;
            for(int j = i; j < data.length && j - i <= 8; j++){
                if(data[j] == ' '){
                    sp = j;
                    break;
                }
            }
            if(sp <= i) throw new VcsException("tree 条目缺少模式");
            int mode = 0;
            for(int j = i; j < sp; j++){
                int c = data[j];
                if(c < '0' || c > '7') throw new VcsException("tree 条目模式非法");
                mode = (mode << 3) | (c - '0');
            }
            int nul = -1;
            for(int j = sp + 1; j < data.length; j++){
                if(data[j] == 0){
                    nul = j;
                    break;
                }
            }
            if(nul < 0 || nul == sp + 1) throw new VcsException("tree 条目名字非法");
            String name = VcsUtil.str(data, sp + 1, nul - (sp + 1));
            validateEntryName(name);
            if(nul + 1 + VcsHash.RAW_LEN > data.length) throw new VcsException("tree 条目对象 id 被截断");
            byte[] raw = new byte[VcsHash.RAW_LEN];
            System.arraycopy(data, nul + 1, raw, 0, VcsHash.RAW_LEN);
            out.add(new TreeEntry(mode, name, VcsHash.hex(raw)));
            i = nul + 1 + VcsHash.RAW_LEN;
        }
        return out;
    }

    private static void validateEntryName(String name){
        if(name.isEmpty() || ".".equals(name) || "..".equals(name)) throw new VcsException("tree 条目名字非法: " + name);
        if(name.indexOf('/') >= 0 || name.indexOf('\\') >= 0 || name.indexOf('\0') >= 0){
            throw new VcsException("tree 条目名字含非法字符: " + name);
        }
    }

    /** 解析 commit 对象中的 tree id。 */
    public static String parseCommitTree(byte[] data){
        String tree = headerValue(data, "tree ");
        if(tree == null || !VcsHash.isHex(tree)) throw new VcsException("commit 缺少合法的 tree 行");
        return tree;
    }

    /** 解析 commit 对象的父提交 id 列表（可能为空）。 */
    public static List<String> parseCommitParents(byte[] data){
        List<String> out = new ArrayList<>();
        int i = 0;
        while(i < data.length){
            int nl = indexOf(data, (byte)'\n', i);
            if(nl < 0) nl = data.length;
            if(nl == i) break;
            if(startsWith(data, i, nl, "parent ")){
                String v = VcsUtil.str(data, i + 7, nl - i - 7).trim();
                if(!VcsHash.isHex(v)) throw new VcsException("commit 的 parent 非法");
                out.add(v);
            }else if(startsWith(data, i, nl, "tree ") || startsWith(data, i, nl, "author ")
                || startsWith(data, i, nl, "committer ") || startsWith(data, i, nl, "gpgsig ")
                || startsWith(data, i, nl, "encoding ") || startsWith(data, i, nl, "mergetag ")){
                // 其他头部忽略
            }else{
                // 多行头（gpgsig 等）或正文：遇到空行就结束头部
                break;
            }
            i = nl + 1;
            // 跳过续行（以空格开头）
            while(i < data.length && data[i] == ' '){
                int next = indexOf(data, (byte)'\n', i);
                i = next < 0 ? data.length : next + 1;
            }
        }
        return out;
    }

    private static String headerValue(byte[] data, String prefix){
        int i = 0;
        while(i < data.length){
            int nl = indexOf(data, (byte)'\n', i);
            if(nl < 0) nl = data.length;
            if(nl == i) break;
            if(startsWith(data, i, nl, prefix)){
                return VcsUtil.str(data, i + prefix.length(), nl - i - prefix.length()).trim();
            }
            i = nl + 1;
        }
        return null;
    }

    private static boolean startsWith(byte[] data, int from, int to, String prefix){
        if(to - from < prefix.length()) return false;
        for(int i = 0; i < prefix.length(); i++){
            if(data[from + i] != (byte)prefix.charAt(i)) return false;
        }
        return true;
    }

    private static int indexOf(byte[] data, byte b, int from){
        for(int i = from; i < data.length; i++){
            if(data[i] == b) return i;
        }
        return -1;
    }
}