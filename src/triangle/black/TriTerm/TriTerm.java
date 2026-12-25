package triangle.black.TriTerm;

import arc.Core;
import arc.Events;
import arc.struct.Seq;
import arc.util.Time;
import mindustry.Vars;
import mindustry.game.EventType.BlockBuildEndEvent;
import mindustry.game.EventType.BlockDestroyEvent;
import mindustry.game.EventType.ClientLoadEvent;
import mindustry.game.EventType.Trigger;
import mindustry.game.EventType.WorldLoadEvent;
import triangle.black.TriDebugMode;
import triangle.black.TriTerm.vcs.core.VcsHash;
import triangle.black.TriTerm.vcs.core.VcsObject;

/**
 * TriTerm 的入口与全局状态。
 *
 * <p>Linux 风格的自动登录终端：调试模式登录 {@code TriSelf}（root），
 * 默认模式登录玩家多人名称（未设置时为 {@code someone}）。两种模式都没有密码或登录提示。
 * 终端开关是原生 KeyBind（默认 F7，备份 Ctrl+Alt+F8），在「设置 → 控制」的 TriTerm 分组里改键；
 * {@code @} 抓取也是原生绑定（默认 Ctrl+Alt+鼠标左键）。Ctrl+Alt+左键由输入处理器抢先消费，
 * 把光标下的方块、单位、地块或 UI 存为 {@code @} 引用，原生游戏收不到这次点击。
 * 终端在游戏内外都可打开，写操作仍只在调试模式 + root 下允许。
 */
public class TriTerm{

    /** 时间倍率（{@code /sys/timescale}）。 */
    public static float timescale = 1f;

    private static TriTermWindow window;
    private static boolean initialized = false;
    private static boolean clearRequested = false;
    private static boolean closeRequested = false;

    private TriTerm(){}

    public static void init(){
        if(initialized) return;
        initialized = true;
        // v1.2.1：移除旧版可关闭自动登录 / root 密码设置，终端始终自动登录。
        Core.settings.remove("tri.term.autoLogin");
        Core.settings.remove("tri.term.password");
        // v1.3：热键全部改为原生 KeyBind，旧版字符串热键设置键一律弃用并清除。
        Core.settings.remove("tri.term.hotkey");
        Core.settings.remove("tri.term.hotkeyModifier");
        Core.settings.remove("tri.term.hotkeyRef");
        Core.settings.remove("tri.term.hotkeyOpen");
        TriTermKeybinds.init();
        TriTermRef.registerInput();
        Events.run(Trigger.update, TriTerm::update);
        Events.on(ClientLoadEvent.class, e -> {
            TriTermRef.registerInput();
            TriTermAcl.init();
            TriLoadDialog.install();
        });
        Events.on(WorldLoadEvent.class, e -> {
            TriTermRef.registerInput();
            TriTermAcl.onWorldLoad();
        });
        Events.on(BlockBuildEndEvent.class, e -> {
            if(!e.breaking && e.tile != null && e.tile.build != null){
                TriTermAcl.noteBuild(e.tile.build);
            }
        });
        Events.on(BlockDestroyEvent.class, e -> {
            if(e.tile != null && e.tile.build != null){
                TriTermAcl.forgetBuild(e.tile.build);
            }
        });
        // 开发自检：-Dtri.term.test=true 时启动后直接打开终端，便于无键鼠验证 UI
        if(Boolean.getBoolean("tri.term.test")){
            Events.on(ClientLoadEvent.class, e -> {
                // 无键鼠自检：跑一遍核心命令，确认解析/调度/虚拟文件系统可用
                TriTermSession test = new TriTermSession();
                test.setUser(TriTermSession.ROOT_USER);
                arc.util.Log.info("[TriTermTest] binds @ | @ | @ | inputRegistered=@",
                    TriTermKeybinds.describe(TriTermKeybinds.toggle),
                    TriTermKeybinds.describe(TriTermKeybinds.pick),
                    TriTermKeybinds.describe(TriTermKeybinds.backup),
                    TriTermRef.inputRegistered());
                // 自检地图：在菜单背景上放一个传送带，验证 /dev/buildings 的属性读写与 ACL。
                String coord = placeTestBuilding();
                String path = coord.equals("none") ? "/dev/buildings/0,0" : "/dev/buildings/" + coord;
                String worldPath = path.replace("/dev/buildings/", "/world/buildings/");
                TriTermRef.Pick pickProbe = TriTermRef.pickOf(path);
                String devPath = pickProbe == null || pickProbe.devPath.isEmpty()
                    ? "mindustry.content.Blocks#conveyor" : pickProbe.devPath;
                arc.util.Log.info("[TriTermTest] pick world=@ vfs=@ dev=@ text=@",
                    pickProbe == null ? "" : pickProbe.worldPath,
                    pickProbe == null ? "" : pickProbe.vfsRoot,
                    pickProbe == null ? "" : pickProbe.devPath,
                    pickProbe == null ? "" : pickProbe.text(true).replace("\n", " | "));
                arc.scene.Element table = firstTable();
                String uiTable = table == null ? "/ui/hud" : TriTermUiTree.pathOf(table);
                Seq<String> cmds = Seq.with(
                    "help", "uname -a", "id", "uptime", "env", "sysctl",
                    "ls " + worldPath + "/self", "cat " + worldPath + "/self/health", "stat " + worldPath,
                    "ls " + devPath, "cat " + devPath + "/name", "stat " + devPath,
                    "echo 1 > " + devPath + "/health",
                    "ls /", "ls /proc", "ls /proc/sys/tri", "ls /ui", "cat /world/width", "cat /world/height",
                    "cat /proc/sys/tri/wave", "cat /proc/tri/entities", "cat /etc/passwd",
                    "pwd", "cd /dev", "pwd", "stat /world/0,0",
                    "find /world -type b", "find /content -name *conveyor*",
                    "grep -i wave /proc/sys/tri/wave",
                    "ls " + uiTable, "ls -l " + uiTable, "ls " + uiTable + "/cells", "cat " + uiTable + "/cells/0,0",
                    "cat /ui/hud", "stat /ui/hud", "ls /ui/hud/0",
                    "echo 1.0 > /proc/sys/tri/timescale",
                    "echo nope > /etc/group",
                    "echo hello", "history", "journalctl -n 3", "pgrep conveyor",
                    "systemctl status tri-wave.service", "getfacl /dev/buildings",
                    "ls -l /dev/buildings", "ls " + path,
                    "@ " + path, "@", "cat @/health", "ls @",
                    "echo 0.5 > @/health", "cat @/health", "chmod u+w @",
                    "@ " + worldPath, "@ -p", "ls @/self", "cat /proc/tri/ref",
                    "@ " + uiTable, "ls @", "@ -p", "@ -c", "@",
                    "cat " + path + "/health", "echo 100 > " + path + "/health",
                    "echo --raw 99999 > " + path + "/health", "yes",
                    "chmod u+w " + path, "chmod u:someone+rwx " + path, "getfacl " + path,
                    "setfacl -m u:someone:rw " + path, "getfacl " + path,
                    "chmod u+x /dev/buildings", "chmod 755 /dev/buildings", "sudo ls /",
                    "tri --version", "pacman",
                    "vcs", "vcs help", "vcs list", "vcs test", "git help", "git clone", "grep trivcs /etc/passwd"
                );
                for(String cmd : cmds){
                    TriTermDispatch.Result r = TriTermDispatch.exec(test, cmd);
                    String out = r.output == null ? "" : r.output.replace("\n", " | ");
                    if(out.length() > 220) out = out.substring(0, 220) + "...";
                    arc.util.Log.info("[TriTermTest] @ -> @ : @", cmd, r.code, out);
                }
                try{
                    mindustry.game.Saves.SaveSlot probeSlot = null;
                    for(mindustry.game.Saves.SaveSlot s : Vars.control.saves.getSaveSlots()){
                        if(s.file != null && "0.msav".equals(s.file.name())){ probeSlot = s; break; }
                    }
                    if(probeSlot != null){
                        arc.files.Fi copy = Vars.saveDirectory.child("tri-rewrite-probe.msav");
                        arc.files.Fi out = Vars.saveDirectory.child("tri-rewrite-probe.out.msav");
                        if(copy.exists()) copy.delete();
                        if(out.exists()) out.delete();
                        probeSlot.file.copyTo(copy);
                        mindustry.io.SaveOptions opt = new mindustry.io.SaveOptions();
                        opt.extraTags = TriSaveInfo.rewriteTags();
                        String err = TriTermWorlds.rewrite(copy, out, opt);
                        boolean valid = err == null && mindustry.io.SaveIO.isSaveValid(out);
                        arc.util.Log.info("[TriTermTest] rewrite-probe err=@ valid=@ mods=@ savedTri=@",
                            err, valid, java.util.Arrays.toString(probeSlot.meta.mods), TriSaveInfo.savedVersion(probeSlot));
                        copy.delete();
                        out.delete();
                    }
                }catch(Throwable t){
                    arc.util.Log.warn("[TriTermTest] rewrite-probe failed: @", t.toString());
                }
                TriTermSession guest = new TriTermSession();
                TriTermDispatch.Result denied = TriTermDispatch.exec(guest, "echo 999 > /proc/sys/tri/wave");
                arc.util.Log.info("[TriTermTest] guest-write -> @ : @", denied.code,
                    denied.output == null ? "" : denied.output.replace("\n", " | "));

                TriTermSession someone = new TriTermSession();
                someone.setUser("someone");
                someone.teamOverride = mindustry.game.Team.blue;
                TriTermDispatch.exec(test, "setfacl -b " + path);
                TriTermDispatch.Result beforeAcl = TriTermDispatch.exec(someone, "echo false > " + path + "/enabled");
                arc.util.Log.info("[TriTermTest] someone-before-acl -> @ : @", beforeAcl.code,
                    beforeAcl.output == null ? "" : beforeAcl.output.replace("\n", " | "));
                TriTermDispatch.exec(test, "setfacl -m u:someone:rw " + path);
                TriTermDispatch.Result afterAcl = TriTermDispatch.exec(someone, "echo false > " + path + "/enabled");
                arc.util.Log.info("[TriTermTest] someone-rw -> @ : @", afterAcl.code,
                    afterAcl.output == null ? "" : afterAcl.output.replace("\n", " | "));
                TriTermDispatch.Result pullDenied = TriTermDispatch.exec(someone, "git pull tmail");
                arc.util.Log.info("[TriTermTest] someone-pull-denied -> @ : @", pullDenied.code,
                    pullDenied.output == null ? "" : pullDenied.output.replace("\n", " | "));
                TriTermDispatch.exec(test, "setfacl -m u:someone:rwx " + path);
                TriTermDispatch.Result afterAclX = TriTermDispatch.exec(someone, "echo false > " + path + "/enabled");
                arc.util.Log.info("[TriTermTest] someone-rwx -> @ : @", afterAclX.code,
                    afterAclX.output == null ? "" : afterAclX.output.replace("\n", " | "));
                arc.util.Log.info("[TriTermTest] legacy block=@ item=@ unit=@",
                    Vars.content.getByName(mindustry.ctype.ContentType.block, "三角三边技术-base"),
                    Vars.content.getByName(mindustry.ctype.ContentType.item, "三角三边技术-投影基质"),
                    Vars.content.getByName(mindustry.ctype.ContentType.unit, "三角三边技术-effectors"));
                runVfsSelfTest(path, uiTable);
                runVcsSelfTest();
                if(Boolean.getBoolean("tri.vcs.liveTest")){
                    Thread live = new Thread(() -> {
                        try{
                            triangle.black.TriTerm.vcs.access.VcsPrincipal svc =
                                triangle.black.TriTerm.vcs.access.VcsPrincipal.service(
                                    triangle.black.TriTerm.vcs.access.VcsPrincipal.SERVICE_TRIVCS);
                            long maxBytes = triangle.black.TriTerm.vcs.VcsBackends.maxPackBytes();
                            long t0 = System.currentTimeMillis();
                            arc.struct.Seq<triangle.black.TMail.TriMail> mails =
                                triangle.black.TMail.TriTmailRepo.syncAndLoad("tri", maxBytes);
                            StringBuilder keys = new StringBuilder();
                            for(triangle.black.TMail.TriMail m : mails){
                                if(keys.length() > 0) keys.append(',');
                                keys.append(m.key);
                            }
                            arc.util.Log.info("[VcsLiveTest] tri syncAndLoad mails=@ ms=@ keys=@",
                                mails.size, System.currentTimeMillis() - t0, keys);
                            if(Boolean.getBoolean("tri.vcs.liveSystemTest")
                                && triangle.black.TriTerm.vcs.VcsBackends.system().isAvailable()){
                                try{
                                    long t1 = System.currentTimeMillis();
                                    triangle.black.TriTerm.vcs.VcsEngine.PullResult sys =
                                        triangle.black.TriTerm.vcs.VcsBackends.system().pull(
                                            svc, triangle.black.TriTerm.vcs.VcsRemote.tmail(), maxBytes, null);
                                    arc.util.Log.info("[VcsLiveTest] system pull updated=@ files=@ msg=@ ms=@",
                                        sys.updated, sys.fileCount, sys.message, System.currentTimeMillis() - t1);
                                    long t2 = System.currentTimeMillis();
                                    arc.struct.Seq<triangle.black.TMail.TriMail> again =
                                        triangle.black.TMail.TriTmailRepo.syncAndLoad("tri", maxBytes);
                                    arc.util.Log.info("[VcsLiveTest] tri-after-system mails=@ ms=@",
                                        again.size, System.currentTimeMillis() - t2);
                                }catch(Throwable sysError){
                                    arc.util.Log.err("[VcsLiveTest] system step failed", sysError);
                                }
                            }
                            Core.app.post(() -> triangle.black.TMail.TriModInfo.refresh(true));
                            Thread.sleep(600);
                            long deadline = System.currentTimeMillis() + 90000;
                            while(triangle.black.TMail.TriModInfo.isRefreshing() && System.currentTimeMillis() < deadline){
                                Thread.sleep(100);
                            }
                            Thread.sleep(600);
                            int info = 0;
                            for(triangle.black.TMail.TriMail m : triangle.black.TMail.TriInbox.all()){
                                if(m.key != null && m.key.startsWith("modinfo-")) info++;
                            }
                            arc.util.Log.info("[VcsLiveTest] TriModInfo.refresh refreshing=@ infoMails=@",
                                triangle.black.TMail.TriModInfo.isRefreshing(), info);
                        }catch(Throwable liveError){
                            arc.util.Log.err("[VcsLiveTest] failed", liveError);
                        }
                    }, "VcsLiveTest");
                    live.setDaemon(true);
                    live.start();
                }
                ensureWindow();
                window.show();
                arc.util.Log.info("[TriTermTest] window user=@ root=@ visible=@ parentIsSceneRoot=@",
                    window.session.user, window.session.isRoot(), window.visible(),
                    window.rootElement().parent == Core.scene.root);
                try{
                    for(mindustry.ui.dialogs.SettingsMenuDialog.SettingsCategory category : Vars.ui.settings.getCategories()){
                        if(Core.bundle.get("triSettings").equals(category.name)){
                            category.builder.get(category.table);
                            category.table.rebuild();
                            arc.util.Log.info("[TriTermTest] settings tri cells=@", category.table.getCells().size);
                        }
                    }
                }catch(Throwable t){
                    arc.util.Log.err("[TriTermTest] settings tri failed", t);
                }
                if(Vars.ui.controls != null){
                    arc.util.Log.info("[TriTermTest] keybinds total=@ | @ | @",
                        arc.input.KeyBind.all.size,
                        TriTermKeybinds.describe(TriTermKeybinds.pick),
                        TriTermKeybinds.describe(TriTermKeybinds.backup));
                    window.hide();
                    Vars.ui.controls.show();
                    arc.util.Time.run(60f, () -> {
                        // 自检：在控制页搜索框键入 TriTerm，只留下 TriTerm 分组的三行按键绑定再截图。
                        // 该搜索框只监听键入事件，所以走场景的 keyTyped 而不是 setText。
                        arc.scene.ui.TextField search = findSearchField(Vars.ui.controls);
                        if(search != null && Core.scene != null){
                            search.setText("");
                            Core.scene.setKeyboardFocus(search);
                            for(char c : "TriTerm".toCharArray()){
                                Core.scene.keyTyped(c);
                            }
                            arc.scene.Element widget = findScrollWidget(Vars.ui.controls);
                            arc.util.Log.info("[TriTermTest] controls search rows=@",
                                widget instanceof arc.scene.Group ? ((arc.scene.Group)widget).getChildren().size : -1);
                        }
                        arc.util.Time.run(60f, () -> {
                            arc.util.ScreenUtils.saveScreenshot(new arc.files.Fi(
                                "C:/Users/Day19/AppData/Local/Doubao/User Data/Default/.doubao/agent_mode/workspace/.sessions/38459939519947778/agents/m_0cwr38WKvtc/binds-test.png"));
                            arc.util.Log.info("[TriTermTest] binds screenshot saved");
                        });
                    });
                }
            });
        }
    }

    /** v1.3 自检：双桶结构、ls 取值、MRF 层后缀、/worlds 活化。 */
    private static void runVfsSelfTest(String buildingPath, String uiTable){
        try{
            TriTermSession s = new TriTermSession();
            s.setUser(TriTermSession.ROOT_USER);
            arc.util.Log.info("[VfsTest] menu=@ world=@x@", Vars.state.isMenu(),
                Vars.world == null ? -1 : Vars.world.width(), Vars.world == null ? -1 : Vars.world.height());

            execVfs(s, "ls " + buildingPath);
            execVfs(s, "ls " + buildingPath + "/self");
            execVfs(s, "ls -la " + buildingPath + "/self");
            execVfs(s, "ls " + buildingPath + "/other");
            execVfs(s, "ls -la " + buildingPath + "/other");
            execVfs(s, "cat " + buildingPath + "/self/health");
            execVfs(s, "cat " + buildingPath + "/other/power");

            execVfs(s, "ls " + uiTable);
            execVfs(s, "ls " + uiTable + "/self");
            execVfs(s, "ls -la " + uiTable + "/self");
            execVfs(s, "ls " + uiTable + "/other");
            execVfs(s, "cat " + uiTable + "/self/rows");

            String mrf = placeStackedMrf();
            arc.util.Log.info("[VfsTest] mrf=@", mrf);
            if(!mrf.equals("none")){
                execVfs(s, "ls -la /dev/buildings/" + mrf + "/self");
                execVfs(s, "cat /dev/buildings/" + mrf + "/self/layers");
            }

            execVfs(s, "ls /worlds");
            execVfs(s, "ls /mnt");
            execVfs(s, "cat " + buildingPath + "/health");
            Seq<String> saves = TriTermWorlds.saveNames();
            arc.util.Log.info("[VfsTest] saves=@", saves);
            if(saves.size > 0){
                String save = saves.first();
                execVfs(s, "ls /worlds/" + save);
                execVfs(s, "cat /worlds/" + save + "/wave");
                execVfs(s, "cat /worlds/" + save + "/size");
                execVfs(s, "yes");
                execVfs(s, "ls -la /mnt/buildings");
                if(saves.size > 1){
                    String save2 = saves.get(1);
                    execVfs(s, "ls /worlds/" + save2 + "/buildings");
                    execVfs(s, "yes");
                    execVfs(s, "yes");
                    execVfs(s, "cat /worlds/" + save2 + "/size");
                }
                execVfs(s, "umount /mnt");
                execVfs(s, "cat /worlds/" + save + "/size");
            }
        }catch(Throwable t){
            arc.util.Log.err("[VfsTest] failed", t);
        }
    }

    private static void execVfs(TriTermSession session, String cmd){
        TriTermDispatch.Result r = TriTermDispatch.exec(session, cmd);
        String out = r.output == null ? "" : r.output.replace("\n", " | ");
        if(out.length() > 260) out = out.substring(0, 260) + "...";
        arc.util.Log.info("[VfsTest] @ -> @ : @", cmd, r.code, out);
    }

    /** 自检：TriVCS 离线用例（不联网）——权限矩阵、服务账号、delta 还原、对象哈希与仓库锁。 */
    private static void runVcsSelfTest(){
        try{
            TriTermSession root = new TriTermSession();
            root.setUser(TriTermSession.ROOT_USER);
            TriTermSession guest = new TriTermSession();
            guest.setUser("someone");
            triangle.black.TriTerm.vcs.access.VcsPrincipal pr = triangle.black.TriTerm.vcs.access.VcsPrincipal.ofSession(root);
            triangle.black.TriTerm.vcs.access.VcsPrincipal pg = triangle.black.TriTerm.vcs.access.VcsPrincipal.ofSession(guest);
            triangle.black.TriTerm.vcs.access.VcsPrincipal svc = triangle.black.TriTerm.vcs.access.VcsPrincipal.service(
                triangle.black.TriTerm.vcs.access.VcsPrincipal.SERVICE_TRIVCS);
            triangle.black.TriTerm.vcs.VcsRemote tmail = triangle.black.TriTerm.vcs.VcsRemote.tmail();
            triangle.black.TriTerm.vcs.access.VcsPolicy.requirePull(pr, tmail.repoName, tmail.url, tmail.branch);
            triangle.black.TriTerm.vcs.access.VcsPolicy.requirePull(svc, tmail.repoName, tmail.url, tmail.branch);
            triangle.black.TriTerm.vcs.access.VcsPolicy.requireRead(pg, tmail.repoName);
            triangle.black.TriTerm.vcs.access.VcsPolicy.requireRead(svc, tmail.repoName);

            String guestPull = "ALLOWED(bug)";
            try{
                triangle.black.TriTerm.vcs.access.VcsPolicy.requirePull(pg, tmail.repoName, tmail.url, tmail.branch);
            }catch(triangle.black.TriTerm.vcs.VcsException e){
                guestPull = e.getMessage();
            }
            arc.util.Log.info("[VcsTest] guest-manual-pull -> @", guestPull);

            String svcRemote = "ALLOWED(bug)";
            try{
                triangle.black.TriTerm.vcs.access.VcsPolicy.requireServicePull(svc, tmail.repoName, "https://example.com/x.git", tmail.branch);
            }catch(triangle.black.TriTerm.vcs.VcsException e){
                svcRemote = e.getMessage();
            }
            arc.util.Log.info("[VcsTest] service-other-remote -> @", svcRemote);

            String svcConsole = "ALLOWED(bug)";
            try{
                triangle.black.TriTerm.vcs.access.VcsPolicy.requireConsole(svc);
            }catch(triangle.black.TriTerm.vcs.VcsException e){
                svcConsole = e.getMessage();
            }
            arc.util.Log.info("[VcsTest] service-console -> @", svcConsole);

            String passwd = TriTermOwner.passwdLine(root, TriTermOwner.VCS_SERVICE_USER);
            arc.util.Log.info("[VcsTest] passwd -> @", passwd);
            String login = "ALLOWED(bug)";
            try{
                TriTermSession bad = new TriTermSession();
                bad.setUser(TriTermOwner.VCS_SERVICE_USER);
            }catch(IllegalArgumentException e){
                login = e.getMessage();
            }
            arc.util.Log.info("[VcsTest] service-login -> @", login);

            byte[] base = triangle.black.TriTerm.vcs.core.VcsUtil.utf8("hello world");
            byte[] delta = new byte[]{0x0b, 0x11, (byte)0x91, 0x00, 0x06, 0x06, 't', 'h', 'e', 'r', 'e', ' ',
                (byte)0x91, 0x06, 0x05};
            String applied = triangle.black.TriTerm.vcs.core.VcsUtil.str(
                triangle.black.TriTerm.vcs.core.PackReader.applyDelta(base, delta));
            arc.util.Log.info("[VcsTest] delta -> @ match=@", applied, "hello there world".equals(applied));

            String emptyBlob = VcsHash.hashObject(
                VcsObject.BLOB, new byte[0]);
            arc.util.Log.info("[VcsTest] empty-blob -> @ match=@", emptyBlob,
                "e69de29bb2d1d6434b8b29ae775ad8c2e48c5391".equals(emptyBlob));

            java.io.File lockFile = new java.io.File(System.getProperty("java.io.tmpdir", "."),
                "tri-vcs-selftest-" + System.nanoTime() + ".lock");
            triangle.black.TriTerm.vcs.core.RepoLock l1 = triangle.black.TriTerm.vcs.core.RepoLock.tryAcquire(lockFile);
            triangle.black.TriTerm.vcs.core.RepoLock l2 = triangle.black.TriTerm.vcs.core.RepoLock.tryAcquire(lockFile);
            arc.util.Log.info("[VcsTest] lock first=@ second=@ bothGet=@", l1 != null, l2 != null, l1 != null && l2 != null);
            if(l1 != null) l1.release();
            if(l2 != null) l2.release();
            lockFile.delete();

            arc.util.Log.info("[VcsTest] raw-support github=@ other=@",
                triangle.black.TriTerm.vcs.RawDeltaPull.supports("https://github.com/October-maker/Tri-mod.git"),
                triangle.black.TriTerm.vcs.RawDeltaPull.supports("https://example.com/x.git"));
            java.io.File stData = new java.io.File(System.getProperty("java.io.tmpdir", "."),
                "tri-vcs-selftest-" + System.nanoTime());
            try{
                java.io.File stRepo = new java.io.File(new java.io.File(stData, "repos"), "selftest");
                byte[] content = triangle.black.TriTerm.vcs.core.VcsUtil.utf8("raw delta blob 内容");
                String blobOid = VcsHash.hashObject(
                    VcsObject.BLOB, content);
                triangle.black.TriTerm.vcs.core.ObjectStore.writeLooseBlob(stData, stRepo, blobOid, content);
                triangle.black.TriTerm.vcs.core.ObjectStore stStore =
                    new triangle.black.TriTerm.vcs.core.ObjectStore(stRepo);
                byte[] back = stStore.readBlob(blobOid).data;
                java.util.List<triangle.black.TriTerm.vcs.core.ObjectStore.SnapshotFile> stFiles = new java.util.ArrayList<>();
                stFiles.add(new triangle.black.TriTerm.vcs.core.ObjectStore.SnapshotFile("tmail/a.txt", blobOid, 0100644));
                String snapHead = "0123456789012345678901234567890123456789";
                triangle.black.TriTerm.vcs.core.SnapshotIndex.write(stData, stRepo, "main", snapHead, stFiles);
                java.util.List<triangle.black.TriTerm.vcs.core.ObjectStore.SnapshotFile> rd =
                    triangle.black.TriTerm.vcs.core.SnapshotIndex.read(stRepo, "main", snapHead);
                boolean wrongHead = triangle.black.TriTerm.vcs.core.SnapshotIndex.read(
                    stRepo, "main", "1111111111111111111111111111111111111111") == null;
                arc.util.Log.info("[VcsTest] raw-loose-snapshot hashOk=@ roundtrip=@ wrongHeadRejected=@",
                    java.util.Arrays.equals(content, back),
                    rd != null && rd.size() == 1 && "tmail/a.txt".equals(rd.get(0).path), wrongHead);
            }finally{
                deleteRecursively(stData);
            }
        }catch(Throwable t){
            arc.util.Log.err("[VcsTest] failed", t);
        }
    }

    private static void deleteRecursively(java.io.File f){
        if(f == null || !f.exists()) return;
        if(f.isDirectory()){
            java.io.File[] kids = f.listFiles();
            if(kids != null){
                for(java.io.File k : kids) deleteRecursively(k);
            }
        }
        f.delete();
    }

    /** 自检用：放一个 MRF 堆叠体，返回坐标；找不到方块返回 none。 */
    private static String placeStackedMrf(){
        try{
            mindustry.world.Block pick = null;
            for(mindustry.world.Block b : Vars.content.blocks()){
                if(b instanceof triangle.black.MRFactory.StackedMultiRecipeFactory){
                    pick = b;
                    break;
                }
            }
            if(pick == null) return "none";
            for(int y = Vars.world.height() - 1; y >= 0; y--){
                for(int x = Vars.world.width() - 1; x >= 0; x--){
                    mindustry.world.Tile t = Vars.world.tile(x, y);
                    if(t != null && t.block() != null && t.block().isAir()){
                        t.setBlock(pick, mindustry.game.Team.sharded, 0);
                        return x + "," + y;
                    }
                }
            }
        }catch(Throwable t){
            arc.util.Log.err("[VfsTest] place mrf failed", t);
        }
        return "none";
    }

    /** 自检用：在界面树里找第一个输入框（控制页的搜索框）。 */
    private static arc.scene.ui.TextField findSearchField(arc.scene.Element root){
        if(root instanceof arc.scene.ui.TextField) return (arc.scene.ui.TextField)root;
        if(root instanceof arc.scene.Group){
            for(arc.scene.Element child : ((arc.scene.Group)root).getChildren()){
                arc.scene.ui.TextField found = findSearchField(child);
                if(found != null) return found;
            }
        }
        return null;
    }

    /** 自检用：找控制页滚动区里承载键位行的表。 */
    private static arc.scene.Element findScrollWidget(arc.scene.Element root){
        if(root instanceof arc.scene.ui.ScrollPane) return ((arc.scene.ui.ScrollPane)root).getWidget();
        if(root instanceof arc.scene.Group){
            for(arc.scene.Element child : ((arc.scene.Group)root).getChildren()){
                arc.scene.Element found = findScrollWidget(child);
                if(found != null) return found;
            }
        }
        return null;
    }

    /** 自检用：在菜单/测试世界里找一块空地放传送带，返回 "x,y"；失败返回 none。 */
    private static String placeTestBuilding(){
        try{
            int w = Math.min(Vars.world.width(), 30);
            int h = Math.min(Vars.world.height(), 30);
            for(int y = 0; y < h; y++){
                for(int x = 0; x < w; x++){
                    mindustry.world.Tile t = Vars.world.tile(x, y);
                    if(t != null && t.block() != null && t.block().isAir()){
                        t.setBlock(mindustry.content.Blocks.conveyor, mindustry.game.Team.sharded, 0);
                        return x + "," + y;
                    }
                }
            }
        }catch(Throwable ignored){
        }
        return "none";
    }

    /** 自检用：广度找第一个 Table，验证 cells 目录。 */
    private static arc.scene.Element firstTable(){
        for(arc.scene.Element e : TriTermUiTree.walk(4000)){
            if(e instanceof arc.scene.ui.layout.Table && !TriTermUiTree.self(e)) return e;
        }
        return null;
    }

    public static void requestClear(){
        clearRequested = true;
    }

    public static void requestClose(){
        closeRequested = true;
    }

    static boolean consumeClear(){
        boolean v = clearRequested;
        clearRequested = false;
        return v;
    }

    static boolean consumeClose(){
        boolean v = closeRequested;
        closeRequested = false;
        return v;
    }

    private static void update(){
        if(Core.scene == null) return;

        // Ctrl+Alt+左键：输入处理器已消费点击，这里只负责把结果打印到终端/提示并复制世界路径。
        TriTermRef.Pick clicked = TriTermRef.consumePending();
        if(clicked != null) notifyPick(clicked);

        // 同一个绑定改成键盘键时走这里；鼠标键已由输入处理器处理，避免重复抓取。
        if(clicked == null && !TriTermKeybinds.isMouse(TriTermKeybinds.pick)
            && Core.scene != null && !Core.scene.hasKeyboard() && TriTermKeybinds.tapped(TriTermKeybinds.pick)){
            TriTermRef.Pick picked = TriTermRef.captureCursor();
            if(picked != null) notifyPick(picked);
        }

        // 两条原生 KeyBind 都能开关终端：默认 F7 与 Ctrl+Alt+F8。
        if((TriTermKeybinds.tapped(TriTermKeybinds.toggle) || TriTermKeybinds.tapped(TriTermKeybinds.backup))
            && (window == null || !window.inputFocused())){
            ensureWindow();
            window.toggle();
        }

        if(window != null){
            window.update();
        }
    }

    /** 选中结果：第 1 行世界路径、第 2 行 VFS 实例根、第 3 行开发路径（仅调试模式），并把世界路径复制到剪贴板。 */
    private static void notifyPick(TriTermRef.Pick picked){
        if(picked == null) return;
        String message = picked.text(TriDebugMode.enabled());
        try{
            Core.app.setClipboardText(picked.worldPath);
        }catch(Throwable ignored){
            // 剪贴板不可用时不影响选中结果本身。
        }
        if(window != null && window.visible()) window.appendSystem("\n" + message + "\n");
        else Vars.ui.showInfoFade(message);
    }

    private static void ensureWindow(){
        if(window == null) window = new TriTermWindow();
    }

    /**
     * 供后台线程回显命令结果：切回渲染线程；终端窗口可见时追加到终端，否则用屏幕提示。
     * 仅用于后台任务（如 git pull）完成后的异步回显。
     */
    public static void appendAsync(String text){
        if(text == null || text.isEmpty()) return;
        if(Core.app == null){
            arc.util.Log.info("[TriTerm] @", text);
            return;
        }
        Core.app.post(new Runnable(){
            @Override
            public void run(){
                try{
                    if(window != null && window.visible()){
                        window.appendSystem(text);
                    }else if(Vars.ui != null){
                        String line = text.trim();
                        int nl = line.indexOf('\n');
                        if(nl >= 0) line = line.substring(0, nl);
                        if(line.length() > 140) line = line.substring(0, 140) + "...";
                        Vars.ui.showInfoFade(line);
                    }
                }catch(Throwable t){
                    arc.util.Log.warn("[TriTerm] appendAsync failed: @", t.toString());
                }
            }
        });
    }

    /** 应用时间倍率；{@code 1.0} 为原速。 */
    public static void applyTimescale(){
        Time.setDeltaProvider(() -> 1000f / 60f * timescale);
    }

    /** 供窗口在隐藏时保存位置。 */
    public static void saveBounds(float x, float y, float w, float h){
        Core.settings.put("tri.term.x", x);
        Core.settings.put("tri.term.y", y);
        Core.settings.put("tri.term.w", w);
        Core.settings.put("tri.term.h", h);
    }

    public static TriTermWindow window(){
        return window;
    }
}


