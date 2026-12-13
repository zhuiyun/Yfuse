# Android 性能验证与 Profile 采集

默认运行 5 个无需登录的场景。使用已登录测试片库的独立包时，可以通过 `--include-server` 一次运行全部 12 个场景。场景已接入脚本，真机表现以对应构建的 `summary.json` 为准。

**2026-09-08 验证状态：S10 上真实冷启动的 5 次测量已通过；首页首次真机测试失败，滚动手势已调整，尚待复测。S10 现已断开，本轮还没有完整通过的启动与首页组合结果。**

## 构建与测量范围

| 变体/测试 | 用途 | 边界 |
| --- | --- | --- |
| `composeApp:benchmark` | 继承 release 的 R8/资源压缩，供实际耗时测量 | debug 签名；非 debuggable；包名固定增加 `.benchmark` |
| `composeApp:profile` | 保留源类名，供生成可被 release R8 消费的规则 | 非 debuggable；不混淆；同样是隔离包名；不能拿它代替 R8 性能结果 |
| `macrobenchmark:benchmark/profile` | 执行仪器测试 | 两变体均使用 debug 签名；测试包允许 debuggable，且 instrumentation 运行在测试包自身 |
| `StartupBenchmark` | 真正的 `MainActivity`，5 次冷启动，`CompilationMode.None()` | TTID/初始导航可用；不声称远程推荐已加载 |
| `HomeJourneyBenchmark` | 生产 `HomeContentBody`，5 次滚动，3 次预热编译 | 8 个固定本地图、96 个条目、8 个片架；测量本地数据与预热缓存下的生产渲染，不代表联网速度 |

`HomeScreen` 仍负责真实 Store、路由可见性、刷新及导航。其状态渲染拆为 `HomeContentBody`，正常页面和测试使用同一段 LazyColumn、海报、轮播及片架代码。测试 activity、8 张可重复的 RGB PNG 和本地 URL 映射只存在于 performance 专用源目录；release/debug 不包含这个入口。测试使用生产 ImageLoader 派生实例，保留缓存预算和组件。

首页测试必须等到生产 UI 至少绘制两帧、本地图片至少成功解码一次才出现 ready 标记；随后找到生产 `home-feed` LazyColumn，并验证滚动真正到达第三个有数据的片架。图片映射缺失、空列表、错误页面或滚动未发生会让测试失败。

## UI 和动画验收

| 测量范围 | 测试场景 | 核查重点 |
| --- | --- | --- |
| 默认运行的 5 项 | 冷启动、首页滚动、搜索与标签切换、密集弹幕、长按浮起菜单 | 首次显示时间、连续滚动、标签切换、菜单展开与收回 |
| 片库增加 2 项 | 双指缩放密度、快速滑动 | 骨架和海报对齐，已保存密度随窗口宽度适配 |
| 详情增加 2 项 | 下拉返回、片源比较后返回海报 | 进入和返回同一张海报，手势中断后内容保持可见 |
| 播放增加 3 项 | 进出播放页、反向拖动、进度条进入胶片预览 | 控件显隐、拖动反馈、预览指针跟随 |

完整测试需在隔离的 `.benchmark` 包中登录测试账号，提供有足够影片、多个可比较片源及可播放内容的媒体库。测试会改变隔离包内的浏览和播放状态。使用独立测试账号，避免影响常用账号的进度。缺少前置条件而跳过的场景不会通过完整性校验。只测单个动作可传 `--benchmark 'PlayerJourneyBenchmark#scrubIntoFilmstrip'`，可重复指定，不能同时传 `--include-server`。

```sh
python3 scripts/android_performance.py --serial "$ANDROID_SERIAL" --include-server --output artifacts/android-performance/full
```

每个场景要求 5 轮有效样本。脚本记录中位数、P95 和 P99。帧耗时使用 `frameDurationCpuMs`。设备提供 `frameOverrunMs` 时，同时统计超时量 P95、P99、帧数及超时帧占比。只有大于零的样本计为超时，快速完成的负值仍参与分位数计算。单次测试按全部帧加权，不假定设备始终运行在 60 Hz。

`--max-missed-frame-percent` 可选范围为 0 到 100。开启后，任一选定帧场景缺少超时数据或超出限值都会失败，已汇总的有效耗时仍保留供排查。单独测冷启动时不适用。手动工作流提供同名输入 `max_missed_frame_percent` 和 `include_server`。比较时两次运行必须选择相同场景并使用同一套测试代码。

视觉复核另行观察亮色、暗色、长标题、缺图、字体放大、横屏分栏和减弱动态效果。检查中途返回取消、同片多入口、没有预览图的进度条以及快速连续开关菜单。帧耗时本身无法验证触点、画面和文字是否对齐。

## 液态玻璃视觉样本

在独立测试环境使用 benchmark 或 profile 变体，向 `com.yfuse.performance.HomeFixtureActivity` 发送显式 Intent，并设置字符串 extra `glassSample`。省略该 extra 时运行原有首页滚动基准。

| extra 值 | 固定输入 |
| --- | --- |
| `bright` | 近白海报，平均灰度约 234/255 |
| `dark` | 近黑海报，平均灰度约 21/255 |
| `high-detail` | 对比强烈的细密格纹和斜线 |
| `no-image` | 海报和背景路径均为空，使用生产页面缺图状态 |
| `long-title` | 中英混排长标题，配固定片架海报 |

等待无障碍标记 `glass-fixture-v1-<extra 值>-ready` 后滚动首页，观察底部浮动工具栏。左右箭头可切换样本，中间的服务器按钮打开生产「资源比较」弹窗。选择「随行库」，再点「播放此版本」，工具栏应显示「已确认随行库」。该步骤确认本地模拟选择，所有片架图片和片源数据均来自测试包。缺图样本经过两次帧回调即可就绪，其余样本还需收到本地图片解码成功信号。

## 本地运行

需要 Python 3、JDK 21（另安装项目使用的 JDK 17 工具链）、Android SDK 36/NDK 29/CMake 3.22.1、已经授权且解锁的 arm64 真机。脚本使用标准库，不额外安装 Python 包。

```powershell
python scripts/android_performance.py --serial RF8M223V4MD --sdk D:/AndroidSDK --mode benchmark --output artifacts/android-performance/first-run --gradle-arg=--offline --gradle-arg=-Porg.gradle.java.installations.paths=C:/Users/app-inkbird/.jdks/corretto-17.0.15
```

默认测 native-only 包；测完整版加 `--runtime-profile full`。输出目录必须不存在，避免旧样本混入。编译目标和测试 APK 后，脚本在 connected 测试前完成以下预检：

- 目标 APK 必须为指定的 `.benchmark` 隔离包，且不可 debuggable；benchmark 变体还必须存在生产代码的 R8 mapping。
- 测试 APK 包名必须为 `com.yfuse.macrobenchmark`，且只有一个 `androidx.test.runner.AndroidJUnitRunner`，其 `targetPackage` 必须是测试包自身。这是 self-instrumenting 宏基准，不把 instrumentation 装进生产 App。
- 两份 APK 均须通过 `apksigner verify --verbose --print-certs`。Windows 使用 SDK 的 `apksigner.bat` 对应官方 JAR，通过 `JAVA_HOME` 或 PATH 中的 Java 启动；Linux 直接执行 apksigner。缺少工具、未签名或身份不匹配都会阻止 connected 测试。

预检完成后才运行 `:macrobenchmark:connectedBenchmarkAndroidTest`。脚本不会安装到 `com.yfuse`，不会修改 Wi-Fi、强制 root 或删除原 App 数据。

connected 测试明确保留本次隔离目标包和测试包，避免 AGP 卸载后删除 `Android/media` 中的原始结果，再由脚本拉取到本次输出目录；脚本不卸载其它 App。

双 APK 身份及验签通过后即保留 `target.apk`、`test.apk` 和 `apk-identity.json`；身份文件包含目标/测试包名、runner、instrumentation 目标及两份 APK 的 SHA-256。`target-signature.txt`、`test-signature.txt` 保留验签日志；之后 connected 测试失败也不会删除已经验证的构建证据。成功汇总中同样记录 `test_apk_sha256` 和测试包身份。

其余证据按实际执行进度保留：`device.json`、构建与仪器日志、R8 mapping 哈希、旅程 hash、测量前后电池信息，以及拉取成功的原始 JSON/trace。benchmark 模式的 `summary.json` 要求本次选择的每个场景均存在，且各有 5 个非空有效测量轮次；空结果、重复结果、缺失测试和非有限数字都不能通过。只有启动测试通过不能作为完整宏基准基线。

```powershell
python scripts/android_performance.py --serial RF8M223V4MD --sdk D:/AndroidSDK --output artifacts/android-performance/second-run --baseline artifacts/android-performance/first-run/summary.json --gradle-arg=--offline
```

比较要求设备身份、运行时配置、变体、隔离包名、固定旅程 hash，以及测试的轮次、指标和 benchmark params 一致。设备身份包含序列号、型号、系统指纹/API，也包含显示尺寸、密度、字体缩放、刷新率上下限设置，以及 `animator_duration_scale`、`window_animation_scale`、`transition_animation_scale`。这些设置任一改变都会拒绝基线，即使仍是同一台手机。脚本读取并记录设置，不自动修改；字段缺失的旧基线也不能与新记录直接比较。

默认报告变化；需要门槛时明确添加 `--max-regression-percent 10` 等值。即使超出显式门槛也保留本次有效测量。冷启动比较中位数，滚动比较 CPU 帧耗时 p95；它们不是播放 FPS 或所有设备的掉帧比例。

## 生成并导出真实规则

```powershell
python scripts/android_performance.py --mode profile --serial YOUR_API33_PHONE --sdk D:/AndroidSDK --output artifacts/android-performance/profile-run --export-profiles --gradle-arg=--offline
```

脚本运行 `:macrobenchmark:connectedProfileAndroidTest`。`BaselineProfileGenerator.startup` 仅采集真实 MainActivity 启动，并输出 startup 规则；`homeJourney` 加入首页热路径，只进入 baseline 规则。成功后先验证存在有效的源名称规则和真实 MainActivity，再合并、去重并排除专用测试 activity，导出到本次 artifacts/profiles。指定 `--export-profiles` 才同时写入 `composeApp/src/androidMain/baseline-prof.txt` 和 `startup-prof.txt`（AGP 只在主清单所在目录读取 baseline-prof.txt），交由 AGP 在 release 构建时消费。之后应重新构建并测量，不能预先保证 Profile 带来多少提升。

**本轮使用的 SM-G973U 是 Android 9/API 28，未授权 root。该设备支持普通宏基准，但不能执行真实 BaselineProfileRule 采集。应用 Profile 尚未实际采集，仓库没有占位规则。** API 33+ 或已 root 的 API 28+ 设备才满足采集条件，脚本会提前拒绝不支持的设备。

2026-09-10 的扩展旅程运行中，启动测试通过，首页滚动遇到失效的 UI 对象，导航旅程等待不足；整轮未通过，未生成可用基线。已改为根据捕获的视口坐标滚动，并在各次导航前等待目标按钮，相关源码本地编译通过。用户随后要求停止手机测试，因此这些修正没有进行真机复测，不应据此声称性能提升或旅程通过。构建和仪器日志保留在 `audit/project-implementation-20260910/performance-expanded/`。Profile 生成器已加入导航旅程，但尚未采集规则。

## CI 与回归

`.github/workflows/android-performance.yml` 仅支持手动触发，要求管理员先配置 `self-hosted, Linux, X64, android-physical, yfuse-performance` 标签的可信 runner、上述工具链和真机。干净 checkout 会运行 `scripts/fetch-engines.sh`，根据固定 SHA-256 准备独立 YCore 和 SenPlayer 原始资产。

首次运行不填 baseline 输入，保存真实样本。后续填写同设备成功运行的 `baseline_run_id`、精确 `baseline_artifact` 名称和明确的 `max_regression_percent`，作业下载该基线，验证身份/样本并执行实际回退门槛；缺失结果、设备不匹配或超过门槛都会让作业失败。三个输入必须成组提供，没有编造默认阈值。这个物理 runner 尚未被此改动创建，作业也未被冒充为已经运行的必过 PR 检查。成功或失败均上传已产生的证据，不自动提交采集规则。

双 APK 验签失败拦截、测试身份检查、Windows/Linux 工具调用、样本完整性、基线比较及规则导出的脚本回归可直接验证：

```text
python -m unittest discover -s scripts -p test_android_performance.py
```

测量字段采用 [Android 的 Macrobenchmark 指标定义](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-metrics)；Profile 设备要求见 [BaselineProfileRule](https://developer.android.com/reference/androidx/benchmark/macro/junit4/BaselineProfileRule)，startup 与 baseline 的边界见 [两类 Profile 的区别](https://developer.android.com/topic/performance/baselineprofiles/difference-baseline-startup)。
