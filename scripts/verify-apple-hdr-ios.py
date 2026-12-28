#!/usr/bin/env python3
"""Structural and parity verification for Apple system-level HDR/Dolby and iOS adaptation."""

from __future__ import annotations

import pathlib
import plistlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent


def read_text(rel: str) -> str:
    path = ROOT / rel
    if not path.is_file():
        raise AssertionError(f"Missing required file: {rel}")
    return path.read_text(encoding="utf-8")


def assert_contains(rel: str, needles: list[str]) -> None:
    text = read_text(rel)
    missing = [needle for needle in needles if needle not in text]
    if missing:
        raise AssertionError(f"{rel} is missing expected tokens: {missing}")


def parse_version_properties() -> dict[str, str]:
    props: dict[str, str] = {}
    for line in read_text("version.properties").splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        props[k.strip()] = v.strip()
    return props


def verify_native_apple_layer() -> None:
    assert_contains(
        "ycore-native/include/ycore/ycore_apple.h",
        [
            "YCORE_APPLE_HDR_HLG",
            "YCORE_APPLE_HDR_HDR10",
            "YCORE_APPLE_HDR_DOLBY_VISION",
            "ycore_apple_display_caps_t",
            "ycore_apple_query_display_caps",
            "ycore_ios_set_hdr_preferences",
            "ycore_ios_open",
            "ycore_ios_get_state",
            "ycore_ios_copy_player_handle",
        ],
    )
    assert_contains(
        "ycore-native/src/apple_hdr_dolby.mm",
        [
            "eligibleForHDRPlayback",
            "availableHDRModes",
            "appliesPerFrameHDRDisplayMetadata",
            "allowedAudioSpatializationFormats",
            "kCVPixelFormatType_420YpCbCr10BiPlanarVideoRange",
            "potentialEDRHeadroom",
            "maximumPotentialExtendedDynamicRangeColorComponentValue",
            "dvh1",
            "dvhe",
        ],
    )
    assert_contains(
        "ycore-native/src/mac_desktop.mm",
        [
            "apple_hdr_dolby.h",
            "extendedSRGBColorSpace",
            "MacNative_displayCaps",
            "MacNative_setHdrPreferences",
            "MacNative_diagnostics",
            "allowsPictureInPicturePlayback",
        ],
    )
    assert_contains(
        "ycore-native/src/ios_player.mm",
        [
            "ycore_ios_open",
            "ycore_ios_set_hdr_preferences",
            "ycore_ios_copy_player_handle",
            "YCore iOS",
        ],
    )
    assert_contains(
        "ycore-native/CMakeLists.txt",
        [
            "YCORE_MAC_DESKTOP",
            "YCORE_IOS",
            "src/apple_hdr_dolby.mm",
            "src/ios_player.mm",
        ],
    )


def verify_hdr_device_profile_parity() -> None:
    shared_tokens = [
        "140_000_000",
        "VideoBitDepth",
        "VideoRangeType",
        "VideoCodecTag",
        "HDR10",
        "HLG",
        "DOVI",
        "DOVIWithHDR10",
        "DOVIWithHLG",
        "eac3,ac3",
        "AudioChannels",
    ]
    assert_contains("macosApp/src/main/kotlin/com/yfuse/macos/MacEmbyClient.kt", shared_tokens + ["hvc1|hev1|dvh1|dvhe"])
    assert_contains("iosApp/Sources/YfuseIOSCore/AppleHDRProfile.swift", shared_tokens[1:] + ["hvc1|dvh1|dvhe"])
    assert_contains("iosApp/Sources/YfuseIOSCore/EmbyClient.swift", ["140_000_000", "AppleDeviceProfileBuilder.build"])


def verify_ios_module() -> None:
    props = parse_version_properties()
    version_name = props["VERSION_NAME"]
    version_code = props["VERSION_CODE"]

    proj = read_text("iosApp/project.yml")
    assert f'MARKETING_VERSION: "{version_name}"' in proj, "iosApp/project.yml MARKETING_VERSION out of sync"
    assert f'CURRENT_PROJECT_VERSION: "{version_code}"' in proj, "iosApp/project.yml CURRENT_PROJECT_VERSION out of sync"
    assert "-DYCORE_NATIVE_LINKED" in proj
    assert "YfuseIOS-Bridging-Header.h" in proj

    plist_path = ROOT / "iosApp/Resources/Info.plist"
    with plist_path.open("rb") as fh:
        plist = plistlib.load(fh)
    assert "audio" in plist.get("UIBackgroundModes", []), "Info.plist must enable audio background mode for PiP/Atmos"

    assert_contains(
        "iosApp/Sources/YfuseIOSApp/YCoreIOSPlayer.swift",
        [
            "AVPlayerViewController",
            "allowsPictureInPicturePlayback = true",
            "ycore_apple_query_display_caps",
            "ycore_ios_open",
            "ycore_ios_copy_player_handle",
            "appliesPerFrameHDRDisplayMetadata",
        ],
    )
    assert_contains(
        "iosApp/Sources/YfuseIOSApp/YfuseIOSApp.swift",
        [
            "@main",
            "IOSBottomGlassDock",
            "IOSPlaybackSettingsView",
            "IOSDiagnosticsView",
            "YCoreIOSPlayerSheet",
        ],
    )
    assert_contains(
        "iosApp/Tests/YfuseIOSCoreTests/YfuseIOSCoreTests.swift",
        [
            "testAppleDeviceProfileNegotiatesFmp4HevcDolbyVisionAndAtmos",
            "testLocalStoreRoundTripKeepsTokensOutOfJsonAndRecoversBackup",
        ],
    )
    assert_contains(
        ".github/workflows/build-ios.yml",
        [
            "YCORE_IOS=ON",
            "swift test --package-path iosApp",
            "xcodegen generate --spec iosApp/project.yml",
            "CODE_SIGNING_ALLOWED=NO",
        ],
    )

    # Ensure every Swift source file has balanced braces using a string/comment-aware scanner.
    for swift_file in sorted((ROOT / "iosApp").rglob("*.swift")):
        content = swift_file.read_text(encoding="utf-8")
        opens = 0
        closes = 0
        i = 0
        n = len(content)
        in_str = False
        in_block_comment = False
        while i < n:
            ch = content[i]
            nxt = content[i + 1] if i + 1 < n else ""
            if in_block_comment:
                if ch == "*" and nxt == "/":
                    in_block_comment = False
                    i += 2
                else:
                    i += 1
                continue
            if in_str:
                if ch == "\\" and i + 1 < n:
                    i += 2
                    continue
                if ch == '"':
                    in_str = False
                i += 1
                continue
            if ch == "/" and nxt == "/":
                nl = content.find("\n", i)
                i = n if nl == -1 else nl + 1
                continue
            if ch == "/" and nxt == "*":
                in_block_comment = True
                i += 2
                continue
            if ch == '"':
                in_str = True
                i += 1
                continue
            if ch == "{":
                opens += 1
            elif ch == "}":
                closes += 1
            i += 1
        if opens != closes:
            raise AssertionError(f"Unbalanced braces in {swift_file.relative_to(ROOT)}: {{={opens} }}={closes}")


def main() -> int:
    verify_native_apple_layer()
    verify_hdr_device_profile_parity()
    verify_ios_module()
    print("PASS: Apple system-level HDR/Dolby native layer, macOS/iOS parity, and iosApp structure verified.")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except AssertionError as exc:
        print(f"FAIL: {exc}", file=sys.stderr)
        sys.exit(1)
