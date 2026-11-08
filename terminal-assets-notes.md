# Alpine Linux on Android — 二进制资产说明

> 项目：`D:\kaifazhegongju\DR_File_Managet`（applicationId `com.DR.RF`，minSdk 21 / targetSdk 28）
> 目标：在 App 内通过 proot 运行 Alpine Linux（x86_64 模拟器 + arm64-v8a 真机）
> 本文档记录：文件来源、版本、大小、SHA256、ELF 架构校验、rootfs 校验、proot 启动命令与环境变量、依赖库、ABI 对应关系、风险。
> 所有 SHA256 均为大写十六进制。生成/校验日期：2026-11-07。
> 本次只新增 assets / jniLibs / 本说明文件，**未修改**任何 Java、XML、Gradle 文件，未执行 git 操作。

---

## 0. 结论速览

| 项 | 状态 |
|---|---|
| Alpine 3.20.10 minirootfs（x86_64） | ✅ 已交付并校验 |
| Alpine 3.20.10 minirootfs（aarch64） | ✅ 已交付并校验 |
| Termux proot 5.1.107.102（x86_64） | ✅ 已交付并校验 |
| Termux proot 5.1.107.102（aarch64） | ✅ 已交付并校验 |
| proot loader（两种 ABI） | ✅ 已交付并校验 |
| libtalloc 2.5.0（两种 ABI） | ✅ 已交付并校验 |
| libandroid-shmem 0.7（两种 ABI） | ✅ 已交付并校验 |
| x86_64 端到端运行（shell 域） | ✅ 已在 Android 17 (API 37) x86_64 模拟器实测通过 |
| x86_64 App 域（App UID + nativeLibraryDir） | ✅ 已用等价测试 APK（targetSdk 28、extractNativeLibs=true）实测通过 |
| arm64-v8a 端到端运行 | ⚠️ 仅静态校验（本机无 arm64 设备/镜像），未实机运行 |

**最短结论**：把 `jniLibs/<abi>` 的 4 个 `.so` 与 `assets/alpine/<abi>/rootfs.tar.gz` 打进 APK，运行时设置 `LD_LIBRARY_PATH`、`PROOT_LOADER`、`PROOT_TMP_DIR` 三个环境变量，执行第 7 节的命令即可启动 Alpine。x86_64 已在模拟器实测：`/bin/sh`、busybox、apk、网络、`apk add` 全部正常；App 域（`nativeLibraryDir` + App UID）也已用等价测试 APK 验证通过（§11.3）。

---

## 1. 交付文件清单

### 1.1 rootfs（原样压缩包，不解压）

| ABI | 路径（相对项目根） | 大小（字节） | SHA256 | 版本 |
|---|---|---|---|---|
| x86_64 | `app/src/main/assets/alpine/x86_64/rootfs.tar.gz` | 3,495,072 | `0D44A414245F043AE56872A23762E6C9BEE585DA2CBE4AA81CBD0331EAF53223` | Alpine 3.20.10 |
| arm64-v8a | `app/src/main/assets/alpine/arm64-v8a/rootfs.tar.gz` | 3,952,266 | `61AC877FDBCEE6914731BC22A4ED5668EA3470F201F97A7078931C48B71BBEEC` | Alpine 3.20.10 |

两个文件均为 **Alpine 官方 minirootfs 原文件**，未做任何修改（未解压、未重打包）。文件名统一改为 `rootfs.tar.gz`，gzip 与 tar 内容保持原样。

### 1.2 proot 及依赖（jniLibs，Android native lib 命名）

| ABI | 路径（相对项目根） | 大小（字节） | SHA256 | 说明 |
|---|---|---|---|---|
| x86_64 | `app/src/main/jniLibs/x86_64/libproot.so` | 277,144 | `08926A2164A54A4F7D8D4E64320FD4791E664906851600FD64491463B409A2D2` | proot 5.1.107.102（已做 2 字节 NEEDED 修补，见 §5） |
| x86_64 | `app/src/main/jniLibs/x86_64/libproot-loader.so` | 18,368 | `A836B0569C84B1661333D16BACF6B396FF08FEA816A5C936A82E08DDEECA8341` | proot loader（ET_EXEC，必须可执行） |
| x86_64 | `app/src/main/jniLibs/x86_64/libtalloc.so` | 32,536 | `7FA6722A4320495B1B85832FC7FD02DE0CB367B45F116C1921B2830A6936DA90` | libtalloc 2.5.0（由 `libtalloc.so.2` 改名，字节不变） |
| x86_64 | `app/src/main/jniLibs/x86_64/libandroid-shmem.so` | 14,368 | `092926060298ACD3778E6239033D7AEF1280DCB59AEBE021A3719612E6A3465F` | libandroid-shmem 0.7 |
| arm64-v8a | `app/src/main/jniLibs/arm64-v8a/libproot.so` | 259,832 | `AAD737C5B546EE7471F133BE90EF20F765AA98A303522557CEED3DFF76605085` | proot 5.1.107.102（已做 2 字节 NEEDED 修补） |
| arm64-v8a | `app/src/main/jniLibs/arm64-v8a/libproot-loader.so` | 18,136 | `1DA54355333CCA3FB6EE10E3B82A24DF24FB230C99241CE83809BF9E240609B5` | proot loader |
| arm64-v8a | `app/src/main/jniLibs/arm64-v8a/libtalloc.so` | 33,592 | `742B438C4D09E276985A61D44164C9DE207B6D8CC268F3018CB3001961BCB309` | libtalloc 2.5.0（由 `libtalloc.so.2` 改名） |
| arm64-v8a | `app/src/main/jniLibs/arm64-v8a/libandroid-shmem.so` | 14,432 | `84475798E07C8174DBBFAEC70A827FDB02F19FFA69A589380C13E7507FD0E731` | libandroid-shmem 0.7 |

> 每个 ABI 只需这 4 个文件；`libc.so`、`liblog.so` 使用 Android 系统库，不需要也不应该打包。
> `libtalloc.so` 与上游 `libtalloc.so.2` 内容完全相同（仅文件名不同），其 ELF `SONAME` 仍是 `libtalloc.so.2`，不影响加载（已实测）。

---

## 2. 来源 URL 与版本

### 2.1 Alpine rootfs（国内镜像 TUNA）

| ABI | 来源 URL | 版本 |
|---|---|---|
| x86_64 | `https://mirrors.tuna.tsinghua.edu.cn/alpine/v3.20/releases/x86_64/alpine-minirootfs-3.20.10-x86_64.tar.gz` | 3.20.10 |
| aarch64 | `https://mirrors.tuna.tsinghua.edu.cn/alpine/v3.20/releases/aarch64/alpine-minirootfs-3.20.10-aarch64.tar.gz` | 3.20.10 |

等价镜像（同一文件，可互换）：
- `https://mirrors.aliyun.com/alpine/v3.20/releases/x86_64/alpine-minirootfs-3.20.10-x86_64.tar.gz`
- `https://mirrors.huaweicloud.com/alpine/v3.20/releases/x86_64/alpine-minirootfs-3.20.10-x86_64.tar.gz`
- `https://mirrors.tuna.tsinghua.edu.cn/alpine/latest-stable/…`（当前 latest-stable 为 3.24.4，如需升级可替换）

### 2.2 Termux 包（TUNA 的 termux-main APT 仓库）

索引（用于定位包的真实路径与依赖）：
- `https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main/dists/stable/main/binary-x86_64/Packages`（1,869,985 字节，SHA256 `D50D10E11289100C425EE37ADED09BD571D50CED968EB484C5F443ED0B02197B`）
- `https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main/dists/stable/main/binary-aarch64/Packages`（1,878,907 字节，SHA256 `FE6F63858741235C44440C953823C96F06118F5B8BA3AB2018AB9A675BCCA5CF`）

包文件（.deb）与校验：

| 包 | ABI | 下载 URL | 版本 | .deb 大小 | .deb SHA256 |
|---|---|---|---|---|---|
| proot | x86_64 | `https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main/pool/main/p/proot/proot_5.1.107.102_x86_64.deb` | 5.1.107.102 | 113,996 | `2497064226C15971BE8131C7FACEAD94A06C225347796326A383C832DCA57758` |
| proot | aarch64 | `https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main/pool/main/p/proot/proot_5.1.107.102_aarch64.deb` | 5.1.107.102 | 103,028 | `10A394B585C2FC2B2C8502544F4E5F1BE581DC8BFFF79E8BA62F16207423E030` |
| libtalloc | x86_64 | `https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main/pool/main/libt/libtalloc/libtalloc_2.5.0_x86_64.deb` | 2.5.0 | 34,536 | `B8C6D95F20075DC1F9EC6573575B2444E8D526E48E0D8D6D5CF4E071E6E06530` |
| libtalloc | aarch64 | `https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main/pool/main/libt/libtalloc/libtalloc_2.5.0_aarch64.deb` | 2.5.0 | 34,036 | `556591F43BB773AD8777E1A29522640866A55F95DAB71914418B94A8C58AD5A7` |
| libandroid-shmem | x86_64 | `https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main/pool/main/liba/libandroid-shmem/libandroid-shmem_0.7_x86_64.deb` | 0.7 | 7,388 | `FFA9E4C87467B158B148D0FF92DDA796AA038276C2075AF3269CDCDB06F25797` |
| libandroid-shmem | aarch64 | `https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main/pool/main/liba/libandroid-shmem/libandroid-shmem_0.7_aarch64.deb` | 0.7 | 7,216 | `0DA3A24D558B93C92BCF8D611E0826A99FF96E396B148E6CDF33B47C47C57FF6` |

`control` 元数据（原文）：
- proot：`Depends: libandroid-shmem, libtalloc`，`Description: Emulate chroot, bind mount and binfmt_misc for non-root users`，Maintainer: Michal Bednarski @michalbednarski
- libtalloc：`Description: Hierarchical, reference counted memory pool system with destructors`
- libandroid-shmem：`Description: System V shared memory emulation on Android using ashmem`

### 2.3 解包方式说明

Windows 自带 `tar.exe`（bsdtar）能读 `.deb`（ar 归档）并列出成员，但**没有内置 xz 解码器**（`tar -xf data.tar.xz` 会报 `Can't initialize filter; unable to run program "xz -d -qq"`）。本次使用捆绑 Python 的 `lzma` 解出 `data.tar.xz` 后再提取，未安装 7-Zip。包内路径为 `data/data/com.termux/files/usr/…`。

---

## 3. 二进制校验结果（ELF / 架构）

校验方法：读取文件头 4 字节 + ELF header 的 `e_machine`（偏移 0x12，小端 2 字节），并解析 program header / dynamic 段。

- 所有 8 个 `.so` 的魔数均为 `7F 45 4C 46`（`\x7fELF`），均为 **ELF64、小端、OSABI=0（SysV，Android bionic 正常值）**。
- `0x3E` = 62 = x86-64；`0xB7` = 183 = AArch64。目录与架构全部匹配。

| 文件 | 魔数 | Class | Type | e_machine | 结论 |
|---|---|---|---|---|---|
| `jniLibs/x86_64/libproot.so` | `7F 45 4C 46` | ELF64 LE | ET_DYN (PIE) | `0x3E` (x86-64) | ✅ 匹配 x86_64 |
| `jniLibs/x86_64/libproot-loader.so` | `7F 45 4C 46` | ELF64 LE | ET_EXEC | `0x3E` (x86-64) | ✅ 匹配 x86_64 |
| `jniLibs/x86_64/libtalloc.so` | `7F 45 4C 46` | ELF64 LE | ET_DYN | `0x3E` (x86-64) | ✅ 匹配 x86_64 |
| `jniLibs/x86_64/libandroid-shmem.so` | `7F 45 4C 46` | ELF64 LE | ET_DYN | `0x3E` (x86-64) | ✅ 匹配 x86_64 |
| `jniLibs/arm64-v8a/libproot.so` | `7F 45 4C 46` | ELF64 LE | ET_DYN (PIE) | `0xB7` (AArch64) | ✅ 匹配 arm64-v8a |
| `jniLibs/arm64-v8a/libproot-loader.so` | `7F 45 4C 46` | ELF64 LE | ET_EXEC | `0xB7` (AArch64) | ✅ 匹配 arm64-v8a |
| `jniLibs/arm64-v8a/libtalloc.so` | `7F 45 4C 46` | ELF64 LE | ET_DYN | `0xB7` (AArch64) | ✅ 匹配 arm64-v8a |
| `jniLibs/arm64-v8a/libandroid-shmem.so` | `7F 45 4C 46` | ELF64 LE | ET_DYN | `0xB7` (AArch64) | ✅ 匹配 arm64-v8a |

其他关键属性：

| 属性 | x86_64 | arm64-v8a |
|---|---|---|
| `libproot.so` 解释器 | `/system/bin/linker64` | `/system/bin/linker64` |
| `libproot.so` 入口 | `0x169b0` | `0x1597c` |
| `libproot.so` RUNPATH | `/data/data/com.termux/files/usr/lib` | 同左 |
| `libproot.so` Android API（`.note.android.ident`） | **24** | **24** |
| `libproot.so` LOAD 对齐 | `0x4000`（16 KB） | `0x4000`（16 KB） |
| `libproot-loader.so` 入口 | `0x600000000000` | `0x5400000000` |
| `libproot-loader.so` 解释器/依赖 | 无 / 无 | 无 / 无 |
| `libtalloc.so` SONAME / NEEDED | `libtalloc.so.2` / `libc.so` | 同左 |
| `libandroid-shmem.so` SONAME / NEEDED | 无 / `liblog.so`, `libc.so` | 同左 |

说明：
- `RUNPATH` 指向 Termux 的安装路径，**不能依赖**；必须用 `LD_LIBRARY_PATH` 指向 App 的 `nativeLibraryDir`（实测 `LD_LIBRARY_PATH` 优先于 `DT_RUNPATH`）。
- `LOAD align = 0x4000` 表示已按 16 KB 页对齐，可兼容 Android 15+ 的 16 KB page size 设备。
- `libproot.so` 的 `.note.android.ident` 标记 API 24，意味着该二进制按 Android 7.0 构建（见 §12 风险）。

---

## 4. rootfs 校验结果（`tar -tzf`）

命令：

```powershell
tar -tzf app\src\main\assets\alpine\x86_64\rootfs.tar.gz
tar -tzf app\src\main\assets\alpine\arm64-v8a\rootfs.tar.gz
```

两者均正常列出，**518 个条目**，构成：

| 条目类型 | 数量 |
|---|---|
| 普通文件 | 87 |
| 目录 | 97 |
| 符号链接 | 334 |
| 硬链接 | 0 |
| 设备节点 / FIFO | 0 |
| PAX 扩展头 | 0 |

关键文件核对（两个架构结构相同）：

| 路径 | x86_64 | arm64-v8a |
|---|---|---|
| `bin/sh` | 符号链接 → `/bin/busybox`（mode 0777） | 同左 |
| `bin/busybox` | 808,712 字节，0755 | 919,232 字节，0755 |
| `sbin/apk` | 69,648 字节，0755 | 134,720 字节，0755 |
| `lib/ld-musl-*.so.1` | `ld-musl-x86_64.so.1`，649,832 字节 | `ld-musl-aarch64.so.1`，723,408 字节 |
| `etc/alpine-release` | 内容 `3.20.10\n`（8 字节） | 同左 |
| `etc/apk/arch` | `x86_64\n` | `aarch64\n` |
| `usr/bin/env`、`etc/passwd`、`root/` | 存在 | 存在 |

其他：
- 解压后普通文件合计约 **7.44 MiB**（x86_64）/ **8.41 MiB**（arm64）；落在设备上按 4 KB 块计算约 **11 MiB**（含 334 个符号链接）。
- **rootfs 中没有 `etc/resolv.conf`**（只有 `etc/hosts`、`etc/hostname`），需要 App 首次启动时写入，否则 `apk` 无法解析域名。
- 334 个符号链接中包含大量**绝对路径**链接（如 `usr/bin/yes -> /bin/busybox`）。这是 chroot/proot 的正常做法，解压时必须保留符号链接本身，不能跟随/展开，否则 rootfs 会损坏。
- minirootfs 使用 **symlink 而非 hardlink**，所以解压本身不需要 proot 的 `--link2symlink`；但后续 `apk add` 会用硬链接，运行时仍建议加 `--link2symlink`（已实测）。

---

## 5. proot 二进制改动说明（重要，必读）

### 5.1 改了什么

上游 Termux proot 的 `DT_NEEDED` 是 `libtalloc.so.2`。Android 的 jniLibs 约定与打包/校验链路只对 `lib*.so` 形式最稳妥，`libtalloc.so.2` 这种以数字结尾的文件名在不同 AGP / 安装器 / 校验工具上不保证被原样打包和解压。因此：

1. 将 `libtalloc.so.2` **原字节复制**为 `libtalloc.so`；
2. 在 `libproot.so` 的 `.dynstr` 中把字符串 `libtalloc.so.2` 就地改为 `libtalloc.so`（用 `\0` 填充剩余字节），使 `DT_NEEDED` 与文件名一致。

### 5.2 精确改动

| ABI | 文件偏移 | 原字节 | 新字节 | 说明 |
|---|---|---|---|---|
| x86_64 | 7094–7095 | `2E 32`（`.` `2`） | `00 00` | 仅 2 字节 |
| arm64-v8a | 7128–7129 | `2E 32`（`.` `2`） | `00 00` | 仅 2 字节 |

- 原字符串：`libtalloc.so.2\0` → 新字符串：`libtalloc.so\0\0\0`（后续字符串偏移不变，文件大小不变）。
- 修补前（上游原始二进制）SHA256：
  - x86_64：`3DD2E5B23AEE8DD8588750117F03B1B7971314E7457067AF803D78D57306391D`（277,144 字节）
  - arm64-v8a：`3621937C1C5A98D0D39CA599AF573A6BC15128690606D535E8B05DA00CEC4F41`（259,832 字节）
- 修补后 SHA256 见 §1.2。
- 修补后 `DT_NEEDED` 为：`libtalloc.so`、`libandroid-shmem.so`、`libc.so`（已用 ELF 解析器复核）。
- 未改动任何代码段、未加壳、未重排节表；除这 2 字节外与上游完全一致。
- 无 `DT_VERNEED`/符号版本引用该字符串，因此改名不影响符号解析（已检查 dynamic 段）。

### 5.3 如果想恢复原版

用 `.deb` 中原始 `proot` 替换 `libproot.so`，同时把 `libtalloc.so.2`（原文件）放进 `jniLibs/<abi>/`，并确保它能被打包/解压到 `nativeLibraryDir`。若不确定打包行为，更稳妥的做法仍是保留当前修补版。

---

## 6. 依赖库清单

| 库 | 来源 | 是否随 APK | 运行时去向 | 说明 |
|---|---|---|---|---|
| `libtalloc.so`（SONAME `libtalloc.so.2`） | Termux libtalloc 2.5.0 | ✅ 打包 | `nativeLibraryDir` | proot 直接依赖；必须通过 `LD_LIBRARY_PATH` 找到 |
| `libandroid-shmem.so` | Termux libandroid-shmem 0.7 | ✅ 打包 | `nativeLibraryDir` | proot 的 ashmem/memfd 扩展依赖 |
| `libproot-loader.so` | Termux proot 包内 `libexec/proot/loader` | ✅ 打包 | `nativeLibraryDir` | 不是“库”，是 proot 用来加载 guest PIE 程序的可执行 loader；`PROOT_LOADER` 指向它 |
| `libc.so` | Android 系统 | ❌ | `/system/lib64` | bionic |
| `liblog.so` | Android 系统 | ❌ | `/system/lib64` | `libandroid-shmem` 依赖 |

- 不需要 `libc++_shared.so`、`libgcc`、`libandroid-support`（proot 的 NEEDED 中没有）。
- `libproot-loader.so` **没有** `DT_NEEDED`，不需要额外库；它必须具有可执行权限（实测 Android 17 安装器解压出的 native lib 为 `-rwxr-xr-x`，见 §11.3）。
- `libtalloc.so` 是从 `.deb` 的 `libtalloc.so.2` 改名而来，**没有修改其内容**；其 SONAME 仍为 `libtalloc.so.2`，bionic 按文件名加载时不校验 SONAME，实测正常。

---

## 7. 在 App 内启动 Alpine 的完整命令

### 7.1 变量定义（运行时由 Java/Kotlin 取得，不要硬编码）

```text
LIBDIR   = context.getApplicationInfo().nativeLibraryDir
           # 例：/data/app/~~xxxx/com.DR.RF-yyyy/lib/x86_64
FILES    = context.getFilesDir()
           # 例：/data/user/0/com.DR.RF/files
CACHE    = context.getCacheDir()
           # 例：/data/user/0/com.DR.RF/cache
ROOTFS   = FILES/alpine/x86_64          # arm64 设备则为 .../arm64-v8a
PROOT_TMP= CACHE/proot-tmp              # 必须先 mkdirs()
```

`ROOTFS` 是 rootfs.tar.gz 解压后的目录（内部应直接是 `bin/ etc/ lib/ usr/ …`，不要多一层 `alpine/`）。

### 7.2 启动命令（x86_64 实测通过；arm64 把路径换成 arm64-v8a 即可）

```sh
export LD_LIBRARY_PATH="$LIBDIR"
export PROOT_LOADER="$LIBDIR/libproot-loader.so"
export PROOT_TMP_DIR="$PROOT_TMP"
unset LD_PRELOAD

"$LIBDIR/libproot.so" \
  --kill-on-exit \
  --link2symlink \
  -0 \
  -r "$ROOTFS" \
  -b /dev \
  -b /proc \
  -b /sys \
  -b /dev/pts \
  -w /root \
  /usr/bin/env -i \
    HOME=/root \
    PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \
    TERM=xterm-256color \
    LANG=C.UTF-8 \
    /bin/sh -l
```

单行写法（便于粘贴到 `adb shell` 或 `Runtime.exec` 调试）：

```sh
LD_LIBRARY_PATH=$LIBDIR PROOT_LOADER=$LIBDIR/libproot-loader.so PROOT_TMP_DIR=$PROOT_TMP $LIBDIR/libproot.so --kill-on-exit --link2symlink -0 -r $ROOTFS -b /dev -b /proc -b /sys -b /dev/pts -w /root /usr/bin/env -i HOME=/root PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin TERM=xterm-256color LANG=C.UTF-8 /bin/sh -l
```

非交互执行（跑一条命令就退出）：

```sh
... $LIBDIR/libproot.so --kill-on-exit --link2symlink -0 -r "$ROOTFS" \
    -b /dev -b /proc -b /sys -b /dev/pts -w /root \
    /usr/bin/env -i HOME=/root PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \
    /bin/sh -c "cat /etc/alpine-release; apk --version"
```

### 7.3 ProcessBuilder 写法（推荐，避免 shell 转义）

```java
List<String> cmd = new ArrayList<>();
cmd.add(libDir + "/libproot.so");
cmd.add("--kill-on-exit");
cmd.add("--link2symlink");
cmd.add("-0");
cmd.add("-r"); cmd.add(rootfs);
cmd.add("-b"); cmd.add("/dev");
cmd.add("-b"); cmd.add("/proc");
cmd.add("-b"); cmd.add("/sys");
cmd.add("-b"); cmd.add("/dev/pts");
cmd.add("-w"); cmd.add("/root");
cmd.add("/usr/bin/env");
cmd.add("-i");
cmd.add("HOME=/root");
cmd.add("PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
cmd.add("TERM=xterm-256color");
cmd.add("LANG=C.UTF-8");
cmd.add("/bin/sh");
cmd.add("-l");

ProcessBuilder pb = new ProcessBuilder(cmd);
Map<String,String> env = pb.environment();
env.put("LD_LIBRARY_PATH", libDir);
env.put("PROOT_LOADER", libDir + "/libproot-loader.so");
env.put("PROOT_TMP_DIR", prootTmpDir);   // 必须已存在且可写
env.remove("LD_PRELOAD");                 // 关键：不要继承任何 preload
// pb.redirectErrorStream(true);
Process p = pb.start();
```

### 7.4 命令逐项解释

| 参数 | 作用 | 是否必需 |
|---|---|---|
| `--kill-on-exit` | proot 退出时杀掉 guest 里所有进程，避免僵尸/泄漏 | 建议 |
| `--link2symlink` | 把 guest 的 hardlink 操作模拟为 symlink，`apk add`/`dpkg` 必需 | 建议（实测 apk 正常） |
| `-0` | fake root（uid/gid 0），让 `apk` 认为自己是 root | 必需（否则 apk 拒绝安装） |
| `-r <rootfs>` | guest 根目录 | 必需 |
| `-b /dev` `-b /proc` `-b /sys` | 绑定 Android 的 /dev、/proc、/sys，供 guest 使用 | 建议（apk、网络、终端需要） |
| `-b /dev/pts` | 绑定 pty，交互式 shell 需要 | 交互式时建议 |
| `-w /root` | guest 初始工作目录 | 建议 |
| `/usr/bin/env -i …` | 清空 Android 继承的环境变量，避免 `ANDROID_*`、`LD_PRELOAD` 污染 guest | 强烈建议 |
| `/bin/sh -l` | 登录 shell | 可替换为任意命令 |

> `-0` 只伪造 uid/gid；实测 guest 内 `id` 的 **附加组**仍会显示宿主 App 的组（如 1004、1015 等），这是 proot fake_id0 的行为，不影响功能。

---

## 8. 环境变量说明（宿主侧，启动 proot 的进程）

| 变量 | 必需 | 建议值 | 不设置的后果（实测/已知） |
|---|---|---|---|
| `LD_LIBRARY_PATH` | ✅ 必需 | `nativeLibraryDir` | 实测报错：`CANNOT LINK EXECUTABLE ".../libproot.so": library "libtalloc.so" not found: needed by main executable` |
| `PROOT_LOADER` | ✅ 必需 | `nativeLibraryDir/libproot-loader.so` | 实测：`proot error: execve("/bin/sh"): No such file or directory`（没有 loader，guest PIE 程序无法启动） |
| `PROOT_TMP_DIR` | ✅ 必需 | `cacheDir/proot-tmp`（先 `mkdirs()`） | proot 默认用 `/tmp`，Android 上不存在/不可写；会报 “Please set PROOT_TMP_DIR …” 或临时文件失败 |
| `PROOT_NO_SECCOMP` | ⭕ 可选 | `1` | 某些内核/seccomp 策略下 proot 的 seccomp 加速不可用，设 1 可回退；代价是性能略降 |
| `PROOT_F2FS_WORKAROUND` | ⭕ 可选 | `1` | `/data` 为 f2fs 的机型上遇到 proot 异常时可尝试 |
| `PROOT_L2S_DIR` | ⭕ 可选 | 可写目录 | `--link2symlink` 的临时链接目录；默认在 rootfs 内，rootfs 只读时才需要 |
| `LD_PRELOAD` | ❌ 必须清除 | 不设置 | 若 App 进程里带 `libtermux-exec.so` 等 preload，proot 会警告并可能把路径改写错；`env.remove("LD_PRELOAD")` |

补充：
- 不要设置 `PROOT_LOADER_32`（本次未提供 32 位 loader，见 §12）。
- `LD_LIBRARY_PATH` 只放 `nativeLibraryDir`，**不要**把 rootfs 的 `/lib` 加进去（那是 musl 库，给 guest 用的，宿主 bionic 不能加载）。
- 若设备上装了 Termux，`libproot.so` 的 RUNPATH 可能命中 Termux 的 `/data/data/com.termux/files/usr/lib`；`LD_LIBRARY_PATH` 优先级更高，仍会使用我们打包的库（已按 bionic 搜索顺序确认）。

---

## 9. ABI 对应关系：x86_64 vs arm64-v8a

| 设备/模拟器 | rootfs | jniLibs | 说明 |
|---|---|---|---|
| x86_64 模拟器（如 `sdk_gphone64_x86_64`） | `assets/alpine/x86_64/rootfs.tar.gz` | `jniLibs/x86_64/` 4 个 `.so` | 实测通过 |
| arm64-v8a 真机 | `assets/alpine/arm64-v8a/rootfs.tar.gz` | `jniLibs/arm64-v8a/` 4 个 `.so` | 静态校验通过，未实机运行 |
| armeabi-v7a / x86（32 位） | ❌ 无 | ❌ 无 | 不支持；`libproot.so`/loader 只有 64 位 |

选择方式（Kotlin/Java）：

```java
String abi = Build.SUPPORTED_ABIS[0];   // "x86_64" / "arm64-v8a" / 其他
boolean ok = abi.equals("x86_64") || abi.equals("arm64-v8a");
String assetDir = abi.equals("x86_64") ? "alpine/x86_64" : "alpine/arm64-v8a";
```

注意：
- **三件套必须同 ABI**：rootfs、libproot.so、libproot-loader.so、libtalloc.so、libandroid-shmem.so。混用会在 proot 启动时报 `Exec format error` 或 loader 失败。
- APK 同时包含两个 ABI 时，安装器只会解压设备匹配的 ABI 到 `nativeLibraryDir`；assets 里的两份 rootfs 都会保留，App 按 `SUPPORTED_ABIS[0]` 选择即可。
- 不要用 `Build.CPU_ABI`（已废弃），用 `Build.SUPPORTED_ABIS`。
- 若未来加 `abiFilters`/ABI splits，务必保留 `x86_64` 与 `arm64-v8a` 两套，否则对应设备会缺文件。

---

## 10. Android 工程集成注意事项

1. **`extractNativeLibs` 必须为 true**：本项目 `app/src/main/AndroidManifest.xml` 第 35 行已经是 `android:extractNativeLibs="true"`（本次未改）。只有解压出来，`nativeLibraryDir` 里才有可执行的 `libproot.so` / `libproot-loader.so`（实测解压权限 0755，见 §11.3）。若改成 false（或 AGP 用 `useLegacyPackaging=false` 覆盖），文件留在 APK 内，**无法 exec**。
2. **AGP 打包验证**：构建后检查 APK：
   ```powershell
   tar -tf app\build\outputs\apk\debug\app-debug.apk | Select-String 'lib/(x86_64|arm64-v8a)/'
   ```
   应能看到每个 ABI 的 4 个文件：`libproot.so`、`libproot-loader.so`、`libtalloc.so`、`libandroid-shmem.so`。
   同时确认 merged manifest 中 `extractNativeLibs="true"`。
3. **不要重命名/裁剪**这 4 个文件；`libproot-loader.so` 虽不是常规库，但必须按原文件名存在。
4. **解压 rootfs**：用 Android 自带 `tar`（toybox）即可，已实测：
   ```sh
   mkdir -p "$ROOTFS"
   tar -xzf "$FILES/alpine/x86_64/rootfs.tar.gz" -C "$ROOTFS"
   ```
   必须保留符号链接与权限；不要用会“跟随符号链接/丢失 mode”的 Java 解压实现。解压目标必须是**内部存储**（`filesDir`），不要放 `/sdcard`（FAT/exFAT 不支持 symlink 与权限）。
5. **首次启动准备**：
   - `mkdirs()` 创建 `PROOT_TMP_DIR`；
   - 写入 `$ROOTFS/etc/resolv.conf`（rootfs 里没有），例如 `nameserver 223.5.5.5`；
   - 可选：把 `$ROOTFS/etc/apk/repositories` 换成国内镜像（见 §11.3）。
6. **minSdk 21 与 API 24**：proot 二进制按 API 24 构建（`.note.android.ident=24`）。Android 5.x/6.x（API 21–23）上可能因缺少 bionic 符号而无法启动。建议运行时用 `Build.VERSION.SDK_INT >= 24` 做功能开关，或在后续版本把 minSdk 提到 24。
7. **targetSdk 28**：保持不变有利于在 App 私有目录执行二进制（Android 10+ 对 targetSdk≥29 的 W^X 限制更严）。`nativeLibraryDir`（apk_data_file）本身可执行，是更稳的落点。
8. **进程与 PTY**：`--kill-on-exit` 只是 proot 退出时清理；App 侧仍需在退出/回调时 `Process.destroy()`。交互式终端需要 PTY（如 Termux 的 terminal-emulator），普通 `ProcessBuilder` 管道没有 job control/窗口大小。
9. **并发**：不要同时对同一个 rootfs 启动两个 proot 实例（临时文件、link2symlink 目录会冲突）；需要多会话时用不同 rootfs 副本或加锁。
10. **APK 体积**：两个 rootfs 合计约 7.4 MB（压缩后），解压后约 11 MB/份；若在意体积，可用 ABI splits 或首次启动下载，但本次按“全部内置”交付。

---

## 11. 实测记录

### 11.1 环境

```text
设备：emulator-5554（sdk_gphone64_x86_64）
Android：17（API 37），安全补丁 2026-08-05
内核：Linux 6.12.81-android16-6-g4f69fc7b210c-ab16167562 x86_64
ABI：x86_64（abilist: x86_64, arm64-v8a）
```

### 11.2 步骤与结果（全部通过）

1. `adb push` 4 个 jniLibs 文件 + `rootfs.tar.gz` 到 `/data/local/tmp/alpine-e2e`；
2. `chmod 755 lib/*`；
3. Android 自带 `tar -xzf rootfs.tar.gz -C rootfs` → **成功**，`rootfs/bin/sh -> /bin/busybox` 符号链接保留，`ld-musl-x86_64.so.1` / `sbin/apk` 权限 0755；
4. 用 §7.2 的命令启动 →
   ```text
   GUEST_OK
   3.20.10
   x86_64
   uid=0(root) gid=0(root) ...
   BusyBox v1.36.1 (2025-11-23 14:32:18 UTC) multi-call binary.
   apk-tools 2.14.4, compiled for x86_64.
   ```
5. 网络与包管理：
   ```text
   fetch https://mirrors.tuna.tsinghua.edu.cn/alpine/v3.20/main/x86_64/APKINDEX.tar.gz
   v3.20.10-123-g162aaa7b431 [...]
   OK: 5529 distinct packages available
   (1/1) Installing tree (2.1.1-r0)
   Executing busybox-1.36.1-r31.trigger
   OK: 8 MiB in 15 packages
   tree v2.1.1 ...
   ```
   说明 `--link2symlink`、HTTPS、DNS、包脚本、busybox trigger 都正常。
6. 反向验证：
   - 不设 `LD_LIBRARY_PATH` → `CANNOT LINK EXECUTABLE ".../libproot.so": library "libtalloc.so" not found: needed by main executable`
   - 不设 `PROOT_LOADER` → `proot error: execve("/bin/sh"): No such file or directory`
7. 测试完成后已 `rm -rf /data/local/tmp/alpine-e2e`，未在设备上留下文件。

### 11.3 App 域实测（等价测试 APK，targetSdk 28）

为验证“装进 APK 后从 `nativeLibraryDir` 执行”这一关键假设，在工程外构建了一个**不含任何 Java 代码**的最小测试 APK（包名 `com.test.prootperm`，minSdk 21 / targetSdk 28，`android:debuggable="true"`、`android:extractNativeLibs="true"`、`hasCode=false`），把 8 个 jniLibs 文件放进 `lib/<abi>/` 后安装到同一台 x86_64 模拟器：

1. `run-as com.test.prootperm ls -l .../lib/x86_64` →
   ```text
   -rwxr-xr-x 1 system system  14368 libandroid-shmem.so
   -rwxr-xr-x 1 system system  18368 libproot-loader.so
   -rwxr-xr-x 1 system system 277144 libproot.so
   -rwxr-xr-x 1 system system  32536 libtalloc.so
   ```
   即安装器解压出的 native lib **确实是 0755**，`libproot-loader.so` 可被 `execve`。
2. 以 App UID 从 `nativeLibraryDir` 执行 `./libproot.so --version` → 正常打印 `5.1.107.102` banner 与 `seccomp_filter = yes`，说明 `LD_LIBRARY_PATH` 生效、`libtalloc`/`libandroid-shmem` 均从 `nativeLibraryDir` 加载。
3. 以 App UID 用 toybox `tar` 把 rootfs 解压到 `/data/user/0/com.test.prootperm/files/alpine/x86_64`（成功），再按 §7.2 命令启动 →
   ```text
   3.20.10
   x86_64
   uid=0(root) gid=0(root) ...
   apk-tools 2.14.4, compiled for x86_64.
   APP_DOMAIN_OK
   ```
4. 测试后已卸载测试 APK、删除 `/data/local/tmp/rootfs.tar.gz` 与 `/data/local/tmp/proot-test.sh`，工程内未留下测试文件。

结论：**本项目按 §10 集成后，proot 从 `nativeLibraryDir` 启动的链路可行**；剩余工作只是 App 侧写 ProcessBuilder / PTY / 解压逻辑。

### 11.4 guest 内换国内 Alpine 镜像（建议）

```sh
cat > /etc/apk/repositories <<'EOF'
https://mirrors.tuna.tsinghua.edu.cn/alpine/v3.20/main
https://mirrors.tuna.tsinghua.edu.cn/alpine/v3.20/community
EOF
printf 'nameserver 223.5.5.5\nnameserver 119.29.29.29\n' > /etc/resolv.conf
apk update
```

可用镜像：TUNA、`https://mirrors.aliyun.com/alpine/`、`https://mirrors.huaweicloud.com/alpine/`。

---

## 12. 风险、限制与未完成项

### 12.1 未完成 / 未实测

- **arm64-v8a 未实机运行**：本机只有 x86_64 模拟器；arm64 只做了 ELF 架构、依赖、rootfs 内容静态校验。建议在真机上用 §7.2 命令跑一次 `cat /etc/alpine-release`。
- **本项目 App 内尚未集成**：本次按任务要求未写 Java/布局代码。但已用一个等价的 targetSdk 28 测试 APK（§11.3）验证了 App UID + `nativeLibraryDir` + `extractNativeLibs=true` 的完整链路（含执行 loader、启动 Alpine）。集成时仍建议加一条自检：
  ```java
  File f = new File(context.getApplicationInfo().nativeLibraryDir, "libproot.so");
  Log.d("proot", "exists=" + f.exists() + " canExecute=" + f.canExecute() + " len=" + f.length());
  ```

### 12.2 风险点

| # | 风险 | 说明 / 缓解 |
|---|---|---|
| 1 | proot 需要 **Android 7.0+（API 24）** | 二进制 `.note.android.ident=24`；minSdk 21 的 5.x/6.x 设备可能启动失败。用 `SDK_INT >= 24` 做开关，或提高 minSdk。 |
| 2 | `libtalloc.so`/`libproot.so` 做过 2 字节修补 | 已在 §5 完整记录；若团队要求“上游原样”，可按 §5.3 回退，但需解决 `libtalloc.so.2` 的打包/解压问题。 |
| 3 | Alpine 3.20 已进入 EOL | 3.20 于 2024-05 发布，2 年支持期在 2026 年上半年结束；3.20.10 是收尾补丁。功能可用、镜像仍可装包，但不再有安全更新。后续可把 rootfs 换成 3.22/3.24（proot 不用变）。 |
| 4 | Android 7/8 上 toybox `tar` 不一定存在 | 实测 Android 17 可用；若目标机型没有 `/system/bin/tar`，需在 App 内用保留 symlink/mode 的解压实现。 |
| 5 | `libproot-loader.so` 必须可执行 | 依赖 `extractNativeLibs=true`；实测安装器解压为 0755（§11.3）。若构建配置把它改成 false/不压缩，则无法执行。 |
| 6 | 部分 OEM / SELinux 策略可能限制 ptrace 或 seccomp | 先尝试 `PROOT_NO_SECCOMP=1`；`/data` 为 f2fs 的机型可试 `PROOT_F2FS_WORKAROUND=1`。 |
| 7 | 32 位 guest 不支持 | 未提供 `loader32`；Alpine rootfs 也是 64 位。只支持 x86_64 / arm64-v8a。 |
| 8 | `-0` 的附加组泄漏 | guest 内 `id` 会显示宿主 App 的附加组；功能无影响，若介意需额外处理。 |
| 9 | 许可（License） | proot 为 GPLv2+（Termux fork），libtalloc 为 LGPL，Alpine rootfs 内含 GPL 等组件。把二进制随 APK 分发时需履行相应的源码/许可声明义务。 |
| 10 | 设备已装 Termux 时的库路径 | `RUNPATH` 指向 Termux；`LD_LIBRARY_PATH` 优先，仍用 APK 内库。不要 unset `LD_LIBRARY_PATH`。 |
| 11 | APK 体积 / 首次解压耗时 | 两套 rootfs 约 7.4 MB；解压约 11 MB，首次启动建议放后台线程并显示进度。 |

---

## 13. 复现与校验命令

### 13.1 下载（PowerShell）

```powershell
$ProgressPreference='SilentlyContinue'
Invoke-WebRequest -UseBasicParsing -TimeoutSec 300 `
  -Uri 'https://mirrors.tuna.tsinghua.edu.cn/alpine/v3.20/releases/x86_64/alpine-minirootfs-3.20.10-x86_64.tar.gz' `
  -OutFile 'rootfs-x86_64.tar.gz'
```

### 13.2 SHA256

```powershell
Get-FileHash app\src\main\assets\alpine\x86_64\rootfs.tar.gz -Algorithm SHA256
Get-FileHash app\src\main\jniLibs\x86_64\libproot.so -Algorithm SHA256
# 期望值与 §1 表格一致
```

### 13.3 ELF 魔数与 e_machine

```powershell
$p = 'app\src\main\jniLibs\x86_64\libproot.so'
$b = [IO.File]::ReadAllBytes((Resolve-Path $p))
'Magic : {0:X2} {1:X2} {2:X2} {3:X2}' -f $b[0],$b[1],$b[2],$b[3]   # 7F 45 4C 46
'e_machine = 0x{0:X4}' -f [BitConverter]::ToUInt16($b, 18)           # 0x003E / 0x00B7
```

### 13.4 rootfs 内容

```powershell
tar -tzf app\src\main\assets\alpine\x86_64\rootfs.tar.gz | Select-String '^\./bin/sh$|^\./etc/alpine-release$|^\./sbin/apk$'
tar -xzOf app\src\main\assets\alpine\x86_64\rootfs.tar.gz ./etc/alpine-release
```

### 13.5 设备端快速自检（不改 App）

```sh
adb push app/src/main/jniLibs/x86_64 /data/local/tmp/proot/lib
adb push app/src/main/assets/alpine/x86_64/rootfs.tar.gz /data/local/tmp/proot/
adb shell 'cd /data/local/tmp/proot && chmod 755 lib/* && mkdir -p rootfs tmp && tar -xzf rootfs.tar.gz -C rootfs'
adb shell 'cd /data/local/tmp/proot && LD_LIBRARY_PATH=$PWD/lib PROOT_LOADER=$PWD/lib/libproot-loader.so PROOT_TMP_DIR=$PWD/tmp ./lib/libproot.so --kill-on-exit --link2symlink -0 -r $PWD/rootfs -b /dev -b /proc -b /sys -b /dev/pts -w /root /usr/bin/env -i HOME=/root PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin TERM=xterm-256color /bin/sh -c "cat /etc/alpine-release; uname -m"'
```

---

## 14. 附：为什么不用 proot-static / 其它方案

- TUNA termux-main 仓库中 **没有 `proot-static` 包**（索引里只有 `proot` 与 `proot-distro`；proot 的 `Depends: libandroid-shmem, libtalloc`），因此采用动态链接版 + 随包 2 个依赖库的方案。若后续找到可信的 Android 静态 proot，可替换 `libproot.so` 并去掉 `LD_LIBRARY_PATH`/两个依赖库（loader 仍需保留）。
- github.com 在本环境超时，未使用 GitHub Releases / termux/proot 源码构建；全部来自 TUNA 镜像的 APT 仓库，来源可追溯。
- `proot-distro` 未采用：它是 shell 脚本 + Python 依赖，体积大且不需要（我们只需要 proot 二进制）。

---

*文档结束。所有路径均相对 `D:\kaifazhegongju\DR_File_Managet`。*

---

## 12. 追加改动（2026-11-08，项目维护补充）

为解决部分设备/兼容层（如鸿蒙卓易通）忽略 `LD_LIBRARY_PATH`、导致 proot 启动时报
`CANNOT LINK EXECUTABLE ... library "libtalloc.so" not found` 的问题，对 proot 二进制额外做了一处修改：

- 把 `libproot.so` 的 `DT_RUNPATH` 从 `/data/data/com.termux/files/usr/lib` 原地改为**相对路径**：
  `Linux/L` + 28 个 `/`（共 35 字节，与原子符串等长，不改变文件结构）。
- 运行时以 App 的 `filesDir` 为工作目录执行 proot，并将 `libtalloc.so`、`libandroid-shmem.so`
  复制到 `filesDir/Linux/L/`，依赖库即可通过相对 RUNPATH 解析，不再依赖 `LD_LIBRARY_PATH`。
- 两个 ABI 的 `libproot.so` 均已做同样处理（x86_64 与 arm64-v8a 各 3 处字符串命中）。

同时按项目约定调整了 Alpine 目录布局：

- rootfs：`/data/data/<包名>/Linux/root/`
- 用户 home：`/data/data/<包名>/Linux/home/`（通过 `-b <home>:/home -w /home` 挂载进 guest，应用重装后保留）
- PS1：`DFM \[\e[1;36m\]\t \[\e[1;32m\]\True \[\e[1;34m\]\w \[\e[1;31m\]\$\ \[\e[0m\]` 写入 `/etc/profile.d/dfm_prompt.sh`，
  终端界面也按同样格式（时间/退出码/目录/$，带颜色）模拟显示。
- 不再绑定 `/dev/pts`（部分兼容层不允许，会产生 `can't sanitize binding` 警告）。
