#ifndef YFUSE_YCORE_APPLE_H
#define YFUSE_YCORE_APPLE_H

#include <stdint.h>
#include "ycore/ycore.h"

#ifdef __cplusplus
extern "C" {
#endif

/* Bitmask of Apple system HDR display capabilities reported by AVFoundation / Screen EDR. */
enum {
    YCORE_APPLE_HDR_NONE = 0,
    YCORE_APPLE_HDR_HLG = 1 << 0,
    YCORE_APPLE_HDR_HDR10 = 1 << 1,
    YCORE_APPLE_HDR_DOLBY_VISION = 1 << 2
};

typedef struct ycore_apple_display_caps {
    uint32_t struct_size;
    int32_t eligible_for_hdr;
    int32_t hdr_mode_mask;
    int32_t supports_dolby_vision;
    int32_t supports_dolby_atmos;
    float potential_edr_headroom;
    float current_edr_headroom;
} ycore_apple_display_caps_t;

typedef struct ycore_apple_hdr_preferences {
    int32_t hdr_enabled;
    int32_t dolby_vision_enabled;
    int32_t spatial_audio_enabled;
} ycore_apple_hdr_preferences_t;

/* Query current macOS or iOS system EDR headroom, HDR eligibility, Dolby Vision & Atmos support. */
YCORE_API int32_t ycore_apple_query_display_caps(ycore_apple_display_caps_t *out_caps);

/* iOS C/ObjC++ YCore playback entry points (backed by AVFoundation / AVKit / AVAudioSession). */
#if defined(__APPLE__)
YCORE_API int32_t ycore_ios_set_hdr_preferences(
    int32_t hdr_enabled,
    int32_t dolby_vision_enabled,
    int32_t spatial_audio_enabled);
YCORE_API int32_t ycore_ios_open(
    const char *uri,
    const char *headers_json,
    const char *title,
    int64_t start_position_ms);
YCORE_API int32_t ycore_ios_play(void);
YCORE_API int32_t ycore_ios_pause(void);
YCORE_API int32_t ycore_ios_seek(int64_t position_ms);
YCORE_API int32_t ycore_ios_set_speed(float speed);
YCORE_API int32_t ycore_ios_set_volume(float volume, int32_t muted);
YCORE_API int32_t ycore_ios_get_state(ycore_state_t *out_state);
YCORE_API void *ycore_ios_copy_player_handle(void); /* Retained AVPlayer* (CFBridgingRetain) for AVPlayerViewController */
YCORE_API void ycore_ios_close(void);
#endif

#ifdef __cplusplus
}
#endif

#endif
