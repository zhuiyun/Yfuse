#import <AppKit/AppKit.h>
#import <AVKit/AVKit.h>
#import <AVFoundation/AVFoundation.h>
#import <Security/Security.h>
#include <jni.h>
#include <cmath>
#include <cstring>
#include "ycore/ycore.h"
#include "ycore/ycore_apple.h"
#include "apple_hdr_dolby.h"
#ifdef YCORE_MAC_FFMPEG
#include "mac_ffmpeg_player.h"
#endif

static void onMain(dispatch_block_t action) {
    if (NSThread.isMainThread) action();
    else dispatch_sync(dispatch_get_main_queue(), action);
}

// ComposeWindow exposes its NSWindow handle. Resolve only a live, matching window
// on the AppKit thread, leaving the movie window and other panels independent.
static NSWindow *composeWindow(jlong handle) {
    for (NSWindow *window in NSApp.windows) {
        if (reinterpret_cast<jlong>((__bridge void *)window) == handle) return window;
    }
    return nil;
}

extern "C" JNIEXPORT jint JNICALL Java_com_yfuse_macos_MacNative_styleTitleBar(
    JNIEnv *, jobject, jlong handle, jboolean dark) {
    __block jint inset = -1;
    onMain(^{
        NSWindow *window = composeWindow(handle);
        if (!window) return;
        window.appearance = [NSAppearance appearanceNamed:dark ? NSAppearanceNameDarkAqua : NSAppearanceNameAqua];
        window.titlebarSeparatorStyle = NSTitlebarSeparatorStyleNone;
        inset = static_cast<jint>(std::ceil(NSHeight(window.frame) - NSMaxY(window.contentLayoutRect)));
    });
    return inset;
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_yfuse_macos_MacNative_titleBarMatches(
    JNIEnv *, jobject, jlong handle, jboolean dark) {
    __block bool matches = false;
    onMain(^{
        NSWindow *window = composeWindow(handle);
        NSAppearanceName appearance = [window.effectiveAppearance bestMatchFromAppearancesWithNames:
            @[NSAppearanceNameAqua, NSAppearanceNameDarkAqua]];
        matches = [appearance isEqualToString:dark ? NSAppearanceNameDarkAqua : NSAppearanceNameAqua]
            && (window.styleMask & NSWindowStyleMaskFullSizeContentView) && window.titlebarAppearsTransparent
            && window.titlebarSeparatorStyle == NSTitlebarSeparatorStyleNone && window.movable
            && window.titleVisibility == NSWindowTitleVisible;
    });
    return matches ? JNI_TRUE : JNI_FALSE;
}

static NSString *text(JNIEnv *env, jstring value) {
    if (!value) return @"";
    const jchar *data = env->GetStringChars(value, nullptr);
    if (!data) return nil;
    NSString *s = [NSString stringWithCharacters:data length:env->GetStringLength(value)];
    env->ReleaseStringChars(value, data);
    return s;
}

@interface YFMovie : NSObject <NSWindowDelegate>
@property(nonatomic, strong) NSWindow *window;
@property(nonatomic, strong) AVPlayerView *view;
@property(nonatomic, strong) AVPlayer *player;
@property(nonatomic, strong) AVPlayerItemVideoOutput *probe;
@property(nonatomic, strong) id endObserver;
@property(nonatomic, copy) NSString *title;
@property(nonatomic) BOOL closed, ended, seenFrame;
@property(nonatomic) ycore_session_t *session;
@property(nonatomic) ycore_apple_display_caps_t displayCaps;
@property(nonatomic) ycore_apple_hdr_preferences_t hdrPrefs;
@end

@implementation YFMovie
- (void)windowWillClose:(NSNotification *)note {
    (void)note;
    self.closed = YES;
    [self.player pause];
}
- (void)changeSpeed:(NSPopUpButton *)button {
    ycore_session_set_speed(self.session, button.selectedItem.tag / 100.f);
}
- (void)showMovie:(NSURL *)url headers:(NSDictionary<NSString *, NSString *> *)headers start:(int64_t)start {
    ycore_apple_display_caps_t caps = {};
    caps.struct_size = sizeof(caps);
    ycore_apple_query_display_caps(&caps);
    self.displayCaps = caps;

    NSDictionary *options = headers.count > 0 ? @{@"AVURLAssetHTTPHeaderFieldsKey": headers} : nil;
    AVURLAsset *asset = [AVURLAsset URLAssetWithURL:url options:options];
    AVPlayerItem *item = [AVPlayerItem playerItemWithAsset:asset];
    self.probe = ycore_apple_create_frame_probe(&caps);
    if (self.probe) [item addOutput:self.probe];
    self.player = [AVPlayer playerWithPlayerItem:item];
    const ycore_apple_hdr_preferences_t prefs = self.hdrPrefs;
    ycore_apple_configure_player_item(self.player, item, &prefs);

    self.view = [[AVPlayerView alloc] initWithFrame:NSMakeRect(0, 0, 960, 540)];
    self.view.controlsStyle = AVPlayerViewControlsStyleFloating;
    self.view.showsFullScreenToggleButton = YES;
    self.view.allowsPictureInPicturePlayback = YES;
    self.view.player = self.player;

    self.window = [[NSWindow alloc] initWithContentRect:self.view.bounds
        styleMask:NSWindowStyleMaskTitled | NSWindowStyleMaskClosable | NSWindowStyleMaskResizable |
        NSWindowStyleMaskMiniaturizable backing:NSBackingStoreBuffered defer:NO];
    self.window.releasedWhenClosed = NO;
    self.window.delegate = self;
    self.window.title = self.title;
    // Allow extended dynamic range (EDR) composition on ProMotion / XDR / external HDR displays.
    self.window.colorSpace = [NSColorSpace extendedSRGBColorSpace];
    self.window.contentView = self.view;
    self.window.contentMinSize = NSMakeSize(440, 250);
    self.window.collectionBehavior = NSWindowCollectionBehaviorFullScreenPrimary;

    NSPopUpButton *rates = [[NSPopUpButton alloc] initWithFrame:NSMakeRect(0, 0, 92, 26) pullsDown:NO];
    for (NSNumber *rate in @[@50, @75, @100, @125, @150, @175, @200]) {
        [rates addItemWithTitle:[NSString stringWithFormat:@"%g×", rate.doubleValue / 100]];
        rates.lastItem.tag = rate.integerValue;
    }
    [rates selectItemWithTag:100];
    rates.target = self;
    rates.action = @selector(changeSpeed:);
    NSTitlebarAccessoryViewController *accessory = [NSTitlebarAccessoryViewController new];
    accessory.view = rates;
    accessory.layoutAttribute = NSLayoutAttributeRight;
    [self.window addTitlebarAccessoryViewController:accessory];
    [self.window center];
    [self.window makeKeyAndOrderFront:nil];

    __weak YFMovie *weakSelf = self;
    self.endObserver = [NSNotificationCenter.defaultCenter
        addObserverForName:AVPlayerItemDidPlayToEndTimeNotification object:item
        queue:NSOperationQueue.mainQueue usingBlock:^(NSNotification *note) {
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
    if (self.endObserver) [NSNotificationCenter.defaultCenter removeObserver:self.endObserver];
    self.endObserver = nil;
    [self.player pause];
    if (self.probe && self.player.currentItem) {
        [self.player.currentItem removeOutput:self.probe];
    }
    self.probe = nil;
    self.view.player = nil;
    [self.player replaceCurrentItemWithPlayerItem:nil];
    self.window.delegate = nil;
    if (!self.closed) [self.window close];
    self.closed = YES;
}
@end

// Single active video. All YCore session access and AppKit callbacks run on the main queue.
static YFMovie *movie;
#ifdef YCORE_MAC_FFMPEG
static ycore_mac_ffmpeg_player_t *ffMovie = nullptr;
static ycore_session_t *ffSession = nullptr;
#endif
static ycore_apple_hdr_preferences_t macHdrPrefs = {1, 1, 1};
static NSString *lastFailureReason = @"";

#ifndef YCORE_MAC_FFMPEG
static YFMovie *owner(void *ctx) { return (__bridge YFMovie *)ctx; }
static int32_t openMovie(void *ctx, const ycore_media_request_t *req) {
    NSURL *url = [NSURL URLWithString:[NSString stringWithUTF8String:req->uri]];
    if (!url) return YCORE_ERROR_INVALID_ARGUMENT;
    [owner(ctx) showMovie:url headers:ycore_apple_parse_headers_json(req->headers_json) start:req->start_position_ms];
    return YCORE_OK;
}
static int32_t startMovie(void *ctx) { [owner(ctx).player play]; return YCORE_OK; }
static int32_t pauseMovie(void *ctx) { [owner(ctx).player pause]; return YCORE_OK; }
static int32_t speedMovie(void *ctx, float speed) {
    AVPlayer *player = owner(ctx).player;
    player.defaultRate = speed;
    if (player.rate != 0) player.rate = speed;
    return YCORE_OK;
}
static int32_t seekMovie(void *ctx, int64_t ms) {
    [owner(ctx).player seekToTime:CMTimeMake(ms, 1000) toleranceBefore:kCMTimeZero toleranceAfter:kCMTimeZero];
    return YCORE_OK;
}
static int32_t pollMovie(void *ctx, ycore_state_t *s) {
    YFMovie *m = owner(ctx);
    AVPlayerItem *item = m.player.currentItem;
    CMTime now = m.player.currentTime;
    if (!m.seenFrame && m.probe && [m.probe hasNewPixelBufferForItemTime:now]) {
        CVPixelBufferRef frame = [m.probe copyPixelBufferForItemTime:now itemTimeForDisplay:nullptr];
        if (frame) {
            CVPixelBufferRelease(frame);
            m.seenFrame = YES;
            // Remove frame probe immediately so AVPlayerView renders via native hardware EDR/Dolby path.
            [item removeOutput:m.probe];
            m.probe = nil;
        }
    }
    ycore_apple_display_caps_t caps = {};
    caps.struct_size = sizeof(caps);
    ycore_apple_query_display_caps(&caps);
    if (m.window.screen) {
        caps.potential_edr_headroom = static_cast<float>(m.window.screen.maximumPotentialExtendedDynamicRangeColorComponentValue);
        caps.current_edr_headroom = static_cast<float>(m.window.screen.maximumExtendedDynamicRangeColorComponentValue);
        if (caps.eligible_for_hdr && caps.potential_edr_headroom > 1.01f) {
            caps.supports_dolby_vision = 1;
        }
    }
    m.displayCaps = caps;
    const ycore_apple_hdr_preferences_t prefs = m.hdrPrefs;
    ycore_apple_populate_media_state(m.player, item, m.seenFrame, m.ended, &caps, &prefs, s);
    return YCORE_OK;
}
static void closeMovie(void *ctx) { [owner(ctx) shutdown]; }
#endif

#ifdef YCORE_MAC_FFMPEG
static int32_t ffOpen(void *ctx, const ycore_media_request_t *req) {
    return ycore_mac_ffmpeg_open(static_cast<ycore_mac_ffmpeg_player_t *>(ctx), req);
}
static int32_t ffPlay(void *ctx) { return ycore_mac_ffmpeg_play(static_cast<ycore_mac_ffmpeg_player_t *>(ctx)); }
static int32_t ffPause(void *ctx) { return ycore_mac_ffmpeg_pause(static_cast<ycore_mac_ffmpeg_player_t *>(ctx)); }
static int32_t ffSeek(void *ctx, int64_t ms) { return ycore_mac_ffmpeg_seek(static_cast<ycore_mac_ffmpeg_player_t *>(ctx), ms); }
static int32_t ffSpeed(void *ctx, float speed) { return ycore_mac_ffmpeg_set_speed(static_cast<ycore_mac_ffmpeg_player_t *>(ctx), speed); }
static int32_t ffPoll(void *ctx, ycore_state_t *s) { return ycore_mac_ffmpeg_poll(static_cast<ycore_mac_ffmpeg_player_t *>(ctx), s); }
static void ffClose(void *ctx) { ycore_mac_ffmpeg_close(static_cast<ycore_mac_ffmpeg_player_t *>(ctx)); }
#endif

static void releaseMovie() {
    if (movie) ycore_session_destroy(movie.session);
    movie = nil;
#ifdef YCORE_MAC_FFMPEG
    if (ffSession) {
        ycore_session_destroy(ffSession);
        ffSession = nullptr;
    }
    if (ffMovie) {
        ycore_mac_ffmpeg_destroy(ffMovie);
        ffMovie = nullptr;
    }
#endif
}

extern "C" JNIEXPORT jlongArray JNICALL Java_com_yfuse_macos_MacNative_displayCaps(JNIEnv *env, jobject) {
    __block ycore_apple_display_caps_t caps = {};
    caps.struct_size = sizeof(caps);
    onMain(^{ ycore_apple_query_display_caps(&caps); });
    jlong values[] = {
        caps.eligible_for_hdr,
        caps.supports_dolby_vision,
        caps.supports_dolby_atmos,
        static_cast<jlong>(std::llround(caps.potential_edr_headroom * 100.0)),
        static_cast<jlong>(std::llround(caps.current_edr_headroom * 100.0)),
        caps.hdr_mode_mask
    };
    jlongArray result = env->NewLongArray(6);
    if (result) env->SetLongArrayRegion(result, 0, 6, values);
    return result;
}

extern "C" JNIEXPORT void JNICALL Java_com_yfuse_macos_MacNative_setHdrPreferences(
    JNIEnv *, jobject, jboolean hdrEnabled, jboolean dolbyVisionEnabled, jboolean spatialAudioEnabled) {
    onMain(^{
        macHdrPrefs.hdr_enabled = hdrEnabled ? 1 : 0;
        macHdrPrefs.dolby_vision_enabled = dolbyVisionEnabled ? 1 : 0;
        macHdrPrefs.spatial_audio_enabled = spatialAudioEnabled ? 1 : 0;
        if (movie) {
            movie.hdrPrefs = macHdrPrefs;
            ycore_apple_configure_player_item(movie.player, movie.player.currentItem, &macHdrPrefs);
        }
#ifdef YCORE_MAC_FFMPEG
        if (ffMovie) {
            ycore_mac_ffmpeg_set_hdr_prefs(ffMovie, &macHdrPrefs);
        }
#endif
    });
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_yfuse_macos_MacNative_open(
    JNIEnv *env, jobject, jstring uri, jstring title, jlong start) {
    @autoreleasepool {
        NSString *url = text(env, uri);
        NSString *name = text(env, title);
        __block bool success = false;
        onMain(^{
            releaseMovie();
            lastFailureReason = @"";
#ifdef YCORE_MAC_FFMPEG
            ffSession = ycore_session_create();
            ffMovie = ycore_mac_ffmpeg_create(ffSession, name.UTF8String, &macHdrPrefs);
            ycore_capabilities_t engineCaps =
                YCORE_CAP_REMOTE_URL | YCORE_CAP_REQUEST_HEADERS |
                YCORE_CAP_HARDWARE_VIDEO | YCORE_CAP_CUSTOM_DEMUX | YCORE_CAP_NATIVE_WINDOW;
            ycore_engine_registration_t engine = {};
            engine.struct_size = sizeof(engine);
            engine.abi_version = YCORE_ABI_VERSION;
            engine.name = "YCore macOS FFmpeg";
            engine.route = YCORE_ROUTE_NATIVE_DIRECT;
            engine.capabilities = engineCaps;
            engine.context = ffMovie;
            engine.vtable.struct_size = sizeof(engine.vtable);
            engine.vtable.abi_version = YCORE_ABI_VERSION;
            engine.vtable.open = ffOpen;
            engine.vtable.play = ffPlay;
            engine.vtable.pause = ffPause;
            engine.vtable.seek_to = ffSeek;
            engine.vtable.set_speed = ffSpeed;
            engine.vtable.poll_state = ffPoll;
            engine.vtable.close = ffClose;
            success = ycore_session_register_engine(ffSession, &engine) == YCORE_OK &&
                ycore_session_open_values(ffSession, "media", url.UTF8String, "", "", "desktop",
                    start, 1, YCORE_CAP_NATIVE_WINDOW) == YCORE_OK;
            if (!success) releaseMovie();
#else
            movie = [YFMovie new];
            movie.session = ycore_session_create();
            movie.title = name;
            movie.hdrPrefs = macHdrPrefs;

            ycore_apple_display_caps_t caps = {};
            caps.struct_size = sizeof(caps);
            ycore_apple_query_display_caps(&caps);
            ycore_capabilities_t engineCaps =
                YCORE_CAP_REMOTE_URL | YCORE_CAP_REQUEST_HEADERS |
                YCORE_CAP_HARDWARE_VIDEO | YCORE_CAP_NATIVE_WINDOW;
            if (caps.eligible_for_hdr && macHdrPrefs.hdr_enabled) engineCaps |= YCORE_CAP_HDR_OUTPUT;
            if (caps.supports_dolby_vision && macHdrPrefs.dolby_vision_enabled) engineCaps |= YCORE_CAP_DOLBY_VISION_OUTPUT;
            if (caps.supports_dolby_atmos && macHdrPrefs.spatial_audio_enabled) engineCaps |= YCORE_CAP_ENCODED_AUDIO_OUTPUT;

            ycore_engine_registration_t engine = {};
            engine.struct_size = sizeof(engine);
            engine.abi_version = YCORE_ABI_VERSION;
            engine.name = "YCore macOS";
            engine.route = YCORE_ROUTE_SYSTEM;
            engine.capabilities = engineCaps;
            engine.context = (__bridge void *)movie;
            engine.vtable.struct_size = sizeof(engine.vtable);
            engine.vtable.abi_version = YCORE_ABI_VERSION;
            engine.vtable.open = openMovie;
            engine.vtable.play = startMovie;
            engine.vtable.pause = pauseMovie;
            engine.vtable.seek_to = seekMovie;
            engine.vtable.set_speed = speedMovie;
            engine.vtable.poll_state = pollMovie;
            engine.vtable.close = closeMovie;
            success = ycore_session_register_engine(movie.session, &engine) == YCORE_OK &&
                ycore_session_open_values(movie.session, "media", url.UTF8String, "", "", "desktop",
                    start, 1, YCORE_CAP_NATIVE_WINDOW) == YCORE_OK;
            if (!success) releaseMovie();
#endif
        });
        return success;
    }
}

extern "C" JNIEXPORT jlongArray JNICALL Java_com_yfuse_macos_MacNative_state(JNIEnv *env, jobject) {
    __block ycore_state_t state = {};
    __block bool closed = false;
    onMain(^{
#ifdef YCORE_MAC_FFMPEG
        closed = !ffMovie || ycore_mac_ffmpeg_is_closed(ffMovie);
        if (ffSession && ffMovie) {
            state.struct_size = sizeof(state);
            state.abi_version = YCORE_ABI_VERSION;
            ycore_session_tick(ffSession);
            ycore_session_get_state(ffSession, &state);
            if (state.reason[0] != '\0') {
                NSString *parsed = [NSString stringWithUTF8String:state.reason];
                lastFailureReason = parsed != nil ? parsed : @"";
            }
        }
#else
        closed = !movie || movie.closed;
        if (movie) {
            state.struct_size = sizeof(state);
            state.abi_version = YCORE_ABI_VERSION;
            ycore_session_tick(movie.session);
            ycore_session_get_state(movie.session, &state);
            if (state.reason[0] != '\0') {
                NSString *parsed = [NSString stringWithUTF8String:state.reason];
                lastFailureReason = parsed != nil ? parsed : @"";
            }
        }
#endif
    });
    jlong values[] = {
        closed ? -1 : state.phase,
        state.position_ms,
        state.duration_ms,
        state.playing,
        state.buffering,
        state.video_output_verified,
        state.audio_output_verified,
        state.dolby_vision_output_verified,
        state.dolby_atmos_output_verified
    };
    jlongArray result = env->NewLongArray(9);
    if (result) env->SetLongArrayRegion(result, 0, 9, values);
    return result;
}

extern "C" JNIEXPORT jstring JNICALL Java_com_yfuse_macos_MacNative_diagnostics(JNIEnv *env, jobject) {
    @autoreleasepool {
        __block NSString *summary = @"";
        onMain(^{
            ycore_session_t *activeSession = movie ? movie.session : nullptr;
#ifdef YCORE_MAC_FFMPEG
            if (!activeSession) activeSession = ffSession;
#endif
            if (!activeSession) return;
            ycore_state_t state = {};
            state.struct_size = sizeof(state);
            state.abi_version = YCORE_ABI_VERSION;
            if (ycore_session_get_state(activeSession, &state) == YCORE_OK) {
                summary = [NSString stringWithFormat:@"%s | %s", state.decoder, state.renderer];
            }
        });
        NSData *utf16 = [summary dataUsingEncoding:NSUTF16LittleEndianStringEncoding];
        return env->NewString((const jchar *)utf16.bytes, (jsize)(utf16.length / 2));
    }
}

extern "C" JNIEXPORT jstring JNICALL Java_com_yfuse_macos_MacNative_lastError(JNIEnv *env, jobject) {
    @autoreleasepool {
        __block NSString *reason = @"";
        onMain(^{
            reason = lastFailureReason != nil ? lastFailureReason : @"";
        });
        NSData *utf16 = [reason dataUsingEncoding:NSUTF16LittleEndianStringEncoding];
        return env->NewString((const jchar *)utf16.bytes, (jsize)(utf16.length / 2));
    }
}

extern "C" JNIEXPORT void JNICALL Java_com_yfuse_macos_MacNative_seek(JNIEnv *, jobject, jlong ms) {
    onMain(^{
        if (movie) ycore_session_seek_to(movie.session, ms);
#ifdef YCORE_MAC_FFMPEG
        if (ffSession) ycore_session_seek_to(ffSession, ms);
#endif
    });
}
extern "C" JNIEXPORT void JNICALL Java_com_yfuse_macos_MacNative_setPaused(JNIEnv *, jobject, jboolean paused) {
    onMain(^{
        ycore_session_t *active = movie ? movie.session : nullptr;
#ifdef YCORE_MAC_FFMPEG
        if (!active) active = ffSession;
#endif
        if (!active) return;
        if (paused) ycore_session_pause(active);
        else ycore_session_play(active);
    });
}
extern "C" JNIEXPORT void JNICALL Java_com_yfuse_macos_MacNative_setSpeed(JNIEnv *, jobject, jfloat speed) {
    onMain(^{
        if (speed < 0.25f || speed > 4.0f) return;
        if (movie) ycore_session_set_speed(movie.session, speed);
#ifdef YCORE_MAC_FFMPEG
        if (ffSession) ycore_session_set_speed(ffSession, speed);
#endif
    });
}
extern "C" JNIEXPORT void JNICALL Java_com_yfuse_macos_MacNative_setVolume(
    JNIEnv *, jobject, jfloat volume, jboolean muted) {
    onMain(^{
        float clamped = volume < 0.0f ? 0.0f : (volume > 1.0f ? 1.0f : volume);
        if (movie && movie.player) {
            movie.player.volume = clamped;
            movie.player.muted = muted ? YES : NO;
        }
#ifdef YCORE_MAC_FFMPEG
        if (ffMovie) {
            ycore_mac_ffmpeg_set_volume(ffMovie, clamped, muted ? true : false);
        }
#endif
    });
}
extern "C" JNIEXPORT void JNICALL Java_com_yfuse_macos_MacNative_close(JNIEnv *, jobject) {
    onMain(^{ releaseMovie(); });
}

// Missing items are distinct from a locked or inaccessible keychain.
extern "C" JNIEXPORT jstring JNICALL Java_com_yfuse_macos_MacNative_secret(
    JNIEnv *env, jobject, jint op, jstring account, jstring value) {
    @autoreleasepool {
        NSDictionary *key = @{(__bridge id)kSecClass:(__bridge id)kSecClassGenericPassword,
            (__bridge id)kSecAttrService:@"com.yfuse.desktop", (__bridge id)kSecAttrAccount:text(env, account)};
        OSStatus status = errSecParam;
        if (op == 0) {
            NSMutableDictionary *query = key.mutableCopy;
            query[(__bridge id)kSecReturnData] = @YES;
            CFTypeRef raw = nullptr;
            status = SecItemCopyMatching((__bridge CFDictionaryRef)query, &raw);
            if (status == errSecItemNotFound) return nullptr;
            if (status == errSecSuccess) {
                NSData *data = CFBridgingRelease(raw);
                NSString *str = [[NSString alloc] initWithData:data encoding:NSUTF8StringEncoding];
                if (str) {
                    NSData *utf16 = [str dataUsingEncoding:NSUTF16LittleEndianStringEncoding];
                    return env->NewString((const jchar *)utf16.bytes, (jsize)(utf16.length / 2));
                }
                status = errSecDecode;
            }
        } else if (op == 1 && value) {
            NSData *data = [text(env, value) dataUsingEncoding:NSUTF8StringEncoding];
            NSDictionary *attrs = @{(__bridge id)kSecValueData:data};
            status = SecItemUpdate((__bridge CFDictionaryRef)key, (__bridge CFDictionaryRef)attrs);
            if (status == errSecItemNotFound) {
                NSMutableDictionary *item = key.mutableCopy;
                [item addEntriesFromDictionary:attrs];
                status = SecItemAdd((__bridge CFDictionaryRef)item, nullptr);
            }
        } else if (op == 2) {
            status = SecItemDelete((__bridge CFDictionaryRef)key);
            if (status == errSecItemNotFound) return nullptr;
        }
        if (status != errSecSuccess) env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), "Keychain access failed");
        return nullptr;
    }
}
