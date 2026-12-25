package triangle.black.TriTerm.vcs;

import java.util.List;

import triangle.black.TriTerm.vcs.access.VcsPrincipal;

/** TriVCS 后端抽象：内置 TriVCS 实现与系统 git 实现共用同一组受策略保护的入口。 */
public interface VcsBackend{

    /** 稳定标识：{@code tri} 或 {@code system}。 */
    String id();

    /** 界面展示名。 */
    String displayName();

    boolean isAvailable();

    /** 不可用原因；可用时返回空串。 */
    String unavailableReason();

    /** 版本描述；不可用时为空串。 */
    String version();

    /** 数据目录或可执行文件位置。 */
    String location();

    /** 拉取并把分支指向远端 tip（内部处理首次初始化）。 */
    VcsEngine.PullResult pull(VcsPrincipal actor, VcsRemote remote, long maxPackBytes, VcsEngine.Progress progress);

    /** 列出当前 HEAD 下 prefix 目录里的全部文件（仓库相对路径）。 */
    List<String> list(VcsPrincipal actor, String repoName, String prefix);

    /** 读取仓库相对路径 path 的原始字节；不存在返回 null。 */
    byte[] readBytes(VcsPrincipal actor, String repoName, String path);

    /** 当前 HEAD 提交 id；尚未拉取返回 null。 */
    String headOid(VcsPrincipal actor, String repoName);
}