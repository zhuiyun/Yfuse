import Foundation
import XCTest

#if canImport(YfuseIOSCore)
import YfuseIOSCore
#else
@testable import YfuseIOS
#endif

final class YfuseIOSCoreTests: XCTestCase {
    func testPersonalSearchIncludesHistoryAndKeepsSameIDOnDifferentServers() {
        let first = IOSMediaItem(id: "7", serverId: "a", title: "Yfuse 特辑")
        let second = IOSMediaItem(id: "7", serverId: "b", title: "YFUSE 总集篇")
        let history = IOSHistoryEntry(mediaId: "8", serverId: "a", title: "Yfuse 纪录片")
        let snapshot = IOSAppSnapshot(history: [history], favorites: [first, second], watchlist: [first])
        XCTAssertEqual(snapshot.searchPersonalMedia("  yfuse\n").map(\.key), ["a:7", "b:7", "a:8"])
        XCTAssertTrue(snapshot.searchPersonalMedia("   ").isEmpty)
        XCTAssertTrue(snapshot.searchPersonalMedia("未收录").isEmpty)
    }

    func testServerAddressRejectsIncompleteAndEmbeddedCredentials() throws {
        for invalid in ["https://", "example.org", "ftp://example.org", "https://name@host", "https://host/?token=abc"] {
            XCTAssertThrowsError(try IOSEmbyClient.normalizeBaseURL(invalid))
        }
        XCTAssertEqual(try IOSEmbyClient.normalizeBaseURL("  https://media.example.org/emby/ "), "https://media.example.org/emby")
        XCTAssertEqual(try IOSEmbyClient.normalizeBaseURL("http://192.168.1.3:8096"), "http://192.168.1.3:8096")
    }

    func testAppleDeviceProfileNegotiatesFmp4HevcDolbyVisionAndAtmos() {
        let profile = AppleDeviceProfileBuilder.build(
            clientName: "Yfuse iOS",
            forceHLS: false,
            hdr: AppleHDRNegotiation(hdrEnabled: true, dolbyVisionEnabled: true, spatialAudioEnabled: true)
        )

        let transcoding = profile["TranscodingProfiles"] as? [[String: Any]] ?? []
        let fmp4 = transcoding.first { ($0["Container"] as? String) == "mp4" }
        XCTAssertNotNil(fmp4, "Apple HDR/Dolby Vision streaming requires an fMP4 HLS transcoding profile")
        XCTAssertEqual(fmp4?["VideoCodec"] as? String, "hevc,h264")
        XCTAssertEqual(fmp4?["AudioCodec"] as? String, "eac3,ac3,aac")

        let codecProfiles = profile["CodecProfiles"] as? [[String: Any]] ?? []
        let hevc = codecProfiles.first { ($0["Codec"] as? String) == "hevc" }
        let conditions = hevc?["Conditions"] as? [[String: Any]] ?? []
        let bitDepth = conditions.first { ($0["Property"] as? String) == "VideoBitDepth" }?["Value"] as? String
        let ranges = conditions.first { ($0["Property"] as? String) == "VideoRangeType" }?["Value"] as? String
        let tags = conditions.first { ($0["Property"] as? String) == "VideoCodecTag" }?["Value"] as? String

        XCTAssertEqual(bitDepth, "10")
        XCTAssertTrue(ranges?.contains("HDR10") == true)
        XCTAssertTrue(ranges?.contains("HLG") == true)
        XCTAssertTrue(ranges?.contains("DOVI") == true)
        XCTAssertTrue(ranges?.contains("DOVIWithHDR10") == true)
        XCTAssertEqual(tags, "hvc1|dvh1|dvhe")

        let dolbyAudio = codecProfiles.first { ($0["Codec"] as? String) == "eac3,ac3" }
        XCTAssertNotNil(dolbyAudio)
    }

    func testAppleDeviceProfileDowngradesCleanlyWhenHDRAndSpatialDisabled() {
        let profile = AppleDeviceProfileBuilder.build(
            clientName: "Yfuse iOS",
            forceHLS: true,
            hdr: AppleHDRNegotiation(hdrEnabled: false, dolbyVisionEnabled: false, spatialAudioEnabled: false)
        )

        let directPlay = profile["DirectPlayProfiles"] as? [[String: Any]] ?? []
        XCTAssertTrue(directPlay.isEmpty)

        let transcoding = profile["TranscodingProfiles"] as? [[String: Any]] ?? []
        XCTAssertFalse(transcoding.contains { ($0["Container"] as? String) == "mp4" })

        let codecProfiles = profile["CodecProfiles"] as? [[String: Any]] ?? []
        let hevc = codecProfiles.first { ($0["Codec"] as? String) == "hevc" }
        let conditions = hevc?["Conditions"] as? [[String: Any]] ?? []
        let bitDepth = conditions.first { ($0["Property"] as? String) == "VideoBitDepth" }?["Value"] as? String
        let ranges = conditions.first { ($0["Property"] as? String) == "VideoRangeType" }?["Value"] as? String
        XCTAssertEqual(bitDepth, "8")
        XCTAssertEqual(ranges, "SDR")
        XCTAssertFalse(codecProfiles.contains { ($0["Codec"] as? String) == "eac3,ac3" })
    }

    func testExternalStreamURLValidatorRejectsUnsafeSchemes() {
        switch ExternalStreamURLValidator.validate("https://media.example.com/movie/master.m3u8") {
        case .accepted(let url):
            XCTAssertEqual(url.host, "media.example.com")
        case .rejected(let reason):
            XCTFail("Expected valid HTTPS URL, got rejection: \(reason)")
        }

        if case .accepted = ExternalStreamURLValidator.validate("file:///etc/passwd") {
            XCTFail("file:// URLs must be rejected")
        }
        if case .accepted = ExternalStreamURLValidator.validate("   ") {
            XCTFail("Empty URLs must be rejected")
        }
    }

    func testEmbySafeStreamURLBlocksCrossOriginRedirects() throws {
        let sameOrigin = try IOSEmbyClient.safeStreamURL(
            base: "https://emby.example.com:8920",
            path: "/Videos/123/master.m3u8?Static=false"
        )
        XCTAssertEqual(sameOrigin.host, "emby.example.com")
        XCTAssertEqual(sameOrigin.port, 8920)

        XCTAssertThrowsError(
            try IOSEmbyClient.safeStreamURL(
                base: "https://emby.example.com",
                path: "https://evil.example.net/stream.m3u8"
            )
        )
        XCTAssertThrowsError(
            try IOSEmbyClient.safeStreamURL(
                base: "https://emby.example.com",
                path: "//evil.example.net/stream.m3u8"
            )
        )
    }

    func testLocalStoreRoundTripKeepsTokensOutOfJsonAndRecoversBackup() throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("yfuse-ios-test-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let stateURL = dir.appendingPathComponent("state.json")
        let vault = InMemoryVault()
        let store = IOSLocalStore(fileURL: stateURL, vault: vault)

        let server = IOSServerConfig(
            id: "srv-1",
            name: "Living Room Emby",
            baseUrl: "https://emby.local:8920",
            username: "alice",
            userId: "u-1",
            accessToken: "super-secret-token-value",
            serverKind: "Emby"
        )
        let snapshot = IOSAppSnapshot(
            servers: [server],
            activeServerId: server.id,
            hdrOutput: true,
            dolbyVisionOutput: true,
            spatialAudioOutput: true
        )

        try store.save(snapshot)

        let diskJSON = try String(contentsOf: stateURL, encoding: .utf8)
        XCTAssertFalse(diskJSON.contains("super-secret-token-value"), "Access token must stay in Keychain/Vault only")

        let loaded = try store.load()
        XCTAssertEqual(loaded.servers.first?.accessToken, "super-secret-token-value")
        XCTAssertTrue(loaded.hdrOutput)
        XCTAssertTrue(loaded.dolbyVisionOutput)
        XCTAssertTrue(loaded.spatialAudioOutput)

        // Corrupt primary file and verify backup recovery.
        try Data("{corrupt json".utf8).write(to: stateURL)
        let recoveredStore = IOSLocalStore(fileURL: stateURL, vault: vault)
        let recovered = try recoveredStore.load()
        XCTAssertTrue(recoveredStore.restoredFromBackup)
        XCTAssertEqual(recovered.servers.first?.id, "srv-1")
        XCTAssertEqual(recovered.servers.first?.accessToken, "super-secret-token-value")
    }
}
