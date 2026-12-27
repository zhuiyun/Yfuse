import Foundation

public struct AppleHDRNegotiation: Equatable, Sendable {
    public var hdrEnabled: Bool
    public var dolbyVisionEnabled: Bool
    public var spatialAudioEnabled: Bool

    public init(
        hdrEnabled: Bool = true,
        dolbyVisionEnabled: Bool = true,
        spatialAudioEnabled: Bool = true
    ) {
        self.hdrEnabled = hdrEnabled
        self.dolbyVisionEnabled = dolbyVisionEnabled
        self.spatialAudioEnabled = spatialAudioEnabled
    }
}

public struct AppleDisplayCapabilities: Equatable, Sendable {
    public var eligibleForHDR: Bool
    public var supportsDolbyVision: Bool
    public var supportsDolbyAtmos: Bool
    public var potentialEDRHeadroom: Float
    public var currentEDRHeadroom: Float
    public var hdrModeMask: Int32

    public init(
        eligibleForHDR: Bool = false,
        supportsDolbyVision: Bool = false,
        supportsDolbyAtmos: Bool = false,
        potentialEDRHeadroom: Float = 1.0,
        currentEDRHeadroom: Float = 1.0,
        hdrModeMask: Int32 = 0
    ) {
        self.eligibleForHDR = eligibleForHDR
        self.supportsDolbyVision = supportsDolbyVision
        self.supportsDolbyAtmos = supportsDolbyAtmos
        self.potentialEDRHeadroom = max(1.0, potentialEDRHeadroom)
        self.currentEDRHeadroom = max(1.0, currentEDRHeadroom)
        self.hdrModeMask = hdrModeMask
    }

    public var summary: String {
        var parts: [String] = []
        if eligibleForHDR {
            parts.append(String(format: "EDR %.2f×", potentialEDRHeadroom))
            parts.append(supportsDolbyVision ? "杜比视界" : "HDR10 / HLG")
        } else {
            parts.append("SDR 显示屏")
        }
        if supportsDolbyAtmos {
            parts.append("空间音频 / 杜比全景声")
        }
        return parts.joined(separator: " · ")
    }
}

public enum AppleDeviceProfileBuilder {
    /// Builds an Emby/Jellyfin DeviceProfile aligned with macOS/iOS AVFoundation hardware EDR & Dolby Atmos.
    public static func build(
        clientName: String = "Yfuse iOS",
        forceHLS: Bool = false,
        hdr: AppleHDRNegotiation = AppleHDRNegotiation()
    ) -> [String: Any] {
        let audioCodecs = hdr.spatialAudioEnabled ? "aac,ac3,eac3,alac,flac,mp3" : "aac,alac,flac,mp3"
        let videoCodecs = hdr.hdrEnabled ? "hevc,h264,av1" : "h264,hevc"

        var directPlay: [[String: Any]] = []
        if !forceHLS {
            directPlay.append([
                "Container": "mp4,m4v,mov",
                "Type": "Video",
                "VideoCodec": videoCodecs,
                "AudioCodec": audioCodecs,
            ])
            directPlay.append([
                "Container": "hls,m3u8",
                "Type": "Video",
                "VideoCodec": videoCodecs,
                "AudioCodec": audioCodecs,
            ])
        }

        var transcoding: [[String: Any]] = []
        if hdr.hdrEnabled {
            // Apple AVFoundation requires fMP4 HLS segments for HEVC 10-bit HDR10, HLG, Dolby Vision and EAC3 Atmos.
            transcoding.append([
                "Type": "Video",
                "Protocol": "hls",
                "Context": "Streaming",
                "Container": "mp4",
                "VideoCodec": "hevc,h264",
                "AudioCodec": hdr.spatialAudioEnabled ? "eac3,ac3,aac" : "aac",
                "SegmentLength": 6,
                "MinSegments": 2,
                "BreakOnNonKeyFrames": true,
            ])
        }
        transcoding.append([
            "Type": "Video",
            "Protocol": "hls",
            "Context": "Streaming",
            "Container": "ts",
            "VideoCodec": "h264",
            "AudioCodec": "aac",
        ])

        var ranges = ["SDR"]
        if hdr.hdrEnabled {
            ranges.append(contentsOf: ["HDR10", "HLG"])
            if hdr.dolbyVisionEnabled {
                ranges.append(contentsOf: [
                    "DOVI",
                    "DOVIWithHDR10",
                    "DOVIWithHLG",
                    "DOVIWithSDR",
                    "DOVIWithEL",
                    "DOVIWithHDR10Plus",
                ])
            }
        }

        var codecProfiles: [[String: Any]] = [
            [
                "Type": "Video",
                "Codec": "hevc",
                "Conditions": [
                    [
                        "Condition": "LessThanEqual",
                        "Property": "VideoBitDepth",
                        "Value": hdr.hdrEnabled ? "10" : "8",
                        "IsRequired": false,
                    ],
                    [
                        "Condition": "EqualsAny",
                        "Property": "VideoRangeType",
                        "Value": ranges.joined(separator: "|"),
                        "IsRequired": false,
                    ],
                    [
                        "Condition": "EqualsAny",
                        "Property": "VideoCodecTag",
                        "Value": (hdr.hdrEnabled && hdr.dolbyVisionEnabled) ? "hvc1|dvh1|dvhe" : "hvc1",
                        "IsRequired": false,
                    ],
                ],
            ]
        ]

        if hdr.spatialAudioEnabled {
            codecProfiles.append([
                "Type": "VideoAudio",
                "Codec": "eac3,ac3",
                "Conditions": [
                    [
                        "Condition": "LessThanEqual",
                        "Property": "AudioChannels",
                        "Value": "8",
                        "IsRequired": false,
                    ]
                ],
            ])
        }

        return [
            "Name": clientName,
            "DirectPlayProfiles": directPlay,
            "TranscodingProfiles": transcoding,
            "CodecProfiles": codecProfiles,
            "SubtitleProfiles": [
                ["Format": "vtt", "Method": "Hls"],
                ["Format": "srt", "Method": "Encode"],
            ],
        ]
    }
}

public enum ExternalStreamURLVerdict: Equatable, Sendable {
    case accepted(URL)
    case rejected(String)
}

public enum ExternalStreamURLValidator {
    public static let maxChars = 4096

    public static func validate(_ raw: String) -> ExternalStreamURLVerdict {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return .rejected("请输入视频链接") }
        guard trimmed.count <= maxChars else { return .rejected("链接长度超出限制") }
        guard let url = URL(string: trimmed),
              let scheme = url.scheme?.lowercased(),
              scheme == "http" || scheme == "https",
              let host = url.host, !host.isEmpty else {
            return .rejected("只支持 http:// 或 https:// 开头的链接")
        }
        return .accepted(url)
    }
}
