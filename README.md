# WhaleShell Managet

**Android 文件管理器 · AI 助手 · Alpine Linux 终端**

> 当前版本：**0.1.26.4（versionCode 60）**
> 仓库：[GitCode](https://gitcode.com/Fantasm_s/WhaleShell)（主）· [GitHub](https://github.com/RCYDTJS/WhaleShell)（备用）
> 文档：[使用教程](使用教程.md) · [功能总结](功能总结.md) · [完整更新日志](CHANGELOG.md)

WhaleShell 把「文件管理、AI 助手、Linux 终端」放进同一个 App：文件页负责浏览、搜索、编辑、下载、清理与查看存储；Whale 页接入 DeepSeek，能调用 45 个工具真正操作手机；终端页内置 Alpine Linux 3.20（proot），也可切换系统 Shell。界面语言跟随手机系统：中文系统显示中文，其它语言显示英文。

## 下载与安装

| 渠道 | 下载 | 说明 |
| --- | --- | --- |
| **GitCode（国内主源）** | [WhaleShell_Managet_0.1.26.4.apk](https://gitcode.com/Fantasm_s/WhaleShell/releases/download/V0.1.26.4/WhaleShell_Managet_0.1.26.4.apk) | 国内访问更稳；[Release 页](https://gitcode.com/Fantasm_s/WhaleShell/releases/tag/V0.1.26.4) |
| **GitHub（海外备用）** | [WhaleShell_Managet_0.1.26.4.apk](https://github.com/RCYDTJS/WhaleShell/releases/download/V0.1.26.4/WhaleShell_Managet_0.1.26.4.apk) | 海外访问与备用下载；[Release 页](https://github.com/RCYDTJS/WhaleShell/releases/tag/V0.1.26.4) |

- APK 约 18.7 MB，debug 签名，适合自用与测试；直接覆盖安装即可，**不清应用数据**。
- 基础文件管理支持 Android 5.0+（minSdk 21）；AI 助手 / Alpine 终端建议 Android 8.0+、arm64-v8a 或 x86_64，预留约 300 MB 空间。
- 压缩 / 解压需要 Android 8.0+；更低版本会在入口提示，不会崩溃。
- 卸载或清除应用数据会删除聊天记录、设置、回收站和 Alpine 文件系统；升级前建议备份重要数据。
- 完整历史与每版变更见独立文件 **[CHANGELOG.md](CHANGELOG.md)**。

## 快速上手

1. **文件页**：点文件夹进入；长按文件可看详情 / 移入回收站 / 重命名等；右上角「⋯」是当前目录相关操作，全局功能在左上角抽屉。
2. **终端页**：首次打开会解压 Alpine，出现 `终端自检通过` 和 `WSM ... $` 即可用；不可用时自动回退系统 Shell。`/sdcard` 对应 `/mnt/sdcard`，「设置」里可切换存储挂载、镜像源、工具箱与后台保活。
3. **Whale 页**：右上角「API Key」填 DeepSeek Key 后直接说需求，也可发图片或文件。默认「写入与命令需确认」，可在「对话 → AI 权限与操作记录」调整；建议先小范围试用并备份重要数据。

## 主要功能

- **文件与存储**：浏览、新建、重命名、复制、移动、编辑、压缩 / 解压、打开方式、搜索、四种排序、隐藏文件、SHA-256 详情、回收站、重复文件查找、存储空间分析、文件变化扫描、保护 / 快捷方式。顶栏路径可输入绝对路径、`~`、相对路径、`file://`；新增「本应用数据 / 本应用内部 / 系统字体 / APK 输出」快捷入口。
- **APK 提取**：「已安装应用」长按 →「提取 APK」，安装包保存到 `/storage/emulated/0/WhaleShell/apks`（沿用系统包信息里的真实 APK 路径，不依赖列目录权限；遇到拆分包会注明）。
- **下载与网盘**：多线程分段、断线重试、队列、暂停 / 续传、取消并清理、清空历史；夸克 / UC 分享链接解析与多选下载（非图片文件通常需自备登录 Cookie，仅内存保存）。
- **Whale（AI）**：DeepSeek 对话、图片 / 文件附件、回复复制与导出 `.md`、子智能体、45 个工具、AI 权限三档、最近 40 条操作记录与文件撤销；命令优先在 Alpine 执行，不可用时回退系统 Shell。
- **Alpine Linux 终端**：Alpine 3.20 proot、读写 / 只读（Landlock）/ 关闭三种存储挂载、镜像源与工具箱、前台保活、115 条命令查询、快捷按键、诊断与历史；部分鸿蒙 / 卓易通环境自动使用系统 Shell。
- **外观与交互**：Liquid Glass 界面、深浅色跟随系统、启动页圆徽、底部液态玻璃导航；0.1.26.4 加入二级页面滑入淡入、弹窗轻弹、底部切页叠化、列表首屏错峰入场等过渡动画。蓝牙聊天、网盘等更多细节见 [功能总结.md](功能总结.md)。

## 安全与限制

- 没有 root；`/data`、`/data/app` 等系统目录对普通应用受 Linux 权限限制（`0711` 只能进入、不能列目录），「显示在其他应用上层」等权限不会赋予文件读取能力。可访问的系统位置以系统实际授权为准。
- AI 默认「写入与命令需确认」；「全部自动」风险最高。撤销仅覆盖普通文件操作，命令、下载、安装等不可撤销。
- Android 11+ 对 `Android/data` 的限制取决于系统；旧 SAF 授权只能使用 WhaleShell 自己仍保留的授权，新装用户通常没有旧授权。Alpine / proot 在部分鸿蒙 / 卓易通环境不可用，会自动回退系统 Shell。
- 网盘分享接口可能随平台调整失效；只下载你有权访问的内容。蓝牙聊天仅列系统已配对设备，双机真实收发仍待验证。
- 界面语言目前提供中文与英文；未覆盖的第三方内容、文件名、终端输出和 AI 回复保持原文。

## 构建与测试

环境：JDK 17+（开发机为 JDK 21）、Gradle 8.13、AGP 8.13.2、compileSdk 36、minSdk 21、targetSdk 28。

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

- 当前测试：**45 个测试类、544 个用例，0 失败、0 错误、2 个符号链接用例跳过**（Windows 上按预期跳过）。
- APK 产物：`app/build/outputs/apk/debug/app-debug.apk`；发布时同步更新根目录 `update.json` 并作为 Release 附件上传，移动 `latest` 标签。
- 源码结构：`app/src/main/java/com/DR/RF/`（`main` 文件页、`page` 各功能页、`download` 下载、`whale` AI、`pan` 网盘、`terminal` 终端、`filelogic` 纯逻辑、`ui` 主题与本地化）；`res/anim` 过渡动画，`res/layout-en`、`res/menu-en`、`res/values-en` 与 `res/raw/ui_en.tsv` 英文资源；`app/src/test` 单元测试。
- 文档索引：[使用教程.md](使用教程.md)（入门与操作速查）· [功能总结.md](功能总结.md)（功能与 45 个工具清单）· [CHANGELOG.md](CHANGELOG.md)（完整更新日志）· [terminal-assets-notes.md](terminal-assets-notes.md)（Alpine / proot 资产来源）。
- 维护：本项目由仓库所有者授权维护，人工负责需求与验收；提交信息以 `AI:` 开头，改动先通过单元测试与 `assembleDebug`。许可证：GNU GPL-3.0（见 [LICENSE](LICENSE)）。
