#ifndef YFUSE_APPLE_HDR_DOLBY_INTERNAL_H
#define YFUSE_APPLE_HDR_DOLBY_INTERNAL_H

#import <AVFoundation/AVFoundation.h>
#import <CoreMedia/CoreMedia.h>
#include "ycore/ycore_apple.h"

#ifdef __cplusplus
extern "C" {
#endif

NSDictionary<NSString *, NSString *> *ycore_apple_parse_headers_json(const char *headers_json);
int32_t ycore_apple_classify_av_error(NSError *error);

void ycore_apple_configure_audio_session_for_playback(BOOL spatial_audio_enabled);
void ycore_apple_configure_player_item(
    AVPlayer *player,
    AVPlayerItem *item,
    const ycore_apple_hdr_preferences_t *prefs);

/* Creates a 10-bit-safe video output probe (avoids forcing 8-bit SDR conversion on EDR/Dolby displays). */
AVPlayerItemVideoOutput *ycore_apple_create_frame_probe(const ycore_apple_display_caps_t *caps);

void ycore_apple_populate_media_state(
    AVPlayer *player,
    AVPlayerItem *item,
    BOOL seen_frame,
    BOOL ended,
    const ycore_apple_display_caps_t *caps,
    const ycore_apple_hdr_preferences_t *prefs,
    ycore_state_t *out_state);

#ifdef __cplusplus
}
#endif

#endif
