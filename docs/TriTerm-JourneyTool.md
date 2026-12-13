# TheJourneyTool-122-alpha 解析记录（P0）

来源：`C:\Users\Day19\Downloads\TheJourneyTool-122-alpha.jar`（`tj-tool` v1.2.2-alpha，作者 NeilGreenFly，minGameVersion 159.2）

## 1. 结论先说

它**不是终端模组**，而是一个"内容 + 调试面板 + 沙盒源"工具包：

- `tjTool.dialogs.DebugDialog`：调试菜单（数据库 / 科技树 / 清空研究 / 全部解锁 / 退出）。
- `tjTool.dialogs.SettingsViewerDialog`：按前缀浏览 `Core.settings`（`mod-` / `save-` / `req-` / `unlocked` / `hiscore` / `usid` / `planets` …）。
- `tjTool.widgets.ZoomTable`：镜头缩放档位（-5 / -1 / +1 / +5）与搜索。
- `tjTool.world.blocks.sandbox.*`：任意源、定向源（弹药/强化/消耗/超速）、任意黑洞、海绵、太阳能、基岩、信标、修理源、超速源、再生源、护盾源。
- `MultiCrafter` / `MultiSorter` / `MultiConduit` 等复合工厂与物流方块。

因此 TriTerm 只**借用它的调试原语与交互语义**，不复制其方块。

## 2. 可复用原语 → TriTerm 映射

| JourneyTool 原语 | 实际实现（javap 结论） | TriTerm 对应 |
|---|---|---|
| 全部解锁 | `ContentLoader.each` + `UnlockableContent.unlock()` | `pacman -S --all`（v1.1） |
| 清空研究 | `Universe.clearLoadoutInfo()`、`TechTree.all.each(clearUnlock)`、`Core.settings.remove("unlocks")` | `pacman -R --all`（v1.1） |
| 设置浏览 | 按 `Core.settings` 前缀聚合，键值可读写 | `env` / `sysctl` |
| 缩放档位 | `renderer.minZoom/maxZoom` 与步进 | `sysctl renderer.zoom` |
| 任意源 | 无限输出物品/流体/电力/热量 | `dd if=... of=/dev/...`（v1.1） |
| 定向源配置 | `ammo` / `boost` / `consumes` / `overdrive` 四组配置 | `echo > /dev/buildings/<x>,<y>/config` |
| 基岩 / 黑洞 / 海绵 | 沙盒专用方块 | 不迁移，用 `dd` 覆写地形替代 |

## 3. 与 TriTerm 的差异（有意为之）

- JourneyTool 用 `BaseDialog` 弹窗；TriTerm 按需求做成 **Scene 顶层悬浮窗**，可拖动、可记忆位置，游戏内外均可打开。
- JourneyTool 无身份系统；TriTerm 在调试模式固定 `TriSelf`（uid 0 / root），默认模式使用多人名称（未设置时 `someone`），打开终端即自动登录并带审计。
- JourneyTool 的面板是"点按钮"；TriTerm 是"敲命令"，命令名沿用 Linux 语义。

## 4. 实现备注

- JAR 内同时含 `classes.dex`（安卓）与 `tjTool/**/*.class`（桌面），本次用 `javap -p -c` 直接读桌面类，未使用 dex。
- 音效等资源名（`lasercharge2`、`cannon`、`plasmaboom`）在 v160 的 `Sounds` 中没有同名字段，Java 侧改用 `Sounds.chargeLancer`、`Sounds.explosionArtillery`、`Sounds.explosionPlasmaSmall` 近似，已在代码注释标明。

## 5. v1.2 迁移后的对应关系

v1.1 表中的 `pacman`、`dd`、`/sys/*` 均已在 v1.2 移除，阅读上表时按此替换：

| v1.1 写法 | v1.2 现状 |
|---|---|
| `pacman -S --all` / `pacman -R --all` | 不提供；用 `echo` 改内容原型或 `env`/`sysctl` 调规则 |
| `dd if=... of=/dev/...` | 删除；用 `echo <block> > /world/<x>,<y>/block`（高危，yes） |
| `sysctl renderer.zoom` | `echo <float> > /proc/sys/tri/render/zoom` |
| `echo > /dev/buildings/<x>,<y>/config` | 保留，且按 ACL 的 `x` 位控制，写入需 `yes` |
| 用 `dd` 覆写地形 | `echo <floor> > /world/<x>,<y>/floor`（高危，yes） |

