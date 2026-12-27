# Yfuse iOS (`iosApp`)

Native SwiftUI + `ycore-native` iOS/iPadOS client sharing Yfuse's liquid-glass design language (`Tokens.kt` / `BottomNavigationDock`) and Apple system-level HDR / EDR / Dolby Vision / Dolby Atmos playback pipeline.

## Architecture

- **`Sources/YfuseIOSCore`** (pure Swift, unit-testable via `swift test`):
  - `YfuseModels.swift`: Multiplatform-aligned data models (`IOSAppearance`, `IOSServerConfig`, `IOSMediaItem`, `IOSHistoryEntry`, `IOSAppSnapshot`).
  - `AppleHDRProfile.swift`: Emby/Jellyfin `AppleDeviceProfileBuilder` (140 Mbps, fMP4 HLS `mp4` container for HEVC 10-bit HDR10 / HLG / Dolby Vision `hvc1|dvh1|dvhe`, `eac3`/`ac3` 8-channel Dolby Atmos) and `ExternalStreamURLValidator`.
  - `EmbyClient.swift`: Emby & Jellyfin API client with same-origin stream guard.
  - `KeychainStore.swift` & `LocalStore.swift`: iOS Keychain token vault (`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`) + atomic JSON persistence with `.bak` corruption recovery.
- **`Sources/YfuseIOSApp`** (iOS 16+ SwiftUI + AVFoundation / AVKit):
  - `YCoreIOSPlayer.swift`: Bridges `ycore-native` (`YCORE_IOS=ON`) C ABI (`ycore_apple_query_display_caps`, `ycore_ios_*`) to `AVPlayerViewController` with Picture-in-Picture, system EDR headroom probing, `appliesPerFrameHDRDisplayMetadata` (iOS 17+), `AVAudioSession` multichannel/Spatial Audio, and live Dolby Vision / Dolby Atmos status badges.
  - `YfuseTheme.swift` & `YfuseIOSApp.swift`: Unified liquid-glass capsule dock + detached circular search button matching Android, macOS, and Windows.

## Building on macOS / Xcode

```bash
# 1. Build native YCore static library for iOS Simulator (or iphoneos for device)
cmake -S ycore-native -B build/ycore-ios \
  -DCMAKE_SYSTEM_NAME=iOS \
  -DCMAKE_OSX_SYSROOT=iphonesimulator \
  -DCMAKE_OSX_ARCHITECTURES=arm64 \
  -DCMAKE_OSX_DEPLOYMENT_TARGET=16.0 \
  -DYCORE_IOS=ON \
  -DYCORE_BUILD_TESTS=OFF
cmake --build build/ycore-ios --target ycore

# 2. Run SwiftPM core tests
swift test --package-path iosApp

# 3. Generate Xcode project and build iOS app (unsigned simulator build)
xcodegen generate --spec iosApp/project.yml
xcodebuild -project iosApp/YfuseIOS.xcodeproj \
  -scheme YfuseIOS \
  -destination 'generic/platform=iOS Simulator' \
  CODE_SIGNING_ALLOWED=NO \
  build
```

## Real-Device HDR / Dolby Verification Checklist

1. Verify `potentialEDRHeadroom > 1.0` and `eligibleForHDR == true` in **我的 → 播放、HDR 与杜比设置** on an OLED / XDR iPhone or iPad.
2. Play a Dolby Vision Profile 5 (`dvh1`) or Profile 8.1 (`dvhe` / `dvcC`) fMP4 HLS stream and confirm the player displays the `Dolby Vision` verified chip without SDR tone-mapping.
3. Play an `eac3` (Dolby Digital Plus JOC / Atmos) stream over AirPods / spatial-capable speakers and confirm `Dolby Atmos` verification and `AVAudioSession` multichannel output.
