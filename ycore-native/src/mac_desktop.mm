#import <AppKit/AppKit.h>
#import <AVKit/AVKit.h>
#import <AVFoundation/AVFoundation.h>
#import <Security/Security.h>
#include <jni.h>
#include <cmath>
#include <cstring>
#include "ycore/ycore.h"

static void onMain(dispatch_block_t action) {
    if (NSThread.isMainThread) action();
    else dispatch_sync(dispatch_get_main_queue(), action);
}

static NSString *text(JNIEnv *env, jstring value) {
    if (!value) return @"";
    const jchar *data = env->GetStringChars(value, nullptr);
    if (!data) return nil;
    NSString *s = [NSString stringWithCharacters:data length:env->GetStringLength(value)];
    env->ReleaseStringChars(value, data);
    return s;
}

static int64_t millis(CMTime t) {
    double seconds = CMTimeGetSeconds(t);
    return std::isfinite(seconds) && seconds > 0 ? (int64_t)(seconds * 1000) : 0;
}

static NSDictionary<NSString *, NSString *> *parseHeaders(const char *headersJson) {
    if (!headersJson || headersJson[0] == '\0') return nil;
    NSData *data = [NSData dataWithBytes:headersJson length:std::strlen(headersJson)];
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

static int32_t classifyAvError(NSError *error) {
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

@interface YFMovie : NSObject <NSWindowDelegate>
@property(nonatomic, strong) NSWindow *window;
@property(nonatomic, strong) AVPlayerView *view;
@property(nonatomic, strong) AVPlayer *player;
@property(nonatomic, strong) AVPlayerItemVideoOutput *probe;
@property(nonatomic, strong) id endObserver;
@property(nonatomic, copy) NSString *title;
@property(nonatomic) BOOL closed, ended, seenFrame;
@property(nonatomic) ycore_session_t *session;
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
    NSDictionary *options = headers.count > 0 ? @{AVURLAssetHTTPHeaderFieldsKey: headers} : nil;
    AVURLAsset *asset = [AVURLAsset URLAssetWithURL:url options:options];
    AVPlayerItem *item = [AVPlayerItem playerItemWithAsset:asset];
    self.probe = [[AVPlayerItemVideoOutput alloc] initWithPixelBufferAttributes:nil];
    [item addOutput:self.probe];
    self.player = [AVPlayer playerWithPlayerItem:item];
    self.view = [[AVPlayerView alloc] initWithFrame:NSMakeRect(0, 0, 960, 540)];
    self.view.controlsStyle = AVPlayerViewControlsStyleFloating;
    self.view.showsFullScreenToggleButton = YES;
    self.view.player = self.player;
    self.window = [[NSWindow alloc] initWithContentRect:self.view.bounds
        styleMask:NSWindowStyleMaskTitled | NSWindowStyleMaskClosable | NSWindowStyleMaskResizable |
        NSWindowStyleMaskMiniaturizable backing:NSBackingStoreBuffered defer:NO];
    self.window.releasedWhenClosed = NO;
    self.window.delegate = self;
    self.window.title = self.title;
    self.window.contentView = self.view;
    self.window.contentMinSize = NSMakeSize(440, 250);
    self.window.collectionBehavior = NSWindowCollectionBehaviorFullScreenPrimary;
    NSPopUpButton *rates = [[NSPopUpButton alloc] initWithFrame:NSMakeRect(0,0,92,26) pullsDown:NO];
    for (NSNumber *rate in @[@50,@75,@100,@125,@150,@175,@200]) {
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
    if (start > 0) [self.player seekToTime:CMTimeMake(start, 1000)
        toleranceBefore:kCMTimeZero toleranceAfter:kCMTimeZero];
}
- (void)shutdown {
    if (self.endObserver) [NSNotificationCenter.defaultCenter removeObserver:self.endObserver];
    self.endObserver = nil;
    [self.player pause];
    self.view.player = nil;
    [self.player replaceCurrentItemWithPlayerItem:nil];
    self.window.delegate = nil;
    if (!self.closed) [self.window close];
    self.closed = YES;
}
@end

// Single active video. All YCore session access and AppKit callbacks run on the main queue.
static YFMovie *movie;
static YFMovie *owner(void *ctx) { return (__bridge YFMovie *)ctx; }
static int32_t openMovie(void *ctx, const ycore_media_request_t *req) {
    NSURL *url = [NSURL URLWithString:[NSString stringWithUTF8String:req->uri]];
    if (!url) return YCORE_ERROR_INVALID_ARGUMENT;
    [owner(ctx) showMovie:url headers:parseHeaders(req->headers_json) start:req->start_position_ms];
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
    if (!m.seenFrame && [m.probe hasNewPixelBufferForItemTime:now]) {
        CVPixelBufferRef frame = [m.probe copyPixelBufferForItemTime:now itemTimeForDisplay:nullptr];
        if (frame) {
            CVPixelBufferRelease(frame);
            m.seenFrame = YES;
            [item removeOutput:m.probe];
            m.probe = nil;
        }
    }
    int64_t buffered = 0;
    for (NSValue *rangeValue in item.loadedTimeRanges) {
        CMTimeRange range = rangeValue.CMTimeRangeValue;
        int64_t endMs = millis(CMTimeRangeGetEnd(range));
        if (endMs > buffered) buffered = endMs;
    }
    s->position_ms = millis(now);
    s->duration_ms = millis(item.duration);
    s->buffered_position_ms = buffered;
    s->speed = m.player.rate > 0 ? m.player.rate : (m.player.defaultRate > 0 ? m.player.defaultRate : 1.0f);
    s->playing = m.player.timeControlStatus == AVPlayerTimeControlStatusPlaying;
    s->buffering = m.player.timeControlStatus == AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate;
    s->video_output_verified = m.seenFrame;
    if (item.status == AVPlayerItemStatusFailed || m.player.status == AVPlayerStatusFailed) {
        NSError *err = item.error ?: m.player.error;
        s->phase = YCORE_PHASE_FAILED;
        s->failure_category = classifyAvError(err);
        if (err.localizedDescription.UTF8String) {
            std::strncpy(s->reason, err.localizedDescription.UTF8String, sizeof(s->reason) - 1);
            s->reason[sizeof(s->reason) - 1] = '\0';
        }
    } else if (m.ended) s->phase = YCORE_PHASE_ENDED;
    else s->phase = m.seenFrame ? YCORE_PHASE_READY : YCORE_PHASE_PREPARING;
    return YCORE_OK;
}
static void closeMovie(void *ctx) { [owner(ctx) shutdown]; }
static void releaseMovie() {
    if (movie) ycore_session_destroy(movie.session);
    movie = nil;
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_yfuse_macos_MacNative_open(
    JNIEnv *env, jobject, jstring uri, jstring title, jlong start) {
    @autoreleasepool {
        NSString *url = text(env, uri);
        NSString *name = text(env, title);
        __block bool success = false;
        onMain(^{
            releaseMovie();
            movie = [YFMovie new];
            movie.session = ycore_session_create();
            movie.title = name;
            ycore_engine_registration_t engine = {};
            engine.struct_size = sizeof(engine);
            engine.abi_version = YCORE_ABI_VERSION;
            engine.name = "YCore macOS";
            engine.route = YCORE_ROUTE_SYSTEM;
            engine.capabilities = YCORE_CAP_REMOTE_URL | YCORE_CAP_REQUEST_HEADERS |
                YCORE_CAP_HARDWARE_VIDEO | YCORE_CAP_NATIVE_WINDOW;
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
        });
        return success;
    }
}

extern "C" JNIEXPORT jlongArray JNICALL Java_com_yfuse_macos_MacNative_state(JNIEnv *env, jobject) {
    __block ycore_state_t state = {};
    __block bool closed = false;
    onMain(^{
        closed = !movie || movie.closed;
        if (movie) {
            state.struct_size = sizeof(state);
            state.abi_version = YCORE_ABI_VERSION;
            ycore_session_tick(movie.session);
            ycore_session_get_state(movie.session, &state);
        }
    });
    jlong values[] = {closed ? -1 : state.phase, state.position_ms, state.duration_ms, state.playing,
                      state.buffering, state.video_output_verified};
    jlongArray result = env->NewLongArray(6);
    if (result) env->SetLongArrayRegion(result, 0, 6, values);
    return result;
}

extern "C" JNIEXPORT void JNICALL Java_com_yfuse_macos_MacNative_seek(JNIEnv *, jobject, jlong ms) {
    onMain(^{ if (movie) ycore_session_seek_to(movie.session, ms); });
}
extern "C" JNIEXPORT void JNICALL Java_com_yfuse_macos_MacNative_setPaused(JNIEnv *, jobject, jboolean paused) {
    onMain(^{
        if (!movie) return;
        if (paused) ycore_session_pause(movie.session);
        else ycore_session_play(movie.session);
    });
}
extern "C" JNIEXPORT void JNICALL Java_com_yfuse_macos_MacNative_setSpeed(JNIEnv *, jobject, jfloat speed) {
    onMain(^{ if (movie && speed >= 0.25f && speed <= 4.0f) ycore_session_set_speed(movie.session, speed); });
}
extern "C" JNIEXPORT void JNICALL Java_com_yfuse_macos_MacNative_setVolume(
    JNIEnv *, jobject, jfloat volume, jboolean muted) {
    onMain(^{
        if (!movie || !movie.player) return;
        float clamped = volume < 0.0f ? 0.0f : (volume > 1.0f ? 1.0f : volume);
        movie.player.volume = clamped;
        movie.player.muted = muted ? YES : NO;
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
