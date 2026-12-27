# Yfuse Windows x64 开发预览

本目录是独立的 Windows x64 Gradle 工程，基于 `258242c74`。仅在 `windowsApp` 和专用手动工作流中增加文件，原 Android、macOS、根构建和版本文件保持不变。[Windows Server 2022 的原生烟测](https://github.com/zhuiyun/Yfuse/actions/runs/51945170146) 已通过。完整桌面应用、真实播放和安装包仍待 Windows 验证。详见[验收范围](ci/README.md)。

## 共享范围

- 直接选择 Android commonMain 的 90 个 Kotlin 文件，涵盖主题、组件、服务器模型、观看入口、个人片单、播放标记等。另有 7 个带 @ 的源文件需要绑定。prepare_shared.py 也从混合文件中提取声明，当前共生成 20 份 Kotlin 文件。生成结果仅写入本工程 build 目录。
- 直接读取 watchTogetherProtocol 公共源码及 Android 字体。窗口图标从仓库水火既济母版导出。协议参与编译不代表一起看功能已接通。
- 窗口、媒体库、Emby/Jellyfin、Ducklog、日历和历史等适配自原工作树 macosApp 开发中源码的独立快照。Windows 工程不依赖那个目录。后续桌面逻辑变更需要同步，待两端稳定后适合抽取公共桌面层。
- Windows 状态与备份置于 %LOCALAPPDATA%\Yfuse\WindowsPreview，令牌通过 JNA 调用当前用户 DPAPI。冒烟运行使用临时状态和内存凭据。Windows 平台测试仅在临时目录处理合成令牌。
- 只接 YCore。native/WindowsMedia.cpp 注册系统后端，使用 Media Foundation、Swing 视频窗口和独立 COM 线程。构建参数 -PwindowsYCore=true 启用 x64 DLL 编译，未启用时允许浏览。DLL 和散列随资源生成，加载前核对完整性。该校验不能替代独立可信签名或发布锁定的哈希。
- 未接入 Windows 自动更新、家庭账号切换、设备接力、跨端恢复、音轨和字幕选择。系统解码覆盖、服务器转码、断流恢复和首帧事件仍需实机验证。

## 在已有工具的 Windows x64 主机离线验收

只使用已准备好的环境。缺项时先记录名称、版本、官方来源、用途及安装影响，取得批准后再下载或安装。验证脚本不调用安装程序，也不启动 Gradle Wrapper 下载。

1. 在现有 x64 Native Tools 命令提示符运行 windowsApp\verify-windows.cmd。需要可用的 MSVC C++17、Windows SDK 的 Media Foundation 开发文件、JAVA_HOME 指向完整 JDK 17、Python 3 和本地缓存的 Gradle 9.9.4 及依赖。PYTHON 可设为解释器完整路径。Gradle 使用 Kotlin 2.5.0、Compose 1.13.0、Ktor 3.6.3、JNA 5.9.0。若依赖不全会离线失败。
2. 脚本运行 jvmTest 和隔离的窗口巡检。检查 build/reports/tests/jvmTest、DPAPI 往返、窗口导航及 YFUSE_WINDOWS_UI_SMOKE_OK。该标志仅说明页面巡检完成。检查设置中 YCore 状态及生成的 build/windowsNative/ycore.dll 与 ycore.sha256。
3. 在隔离测试用户中用本机 Gradle 运行 gradle -p windowsApp --offline -Porg.gradle.java.installations.auto-download=false -PwindowsYCore=true run。仅使用测试账号和授权测试片源。检查中文目录、100% 至 200% 缩放、鼠标和键盘、登录后重启、删除测试服务器、凭据不可读时停止写入。
4. 检查直链、服务器直放、HLS 回退、首帧与音画、暂停、前后 10 秒跳转、续播、关闭、网络失败与进度回传。缺少 DLL 时确认仍能管理媒体库且不写入虚假进度。不可把模拟 PlayerPort 测试等同于视频解码成功。
5. 正式打包前先按项目 AGENTS.md 核验交付版本和更新说明。EXE/MSI 仅配置了目标，依赖、图标、签名、安装、卸载和升级保留资料均未验证。未启用原生参数的构建不可用于交付。

## 本机验证范围

在 macOS arm64 上，Gradle 9.9.4 离线完成 prepareSharedUi、generateWinBuildConfig 和 jvmProcessResources。标准 jvmTest 在解析 Compose Desktop、Lifecycle、SLF4J 和 JSpecify 的本地缓存时失败。另用现有 Android Studio Kotlin 编译器、JBR、缓存的 JNA、测试库和已安装 Yfuse 的第三方依赖与 Skiko 编译全部 Kotlin 源码，排除已有应用本身的 JAR。JUnit 4 报告 35 项成功，其中 WindowsPlatformTest 的 DPAPI 往返在非 Windows 直接返回，WindowsRuntimeTest 仅验证没有 DLL 时的路径。CI 规则测试 16 项通过，通用 YCore 会话测试在宿主机上 20 项通过。Windows CI 独立验证了原生部分，应用的 JNA、GUI、音视频及安装仍未验收。
