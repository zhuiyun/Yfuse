# Windows x64 构建审阅与验收

本方案适用于独立的 `windowsApp`。2026-12-26 已在单独分支完成原生烟测，完整桌面工程及本目录的手动流水线尚未在 Windows 上运行。没有签名或可安装版本。

## 已核实的 Windows 原生结果

[烟测提交 9d483f94](https://github.com/zhuiyun/Yfuse/commit/9d483f94f8849d51b8bf5221ccba5352766687a8) 只有五个新增文件。它与本候选共用三份内容相同的 C++ 文件和相同的 YCore 基线。烟测使用独立的一次性工作流和脚本，两者均不进入本候选。

[GitHub Actions 作业 native](https://github.com/zhuiyun/Yfuse/actions/runs/51945170146/job/160604379805) 成功。系统为 Windows Server 2022 x64，镜像 20261213.394.1，MSVC 工具集 14.44.35207，Windows SDK 10.0.26100.0，Python 3.12.10。

| 检查 | 实际结果 |
| --- | --- |
| 当前用户 DPAPI | 合成数据加密、解密和原文比对成功，未接触用户账号或应用凭据 |
| YCore 原生编译 | AMD64 PE32+ DLL 检查通过，164,352 字节，SHA-256 为 `7f20361bed114962cf319ad42c21900c7f3f25dac939b88c1504435549cd77a3` |
| 会话 | 以新 DLL 链接并运行 ycore_test，含 20 个测试函数，进程成功退出 |
| 播放桥 | 5 个导出接口、无效窗口拒绝、关闭后状态和 Media Foundation 工厂实例化通过，未解码或呈现视频 |

本次没有上传构建产物。以上散列只标识当次临时 DLL。未验证 Kotlin/JNA、凭据文件跨登录读取、可见窗口、音视频或安装器，不得把原生成功当作整体验收。

## 现状与启用条件

- 本候选基于 `258242c7462410c623e000e7001ae1d37d02c801`。基线的 146 份工作流保持原样。未来建立 PR 会匹配 [Android quality gates](../../.github/workflows/quality-gates-v2.yml) 和 [CodeQL](../../.github/workflows/codeql.yml)。向 master 合入变更还可能触发 [Android 发布链](../../.github/workflows/publish-android.yml)，合入前需另行审查和批准。
- 本机为 macOS arm64，现有 JDK 17 和 macOS 运行库可用于共享层检查。没有发现可用的 Windows x64 客体、MSVC 或 Windows SDK。[JDK 17 打包要求](https://docs.oracle.com/en/java/javase/17/jpackage/packaging-overview.html)要求在目标平台构建，EXE/MSI 还需要 WiX。
- 使用 [GitHub 托管 x64 主机](https://docs.github.com/en/actions/reference/runners/github-hosted-runners) 的 `windows-2022` 标签。镜像内容会变动。运行时要核对日志中的镜像、工具集、SDK、Python、Java 和 WiX 版本。媒体工厂可用仍需独立确认编解码、图形桌面和音频输出。缺少组件时记录失败，不安装功能，不降低系统防护。
- [工作流](../../.github/workflows/windows-x64.yml)仅接受 [workflow_dispatch](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#workflow_dispatch)。GitHub 要求工作流文件先存在于默认分支。仅有本地文件或仅推送功能分支都不能直接启用此入口。后续接入必须另获仓库操作授权，审查默认分支与所选提交的差异，以及其他现有 master 工作流可能受到的影响。
- 无 push、PR、定时或下游发布触发器。仅申请 contents 读取权限，以明确的提交 SHA 稀疏检出。不持久化令牌，不改 Git 全局 safe.directory，不使用生产环境、签名凭据、外部缓存或上传步骤。构建只执行 `-p windowsApp`。不调用 Android、macOS 或上传流程。
- 各阶段在一次性 runner 上独立执行。日志及摘要记录提交、检查结果、大小和 SHA-256。没有上传二进制或测试快照，runner 回收后无法通过该任务下载程序。若后续需要转交安装器，须另行批准留存和传输方式。

## 三个手动阶段

| stage | 自动执行 | 通过所能证明的范围 |
| --- | --- | --- |
| native（默认） | 通过 vswhere 找到 VS 2022，用 VsDevCmd 选择 x64。先独立编译并运行 dpapi_probe，再用 cl 编译 WindowsMedia.cpp、ycore.cpp、ycore_build.cpp。验证 AMD64 DLL、链接五个接口，运行 windows_probe 和仓库 ycore_test | 操作系统当前用户 DPAPI 合成数据往返、DLL 装载、Media Foundation 工厂实例化、非法窗口拒绝和 YCore 会话测试。无需 Gradle。不证明 JNA 登录或视频解码 |
| test | 先独立验证系统 DPAPI，使用预装 JDK 17，`-PwindowsYCore=true jvmTest`，复用 Gradle 实际生成的 DLL 和导入库运行原生检查 | JNA 装载、凭据文件读回和移除、离屏 Compose、模拟播放和本地回环服务。必须有全部测试报告及 Windows 专属标志 |
| installers | 先做版本与预装 WiX 检查，再运行 test 的全部门槛，最后调用 `packageExe packageMsi` | 验证无签名构建路径、包元数据和应用镜像。没有启动安装器、进行升级或验证真实播放 |

`native` 不会调用 Gradle。运行时需取得固定版本的 checkout 动作和指定提交。在具备现成工具的 Windows 隔离测试机上可从仓库根目录运行 `windowsApp\ci\msvc.bat` 的默认原生阶段，输出写入新临时目录。完整 CI 阶段要求新鲜的托管工作区，检测到已有 windowsApp/build 时退出。

`allow_dependency_downloads` 默认关闭。此时只查找已存在的 9.9.4 发行版并传入 `--offline`，找不到就失败，绝不回退到 Wrapper。托管机冷缓存很可能在这里停止。获准开启后才能由 Wrapper 获取固定发行版及 Gradle 依赖。脚本核对仓库 Wrapper JAR、发行版 URL 和 SHA-256，禁用 JDK 自动供应与 Compose 的自动 WiX 下载。预装的 WiX 目录通过 WIX_PATH 传递。不要单靠 --offline 防止 Wrapper 启动前联网。相关实现见 [Gradle Wrapper](https://docs.gradle.org/current/userguide/gradle_wrapper.html) 和本仓库使用的 Compose 1.13.0 插件 wixToolset.kt。

## 软件与潜在下载清单

原生烟测只取得固定的 checkout 动作和仓库输入，使用 runner 预装工具。其余项为后续阶段的需求，未在本机安装软件。下表依据 [Windows Server 2022 官方镜像清单](https://github.com/actions/runner-images/blob/main/images/windows/Windows2022-Readme.md) 的 20261213.394.1 快照及仓库声明，具体版本以运行日志为准。

| 名称与版本 | 官方来源 | 用途与影响 |
| --- | --- | --- |
| GitHub Actions checkout v7.0.1，固定 3d3c42e5aac5ba805825da76410c181273ba90b1 | [actions/checkout](https://github.com/actions/checkout/tree/3d3c42e5aac5ba805825da76410c181273ba90b1) | 将来远程任务需要取得动作和工程输入，只写临时工作区 |
| VS Enterprise 2022 17.14.37930.15，VC.Tools.x86.x64 组件 17.14.36510.44，vswhere 3.1.7 | [Microsoft VS](https://visualstudio.microsoft.com/vs/older-downloads/)、[vswhere](https://github.com/microsoft/vswhere) | 计划只用预装 MSVC 和链接器，环境变量只在当前进程生效 |
| Windows SDK 10.0.26100.0 等镜像已有版本 | [Windows SDK](https://developer.microsoft.com/windows/downloads/windows-sdk/) | Media Foundation、Crypt32、MSI、Version 等头文件与导入库。运行时能力独立验证 |
| Python 3.12.10 x64，JDK 17.0.21 x64 | [Python](https://www.python.org/downloads/release/python-31210/)、[Adoptium](https://adoptium.net/temurin/releases/?version=17) | 用镜像 Python 标准库和 JAVA_HOME_17_X64 做绑定、测试、javap、jlink、jpackage。没有 pip 安装 |
| WiX Toolset 3.14.1.8722 | [WiX 3 官方发行页](https://github.com/wixtoolset/wix3/releases/tag/wix3141rtm) | 仅打包时用预装 candle 和 light。缺失即停止，不自动获取旧版 WiX |
| Gradle 9.9.4 | [Gradle 官方发行版](https://services.gradle.org/distributions/) | 镜像列出的 Gradle 为 9.9。没有精确缓存时，需批准在临时 runner 获取项目固定的 9.9.4 |
| Kotlin Multiplatform、Compose 编译插件及序列化插件 2.5.0，Compose Desktop 1.13.0，Material3 1.9.0，Skiko 0.156.1 | [插件门户](https://plugins.gradle.org/)、[Maven Central](https://repo.maven.apache.org/maven2/)、[Google Maven](https://maven.google.com/) | 编译 JVM、共享 UI 和 Windows 图形运行时。可能新增 Gradle 缓存和原生资源 |
| JNA 与 jna-platform 5.9.0，Ktor 3.6.3，coroutines 1.11.0，serialization-json 1.13.0 | [JNA](https://github.com/java-native-access/jna/tree/5.9.0)、[Ktor](https://ktor.io/)、[Kotlin](https://kotlinlang.org/)、[Maven Central](https://repo.maven.apache.org/maven2/) | Windows 桥、用户级 DPAPI、网络和序列化，按项目声明解析至 runner 缓存 |
| kotlin-test-junit5 2.5.0、JUnit Platform Launcher 1.12.2、ktor-client-mock 3.6.3、coroutines-test 1.11.0 | [JUnit](https://junit.org/)、[Maven Central](https://repo.maven.apache.org/maven2/) | 自动化测试，测试库不作为运行时依赖 |

上述版本来自镜像、项目声明及已缓存的元数据。尚未在 Windows 解析完整传递依赖树，不能将此表当作锁文件。离线探测曾缺少 Desktop 1.13.0、Lifecycle common/runtime/runtime-compose 2.9.4、SLF4J 2.0.20 和 JSpecify 1.0.0 的可解析记录。没有下载批准时保留默认设置。若需要额外工具、其他来源或变更版本，先列明并确认，再获取。任何本机安装和权限调整都不在本方案内。

## 打包准入与证据

1. 按根目录 AGENTS.md 对照用户确认版本、audit/releases 和 artifacts/releases，读取上一交付 APK 实际元数据并核对签名。输入 previous_delivery 使用已核实的 `版本名/内部号`。脚本只校验输入的一致性，无法替代人工核验来源。不要从文件名、提交信息或当前版本倒推。
2. 合并候选保留基线的版本文件和更新说明。它们只代表源码配置，不能用于推断上一交付 APK。正式打包前核定并更新版本及历史说明，三段各一位、版本名和内部号均递增。未更新、缺少上一版历史、缺少 Windows 说明或输入冲突都会退出。
3. 检查 JUnit XML 完整性。脚本要求 WindowsRuntimeTest 成功写出 YFUSE_CI_WINDOWS_JNA_DPAPI_OK，且现有 WindowsPlatformTest 确实出现在报告中。不得用跳过、模拟加密、非 Windows 返回或替换播放器的结果代替。[DPAPI](https://learn.microsoft.com/en-us/windows/win32/api/dpapi/nf-dpapi-cryptprotectdata)在 runner 的当前账户下测试，不能证明真实用户跨登录持久化。
4. 检查 build/compose/binaries/main 下 app/Yfuse、exe、msi。启动器、JVM、YCore 和安装 EXE 须为 AMD64。比较应用 JAR 的原生字节、内嵌散列及测试 DLL 的 SHA-256，检查入口、图标、字体和编译版本常量。用 EXE 版本资源和 [MSI 只读查询](https://learn.microsoft.com/en-us/windows/win32/api/msiquery/nf-msiquery-msiopendatabasew)检查名称、版本、UpgradeCode 与 x64 模板。记录两个文件的大小与 SHA-256。
5. 这些检查不提取或运行安装器内所有文件。同一构建产生的散列只能检查一致性，未提供独立可信的原生库锁定或 Authenticode 签名。Android 包的签名、DEX、内核范围和对齐仍留在原有 Android 验收流程。

## 真实 Windows 交互验收清单

以下均为待执行项。使用独立 Windows 11 x64 测试机或隔离虚拟机，普通测试用户、空白应用目录、合成账号及授权片源。不得覆盖原有应用或使用真实用户资料。需要安装、传输文件或创建环境前另行确认。边界环境缺少组件或系统阻止运行时，记录原因并停止该项，不调整 Defender、SmartScreen、执行策略、注册表或证书信任。

| 场景 | 操作与通过条件 | 证据 |
| --- | --- | --- |
| 启动与布局 | 先在隔离目录以 YFUSE_WINDOWS_SMOKE=1 巡检页面，再在无该变量的测试账户中检查中文路径、100% / 150% / 200% 缩放、跨屏、最小化、窗口缩放、键盘焦点、中文输入和滚动。无截断或错位 | OS 版本、分辨率、缩放比例和脱敏截图。页面标志不计作实际播放 |
| 凭据与恢复 | 登录测试服务，退出、重新登录 Windows 后重启应用，验证同一测试账户可读。检查 state.json 和备份无明文令牌。只对测试资料副本模拟不可读，确认拒绝静默覆盖。移除测试账号后凭据不可再读 | 仅记录通过或失败。禁止收集令牌、密文、授权地址和完整配置 |
| 业务交互 | 使用专用 Emby/Jellyfin 测试源验证分页、搜索、海报、剧集、收藏、待看、历史、日历和离线提示。Ducklog 仅在有批准的测试账号时验证 | 标明模拟或真实后端，记录状态变化和失败复现步骤 |
| YCore 播放 | 用带时间码和声音的授权直链及服务器片源，确认肉眼可见运动画面和声音，核对暂停、前后 10 秒、续播、缩放、关闭重开、HLS 回退及断流。首帧前失败不得产生进度，缺 DLL 时不切换其他内核 | 记录系统编解码能力、首帧时间、音画、进度偏差和服务端事件。还须确认可见画面和声音，不能仅凭加载 DLL 或回调判定通过 |
| 安装生命周期 | 每种格式在独立干净快照单独检查。先核验来源、签名策略与哈希，再按授权验证普通用户安装、入口、运行、测试版本升级保留合成资料、卸载及残留。只操作专用测试实例 | 每种格式单独记录签名状态、文件哈希、安装版本、退出码、升级及卸载结果 |

验收记录必须包含提交 SHA、构建任务、系统和工具版本、测试项、预期、实际、通过或失败或未测、阻项、证据位置。无真实环境的项目一律标为未测，不能因 CI 绿色而转为通过。
