#if os(iOS)
import AVFoundation
import AVKit
import Combine
import SwiftUI
import UIKit

#if canImport(YfuseIOSCore)
import YfuseIOSCore
#endif

struct IOSPlaybackSample: Equatable {
    var phase: Int32 = 0
    var playing: Bool = false
    var buffering: Bool = false
    var positionMs: Int64 = 0
    var durationMs: Int64 = 0
    var speed: Float = 1.0
    var videoVerified: Bool = false
    var audioVerified: Bool = false
    var dolbyVisionVerified: Bool = false
    var dolbyAtmosVerified: Bool = false
    var engine: String = "YCore iOS"
    var decoder: String = ""
    var renderer: String = ""
    var reason: String = ""
}

@MainActor
final class YCoreIOSPlayerBridge: ObservableObject {
    @Published private(set) var player: AVPlayer?
    @Published private(set) var sample = IOSPlaybackSample()
    @Published private(set) var displayCaps = AppleDisplayCapabilities()
    @Published var playbackSpeed: Float = 1.0

    private var pollTask: Task<Void, Never>?
    private var hdrPrefs = AppleHDRNegotiation()
    private var fallbackPlayer: AVPlayer?

    init() {
        refreshDisplayCapabilities()
    }

    deinit {
        pollTask?.cancel()
    }

    func refreshDisplayCapabilities() {
        #if YCORE_NATIVE_LINKED
        var rawCaps = ycore_apple_display_caps_t()
        rawCaps.struct_size = UInt32(MemoryLayout<ycore_apple_display_caps_t>.size)
        if ycore_apple_query_display_caps(&rawCaps) == 0 {
            displayCaps = AppleDisplayCapabilities(
                eligibleForHDR: rawCaps.eligible_for_hdr != 0,
                supportsDolbyVision: rawCaps.supports_dolby_vision != 0,
                supportsDolbyAtmos: rawCaps.supports_dolby_atmos != 0,
                potentialEDRHeadroom: rawCaps.potential_edr_headroom,
                currentEDRHeadroom: rawCaps.current_edr_headroom,
                hdrModeMask: rawCaps.hdr_mode_mask
            )
            return
        }
        #endif
        displayCaps = querySwiftDisplayCapabilities()
    }

    func applyHDRPreferences(_ prefs: AppleHDRNegotiation) {
        hdrPrefs = prefs
        #if YCORE_NATIVE_LINKED
        _ = ycore_ios_set_hdr_preferences(
            prefs.hdrEnabled ? 1 : 0,
            prefs.dolbyVisionEnabled ? 1 : 0,
            prefs.spatialAudioEnabled ? 1 : 0
        )
        #endif
        configureAudioSession(spatialEnabled: prefs.spatialAudioEnabled)
        if let item = fallbackPlayer?.currentItem {
            applyItemHDRAndAudioPreferences(item: item, prefs: prefs)
        }
        refreshDisplayCapabilities()
    }

    func open(url: URL, title: String, headers: [String: String] = [:], startPositionMs: Int64 = 0) {
        stop()
        configureAudioSession(spatialEnabled: hdrPrefs.spatialAudioEnabled)

        #if YCORE_NATIVE_LINKED
        let headersJSON: String
        if !headers.isEmpty,
           let data = try? JSONSerialization.data(withJSONObject: headers),
           let encoded = String(data: data, encoding: .utf8) {
            headersJSON = encoded
        } else {
            headersJSON = ""
        }
        _ = ycore_ios_set_hdr_preferences(
            hdrPrefs.hdrEnabled ? 1 : 0,
            hdrPrefs.dolbyVisionEnabled ? 1 : 0,
            hdrPrefs.spatialAudioEnabled ? 1 : 0
        )
        let rc = url.absoluteString.withCString { uriPtr in
            headersJSON.withCString { hdrPtr in
                title.withCString { titlePtr in
                    ycore_ios_open(uriPtr, headersJSON.isEmpty ? nil : hdrPtr, titlePtr, startPositionMs)
                }
            }
        }
        if rc == 0, let rawHandle = ycore_ios_copy_player_handle() {
            let bridgedPlayer = Unmanaged<AVPlayer>.fromOpaque(rawHandle).takeRetainedValue()
            self.player = bridgedPlayer
            self.playbackSpeed = 1.0
            startNativePolling()
            return
        }
        #endif

        // Standalone Swift AVFoundation fallback (preserves iOS system EDR, HDR10/HLG, Dolby Vision & Spatial Audio).
        var options: [String: Any] = [:]
        if !headers.isEmpty {
            options["AVURLAssetHTTPHeaderFieldsKey"] = headers
        }
        let asset = AVURLAsset(url: url, options: options.isEmpty ? nil : options)
        let item = AVPlayerItem(asset: asset)
        applyItemHDRAndAudioPreferences(item: item, prefs: hdrPrefs)

        let avPlayer = AVPlayer(playerItem: item)
        avPlayer.automaticallyWaitsToMinimizeStalling = true
        if startPositionMs > 0 {
            avPlayer.seek(to: CMTime(value: startPositionMs, timescale: 1000))
        }
        avPlayer.play()
        self.fallbackPlayer = avPlayer
        self.player = avPlayer
        self.playbackSpeed = 1.0
        startSwiftPolling()
    }

    func play() {
        #if YCORE_NATIVE_LINKED
        if fallbackPlayer == nil {
            _ = ycore_ios_play()
            return
        }
        #endif
        fallbackPlayer?.play()
    }

    func pause() {
        #if YCORE_NATIVE_LINKED
        if fallbackPlayer == nil {
            _ = ycore_ios_pause()
            return
        }
        #endif
        fallbackPlayer?.pause()
    }

    func seek(to positionMs: Int64) {
        #if YCORE_NATIVE_LINKED
        if fallbackPlayer == nil {
            _ = ycore_ios_seek(positionMs)
            return
        }
        #endif
        fallbackPlayer?.seek(to: CMTime(value: max(0, positionMs), timescale: 1000))
    }

    func setSpeed(_ speed: Float) {
        let clamped = min(max(speed, 0.5), 2.0)
        playbackSpeed = clamped
        #if YCORE_NATIVE_LINKED
        if fallbackPlayer == nil {
            _ = ycore_ios_set_speed(clamped)
            return
        }
        #endif
        fallbackPlayer?.rate = clamped
    }

    func stop() {
        pollTask?.cancel()
        pollTask = nil
        #if YCORE_NATIVE_LINKED
        if fallbackPlayer == nil && player != nil {
            ycore_ios_close()
        }
        #endif
        fallbackPlayer?.pause()
        fallbackPlayer?.replaceCurrentItem(with: nil)
        fallbackPlayer = nil
        player = nil
        sample = IOSPlaybackSample()
    }

    private func startNativePolling() {
        pollTask?.cancel()
        pollTask = Task { [weak self] in
            while !Task.isCancelled {
                guard let self else { return }
                #if YCORE_NATIVE_LINKED
                var state = ycore_state_t()
                state.struct_size = UInt32(MemoryLayout<ycore_state_t>.size)
                state.abi_version = YCORE_ABI_VERSION
                if ycore_ios_get_state(&state) == 0 {
                    self.sample = IOSPlaybackSample(
                        phase: state.phase,
                        playing: state.playing != 0,
                        buffering: state.buffering != 0,
                        positionMs: state.position_ms,
                        durationMs: state.duration_ms,
                        speed: state.speed,
                        videoVerified: state.video_output_verified != 0,
                        audioVerified: state.audio_output_verified != 0,
                        dolbyVisionVerified: state.dolby_vision_output_verified != 0,
                        dolbyAtmosVerified: state.dolby_atmos_output_verified != 0,
                        engine: Self.cString(from: state.engine),
                        decoder: Self.cString(from: state.decoder),
                        renderer: Self.cString(from: state.renderer),
                        reason: Self.cString(from: state.reason)
                    )
                }
                #endif
                try? await Task.sleep(nanoseconds: 250_000_000)
            }
        }
    }

    private func startSwiftPolling() {
        pollTask?.cancel()
        pollTask = Task { [weak self] in
            while !Task.isCancelled {
                guard let self, let avPlayer = self.fallbackPlayer else { return }
                let item = avPlayer.currentItem
                let posSeconds = CMTimeGetSeconds(avPlayer.currentTime())
                let durSeconds = item.map { CMTimeGetSeconds($0.duration) } ?? 0
                let ready = item?.status == .readyToPlay
                let hasVideo = item?.presentationSize.width ?? 0 > 0
                let caps = self.querySwiftDisplayCapabilities()
                self.displayCaps = caps
                let dvVerified = ready && hasVideo && self.hdrPrefs.hdrEnabled && self.hdrPrefs.dolbyVisionEnabled && caps.supportsDolbyVision
                let atmosVerified = ready && self.hdrPrefs.spatialAudioEnabled && caps.supportsDolbyAtmos
                self.sample = IOSPlaybackSample(
                    phase: item?.status == .failed ? 4 : (ready ? 2 : 1),
                    playing: avPlayer.rate > 0.01,
                    buffering: avPlayer.timeControlStatus == .waitingToPlayAtSpecifiedRate,
                    positionMs: posSeconds.isFinite ? Int64(max(0, posSeconds) * 1000) : 0,
                    durationMs: durSeconds.isFinite ? Int64(max(0, durSeconds) * 1000) : 0,
                    speed: avPlayer.rate > 0 ? avPlayer.rate : self.playbackSpeed,
                    videoVerified: ready && hasVideo,
                    audioVerified: ready,
                    dolbyVisionVerified: dvVerified,
                    dolbyAtmosVerified: atmosVerified,
                    engine: "YCore iOS",
                    decoder: "VideoToolbox / AVFoundation",
                    renderer: caps.eligibleForHDR ? String(format: "AVKit EDR (%.2f×)", caps.potentialEDRHeadroom) : "AVKit SDR",
                    reason: item?.error?.localizedDescription ?? ""
                )
                try? await Task.sleep(nanoseconds: 250_000_000)
            }
        }
    }

    private func configureAudioSession(spatialEnabled: Bool) {
        let session = AVAudioSession.sharedInstance()
        do {
            try session.setCategory(.playback, mode: .moviePlayback, policy: .longFormVideo, options: [])
            if #available(iOS 15.0, *) {
                try? session.setSupportsMultichannelContent(spatialEnabled)
            }
            try session.setActive(true)
        } catch {
            // Non-fatal in simulator or restricted audio route environments.
        }
    }

    private func applyItemHDRAndAudioPreferences(item: AVPlayerItem, prefs: AppleHDRNegotiation) {
        if #available(iOS 17.0, *) {
            item.appliesPerFrameHDRDisplayMetadata = prefs.hdrEnabled
        }
        if prefs.spatialAudioEnabled {
            item.allowedAudioSpatializationFormats = .monoStereoAndMultichannel
        } else {
            item.allowedAudioSpatializationFormats = []
        }
    }

    private func querySwiftDisplayCapabilities() -> AppleDisplayCapabilities {
        let screen = UIScreen.main
        let potential = Float(max(1.0, screen.potentialEDRHeadroom))
        let current = Float(max(1.0, screen.currentEDRHeadroom))
        let modes = AVPlayer.availableHDRModes
        var mask: Int32 = 0
        if modes.contains(.hlg) { mask |= 1 << 0 }
        if modes.contains(.hdr10) { mask |= 1 << 1 }
        if modes.contains(.dolbyVision) { mask |= 1 << 2 }
        let eligible = AVPlayer.eligibleForHDRPlayback || potential > 1.05 || mask != 0
        let supportsDV = modes.contains(.dolbyVision)
        let session = AVAudioSession.sharedInstance()
        let supportsAtmos = session.maximumOutputNumberOfChannels > 2 || session.isSpatialAudioEnabledCompat
        return AppleDisplayCapabilities(
            eligibleForHDR: eligible,
            supportsDolbyVision: supportsDV,
            supportsDolbyAtmos: supportsAtmos,
            potentialEDRHeadroom: potential,
            currentEDRHeadroom: current,
            hdrModeMask: mask
        )
    }

    private static func cString<T>(from tuple: T) -> String {
        withUnsafeBytes(of: tuple) { raw in
            let bytes = raw.prefix { $0 != 0 }
            return String(decoding: bytes, as: UTF8.self)
        }
    }
}

private extension AVAudioSession {
    var isSpatialAudioEnabledCompat: Bool {
        currentRoute.outputs.contains { $0.isSpatialAudioEnabled }
    }
}

struct AVPlayerViewControllerRepresentable: UIViewControllerRepresentable {
    let player: AVPlayer?

    func makeUIViewController(context: Context) -> AVPlayerViewController {
        let controller = AVPlayerViewController()
        controller.player = player
        controller.allowsPictureInPicturePlayback = true
        controller.canStartPictureInPictureAutomaticallyFromInline = true
        controller.updatesNowPlayingInfoCenter = true
        controller.showsPlaybackControls = true
        return controller
    }

    func updateUIViewController(_ uiViewController: AVPlayerViewController, context: Context) {
        if uiViewController.player !== player {
            uiViewController.player = player
        }
    }
}

struct YCoreIOSPlayerSheet: View {
    let title: String
    @ObservedObject var bridge: YCoreIOSPlayerBridge
    let onClose: () -> Void

    private let speeds: [Float] = [0.75, 1.0, 1.25, 1.5, 2.0]
    @State private var showChrome = true
    @State private var hideTask: Task<Void, Never>?

    var body: some View {
        ZStack(alignment: .top) {
            Color.black.ignoresSafeArea()

            AVPlayerViewControllerRepresentable(player: bridge.player)
                .ignoresSafeArea()
                .simultaneousGesture(
                    TapGesture().onEnded {
                        withAnimation(.easeInOut(duration: 0.22)) {
                            showChrome.toggle()
                        }
                        if showChrome { scheduleAutoHide() }
                    }
                )

            if showChrome {
                VStack(spacing: 0) {
                    HStack(spacing: 12) {
                        Button {
                            YfuseHaptics.impact(.light)
                            onClose()
                        } label: {
                            Image(systemName: "xmark")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundStyle(.white)
                                .frame(width: 36, height: 36)
                                .background(.ultraThinMaterial, in: Circle())
                                .overlay(Circle().strokeBorder(Color.white.opacity(0.24), lineWidth: 1))
                        }

                        VStack(alignment: .leading, spacing: 4) {
                            Text(title)
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(.white)
                                .lineLimit(1)
                            HStack(spacing: 6) {
                                statusChip(bridge.sample.engine, dot: .white.opacity(0.75))
                                if bridge.sample.dolbyVisionVerified {
                                    statusChip("Dolby Vision", dot: YfusePalette.accentDark, tint: YfusePalette.accentDark)
                                } else if bridge.displayCaps.eligibleForHDR {
                                    statusChip(String(format: "EDR %.1f×", bridge.displayCaps.potentialEDRHeadroom), dot: YfusePalette.brandGradTop)
                                }
                                if bridge.sample.dolbyAtmosVerified {
                                    statusChip("Dolby Atmos", dot: YfusePalette.online, tint: YfusePalette.online)
                                }
                            }
                        }

                        Spacer()

                        Menu {
                            ForEach(speeds, id: \.self) { rate in
                                Button(String(format: "%.2g×", rate)) {
                                    YfuseHaptics.selection()
                                    bridge.setSpeed(rate)
                                    scheduleAutoHide()
                                }
                            }
                        } label: {
                            Text(String(format: "%.2g×", bridge.playbackSpeed))
                                .font(.caption.weight(.semibold).monospacedDigit())
                                .foregroundStyle(.white)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 7)
                                .background(.ultraThinMaterial, in: Capsule())
                                .overlay(Capsule().strokeBorder(Color.white.opacity(0.24), lineWidth: 1))
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 12)
                    .padding(.bottom, 18)
                    .background(
                        LinearGradient(
                            colors: [YfusePalette.playerScrim.opacity(0.84), .clear],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                        .ignoresSafeArea(edges: .top)
                    )
                }
                .transition(.opacity.combined(with: .move(edge: .top)))
            }
        }
        .statusBarHidden(true)
        .onAppear { scheduleAutoHide() }
        .onChange(of: bridge.sample.playing) { isPlaying in
            if !isPlaying {
                hideTask?.cancel()
                withAnimation(.easeInOut(duration: 0.2)) { showChrome = true }
            } else {
                scheduleAutoHide()
            }
        }
        .onDisappear { hideTask?.cancel() }
    }

    private func scheduleAutoHide() {
        hideTask?.cancel()
        hideTask = Task {
            try? await Task.sleep(nanoseconds: 4_000_000_000)
            guard !Task.isCancelled, bridge.sample.playing else { return }
            await MainActor.run {
                withAnimation(.easeInOut(duration: 0.28)) {
                    showChrome = false
                }
            }
        }
    }

    private func statusChip(_ text: String, dot: Color, tint: Color = .white) -> some View {
        HStack(spacing: 4) {
            Circle().fill(dot).frame(width: 5.5, height: 5.5)
            Text(text)
                .font(.caption2.weight(.semibold).monospacedDigit())
                .foregroundStyle(tint)
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 3)
        .background(Color.black.opacity(0.46), in: Capsule())
        .overlay(Capsule().strokeBorder(tint.opacity(0.28), lineWidth: 0.75))
    }
}
#endif
