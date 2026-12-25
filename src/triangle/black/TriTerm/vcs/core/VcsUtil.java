package triangle.black.TriTerm.vcs.core;

import java.nio.charset.Charset;

import triangle.black.TriTerm.vcs.VcsException;

/** TriVCS 公共的小工具：UTF-8 常量与仓库名/分支/路径校验。 */
public final class VcsUtil{

    public static final Charset UTF8 = Charset.forName("UTF-8");

    private VcsUtil(){
    }

    public static byte[] utf8(String s){
        return s.getBytes(UTF8);
    }

    public static String str(byte[] bytes){
        return new String(bytes, UTF8);
    }

    public static String str(byte[] bytes, int off, int len){
        return new String(bytes, off, len, UTF8);
    }

    /** 仓库名只允许小写字母、数字、下划线、横线与点，且不能以点开头或包含 ".."。 */
    public static boolean validRepoName(String name){
        if(name == null || name.isEmpty() || name.length() > 48) return false;
        if(name.charAt(0) == '.' || name.contains("..")) return false;
        for(int i = 0; i < name.length(); i++){
            char c = name.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                || c == '_' || c == '-' || c == '.';
            if(!ok) return false;
        }
        return true;
    }

    /** 分支名允许字母、数字与 . _ - /，禁止 ".."、反斜杠、空白与以 / 或 . 开头结尾。 */
    public static boolean validBranch(String branch){
        if(branch == null || branch.isEmpty() || branch.length() > 128) return false;
        if(branch.startsWith("/") || branch.endsWith("/") || branch.startsWith(".") || branch.endsWith(".")) return false;
        if(branch.contains("..") || branch.contains("//") || branch.contains("\\")) return false;
        for(int i = 0; i < branch.length(); i++){
            char c = branch.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                || c == '.' || c == '_' || c == '-' || c == '/';
            if(!ok) return false;
        }
        return true;
    }

    /** 只接受 https 远端地址，且不允许空白、控制符或内嵌用户名密码。 */
    public static boolean validHttpsRemote(String url){
        if(url == null || url.trim().length() != url.length()) return false;
        if(!url.startsWith("https://")) return false;
        if(url.length() > 300) return false;
        for(int i = 0; i < url.length(); i++){
            char c = url.charAt(i);
            if(c <= ' ' || c == '"' || c == '\\') return false;
        }
        String rest = url.substring("https://".length());
        int slash = rest.indexOf('/');
        String hostPart = slash < 0 ? rest : rest.substring(0, slash);
        // 禁止 user:pass@host 这类内嵌凭证
        return hostPart.length() > 0 && !hostPart.contains("@");
    }

    /** tree 中的相对路径：非空、非绝对路径、无反斜杠与 NUL、无 . 或 .. 段。 */
    public static boolean validTreePath(String path){
        if(path == null || path.isEmpty()) return false;
        if(path.startsWith("/") || path.endsWith("/") || path.contains("\\")) return false;
        for(int i = 0; i < path.length(); i++){
            if(path.charAt(i) == 0) return false;
        }
        int start = 0;
        for(int i = 0; i <= path.length(); i++){
            if(i == path.length() || path.charAt(i) == '/'){
                int len = i - start;
                if(len == 0) return false;
                if(len == 1 && path.charAt(start) == '.') return false;
                if(len == 2 && path.charAt(start) == '.' && path.charAt(start + 1) == '.') return false;
                start = i + 1;
            }
        }
        return true;
    }

    public static void check(boolean condition, String message){
        if(!condition) throw new VcsException(message);
    }
}