package triangle.black.TriTerm.vcs.access;

import triangle.black.TriTerm.TriTermSession;

/**
 * TriVCS 操作主体：交互终端会话（root 或普通用户），或系统服务账号（如 {@code trivcs}）。
 * 字段在构造时快照，可安全地交给后台线程使用。
 */
public final class VcsPrincipal{

    /** Tmail 同步服务账号（与 TriTermOwner 中的系统用户对应）。 */
    public static final String SERVICE_TRIVCS = "trivcs";

    private final String name;
    private final boolean root;
    private final boolean service;
    private final TriTermSession session;

    private VcsPrincipal(String name, boolean root, boolean service, TriTermSession session){
        this.name = name == null ? "" : name;
        this.root = root;
        this.service = service;
        this.session = session;
    }

    public static VcsPrincipal ofSession(TriTermSession session){
        if(session == null) return new VcsPrincipal("", false, false, null);
        return new VcsPrincipal(session.user, session.isRoot(), false, session);
    }

    public static VcsPrincipal service(String serviceName){
        return new VcsPrincipal(serviceName, false, true, null);
    }

    public String name(){
        return name;
    }

    public boolean isRoot(){
        return root;
    }

    public boolean isService(){
        return service;
    }

    public boolean isService(String serviceName){
        return service && name.equals(serviceName);
    }

    public boolean isSession(){
        return session != null;
    }

    public TriTermSession session(){
        return session;
    }
}