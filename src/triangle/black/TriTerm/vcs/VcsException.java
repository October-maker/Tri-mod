package triangle.black.TriTerm.vcs;

/** TriVCS 统一异常：网络错误、协议错误、仓库损坏与权限拒绝都抛这一种。 */
public class VcsException extends RuntimeException{

    public VcsException(String message){
        super(message);
    }

    public VcsException(String message, Throwable cause){
        super(message, cause);
    }
}