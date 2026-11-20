# DR File Managet

**Android 文件管理器 + AI 助手 + Alpine Linux 终端**

> 当前版本：**2.0.0.4（versionCode 18）**

## 项目简介

DR File Managet 是基于 Android Studio 开发的安卓文件管理工具，最初用于查看文件变化、标记/保护文件。
2.0 版本在文件管理之外增加了两项能力：

- **Whale（AI 助手）**：接入 DeepSeek，带项目上下文的对话问答；
- **终端（Alpine Linux）**：内置 proot + Alpine 3.20 运行环境（arm64-v8a / x86_64），也可以切换成系统 Shell。

界面采用底部导航：**文件 / Whale / 终端**。

## 主要功能

### 文件

- 浏览/打开常见文件，标题栏显示当前目录（路径太长时可在标题上左右滑动查看）；
- 扫描进度实时显示；返回上级、无权限目录等边界情况已处理；
- 文件变化实时监控（通知）、长按标记/保护文件。

### Whale（AI 助手）

- DeepSeek 对话；
- 系统提示词包含项目信息（包名、版本、Android/ABI 等），方便协助分析问题。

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
  清除 Alpine 文件系统、重启终端。

> **兼容性说明**：Alpine 依赖 proot 在 Android 上做路径翻译。多数普通 Android 设备可以正常使用；
> 但 HarmonyOS NEXT（卓易通）等兼容层上 proot 的路径翻译不完整（`cd` / `ls` / 绝对路径会返回
> `Function not implemented` 或 `No such file or directory`），此时应用会自动改用系统 Shell，保证终端可用。
> 想在卓易通上运行完整 Alpine（含 `apk add`），需要 QEMU 虚拟机方案（规划中）。

## 构建

- 环境：Android Studio / JDK 17+（本机使用 JDK 21）、Gradle 8.13、AGP 8.13.2、compileSdk 36；
- 编译：

  ```bash
  ./gradlew :app:assembleDebug
  ```

- 产物：`app/build/outputs/apk/debug/app-debug.apk`；
- 单元测试（终端路径解析 / 命令脚本 / proot 参数生成）：

  ```bash
  ./gradlew :app:testDebugUnitTest
  ```

- 终端资源说明见 `terminal-assets-notes.md`（proot 依赖库补丁、rootfs 来源与校验值）。

## 目录结构

```text
app/src/main/java/com/DR/RF/
├─ main/        文件页、底部导航
├─ page/        DeepSeek 客户端等
└─ terminal/    终端：AlpineRuntime / TerminalSession / TerminalActivity
                / TerminalDiagnostics / TerminalInputView
app/src/main/assets/alpine/{arm64-v8a,x86_64}/rootfs.tar.gz
app/src/main/jniLibs/{arm64-v8a,x86_64}/libproot.so 等
app/src/test/java/com/DR/RF/terminal/  终端逻辑单元测试
```

## 更新日志

- **2.0.0.4**：终端剪贴板（粘贴/复制）、点击任意处弹键盘、快捷按键栏与历史命令、
  启动自检 + 自动回退系统 Shell、诊断（真实命令执行测试）、执行模式设置、终端单元测试；
- **2.0.0.3**：文件页标题改为当前目录（可左右滑动）、终端设置增加启动方式；
- **2.0.0.2**：proot 默认 seccomp 加速 + 兼容模式开关；
- **2.0.0.1**：修复 arm64 设备 ABI 误判导致 Alpine 静默回退；
- **2.0.0.0**：底部导航（文件 / Whale / 终端）、Alpine 终端跨设备适配、新启动图标。

## 注意事项

1. 首次进入软件会申请存储等权限，授予即可；
2. “保护文件”功能不建议用于保护重要文件（仅能及时提醒变化）；
3. 终端里的 Alpine 文件系统位于应用私有目录，卸载应用会一并删除；`home` 目录会尽量保留。
