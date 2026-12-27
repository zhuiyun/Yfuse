#import <AVFoundation/AVFoundation.h>
#import <AVKit/AVKit.h>
#import <UIKit/UIKit.h>
#include <cstring>
#include "ycore/ycore_apple.h"
#include "apple_hdr_dolby.h"

static void runOnMain(dispatch_block_t action) {
    if (NSThread.isMainThread) action();
    else dispatch_sync(dispatch_get_main_queue(), action);
}

@interface YFIosMovie : NSObject
@property(nonatomic, strong) AVPlayer *player;
@property(nonatomic, strong) AVPlayerItemVideoOutput *probe;
@property(nonatomic, strong) id endObserver;
@property(nonatomic, copy) NSString *title;
@property(nonatomic) BOOL ended, seenFrame;
@property(nonatomic) ycore_session_t *session;
@property(nonatomic) ycore_apple_display_caps_t displayCaps;
@property(nonatomic) ycore_apple_hdr_preferences_t hdrPrefs;
@end

@implementation YFIosMovie
- (void)openUrl:(NSURL *)url headers:(NSDictionary<NSString *, NSString *> *)headers start:(int64_t)start {
    ycore_apple_display_caps_t caps = {};
    caps.struct_size = sizeof(caps);
    ycore_apple_query_display_caps(&caps);
    self.displayCaps = caps;

    ycore_apple_configure_audio_session_for_playback(self.hdrPrefs.spatial_audio_enabled != 0);

    NSDictionary *options = headers.count > 0 ? @{@"AVURLAssetHTTPHeaderFieldsKey": headers} : nil;
    AVURLAsset *asset = [AVURLAsset URLAssetWithURL:url options:options];
    AVPlayerItem *item = [AVPlayerItem playerItemWithAsset:asset];
    self.probe = ycore_apple_create_frame_probe(&caps);
    if (self.probe) [item addOutput:self.probe];
    self.player = [AVPlayer playerWithPlayerItem:item];
    const ycore_apple_hdr_preferences_t prefs = self.hdrPrefs;
    ycore_apple_configure_player_item(self.player, item, &prefs);

    __weak YFIosMovie *weakSelf = self;
    self.endObserver = [NSNotificationCenter.defaultCenter
        addObserverForName:AVPlayerItemDidPlayToEndTimeNotification
                    object:item
                     queue:NSOperationQueue.mainQueue
                usingBlock:^(NSNotification *note) {
                    (void)note;
                    weakSelf.ended = YES;
                }];
    if (start > 0) {
        [self.player seekToTime:CMTimeMake(start, 1000)
                toleranceBefore:kCMTimeZero
                 toleranceAfter:kCMTimeZero];
    }
}

- (void)shutdown {
    if (self.endObserver) {
        [NSNotificationCenter.defaultCenter removeObserver:self.endObserver];
        self.endObserver = nil;
    }
    [self.player pause];
    if (self.probe && self.player.currentItem) {
        [self.player.currentItem removeOutput:self.probe];
    }
    self.probe = nil;
    [self.player replaceCurrentItemWithPlayerItem:nil];
    self.player = nil;
}
@end

namespace {
YFIosMovie *iosMovie = nil;
ycore_apple_hdr_preferences_t iosPrefs = {1, 1, 1};

YFIosMovie *iosOwner(void *ctx) { return (__bridge YFIosMovie *)ctx; }

int32_t iosOpenBackend(void *ctx, const ycore_media_request_t *req) {
    NSURL *url = [NSURL URLWithString:[NSString stringWithUTF8String:req->uri]];
    if (!url) return YCORE_ERROR_INVALID_ARGUMENT;
    [iosOwner(ctx) openUrl:url headers:ycore_apple_parse_headers_json(req->headers_json) start:req->start_position_ms];
    return YCORE_OK;
}
int32_t iosPlayBackend(void *ctx) { [iosOwner(ctx).player play]; return YCORE_OK; }
int32_t iosPauseBackend(void *ctx) { [iosOwner(ctx).player pause]; return YCORE_OK; }
int32_t iosSeekBackend(void *ctx, int64_t ms) {
    [iosOwner(ctx).player seekToTime:CMTimeMake(ms, 1000) toleranceBefore:kCMTimeZero toleranceAfter:kCMTimeZero];
    return YCORE_OK;
}
int32_t iosSpeedBackend(void *ctx, float speed) {
    AVPlayer *p = iosOwner(ctx).player;
    p.defaultRate = speed;
    if (p.rate != 0) p.rate = speed;
    return YCORE_OK;
}
int32_t iosPollBackend(void *ctx, ycore_state_t *state) {
    YFIosMovie *m = iosOwner(ctx);
    AVPlayerItem *item = m.player.currentItem;
    CMTime now = m.player.currentTime;
    if (!m.seenFrame && m.probe && [m.probe hasNewPixelBufferForItemTime:now]) {
        CVPixelBufferRef frame = [m.probe copyPixelBufferForItemTime:now itemTimeForDisplay:nullptr];
        if (frame) {
            CVPixelBufferRelease(frame);
            m.seenFrame = YES;
            // Detach video output immediately so AVPlayerLayer runs on Apple's pure hardware EDR/Dolby path.
            [item removeOutput:m.probe];
            m.probe = nil;
        }
    }
    ycore_apple_display_caps_t caps = {};
    caps.struct_size = sizeof(caps);
    ycore_apple_query_display_caps(&caps);
    m.displayCaps = caps;
    const ycore_apple_hdr_preferences_t prefs = m.hdrPrefs;
    ycore_apple_populate_media_state(m.player, item, m.seenFrame, m.ended, &caps, &prefs, state);
    return YCORE_OK;
}
void iosCloseBackend(void *ctx) { [iosOwner(ctx) shutdown]; }

void releaseIosMovie() {
    if (iosMovie) {
        ycore_session_destroy(iosMovie.session);
        iosMovie = nil;
    }
}
} // namespace

extern "C" int32_t ycore_ios_set_hdr_preferences(
    int32_t hdr_enabled,
    int32_t dolby_vision_enabled,
    int32_t spatial_audio_enabled) {
    runOnMain(^{
        iosPrefs.hdr_enabled = hdr_enabled ? 1 : 0;
        iosPrefs.dolby_vision_enabled = dolby_vision_enabled ? 1 : 0;
        iosPrefs.spatial_audio_enabled = spatial_audio_enabled ? 1 : 0;
        if (iosMovie) {
            iosMovie.hdrPrefs = iosPrefs;
            ycore_apple_configure_player_item(iosMovie.player, iosMovie.player.currentItem, &iosPrefs);
        }
    });
    return YCORE_OK;
}

extern "C" int32_t ycore_ios_open(
    const char *uri,
    const char *headers_json,
    const char *title,
    int64_t start_position_ms) {
    if (!uri || uri[0] == '\0') return YCORE_ERROR_INVALID_ARGUMENT;
    NSString *urlStr = [NSString stringWithUTF8String:uri];
    NSString *headersStr = headers_json ? [NSString stringWithUTF8String:headers_json] : @"";
    NSString *titleStr = title ? [NSString stringWithUTF8String:title] : @"";
    __block int32_t status = YCORE_ERROR_ENGINE_OPEN;
    runOnMain(^{
        releaseIosMovie();
        iosMovie = [YFIosMovie new];
        iosMovie.session = ycore_session_create();
        iosMovie.title = titleStr;
        iosMovie.hdrPrefs = iosPrefs;

        ycore_apple_display_caps_t caps = {};
        caps.struct_size = sizeof(caps);
        ycore_apple_query_display_caps(&caps);

        ycore_capabilities_t engineCaps =
            YCORE_CAP_REMOTE_URL | YCORE_CAP_REQUEST_HEADERS |
            YCORE_CAP_HARDWARE_VIDEO | YCORE_CAP_NATIVE_WINDOW;
        if (caps.eligible_for_hdr && iosPrefs.hdr_enabled) engineCaps |= YCORE_CAP_HDR_OUTPUT;
        if (caps.supports_dolby_vision && iosPrefs.dolby_vision_enabled) engineCaps |= YCORE_CAP_DOLBY_VISION_OUTPUT;
        if (caps.supports_dolby_atmos && iosPrefs.spatial_audio_enabled) engineCaps |= YCORE_CAP_ENCODED_AUDIO_OUTPUT;

        ycore_engine_registration_t engine = {};
        engine.struct_size = sizeof(engine);
        engine.abi_version = YCORE_ABI_VERSION;
        engine.name = "YCore iOS";
        engine.route = YCORE_ROUTE_SYSTEM;
        engine.capabilities = engineCaps;
        engine.context = (__bridge void *)iosMovie;
        engine.vtable.struct_size = sizeof(engine.vtable);
        engine.vtable.abi_version = YCORE_ABI_VERSION;
        engine.vtable.open = iosOpenBackend;
        engine.vtable.play = iosPlayBackend;
        engine.vtable.pause = iosPauseBackend;
        engine.vtable.seek_to = iosSeekBackend;
        engine.vtable.set_speed = iosSpeedBackend;
        engine.vtable.poll_state = iosPollBackend;
        engine.vtable.close = iosCloseBackend;

        status = ycore_session_register_engine(iosMovie.session, &engine);
        if (status == YCORE_OK) {
            status = ycore_session_open_values(
                iosMovie.session, "media", urlStr.UTF8String, "", headersStr.UTF8String,
                "ios", start_position_ms, 1, YCORE_CAP_NATIVE_WINDOW);
        }
        if (status != YCORE_OK) releaseIosMovie();
    });
    return status;
}

extern "C" int32_t ycore_ios_play(void) {
    __block int32_t rc = YCORE_ERROR_NOT_READY;
    runOnMain(^{ if (iosMovie) rc = ycore_session_play(iosMovie.session); });
    return rc;
}

extern "C" int32_t ycore_ios_pause(void) {
    __block int32_t rc = YCORE_ERROR_NOT_READY;
    runOnMain(^{ if (iosMovie) rc = ycore_session_pause(iosMovie.session); });
    return rc;
}

extern "C" int32_t ycore_ios_seek(int64_t position_ms) {
    __block int32_t rc = YCORE_ERROR_NOT_READY;
    runOnMain(^{ if (iosMovie) rc = ycore_session_seek_to(iosMovie.session, position_ms); });
    return rc;
}

extern "C" int32_t ycore_ios_set_speed(float speed) {
    __block int32_t rc = YCORE_ERROR_NOT_READY;
    runOnMain(^{ if (iosMovie) rc = ycore_session_set_speed(iosMovie.session, speed); });
    return rc;
}

extern "C" int32_t ycore_ios_set_volume(float volume, int32_t muted) {
    __block int32_t rc = YCORE_ERROR_NOT_READY;
    runOnMain(^{
        if (!iosMovie || !iosMovie.player) return;
        float clamped = volume < 0.0f ? 0.0f : (volume > 1.0f ? 1.0f : volume);
        iosMovie.player.volume = clamped;
        iosMovie.player.muted = muted ? YES : NO;
        rc = YCORE_OK;
    });
    return rc;
}

extern "C" int32_t ycore_ios_get_state(ycore_state_t *out_state) {
    if (!out_state) return YCORE_ERROR_INVALID_ARGUMENT;
    __block int32_t rc = YCORE_ERROR_NOT_READY;
    runOnMain(^{
        if (!iosMovie) return;
        out_state->struct_size = sizeof(*out_state);
        out_state->abi_version = YCORE_ABI_VERSION;
        ycore_session_tick(iosMovie.session);
        rc = ycore_session_get_state(iosMovie.session, out_state);
    });
    return rc;
}

extern "C" void *ycore_ios_copy_player_handle(void) {
    __block void *handle = nullptr;
    runOnMain(^{
        if (iosMovie && iosMovie.player) {
            handle = (__bridge_retained void *)iosMovie.player;
        }
    });
    return handle;
}

extern "C" void ycore_ios_close(void) {
    runOnMain(^{ releaseIosMovie(); });
}
