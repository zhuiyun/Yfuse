#ifndef YFUSE_MAC_FFMPEG_PLAYER_H
#define YFUSE_MAC_FFMPEG_PLAYER_H

#import <Foundation/Foundation.h>
#include "ycore/ycore.h"
#include "ycore/ycore_apple.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct ycore_mac_ffmpeg_player ycore_mac_ffmpeg_player_t;

ycore_mac_ffmpeg_player_t *ycore_mac_ffmpeg_create(
    ycore_session_t *session,
    const char *title,
    const ycore_apple_hdr_preferences_t *prefs);

int32_t ycore_mac_ffmpeg_open(
    ycore_mac_ffmpeg_player_t *player,
    const ycore_media_request_t *req);

int32_t ycore_mac_ffmpeg_play(ycore_mac_ffmpeg_player_t *player);
int32_t ycore_mac_ffmpeg_pause(ycore_mac_ffmpeg_player_t *player);
int32_t ycore_mac_ffmpeg_seek(ycore_mac_ffmpeg_player_t *player, int64_t position_ms);
int32_t ycore_mac_ffmpeg_set_speed(ycore_mac_ffmpeg_player_t *player, float speed);
void ycore_mac_ffmpeg_set_volume(ycore_mac_ffmpeg_player_t *player, float volume, bool muted);
void ycore_mac_ffmpeg_set_hdr_prefs(ycore_mac_ffmpeg_player_t *player, const ycore_apple_hdr_preferences_t *prefs);
int32_t ycore_mac_ffmpeg_poll(ycore_mac_ffmpeg_player_t *player, ycore_state_t *out_state);
bool ycore_mac_ffmpeg_is_closed(const ycore_mac_ffmpeg_player_t *player);
void ycore_mac_ffmpeg_close(ycore_mac_ffmpeg_player_t *player);
void ycore_mac_ffmpeg_destroy(ycore_mac_ffmpeg_player_t *player);

#ifdef __cplusplus
}
#endif

#endif
