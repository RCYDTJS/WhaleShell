# WhaleShell Managet

**Android 文件管理器 + AI 助手 + Alpine Linux 终端**

> 当前版本：**0.1.25.0（versionCode 55）**
> 仓库：[GitCode](https://gitcode.com/Fantasm_s/WhaleShell)（主）· [GitHub](https://github.com/RCYDTJS/WhaleShell)（备用）
> 文档：[使用教程](使用教程.md) · [功能总结](功能总结.md) · [完整更新日志](CHANGELOG.md)

WhaleShell 把「文件管理、AI 助手、Linux 终端」放进同一个 App：文件页负责浏览、搜索、编辑、下载、清理与查看存储；Whale 页接入 DeepSeek，能调用 45 个工具真正操作手机；终端页内置 Alpine Linux 3.20（proot），也可切换系统 Shell。

## 下载与安装

| 渠道 | 下载 | 说明 |
| --- | --- | --- |
| **GitCode（国内主源）** | [WhaleShell_Managet_0.1.25.0.apk](https://gitcode.com/Fantasm_s/WhaleShell/releases/download/V0.1.25.0/WhaleShell_Managet_0.1.25.0.apk) | 国内访问更稳；[Release 页](https://gitcode.com/Fantasm_s/WhaleShell/releases/tag/V0.1.25.0) |
| **GitHub（海外备用）** | [WhaleShell_Managet_0.1.25.0.apk](https://github.com/RCYDTJS/WhaleShell/releases/download/V0.1.25.0/WhaleShell_Managet_0.1.25.0.apk) | 海外访问与备用下载；[Release 页](https://github.com/RCYDTJS/WhaleShell/releases/tag/V0.1.25.0) |

- APK 约 18.7 MB，debug 签名，适合自用与测试；直接覆盖安装即可，**不清应用数据**。
- 基础文件管理支持 Android 5.0+（minSdk 21）；**AI 助手 / Alpine 终端**建议 Android 8.0+，arm64-v8a 或 x86_64，预留约 300 MB 空间。
- 压缩 / 解压需要 Android 8.0+；更低版本会在入口提示，不会崩溃。
- 可以在 App 里「检查更新」：默认 GitCode，可选 GitHub，主源不可用时自动切换。
- 卸载或清除应用数据会删除聊天记录、设置、回收站和 Alpine 文件系统；升级前建议备份重要数据。

## 快速上手

1. **文件页**：打开就是当前目录。点文件夹进入；长按可看「详情 / 回收站 / 重命名」等；右上角「⋯」是当前目录相关操作（新建、排序、刷新等），全局入口在左上角抽屉。
2. **终端页**：首次打开自动解压 Alpine，出现 `终端自检通过` 和 `WSM ... $` 即可使用。Alpine 里手机的 `/sdcard` 是 `/mnt/sdcard`；终端「设置」可切换存储挂载（读写 / 只读 / 关闭）、镜像源、工具箱与后台保活。
3. **Whale 页**：右上角「API Key」填 DeepSeek Key，然后直接说需求，也可以发图片或文件。AI 默认「写入与命令需确认」；右上角「对话」里可以进入「AI 权限与操作记录」，切换只读 / 确认 / 全部自动，查看记录或撤销最近一次文件操作。建议先小范围试用并备份重要数据。

## 功能一览

### 文件与存储

- 浏览、新建、重命名、复制、移动、编辑、压缩 / 解压、打开方式、搜索、按名称 / 大小 / 时间 / 类型排序、显示隐藏文件。
- 顶栏路径可直接点击输入：支持绝对路径、`~`、相对路径、`/sdcard` 别名与 `file://`；找不到时说明原因，不离开当前目录。
- 文件 / 文件夹详情与 SHA-256；**回收站**（安全删除、恢复同名自动改名，不会覆盖）；**重复文件查找**（大小 + SHA-256）；**存储空间分析**（分类占用、最大文件 / 目录）。
- 文件变化扫描、标记 / 保护文件、桌面快捷方式；`Android/data` 提供旧 SAF 授权回退与零宽字符路径（均为实验性，取决于系统是否仍允许）。
- 多线程文件下载：分段并行、断线重试、队列、暂停 / 继续（保留临时文件与断点）、取消并清理、清空历史、保存到指定文件夹。
- **网盘分享下载**：夸克 / UC 分享链接解析、浏览目录、多选后交给下载队列；非图片文件通常需要粘贴自己已登录的 Cookie（只保存在当前页面内存，不落盘、不上传）。游客可列目录；带真实 Cookie 的成功下载未实测。

### Whale（AI 助手）

- 接入 DeepSeek；支持发送图片、任意文件、回复复制（复制全部 / 选择部分复制）与 **导出 .md**（保留 Markdown 写法，保存到 `Download/WhaleMarkdown`，不覆盖已有文件）、子智能体。
- 45 个工具：文件读写与编辑、搜索、压缩解压、重复文件、回收站（含清空 / 彻底删除单项）、读写剪贴板、存储分析、媒体处理、应用与系统状态、下载任务、网盘分享解析、Alpine 命令等。
- **AI 权限**（0.1.22.0）：只读 / 写入与命令需确认（默认，推荐） / 全部自动，可在「对话 → AI 权限与操作记录」切换。
- **操作记录与撤销**：本地记录最近 40 条 AI 操作；「撤销最近一次」支持普通文件的写入 / 重命名 / 移动 / 复制 / 删除。命令、下载、安装、应用管理等不可撤销。
- AI 命令优先在 Alpine 内执行，涉及手机存储的路径会自动映射；Alpine 不可用时自动回退系统 Shell。危险命令会被拦截。

### Alpine Linux 终端

- 内置 Alpine 3.20（proot，arm64-v8a / x86_64），启动自动探测配置与自检；不可用时自动回退系统 Shell（卓易通 / HarmonyOS 等兼容层常见）。
- `/mnt/sdcard` 挂载手机存储；支持读写、只读（Landlock 强制不可写）、关闭（涉及存储的命令改走系统 Shell）三种模式。
- **Alpine 工具与镜像源**：一键安装 git、curl、Python 3、Vim、unzip、p7zip、tmux；镜像可选阿里云（默认）、清华 TUNA、中科大 USTC、Alpine 官方。
- 前台服务「后台保活」降低长任务被系统回收的概率；极端省电策略仍可能中断。
- 命令查询收录 115 条常用命令，标注 Alpine / 系统 Shell 差异与危险提示；危险删除命令执行前二次确认，AI 直接拒绝。
- 快捷按键栏、粘贴 / 复制 / 长按选择、历史命令、诊断工具；提示符前缀 `WSM`。

### 外观与交互

- 「Ocean Glass 2.0」深海蓝 + 冰蓝玻璃视觉；0.1.21.1 起升级为带高光、折射和亮边的 **Liquid Glass**；启动页为圆徽 Logo。
- 深色 / 浅色模式与各页面卡片、输入框、弹窗均已适配。
- 底部导航为跟手拖拽、松手回弹的液态玻璃滑动胶囊；键盘弹出时自动让位。
- 文件类型图标按扩展名区分（图片、视频、音频、压缩包、安装包、文档、Markdown、代码等）；侧边抽屉与更多菜单重新归类；内置新手指引。
- **0.1.25.0**：左侧抽屉分为「传输与下载 / 其他工具 / 文件与空间 / 系统与设置」，「其他工具」集中放网盘分享下载与蓝牙聊天；Toast 统一为固定深蓝底 + 白字，深色模式也能看清；终端存储映射提示每次会话只提醒一次，系统 Shell 不再误报 Alpine 映射。

### 蓝牙聊天（0.1.23.0 新增）

- 两台手机靠近后使用**经典蓝牙 RFCOMM / SPP** 直连，不耗流量。
- 先到系统蓝牙设置配对；双方打开「蓝牙聊天」，一台点「等待对方连接（监听）」，另一台在「已配对设备」里点对方发起连接。
- 消息只存在内存里（最多 200 条、单条 2000 字），退出即清空；不主动扫描附近设备。
- 已实测：页面入口、权限申请、监听成功、断开连接、未连接时发送会被拦截且保留输入。**两台真机之间的实际收发未验证**。

## 安全与已知限制

- AI 默认「写入与命令需确认」；「全部自动」风险最高，只建议可信任务。撤销仅覆盖普通文件操作，命令、下载、安装等不可撤销。请自行备份重要数据。
- AI API Key 只保存在本机；发送给 AI 的内容会经 DeepSeek 接口处理，敏感文件请谨慎发送。
- Android 11+ 对 `Android/data` 的限制取决于系统；旧授权只能读取 WhaleShell 自己仍被系统保留的授权，不能借用其它 App 的授权；新装用户通常没有旧授权。
- Alpine 依赖 proot；部分鸿蒙 / 卓易通环境会自动改用系统 Shell，没有 `apk` 包管理；系统 Shell 与 App 同权限，危险命令确认不能省略。
- 网盘分享下载走公开分享接口，可能随平台调整失效；只应下载你有权访问的内容，请勿传播侵权内容。
- 蓝牙聊天只列出系统已配对设备，暂不支持主动搜索；双机真实传输仍待验证。
- 本项目没有 root 权限；受限目录、系统应用卸载等操作会被系统拦截并给出提示。

## 构建与测试

环境：JDK 17+（开发机为 JDK 21）、Gradle 8.13、AGP 8.13.2、compileSdk 36、minSdk 21、targetSdk 28。

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

- 当前测试：**43 个测试类、533 个用例，0 失败、0 错误、2 跳过**（两个符号链接用例在 Windows 上按预期跳过）。
- APK 产物：`app/build/outputs/apk/debug/app-debug.apk`。
- 发布：`update.json` 与 `latest` 标签是检查更新的备用通道；每次发版需更新根目录 `update.json` 并作为 Release 附件上传，同时移动 `latest` 标签。本次 0.1.25.0 已同步发布到 GitCode 与 GitHub。

## 目录结构

```text
app/src/main/java/com/DR/RF/
├─ main/        文件页、底部导航、快捷方式
├─ page/        设置、检查更新、下载、回收站、重复文件、存储分析、网盘分享、蓝牙聊天等页面
├─ download/    多线程下载引擎、下载中心、前台服务
├─ whale/       AI 助手页面、工具集、子智能体、附件、AI 权限与撤销
├─ pan/         夸克 / UC 分享解析与取链
├─ terminal/    AlpineRuntime / TerminalSession / AlpineExec / 终端 UI / 命令查询
└─ filelogic/   文件扫描、搜索、压缩、详情、回收站、重复文件、存储分析等纯逻辑
app/src/main/assets/alpine/{arm64-v8a,x86_64}/   Alpine rootfs
app/src/main/jniLibs/{arm64-v8a,x86_64}/         proot 等依赖
app/src/test/java/com/DR/RF/                     单元测试
```

## 文档

- [使用教程.md](使用教程.md)：精简版入门与操作速查；[详细版归档](docs/archive/使用教程-详细版-0.1.23.0.md) 保留旧版逐项长文。
- [功能总结.md](功能总结.md)：精简版功能清单、45 个 AI 工具与限制；[详细版归档](docs/archive/功能总结-详细版-0.1.23.0.md) 保留旧版详述。
- [CHANGELOG.md](CHANGELOG.md)：完整更新日志、历史版本说明与注意事项。
- [terminal-assets-notes.md](terminal-assets-notes.md)：Alpine / proot 二进制资产来源与校验。

## 维护说明

- 本项目自 2026 年 12 月起由 AI 编码代理在仓库所有者授权下持续维护；人类负责提出需求、验收与产品方向。
- AI 提交信息以 `AI:` 开头；每次改动先通过单元测试与 `assembleDebug`，再推送并发布。
- 发现构建问题、行为异常或有功能建议，欢迎提交 Issue。
- 许可证：GNU GPL-3.0（见 [LICENSE](LICENSE)）。
