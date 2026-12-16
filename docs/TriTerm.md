# TriTerm v1.3 — Linux 风格的 Mindustry 终端

TriTerm 是挂在 Arc Scene 顶层的悬浮终端。它把游戏状态映射成 Linux 风格路径，用常见 Linux 命令读写实例、规则、地形、内容表与整棵界面树。v1.2 起命令语义按 Linux 收敛：root 与普通无 sudo 用户走同一套 uid/gid、owner/group/ACL 规则，不再保留 v1.1 的专用语法；v1.3 把每个实例拆成 `self`/`other` 两个桶，并把磁盘存档挂到 `/worlds`。

## 1. 入口、登录与快捷键

- 三条热键都是**原生按键绑定**（`KeyBind.add`），在 **设置 → 控制（按键绑定页）** 的 **TriTerm** 分组里，改键、取消绑定、重置与勾选“完全匹配”都走原版交互，组合键由原版改键对话框直接录制：

| 绑定 | 默认 | 作用 |
| --- | --- | --- |
| `tri_term` | `F7` | 打开/关闭终端 |
| `tri_term_pick` | `Ctrl+Alt+鼠标左键` | 抓取 `@` 引用 |
| `tri_term_backup` | `Ctrl+Alt+F8` | 打开/关闭终端（备份） |

- **Ctrl+Alt+左键**由插到 `Core.input` 输入链最前的 `InputProcessor` **抢先消费**：判定命中后 `touchDown` / `touchUp` / `touchDragged` 都返回 `true`，原生 `InputHandler` 与 Scene 收不到这次点击，不会顺带放方块、选单位或点 HUD。点在 TriTerm 自身窗口上时不拦截，照常选中文本/滚动。
- 抓取规则：把光标下的方块、单位、地图格或 UI 元素存为当前 `@` 引用；游戏内优先选择可交互控件或 Label/Image 等叶子控件，点在全屏容器上时回退到世界拾取。选中后终端显示三行绝对路径（第 3 行仅调试模式）并把世界路径复制到剪贴板，详见第 11 节。
- 顺序语义与原版一致：修饰键按“包含”匹配（`Ctrl+Alt+Shift+左键` 也算命中），在改键对话框里给某个绑定勾上**完全匹配**后，多按修饰键就不再触发。
- 注意：若原版设置里启用了 `console`，`F8` 也会被原版控制台绑定捕获；此时按 `Ctrl+Alt+F8` 可能同时打开原版控制台。可把备份键改成 `F9` 等避开。
- 输入框获得焦点时不会触发键盘热键；`Esc` 关闭窗口。
- 终端挂在 `Core.scene.root` 顶层，**游戏内外都能打开**：主菜单、设置、编辑器、地图浏览等非游戏界面同样可用；`/ui` 也会遍历当前完整 Scene 树，便于调试原生 UI。
- **调试模式**自动登录 `TriSelf`（uid=0，root）；**普通模式**自动登录玩家多人名称，未设置时使用 `someone`（uid=1000，无 sudo）。
- 普通模式也可以打开终端；读命令可用，写命令由 owner / 队伍组 / ACL 决定，越权返回 `Permission denied`。
- `sudo` / `su` 在本终端不存在，输入返回 `command not found`（127）——没有提权通道。
- 无密码、无登录提示，打开即自动登录。旧设置键 `tri.term.autoLogin` 与 `tri.term.password` 已删除，启动时会从 `settings.bin` 清除；`exit` 关闭终端窗口。登录本身不写日志；只有调试模式启动时向 `%APPDATA%\Mindustry\log.txt` 写一行启用记录。

## 2. 调试模式与投影地图

- 设置键 `tri.debugMode`，**修改后必须重启游戏**；设置页会弹「需要重启」对话框。
- 启动时读一次快照，决定：
  - 投影内容（`base` / `pane` / `投影轨道` / `投影基质` / `effectors`）是否出现在建造菜单与数据库；
  - 投影地图 `testland` 是否加入地图列表；
  - TriTerm 的自动登录身份（调试模式为 `TriSelf`，普通模式为玩家名或 `someone`）。
- 地图源文件放在 **`assets/tri-debug-maps/testland.msav`**，不在 `assets/maps/`，因此原版不会自动扫描。调试模式启动时解压到 `%APPDATA%\Mindustry\tri-debug-maps\testland.msav`，再调用 `MapIO.createMap` 加入 `Vars.maps`。
- 地图内部仍使用原模组名 `三角三边技术-*` 引用方块；`ProjectionContent.addLegacyNames()` 把这些旧名字注册为 `ContentLoader` 别名，映射到 `triangle-*` 内容。镜像部件的 `-l` / `-r` 是 mirror 的左右两个独立部件，游戏会自行搜索覆盖，JSON 原样保留。

## 3. 虚拟文件系统

| 路径 | 内容 |
|---|---|
| `/proc/tri/version` | 内核版本字符串 |
| `/proc/tri/entities` | 单位 / 建筑 / 子弹数量 |
| `/proc/tri/tps` | 当前帧率近似值 |
| `/proc/sys/tri/wave` | 当前波次（可写） |
| `/proc/sys/tri/wavetime` | 下一波剩余秒数（可写） |
| `/proc/sys/tri/timescale` | 时间倍率（可写，0.05–10） |
| `/proc/sys/tri/weather` | 当前天气列表 |
| `/proc/sys/tri/render/zoom` | 镜头缩放（写 `minZoom`） |
| `/proc/sys/tri/rules/<key>` | 游戏规则：`waves`、`waveTimer`、`unitCap`、`infiniteResources`、各种倍率等（可写） |
| `/sys/kernel/version` | 只读内核版本 |
| `/dev/units/<pid>` | 单位：`self`（血量、类型、队伍、朝向、能力）与 `other`（坐标、状态/减益）；旧的 `health`、`team` 等扁平路径已删除，只认 `self`/`other` |
| `/dev/buildings/<x>,<y>` | 建筑：`self`（pid、方块、队伍、血量、朝向、启停、配置；MRF 另有配方/进度/自动）与 `other`（物品、液体、电力，MRF 另有热量/欠压）；扁平写法 `health`、`items/copper` 已删除 |
| `/dev/buildings/<x>,<y>/self/progress-1` | 同型多值用 `-1`、`-2` 后缀，编号即 MRF 堆叠层号；`layers` 给出层数 |
| `/dev/buildings/by-type/<block>` | 按方块类型分组的视图 |
| `/dev/buildings/by-team/<team>` | 按队伍分组的视图；可继续 `/by-type/<block>` 交叉筛选 |
| `/dev/logic/<x>,<y>` | 逻辑处理器代码 |
| `/world` | `width`、`height`、`tile_count`、`build_count`、`unit_count`；`/world/<x>,<y>` 是地块 |
| `/world/buildings`、`/world/units`、`/world/tiles` | 实体与地块视图 |
| `/content/{blocks,items,units,liquids}` | 内容注册表（原型属性可反射读写） |
| `/ui` | **整棵 Arc Scene 树**：`/ui/hud` 是 HUD，`/ui/<n>` 是第 n 个子节点，`/ui/#name` 按 name 广度查找；每个元素也分 `self`（name/class/visible/坐标/尺寸/颜色/children，Table 另有 rows/cols/cellCount/cells）与 `other`（子节点索引，可继续 `/other/<j>` 嵌套） |
| `/ui/.../self/cells` | 任意 `Table` 的单元格目录；`cells/<行>,<列>` 指向单元格 actor |
| `/worlds` | 磁盘存档列表（已过滤 `*-backup.msav`）；`/worlds/<名>` 有存档头 `wave`、`version`、`loaded`，直接读实例/尺寸会自动挂载 |
| `/mnt` | **默认存在、默认空**的挂载点；`mount /worlds/<名>` 把存档活化后挂到这里，`umount /mnt` 卸载 |
| `/worlds/<名>/buildings/<x>,<y>` | 直读路径：首次读会提示 `yes` 活化并挂到 `/mnt`，随后自动重跑原命令；同一格叠多个建筑时依次为 `x,y`、`x,y#2`、`x,y#3` |
| `/worlds/<名>/units/<类型>-<id>`、`/mnt/...` | 存档单位；`/mnt` 是同一份数据的挂载视图，属性结构与 `/dev/units` 相同，全部只读 |
| `@` | 当前引用：`@` 等价于引用路径，`@/子路径` 在引用对象下继续寻址；可用 `@ -p` 只打印路径、`@ -c` 清除；选中的方块/单位/地块/UI 保存世界路径（`/world/buildings/<x,y>` 可直接读取） |
| `/proc/tri/ref` | 最近一次选中的三行绝对路径（世界路径 / 实例根 / 开发路径），供非玩家读取 |
| `/etc/{passwd,group,acl}` | 账号、组、扩展 ACL；除 ACL 由命令维护外均只读 |
| `/home/<user>` | 家目录（`.trishrc`、用户脚本与输出） |
| `/var/log/term.log`、`/var/log/journal` | 审计日志（约 2000 行） |

`/ui` 的索引路径是稳定的，但 `Table` 的 `Cell` 行列字段在 Arc 中是包级私有，`cells/<行>,<列>` 只能按 `getCells()` 顺序与 `isEndRow()` 推导；跨列单元格之后的列号可能与布局器最终列号不同。需要绝对稳定时用 `cat /ui/.../cells` 查看顺序表。

### self / other：实例的双桶

每个实例（方块、单位、UI 元素）都是一棵小树，第一层固定两个目录：

- `self`：实例自身的内容，如 `health`、`block`、`team`、`rotation`、`abilities`；文件内容就是当前值（`cat /dev/buildings/0,0/self/health` → `420`）。
- `other`：外来的输入与附着物。建筑是 `items`、`liquids`、`power`（MRF 另有 `heat`、`undervoltage`）；单位是 `x`、`y`、`statuses`；UI 元素的 `other` 是它被附加的子节点索引。

`ls` 只列文件名，`ls -l` 列名字与类型，`ls -la` 才把当前值追加在行末（超过 72 字符截断并加 `…`）。值随游戏帧变化，按 Linux 读 `/proc` 的习惯每次读取都取实时值。

同一实例里同型多值（MRF 每层的进度与配方）用 `-1`、`-2` 后缀，后缀数字与层号对应：第 1 层是 `progress-1`、`recipe-1`、`auto-1`，总层数在 `layers`。

### /mnt：把存档临时挂上来

`/mnt` 和 Linux 一样是个空目录，默认就在那里等人挂载。`/worlds` 只列存档和存档头信息（`wave`、`version`、`loaded`）；直读 `/worlds/<名>/building`、`/size` 时会**自动挂载**（提示 `yes`，确认后活化并重跑原命令）。也可以手动挂：

```
mount /worlds/3      # 活化并存到 /mnt，首次要 yes
ls /mnt              # map size buildings units ...
ls -la /mnt/buildings
cat /mnt/size
umount /mnt          # 卸载；已活化的存档再次 mount 不再要 yes
```

挂载会真正跑一遍存档解析，等于把“死”存档短暂活化；解析在隔离世界里完成，结束后还原实体组与规则引用。主菜单和游戏内都能挂，区别只在提示：游戏内会额外警告“数据补丁与模组方块的 created() 副作用可能影响当前对局”。正在玩的那张存档会被拒绝——它的实例用 `/dev` 看就行。同一时刻只允许挂一个存档；直读另一个存档时若 `/mnt` 被占用，会先问“是否卸载并替换”（`yes`），替换后还要再输入一次 `yes` 才真正解析。已经活化过的存档再次挂载不再要求 `yes`。写入 `/mnt` 与 `/worlds` 一律返回 `Read-only file system`。

## 4. 命令 → Linux / 游戏映射

| 命令 | Linux 原生效果 | TriTerm v1.3 中的含义 | 读写 |
|---|---|---|---|
| `ls [-l] [-a]` | 列目录；`-l` 长格式，`-la` 连隐藏/数值一起 | 列 VFS；短选项可组合（`-la`、`-al`）；`-la` 在行末追加当前值；实例目录只列 `self`/`other`；`/ui` 列完整 Scene 树 | 读 |
| `cd` | 切换工作目录 | 切换 VFS 路径；`cd` 回家目录 | — |
| `pwd` | 打印绝对路径 | 打印当前 VFS 路径 | 读 |
| `cat` | 输出文件内容 | 读 VFS 文件；建筑/单位/地块/内容/UI 的属性读取（含 `cells/<r>,<c>`） | 读 |
| `stat` | 文件/实体元数据 | 文件字节/行数、ACL 三段；实体血量、队伍、坐标、类型 | 读 |
| `mount <存档>` | 挂载文件系统 | `mount /worlds/3` 把存档活化并挂到 `/mnt`（首次要 `yes`）；不带参数列出当前挂载 | 写 |
| `umount /mnt` | 卸载 | 清空 `/mnt`；已活化的存档仍留在内存里，再次 `mount` 不再确认 | 写 |
| `@ [PATH\|-p\|-c]` | 无对应 Linux 命令 | 显示/设置当前引用；`@ PATH` 选择目标，`@ -p` 只打印路径，`@ -c` 清除；`@` 和 `@/子路径` 可出现在任意路径参数中，例如 `cat @/health`、`ls @`、`chmod u+w @`；Ctrl+Alt+左键由输入处理器拦截后抓取 | — |
| `find [-name] [-group] [-type b\|u\|t\|d\|f]` | 递归查找 | `find /world -type b` 列建筑；`find /ui -name '*Button*'` 搜界面；`find /content -name '*conveyor*'` | 读 |
| `grep [-i] [-n]` | 文本过滤 | 过滤文件或管道 | 读 |
| `echo [--raw] > PATH` | 输出/写文件 | **通用属性写入口**：`echo 280 > /dev/buildings/1,1/self/health`；`echo --raw` 允许越界；`echo 投影轨道 > /world/2,2/block` 改地块 | 写 |
| `ps` | 进程列表 | 列出单位与建筑（pid、队伍、类型、血量、坐标） | 读 |
| `pgrep [-f]` | 按名找 PID | 按单位类型 / 方块名匹配 pid | 读 |
| `kill [-TERM\|-KILL\|-STOP\|-CONT]` | 发信号 | `-TERM` 默认；`-KILL`/`-9` 摧毁单位或建筑；`-STOP` 停用建筑；`-CONT` 恢复 | 写 |
| `uname [-a]` | 内核/主机/架构 | `Tri Linux tri 1.2.0 … Mindustry 160.8` | 读 |
| `uptime` | 运行时长/负载 | 游戏 tick 折算运行时长 + 波次/下一波 | 读 |
| `id` | uid/gid/组 | root 显示 `uid=0(TriSelf) gid=0(root)`；普通用户 `uid=1000(名称) gid=1000(users)`，附当前队伍 | 读 |
| `env [KEY=VAL]` | 环境变量 | 终端变量 + `GAME_WAVE`/`GAME_MAP`；可改会话变量 | 读/写 |
| `sysctl` | 内核参数 | 读写 `/proc/sys/tri/*`；`sysctl -w rules.waves=false` | 读/写 |
| `systemctl` | 服务管理 | 只接受全名：`tri-wave.service`、`tri-spawner.service`、`tri-clock.service`、`tri-weather.service`；裸名报 `Unit xxx could not be found` | 写 |
| `journalctl [-n N]` | 日志 | 读 `/var/log/term.log` | 读 |
| `chmod [-R] [ugoa][+-=][rwx] PATH` | 改权限位 | POSIX 三段：owner=`Building.lastAccessed`，group=`team-<队伍>`，other；`-R` 只用于 `/dev/buildings`、`by-type/*`、`by-team/*` | 写 |
| `chmod [-R] u:<用户>\|g:<组><op><rwx> PATH` | 无（TriTerm 扩展） | 把命名用户/组直接加进扩展 ACL；不改队伍。例：`chmod u:someone+rwx /dev/buildings/by-team/crux` | 写 |
| `chown [-R] <user>:<team>\|:<team>\|user: PATH` | 改所有者/组 | 改 `Building.lastAccessed` 与 `team`；这是唯一会换队伍的入口 | 写 |
| `setfacl [-R] [-d] -m u:/g:/o: PATH` | 扩展 ACL | 精确授权命名用户/组；`-d` 只影响之后放置的方块；`-R` 只影响现存 | 写 |
| `getfacl [-R]` | 查看 ACL | 输出 `user::`、`group::`、`other::` 与命名项 | 读 |
| `help` | shell 帮助 | 命令分组与提示 | 读 |
| `clear` | 清屏 | 清终端缓冲（审计保留） | — |
| `history` | 历史 | 当前会话命令历史 | 读 |
| `exit` | 退出 shell | 关闭终端窗口；无登录提示，再次打开时按当前模式自动登录 | — |

支持 `|`、`>`/`>>`、`;`、`&&`/`||`。单条输出超过 400 行截断；`ps`/`find` 最多 400 个实体。`echo --raw` 与高风险属性（`maxHealth`、`config`、地块方块/地板、内容原型、UI 坐标/尺寸）会要求输入 `yes` 二次确认；60 秒未输入自动取消。`/worlds/<名>/buildings|units` 首次访问同样要输入 `yes`，取消后该次命令作废，重新执行原命令即可再次触发。

## 5. 已丢弃的 v1.1 语义

以下写法在 v1.2 **全部移除**，输入会报错或 `command not found`，避免与新 Linux 语义歧义。

| 旧版语义 | 状态 | 替代写法 |
|---|---|---|
| `dd if=... of=... bs=... --yes` | 删除 | `echo <block> > /world/<x>,<y>/block`（高危，yes） |
| `/proc/wave` | 删除 | `/proc/sys/tri/wave` |
| `/proc/wavetime` | 删除 | `/proc/sys/tri/wavetime` |
| `/proc/tps` | 删除 | `/proc/tri/tps` |
| `/proc/entities` | 删除 | `/proc/tri/entities` |
| `/sys/rules/<key>` | 删除 | `/proc/sys/tri/rules/<key>` |
| `/sys/zoom` | 删除 | `/proc/sys/tri/render/zoom` |
| `/sys/timescale` | 删除 | `/proc/sys/tri/timescale` |
| `/sys/weather` | 删除 | `/proc/sys/tri/weather` |
| `chmod 000` / `chmod 755` | 删除八进制 | `chmod u-x` / `chmod u+x` |
| `chmod @user:+rwx` | 删除 | `chmod u:user+rwx` 或 `setfacl -m u:user:rwx` |
| `chmod ?type=&team=` 查询选择器 | 删除 | `chmod -R ... /dev/buildings/by-type/<type>/by-team/<team>` |
| `find /world -block <name> -team <team>` | 删除 | `find /world -name <glob> -group <team>` |
| `find /content -block <name>` | 删除 | `find /content -name <glob>` |
| `systemctl wave / spawner / time / weather` 裸名 | 删除 | `systemctl ... tri-wave.service` 等全名 |
| `kill <pid>` 立即摧毁 | 删除 | `kill -KILL <pid>`；默认改为 `-TERM` |
| `chown <team>` 只写队伍 | 删除歧义 | `chown :<team>`；`chown user:team` 同时改所有者 |
| 写 `/dev/buildings/<x>,<y>/team` | 删除 | `chown :<team> ...`（属性 `team` 只读） |
| 默认模式“一律只读” | 删除 | 普通用户按 owner/team/ACL 判定，可写自己或获授权的方块 |
| `/dev/buildings/<x>,<y>/health`、`/items/copper` 这类扁平路径 | 删除 | `/self/health`、`/other/items/copper`；输入旧路径返回 `No such file or directory` |
| 无 | — | `/worlds/<名>/buildings` 直读已恢复，会提示 `yes` 自动挂载 |
| `sudo` / `su` 提权 | 不提供 | 返回 127；root 只在调试模式自动登录 |

## 6. 预留：原生 API 的 Linux 命令映射（本轮不实现）

这些命令名是给后续扩展预留的**设计映射**，当前输入仍是 `command not found`。它们对应的原生 API 无法通过实例属性覆写，需要从输入层或 Scene 层介入。

| 拟用命令 | 对应原生 API / 扩展点 | 语义 | 风险 |
|---|---|---|---|
| `apparmor_parser -r /etc/tri/interactable.conf` | `Building.interactable(Team)` | 载入“队伍 → 可交互方块类型/实例”策略表；`aa-status` 查看生效规则 | `interactable` 是实例方法，不能逐建筑覆写；只能替换 `Vars.control.input` 为 `DesktopInput` 子类，在 `tileTap`、`tileConfig`、`tryBreakBlock`、`buildingControlSelect` 拦截。与 TMI / MindustryX 输入冲突风险高 |
| `aa-status` | 同上 | 列出当前交互策略、被拒绝的队伍/方块 | 需与输入层保持同步 |
| `mkdir /ui/<parent>/<name>` | `Group.add` / `Table.add` | 在指定父节点下新建一个 UI 容器 | 节点无布局约束会错位 |
| `rmdir /ui/<path>` | `Element.remove()` | 删除空容器；非空拒绝 | 误删 HUD 会导致界面残缺 |
| `mount --bind /ui/<src> /ui/<dst>` | `Group.add` + 重设 `parent` | 把一个已有子树挂到另一个父节点 | 同一节点不能有两个父级，需先 umount |
| `umount /ui/<path>` | `Element.remove()` | 摘下子树但保留对象 | 持有引用可能内存泄漏 |
| `mount -t cell <actor> /ui/<table>/cells/<r>,<c>` | `Cell.setElement(actor)` | 往指定单元格放 actor | `Cell` 行列包级私有，只能按 `getCells()` 顺序匹配 |
| `umount /ui/<table>/cells/<r>,<c>` | `Cell.clearElement()` | 清空单元格 | 可能触发布局重排 |
| `mknod /ui/<table>/cells/<r>,<c> <widget>` | `Table.add` 生成新 `Cell` | 新建单元格与 actor | 行列推导偏移 |
| `ln -s /ui/<path> /ui/<alias>` | `Element.name` | 给节点起可搜索别名，`/ui/#alias` 可达 | 重名按 BFS 首个命中 |
| `unlink /ui/<alias>` | `Element.name = null` | 删除别名 | 不影响节点本身 |
| `chattr +i /ui/<path>` | 自定义保护标记 | 禁止 `rmdir`/`umount`/`chmod` 改动该子树 | 需在 `TriTermUiTree.self` 之外增加保护集合 |
| `chattr -i /ui/<path>` | 同上 | 解除保护 | — |
| `pivot_root /ui/<newroot>` | `Core.scene.root` | 把 Scene 根替换为指定子树，终端 `/ui` 从新根开始 | 旧根上的 HUD/窗口会失联，必须保留回滚路径 |
| `chroot /ui/<path>` | `Core.scene.root` + 路径前缀 | 只改终端视角根，不动物理 Scene | 与 `pivot_root` 区分：chroot 是视图隔离 |
| `mount --move /ui/<src> /ui/<dst>` | `Group.add` | 移动子树并保留顺序 | 顺序变化会影响 `pathOf` 索引 |
| `findmnt` | `Core.scene.root` 遍历 | 列出当前 UI 挂载树与根 | 只读 |
| `lsattr /ui/<path>` | `Element` 标志 | 显示 visible/name/保护位/cell 数 | 只读 |
| `insmod tri_ui_policy.ko` / `rmmod` / `lsmod` | 输入层策略模块 | 动态加载/卸载交互策略 | 需要替换 `DesktopInput`，默认不启用 |

## 7. 安全与限制

- root 只在调试模式自动登录；普通用户没有 `sudo`/`su`，越权写返回 `EACCES: Permission denied`，非 owner 改 ACL 返回 `EPERM: Operation not permitted`。
- `chmod -R /dev/buildings` 会改写整张地图 ACL，必须 root 且输入 `yes`。
- `/proc/tri/*` 只读；`/proc/sys/tri/*` 可写，但受 root 限制。
- 高风险 `echo` 走 60 秒 `yes` 确认；`--raw` 只跳过数值上限，不跳过确认。
- 终端运行在主线程（`Trigger.update`）；大范围 `-R` 与 UI 递归会掉帧，建议按 `by-type`/`by-team` 缩小范围。
- 仍未实现：`rm/cp/mv/mkdir/mount/umount/tar/pacman/modprobe/ip/netstat/ping/cron/watch/top/free/reboot/vim/source/alias/js/fsck`。

## 8. 构建与部署

```powershell
cd C:\Users\Day19\Tri
.\gradlew.bat jar
Copy-Item .\build\libs\TriDesktop.jar "$env:APPDATA\Mindustry\mods\TriDesktop.jar" -Force
```

开发自检（不写设置、不污染玩家配置）：

```powershell
java -Dtri.term.test=true -Dtri.debug=true -jar "C:\Users\Day19\Mindustry\MindustryX.jar"
```

- `-Dtri.term.test=true` 启动时跑一遍核心命令并把结果写日志，同时创建一次终端窗口验证 UI；`hotkeys ... inputRegistered=true` 一行确认热键默认值与输入处理器已挂载。
- 当前 `gradlew jar` 被并行开发的 TMail 源码阻塞；打包改用 `build\jar-stage` 解包 + 覆盖 `triangle\black\TriTerm` / `TriSetting` / `bundles` + `jar cfm` 重组。

## 9. 参照 TheJourneyTool 的部分

见 `docs/TriTerm-JourneyTool.md`：借用其「全部解锁 / 清空研究 / 设置浏览 / 缩放档位 / 沙盒源」语义，分别落到 `sysctl`、`/proc/sys/tri/render/zoom`、`echo`/`/world` 上；未复制其方块与弹窗。


## 10. 存档版本、pacman 重写与编译 id（v1.4）

### 版本来源

不再使用旁挂 zip。存档列表按钮上的版本号直接读原版存档头 `SaveMeta.mods`（格式 `模组名:版本`），
显示为 `Tri <版本>`；调试模式额外显示 `build <id>`（重写过的存档从原版 `tags` 读取，旧存档显示本机 build）。

### 编译 id

- 编译 id 存放在 `build-id.txt`，初始 0；`tools/build-mod.ps1` 每次成功编译后 +1。
- `tri --version` 输出模组版本；调试模式换行再输出 `build <id>`。
- `BuildInfo.java` 由脚本在编译前重写，不要手改。

### pacman（仅 root）

```
pacman -Syu    # 游戏内只处理当前存档；不在游戏内处理全部存档；重写版本不一致的存档
pacman -Syy    # 强制重写全部目标（即使版本一致）
```

- 普通用户得到 `error: you cannot perform this operation unless you are root.`
- 执行前用英文列出目标存档与风险，要求 `[Y/n]`，`y`/`yes` 才执行。
- 重写流程：先在存档旁生成 `<名>.msav.bak-<时间戳>` 备份 → 隔离世界加载原存档 →
  写入临时文件并 `SaveIO.isSaveValid` 校验 → 替换原 `.msav`，同时把 `tri.version`、
  `tri.build` 写入原版存档 tags。
- 风险：若方块/单位 id 在版本间位移，重写后的存档仍可能无法读取；pacman 会明确提示
  先备份整个 saves 文件夹。

### 进入旧版本存档

存档列表点击版本不一致的存档时弹出「是否更新存档模组版本」：

- **是**：执行上述重写流程（自动备份 + 校验），成功后进入存档；失败则弹窗显示原因，不进入。
- **取消**：返回列表。

> 已取消“旁挂 trimods.zip”和“否（按存档内模组另起进程）”方案；存档模组信息只存在于
> 原版 `.msav` 头与 tags 中。

## 11. 选中的三行输出与三类绝对路径（v1.5）

### Ctrl+Alt+左键的选中输出

每次选中生成一个结构化的 `TriTermRef.Pick`（`kind`、`worldPath`、`vfsRoot`、`devPath`）：

| 选中对象 | 第 1 行：世界路径 | 第 2 行：VFS 实例根 | 第 3 行：开发路径（仅调试模式） |
|---|---|---|---|
| 方块 | `/world/buildings/<x>,<y>` | `/dev/buildings/<x>,<y>` | `类#字段`，如 `triangle.content.TriFactory#BulletFactory` |
| 单位 | `/dev/units/<id>` | `/dev/units/<id>` | 单位类型的 `类#字段` |
| 地块 | `/world/<x>,<y>` | `/world/<x>,<y>` | 该格方块的 `类#字段`（空气为原版注册项） |
| UI 元素 | `/ui/...` | `/ui/...` | 元素类全名（如 `arc.scene.ui.layout.Table`） |

- 终端里逐行显示：第 1 行世界路径、第 2 行实例根、第 3 行开发路径；**第 3 行只在调试模式显示**。
- 同时把**第 1 行世界路径复制到系统剪贴板**。
- `@` 引用保存的路径就是世界路径（方块为 `/world/buildings/<x>,<y>`），因此 `@ -p`、`@` 与 `@/子路径` 都指向世界路径。
- 非玩家读取：`TriTermRef.lastPick()` 返回完整 `Pick`（含 devPath）；终端只读文件 **`/proc/tri/ref`** 始终输出三行（含开发路径，不受调试模式门控）。

### 三类绝对路径都可直接读取

| 路径 | 说明 |
|---|---|
| `/world/buildings/<x>,<y>[/...]` | 世界路径别名，读写/ACL 与 `/dev/buildings/<x>,<y>[...]` 等价（`/world/units/<id>` 同理对应 `/dev/units/<id>`） |
| `/dev/buildings/<x>,<y>`、`/dev/units/<id>`、`/ui/...` | 原有实例根，不变 |
| `pkg.Class#field[/prop]` | 模组开发环境路径：指向该类的静态字段；字段值为内容原型时列出/读取 `TriTermProperty` 属性（与 `/content/...` 相同）；单独的类节点列出其 Content 静态字段；也接受 `pkg.Class/field`。开发路径对所有用户只读 |

- 开发路径定位：扫描原版 `mindustry.content.{Blocks,Items,Liquids,UnitTypes,StatusEffects}` 与所有已加载模组 jar 的静态 Content 字段，把内容对象反向映射为 `类#字段`；找不到时退回运行期类全名。
- 开发路径没有前导 `/`（识别为 `小写包名.类名[#字段][/子路径]` 且类可加载）；`ls`/`cat`/`stat`/`grep` 与 `@` 均可用。
