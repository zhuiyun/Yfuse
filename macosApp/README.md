# Yfuse for macOS (`macosApp`)

独立 Compose for Desktop macOS 打包工程，与主仓库 `version.properties` 共享版本号，复用 `watchTogetherProtocol` 纯 KMP 协议源码，并在构建 `.dmg` 时将 `ycore-native` 编译的 `libycore.dylib` 打入应用资源目录。

## 本地构建（macOS）

```sh
./scripts/build-macos-dmg.sh
```

构建产物位于：
`macosApp/build/compose/binaries/main/dmg/Yfuse-<VERSION_NAME>.dmg`

## CI 自动构建

GitHub Actions 工作流：`.github/workflows/build-macos.yml`（运行在 `macos-15` Runner，支持手动 `workflow_dispatch` 与 `master` 变更触发）。
