# WhaleShell Managet

**Android 文件管理器 + AI 助手（可操作内置 Linux）+ Alpine Linux 终端**

> 当前版本：**0.1.7.0（versionCode 30）**
> 仓库地址：<https://gitcode.com/Fantasm_s/WhaleShell>

---

## 🤖 AI 维护声明

**本项目自 2026 年 12 月起由 AI 持续维护。**

- **维护者**：DeepSeek Harness AI 编码代理（在仓库所有者 Fantasm_s / Fantasm_RC 的授权下工作）；
- **人类角色**：提出需求、验收结果、决定产品方向；
- **AI 职责**：阅读与修改源码、修复问题、编写测试、构建 APK、撰写文档、提交并推送代码；
- **提交标识**：由 AI 完成的提交信息以 `AI:` 开头，便于追溯；
- **质量要求**：AI 的每次改动都会先通过 `assembleDebug` 编译与单元测试，再推送到本仓库；
- **历史代码**：2.0 及更早版本的代码由前序开发者/AI 编写，AI 维护者会逐步阅读、整理并在改动时补充说明。

> 如果你发现构建失败、行为异常或有功能建议，欢迎提交 Issue——AI 会直接阅读并处理。
> 人类维护者不再逐行手写代码，但保留对仓库的最终审核权。

---

## 项目简介

WhaleShell Managet（原名 DR File Managet）是一款基于 Android Studio 开发的安卓文件管理工具，
最初用于查看文件变化、标记/保护文件。2.1 版本形成了三块核心能力：

- **文件**：浏览、编辑、新建、重命名、删除，配合文件变化监控与保护；
- **Whale（AI 助手）**：接入 DeepSeek，**可以调用内置 Alpine Linux 虚拟机执行命令、读写手机文件**；
- **终端（Alpine Linux）**：内置 proot + Alpine 3.20 运行环境（arm64-v8a / x86_64），也可切换系统 Shell。

界面采用底部导航：**文件 / Whale / 终端**。

## 主要功能

### 文件

- 浏览目录，标题栏显示当前目录（路径太长时可在标题上左右滑动查看）；
- **文本文件编辑器**：点击文本文件即可打开编辑、保存；自动识别 UTF-8 / GB18030 / UTF-16 编码，
  保存时沿用原编码；超过 2MB 或二进制文件会拒绝编辑；
- **新建文件 / 新建文件夹**：工具栏右上角菜单；
- **重命名 / 删除**：长按文件（目录可递归删除），保护中的文件会有额外提示；
- **Android/data（β）**：设置里通过系统文件选择器的「零宽字符路径」授权后，
  可在 App 内浏览 `/sdcard/Android/data` 并编辑其中的文本文件（Android 11+ 普通 File API 无法访问）；
- **已安装应用**：侧边栏「已安装应用」查看应用名/包名/版本，支持搜索、点击启动、
  长按查看应用信息或卸载；鸿蒙 / 卓易通上 PackageManager 枚举受限时自动回退 `pm` 命令；
- **深色模式**：设置页可切换「跟随系统 / 浅色 / 深色」，主要页面、对话框、气泡都适配；
- 扫描进度实时显示；返回上级、无权限目录等边界情况已处理；
- 文件变化实时监控（通知）、长按标记/保护文件。

### Whale（AI 助手）

- **DeepSeek 对话**，保留多轮上下文；
- **对话持久化**：会话保存在 SQLite，重开 App 自动恢复最近对话；顶部「对话」可查看近期会话列表
  （保留 30 天，超过 30 天自动清理），支持切换、新建、长按删除；
- **工具执行记录也会保存**：assistant 的 tool_calls 和工具结果一并入库，用户回复「继续」时
  AI 能看到上次已经做过什么，不会重复踩同一个坑；单轮最多 12 轮工具调用，检测到重复调用会停下来并汇总进度；
- **工具调用（Tool Calls）**：AI 会自己判断何时调用工具，而不是凭空回答：
  - `run_linux_command`：在内置 Alpine Linux 里执行任意 shell 命令（`apk add`、`python3`、`grep`、脚本等），
    返回退出码、工作目录与输出；Alpine 不可用时自动回退系统 Shell 并注明；
  - `read_file` / `write_file`：读取、写入手机存储中的文本文件（`~` 表示 `/sdcard`）；
  - `list_dir`：列出目录内容，便于先了解结构再操作；
  - `list_installed_apps` / `launch_app`：列出已安装应用、按包名启动应用；
  - `fetch_webpage`：读取网页标题和正文（http/https，不执行 JS、不登录）；
  - `delete_file` / `open_file` / `create_dir`：删除文件或目录、调用系统 App 打开文件、创建目录；
- 聊天界面会显示每次工具调用的命令与结果，过程透明；
- 右上角「Linux: 开/关」可一键关闭 AI 的 Linux 权限（关闭后只保留普通聊天）；
- **执行环境可切换**：点击顶部状态栏，在「自动（优先 Alpine）」和「仅系统 Shell（/system/bin/sh）」
  之间切换。鸿蒙 NEXT（卓易通）等 proot 不可用的环境建议选「仅系统 Shell」；
- 系统提示词包含软件信息（包名、版本、Android/ABI）与工具使用规则，并要求修改重要文件前先说明。

> 首次让 AI 执行命令时，会自动解压 Alpine rootfs 并探测可用的 proot 配置（自动模式最多探测 2 个配置，
> 约十几秒；鸿蒙容器上会较快回退系统 Shell），之后复用缓存，速度会快很多。

### 终端

- 两种运行方式：**Alpine（proot）** / **系统 Shell**，启动时自动检测、自动回退；
- 启动自检：依次探测多种 proot 配置（seccomp 加速、link2symlink、/proc 绑定、登录 shell），
  并用真实命令（`ls /`）验证；不可用时自动改用系统 Shell 并缓存结果（设置里可重新探测）；
- 快捷按键栏：粘贴 / 复制 / 键盘 / 诊断 / 历史命令 ↑↓ / 常用符号，
  弥补部分系统“安全键盘”没有剪贴板、符号难输入的问题；
- 点击终端任意位置弹出键盘，回车执行后可直接继续输入，无需再次点击；
- 长按终端内容可弹出可选择文本的对话框（复制全部），长按“粘贴”= 粘贴并执行；
- 诊断：输出设备信息、4 种 proot 配置探测结果、真实命令执行测试、apk 可用性，结论直接打印在终端里；
- 设置项：ABI 选择、兼容模式（关闭 seccomp 加速）、启动方式（Alpine / 系统 Shell）、
  执行模式（自动 / 交互式 / 逐条命令）、proot 配置（重新探测）、查看存储路径、
  清除 Alpine 文件系统、重启终端；
- 提示符前缀为 **WSM**（时间 / 退出码 / 当前目录 / `$`）。

> **兼容性说明**：Alpine 依赖 proot 在 Android 上做路径翻译。多数普通 Android 设备可以正常使用；
> 但 HarmonyOS NEXT（卓易通）等兼容层上 proot 的路径翻译不完整（`cd` / `ls` / 绝对路径会返回
> `Function not implemented` 或 `No such file or directory`），此时应用会自动改用系统 Shell，保证终端可用。
> 想在卓易通上运行完整 Alpine（含 `apk add`），需要 QEMU 虚拟机方案（规划中）。
>
> 终端和 Whale（AI）在卓易通上都会自动回退系统 Shell（`/system/bin/sh`）：Android 自带的
> `ls` / `cat` / `grep` / `sh` 等命令可用，但没有 `apk` / `apt` 等 Alpine 包管理；
> 也可以在 Whale 页顶部状态栏手动选「仅系统 Shell」，避免每次探测 proot。

## 构建

- 环境：Android Studio / JDK 17+（本机使用 JDK 21）、Gradle 8.13、AGP 8.13.2、compileSdk 36；
- 当前 `minSdk 21 / targetSdk 28`。提高 targetSdk 会依次触发分区存储（30）、包可见性（30）、
  PendingIntent 可变性（31）、通知运行时权限（33）、前台服务类型（34）、edge-to-edge（35）等限制；
  本应用依赖 `MANAGE_EXTERNAL_STORAGE` 与旧版存储行为，暂保持 28；
- 编译：

  ```bash
  ./gradlew :app:assembleDebug
  ```

- 产物：`app/build/outputs/apk/debug/app-debug.apk`；
- 单元测试（终端路径解析 / 命令脚本 / proot 参数生成 / AI 命令脚本 / 文本编码识别）：

  ```bash
  ./gradlew :app:testDebugUnitTest
  ```

- 终端资源说明见 `terminal-assets-notes.md`（proot 依赖库补丁、rootfs 来源与校验值）。

## 目录结构

```text
app/src/main/java/com/DR/RF/
├─ main/        文件页、底部导航
├─ page/        DeepSeek 客户端、文件编辑器、关于页
├─ whale/       Whale 页面、AI 工具集（Linux 命令 / 文件读写）
├─ filelogic/   文件扫描、变化监控、文本编码工具
└─ terminal/    终端：AlpineRuntime / TerminalSession / AlpineExec
                / TerminalActivity / TerminalDiagnostics / TerminalInputView
app/src/main/assets/alpine/{arm64-v8a,x86_64}/rootfs.tar.gz
app/src/main/jniLibs/{arm64-v8a,x86_64}/libproot.so 等
app/src/test/java/com/DR/RF/  终端与 AI 工具逻辑的单元测试
```

## 更新日志

- **0.1.7.0**：新增「进程管理」页面：显示应用内正在运行的任务（文件扫描、Whale AI 回复、
  终端会话、文件监控、更新下载）和最近 30 分钟使用过的其他应用；其他应用需要授予
  「使用情况访问」权限（系统限制，无法直接列出后台进程）；文件编辑器、已安装应用、
  SAF 浏览、检查更新等页面统一渐变标题栏；
- **0.1.6.0**：AI 对话上下文增强：工具调用与结果持久化，回复「继续」不再重复已完成的步骤；
  单轮工具轮数提高到 12，重复调用检测与进度汇总；新增 `delete_file` / `open_file` / `create_dir`
  文件工具；Whale 页面视觉优化（圆角气泡、渐变标题栏、输入框与发送按钮、圆角卡片）；
- **0.1.5.0**：新增独立的「检查更新」界面：显示当前/最新版本、更新内容，
  下载时显示进度条（百分比 + 已下载/总大小，可取消），下载完成后直接调起安装；
  启动时的静默检查与侧边栏入口统一到这个界面；
- **0.1.4.2**：修复「检查更新」：版本号比较支持 `V` 前缀不再崩溃、只选 `.apk` 附件、
  没附件时给出 Release 页面入口、已是最新时给出提示；下载改到缓存目录，
  安装改用 FileProvider（修复 Android 7+ `FileUriExposedException`），并处理
  「安装未知应用」权限与安装后返回继续；
- **0.1.4.1**：允许 AI 读取 http 网页（`usesCleartextTraffic=true`），配合 `fetch_webpage`；
- **0.1.4.0**：启动图标内容放大；AI 新增 `fetch_webpage` 网页读取工具；
  新增深色模式（跟随系统 / 浅色 / 深色），文件页、Whale、设置、编辑器、应用列表等已适配；
  设置里 β 的说明改为「多数新系统已封堵」，避免误导；
- **0.1.3.0**：修复鸿蒙 / 卓易通上「已安装应用」只显示本 App 的问题：
  PackageManager 枚举被限制时自动回退到 `pm list packages`，再尽量补齐名称/图标/版本；
  AI 的 `list_installed_apps` 同样回退；`launch_app` 在拿不到 launch intent 时用
  `cmd package resolve-activity` 解析组件再启动；
- **0.1.2.0**：新增「已安装应用」页面（查看/搜索/启动/应用信息/卸载）；
  Whale 对话改为 SQLite 持久化：重开自动恢复最近会话，新增「对话」列表（保留 30 天，
  可切换/新建/长按删除）；AI 新增 `list_installed_apps`、`launch_app` 工具；
  Manifest 增加 `<queries>`（启动入口可见性）；
- **0.1.1.0**：新增「零宽字符 β」：通过 DocumentsUI 的零宽字符初始路径授权 Android/data，
  授权后可在 App 内浏览该目录、直接编辑保存其中的文本文件（SAF URI）；修复「检查更新」
  仍指向旧仓库的问题；
- **0.1.0.0**：按需求把版本号调整为 0.1.0.0（versionCode 21），内容与 2.1.1 相同；
- **2.1.1**：终端提示符 `DFM` → `WSM`；Whale 增加 AI 执行环境切换（自动 / 仅系统 Shell），
  自动模式限制 proot 探测次数，鸿蒙卓易通上更快回退 `/system/bin/sh`；仓库更名为 `WhaleShell`；
- **2.1.0**：AI 接入内置 Linux（Tool Calls：执行命令、读写文件、浏览目录）；
  新增文本文件编辑器、新建文件/文件夹、重命名、删除；软件更名为 **WhaleShell Managet**；
  README 增加 AI 维护声明；新增 AI 命令执行器与编码识别单元测试；
- **2.0.0.4**：终端剪贴板（粘贴/复制）、点击任意处弹键盘、快捷按键栏与历史命令、
  启动自检 + 自动回退系统 Shell、诊断（真实命令执行测试）、执行模式设置、终端单元测试；
- **2.0.0.3**：文件页标题改为当前目录（可左右滑动）、终端设置增加启动方式；
- **2.0.0.2**：proot 默认 seccomp 加速 + 兼容模式开关；
- **2.0.0.1**：修复 arm64 设备 ABI 误判导致 Alpine 静默回退；
- **2.0.0.0**：底部导航（文件 / Whale / 终端）、Alpine 终端跨设备适配、新启动图标。

## 注意事项

1. 首次进入软件会申请存储等权限，授予即可；
2. “保护文件”功能不建议用于保护重要文件（仅能及时提醒变化）；
3. 终端里的 Alpine 文件系统位于应用私有目录，卸载应用会一并删除；`home` 目录会尽量保留；
4. AI 执行命令/写文件使用的是 App 自身权限，能操作你授权给本应用的目录；
   修改或删除重要文件前，请先确认 AI 的说明，并做好备份；
5. 「零宽字符 β」依赖系统 DocumentsUI 对零宽字符路径的处理：部分新系统（如 Android 16）
   会直接提示 “Can't use this folder”，这是系统限制；鸿蒙 / 卓易通上的效果请在真机实测。
