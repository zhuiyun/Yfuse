#import <TargetConditionals.h>
#import <AVFoundation/AVFoundation.h>
#import <AudioToolbox/AudioToolbox.h>
#import <CoreMedia/CoreMedia.h>
#import <CoreVideo/CoreVideo.h>
#if TARGET_OS_OSX
#import <AppKit/AppKit.h>
#import <CoreAudio/CoreAudio.h>
#elif TARGET_OS_IOS
#import <UIKit/UIKit.h>
#endif

#include <cmath>
#include <cstdio>
#include <cstring>
#include "apple_hdr_dolby.h"

namespace {

int64_t cmTimeMillis(CMTime t) {
    const double seconds = CMTimeGetSeconds(t);
    return std::isfinite(seconds) && seconds > 0.0 ? static_cast<int64_t>(seconds * 1000.0) : 0;
}

void copyText(char *dst, size_t capacity, const char *src) {
    if (!dst || capacity == 0) return;
    if (!src) {
        dst[0] = '\0';
        return;
    }
    std::strncpy(dst, src, capacity - 1);
    dst[capacity - 1] = '\0';
}

constexpr FourCharCode makeFourCC(uint8_t a, uint8_t b, uint8_t c, uint8_t d) {
    return (static_cast<FourCharCode>(a) << 24) |
           (static_cast<FourCharCode>(b) << 16) |
           (static_cast<FourCharCode>(c) << 8) |
           static_cast<FourCharCode>(d);
}

bool fourCcIsDolbyVision(FourCharCode codec) {
    // Match Dolby Vision FourCCs: dvh1, dvhe, dav1, dva1.
    return codec == makeFourCC('d', 'v', 'h', '1') ||
           codec == makeFourCC('d', 'v', 'h', 'e') ||
           codec == makeFourCC('d', 'a', 'v', '1') ||
           codec == makeFourCC('d', 'v', 'a', '1');
}

bool formatHasDolbyVisionBox(CMFormatDescriptionRef desc) {
    if (!desc) return false;
    const FourCharCode codec = CMFormatDescriptionGetMediaSubType(desc);
    if (fourCcIsDolbyVision(codec)) return true;
    CFDictionaryRef atoms = reinterpret_cast<CFDictionaryRef>(
        CMFormatDescriptionGetExtension(desc, kCMFormatDescriptionExtension_SampleDescriptionExtensionAtoms));
    if (!atoms || CFGetTypeID(atoms) != CFDictionaryGetTypeID()) return false;
    return CFDictionaryContainsKey(atoms, CFSTR("dvcC")) ||
           CFDictionaryContainsKey(atoms, CFSTR("dvvC")) ||
           CFDictionaryContainsKey(atoms, CFSTR("dvwC"));
}

enum class VideoDynamicRange {
    Sdr,
    Hdr10Pq,
    Hlg,
    DolbyVision
};

VideoDynamicRange inspectVideoDynamicRange(AVPlayerItem *item) {
    if (!item) return VideoDynamicRange::Sdr;
    for (AVPlayerItemTrack *itemTrack in item.tracks) {
        AVAssetTrack *track = itemTrack.assetTrack;
        if (!itemTrack.enabled || ![track.mediaType isEqualToString:AVMediaTypeVideo]) continue;
        for (id rawDesc in track.formatDescriptions) {
            CMFormatDescriptionRef desc = (__bridge CMFormatDescriptionRef)rawDesc;
            if (formatHasDolbyVisionBox(desc)) return VideoDynamicRange::DolbyVision;
            CFStringRef transfer = reinterpret_cast<CFStringRef>(
                CMFormatDescriptionGetExtension(desc, kCMFormatDescriptionExtension_TransferFunction));
            if (transfer) {
                if (CFEqual(transfer, kCMFormatDescriptionTransferFunction_SMPTE_ST_2084_PQ)) {
                    return VideoDynamicRange::Hdr10Pq;
                }
                if (CFEqual(transfer, kCMFormatDescriptionTransferFunction_ITU_R_2100_HLG)) {
                    return VideoDynamicRange::Hlg;
                }
            }
        }
        if ([track hasMediaCharacteristic:AVMediaCharacteristicContainsHDRVideo]) {
            return VideoDynamicRange::Hdr10Pq;
        }
    }
    return VideoDynamicRange::Sdr;
}

struct AudioTrackInfo {
    bool hasTrack = false;
    bool isDolbyAtmosOrEac3 = false;
    bool isDolbyAc3 = false;
    uint32_t channels = 0;
};

AudioTrackInfo inspectAudioTrack(AVPlayerItem *item) {
    AudioTrackInfo info{};
    if (!item) return info;
    for (AVPlayerItemTrack *itemTrack in item.tracks) {
        AVAssetTrack *track = itemTrack.assetTrack;
        if (!itemTrack.enabled || ![track.mediaType isEqualToString:AVMediaTypeAudio]) continue;
        info.hasTrack = true;
        for (id rawDesc in track.formatDescriptions) {
            CMFormatDescriptionRef desc = (__bridge CMFormatDescriptionRef)rawDesc;
            const FourCharCode codec = CMFormatDescriptionGetMediaSubType(desc);
            if (codec == kAudioFormatEnhancedAC3 ||
                codec == makeFourCC('e', 'c', '+', '3') ||
                codec == makeFourCC('e', 'c', '-', '3')) {
                info.isDolbyAtmosOrEac3 = true;
            } else if (codec == kAudioFormatAC3 || codec == makeFourCC('a', 'c', '-', '3')) {
                info.isDolbyAc3 = true;
            }
            const AudioStreamBasicDescription *asbd = CMAudioFormatDescriptionGetStreamBasicDescription(desc);
            if (asbd && asbd->mChannelsPerFrame > info.channels) {
                info.channels = asbd->mChannelsPerFrame;
            }
        }
        break;
    }
    return info;
}

#if TARGET_OS_OSX
bool queryMacMultichannelOrSpatialAudio() {
    AudioObjectPropertyAddress addr = {
        kAudioHardwarePropertyDefaultOutputDevice,
        kAudioObjectPropertyScopeGlobal,
        kAudioObjectPropertyElementMain
    };
    AudioDeviceID deviceId = kAudioObjectUnknown;
    UInt32 size = sizeof(deviceId);
    if (AudioObjectGetPropertyData(kAudioObjectSystemObject, &addr, 0, nullptr, &size, &deviceId) != noErr ||
        deviceId == kAudioObjectUnknown) {
        return false;
    }
    AudioObjectPropertyAddress streamAddr = {
        kAudioDevicePropertyStreamConfiguration,
        kAudioDevicePropertyScopeOutput,
        kAudioObjectPropertyElementMain
    };
    UInt32 bufSize = 0;
    if (AudioObjectGetPropertyDataSize(deviceId, &streamAddr, 0, nullptr, &bufSize) != noErr || bufSize == 0) {
        return false;
    }
    AudioBufferList *list = reinterpret_cast<AudioBufferList *>(std::malloc(bufSize));
    if (!list) return false;
    UInt32 channels = 0;
    if (AudioObjectGetPropertyData(deviceId, &streamAddr, 0, nullptr, &bufSize, list) == noErr) {
        for (UInt32 i = 0; i < list->mNumberBuffers; ++i) {
            channels += list->mBuffers[i].mNumberChannels;
        }
    }
    std::free(list);
    // macOS 13+ Apple Silicon & CoreAudio support Spatial Audio / Atmos rendering over stereo AirPods/speakers
    // as well as multichannel HDMI/USB devices.
    return channels >= 2;
}
#endif

} // namespace

extern "C" int32_t ycore_apple_query_display_caps(ycore_apple_display_caps_t *out_caps) {
    if (!out_caps || out_caps->struct_size < sizeof(ycore_apple_display_caps_t)) {
        return YCORE_ERROR_INVALID_ARGUMENT;
    }
    @autoreleasepool {
        out_caps->eligible_for_hdr = 0;
        out_caps->hdr_mode_mask = YCORE_APPLE_HDR_NONE;
        out_caps->supports_dolby_vision = 0;
        out_caps->supports_dolby_atmos = 0;
        out_caps->potential_edr_headroom = 1.0f;
        out_caps->current_edr_headroom = 1.0f;

        BOOL eligible = NO;
        if (@available(macOS 11.0, iOS 13.4, *)) {
            eligible = [AVPlayer eligibleForHDRPlayback];
        }
        out_caps->eligible_for_hdr = eligible ? 1 : 0;

#if TARGET_OS_OSX
        NSScreen *screen = NSScreen.mainScreen ? NSScreen.mainScreen : NSScreen.screens.firstObject;
        if (screen) {
            out_caps->potential_edr_headroom = static_cast<float>(screen.maximumPotentialExtendedDynamicRangeColorComponentValue);
            out_caps->current_edr_headroom = static_cast<float>(screen.maximumExtendedDynamicRangeColorComponentValue);
        }
        if (eligible && out_caps->potential_edr_headroom > 1.01f) {
            out_caps->hdr_mode_mask = YCORE_APPLE_HDR_HLG | YCORE_APPLE_HDR_HDR10 | YCORE_APPLE_HDR_DOLBY_VISION;
            out_caps->supports_dolby_vision = 1;
        }
        out_caps->supports_dolby_atmos = queryMacMultichannelOrSpatialAudio() ? 1 : 0;
#elif TARGET_OS_IOS
        UIScreen *screen = UIScreen.mainScreen;
        if (@available(iOS 16.0, *)) {
            if (screen) {
                out_caps->potential_edr_headroom = static_cast<float>(screen.potentialEDRHeadroom);
                out_caps->current_edr_headroom = static_cast<float>(screen.currentEDRHeadroom);
            }
        } else if (eligible) {
            out_caps->potential_edr_headroom = 2.0f;
            out_caps->current_edr_headroom = 2.0f;
        }
        AVPlayerHDRMode modes = [AVPlayer availableHDRModes];
        if (modes & AVPlayerHDRModeHLG) out_caps->hdr_mode_mask |= YCORE_APPLE_HDR_HLG;
        if (modes & AVPlayerHDRModeHDR10) out_caps->hdr_mode_mask |= YCORE_APPLE_HDR_HDR10;
        if (modes & AVPlayerHDRModeDolbyVision) {
            out_caps->hdr_mode_mask |= YCORE_APPLE_HDR_DOLBY_VISION;
            out_caps->supports_dolby_vision = 1;
        }
        if (eligible && out_caps->hdr_mode_mask == YCORE_APPLE_HDR_NONE && out_caps->potential_edr_headroom > 1.01f) {
            out_caps->hdr_mode_mask = YCORE_APPLE_HDR_HLG | YCORE_APPLE_HDR_HDR10 | YCORE_APPLE_HDR_DOLBY_VISION;
            out_caps->supports_dolby_vision = 1;
        }
        AVAudioSession *session = AVAudioSession.sharedInstance;
        BOOL spatial = NO;
        if (@available(iOS 15.0, *)) {
            for (AVAudioSessionPortDescription *port in session.currentRoute.outputs) {
                if (port.isSpatialAudioEnabled) {
                    spatial = YES;
                    break;
                }
            }
        }
        out_caps->supports_dolby_atmos = (spatial || session.maximumOutputNumberOfChannels > 2) ? 1 : 0;
#endif
        return YCORE_OK;
    }
}

extern "C" NSDictionary<NSString *, NSString *> *ycore_apple_parse_headers_json(const char *headers_json) {
    if (!headers_json || headers_json[0] == '\0') return nil;
    NSData *data = [NSData dataWithBytes:headers_json length:std::strlen(headers_json)];
    id parsed = [NSJSONSerialization JSONObjectWithData:data options:0 error:nil];
    if (![parsed isKindOfClass:[NSDictionary class]]) return nil;
    NSMutableDictionary<NSString *, NSString *> *headers = [NSMutableDictionary dictionary];
    [(NSDictionary *)parsed enumerateKeysAndObjectsUsingBlock:^(id key, id val, BOOL *stop) {
        (void)stop;
        if ([key isKindOfClass:[NSString class]] && [val isKindOfClass:[NSString class]]) {
            headers[(NSString *)key] = (NSString *)val;
        }
    }];
    return headers.count > 0 ? headers : nil;
}

extern "C" int32_t ycore_apple_classify_av_error(NSError *error) {
    if (!error) return YCORE_FAILURE_UNKNOWN;
    if ([error.domain isEqualToString:NSURLErrorDomain]) {
        if (error.code == NSURLErrorUserAuthenticationRequired || error.code == NSURLErrorNoPermissionsToReadFile) {
            return YCORE_FAILURE_AUTHORIZATION;
        }
        return YCORE_FAILURE_NETWORK;
    }
    if ([error.domain isEqualToString:AVFoundationErrorDomain]) {
        switch (error.code) {
            case AVErrorFileFormatNotRecognized:
            case AVErrorFileFailedToParse:
                return YCORE_FAILURE_CONTAINER;
            case AVErrorDecoderNotFound:
            case AVErrorDecoderTemporarilyUnavailable:
            case AVErrorDecodeFailed:
                return YCORE_FAILURE_DECODER;
            case AVErrorContentIsProtected:
            case AVErrorApplicationIsNotAuthorized:
                return YCORE_FAILURE_DRM;
            default:
                break;
        }
    }
    return YCORE_FAILURE_UNKNOWN;
}

extern "C" void ycore_apple_configure_audio_session_for_playback(BOOL spatial_audio_enabled) {
#if TARGET_OS_IOS
    AVAudioSession *session = AVAudioSession.sharedInstance;
    NSError *err = nil;
    [session setCategory:AVAudioSessionCategoryPlayback
                    mode:AVAudioSessionModeMoviePlayback
      routeSharingPolicy:AVAudioSessionRouteSharingPolicyLongFormVideo
                 options:0
                   error:&err];
    if (@available(iOS 15.0, *)) {
        [session setSupportsMultichannelContent:spatial_audio_enabled error:nil];
    }
    [session setActive:YES error:nil];
#else
    (void)spatial_audio_enabled;
#endif
}

extern "C" void ycore_apple_configure_player_item(
    AVPlayer *player,
    AVPlayerItem *item,
    const ycore_apple_hdr_preferences_t *prefs) {
    if (!player || !item) return;
    const BOOL hdrEnabled = !prefs || prefs->hdr_enabled != 0;
    const BOOL spatialAudio = !prefs || prefs->spatial_audio_enabled != 0;

    player.appliesMediaSelectionCriteriaAutomatically = YES;
    player.allowsExternalPlayback = YES;
    item.preferredPeakBitRate = 0.0;
    item.preferredMaximumResolution = CGSizeZero;

    if (@available(macOS 14.0, iOS 17.0, *)) {
        // Apply per-frame Dolby Vision / HDR10+ dynamic metadata through Apple's EDR display compositor.
        item.appliesPerFrameHDRDisplayMetadata = hdrEnabled;
    }
    if (@available(macOS 12.0, iOS 15.0, *)) {
        item.allowedAudioSpatializationFormats =
            spatialAudio ? AVAudioSpatializationFormatMonoStereoAndMultichannel
                         : AVAudioSpatializationFormatMonoAndStereo;
    }
}

extern "C" AVPlayerItemVideoOutput *ycore_apple_create_frame_probe(const ycore_apple_display_caps_t *caps) {
    // Request 10-bit bi-planar pixel buffers on HDR/EDR-capable Apple displays so probing the first
    // decoded frame never forces AVFoundation to downgrade Dolby Vision / HDR10 to 8-bit SDR.
    const BOOL hdrCapable = caps && caps->eligible_for_hdr && caps->potential_edr_headroom > 1.01f;
    NSDictionary *attrs = hdrCapable
        ? @{(id)kCVPixelBufferPixelFormatTypeKey: @(kCVPixelFormatType_420YpCbCr10BiPlanarVideoRange)}
        : nil;
    return [[AVPlayerItemVideoOutput alloc] initWithPixelBufferAttributes:attrs];
}

extern "C" void ycore_apple_populate_media_state(
    AVPlayer *player,
    AVPlayerItem *item,
    BOOL seen_frame,
    BOOL ended,
    const ycore_apple_display_caps_t *caps,
    const ycore_apple_hdr_preferences_t *prefs,
    ycore_state_t *out_state) {
    if (!out_state) return;
    CMTime now = player ? player.currentTime : kCMTimeZero;
    int64_t buffered = 0;
    for (NSValue *rangeValue in item.loadedTimeRanges) {
        const int64_t endMs = cmTimeMillis(CMTimeRangeGetEnd(rangeValue.CMTimeRangeValue));
        if (endMs > buffered) buffered = endMs;
    }
    const VideoDynamicRange range = inspectVideoDynamicRange(item);
    const AudioTrackInfo audio = inspectAudioTrack(item);
    const BOOL hdrAllowed = !prefs || prefs->hdr_enabled != 0;
    const BOOL dvAllowed = hdrAllowed && (!prefs || prefs->dolby_vision_enabled != 0);
    const BOOL spatialAllowed = !prefs || prefs->spatial_audio_enabled != 0;
    const BOOL edrActive = caps && caps->eligible_for_hdr && caps->current_edr_headroom > 1.01f;

    out_state->position_ms = cmTimeMillis(now);
    out_state->duration_ms = item ? cmTimeMillis(item.duration) : 0;
    out_state->buffered_position_ms = buffered;
    out_state->speed = (player && player.rate > 0) ? player.rate
                      : ((player && player.defaultRate > 0) ? player.defaultRate : 1.0f);
    out_state->playing = (player && player.timeControlStatus == AVPlayerTimeControlStatusPlaying) ? 1 : 0;
    out_state->buffering =
        (player && player.timeControlStatus == AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate) ? 1 : 0;
    out_state->video_output_verified = seen_frame ? 1 : 0;
    out_state->audio_output_verified = (audio.hasTrack && player && !player.muted) ? 1 : 0;
    out_state->dolby_vision_output_verified =
        (seen_frame && range == VideoDynamicRange::DolbyVision && dvAllowed && edrActive &&
         caps->supports_dolby_vision) ? 1 : 0;
    out_state->dolby_atmos_output_verified =
        (out_state->audio_output_verified && audio.isDolbyAtmosOrEac3 && spatialAllowed &&
         caps && caps->supports_dolby_atmos) ? 1 : 0;

    const char *decoderLabel = "VideoToolbox · SDR";
    switch (range) {
        case VideoDynamicRange::DolbyVision:
            decoderLabel = out_state->dolby_vision_output_verified
                ? "VideoToolbox · Dolby Vision (EDR)"
                : "VideoToolbox · Dolby Vision (Tone-mapped)";
            break;
        case VideoDynamicRange::Hdr10Pq:
            decoderLabel = (hdrAllowed && edrActive)
                ? "VideoToolbox · HDR10 / PQ (EDR)"
                : "VideoToolbox · HDR10 (SDR Map)";
            break;
        case VideoDynamicRange::Hlg:
            decoderLabel = (hdrAllowed && edrActive)
                ? "VideoToolbox · HLG (EDR)"
                : "VideoToolbox · HLG (SDR Map)";
            break;
        case VideoDynamicRange::Sdr:
            decoderLabel = "VideoToolbox · SDR";
            break;
    }
    copyText(out_state->decoder, sizeof(out_state->decoder), decoderLabel);

    char rendererBuf[YCORE_DIAGNOSTIC_TEXT_MAX];
    if (edrActive && hdrAllowed) {
        std::snprintf(rendererBuf, sizeof(rendererBuf), "Apple EDR (%.2fx / max %.2fx)",
                      caps->current_edr_headroom, caps->potential_edr_headroom);
    } else {
        std::snprintf(rendererBuf, sizeof(rendererBuf), "Apple AVKit SDR");
    }
    copyText(out_state->renderer, sizeof(out_state->renderer), rendererBuf);

    if (item.status == AVPlayerItemStatusFailed || player.status == AVPlayerStatusFailed) {
        NSError *err = item.error ? item.error : player.error;
        out_state->phase = YCORE_PHASE_FAILED;
        out_state->failure_category = ycore_apple_classify_av_error(err);
        copyText(out_state->reason, sizeof(out_state->reason), err.localizedDescription.UTF8String);
    } else if (ended) {
        out_state->phase = YCORE_PHASE_ENDED;
    } else {
        out_state->phase = seen_frame ? YCORE_PHASE_READY : YCORE_PHASE_PREPARING;
    }
}
