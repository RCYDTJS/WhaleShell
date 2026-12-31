# WhaleShell Managet

**Android 文件管理器 + AI 助手（可操作内置 Linux）+ Alpine Linux 终端**

> 当前版本：**0.1.23.0（versionCode 53）正式版**（基于 0.1.22.0；新增「蓝牙聊天」：两台手机经典蓝牙直连、不耗流量）
> 仓库地址：<https://gitcode.com/Fantasm_s/WhaleShell>
> 用户手册：**[使用教程.md](使用教程.md)**（从安装到每个功能的完整操作步骤）
> 本次发布：GitCode <https://gitcode.com/Fantasm_s/WhaleShell/releases/tag/V0.1.23.0> ｜ GitHub <https://github.com/RCYDTJS/WhaleShell/releases/tag/V0.1.23.0>

---

## 🚀 快速上手（新用户先看这里）

**适合什么设备**

- 基础文件管理：Android 5.0+（minSdk 21）即可；**AI 助手 / Alpine 终端**建议 Android 8.0+、arm64-v8a 或 x86_64 设备，预留约 300MB 存储空间。
- Android 11+ 对 `Android/data` 有系统限制：可试「设置 → 实验性功能」里的旧 SAF 授权 / 零宽字符路径，但并非所有系统都可用。

**下载与安装**

- 到下面的渠道下载 `WhaleShell_Managet_*.apk`，允许「安装未知应用」后安装。新版可直接覆盖旧版，不清应用数据（debug 签名，仅自用/测试）。
- 详细功能、更新记录与已知限制见 [使用教程.md](使用教程.md) 和 [功能总结.md](功能总结.md)。

**第一次启动**

1. **文件页**：打开就是当前目录；点文件夹进入，长按有「详情 / 回收站 / 重命名」等；右上「⋯」只放当前目录相关操作（新建、排序、刷新等），全局工具在左上角侧边抽屉。
2. **终端**：底部点「终端」，首次会自动解压 Alpine，等到出现 `终端自检通过` 和 `WSM ... $` 就能用；`/sdcard`、`/storage/emulated/0` 在 Alpine 里是 `/mnt/sdcard`。可在终端「设置」里改存储挂载（读写 / 只读 / 关闭）、镜像源和后台保活。
3. **Whale（AI）**：底部点「Whale」→ 右上「API Key」填 DeepSeek Key → 直接说需求，可发图或发文件。AI 会读写手机文件、执行命令；默认「写入与命令需确认」，可在 Whale 右上「对话 → AI 权限」切换只读 / 确认 / 全部自动，并查看操作记录、撤销最近一次文件操作。首次建议先小范围试用并备份重要数据。

**下载渠道**

| 图标 | 渠道 | 用途 |
| :---: | --- | --- |
| 🟧 | **GitCode**（国内主源） | 下载最新 APK、国内检查更新 · <https://gitcode.com/Fantasm_s/WhaleShell> |
| 🐙 | **GitHub**（海外备用） | 海外访问与备用下载 · <https://github.com/RCYDTJS/WhaleShell> |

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

界面采用底部导航：**文件 / Whale / 终端**。0.1.14.0 加入文件搜索、压缩 / 解压、
文件打开方式与终端命令查询，并重写了使用教程；0.1.15.0 进行全站界面美化（Ocean Glass 2.0）；
0.1.15.1 修复「检查更新」在 GitCode 公共 API 限流（HTTP 429）时直接失败的问题；
0.1.16.0 新增「点击路径输入路径访问文件夹」与「多线程文件下载（可保存到指定文件夹、后台继续、可取消）」；
0.1.16.1 修复 0.1.16.0 在 Android/data 等受限目录里「点文件夹进不去、进得去出不来」的导航 bug；
0.1.17.0 新增 **文件排序 / 隐藏文件、文件详情与 SHA-256、回收站、重复文件查找、存储空间分析** 五个功能，
AI 工具从 17 个增加到 23 个；
0.1.18.0 新增 **旧 SAF 授权回退（MT 管理器式，只读取 WhaleShell 自己仍被系统保留的旧授权）**、
**AI 回复复制（复制全部 / 选择部分复制）**，AI 工具从 23 个增加到 **34 个**（主智能体 34、子智能体 33），
新增压缩 / 解压、文件搜索、文本精细编辑、媒体处理、包管理与系统状态等 11 个工具。

> 完整的功能清单（用户视角）见 **[功能总结.md](功能总结.md)**；
> 从安装到每个功能的操作步骤见 **[使用教程.md](使用教程.md)**。

## 主要功能

### 界面（0.1.15.0「Ocean Glass 2.0」）

- **全站统一视觉**：文件、搜索、Whale、终端、命令查询、设置、关于、更新、进程、应用、编辑器等页面，
  统一「深海蓝渐变 + 冰蓝玻璃」：圆角渐变顶栏（标题 + 副标题）、22dp 大圆角卡片、柔和描边、彩色图标底块；
- **文件页**：两行玻璃顶栏——大标题=文件夹名、小字=完整路径、右侧「N 项」胶囊；圆形玻璃按钮
  （菜单 / 搜索 / 更多）；八类彩色文件图标（文件夹、文档、图片、压缩包、安装包、音频、视频、其它）+ 右侧箭头；
  空文件夹有提示；
- **悬浮胶囊底部导航**：文件 / Whale / 终端三页统一自绘悬浮栏，选中项有浅蓝胶囊底；
- **侧边抽屉**：深海渐变品牌卡（WhaleShell / Managet / 版本号）+ 线性图标菜单；
- **搜索页**：玻璃搜索框（聚焦描边、清空按钮）、分段范围选择、状态卡、独立结果卡片、空状态卡；
- **命令查询页**：固定深色终端美学——青色玻璃搜索框、胶囊分类、命令小图标 + 代码条卡片、深色圆角详情对话框；
- **终端 / Whale**：终端为渐变圆角顶栏 + 状态胶囊 + 玻璃输出面板 + 圆角快捷按键；Whale 为品牌顶栏 +
  提示条 + AI 头像卡片气泡 / 用户渐变气泡 + 浮起输入卡；
- **设置 / 关于 / 更新**：彩色图标卡与更大行高、品牌 hero、版本 hero 卡；全站弹窗改为 28dp 圆角并随深浅色切换；
- 浅色 / 深色模式、旋转、键盘弹出（暂时收起悬浮底栏/提示）均已适配；功能、文案含义与数据不变。

### 文件

- 浏览目录：顶栏两行显示「文件夹名 + 完整路径 + 项目数」，路径过长时中间省略；
- **点击路径输入访问（0.1.16.0）**：点顶栏第二行的路径（或右侧「✎ 输入路径」）弹出输入框，支持绝对路径、
  `~`（内部存储根目录）、`~/Download`、相对当前目录的路径、`/sdcard` 等别名与 `file://` 地址；
  粘贴文件路径会自动定位到它所在的文件夹；输入不存在 / 是文件 / 无权限时在弹窗里说明原因、不离开当前目录；
  弹窗带「~ 内部存储 / ~/Download / 当前目录」快捷按钮与「复制当前路径」；
- **Android/data 导航修复（0.1.16.1）**：开启「零宽字符 α」时，**点击文件夹、输入路径、返回上级、搜索 / 快捷方式定位**
  都统一尝试「普通写法 / 去零宽写法 / 零宽写法」并记住实际可读的那个路径；不再出现「输入路径能进、
  点文件夹进不去」。**返回上级会自动跳过当前不可读的受限目录**，一路找到最近的可读上级
  （例如从 `/Android/data/包名` 返回 `/Android/data`；若它也不可读则回到 `/storage/emulated/0`），
  不会再把用户困在私目录里只能重新输入路径；路径栏与复制出的路径会去掉不可见零宽字符，显示正常路径；
- **排序与隐藏文件（0.1.17.0）**：右上角 `⋮` →「排序与显示…」：可按名称 / 大小 / 修改时间 / 类型排序，升序或降序
  （文件夹始终在前）；可显示以 `.` 开头的隐藏文件 / 文件夹；设置保存在 `file_view`，下次打开继续生效；
- **文件详情与 SHA-256（0.1.17.0）**：长按 →「详情 / SHA-256」：文件显示类型、大小、修改时间与 SHA-256
  （可一键复制）；文件夹递归统计文件数、子文件夹数与总大小（最多 10 万项，超出 / 无权限会注明）；
- **回收站（0.1.17.0）**：长按 →「移入回收站」（文件夹连同内容），侧边栏 / 更多菜单 →「回收站」可查看、恢复、
  彻底删除或清空；恢复时若原位置已有同名文件会自动改名 `name (已恢复).ext`，不覆盖；回收站位于
  `Android/data/com.DR.RF/files/trash`（与共享存储同一文件系统，移入通常瞬时完成）；原「删除」改名为
  「彻底删除」（永久删除，不可恢复，仍有确认框）；卸载 / 清除应用数据会清空回收站；
- **重复文件查找（0.1.17.0）**：侧边栏 →「重复文件查找」：默认扫描当前目录（可改路径 / `~`），先按大小分组再对候选算
  SHA-256，列出重复组、每组副本与可释放空间；默认每组保留第一个、其余副本勾选，也可自行调整，然后一次性
  「移到回收站」（可恢复）；**超大重复组（>30 个副本）为安全起见默认不勾选，且每组最多列出前 30 个**；
  扫描只读、可停止（最多 3 万文件 / 25 秒）；清理后自动重新扫描；
- **存储空间分析（0.1.17.0）**：侧边栏 →「存储空间分析」：只读扫描目录（默认内部存储根目录，可改路径），显示
  总大小 / 文件与文件夹数 / 所在存储容量与可用空间、按类型占用（图片 / 视频 / 音频 / 文档 / 压缩包 / 安装包 / 其他）、
  最大文件 Top 20 与最大一级子目录 Top 20；点击条目可跳到所在文件夹；可停止，达到 12 万项 / 25 秒会注明为部分结果；
- **文件下载（0.1.16.0）**：文件页右上角 `⋮` →「下载文件…」，或侧边栏 →「文件下载」进入下载页：
  粘贴 / 输入 http(s) 文件直链，选保存文件夹（默认当前目录，可输入路径或点「选择」用应用内文件夹选择器；
  不存在会自动创建），选 1 / 2 / 4 / 8 线程（默认 4），点「开始下载」；实时显示文件名、百分比、
  已下载 / 总大小、速度、剩余时间；**文件 ≥ 1MB 且服务器支持 Range 时按所选线程数分段并行**，
  否则自动单线程，分段失败也会自动回退单线程；每条分段中断后从已写入位置续传（最多 3 次尝试）；
  支持 301/302/303/307/308 跳转与跳转链 Cookie、`Content-Disposition`（`filename*` UTF-8）文件名、
  chunked 未知大小、按 MIME 补扩展名；同名文件不覆盖，自动改为 `name (1).ext`（进度与通知显示最终名）；
  先写同目录隐藏 `.part` 临时文件，成功后改名，取消 / 失败自动清理；通知栏显示进度、可取消，
  **退出下载页 / 按 Home 不中断**，完成后通知点开直接定位到下载的文件；返回下载页可恢复进度 / 结果；
  返回 HTML 的网页分享链接会明确提示改用浏览器复制真正直链（不保存成 HTML）；403 等错误给出中文原因；
  「高级选项」可填 Referer / Cookie / User-Agent（仅本次下载、保存在内存，不写入设置）；
- **打开方式（0.1.14.0）**：点击文件时可选择三种方式——
  - **直接打开（默认）**：文本（≤2MB）进内置编辑器；其它文件（或超过 2MB 的文本）显示文件信息，
    信息框里还能再选「用其它应用打开」「Whale 打开」；
  - **用其它应用打开文件**：通过 FileProvider 生成 `content://` 地址，弹系统选择器交给能打开它的 App；
  - **Whale 打开**：把文件作为附件发给 Whale AI（图片默认提示「看看这张图片」）；
  - 长按「打开方式…」可临时选一次（不改默认）；设置 →「文件 → 点击文件的打开方式」改默认；
    搜索页点击文件也按这个默认打开方式；
- **文件搜索（0.1.14.0）**：工具栏放大镜进入；范围可选「当前目录」（默认，递归子目录）或「整个存储」；
  在后台线程按文件名（不区分大小写）搜索文件和文件夹，实时显示已扫描 / 找到数量；
  可随时点「停止」（保留已找到的结果）；按 Home 切到后台时搜索会继续（真正的后台搜索），旋转屏幕不中断；
  按返回键 / 关闭搜索页会取消搜索并离开页面，页面被系统销毁时取消；单次最多 500 条，达到上限自动停止；
  点击文件按默认打开方式打开，点击文件夹回文件页定位，长按可「打开所在目录 / 复制路径」；
- **压缩与解压（0.1.14.0）**：
  - 长按「压缩…」→ 选 ZIP 或 tar.gz，保存到源所在目录，重名自动加 `(1)`；先写同目录的
    `ws-<名称>.<随机数>.part` 临时文件（不会动你已有的 `.part` 文件），成功后才改名，取消 / 失败不留半成品；
  - 长按「解压到…」→ 先弹出「解压到哪？」对话框：默认同名新文件夹（重名自动递增），可改目标路径，
    默认跳过已存在文件、可勾选「覆盖已存在的文件」；后台执行、显示进度、可取消；
  - 支持解压 zip / tar / tar.gz / tgz / tar.bz2 / tbz2 / 单文件 gz；压缩只支持 ZIP 与 tar.gz；
    rar / 7z / xz 暂不支持；**需要 Android 8.0 及以上**（低版本点「压缩…」/「解压到…」会直接提示
    「当前系统版本过低，压缩/解压功能需要 Android 8.0 及以上」，不会崩溃）；
  - **失败与跳过分开统计**：加密 zip / 坏条目 / 读写失败等算「失败」——全部条目失败时显示「解压失败：
    N 项未能解压（首条原因）」并清理本次新建内容；部分失败时显示「失败 N 项」；失败数不超过 10 条时显示
    「失败详情：前 3 条」，超过 10 条时显示「有 N 项未处理（仅列出前 10 条）：前 3 条…」；已存在未覆盖、
    不安全条目、符号链接等算「跳过」；
  - Zip Slip 防护（拒绝 `../`、绝对路径等越界条目），跳过 tar 符号 / 硬链接与 zip 符号链接；**旋转屏幕
    不会中断**压缩 / 解压（页面不重建，进度框与后台任务保留），按 Home 任务继续；按返回真正退出文件页
    才会取消并清理本次新建的文件和空目录；点「取消」或失败时也会清理本次新建内容（已覆盖的旧文件无法还原）；
    解压不保留权限位与修改时间；
- **文本文件编辑器**：文本文件默认「直接打开」进编辑器编辑、保存；自动识别 UTF-8 / GB18030 / UTF-16 编码，
  保存时沿用原编码；超过 2MB 或二进制文件不直接进编辑器（显示文件信息）；
- **新建文件 / 新建文件夹**：工具栏右上角菜单；
- **重命名 / 删除**：长按文件（目录可递归删除），保护中的文件会有额外提示；
- **旧 SAF 授权（0.1.18.0，MT 管理器式）**：设置 →「实验性功能」新增「旧授权（Android/data）」一行（在零宽字符 β 之后），
  进入设置会自动后台扫描，显示「发现 N 个旧授权 · 可用 M 个（可读写 K 个）」；点击弹出自定义列表
  （路径、只读 / 可读写、提供方、是否可用），点可用项用 SAF 浏览页打开。文件页 `⋮` →「Android/data（β）」
  不再只看已保存的授权，而是由 SAF 浏览页按「显式传入 → 已保存的 `saf_data_tree_uri` → 自动扫描旧授权」寻找：
  优先 `Android/data`、`Android/obb` 及子目录，其次其它 `externalstorage` 树（同一路径去重，优先可读写 / 较新）；
  都没有时弹「没有可用的 SAF 授权」引导（重新授权零宽 β / 查看旧授权列表 / 关闭）。
  **只能读取系统仍为 WhaleShell 自己保留的持久化 SAF 树授权，不能读取或借用 MT 管理器等其它 App 的授权**；
  新装且没有旧授权的用户无法靠它访问 `Android/data`；卸载 / 清除应用数据 / 授权被撤销后没有旧授权可恢复；
  只读授权下文本只能查看、不能保存（详见注意事项 15）；
- **Android/data（β）**：设置里通过系统文件选择器的「零宽字符路径」授权后，
  可在 App 内浏览 `/sdcard/Android/data` 并编辑其中的文本文件（Android 11+ 普通 File API 无法访问）；
  0.1.18.0 起保存的授权丢失 / 失效时会自动回退到 WhaleShell 自己的旧授权，仍找不到则给出可操作引导；
  **Android 16（API 37）上 β 的新授权选择器已无法选中 `Android/data`**（详见注意事项 5、15）；
- **已安装应用**：侧边栏「已安装应用」查看应用名/包名/版本，支持搜索、点击启动、
  长按查看应用信息或卸载；鸿蒙 / 卓易通上 PackageManager 枚举受限时自动回退 `pm` 命令；
- **深色模式**：设置页可切换「跟随系统 / 浅色 / 深色」，主要页面、对话框、气泡都适配；
- **半透明玻璃界面**：文件列表、返回上级按钮、底部导航、顶栏都是半透明毛玻璃，
  自定义壁纸能透出来；文件列表占满剩余高度，「返回上级」固定在底部；
  自动扫描只在后台静默进行，手动「扫描变化」才展开结果面板（可收起）；
- 扫描进度实时显示；返回上级、无权限目录等边界情况已处理；
- 文件变化实时监控（通知）、长按标记/保护文件；
- **长按菜单**：打开方式…、发送给 AI、用终端打开、创建桌面快捷方式、压缩…、解压到…、编辑、
  重命名、删除、标记、保护（按文件类型和标记 / 保护状态动态显示）。

### 跨应用关联与桌面快捷方式

- **跨应用打开 / 分享**：App 声明了 `VIEW`（`file://`、`content://`、`*/*`）与
  `SEND` / `SEND_MULTIPLE` 的 intent filter。在其它 App 里「用 WhaleShell 打开」或「分享到 WhaleShell」后，
  会弹出一个选择框：
  - **发送给 Whale AI**：文件直接作为附件进入 Whale，文本内容内联，AI 不用切换目录；
  - **用终端打开所在目录**：打开终端（默认系统 Shell）并自动 `cd` 到文件所在目录、`ls -l` 列出来；
  - **在文件管理器中定位**：跳到该文件所在目录；
- **接收说明**：`content://` 分享进来的文件会先复制到应用私有目录 `files/whale_files/<时间戳>/`，
  避免授权过期后打不开；设置页「跨应用关联 → 测试：发送一个文件」可以完整走一遍这个流程；
- **桌面快捷方式**：长按文件/文件夹选「创建桌面快捷方式」。Android 8.0+ 走
  `ShortcutManager.requestPinShortcut`（系统会弹确认框），更老的系统用 launcher 的
  `INSTALL_SHORTCUT` 广播；点快捷方式打开 App 并直接跳到该文件所在目录；
- 设置页「跨应用关联 → 系统默认应用」（原「默认打开方式」改名）可跳到系统应用信息页，
  把某些类型默认交给 WhaleShell；注意它与「文件 → 点击文件的打开方式」方向相反：
  前者是别的 App 把文件交给 WhaleShell，后者是 WhaleShell 把文件交给别的 App / AI。

### 进程管理

侧边栏「进程管理」，顶部两个标签切换（类似抓包软件）：

- **本应用**：WhaleShell 进程的 PID、内存占用（PSS）、线程数、运行时长，
  以及文件扫描、Whale AI 回复、终端会话、文件监控、更新下载五个任务的实时状态（运行中 / 空闲）；
- **系统应用**：已安装应用数量、可用/总内存，以及最近 30 分钟使用过的其他应用
  （图标、名称、包名、最近使用时间，点击进入应用信息页）。

> 系统限制：Android 不允许普通应用枚举其他应用的进程，只能通过「使用情况访问」
> 读取最近使用记录；未授权时页面里会给出「去授权」入口。

### Whale（AI 助手）

- **DeepSeek 对话**，保留多轮上下文；
- **让 AI 看图和文件**：点输入框左边的图片按钮选一张图，或点「📎」选任意文件；
  在文件页长按文件选「发送给 AI」；其它 App 里用 WhaleShell 打开/分享文件也会送到这里。
  图片自动切换支持视觉的 `deepseek-flash` 模型；文本文件（UTF-8/GB18030/UTF-16，≤256KB）
  会把内容直接内联进消息，AI 打开就知道文件在哪、内容是什么，**不需要再 list_dir 或 cd 到目录**；
  二进制文件只给绝对路径，需要时让 AI 用工具分析；
- **子智能体**：遇到「整理这个目录」「批量分析这几个文件」这类相对独立的任务，AI 可以调用
  `run_subagent` 派一个子智能体去做。子智能体有自己的上下文、能自己调用文件和命令工具，
  最后只把结论交回来，不会把大量中间输出塞进主对话；一次提问最多 2 个、不能再嵌套，且有 3 分钟上限；
  **子智能体可用 33 个工具**（与主智能体相同的工具集，但不含 `run_subagent`）；
- **对话持久化**：会话保存在 SQLite，重开 App 自动恢复最近对话；顶部「对话」可查看近期会话列表
  （保留 30 天，超过 30 天自动清理），支持切换、新建、长按删除；
- **AI 回复复制（0.1.18.0）**：每条 AI 回复（含欢迎语、历史记录里的回复、最终回答）下方都有两个小胶囊
  **「复制全部」**、**「选择部分复制」**；长按 AI 气泡还会弹出「复制 AI 回复」菜单（复制全部 / 选择部分复制 / 取消）。
  - **复制全部**：写入系统剪贴板，Toast「已复制全部回复（N 字）」；
  - **选择部分复制**：弹出可滚动的「选择部分复制」对话框，正文是原生可选文本——先长按文字自动选中词并出现
    手柄 / 系统菜单，拖动两端手柄调整选区，再点底部「复制选中」→ Toast「已复制选中内容（N 字）」；
    也可以直接用系统弹出的「复制」菜单；没选就点会提示「请先长按文字并拖动两端手柄选择要复制的部分」；
    对话框里也有「复制全部」「取消」，选区为空 / 起止颠倒 / 越界都有保护；
  - 只有 AI 回复有复制按钮，**用户消息、工具执行记录（等宽小卡）不添加**；手动取消 / 关闭对话框不改聊天内容；
    仅写入系统剪贴板，不涉及 API Key，不提供「导出为文件 / 分享」；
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
  - **图片管理**：`list_images`（列出目录/子目录里的图片，带分辨率、大小、修改时间）、
    `image_info`（单张图片的格式、分辨率、宽高比、大小）、`copy_file` / `move_file` / `rename_file`
    （复制、移动、重命名，整理相册用）、`set_wallpaper`（把图片设为桌面壁纸）；
  - `run_subagent`：把独立小任务交给子智能体，返回它的结论（见上）；
  - **0.1.18.0 新增 11 个工具（共 34 个；子智能体 33 个）**：
    - `compress_files` / `extract_archive`：把文件或文件夹压缩成 zip / tar.gz（`tgz` 亦可），
      以及解压 zip / tar / tar.gz / tgz / tar.bz2 / tbz2 / 单文件 gz；压缩默认输出到源同目录
      `<源名>.zip` / `.tar.gz` 并自动避让同名（如 `<源名> (1).zip`），`overwrite=true` 才覆盖（先备份旧包，
      成功后才丢弃旧版本）；解压默认到压缩包同目录去扩展名的同名新目录，已存在文件默认跳过不覆盖；
      内置 Zip Slip 路径穿越防护、跳过符号链接 / 特殊条目，条目上限 20 万、总写出 8GiB，目标须在手机存储或
      App home 子目录内；**rar / 7z 不支持**（明确报错）；压缩 / 解压需要 Android 8.0+；
    - `search_files`：按文件名（包含或 `*` / `?` 通配，忽略大小写除非 `case_sensitive`）、内容（字面文本，
      自动识别 UTF-8 / UTF-16 / GB18030，返回行号 + 片段）、大小、修改时间递归搜索；只读，默认最多 50 条
      （1–200）、3 万文件、20 秒（1–60 秒），自动跳过无权限目录、符号链接 / junction 与回收站，
      内容搜索单文件 >1MB 跳过、总量 64MB，达到上限会注明截断 / 超时 / 不完整；
    - `edit_file`：文本精细编辑——`replace`（字面替换，非正则）、`append`、`insert_lines`、`replace_lines`、
      `delete_lines`；保留原编码（UTF-8 / UTF-8 BOM / UTF-16LE / BE BOM / GB18030）与换行风格，
      默认备份为 `<原名>.whale.bak`（覆盖上一次备份，`backup=false` 不动旧备份），先写临时文件再替换、失败回滚；
      二进制 / 超过 2MB / 结果超过 2MB 拒绝，单次新文本 ≤1MB 字符；
    - `process_image` / `media_info`：图片压缩、缩放、格式转换（`jpeg` / `png` / `webp`，质量 1–100、最大宽高，
      等比不放大，按 EXIF 1–8 方向摆正，重新编码不保留 EXIF 等元数据，JPEG 透明处铺白、PNG 无损，
      默认 `_compressed` 命名并自动避让，原地替换需 `overwrite=true`）与图片 / 音频 / 视频信息读取
      （格式、尺寸、大小、时长、分辨率、码率、采样率、声道、标题 / 艺术家 / 专辑、编码轨道等）；
    - `get_app_info` / `install_apk` / `uninstall_app` / `open_app_settings`：应用详情（标签、版本、UID、
      安装来源、APK 路径与大小、声明 / 已授予权限、系统允许时的占用统计；PM 受限时用 `pm path` + APK 解析回退）；
      调起系统安装确认页（不静默安装，先校验 APK、暂存到 cache，未授予「安装未知应用」时先打开授权页并提示重试，
      优先选定系统安装器）；调起系统卸载确认页（不能卸载 WhaleShell 自身，系统应用可能无法卸载，需用户手动确认）；
      打开系统「应用信息」页（仅导航）；
    - `system_status`：只读查询电池 / 内存 / 存储 / 网络 / 设备状态（`section=all` 默认，或 `battery` / `memory` /
      `storage` / `network` / `device`，可逗号分隔）；不读取 SSID / MAC / IMEI，部分字段设备不提供时会省略并注明；
  - 系统提示词新增第 20–26 条与安全规则：压缩 / 解压、转换图片、安装 / 卸载前先确认对象与目标路径；
    默认不覆盖已有文件，只有用户明确同意才传 `overwrite=true`；修改文本前先 `read_file`，
    优先用 `edit_file` 而不是 `sed` / 重定向，整篇重写才用 `write_file`；安装 / 卸载必须由用户在系统确认页
    手动确认，不能绕过；工具报错、上限截断要如实告诉用户；安装 / 卸载前先确认应用名与包名，卸载前必须确认；
    未新增 rar / 7z 压缩解压、OCR / 人脸、PDF 文本抽取、批量图片处理、视频转码 / 截帧、APK 签名校验 /
    拆分 APK 安装、下载文件等能力（详见注意事项 17、18）；
  - **可以这样对 AI 说**：「把 `/sdcard/Download/search` 压成 zip」「解压 `/sdcard/Download/demo.tar.gz`」
    「在 Download 里找内容包含 `needle` 的 txt」「把 alpha.txt 第 2 行的 old 改成 new」
    「把这张图缩到 800 宽、转成 webp」「这个视频多长、什么分辨率」「看看 WhaleShell 自己的权限和占用」
    「安装 `/sdcard/Download/whaletest.apk`」「卸载 `com.example.whaletest`」「手机还剩多少空间、电池温度多少」；
    完整示例、参数与限制见 [使用教程.md](使用教程.md) 8.5；
- 聊天界面会显示每次工具调用的命令与结果，过程透明；
- 右上角「Linux: 开/关」可一键关闭 AI 的 Linux 权限（关闭后只保留普通聊天）；
- **执行环境可切换**：点击顶部状态栏，在「自动（优先 Alpine）」和「仅系统 Shell（/system/bin/sh）」
  之间切换。鸿蒙 NEXT（卓易通）等 proot 不可用的环境建议选「仅系统 Shell」；
- 系统提示词包含软件信息（包名、版本、Android/ABI）与工具使用规则（0.1.18.0 新增第 20–26 条工具说明与安全规则），
  并要求修改重要文件前先说明。

> 首次让 AI 执行命令时，会自动解压 Alpine rootfs 并探测可用的 proot 配置（自动模式最多探测 2 个配置，
> 约十几秒；鸿蒙容器上会较快回退系统 Shell），之后复用缓存，速度会快很多。

### 终端

- 两种运行方式：**Alpine（proot）** / **系统 Shell**，启动时自动检测、自动回退；
- 启动自检：依次探测多种 proot 配置（seccomp 加速、link2symlink、/proc 绑定、登录 shell），
  并用真实命令（`ls /`）验证；不可用时自动改用系统 Shell 并缓存结果（设置里可重新探测）；
- 快捷按键栏（Termux 风格）：在键盘上方固定两行按键，第一行 粘贴 / 复制 / 键盘 / 诊断 / 历史命令 ↑↓ / 符号，
  第二行常用符号 `/ | - ~ & $ *`，符号面板里还有完整字符集；
  弥补部分系统“安全键盘”没有剪贴板、符号难输入的问题；键盘弹出时自动隐藏底部导航，给终端让出空间；
- 点击终端任意位置弹出键盘，回车执行后可直接继续输入，无需再次点击；
- 长按终端内容可弹出可选择文本的对话框（复制全部），长按“粘贴”= 粘贴并执行；
- 诊断：输出设备信息、4 种 proot 配置探测结果、真实命令执行测试、apk 可用性，结论直接打印在终端里；
- 设置项：ABI 选择、兼容模式（关闭 seccomp 加速）、启动方式（Alpine / 系统 Shell）、
  执行模式（自动 / 交互式 / 逐条命令）、proot 配置（重新探测）、查看存储路径、
  清除 Alpine 文件系统、重启终端；
- **Alpine 的 `/home` 与手机存储**：Alpine 里只有终端自己的 `/home`（App 私有目录 `files/Linux/home`，
  **不是手机共享存储**，看不到 `/sdcard`；卸载或清除 App 数据会一起删除）；系统 Shell 可直接访问 `/sdcard`；
- **从文件页/其它 App 打开**：会强制使用系统 Shell（Alpine 内部看不到 `/sdcard`），
  启动后自动 `cd` 到文件所在目录并列出文件；
- **命令查询（0.1.14.0）**：终端顶栏「命令」按钮 →「命令查询」页；支持实时搜索（命令名、中文说明、
  示例、关键词；多个关键字空格分隔、全部命中）和分类筛选（`全部` + 文件与目录 / 文本处理 / 搜索与查找 /
  压缩与解压 / 权限与用户 / 网络 / 进程与系统 / 磁盘与存储 / 包管理 / 危险命令，共 10 类）；
  收录 **115 条**常用命令，每条有中文说明、示例（可直接执行，或只需按需替换路径 / 用户名 / IP / PID /
  前置文件，如 `notes.txt`、`docs`、`test.img`，提示里会说明）和提示，标注 Alpine 与系统 Shell 的差异
  （`apk`、Alpine 的 `/home` 与系统 Shell 的 `/sdcard`、需 `apk add` 的工具、`sudo` 等）和危险警告
  （危险命令在列表里标红）；点条目看详情，「填入终端」只把示例填进输入框（不自动执行，已有输入会补空格追加），
  「复制示例」只复制到剪贴板；示例路径可按需修改；
- **危险命令确认**：`rm -rf /`、`rm -rf /*`、`rm -rf /sdcard`、`rm -rf ~` 这类会清空根目录、
  手机共享存储、终端 home（App 私有目录）或 App 数据的递归删除命令，执行前会弹「危险命令确认」说明后果；
  取消后命令会放回输入框，方便修改；AI 的 `run_linux_command` 遇到这类命令会直接拒绝执行；
- 提示符前缀为 **WSM**（时间 / 退出码 / 当前目录 / `$`）。

> **兼容性说明**：Alpine 依赖 proot 在 Android 上做路径翻译。多数普通 Android 设备可以正常使用；
> 但 HarmonyOS NEXT（卓易通）等兼容层上 proot 的路径翻译不完整（`cd` / `ls` / 绝对路径会返回
> `Function not implemented` 或 `No such file or directory`），此时应用会自动改用系统 Shell，保证终端可用。
> 想在卓易通上运行完整 Alpine（含 `apk add`），需要 QEMU 虚拟机方案（规划中）。
>
> 终端和 Whale（AI）在卓易通上都会自动回退系统 Shell（`/system/bin/sh`）：Android 自带的
> `ls` / `cat` / `grep` / `sh` 等命令可用，但没有 `apk` / `apt` 等 Alpine 包管理；
> 也可以在 Whale 页顶部状态栏手动选「仅系统 Shell」，避免每次探测 proot。
>
> ⚠️ **系统 Shell 与 App 同权限**：本 App 申请了「所有文件访问权限」，在系统 Shell 里执行
> `rm -rf /*` 会删除手机共享存储（`/storage/emulated/0`）里的文件和 App 数据，App 可能因此无法再启动。
> 自 0.1.13.3 起，这类命令会先弹「危险命令确认」；AI 不能代替确认，会直接拒绝。
> 如果误删导致 App 打不开：到系统设置里清除 WhaleShell 的数据，或卸载后重装即可恢复
> （设置、聊天记录和终端 home 会清空；终端 home 是 App 私有目录 `files/Linux/home`，不是手机共享存储）。

## 构建

- 环境：Android Studio / JDK 17+（本机使用 JDK 21）、Gradle 8.13、AGP 8.13.2、compileSdk 36；
- 当前 `minSdk 21 / targetSdk 28`（压缩 / 解压依赖 commons-compress 的 `java.nio.file`，需要 Android 8.0 及以上；
  更低版本上点压缩 / 解压会直接提示系统版本过低，不崩溃；其余功能不依赖它）。提高 targetSdk 会依次触发分区存储（30）、包可见性（30）、
  PendingIntent 可变性（31）、通知运行时权限（33）、前台服务类型（34）、edge-to-edge（35）等限制；
  本应用依赖 `MANAGE_EXTERNAL_STORAGE` 与旧版存储行为，暂保持 28；
- 编译：

  ```bash
  ./gradlew :app:assembleDebug
  ```

- 产物：`app/build/outputs/apk/debug/app-debug.apk`；
- 依赖：0.1.14.0 新增 `org.apache.commons:commons-compress:1.27.1`，用于 ZIP / tar / tar.gz /
  tar.bz2 / gz 的压缩与解压；该库使用 `java.nio.file`，因此压缩 / 解压功能需 **Android 8.0（API 26）及以上**，
  低于 8.0 时点「压缩…」/「解压到…」会在入口直接提示「当前系统版本过低」，`ArchiveManager` 另有
  `LinkageError` 兜底（不会崩溃）；
- 单元测试：共 **31 个测试类、430 个用例，0 失败 0 错误，2 个跳过**（`FileSearchEngineTest` 与 `FileFinderTest`
  各有 1 个符号链接用例，在无法创建符号链接的 Windows 上按预期 `Assume` 跳过；数量与结果以实际运行和
  `app/build/test-results/testDebugUnitTest/` 为准）：
  - 0.1.14.0–0.1.17.0 累计 24 类 / 247 用例：`ArchiveManagerTest` 35、`FileSearchEngineTest` 14、`CommandCatalogTest` 24、
    `OpenWithHelperTest` 8、`UpdateFallbackTest` 11、`PathInputTest` 12、`DownloadUtilsTest` 18（本机 HTTP 服务实测分段并行、
    回退、跳转+Cookie、503 重试、断线续传、取消、HTML 拒绝、404、同名不覆盖、chunked 等）、`MultiThreadDownloaderTest` 10、
    `DirAccessTest` 10（用真实 U+200B 零宽目录模拟 Android/data）、`FileSortTest` 6、`FileInspectorTest` 6、
    `TrashManagerTest` 10、`StorageAnalyzerTest` 14、`DuplicateFinderTest` 17、`WhaleToolDefinitionsTest` 3；
    其余 49 个为终端路径解析 / 命令脚本 / proot 参数生成 / 危险命令识别 / AI 命令工具 / 文本编码等原有测试；
  - 0.1.18.0 新增 7 个测试类 / 183 个用例：`ReplyCopyTest` 8、`SafLegacyGrantsTest` 25、`FileFinderTest` 28（1 跳过）、
    `TextEditEngineTest` 37、`MediaSupportTest` 29、`AppToolsTest` 22、`SystemStatusSupportTest` 33；
    `WhaleToolDefinitionsTest` 由 3 → 4（借助 `testImplementation org.json:json:20231013` 在 JVM 校验 AI 工具定义：
    主智能体 34 个 / 子智能体 33 个、11 个新工具都在、新参数齐全）；`org.json` 仅测试依赖，不进 APK；

  ```bash
  ./gradlew :app:testDebugUnitTest
  ```

- 终端资源说明见 `terminal-assets-notes.md`（proot 依赖库补丁、rootfs 来源与校验值）。
- **发版清单 `update.json` + `latest` 标签**：「检查更新」的备用通道由两部分组成：① 轻量标签 `latest`
  指向最新发布提交（App 读 `gitcode.com/.../*.git/info/refs?service=git-upload-pack`，找到与它同一提交的
  版本标签）；② 该 Release 的 `update.json` 附件提供完整更新说明 / APK 地址（附件缺失时 App 会按固定命名约定
  拼出 APK 地址，仍可更新）。每次发版后必须：把仓库根目录 `update.json` 更新为新版本并作为 **Release 附件**
  （与 APK 一起）上传；把 `latest` 标签移到该版本提交并推送。否则 API 限流期间备用通道会拿不到最新版本或完整说明。

## 目录结构

```text
app/src/main/java/com/DR/RF/
├─ main/        文件页、底部导航、桌面快捷方式
├─ page/        DeepSeek 客户端、文件编辑器、文件搜索（FileSearchActivity）、
│               设置、已安装应用、进程管理、检查更新、关于页、文件下载页（DownloadActivity）、
│               回收站（TrashActivity）、重复文件查找（DuplicateFilesActivity）、
│               存储空间分析（StorageAnalysisActivity）、SAF 浏览 / 旧授权回退（SafBrowserActivity）
├─ download/    文件下载：MultiThreadDownloader（纯 Java 分段引擎）、DownloadUtils（文件名/格式化）、
│               DownloadCenter（进程内状态中心）、DownloadService（前台服务/通知）
├─ whale/       Whale 页面、AI 工具集、子智能体、附件、跨应用接收、AI 回复复制（ReplyCopy）
├─ filelogic/   文件扫描与变化监控、文本编码工具；
│               打开方式（OpenWithHelper）、压缩/解压（ArchiveManager）、
│               文件搜索（FileSearchEngine）、输入路径解析（PathInput）、
│               Android/data 目录兼容（DirAccess）、文件排序（FileSort）、
│               文件详情 / SHA-256（FileInspector）、回收站（TrashManager / TrashRoots）、
│               存储分析（StorageAnalyzer / ScanListener）、重复文件（DuplicateFinder）；
│               0.1.18.0：旧授权解析（SafLegacyGrants）、文件查找（FileFinder）、
│               文本精细编辑（TextEditEngine）、媒体与图片（MediaSupport / MediaTools）、
│               应用管理（AppTools）、系统状态（SystemStatusSupport / SystemStatusTools）
└─ terminal/    终端：AlpineRuntime / TerminalSession / AlpineExec
                / TerminalActivity / TerminalDiagnostics / TerminalInputView
                / DangerGuard / CommandCatalog / CommandLookupActivity
app/src/main/res/layout/  新增 activity_file_search、list_item_search_result、
                activity_command_lookup、list_item_command、dialog_extract、
                dialog_archive_progress、activity_download、dialog_path_input、
                dialog_folder_picker、list_item_folder_picker、activity_trash、
                list_item_trash、activity_storage_analysis、item_storage_category、
                item_storage_entry、activity_duplicate_files、item_dup_group、
                item_dup_file、dialog_file_view 等；0.1.18.0 新增 drawable/bg_reply_copy_action.xml，
                并更新 activity_file_editor / activity_saf_browser / activity_settings 等布局
app/src/main/assets/alpine/{arm64-v8a,x86_64}/rootfs.tar.gz
app/src/main/jniLibs/{arm64-v8a,x86_64}/libproot.so 等
app/src/test/java/com/DR/RF/  归档、搜索、命令目录、终端、AI 工具与编码、旧授权、回复复制、文本编辑、媒体、应用工具、系统状态等单元测试（31 类 / 430 用例）
使用教程.md / 功能总结.md / README.md / terminal-assets-notes.md
```

## 更新日志

- **0.1.18.0**：MT 管理器式「旧 SAF 授权」回退、AI 回复复制、AI 工具 23 → 34（新增 11 个）：
  - **旧 SAF 授权（Android/data）**：只读取系统 `ContentResolver.getPersistedUriPermissions()` 里 **WhaleShell 自己**
    仍保留的持久化 SAF 树授权，**不能读取 / 借用 MT 管理器或其它 App 的授权**；只有 WhaleShell 以前成功申请过
    `Android/data`（或 `Android/obb`、其它 `externalstorage` 目录）且系统仍保留时才可用；卸载 / 清除应用数据 /
    用户或系统撤销后没有旧授权可恢复，**新装用户如果没有旧授权，不能靠这个功能凭空访问 `Android/data`**；
    设置 →「实验性功能」新增「旧授权（Android/data）」行（位于零宽字符 β 之后），进入设置会自动后台扫描，显示
    「发现 N 个旧授权 · 可用 M 个（可读写 K 个）」；点击弹出自定义列表（路径、只读 / 可读写、提供方、是否可用），
    点可用项用 `SafBrowserActivity` 打开（`EXTRA_TREE_URI`）；没有旧授权时给说明与「重新授权（β）」；
    主界面 `⋮` →「Android/data（β）」不再因 pref 为空就 Toast 返回，而是统一打开 SAF 浏览页，按
    「显式传入的树授权 → SharedPreferences 里已保存的 `saf_data_tree_uri`（即使不在 persisted 列表也先试）→
    自动扫描旧授权（优先 `Android/data`、`Android/obb` 及子目录，其次其它 `externalstorage` 树；同一路径去重，
    优先可读写 / 较新）→ 无可用则弹『没有可用的 SAF 授权』引导（重新授权零宽 β / 查看旧授权列表 / 关闭）」；
    只读授权以 `UriPermission.isWritePermission()` 判定（无 persisted 记录时退回 `DocumentFile.canWrite()`），
    只读时文本文件以只读编辑器打开（隐藏保存按钮、禁止输入、可长按选择复制、提示「只读旧授权…不能保存」），
    只写不可读会拒绝打开；标题 / 副标题 / 底部文案动态适配（Android/data 旧授权标题为 `Android/data`，其它旧目录
    显示「SAF 目录浏览」；路径栏显示来源 / 权限 + 路径）；
    **实测（Android 16 / API 37 模拟器）**：WhaleShell 原本没有 Android/data 的持久旧授权，只实测了自己保留的旧
    Documents 树授权——移除 pref 中的 `saf_data_tree_uri` 后（persisted 授权仍在），从 `⋮` →「Android/data（β）」
    打开，自动发现并打开了该旧授权，副标题 / 路径显示「旧授权（可读写） · /storage/emulated/0/Documents」；
    模拟器上零宽 β 的新授权选择器停在 `Android/data`（列表为空、「USE THIS FOLDER」不可用），说明 **API 37 上 β
    已无法新授权 Android/data**；**真正的 Android/data 旧授权本身未实测**（取决于系统是否为本应用保留过该授权）；
    `SafLegacyGrants` + `SafLegacyGrantsTest` 25；
  - **AI 回复复制**：每条 AI 回复（含欢迎语、历史记录里的回复、最终回答）下方两个小胶囊 **「复制全部」**、
    **「选择部分复制」**；长按 AI 气泡弹出「复制 AI 回复」菜单（复制全部 / 选择部分复制 / 取消）；
    复制全部 → 写入系统剪贴板，Toast「已复制全部回复（N 字）」；
    选择部分复制 → 可滚动对话框「选择部分复制」，正文是原生可选文本：长按自动选中词并出现手柄 / 系统菜单，
    拖动两端手柄调整选区，点底部「复制选中」→ Toast「已复制选中内容（N 字）」；没选就点会提示「请先长按文字并
    拖动两端手柄选择要复制的部分」；对话框里也有「复制全部」「取消」并提示可用系统「复制」菜单；选区为空 /
    起止颠倒 / 越界有保护；仅 AI 回复有复制按钮，**用户消息、工具执行记录（等宽小卡）不添加**；手动取消 / 关闭
    不改聊天内容；不涉及 API Key；**没有提供「导出为文件 / 分享」**；`ReplyCopy` + `ReplyCopyTest` 8；
  - **AI 工具 23 → 34（新增 11 个；主智能体 34 / 子智能体 33，子智能体不含 `run_subagent`）**：
    - `compress_files`：`source`（文件或文件夹）、`output`（可选）、`format`（zip 默认 / tar.gz / tgz）、
      `overwrite`（默认 false）；默认输出源同目录 `<源名>.zip` / `.tar.gz`，自动避让同名（如 `<源名> (1).zip`）；
      返回压缩包路径 / 大小 / 文件数 / 目录数；`overwrite=true` 先备份旧包、成功后才丢弃旧版本（失败则恢复）；
      `format=7z` 等明确报不支持；实测 search 目录 → zip（10 文件 4 目录，5.1 KB）、edit 目录 → tar.gz（12 文件，
      842 B）、empty.txt 默认 → `empty.txt.zip`；`output` 已存在且未 overwrite 报错不覆盖；
    - `extract_archive`：`archive`、`output_dir`（可选，默认同目录去扩展名的新目录、避让已有目录）、`overwrite`
      （默认 false，已存在文件跳过不覆盖）；支持 zip / tar / tar.gz / tgz / tar.bz2 / tbz2 / 单文件 gz，
      **不支持 rar / 7z**；内置 Zip Slip 路径穿越防护、跳过符号链接 / 特殊条目，条目上限 20 万、总写出 8GiB，
      目标须在手机存储或 app home 子目录（不能直接解压到存储根目录）；实测 zip / tar.gz 解压文件数、中文文件名与
      嵌套目录正确；压缩 / 解压需要 Android 8.0+（低版本返回提示）；
    - `search_files`：`path`（默认 `~`）、`name`（包含或 `*` / `?` 通配，忽略大小写除非 `case_sensitive`）、
      `content`（字面内容搜索，UTF-8 / UTF-16 / GB18030，返回行号 + 所在行片段）、`min_size` / `max_size`（字节含边界）、
      `modified_after` / `modified_before`（`YYYY-MM-DD` 或 `YYYY-MM-DD HH:mm`，本地时区，也可毫秒时间戳；
      只写日期时 before 含当天全天）、`include_dirs`（默认 false）、`include_hidden`（默认 true）、
      `case_sensitive`（默认 false）、`max_results`（默认 50，1–200）、`max_depth`（默认 32，1–64）、
      `time_limit_seconds`（默认 20，1–60）；只读；跳过无权限目录、符号链接 / junction 与回收站；内容搜索单文件
      >1MB 跳过、总量 64MB，最多检查 3 万文件，到上限会在结果里注明截断 / 超时 / 不完整；实测 search 目录
      10 文件 5 目录，`content=needle` 命中 5 条（alpha.txt 第 2 行、BETA.TXT 第 1 行、old.txt、.hidden.txt、
      leaf.log；跳过大文本 1 个、二进制 2 个），`*.txt` + 不含隐藏 5 条，大小 + 时间范围 6 条，时间边界按整天有效；
      `include_dirs=true` 可把目录也列出（带内容条件时目录不匹配）；**只做字面文本搜索、不建索引**，
      顺带支持了内容关键字（部分覆盖之前缺少的文件内容搜索）；
    - `edit_file`：`path`、`operation` = `replace` / `append` / `insert_lines` / `replace_lines` / `delete_lines`；
      参数 `old_text`、`new_text`、`occurrence`（默认 1）、`replace_all`（默认 false）、`content`、`line`
      （插入到第 line 行前，1-based，总行数+1 为末尾）、`start_line` / `end_line`（1-based，包含两端）、
      `ensure_newline`（append 默认 true）、`backup`（默认 true）；字面替换（不是正则、区分大小写；CRLF 文件的
      `old_text` 多行要带真实 `\r\n`）；`old==new` 不改文件不建备份；保留原编码（UTF-8 / UTF-8 BOM / UTF-16LE /
      BE BOM / GB18030）与换行风格（主导换行归一化新内容、不改其它行）；默认备份 `<原名>.whale.bak`（覆盖上一次
      备份；`backup=false` 不动旧备份）；先写临时文件再替换、失败回滚；二进制 / 超过 2MB / 结果超过 2MB 拒绝，
      单次新文本 ≤1MB 字符；行号越界报错并给出总行数；实测 replace 旧值 → 新值（备份内容为旧版本），append /
      insert_lines / replace_lines / delete_lines 均成功，未找到 / 二进制拒绝且原文件不变，CRLF、UTF-8 BOM、
      UTF-16LE BOM、GB18030 写回字节核对全部保留；工具描述提醒先 `read_file` 看内容再改；
    - `process_image`：`path`、`output`（可选）、`format`（jpeg / jpg / png / webp，不填按 output 扩展名 / 源格式
      推断，不支持时默认 jpeg）、`quality`（1–100，默认 85；png 忽略质量 = 100）、`max_width` / `max_height`
      （上限，等比不放大，0=不限）、`overwrite`（默认 false）；支持平台可解码的 jpg / png / webp / bmp / gif（首帧）/
      heic 等；按 EXIF 1–8 方向摆正（仅 JPEG，API 24+）；重编码不保留 EXIF 等元数据；JPEG 透明处铺白、
      PNG / WebP 保 alpha、PNG 无损；默认 `_compressed` 命名并自动避让（-1 / -2…）；不覆盖已有文件，
      原地替换需 `overwrite=true`（先临时文件、成功才替换）；防 OOM（先 inSampleSize，超大图提示调小 max 尺寸）；
      实测 landscape.png 2400×1200 / 1.9MB → webp 800×400 / 30.5KB（质量 80，省 98%）；portrait.jpg 1600×1200 →
      默认 `portrait_compressed.jpg` 800×600 / 89.6KB（质量 70，省 93%）；exif6.jpg → 摆正为 400×800
      （原存储 800×400，红上蓝下，EXIF 已去除）；transparent.png → JPEG 透明处白底 (255,255,255)、输出无 EXIF；
      输出存在且未 overwrite 报错；in-place `overwrite=true` 1600×1200 → 667×500 成功且无临时文件残留；
    - `media_info`：`path`；只读；图片返回格式 / 尺寸 / 大小；音频 / 视频返回 MIME、时长、分辨率、码率、采样率、
      声道、标题 / 艺术家 / 专辑、编码轨道信息（MediaMetadataRetriever + MediaExtractor）；实测 tone.wav →
      「音频 · WAV · 00:02 · 1.4 Mbps · 44.1 kHz · 立体声 · 344.6 KB」（轨道 PCM）；1 帧静态录屏 demo.mp4 →
      「视频 · MP4 · 480×854 · H.264」但时长显示 00:00（模拟器录屏只有 1 帧，不代表真实视频；真实长视频时长 / 码率
      未在模拟器验证）；exif6.jpg →「图片 · JPEG · 800×400 · 5.8 KB」（图片尺寸是未按 EXIF 旋转的存储尺寸）；
      txt 等不支持的文本给出清晰失败原因；
    - `get_app_info`：`package`；输出标签、包名、versionName / Code、UID、系统 / 用户应用、启用、安装来源、
      targetSdk / minSdk、首次安装 / 最近更新时间、APK 路径与大小、数据目录、权限（声明 / 已授予，最多展示约 40 条，
      余量注明，完整列表字段保留）、占用统计（StorageStatsManager，系统允许时三个方向）；PM 受限时 `pm path` +
    APK 解析回退；找不到 / 非法包名明确失败；实测 WhaleShell 自身（最终 0.1.18.0 安装包）：APK 约 17.0 MiB、
    权限声明 20 已授予 17（未授予 MANAGE_EXTERNAL_STORAGE / PACKAGE_USAGE_STATS / REQUEST_INSTALL_PACKAGES 等）、
    占用统计能正常返回应用 / 数据 / 缓存三项（具体数值随聊天记录、缓存与测试安装变化，不复述固定值）；
    测试 APK：标签 / 版本 1.0(1) / UID / APK 8.4 KiB / 权限 1 声明 0 授予 / 占用 160 KiB；
    不存在包与 `bad name!` 给出中文错误；
    - `install_apk`：`path`；校验 `.apk` / 存在 / 可读 / ≤2GiB 并用 getPackageArchiveInfo 解析；未授予「安装未知应用」
      时打开系统授权页并返回失败提示（不复制 / 不安装）；已授权则复制到 `cache/install/install-<时间戳>.apk`、
      FileProvider `content://`、ClipData + 读权限；**优先选定系统安装器，避免出现「打开方式」选择器**
      （此前 WhaleShell 自身也能收 APK VIEW 导致选择器，已修复）；只打开系统安装确认页，需用户点 Install，
      不能静默；安装后可用 `get_app_info` 验证；降级版本会附加提示；实测 8.4KB 测试 APK：调用后直接进系统
      InstallLaunch（Install this app? → Install → Installing… → App installed），`pm` 确认 `com.example.whaletest`
      已安装，临时 APK 保留在 `cache/install`；**安装前未授权路径未单独实测**；
    - `uninstall_app`：`package`；先校验 / 查应用名；**拒绝卸载 WhaleShell 自身**（中文说明需用户手动去系统设置）；
      发 ACTION_DELETE 打开系统卸载确认页，需用户手动点 Uninstall，系统应用可能无法卸载；实测测试 APK 卸载成功
      （Uninstall this app? → Uninstall → `pm list packages` 无 whaletest）；WhaleShell 自身被拒绝；不存在包失败；
      为让系统确认页在 Android 10+ 生效，AndroidManifest 新增普通权限 `REQUEST_DELETE_PACKAGES`
      （不会静默卸载；用户仍须点确认）；
    - `open_app_settings`：`package`；校验存在后打开系统应用详情页（应用信息）；实测 `com.android.settings`
      打开成功，WhaleShell 自身也允许（方便用户查看权限 / 占用）；只是导航，不代改设置；
    - `system_status`：`section` = `all`（默认）/ `battery` / `memory` / `storage` / `network` / `device`
      （可逗号分隔）；只读，不读 SSID / MAC / IMEI；实测模拟器 all：电池 100% / 未充电 / 25.0°C / 5000 mV / Li-ion /
      省电关 / 电流约 900mA、功率约 4.5W（注明符号 / 精度不可靠）/ 电量计约 10mAh；内存总 3.82GB / 可用 2.17GB /
      已用 1.65GB（43.1%）/ 阈值 216MB / 否低内存 / 本应用 PSS 约 41.5MB；存储 `/data` 与主外部存储均 9.70GB 总 /
      8.48GB 可用 / 1.21GB 已用（12.5%），并说明两者共享分区不应相加；卷 Internal shared storage 与 SDCARD（510MB）；
      网络：移动数据（已连接、已连接互联网、尚未验证可上网、计费）、接口 eth0、IPv4 10.0.2.15/24、DNS 10.0.2.3、IPv6；
      设备 Android 17 / API 37、google sdk_gphone64_x86_64、补丁 2026-08-05、ABI x86_64 / arm64-v8a、6 核、
      运行 11 分钟、1080×2337 / 420dpi、内核 6.12.81-android16；电池电流 / 功率、「尚未验证」等字段随设备 / 模拟器
      而异，部分字段设备不提供时会省略并注明；
    - 其它：旧工具无变化，`list_installed_apps` / `launch_app` 仍在；新工具同样在子智能体可用；系统提示词新增
      第 20–26 条（压缩 / 解压、搜索、编辑、图片 / 媒体、应用信息、安装 / 卸载 / 打开设置、系统状态）与安全规则
      （先确认、不覆盖、如实报错、安装 / 卸载需系统确认、编辑前先 `read_file`、不要用 `sed` 等）；
    - 未添加：rar / 7z 压缩解压（仅明确报不支持）、OCR / 人脸、PDF 文本抽取、批量图片处理、视频转码 / 截帧、
      APK 签名校验 / 拆分 APK 安装、下载文件、文本编辑器语法高亮等；
  - **测试**：**31 个测试类 / 430 个用例，0 失败 0 错误，2 个跳过**（`FileSearchEngineTest`、`FileFinderTest`
    各 1 个符号链接用例在 Windows 上按预期 `Assume` 跳过；旧 24 类 / 247 → 新增 183 用例）；新增 `ReplyCopyTest` 8、
    `SafLegacyGrantsTest` 25、`FileFinderTest` 28（1 跳过）、`TextEditEngineTest` 37、`MediaSupportTest` 29、
    `AppToolsTest` 22、`SystemStatusSupportTest` 33，`WhaleToolDefinitionsTest` 3 → 4（主智能体 34 / 子智能体 33）；
  - **实测方式与边界**：在 **Android 16（API 37）模拟器**上逐项实测界面与工具；Whale 工具没有 API Key，因此通过
    临时调试入口直接调用 `WhaleTools.execute` 逐项验证（**发布 APK 前已移除调试入口**），**没有发起真实
    DeepSeek 模型调用**，也没有真机验证；旧授权机制只用 WhaleShell 自己的旧 Documents 目录授权实测，
    真正的 Android/data 旧授权未实测；模拟器上 1 帧录屏的时长显示 00:00，真实长视频未验证；
  - README / 功能总结 / 使用教程同步更新（使用教程新增 3.16、8.4–8.6、FAQ Q26–Q37 等）。

- **0.1.17.0**：新增 5 个文件管理功能 + 6 个 AI 工具：
  - **文件排序 / 隐藏文件**：`⋮` →「排序与显示…」，按名称 / 大小 / 修改时间 / 类型升序或降序（文件夹在前），
    可显示 `.` 开头的隐藏项；保存到 `file_view` 偏好；`FileSort` + `FileSortTest` 6；
  - **文件详情 / SHA-256**：长按 →「详情 / SHA-256」；文件显示大小、时间、类型分类、SHA-256（可复制）；
    文件夹递归统计文件数 / 子文件夹数 / 总大小（10 万项上限）；`FileInspector` + `FileInspectorTest` 6；
  - **回收站**：长按 →「移入回收站」、侧边栏 / 更多菜单 →「回收站」；可恢复（同名自动 `(已恢复)`）、彻底删除、
    清空；原「删除」改为「彻底删除」；`TrashManager` / `TrashRoots` / `TrashActivity` + `TrashManagerTest` 10；
  - **重复文件查找**：按大小 + SHA-256 分组（SHA-256 内容相同才算），默认每组保留第一个、其余勾选后批量移到回收站；
    超大组（>30 副本）默认不勾选且每组只列前 30 个，避免误移几千文件；扫描上限 3 万文件 / 25 秒、可停止；
    `DuplicateFinder` + `DuplicateFinderTest` 17；模拟器实测 5049 个文件（含 5000 个 2B 重复）扫描、默认只选中
    19 个小副本、清理后保留每组第一份、自动重扫；
  - **存储空间分析**：只读统计总大小、文件 / 文件夹数、类型占用、最大文件与一级子文件夹；点击跳转；
    `StorageAnalyzer` + `StorageAnalyzerTest` 14；模拟器 12.8 MB / 5185 文件，0.8 秒完成；
  - **AI 工具 17 → 23**：`get_file_info`（可选 SHA-256）、`storage_summary`、`find_duplicate_files`、
    `trash_file`、`list_trash`、`restore_trash`；`list_dir` 支持 `sort_by` / `order` / `show_hidden`；
    系统提示词同步更新（强调永久删除 delete_file 与可恢复 trash_file 的区别、清理重复前先确认）；
    `WhaleToolDefinitionsTest` 3（新增测试依赖 `org.json:json:20231013`，仅 JVM 测试用）校验 23 / 22 个工具名；
  - 测试合计 **24 个测试类 / 247 个用例，0 失败 0 错误**（1 个符号链接用例在 Windows 跳过）；模拟器（API 37）
    逐项验证：默认排序与隐藏过滤、大小降序 + 显示隐藏、详情 SHA-256、移入回收站 → 恢复、重复扫描 → 移入回收站 →
    自动重扫、清空回收站、存储分析结果与跳转；README / 功能总结 / 使用教程同步更新。

- **0.1.16.1**：修复 0.1.16.0 在 Android/data 等受限目录里「点文件夹进不去、进得去出不来」的导航 bug：
  - 原因：`loadDirectory` 开启「零宽字符 α」时只把局部变量换成 `/Android/​data` 写法来列目录，
    但 `currentDir` 仍是普通路径；于是点击子项 / 查看父级仍用普通路径——部分系统上普通 `/Android/data`
    可列出、普通子目录却不可读（只有零宽写法可读），造成「输入路径能进、点文件夹进不去」；
    而进入零宽写法的 `/Android/​data/包名` 后，上一级零宽 `/Android/​data` 不可读，旧逻辑就提示
    「已是可访问的最上层目录」，只能重新输入路径才能出去；
  - 修复：新增 `DirAccess`，统一 `普通 → 去零宽 → 零宽 α` 三种写法的可读性解析；`loadDirectory` 把
    `currentDir` 同步为实际可读的有效路径；点击文件夹 / 输入路径 / 返回上级 / 搜索与快捷方式定位都用它；
  - 返回上级改为**逐层向上找最近可读目录**：先试父级（含两种写法），不可读就继续向上，到内部存储根目录为止；
    从 `/Android/data/包名` 返回可回到 `/Android/data`（若它也不可读则回到 `/storage/emulated/0` 等可读上级），
    不再被困；跳过受限层时会 Toast 说明；
  - 路径栏、标题、路径输入框与「复制当前路径」都去掉不可见零宽字符，显示 / 复制普通路径；
  - 新增 `DirAccessTest` 10（真实 U+200B 目录模拟：点击子目录解析到零宽写法、从零宽子目录返回普通上级、
    跳过缺失/受限层、边界、去零宽归一、文件/不存在处理）；测试合计 18 类 / 191 用例，0 失败 0 错误（1 跳过）；
    模拟器（API 37）用「权限模拟目录」端到端复现并验证：普通 `/data` 可列出但子目录不可读、仅零宽子目录可读时，
    点击 `com.own` 能进入；再点 `files` 能继续深入；连续两次「返回上级」能从零宽 `/​data/com.own`
    回到普通 `/data`（旧逻辑在此会报「已是可访问的最上层目录」）；`/storage/emulated/0/Download/.../Android/data/...`
    的零宽目录同样可输入、点击深入、返回；

- **0.1.16.0**：新增两个功能——**点击路径输入路径访问文件夹**、**多线程文件下载**：
  - 输入路径：点顶栏路径 /「✎ 输入路径」→ 支持绝对路径、`~`、`~/Download`、相对当前目录、`/sdcard` 别名、
    `file://`；粘贴文件路径定位到所在文件夹；错误在弹窗内说明（不存在 / 是文件 / 无权限）；带快捷按钮与复制当前路径；
    `PathInput` 纯逻辑 + `PathInputTest`（12 用例）；
  - 文件下载：新增 `DownloadActivity`（Ocean Glass 下载页：链接 / 保存到文件夹 + 应用内文件夹选择器 / 线程 1–8 /
    可选文件名 / 高级选项 Referer、Cookie、UA）、`MultiThreadDownloader`（Range 分段并行、单线程回退、
    分段断线续传与重试、手动跳转+Cookie、Content-Disposition、chunked、同名自动 `(1)`、`.part` 临时文件、取消清理、
    拒绝 HTML 分享页）、`DownloadCenter`（状态中心）+ `DownloadService`（前台服务：进度/完成/失败通知、通知栏取消、
    退出页面或按 Home 后台继续）；入口：文件页 `⋮` →「下载文件…」、侧边栏 →「文件下载」；
  - 新增 `DownloadUtilsTest`（18）与 `MultiThreadDownloaderTest`（10，本机 HTTP 服务端到端）；测试合计
    17 类 / 181 用例，0 失败 0 错误（1 个符号链接用例在 Windows 跳过）；模拟器（API 37）实测：
    路径输入与错误提示、选择器选目录、4 线程分段下载 8MB（`10.0.2.2` 本机服务）、`/go` 302 + Cookie +
    `filename*=UTF-8''` 中文名、后台继续并发出完成通知、取消后 4 条连接断开且无 `.part` 残留、
    同名自动 `(1)` 且旧文件与 SHA-256 一致；
  - 通知按 700ms 节流、完成通知错开入队限额（修复进度通知过密时系统丢弃完成通知的问题）；
  - 已知限制：仅支持可直接下载的 http(s) 直链；需要登录 / 验证码 / 提取码的网盘分享页、HTML 网页不会自动解析，
    会提示用浏览器复制真正直链；暂不支持暂停 / 跨进程续传（同一次任务内断线续传支持）；进程被系统杀掉会中止下载；
    个别网站校验来源时可在高级选项填 Referer / Cookie / User-Agent（仅本次、内存中）；

- **0.1.15.1**：修复「检查更新」遇到 GitCode 公共 API 限流（HTTP 429）就失败的问题：
- 实测不带 token 请求 `releases/latest` 会返回 429；改为**双通道**：先查官方 API，失败（429 / 超时 / 5xx 等）
  时自动走「Git 标签 + Release 清单」备用通道：读 git smart HTTP `info/refs`（不走 api.gitcode.com），
  由移动标签 `latest` 找到最新版本标签；再读该 Release 的 `update.json` 附件获取完整说明 / APK 地址
  （附件缺失时按固定命名约定拼出 APK 地址），仍能拿到最新版本号、更新说明与 Release 页；
  - 备用通道成功时更新页状态标注「（备用通道）」；下载仍走 Release APK 附件；
  - 两条通道都失败时显示用户能看懂的提示（说明「GitCode 接口限流（HTTP 429），备用通道也不可用…」），
    并在错误状态提供「改用浏览器打开 Release 页」入口；下载失败也可改用浏览器下载 APK；
  - 启动静默检查、手动检查、新版本弹窗共用这套双通道逻辑；新增 `UpdateFallbackTest`（11 用例）；
- 发版流程新增约定：每次发布同步更新根目录 `update.json`、把它作为 Release 附件上传，并移动/推送 `latest` 标签。

- **0.1.15.0**：**全站界面美化「Ocean Glass 2.0」**（只改视觉与呈现，不改功能逻辑）：
  - 深海蓝 + 冰蓝玻璃设计系统：统一渐变圆角顶栏、22dp 卡片、柔和描边、按钮/输入框/胶囊与 28dp 圆角弹窗
    （弹窗随浅色/深色切换）；新增一套线性/彩色矢量图标，替换抽屉与底栏旧 PNG；
  - 文件主页重做：两行玻璃顶栏（文件夹名 / 完整路径 / 项目数）、圆形玻璃按钮、八类彩色文件图标与箭头、
    空文件夹状态、悬浮胶囊底部导航；「⋯」菜单只保留新建/Android data/刷新；侧边抽屉重做为渐变品牌卡 + 线性图标；
  - 搜索页重做：圆角渐变顶栏 + 副标题、聚焦描边搜索框与清空按钮、分段范围选择、状态卡、独立结果卡片与空状态卡；
  - 命令查询页重做：深海蓝渐变 + 青色微光、玻璃搜索框、胶囊分类、终端小图标 + 代码条卡片、
    深色圆角详情对话框（「填入终端」渐变胶囊按钮）；空状态与底部提示卡同步重做；
  - 终端 / Whale 重做：圆角渐变顶栏、终端状态胶囊 / 输出面板 / 圆角快捷按键；Whale 品牌星芒头像、
    用户渐变气泡与 AI 卡片气泡（含工具记录）、浮起输入卡、键盘弹出时收起悬浮底栏；
  - 设置 / 关于 / 检查更新重做：彩色图标卡、分组标签、品牌 hero、版本 hero、状态胶囊与渐变进度条；
  - 进程 / 已安装应用 / 文件编辑 / SAF 浏览等页面同步换新顶栏与卡片；修复较旧版本标题栏依赖滚动路径的问题；
  - 功能与单元测试保持不变；模拟器逐页验收浅色/深色、搜索/命令查询/终端/Whale/设置/关于/更新/弹窗。

- **0.1.14.0**：五项更新（使用教程、命令查询、文件搜索、压缩/解压、打开方式）：
  - **使用教程更新**：侧边栏「使用教程」对话框重写，覆盖打开方式（三种 + 默认设置）、
    文件搜索（后台 / 停止 / 范围 / 上限）、压缩与解压（格式 / 解压询问目录 / 覆盖勾选 / 取消）、
    终端命令查询、危险命令确认，以及标记 / 保护 / 扫描 / 跨应用 / Whale / 终端的原有要点；
    仓库新增完整用户手册 **[使用教程.md](使用教程.md)**，并同步更新 README 与功能总结；
  - **终端命令查询（支持搜索）**：终端顶栏新增「命令」按钮 →「命令查询」页；实时搜索 + 分类筛选
    （`全部` + 文件与目录 / 文本处理 / 搜索与查找 / 压缩与解压 / 权限与用户 / 网络 / 进程与系统 /
    磁盘与存储 / 包管理 / 危险命令，共 10 类），收录 **115 条**常用命令，每条有中文说明、示例（可直接执行，
    或只需按需替换路径 / 用户名 / IP / PID / 前置文件，提示里会说明）和提示，
    标注 Alpine 与系统 Shell 的差异（`apk`、Alpine 的 `/home` 与系统 Shell 的 `/sdcard`、需 `apk add` 的工具、
    `sudo` / `su` 等）及危险警告（危险命令标红）；点条目看详情，可「填入终端」（只填入输入框、不自动执行，
    已有输入会补空格追加；危险命令仍会确认）或「复制示例」（不关闭详情框）；
  - **文件搜索（后台 + 可中断）**：文件页顶栏放大镜进入；范围可选「当前目录」（默认，递归）或
    「整个存储」；后台线程按文件名（不区分大小写）同时匹配文件和文件夹，不读文件内容；
    实时显示已扫描 / 找到数量；可点「停止」（保留已找到的结果）；按 Home 切到后台时搜索继续、旋转屏幕不中断；
    按返回键 / 关闭搜索页会取消搜索并离开页面，页面被系统销毁时取消；
    单次最多 500 条，达到上限自动停止并提示；点击文件按默认打开方式打开，点击文件夹回文件页定位；
    长按结果可「打开所在目录 / 复制路径」；
  - **压缩与解压**：长按「压缩…」→ ZIP 或 tar.gz，保存到源所在目录（重名自动加 `(1)`；先写临时文件，
    成功后才改名）；长按「解压到…」→ 先弹「解压到哪？」对话框，默认解压到同名新文件夹
    （重名自动递增），可改目标路径（支持 `~` 与 `~\Download`、`backup\foo` 等反斜杠写法），
    默认跳过已存在文件、可勾选「覆盖已存在的文件」；
    后台执行 + 进度 + 取消；支持解压 zip / tar / tar.gz / tgz / tar.bz2 / tbz2 / 单文件 gz；
    Zip Slip 防护（拒绝 `../`、绝对路径等越界条目），跳过 tar 符号 / 硬链接与 zip 符号链接，
    解压不保留权限位与修改时间；
    **失败与跳过分开统计**：加密 zip / 坏条目 / 读写失败等计入「失败」，全部失败时显示「解压失败：N 项未能解压
    （首条原因）」并清理，部分失败显示「失败 N 项」；失败数不超过 10 条时显示「失败详情：前 3 条」，
    超过 10 条时显示「有 N 项未处理（仅列出前 10 条）」；已存在未覆盖 / 不安全条目 / 符号链接等计入「跳过」；
    取消或失败清理本次新建的文件和空目录（已覆盖的旧文件无法还原）；
    **旋转屏幕不会中断**压缩 / 解压（页面不重建，进度框与后台任务保留），按 Home 也继续；按返回真正退出
    文件页才会取消并清理；其它配置重建（改字体 / 深浅色）时后台任务继续跑完、结果文件照常生成（进度框可能
    不再显示，刷新目录查看）；
    依赖新增 `org.apache.commons:commons-compress:1.27.1`；rar / 7z / xz 暂不支持；
    **压缩 / 解压需要 Android 8.0（API 26）及以上**（commons-compress 依赖 `java.nio.file`；低于 8.0 时
    点「压缩…」/「解压到…」会在入口直接提示「当前系统版本过低，压缩/解压功能需要 Android 8.0 及以上」，
    `ArchiveManager` 另有 `LinkageError` 兜底，不会崩溃）；
  - **文件打开方式**：三种方式——直接打开（默认：文本进内置编辑器，其它显示文件信息，信息框内可再选
    其它应用 / Whale）、用其它应用打开文件（FileProvider + 系统选择器）、Whale 打开（作为附件发给 AI）；
    长按「打开方式…」可临时选一次；设置新增「文件 → 点击文件的打开方式」改默认，原「默认打开方式」
    改名「系统默认应用」；搜索页点击文件同样遵循默认打开方式；
- **0.1.13.3**：终端危险命令保护：
  - 终端里执行 `rm -rf /`、`rm -rf /*`、`rm -rf /sdcard`、`rm -rf ~`、`rm -rf /home`、
    `rm -rf *` 等递归删除命令前，先弹「危险命令确认」，写明当前是系统 Shell 还是 Alpine、
    会删掉什么（系统 Shell 下会删手机共享存储和 App 数据）；取消后命令回到输入框；
  - 识别 `sudo` / `busybox` / 绝对路径的 rm，以及 `; && ||` 连接的复合命令；
  - AI 的 `run_linux_command` 遇到这类命令直接拒绝并提示用户到终端手动确认，AI 不能越过确认；
  - 背景：在鸿蒙（卓易通）上终端会回退为系统 Shell（`/system/bin/sh`），与 App 同权限，
    误敲 `rm -rf /*` 会删掉手机存储里的文件和 App 数据，App 之后可能无法启动；
- **0.1.13.2**：跨应用接收文件的补充：
  - 鸿蒙原生应用（微信等）分享出来的 content://ohos/<包名>/data/storage/el2/...
    是沙箱路径，卓易通只转了路径没转读权限，App 换几种读法也读不到——现在会识别这种地址，
    直接给出三步操作（微信「保存到手机」→ 卓易通「文件互传」导入 → 回来「重新选择」）；
  - 一次分享里带多个地址时（data / EXTRA_STREAM / ClipData）逐个尝试，能读的那个就收下；
  - 报错详情里补上分享来源（action / MIME）和所有尝试过的地址，方便排查；
- **0.1.13.1**：修复「接收文件失败：read failed: EACCES」：
  - 接收其它 App 分享的文件时依次尝试 4 种读法（openInputStream → 只取文件描述符 →
    直接向提供方 openFile → 读提供方给出的 _data 真实路径），第一次失败会隔 200ms 再试一次；
  - 接不住时不再只弹一句报错，而是弹出「打不开这个文件」对话框：写明原因和能照做的办法
    （系统隔离的私有目录 / 授权过期 / 文件已删除 / 空间不足），显示文件和错误详情，
    可「复制详情」「重新选择」（直接用系统文件选择器重选）；
  - Whale 输入框的 📎 附件读取失败也改成同样的对话框，可以直接重选；
  - 文件句柄、提供方连接、输入流都在 inally 里释放；文件名过长自动截断保留扩展名；
- **0.1.13.0**：三项能力：
  - **AI 直接收文件**：输入框新增「📎」文件按钮，任意文件都能直接发给 AI。文本内容内联进消息，
    图片走 `deepseek-flash` 视觉模型，二进制只给路径——AI 不需要再 `list_dir` / `cd` 到目录；
    文件页长按任意文件即可「发送给 AI」，对话记录里也保存附件内容；
  - **AI 子智能体**：新增 `run_subagent` 工具（工具总数 17）。主智能体可以把整理目录、批量分析
    这类独立任务派给子智能体，子智能体有自己的上下文和工具，只把结论交回来；一次提问最多 2 个、
    不能嵌套、3 分钟上限；
  - **跨应用关联 + 桌面快捷方式**：其它 App「用 WhaleShell 打开 / 分享」文件时弹出选择框
    （发送给 AI / 用终端打开所在目录 / 在文件管理器中定位）；长按文件可创建桌面快捷方式
    （Android 8+ 固定快捷方式，旧系统走 launcher 广播），点快捷方式直接跳到该目录；
    终端新增「从文件页打开」：强制系统 Shell，自动 `cd` 到文件目录并 `ls -l`；
    设置页新增「跨应用关联」分组；
- **0.1.12.0**：终端快捷按键改成 Termux 风格：从顶部移到键盘上方，固定两行
  （粘贴 / 复制 / 键盘 / 诊断 / ↑ / ↓ / 符号，以及 `/ | - ~ & $ *`），等宽无边框、点按即插入，
  「符号」里是完整字符集；**键盘弹出时自动隐藏底部导航**（文件 / Whale / 终端），
  收起键盘后恢复，终端可视区域更大；
- **0.1.11.0**：全站视觉统一：
  - 所有二级页面统一为「深色渐变顶栏 + 渐变底色 + 18dp 圆角卡片」，状态栏与顶栏同色；
  - 设置页重做：外观 / 实验性功能分组、彩色图标、说明文字、底部版本号；
  - 关于页重做：应用信息卡（图标、版本胶囊、维护说明）+ 信息 / 开源项目分组；
  - 已安装应用：圆角搜索框、卡片列表、数量胶囊；Android/data：路径胶囊 + 卡片列表 + 底部说明卡；
  - 文件编辑器：卡片式编辑区、渐变保存按钮、状态栏；检查更新：版本信息卡 + 状态胶囊 + 主/次按钮；
  - 终端：深色渐变顶栏、胶囊按钮、圆角按键、深色底栏；Whale：蓝色渐变用户气泡、扁平 AI 气泡、统一状态胶囊；
  - 侧边抽屉：Logo + 版本头部、菜单图标、圆角抽屉；文件列表增加大小/修改时间副标题，文件/文件夹换成矢量图标；
  - 底部导航换成统一的线性图标，选中态跟随主题色；深色模式全部同步适配；
- **0.1.10.0**：AI 可以「看图片」：输入框新增图片按钮，选图后随消息一起发送；
  带图片时自动使用支持视觉的 `deepseek-flash` 模型（DeepSeek 多模态 API），能描述画面、
  读截图/照片里的文字、分析图表；文件页长按图片可直接「用 AI 看这张图」；
  图片本地缩到 1568px 再压缩上传，历史最多重新附带最近 3 张；图片消息会存进对话记录，
  下次打开还能接着问；新增按图片/模型错误给出更明确的提示；
- **0.1.9.0**：AI 可以管理图片：新增 `list_images`（列图片，带分辨率/大小/时间，可递归）、
  `image_info`（格式、分辨率、宽高比）、`copy_file` / `move_file` / `rename_file`
  （复制、移动、重命名，整理相册）、`set_wallpaper`（设为壁纸）五个工具；
  工具总数 16 个；提示词说明当前是纯文本模型，只能读图片元信息、不能“看懂”照片内容；
- **0.1.8.0**：界面对壁纸更友好：文件列表、返回上级按钮、底部导航改为半透明玻璃，
  列表占满剩余高度、按钮固定在底部；自动扫描改为静默（手动「扫描变化」才展开结果）；
  「进程管理」按抓包软件样式改为顶部「本应用 / 系统应用」切换，本应用页新增
  PID / 内存 / 线程数 / 运行时长；应用内更新提速：支持 Range 时 4 段并行下载、
  实时显示速度与剩余时间、退出更新页下载继续，另提供「改用浏览器下载」入口；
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

1. 首次进入软件需要授予文件权限：Android 11+ 在系统「所有文件访问权限」页面打开开关；
   Android 10 及以下在系统设置里授予「存储 / 文件和媒体」权限；通知权限按需授予；
2. “保护文件”功能不建议用于保护重要文件：文件被删除时会尝试从备份恢复，但文件被修改时只会更新备份并提醒，
   不会回滚修改；备份在应用私有目录，卸载 / 清数据会丢失；
3. 终端里的 Alpine 系统（rootfs）和终端 home 都在应用私有目录（`files/Linux/root`、`files/Linux/home`，
   **不是手机共享存储**），卸载应用或清除应用数据会一起删除；终端设置里的「清除 Alpine 文件系统」只重建
   rootfs，home 会保留；
4. AI 执行命令/写文件使用的是 App 自身权限，能操作你授权给本应用的目录；
   修改或删除重要文件前，请先确认 AI 的说明，并做好备份；
5. 「零宽字符 β」依赖系统 DocumentsUI 对零宽字符路径的处理：部分新系统（如 Android 16）
   会直接提示 “Can't use this folder”，这是系统限制；鸿蒙 / 卓易通上的效果请在真机实测。
   0.1.18.0 的「旧授权」回退只能使用 WhaleShell 自己仍被系统保留的旧授权，不能借用其它 App 的授权；
   **API 37 模拟器上 β 的新授权选择器已无法选中 `Android/data`**（详见第 15 条）；
6. 压缩 / 解压：**需要 Android 8.0 及以上**（更低版本会提示系统版本过低，不会崩溃）；解压支持 zip、tar、
   tar.gz / tgz、tar.bz2 / tbz2、单文件 gz，压缩支持 ZIP 与 tar.gz，rar / 7z / xz 及加密 zip 不支持
   （加密条目算「失败」；全部失败显示「解压失败：N 项未能解压」，部分失败显示「失败 N 项」）；
   「跳过」（已存在未覆盖 / 不安全条目 / 符号链接）与「失败」（加密 / 坏条目 / 读写失败）分开统计；
   解压不保留权限位与修改时间（zip / tar 都一样），符号链接 / 硬链接条目会被跳过；**旋转屏幕 / 按 Home 不会中断**
   压缩 / 解压，按返回真正退出文件页才会取消并清理本次新建内容（进度框显示期间请点「取消」）；取消、失败或
   全部失败只清理本次新建的文件和空目录，已覆盖的旧文件无法还原；默认不覆盖已有文件，需要覆盖请勾选；
7. 文件搜索：只按文件 / 文件夹名称匹配（不搜内容），单次最多 500 条，全盘搜索较慢，
   `Android/data` 等系统受限目录会被跳过；按 Home 切到后台时搜索继续、旋转屏幕不中断；按返回键 / 关闭搜索页
   会取消搜索，页面被系统销毁时取消；以上是文件页的搜索，AI 的 `search_files` 工具可另做只读的字面内容搜索
   （不建索引，见第 17 条）；
8. 打开方式：「用其它应用打开文件」取决于手机已安装的应用与系统选择器，不在可分享目录内的文件
   无法交给其它应用；「Whale 打开」只支持文件（不支持文件夹），且进入 Whale 后仍需你点发送；
9. 终端「命令查询」的示例路径（`/sdcard/...`、`/home/...` 等）需按当前环境修改：Alpine 里只有终端自己的
   `/home`（App 私有目录 `files/Linux/home`，不是手机共享存储，看不到 `/sdcard`；卸载或清除 App 数据会一起删除），
   系统 Shell 里可直接访问 `/sdcard`；命令是否可用取决于环境与是否 `apk add`；
10. 侧边栏「扫描变化」的结果只列**新增 / 删除**的文件，文件被修改不会列出；要盯具体文件的修改，
    请用长按菜单里的「标记」或「保护」。
11. 文件下载：只支持可直接下载的 http / https 文件直链（会自动跟随 302 等跳转）。**网盘 / 网站的分享网页
    （返回 HTML、需要登录、验证码或提取码）不能直接下载**，会提示改用浏览器打开并复制真正的下载直链；
    个别校验来源 / 登录状态的直链可在「高级选项」填 Referer / Cookie / User-Agent（仅本次下载、保存在内存，
    不写入设置、不上传）；下载在通知栏显示进度、退出下载页或按 Home 会继续，但**强行关闭或系统清理 WhaleShell
    会中止本次下载**；暂不支持暂停与跨进程续传（同一次任务内每条连接断线后会从断点重试，单连接回退则从头重试）；
    同名文件不覆盖，自动改为 `name (1).ext`；网页分享页不会保存成 HTML 文件。
12. 回收站 / 删除（0.1.17.0）：长按「移入回收站」的内容放在 App 专属目录
    `Android/data/com.DR.RF/files/trash`（卸载 App 或清除应用数据会一起删除，请及时恢复 / 另存）；
    恢复时原位置已有同名文件会自动改名为 `name (已恢复).ext`，不覆盖现有文件；「彻底删除」与「清空回收站」
    不可恢复；受保护文件移入回收站时会同时清除其保护 / 标记状态（避免监控服务自动恢复它）；
    移入操作在后台线程执行，大文件夹可能稍慢；跨文件系统（如 App 私有目录与共享存储之间）会自动复制后删除。
13. 重复文件查找（0.1.17.0）：只比较**内容完全相同**的普通文件（先按大小分组，再算 SHA-256；空文件不计入）；
    不扫描无权限目录；单次最多检查 3 万个文件 / 25 秒，超出会提示结果可能不完整；默认只按路径排序取每组第一个保留，
    勾选的是要移到回收站的副本；**超过 30 个副本的超大重复组默认不勾选、只显示前 30 个**（防止一次误移几千个文件；
    可逐个勾选或让 AI 用 `find_duplicate_files` 查看）；清理只是「移到回收站」，可在回收站恢复。
14. 存储空间分析（0.1.17.0）：只读扫描，不删除文件；统计含隐藏文件、跳过无权限目录；最大文件不含 0 字节文件；
    「最大的文件夹」只列所选目录的**一级子目录**；单次最多 12 万项 / 25 秒，超出会提示为部分结果；
    不同文件系统 / 磁盘块占用与文件逻辑大小可能不同（这里统计的是文件 length 之和）；
    分享 / 链接 / 硬链接可能被重复计数；类型按扩展名粗分。
15. 旧 SAF 授权（0.1.18.0）：只读取系统 `ContentResolver.getPersistedUriPermissions()` 中 **WhaleShell 自己**仍保留的
    持久化 SAF 树授权（`externalstorage` 树），**不能读取 / 借用 MT 管理器或其它 App 的授权**（Android 按应用隔离）；
    只有 WhaleShell 以前成功申请过 `Android/data`（或 `Android/obb`、其它 `externalstorage` 目录）且系统仍保留时
    才可用；**卸载 / 清除应用数据 / 用户或系统撤销后没有旧授权可恢复**，**新装用户没有旧授权时不能靠这个功能
    凭空访问 `Android/data`**。设置 →「实验性功能」的「旧授权（Android/data）」行显示后台扫描结果与列表
    （路径、只读 / 可读写、提供方、是否可用），点可用项打开 SAF 浏览；没有旧授权会给出说明与「重新授权（β）」；
    条目不可访问时提示可能已被撤销。`⋮` →「Android/data（β）」按「显式传入 → 已保存的 `saf_data_tree_uri` →
    自动扫描旧授权」回退，都不可用时弹「没有可用的 SAF 授权」引导（重新授权零宽 β / 查看旧授权列表 / 关闭）。
    只读授权下文本只能查看、不能保存（只读编辑器隐藏保存按钮、禁止输入、可长按选择复制）；
    **API 37（Android 16）模拟器上 β 的新授权选择器已无法选中 `Android/data`**；本轮只用 WhaleShell 自己保留的
    旧 Documents 目录授权（含 `saf_test.txt`）实测了自动发现与打开，**真正的 Android/data 旧授权本身未实测**
    （取决于系统是否为本应用保留过该授权），详见使用教程 3.16；
16. AI 回复复制（0.1.18.0）：只有 AI 回复（含欢迎语、历史记录、最终回答）有「复制全部」「选择部分复制」按钮，
    用户消息与工具执行记录（等宽小卡）没有；长按 AI 气泡也有「复制 AI 回复」菜单；只写入系统剪贴板，
    **不提供导出文件 / 分享**；部分复制需先长按文字并拖动两端手柄选择，未选中时点「复制选中」会提示先选择；
    对话框可滚动，取消 / 关闭不改聊天内容，也不涉及 API Key；
17. AI 新工具·文件类（0.1.18.0）：`compress_files` 只支持 zip / tar.gz，`extract_archive` 支持 zip / tar / tar.gz /
    tgz / tar.bz2 / tbz2 / 单文件 gz，**rar / 7z 不支持**（会明确报错）；压缩 / 解压需要 Android 8.0+；默认不覆盖
    已有文件，只有用户明确同意才 `overwrite=true`；解压有 Zip Slip 防护，跳过符号链接 / 特殊条目，条目上限 20 万 /
    总写出 8GiB，目标须在手机存储或 app home 子目录。`search_files` 是只读的字面搜索（不建索引、不搜二进制；
    内容搜索单文件 >1MB 跳过、总量 64MB；最多检查 3 万文件、默认 50 条 / 20 秒 / 深度 32，可调范围 1–200、1–60 秒、
    1–64），到上限会注明截断 / 超时 / 不完整。`edit_file` 只支持文本（二进制 / 超过 2MB / 结果超过 2MB 拒绝，
    单次新文本 ≤1MB 字符），`replace` 是字面匹配（非正则），默认备份 `<原名>.whale.bak`（覆盖上一次备份）、
    保留原编码与换行风格。`process_image` 重新编码**不保留 EXIF 等元数据**、JPEG 透明处铺白、PNG 无损、等比不放大；
    `media_info` 的图片尺寸是**未按 EXIF 旋转的存储尺寸**，部分设备 / 文件可能缺时长、码率等字段（模拟器 1 帧
    录屏时长显示 00:00，不代表真实视频；真实长视频时长 / 码率未在模拟器验证）；
18. AI 新工具·应用与系统类（0.1.18.0）：`get_app_info` 的权限列表最多展示约 40 条（余量注明，完整字段保留），
    占用统计需系统允许（StorageStatsManager），PM 受限时用 `pm path` + APK 解析回退，拿不到会注明；`install_apk`
    只调起系统安装确认页（校验 APK、暂存到 `cache/install`，未授予「安装未知应用」时先打开授权页并返回失败提示，
    不静默安装，需用户手动点 Install）；`uninstall_app` 只调起系统卸载确认页（需用户手动点 Uninstall，
    **拒绝卸载 WhaleShell 自身**，系统应用可能无法卸载；Android 10+ 依赖普通权限 `REQUEST_DELETE_PACKAGES`，
    不会静默卸载）；`open_app_settings` 只是打开系统「应用信息」页，不代改设置；`system_status` 只读，
    不读 SSID / MAC / IMEI，电池电流 / 功率的符号与精度不可靠，「尚未验证可上网」、电量计、温度等字段随设备 /
    模拟器而异，部分字段设备不提供时会省略并注明，不保证所有设备都有全部字段。AI 工具仍受系统提示词约束
    （先确认、不覆盖、如实报错、安装 / 卸载需系统确认、编辑前先 `read_file`）；子智能体可用 33 个工具
    （不含 `run_subagent`）；未新增 rar / 7z、OCR / 人脸、PDF 文本抽取、批量图片处理、视频转码 / 截帧、
    APK 签名校验 / 拆分 APK 安装、下载文件等。

---

## 0.1.19.0（已发布）

- **Alpine 与手机存储互通**：默认把手机 `/storage/emulated/0` 挂到 Alpine 的 `/mnt/sdcard`，并建好 `/sdcard`、`/storage/emulated/0`、`/storage/self/primary` 软链接。终端 → 设置 →「手机存储挂载」可切换：读写（默认）/ 只读（Landlock 强制）/ 关闭（涉及存储的命令自动交给系统 Shell）。
- **AI 工具**：`run_linux_command` 自动把 `/sdcard`、`/storage/emulated/0` 等映射到 Alpine 的 `/mnt/sdcard`；系统提示词和工具描述说明只读/关闭时的行为。
- **Alpine 工具与镜像源**：终端 → 设置 →「Alpine 工具与镜像源…」。默认镜像为 **阿里云**（模拟器实测可用）；也可切清华 TUNA（备用）、中科大 USTC、Alpine 官方。常用工具：git、curl、Python 3、Vim、unzip、p7zip、tmux，可多选或一键全部安装，带日志。
- **后台保活**：终端 → 设置 →「后台保活」。开启前台服务、常驻通知和 CPU 唤醒锁，降低长任务被系统挂起或回收的概率。
- **终端自检修复**：补上交互式自检漏掉的 `cd / && echo __DFM_ST_CD_OK__`，现在默认进入交互式 Alpine，不再总是退回逐条命令模式。

### 模拟器实测（Android 16 / API 37，x86_64）

- 默认读写：Alpine 内 `cd /mnt/sdcard` 后新建 `Download/whale_mount_rw.txt`，手机侧能看到同一文件。
- 只读：能读 `whale_mount_rw.txt`；`touch` 新文件报 `Permission denied`，手机侧确认未创建。
- 关闭：`ls /storage/emulated/0/Download` 自动交给系统 Shell，列出内容并说明原因；提示符回到 `/home`，不会跑到 App 内部目录。
- 工具箱：默认阿里云；安装 curl 成功（`OK: 13 MiB in 24 packages`）；重启终端后 `curl 8.14.1` 可运行。
- 后台保活：开启后 `AlpineKeepAliveService` 为前台服务并有常驻通知；关闭后服务消失。

### 已知限制

- `run_linux_command` 的路径映射有单测覆盖，但真实 AI 调用未测（没有 API Key）。
- 只读模式依赖 Landlock：x86_64 模拟器已通过；arm64 包装器已打进包但未在真机验证，旧内核不支持时会直接报错，不会降级为可写。
- 工具箱默认源在模拟器里用阿里云可正常下载；清华 TUNA / USTC 在部分网络会被拦截（本机 curl 返回 403），失败请换阿里云。
- 安装新命令后建议重启终端再运行；安装期间不要离开应用，长时间安装可先开「后台保活」。
- 当前为本地 debug 测试包，未发布、未提交。

## 0.1.20.0（versionCode 48，正式版）

本轮按用户选择实现了「多做下载器功能、夸克/UC 网盘分享、下载 AI 工具、清空输入」：

- **下载器升级**
  - 支持**下载队列**：可以连续添加多个任务，当前任务完成/取消后自动开始下一个；切到别的页面仍由后台服务继续。
  - **暂停 / 继续**：暂停时保留已下载的分段和断点（4 线程分段时每段各自续传，不是整文件重下）；重启页面后可从断点继续。服务器不支持 Range 或单线程时，继续会从头下载。
  - **取消并清理**：取消当前任务、清空队列，并删除临时分片（`.wsdl-*.part`）和断点文件；已经完成的其他文件不受影响。
  - 下载页新增「清空」按钮，可一键清空已填的下载链接（不会删除已保存文件）。
- **夸克 / UC 网盘分享下载**
  - 侧边栏新增「网盘分享下载」：粘贴夸克（`pan.quark.cn/s/...`）或 UC（`drive.uc.cn/s/...`）分享链接，可选填提取码和登录 Cookie。
  - 解析后显示分享标题，可进入子文件夹、返回上级、多选文件，点「下载选中文件」后逐个解析直链并加入下载队列，保存到手机 Download 目录。
  - 支持夸克官方接口与 UC 公开分享接口；UC 会使用 detail 返回的最新 `token_info.stoken` 取链。
  - Cookie 只在本次页面内存里使用，不写入磁盘、不上传、不会写入日志。
- **下载 / 网盘 AI 工具（34 → 41 个）**
  - `download_url`：把 http/https 直链加入后台下载队列（文件名、目录、线程数、Referer、Cookie、UA 可选）。
  - `list_downloads` / `pause_download` / `resume_download` / `cancel_download`：查看进度与队列、暂停、断点继续、取消并清理。
  - `parse_pan_share`：解析夸克 / UC 分享并查看根目录或指定子文件夹（`folder` 参数）。
  - `download_pan_file`：按「文件名」或「文件夹/文件名」路径把分享中的文件加入后台下载队列。
  - 欢迎语与系统提示词已补充下载/网盘用法、大文件先确认、Cookie 不要让用户发到聊天里、取链失败如实说明等规则。
- **其他**：版本号 0.1.19.0（47）→ 0.1.20.0（48）。
- **「检查更新」双来源**：更新页新增「更新源」单选，可选 **GitCode（默认，国内推荐）** 或 **GitHub（海外备用）**，选择保存在本机；启动时静默检查也使用所选来源。每个来源内置备用通道（GitCode：Release API → git 标签 + update.json 附件；GitHub：Releases API → main 分支 update.json 清单）；首选源失败（429/超时/404/5xx）自动切换另一个源，界面标明实际来源与备用通道；两边都失败给出中文原因与打开发布页入口。
- **双源发布**：GitCode 仓库 <https://gitcode.com/Fantasm_s/WhaleShell>，GitHub 仓库 <https://github.com/RCYDTJS/WhaleShell>；两边 Release 都提供 `WhaleShell_Managet_0.1.20.0.apk` 与 `update.json`。

### 模拟器实测（Android 16 / API 37，x86_64）

- 下载（本机 10.0.2.2 的 Range 慢速测试服务器）：
  - 12 MB 文件：4 线程分段完成（12.0 MB，用时 10.6 秒）；同文件再下一次自动保存为 `bigtest (1).bin`，不覆盖原名文件。
  - 36 MB 文件：4 线程分段进行到 **44%（16.0 MB / 36.0 MB）** 时点「暂停下载」→ 显示「已暂停下载」，断点 JSON 记录 4 段各 4,194,304 字节，`.wsdl-*.part` 为预分配 37,748,736 字节；
  - 点「继续下载」→ 从断点继续（50% 时 18.3 MB / 36.0 MB），完成后 36.0 MB / 100%，用时 17.6 秒（含暂停前的时间）；
  - 完成文件 SHA-256 与电脑源文件一致：`4a9de8395e92bba29ef2c7f014ec5681b69fb3d943abceeacd770d8f9fd6f449`；临时分片和断点文件已自动清理。
- 网盘分享：
  - 夸克分享 `https://pan.quark.cn/s/f194e87e6678`：解析成功，标题「数学」；进入文件夹后正确列出 3 个 PDF（55.2 MB / 5.9 MB / 2.6 MB）。
  - UC 分享 `https://drive.uc.cn/s/642341730a7a4?public=1`：解析成功，可进入「软件部署」并列出 `FrameGen-Manager-v1.3.2-setup.exe`（329.1 MB）。
  - **未登录（无 Cookie）取链**：夸克返回 401「require login [pc web guest only allows single image]」；UC 使用最新 stoken 后返回 401「require login ...」；页面分别显示中文提示。夸克游客下载 61.6 MB 图片返回 400「download file size limit」，说明游客仅支持很小的图片。
  - 因而**带真实登录 Cookie 的成功下载未实测**（没有可用账号 Cookie）；已验证链接解析、目录浏览、选择、错误提示、直链接口调用路径和队列接入。
- 检查更新：模拟器实测默认 GitCode 来源显示「最新版本：V0.1.20.0 / 已是最新版本（来源：GitCode）」，切换到 GitHub 后显示「已是最新版本（来源：GitHub）」，偏好保存为本机 `update_source`；未触发真实的「发现新版本 → 下载 APK → 覆盖安装」流程，版本比较与双源回退由单测覆盖。

### 测试与构建

- 全量 JVM 单测：**39 个测试类 / 499 个用例，0 失败 0 错误，2 跳过**（Windows 上跳过的仍是符号链接相关用例）。
- 新增/更新的相关测试：`DownloadCheckpointTest`（断点序列化、完成校验、拒绝损坏/越界断点）、`MultiThreadDownloaderTest`（暂停时保留断点）、`PanLinkTest`、`PanClientTest`（stoken 字段、UC 详情归一化、直链解析）、`UpdateSourceTest`（6 项：来源归一、互换、标签/默认页、Info 默认值、双源失败文案）、`WhaleToolDefinitionsTest`（主 41 / 子 40 个工具）。
- 正式 APK：`WhaleShell_Managet_0.1.20.0.apk`，**20,601,419 字节**，SHA-256 `410d85572cc71cdeb3f0f40f0626a5f492f25037b7247ab7ed9fe88ac017c9ce`；`update.json` SHA-256 `3851fd544541b147332bfaba7898fd54aca8a19cdd99fb6917b5fd59a9009adb`。

### 已知限制与未验证项

- **网盘真实下载未验证**：夸克和 UC 的游客账号都只能直接下很小的图片；非图片文件需要登录 Cookie。建议在真机登录网页后复制 Cookie 到「网盘分享下载」页再试；接口可能随官方调整变化。
- Cookie 只保存在页面内存，退出页面即丢；下载任务开始后若需要 Cookie（少数直链仍校验），可能取链/下载失败，需要重新填写。
- 夸克官方下载接口若改版、UC 若缺少所需 Cookie（如 `__puus`），可能取链失败；失败信息会显示在页面上，不会假装开始下载。
- 网盘下载走手机网络/流量，大文件请量力而行；请只下载你有权访问的分享内容。
- **AI 工具的真机 AI 调用未测**（没有 API Key）：7 个新工具的定义数量与参数已由 `WhaleToolDefinitionsTest` 验证，下载/网盘逻辑本身依赖已单测并通过模拟器界面实测的 `DownloadCenter`、`PanClient`；提示词与工具描述已更新。
- 暂停/继续实测为**同一进程内**；应用被系统杀进程后「重新打开显示暂停再续传」由 `DownloadCheckpointTest` / 单元测试覆盖，未做真机杀进程实测。
- 单线程/不支持 Range 的服务器：暂停点在分段下载时有效；此类服务器继续会从头下载（页面已有说明）。
- 0.1.19.0 的 Alpine 存储/工具箱/保活、arm64 Landlock 限制与之前相同（arm64 包装器已打包但未在真机验证）。
- 0.1.20.0 已正式发布到 GitCode 与 GitHub（debug 签名；与之前版本相同的本地构建方式）；`update.json` 已同步为 0.1.20.0 并包含两个来源的地址。两端 Release 资产和 `update.json` 直链已核对为 200，APK 大小为 20,601,419 字节。
## 0.1.21.0（已发布）：美化与优化

这一轮不堆新功能，专门打磨日常使用的观感、可读性和流畅度：

- **文件列表更流畅**
  - 列表改用 ViewHolder 复用行内控件；日期格式器、已保护文件集合的读取只做一次，不再每次绑定都重新创建/读取。
  - 文件夹后面的「N 项」会缓存：每次进入目录只统计一次，滑动时不再对每个文件夹反复 `listFiles()`（大目录里原来这一步最费时）。
  - 顶栏的「N 项」现在可以点：在很长的列表里滑到很下面时，点一下立刻回到顶部（带无障碍说明「项目数，点按回到列表顶部」）。
- **「检查更新」的更新说明更好读**
  - 当前已是最新版本时，不再把更新内容替换成一句「当前已是最新版本，无需更新」，而是继续显示最新版本更新了什么。
  - 优先读取同版本 `update.json` 里给人看的纯文本说明（GitCode / GitHub 主接口成功时也会读）；只有拿不到清单时才退回 Release 正文。这样手机卡片里看到的是「本次更新（…）：…… · ……」的短句，而不是 `#`、`| 来源 | 安装包 |` 这类原始 Markdown。
- **Android 12+ 品牌启动页**
  - 新增 `values-v31/themes.xml`：冷启动显示深海蓝底 + 圆形鲸鱼图标，不再先闪一下系统白屏。Android 11 及以下沿用原主题，不受影响。
- **版本**：0.1.20.0（48）→ **0.1.21.0（49）**。

### 模拟器实测（Android 16 / API 37，x86_64）

- **文件列表**：打开 `SlowSearch`（5000 项）→ 连续上滑到 `scan_1055.txt` 附近 → 点顶栏「5000 项」→ 立即回到顶部 `scan_1.txt`（截图 `353-count-chip-before.png` / `354-count-chip-after.png`）。文件类型图标、名称、大小、时间显示正常。
- **检查更新**：
  - GitCode 来源：显示 `0.1.21.0` / 最新 `V0.1.20.0` /「已是最新版本（来源：GitCode）」，下方保留更新说明，并且已换成可读的纯文本短句（截图 `351-update-readable-notes.png`）。
  - 切到 GitHub：显示「已是最新版本（来源：GitHub，备用通道）」，更新说明同样可读（截图 `352-update-github-readable.png`）。
  - 本轮版本号高于线上版本，只验证了「已是最新 + 说明展示」；「发现新版本 → 下载 APK → 覆盖安装」沿用 0.1.20.0 的代码与逻辑，本轮未重新触发。
- **品牌启动页**：强制停止后冷启动，在 350 ms 左右抓到了深蓝底 + 圆形鲸鱼图标（截图 `350-splash-brand.png`），随后正常进入文件页。

### 测试与构建

- 全量 JVM 单测：**39 个测试类 / 499 个用例，0 失败 0 错误，2 跳过**（与 0.1.20.0 相同的两个 Windows 符号链接用例跳过）；本轮未新增单测，属于 UI/体验与网络返回内容选择逻辑的调整，主要靠模拟器实测。
- 测试包：`WhaleShell_Managet_0.1.21.0-test.apk`，**19,478,472 字节**，SHA-256 `edab5f03b53b916ee0587312c0f03df7860dc4ad33b2b865c4b288080031ee66`，versionCode 49 / versionName 0.1.21.0（debug 签名，与之前版本相同的本地构建方式）。

### 未验证 / 已知限制

- 已正式发布：提交、标签 `V0.1.21.1` 与 `latest`、GitCode / GitHub Release、APK 与 `update.json` 均已上传并同步。
- 更新页只在「已是最新版本」状态下验证；若 Release API 成功但 `update.json` 拉取失败，仍会回退显示 Release 正文原文（不会影响版本判断与下载）。
- 本次只做了 Android 16 x86_64 模拟器验证；真机、Android 5–11 的旧启动行为、暗色模式全页面未做回归。文件列表优化是减少重复工作与内存分配，未做严格的帧率/耗时跑分。
- 0.1.20.0 已发布的 APK 保持不动；本测试包需要覆盖安装 0.1.20.0 或更早版本（不清数据）。
## 0.1.23.0（正式发布）：蓝牙聊天（两台手机直连）

- **新入口**：侧边抽屉「蓝牙聊天」（在「网盘分享下载」下面）。基于经典蓝牙 RFCOMM / SPP，两台手机点对点收发文字消息，不经过互联网、不耗流量。
- **页面**：顶部展示蓝牙状态、本机名称与地址、当前连接状态；已配对设备列表（点对方设备发起连接）；「等待对方连接（监听）」「断开连接」「打开系统蓝牙设置」；下方是聊天气泡、输入框与「发送」。自己消息靠右蓝底白字，对方消息靠左浅蓝底深字，最多保留 200 条并自动滚到底部。
- **使用步骤**：两台手机都装 WhaleShell 0.1.23.0 → 先在系统蓝牙设置里完成配对 → 两台都打开「蓝牙聊天」→ 一台点「等待对方连接（监听）」，另一台在「已配对设备」里点对方设备 → 连接成功后输入消息点「发送」。
- **权限**：Android 12+ 首次进入会请求「附近设备」权限（BLUETOOTH_CONNECT / BLUETOOTH_SCAN），拒绝后按钮变为「授予蓝牙权限」可重试；Android 11 及以下使用旧蓝牙权限。Manifest 声明蓝牙为可选硬件，无蓝牙设备仍可安装和使用其他功能。
- **限制**：只列出系统里已配对的设备，不主动扫描发现新设备；只在本次会话内存中保留消息，不写入本地、不保存历史；单条最多 2000 字，单帧上限 8192 字节，超长行会整行丢弃并在下一行恢复；同一台手机连自己未单独拦截，由系统失败后给出「连接失败」提示。
- **验证**：42 个测试类 / 530 个用例，0 失败 0 错误，2 个原有 Windows 符号链接用例跳过（其中 ChatFrameCodecTest 21 例，覆盖拆包/粘包/UTF-8 跨包/超长行/控制字符清洗等）；Android 16 模拟器实测：抽屉入口、页面渲染、权限申请、蓝牙状态/空列表、监听成功后状态切换、断开连接、未连接时发送被拦截且保留输入、无崩溃。
- **未验证**：真机双机实际蓝牙配对/连接/收发/断线重连未验证（手头没有两台可配对的真机）；模拟器只验证了空态与监听态，未完成两端真实消息互通。计划里的第 2 条「全量回归」仍未做；旧功能沿用 0.1.22.0 的验证结果。

## 0.1.22.0（正式发布）：AI 操作权限与撤销 + 文件类型图标 + 启动页修复 + 菜单整理 + 新手指引

- **启动页图标**：Android 12+ 冷启动不再显示方形白底图标，改为与桌面一致的圆形徽章（深海蓝底 + 白描边圆章）。
- **文件类型图标**：新增 Markdown（绿 M↓）、纯文本/配置/日志/JSON（灰蓝 T）、源码（Java / Kotlin / Python / C / C++ / JS / TS / Go / Rust / Shell，紫 `</>`）、未知文件（灰问号）专用图标；文件夹、APK、图片、音频、视频、PDF、压缩包、Office 等继续按类型分色。
- **菜单整理**：侧边抽屉按使用频率重排（下载 / 网盘 / 回收站 / 查重 / 存储 → 应用 / 进程 → 扫描 / 授权 → 教程 / 更新 / 设置 / 关于）；右上「⋯」只保留当前目录操作（新建文件 / 文件夹、排序与显示、Android/data、刷新），全局工具统一放抽屉。
- **新手指引**：README 顶部新增「快速上手」，补充下载渠道、GitHub/GitCode 双源用途和第一次启动步骤。
- **AI 操作权限**：Whale 右上「对话 → AI 权限」可切换 只读 / 写入与命令需确认（默认推荐）/ 全部自动。只读模式拦截所有写入、下载、安装、命令；确认模式每次执行前弹窗，展示具体命令、文件路径或下载来源，可允许本次或拒绝；设置只保存在本机。
- **AI 操作记录**：记录最近 40 次工具调用（时间、模式、已允许/已拒绝、工具名、参数摘要），在「AI 权限与操作记录」弹窗查看。
- **AI 撤销**：write_file / edit_file / create_dir / delete_file / trash_file / rename_file / move_file / copy_file 执行前保留一次最近操作快照，可在同一弹窗点「撤销最近一次」恢复旧文件并删除新建目标。仅支持普通文件（覆盖备份 ≤20MB）；目录递归、命令、下载、安装、压缩/解压、图片处理不在撤销范围。
- **验证**：41 个测试类 / 509 个用例，0 失败 0 错误，2 个 Windows 符号链接用例跳过；Android 16 模拟器实测启动页、13 种文件图标、抽屉顺序和 AI 权限弹窗 / 三模式切换。
- **未验证 / 未包含**：真实 API Key 下 AI 工具「确认 → 允许/拒绝 → 撤销」完整链路未走真实模型回合；蓝牙聊天（计划第 7 项）尚未实现；其余旧功能沿用 0.1.21.2 的验证结果，未逐项重测。

## 0.1.21.2（正式发布）：深色模式全面修复 + 液态玻璃滑动导航

> 基于 0.1.21.1；**0.1.21.2（versionCode 51）正式发布**。只做两件事：把 0.1.21.1 在深色下「白卡浅字」的对比度问题修好，以及把底部导航升级为真正跟手滑动的液态玻璃胶囊。GitCode 与 GitHub 双端 Release 已同步发布并上传 `update.json`，默认分支与 `latest` 均已指向 V0.1.21.2。

### 深色模式：为什么看不清字，怎么修的

- **根因**：0.1.21.1 把 `bg_card` / `bg_card_flat` 改成浅色乳白玻璃，只写了 `drawable/` 版，没有 `drawable-night/` 版；全 App 有 43 个布局引用它们（设置、关于、下载、网盘分享、重复文件、存储分析、更新、应用列表、编辑器、搜索等）。深色下 `app_text_primary` 变成近白字，落在仍然乳白的卡片上，于是标题几乎隐形。
- **修复**：新增 `res/drawable-night/bg_card.xml` 与 `bg_card_flat.xml`（深海蓝渐变 + 左上冷光 + 右下海蓝折射 + 亮边，与夜间背景同一套语言）。深色下文字恢复清楚。
- **圆形图标按钮**：新增 `drawable-night/bg_glass_icon_button.xml`。0.1.21.1 的菜单/搜索/更多按钮在夜间是浅色玻璃球 + 白图标，同样看不清；现在夜间是深海蓝玻璃球 + 白色图标。
- **未改动浅色**：`drawable/` 下的浅色资源不动，0.1.21.1 的浅色外观保持一致。

### 底部导航：会滑动的液态玻璃胶囊

- 新增自定义容器 `com.DR.RF.main.LiquidNavContainer`（FrameLayout，minSdk 21，无第三方库）。
- **点击切换**：指示胶囊从当前 tab 缓动滑到目标 tab（270ms，PathInterpolator 缓出），滑动中会略微拉伸（sin 曲线，最大 +14%），落位时恢复；动画结束后才启动目标 Activity（三个页面仍是独立 Activity，用 `FLAG_ACTIVITY_REORDER_TO_FRONT` 复用已有实例）。
- **返回联动**：`sLastIndex` 记住上次高亮的 tab。从 Whale / 终端按返回键回来时，旧页面 `onResume` 重新 `BottomNavHelper.setup`，胶囊从刚离开的 tab 滑回本页 tab；`MainActivity.onResume` 也补上了重新同步（0.1.21.1 只在 onCreate 设置一次，返回时会停在旧位置）。
- **跟手拖动**：在导航条上横向滑动时拦截触摸（`touchSlop` + 横向优先），胶囊中心跟随手指移动并按位移拉伸；经过的 tab 实时点亮图标与文字；松手后吸附到最近的 tab，若换了 tab 则缓动到该 tab 并进入页面；取消手势则回弹到当前 tab。拖动时不会误触发下方 tab 的点击（子 View 收到 CANCEL），竖向滚动列表不受影响。
- **滑动高光**：新的 `bg_nav_indicator`（浅色：亮蓝水滴渐变 + 白色亮边 + 左上径向高光 + 右下折射；夜间：深蓝玻璃胶囊 + 青蓝亮边 + 顶部高光）。tab 自身只保留按压缩放/水波纹，不再有静态的选中底；选中态的图标/文字颜色与加粗由滑动高亮监听实时更新。
- **兼容兜底**：`BottomNavHelper.setup` 仍支持旧的静态导航布局；若根容器不是 `LiquidNavContainer`，退回原来的选中底 + 立即跳转。

### 模拟器实测（Android 16 / API 37，x86_64）

- 安装 0.1.21.2（versionCode 51 / versionName 0.1.21.2）成功；安装后确实为 vc51。
- 将 App 外观设为「深色」并重启后逐页截图：
  - 主文件页：深海蓝玻璃卡片、白字可读；底部「文件」选中为蓝色高光胶囊（`370-dark-main.png`）。
  - 设置页：原来几乎隐形的「深色模式 / 选择背景图 / 点击文件的打开方式 / 系统默认应用 / 零宽字符…」标题全部恢复清楚可读（`371-dark-settings.png`）。
  - 网盘分享下载页：深海蓝表单卡 + 亮字 + 输入框清楚（`372-dark-pan.png`）。
  - 文件下载页：链接/保存目录/线程/文件名/高级选项各分区与浅色底文字清楚（`373-dark-download.png`）。
  - Whale 页（原本就是深色界面）：底部「Whale」胶囊选中正确（`374-dark-whale.png`）。
- 底部导航滑动：
  - 主页面点「Whale」→ 进入 WhaleActivity，Whale tab 胶囊高亮正确（`374-dark-whale.png`）。
  - 在 Whale 页底部从 Whale 位置横向拖到「终端」→ 松手后进入 TerminalActivity，胶囊停在终端 tab（`375-dark-terminal-after-drag.png`），终端启动自检通过、可正常显示提示符。
  - 返回键：终端 → Whale，Whale tab 高亮正确（`376-dark-whale-after-back.png`）；再按返回 → 主文件页，「文件」胶囊高亮正确（`377-dark-main-after-back.png`）。
  - 点击切换、拖动切换、返回回位、动画期间无崩溃。
- 说明：滑动/拉伸动画是动态效果，静态截图只能验证落位与页面进入；拖动时的中间帧/缓动曲线未用逐帧录像量化，手感以真机为准。

### 仍未验证 / 限制

- 深色下逐页截图只覆盖了主文件页、设置、网盘分享、文件下载、Whale、终端；其余 30 多个使用同一套 `bg_card` / `bg_card_flat` 夜间资源的页面（关于、重复文件、存储分析、更新、应用列表、编辑器等）没有逐页重拍，建议测试时顺手看一眼，有问题立刻反馈。
- 底部导航拖动只在模拟器上测过 Whale→终端；三页点击、终端→Whale→文件返回已实测。真机高刷新率下的跟手感需真机确认。
- 发布后旧版本（0.1.21.1 及更早）检查到 V0.1.21.2 并下载安装的整条升级链路未在本次发布前重测；GitCode 与 GitHub 双端 Release 资产及 `update.json` 已核对，两端一致。

### 测试与构建

- `:app:testDebugUnitTest :app:assembleDebug` BUILD SUCCESSFUL；39 个测试类 / 499 个用例，0 失败 0 错误，2 跳过（Windows 符号链接用例按设计跳过）。本次未新增单元测试（改动集中在 Drawable 资源与自定义 View 的交互/动画）。
- 正式发布包：`WhaleShell_Managet_0.1.21.2.apk`
  - 大小：19,376,083 字节（约 18.48 MiB）
  - SHA-256：`e2e399bdecead9f7d940380d0fcf7c0d55f8310b269ecdb89e0ff81cae489b44`

## 0.1.21.1（正式发布）：液态玻璃 Liquid Glass 视觉升级

> 取代刚才的 0.1.21.0 测试包（0.1.21.0 从未发布）。动作是「整上液态玻璃」，所以版本从 0.1.21.0（49）升到 **0.1.21.1（50）**；0.1.21.0 的列表优化、检查更新可读说明、品牌启动页全部包含在这个包里。

- **液态玻璃（Liquid Glass）全局视觉**
  - 重做了全站共享的玻璃材质：半透冷白/海蓝渐变打底，左上柔光高光、右下海蓝折射光、底部冷色透光、白色亮边；卡片、按钮、圆形图标按钮、底部胶囊导航都用同一套语言。
  - **主文件页**：顶栏变成半透乳白海蓝玻璃（带高光与冷色折射）；搜索/更多/菜单按钮变成「水滴玻璃球」；文件列表大卡片带左上高光、右下折射与亮边；底部导航变成带顶部水光的悬浮玻璃胶囊；选中项是带白边的蓝色液态胶囊。背景加了左下海蓝光斑与中部柔光，给上层玻璃更多可折射的底色。
  - **其他页面**：深海蓝顶栏加入左上冷光与右下青色折射，统一使用亮边圆角；通用 `bg_card` / `bg_card_flat` 变成极轻冷白渐变 + 左上柔光 + 右下海蓝折射；小卡片、全宽胶囊按钮同步更新。
  - **终端/暗色导航**：深海黑玻璃导航加顶部水光与青蓝折射；暗色选中项加渐变与亮边（与浅色保持同一套材质，但本色仍是深色）。
- **延续 0.1.21.0 的打磨**
  - 文件列表 ViewHolder + 文件夹子项数/日期格式器/已保护设置缓存；顶栏「N 项」点按回顶部。
  - 检查更新：已是最新版本时保留更新说明，并优先显示 `update.json` 的纯文本说明（不再直接展示 Release 的原始 Markdown 表格）。
  - Android 12+ 品牌启动页（深海蓝底 + 圆形鲸鱼图标）。
- **说明**：这是用 Android 原生 Drawable 分层渐变、径向高光与描边实现的「液态玻璃质感」，兼容 minSdk 21，不依赖第三方库；没有做实时模糊/实时折射（需要更高系统版本/额外库，也会影响刚优化过的滑动性能）。壁纸本来就很亮时，高光会相对更含蓄。

### 模拟器实测（Android 16 / API 37，x86_64）

- 安装 0.1.21.1（versionCode 50 / versionName 0.1.21.1）成功；冷启动品牌页正常；主文件页显示正常，文件名/大小/时间/图标清楚可读（截图 `360-liquid-main.png`）。
- 侧边栏打开正常，头部玻璃卡与 v0.1.21.1 版本号可见（截图 `363-liquid-drawer.png`）。
- 「检查更新」页：深海蓝玻璃顶栏 + 两个带高光/亮边的玻璃卡片，GitHub 来源最终返回「已是最新版本（来源：GitHub）」，更新说明仍是可读纯文本（截图 `361-liquid-update.png`）。
- 「网盘分享下载」页：深蓝玻璃顶栏、玻璃表单卡、按钮与底部说明在浅色壁纸上可读，版式未错位（截图 `362-liquid-pan.png`）。
- 文件列表 5000 项回顶、更新说明纯文本显示与 0.1.21.0 相同（未重新截图，沿用 0.1.21.0 已验证逻辑；本次只换 Drawable）。
- 本轮改动只涉及资源 Drawable 与版本号，未改 Java/Kotlin 逻辑。

### 测试与构建

- 全量 JVM 单测：**39 个测试类 / 499 个用例，0 失败 0 错误，2 跳过**（与 0.1.20.0 相同的两个 Windows 符号链接用例跳过）。
- 正式 APK：`WhaleShell_Managet_0.1.21.1.apk`，**19,364,846 字节**，SHA-256 `60675ecf159b3bd24ab40f1a338864d4fa3e56579a545f2dffaeabfa19fc92f2`，versionCode 50 / versionName 0.1.21.1（debug 签名，与之前版本相同的本地构建方式）。

### 未验证 / 已知限制

- 已正式发布：提交、标签 `V0.1.21.1` 与 `latest`、GitCode / GitHub Release、APK 与 `update.json` 均已上传并同步。
- 只在 Android 16 x86_64 模拟器看了主文件页、抽屉、检查更新、网盘分享四屏；其余页面（下载、终端、设置、回收站等）只通过共享 Drawable 统一换材质，未逐屏截图回归。
- 真机、Android 5–11、暗色模式全页面未回归；未做 GPU 过度绘制/帧率跑分。液态玻璃为静态分层高光，不是实时模糊/动态折射。
- 0.1.20.0 已发布的 APK 保持不动；线上 `update.json` 已同步为 0.1.21.1；0.1.21.1 可直接覆盖安装 0.1.20.0 或 0.1.21.0 测试包（不清数据）。
