# Yfuse for macOS

支持 macOS 13 及以上版本。Apple 芯片选 arm64，Intel 选 x86_64。每个 DMG 包含对应架构的运行时、界面库和 YCore 原生库。

## 使用

1. 打开「服务器与设置」，选择 Emby 或 Jellyfin，填写包括协议和可选反向代理前缀的服务器地址。推荐使用 HTTPS。仅在可信网络中明确同意后才可使用 HTTP。
2. 在媒体库搜索、浏览海报或加载下一页。点海报查看详情，剧集可按季选集。窗口内播放由 YCore 调用 AVFoundation 和 AVKit。倍速在窗口标题栏，音轨、字幕由系统播放控件按媒体实际提供的可选轨道显示。直接播放失败时会尝试服务器 HLS 转码，服务器需要有对应能力和权限。
3. 观看记录页可续播、重播和移除。只有出现画面和真实进度后才写入历史。媒体库按剧合并最近 12 条。移除或清空不会删除云端历史。
4. 在「服务器与设置」获取 Ducklog 设备配对码，打开 [官方授权页](https://ducklog.feifeiduck.cn/activate)，确认账号并输入短码。启用后同步历史、续播点、收藏和待看。客户端按外部编号匹配媒体。没有可用外部编号时，本地记录仍可使用。云端作品在本机播放前需要匹配到已登录服务器上的片源。
5. 可选择自动跳过片头片尾。优先使用媒体服务器章节，允许联网后才向 TheIntroDB 和 IntroDB 请求缺失标记。在线请求仅包含作品标识、季集号和时长。
6. 日历可读取服务器即将播出的剧集，也支持手工添加。更新检查从项目的公开 GitHub Releases 选择适合本机架构的新版 DMG，忽略预发布、Android 包和内部测试产物。用户确认下载及安装。

授权令牌保存在登录钥匙串中。本地状态和恢复副本保存在 $HOME/Library/Application Support/Yfuse。首次迁移旧资料会先验证钥匙串写入成功。状态损坏时优先恢复备份并保留损坏文件。两份状态都不可读时暂停写入，避免覆盖原始资料。

## 构建和验收

使用 JDK 17、CMake 和 Xcode 命令行工具。在仓库根目录执行以下命令。打包前按根目录 AGENTS.md 核对交付版本和更新说明。

~~~sh
./gradlew -p macosApp test
bash scripts/build-macos-dmg.sh
bash scripts/verify-macos-dmg.sh macosApp/build/compose/binaries/main/dmg/Yfuse-$(sed -n 's/^VERSION_NAME=//p' version.properties).dmg
~~~

[Build macOS DMG](../.github/workflows/build-macos.yml) 在两种架构上分别运行原生测试、JVM 测试、挂载验包、版本与签名检查，再启动打包后的主界面。使用独立测试目录和本地生成的视频，检查已解码的视频帧、播放时长和时间推进。测试包用 ad hoc 签名，仅供内部验证。

手动运行时勾选 `arm64_macos_15` 可单独验证 macOS 15 的 Apple 芯片版。该任务与默认双架构构建分开排队。正式签名仍需在主分支使用完整的双架构构建。

发布前还需在最低支持系统和真实服务器上验证登录、跨服切换、转码权限、多音轨和字幕、Ducklog 两端同步、断网重试及安装升级。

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
