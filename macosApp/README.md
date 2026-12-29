# Yfuse for macOS

支持 macOS 13 及以上版本。Apple 芯片选 arm64，Intel 选 x86_64。每个 DMG 包含对应架构的运行时、界面库和 YCore 原生库。

## 使用

如果 macOS 请求钥匙串授权，选择拒绝后可以点「稍后连接」。应用会在这台 Mac 上记住选择。下次启动直接进入服务器页，点需要的服务器再读取该项授权。在本机模式下，可以直接在服务器页顶部开关「启动时连接当前服务器」。连接后也可以在服务器卡片的「更多管理」中调整。修改服务器名称、备注和图标不需要输入原密码。应用退出后，运行 `open /Applications/Yfuse.app --args --local` 可以仅本次从服务器页启动，保留原来的连接偏好。

1. 打开「服务器与来源」，点「添加服务器」，选择 Emby 或 Jellyfin，填写包括协议和可选反向代理前缀的服务器地址。推荐使用 HTTPS。仅在可信网络中明确同意后才可使用 HTTP。
2. 在媒体库搜索、浏览海报或加载下一页。点海报查看详情，剧集可按季选集。YCore 通过内置 FFmpeg 和苹果系统媒体框架播放视频，支持 MKV、TS、WebM 等格式和 HTTP 302 跳转。窗口标题栏可选择音轨、字幕与倍速。按空格暂停或继续，左右方向键快退或快进 10 秒。直接播放失败时会尝试服务器 HLS 转码，服务器需要有对应能力和权限。
3. 在「观看」中续播、重播和移除记录。只有出现画面和真实进度后才写入历史。媒体库按剧合并最近 12 条。移除本机记录也会移除对应的观影统计，云端历史保留。「打开链接」直接播放用户输入的 HTTP 或 HTTPS 地址，链接和播放进度不保存在片单或历史中。
4. 在「我的与设置」中搜索 Ducklog，获取设备配对码，打开 [官方授权页](https://ducklog.feifeiduck.cn/activate)，确认账号并输入短码。启用后同步历史、续播点、收藏和想看。客户端按外部编号匹配媒体。没有可用外部编号时，本地记录仍可使用。云端作品在本机播放前需要匹配到已登录服务器上的片源。
5. 可选择自动跳过片头片尾。优先使用媒体服务器章节，允许联网后才向 TheIntroDB 和 IntroDB 请求缺失标记。在线请求仅包含作品标识、季集号和时长。
6. 日历可读取服务器即将播出的剧集，也支持手工添加。更新检查从项目的公开 GitHub Releases 选择适合本机架构的新版 DMG，忽略预发布、Android 包和内部测试产物。用户确认下载及安装。
7. 要恢复手机端的服务器和个人片单，可在「我的与设置」中打开「Yfuse 账号」，登录后查看加密同步状态与设备会话。
8. 在「外观与交互」选择深色、浅色或跟随系统后，主窗口标题与页面同步切换。页面背景延伸到原生红黄绿按钮下方，标题栏仍可拖动窗口。

启动时只读取当前媒体服务器的授权。其他服务器显示「使用时验证」，点开服务器或相关媒体时再从钥匙串读取。读取被拒绝时可以点「重新读取」，也可选「稍后连接」先打开本机资料，原有授权保留。打开「账号与同步」时恢复 Yfuse 账号。如服务器授权确实缺失或被服务器拒绝，可从正常登录的设备同步后，在此处使用「恢复授权」。同步资料包含加密的授权令牌，不包含媒体服务器的明文密码。

授权令牌保存在登录钥匙串中。本地状态和恢复副本保存在 $HOME/Library/Application Support/Yfuse。首次迁移旧资料会先验证钥匙串写入成功。状态损坏时优先恢复备份并保留损坏文件。两份状态都不可读时暂停写入，避免覆盖原始资料。

## 共享界面开发

独立工程通过 Kotlin Multiplatform 的 JVM 目标使用 `composeApp/src/commonMain`。直接编译的文件列在 [shared-ui.txt](../windowsApp/shared-ui.txt)。带 `@` 的源文件需要桌面绑定。[prepare_shared.py](../windowsApp/prepare_shared.py) 处理这些绑定，并从其他文件提取仍与移动端服务写在一起的通用声明。输出只放在 macOS 的构建目录。上游声明变动导致匹配失败时，应检查对应实现后更新选择规则。

与 Windows 共用的桌面适配位于 `../windowsApp/src/desktopMain` 和 `../windowsApp/src/sharedMain`。macOS 使用 `src/sharedMain` 下自己的个人片单投影，生成绑定时指定 `com.yfuse.macos`。桌面窗口和原有媒体服务位于 `src/main`。个人中心读取桌面资料的投影，服务器登录令牌留在服务层。个人首页的进度估算包含旧记录，统计页只累计本机播放时实际推进的时长。旧资料缺少外观偏好和本机观看会话时使用默认值。家庭账号切换、设备接力和观影票根分享尚未接入。

在本地已有完整依赖缓存和兼容 JVM 时，可在根目录单独运行桌面测试。下面的方式使用当前 JVM 的 Java 17 API，关闭工具链自动下载。仅在仓库指定的 Gradle Wrapper 发行版已经缓存时使用，Wrapper 在启动 Gradle 之前就会检查发行版。

~~~sh
./gradlew -p macosApp --offline -Porg.gradle.java.installations.auto-download=false -PyfuseUseRunningJdk=true jvmTest
~~~

`ProfileInteractionTest` 使用离屏 Compose 场景检查鼠标操作和文本输入。冒烟模式为每次运行创建独立状态目录和内存凭据存储。运行本地隔离检查时必须保持 `YFUSE_SMOKE_KEYCHAIN` 未设置，避免触发独立的钥匙串验收步骤。

`PageMatrixTest` 为不同窗口预留不同的标题栏高度，检查页面文字没有占用按钮区域。挂载 DMG 后的启动测试另行检查 AppKit 窗口的透明标题栏、标题可见性和三种外观模式，成功时输出 `YFUSE_TITLEBAR_OK`。手工复查时还应确认全屏下没有额外留白，退出全屏后内容重新避开标题栏。

## 构建和验收

使用完整的 JDK 17、CMake 3.20 或更高版本、Python 3 和 Xcode 命令行工具。在仓库根目录执行以下命令。打包前按根目录 AGENTS.md 核对交付版本和更新说明。

~~~sh
./gradlew -p macosApp test
bash scripts/build-macos-dmg.sh
bash scripts/verify-macos-dmg.sh macosApp/build/compose/binaries/main/dmg/Yfuse-$(sed -n 's/^VERSION_NAME=//p' version.properties).dmg
~~~

推送到 master 后，[Build macOS DMG](../.github/workflows/build-macos.yml) 只构建 Apple 芯片版。手动标准构建仍为独立签名流程准备两种架构的产物。每种架构都运行原生测试、JVM 测试、挂载验包、版本与签名检查，再启动打包后的主界面。使用独立测试目录和本地生成的视频，检查本地文件和经 HTTP 302 跳转的媒体链接是否能显示首帧、推进进度和跳转播放。测试包用 ad hoc 签名，仅供内部验证。

手动运行时勾选 `arm64_macos_15` 可单独验证 macOS 15 的 Apple 芯片版。该任务与默认双架构构建分开排队。正式签名仍需在主分支使用完整的双架构构建。

发布前还需在最低支持系统和真实服务器上验证登录、跨服切换、转码权限、多音轨和字幕、Ducklog 两端同步、断网重试及安装升级。

## 本机自签名

本机自用版本可执行 `YFUSE_SIGN_MAC_LOCAL=true bash scripts/build-macos-dmg.sh`。首次构建在 `~/Library/Application Support/Yfuse Local Signing` 创建本机签名身份，后续构建复用同一证书。目录权限为 700，文件权限为 600。私钥以未加密文件保存在该目录，仅限本人访问，请妥善保护，不要提交或分发。DMG 旁的 `.cer` 只含公钥证书。此方式不会修改系统信任设置，产物未通过 Apple 公证。

旧版本签名不同，macOS 仍可能对各个旧钥匙串项目单独请求确认。保留签名目录有助于避免每次更新都换身份。不要同时启用本机自签名和正式签名。

## 正式签名与 Apple 公证

在 GitHub 的 production 环境配置以下机密，不要将敏感值存放在仓库中。

| 名称 | 内容 |
| --- | --- |
| MACOS_CERTIFICATE_BASE64 | 含私钥的 Developer ID Application 证书 p12，经 Base64 编码 |
| MACOS_CERTIFICATE_PASSWORD | 证书导出密码 |
| APPLE_TEAM_ID | 证书对应的 Apple 团队 ID |
| APPLE_ID | 公证用 Apple 账号 |
| APPLE_APP_PASSWORD | 公证专用的 App 专用密码 |

在主分支运行 [Sign verified macOS DMGs](../.github/workflows/sign-macos.yml)，输入同一提交已通过的双架构 Build macOS DMG 运行编号。工作流校验来源、版本和文件摘要，逐层签署应用和原生组件，分别公证并装订应用及 DMG。签名完成后再次执行启动与首帧验证。产物及校验值保存在 GitHub Actions 中，访问范围取决于仓库权限。工作流不会自动创建 GitHub Release。

只有经过正式签名和公证的 DMG 才用于面向用户的发布。发布文件名使用 Yfuse-版本号-arm64.dmg 和 Yfuse-版本号-x86_64.dmg。
