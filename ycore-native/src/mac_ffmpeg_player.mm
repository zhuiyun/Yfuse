#import <AppKit/AppKit.h>
#import <AVFoundation/AVFoundation.h>
#import <AudioToolbox/AudioToolbox.h>
#import <CoreMedia/CoreMedia.h>
#import <CoreVideo/CoreVideo.h>
#import <QuartzCore/QuartzCore.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <condition_variable>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <deque>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

// Avoid collision between Apple AVFoundation's `typedef NSString * AVMediaType` and FFmpeg's `enum AVMediaType`.
#define AVMediaType FFmpegAVMediaType
extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/avutil.h>
#include <libavutil/channel_layout.h>
#include <libavutil/dict.h>
#include <libavutil/error.h>
#include <libavutil/hwcontext.h>
#include <libavutil/imgutils.h>
#include <libavutil/mathematics.h>
#include <libavutil/opt.h>
#include <libavutil/pixdesc.h>
#include <libswresample/swresample.h>
#include <libswscale/swscale.h>
}
#undef AVMediaType

#include "apple_hdr_dolby.h"
#include "mac_ffmpeg_player.h"
#include "mac_packet_reader.h"

namespace {

void copyText(char *dst, size_t cap, const char *src) {
    if (!dst || cap == 0) return;
    if (!src) {
        dst[0] = '\0';
        return;
    }
    std::strncpy(dst, src, cap - 1);
    dst[cap - 1] = '\0';
}

std::string avErrorString(int err) {
    char buf[AV_ERROR_MAX_STRING_SIZE] = {};
    av_strerror(err, buf, sizeof(buf));
    return std::string(buf);
}

int32_t classifyAvError(int err) {
    if (err == AVERROR_HTTP_UNAUTHORIZED || err == AVERROR_HTTP_FORBIDDEN) return YCORE_FAILURE_AUTHORIZATION;
    if (err == AVERROR_HTTP_NOT_FOUND || err == AVERROR_HTTP_BAD_REQUEST ||
        err == AVERROR_HTTP_OTHER_4XX || err == AVERROR_HTTP_SERVER_ERROR ||
        err == AVERROR(ETIMEDOUT) || err == AVERROR(ECONNREFUSED) ||
        err == AVERROR(ECONNRESET) || err == AVERROR(EHOSTUNREACH) ||
        err == AVERROR(ENETUNREACH)) {
        return YCORE_FAILURE_NETWORK;
    }
    if (err == AVERROR_INVALIDDATA || err == AVERROR_DEMUXER_NOT_FOUND) return YCORE_FAILURE_CONTAINER;
    if (err == AVERROR_DECODER_NOT_FOUND) return YCORE_FAILURE_DECODER;
    return YCORE_FAILURE_UNKNOWN;
}

std::string stripAssTags(const std::string &raw) {
    std::string text = raw;
    // ASS dialogue events carry 8 commas before text payload.
    if (text.rfind("Dialogue:", 0) == 0 || std::count(text.begin(), text.end(), ',') >= 8) {
        size_t pos = 0;
        int commas = 0;
        while (pos < text.size() && commas < 8) {
            if (text[pos] == ',') ++commas;
            ++pos;
        }
        if (commas == 8) text = text.substr(pos);
    }
    std::string out;
    out.reserve(text.size());
    bool inBrace = false;
    bool inAngle = false;
    for (size_t i = 0; i < text.size(); ++i) {
        char c = text[i];
        if (c == '{') {
            inBrace = true;
            continue;
        }
        if (c == '}' && inBrace) {
            inBrace = false;
            continue;
        }
        if (inBrace) continue;
        if (c == '<') {
            inAngle = true;
            continue;
        }
        if (c == '>' && inAngle) {
            inAngle = false;
            continue;
        }
        if (inAngle) continue;
        if (c == '\\' && i + 1 < text.size()) {
            char next = text[i + 1];
            if (next == 'N' || next == 'n') {
                out.push_back('\n');
                ++i;
                continue;
            }
            if (next == 'h') {
                out.push_back(' ');
                ++i;
                continue;
            }
        }
        if (c != '\r') out.push_back(c);
    }
    while (!out.empty() && (out.back() == '\n' || out.back() == ' ')) out.pop_back();
    return out;
}

std::string formatTimeLabel(int64_t ms) {
    if (ms < 0) ms = 0;
    int64_t totalSec = ms / 1000;
    int64_t h = totalSec / 3600;
    int64_t m = (totalSec % 3600) / 60;
    int64_t s = totalSec % 60;
    char buf[32];
    if (h > 0) {
        std::snprintf(buf, sizeof(buf), "%lld:%02lld:%02lld",
                      static_cast<long long>(h), static_cast<long long>(m), static_cast<long long>(s));
    } else {
        std::snprintf(buf, sizeof(buf), "%02lld:%02lld",
                      static_cast<long long>(m), static_cast<long long>(s));
    }
    return std::string(buf);
}

enum AVPixelFormat chooseVideoToolboxFormat(AVCodecContext *, const enum AVPixelFormat *pixFmts) {
    for (const enum AVPixelFormat *p = pixFmts; *p != AV_PIX_FMT_NONE; ++p) {
        if (*p == AV_PIX_FMT_VIDEOTOOLBOX) return *p;
    }
    return pixFmts[0];
}

struct TrackMeta {
    int streamIndex = -1;
    std::string label;
};

struct SubtitleCue {
    std::string text;
    int64_t startMs = 0;
    int64_t endMs = 0;
};

} // namespace

@class YFFmpegWindowController;

struct ycore_mac_ffmpeg_player {
    ycore_session_t *session = nullptr;
    std::string title;
    std::string uri;
    std::string headersJson;
    ycore_apple_hdr_preferences_t hdrPrefs = {1, 1, 1};
    ycore_apple_display_caps_t displayCaps = {};

    std::atomic<bool> stopRequested{false};
    std::atomic<bool> closed{false};
    std::atomic<bool> paused{false};
    std::atomic<bool> ended{false};
    std::atomic<bool> buffering{true};
    std::atomic<bool> seenFrame{false};
    std::atomic<bool> audioVerified{false};
    std::atomic<bool> hwVideoActive{false};
    std::atomic<bool> muted{false};
    std::atomic<float> volume{1.0f};
    std::atomic<float> speed{1.0f};
    std::atomic<int64_t> positionMs{0};
    std::atomic<int64_t> durationMs{0};
    std::atomic<int64_t> bufferedMs{0};
    std::atomic<int64_t> pendingSeekMs{-1};
    std::atomic<int> requestedAudioStream{-1};
    std::atomic<int> requestedSubtitleStream{-2}; // -2 unchanged, -1 off, >=0 stream index
    std::atomic<int32_t> phase{YCORE_PHASE_PREPARING};
    std::atomic<int32_t> failureCategory{YCORE_FAILURE_NONE};

    std::mutex stateMutex;
    std::string reason;
    std::string decoderName = "YCore FFmpeg";
    std::string rendererName = "Apple SampleBuffer";
    std::vector<TrackMeta> audioTracks;
    std::vector<TrackMeta> subtitleTracks;
    int activeAudioStream = -1;
    int activeSubtitleStream = -1;
    std::deque<SubtitleCue> subtitles;

    std::atomic<bool> clockStarted{false};
    std::mutex controlMutex;
    std::condition_variable control;
    std::thread worker;
    YFFmpegWindowController *ui = nil;
};

@interface YFFmpegKeyView : NSView
@property(nonatomic, assign) ycore_mac_ffmpeg_player_t *player;
@end

@interface YFFmpegWindowController : NSObject <NSWindowDelegate>
@property(nonatomic, assign) ycore_mac_ffmpeg_player_t *player;
@property(nonatomic, strong) NSWindow *window;
@property(nonatomic, strong) YFFmpegKeyView *videoContainer;
@property(nonatomic, strong) AVSampleBufferDisplayLayer *displayLayer;
@property(nonatomic, strong) id<AVQueuedSampleBufferRendering> videoRenderer;
@property(nonatomic, strong) AVSampleBufferAudioRenderer *audioRenderer;
@property(nonatomic, strong) AVSampleBufferRenderSynchronizer *timeline;
@property(nonatomic, strong) NSTextField *subtitleLabel;
@property(nonatomic, strong) NSView *hudBar;
@property(nonatomic, strong) NSButton *playButton;
@property(nonatomic, strong) NSSlider *seekSlider;
@property(nonatomic, strong) NSTextField *timeLabel;
@property(nonatomic, strong) NSSlider *volumeSlider;
@property(nonatomic, strong) NSPopUpButton *speedPopup;
@property(nonatomic, strong) NSPopUpButton *audioPopup;
@property(nonatomic, strong) NSPopUpButton *subtitlePopup;
@property(nonatomic, strong) NSTimer *hudTimer;
@property(nonatomic) BOOL scrubbing;
@end

@implementation YFFmpegKeyView
- (BOOL)acceptsFirstResponder { return YES; }
- (void)keyDown:(NSEvent *)event {
    if (!self.player) {
        [super keyDown:event];
        return;
    }
    NSString *chars = event.charactersIgnoringModifiers;
    unichar key = chars.length > 0 ? [chars characterAtIndex:0] : 0;
    if (key == ' ') {
        bool nowPaused = !self.player->paused.load();
        if (nowPaused) ycore_session_pause(self.player->session);
        else ycore_session_play(self.player->session);
        return;
    }
    if (key == NSLeftArrowFunctionKey) {
        int64_t target = std::max<int64_t>(0, self.player->positionMs.load() - 10000);
        ycore_session_seek_to(self.player->session, target);
        return;
    }
    if (key == NSRightArrowFunctionKey) {
        int64_t dur = self.player->durationMs.load();
        int64_t target = self.player->positionMs.load() + 10000;
        if (dur > 0) target = std::min<int64_t>(dur, target);
        ycore_session_seek_to(self.player->session, target);
        return;
    }
    if (key == 27) { // Escape
        if ((self.window.styleMask & NSWindowStyleMaskFullScreen) != 0) {
            [self.window toggleFullScreen:nil];
        } else {
            [self.window performClose:nil];
        }
        return;
    }
    [super keyDown:event];
}
@end

@implementation YFFmpegWindowController

- (instancetype)initWithPlayer:(ycore_mac_ffmpeg_player_t *)player title:(NSString *)title {
    self = [super init];
    if (!self) return nil;
    _player = player;

    NSRect frame = NSMakeRect(0, 0, 1024, 576);
    _window = [[NSWindow alloc] initWithContentRect:frame
        styleMask:NSWindowStyleMaskTitled | NSWindowStyleMaskClosable |
                  NSWindowStyleMaskResizable | NSWindowStyleMaskMiniaturizable
        backing:NSBackingStoreBuffered
        defer:NO];
    _window.releasedWhenClosed = NO;
    _window.delegate = self;
    _window.title = title != nil ? title : @"Yfuse";
    _window.colorSpace = [NSColorSpace extendedSRGBColorSpace];
    _window.backgroundColor = [NSColor colorWithSRGBRed:0.031 green:0.043 blue:0.071 alpha:1.0];
    _window.contentMinSize = NSMakeSize(520, 320);
    _window.collectionBehavior = NSWindowCollectionBehaviorFullScreenPrimary;

    _videoContainer = [[YFFmpegKeyView alloc] initWithFrame:frame];
    _videoContainer.player = player;
    _videoContainer.autoresizingMask = NSViewWidthSizable | NSViewHeightSizable;
    _videoContainer.wantsLayer = YES;
    _videoContainer.layer.backgroundColor = [NSColor colorWithSRGBRed:0.031 green:0.043 blue:0.071 alpha:1.0].CGColor;

    _displayLayer = [AVSampleBufferDisplayLayer layer];
    _displayLayer.frame = _videoContainer.bounds;
    _displayLayer.autoresizingMask = kCALayerWidthSizable | kCALayerHeightSizable;
    _displayLayer.videoGravity = AVLayerVideoGravityResizeAspect;
    _displayLayer.backgroundColor = [NSColor colorWithSRGBRed:0.031 green:0.043 blue:0.071 alpha:1.0].CGColor;
    [_videoContainer.layer addSublayer:_displayLayer];
    if (@available(macOS 14.0, *)) _videoRenderer = _displayLayer.sampleBufferRenderer;
    else _videoRenderer = _displayLayer;
    _audioRenderer = [[AVSampleBufferAudioRenderer alloc] init];
    _audioRenderer.volume = player->volume.load();
    _audioRenderer.muted = player->muted.load();
    _timeline = [[AVSampleBufferRenderSynchronizer alloc] init];
    _timeline.delaysRateChangeUntilHasSufficientMediaData = NO;
    [_timeline addRenderer:_videoRenderer];
    [_timeline addRenderer:_audioRenderer];

    _subtitleLabel = [[NSTextField alloc] initWithFrame:NSMakeRect(40, 74, frame.size.width - 80, 68)];
    _subtitleLabel.autoresizingMask = NSViewWidthSizable | NSViewMaxYMargin;
    _subtitleLabel.editable = NO;
    _subtitleLabel.bordered = NO;
    _subtitleLabel.drawsBackground = NO;
    _subtitleLabel.alignment = NSTextAlignmentCenter;
    _subtitleLabel.textColor = [NSColor whiteColor];
    _subtitleLabel.font = [NSFont systemFontOfSize:22 weight:NSFontWeightSemibold];
    _subtitleLabel.lineBreakMode = NSLineBreakByWordWrapping;
    _subtitleLabel.maximumNumberOfLines = 3;
    _subtitleLabel.stringValue = @"";
    NSShadow *shadow = [NSShadow new];
    shadow.shadowColor = [[NSColor blackColor] colorWithAlphaComponent:0.9];
    shadow.shadowBlurRadius = 4.0;
    shadow.shadowOffset = NSMakeSize(0, -1.5);
    _subtitleLabel.shadow = shadow;
    [_videoContainer addSubview:_subtitleLabel];

    _hudBar = [[NSView alloc] initWithFrame:NSMakeRect(16, 14, frame.size.width - 32, 48)];
    _hudBar.autoresizingMask = NSViewWidthSizable | NSViewMaxYMargin;
    _hudBar.wantsLayer = YES;
    _hudBar.layer.cornerRadius = 14.0;
    // Video controls stay legible regardless of the application's light/dark appearance.
    _hudBar.appearance = [NSAppearance appearanceNamed:NSAppearanceNameDarkAqua];
    [self updateDisplayOptions:nil];
    [NSWorkspace.sharedWorkspace.notificationCenter addObserver:self
        selector:@selector(updateDisplayOptions:)
        name:NSWorkspaceAccessibilityDisplayOptionsDidChangeNotification object:nil];

    _playButton = [NSButton buttonWithTitle:@"暂停" target:self action:@selector(togglePlay:)];
    _playButton.frame = NSMakeRect(10, 10, 62, 28);
    _playButton.bezelStyle = NSBezelStyleRounded;
    [_hudBar addSubview:_playButton];

    _timeLabel = [[NSTextField alloc] initWithFrame:NSMakeRect(78, 15, 136, 18)];
    _timeLabel.editable = NO;
    _timeLabel.bordered = NO;
    _timeLabel.drawsBackground = NO;
    _timeLabel.textColor = [NSColor colorWithWhite:0.94 alpha:1.0];
    _timeLabel.font = [NSFont monospacedDigitSystemFontOfSize:12 weight:NSFontWeightMedium];
    _timeLabel.stringValue = @"00:00 / 00:00";
    [_hudBar addSubview:_timeLabel];

    _seekSlider = [[NSSlider alloc] initWithFrame:NSMakeRect(220, 14, frame.size.width - 440, 20)];
    _seekSlider.autoresizingMask = NSViewWidthSizable;
    _seekSlider.minValue = 0.0;
    _seekSlider.maxValue = 1.0;
    _seekSlider.continuous = NO;
    _seekSlider.accessibilityLabel = @"播放进度";
    _seekSlider.target = self;
    _seekSlider.action = @selector(seekChanged:);
    [_hudBar addSubview:_seekSlider];

    _volumeSlider = [[NSSlider alloc] initWithFrame:NSMakeRect(frame.size.width - 210, 14, 92, 20)];
    _volumeSlider.autoresizingMask = NSViewMinXMargin;
    _volumeSlider.minValue = 0.0;
    _volumeSlider.maxValue = 1.0;
    _volumeSlider.doubleValue = 1.0;
    _volumeSlider.continuous = YES;
    _volumeSlider.accessibilityLabel = @"音量";
    _volumeSlider.target = self;
    _volumeSlider.action = @selector(volumeChanged:);
    [_hudBar addSubview:_volumeSlider];

    NSButton *fsButton = [NSButton buttonWithTitle:@"全屏" target:self action:@selector(toggleFullscreen:)];
    fsButton.frame = NSMakeRect(frame.size.width - 110, 10, 64, 28);
    fsButton.autoresizingMask = NSViewMinXMargin;
    fsButton.bezelStyle = NSBezelStyleRounded;
    [_hudBar addSubview:fsButton];

    [_videoContainer addSubview:_hudBar];

    // Titlebar controls: Speed, Audio Track, Subtitle Track
    NSView *bar = [[NSView alloc] initWithFrame:NSMakeRect(0, 0, 320, 28)];
    _audioPopup = [[NSPopUpButton alloc] initWithFrame:NSMakeRect(0, 1, 114, 26) pullsDown:NO];
    [_audioPopup addItemWithTitle:@"音轨"];
    _audioPopup.accessibilityLabel = @"音轨";
    _audioPopup.target = self;
    _audioPopup.action = @selector(audioChanged:);
    [bar addSubview:_audioPopup];

    _subtitlePopup = [[NSPopUpButton alloc] initWithFrame:NSMakeRect(120, 1, 114, 26) pullsDown:NO];
    [_subtitlePopup addItemWithTitle:@"字幕：关"];
    _subtitlePopup.lastItem.tag = -1;
    _subtitlePopup.accessibilityLabel = @"字幕";
    _subtitlePopup.target = self;
    _subtitlePopup.action = @selector(subtitleChanged:);
    [bar addSubview:_subtitlePopup];

    _speedPopup = [[NSPopUpButton alloc] initWithFrame:NSMakeRect(240, 1, 74, 26) pullsDown:NO];
    for (NSNumber *rate in @[@50, @75, @100, @125, @150, @175, @200]) {
        [_speedPopup addItemWithTitle:[NSString stringWithFormat:@"%g×", rate.doubleValue / 100.0]];
        _speedPopup.lastItem.tag = rate.integerValue;
    }
    [_speedPopup selectItemWithTag:100];
    _speedPopup.accessibilityLabel = @"播放速度";
    _speedPopup.target = self;
    _speedPopup.action = @selector(speedChanged:);
    [bar addSubview:_speedPopup];

    NSTitlebarAccessoryViewController *accessory = [NSTitlebarAccessoryViewController new];
    accessory.view = bar;
    accessory.layoutAttribute = NSLayoutAttributeRight;
    [_window addTitlebarAccessoryViewController:accessory];

    _window.contentView = _videoContainer;
    [_window makeFirstResponder:_videoContainer];
    [_window center];
    [_window makeKeyAndOrderFront:nil];

    __weak YFFmpegWindowController *weakSelf = self;
    _hudTimer = [NSTimer scheduledTimerWithTimeInterval:0.25 repeats:YES block:^(NSTimer *timer) {
        (void)timer;
        [weakSelf refreshHud];
    }];
    return self;
}

- (void)updateDisplayOptions:(NSNotification *)note {
    (void)note;
    NSWorkspace *workspace = NSWorkspace.sharedWorkspace;
    const BOOL contrast = workspace.accessibilityDisplayShouldIncreaseContrast;
    const BOOL solid = contrast || workspace.accessibilityDisplayShouldReduceTransparency;
    self.hudBar.layer.backgroundColor = [NSColor colorWithWhite:0.10 alpha:solid ? 1.0 : 0.86].CGColor;
    self.hudBar.layer.borderWidth = 1.0;
    self.hudBar.layer.borderColor = [NSColor colorWithWhite:1.0 alpha:contrast ? 0.64 : 0.16].CGColor;
}

- (void)refreshHud {
    if (!self.player || self.player->closed.load()) return;
    int64_t pos = self.player->positionMs.load();
    int64_t dur = self.player->durationMs.load();
    bool isPaused = self.player->paused.load();
    self.playButton.title = isPaused ? @"播放" : @"暂停";
    const NSInteger rate = std::lround(self.player->speed.load() * 100);
    if (self.speedPopup.selectedItem.tag != rate) [self.speedPopup selectItemWithTag:rate];
    std::string label = formatTimeLabel(pos) + " / " + formatTimeLabel(dur);
    self.timeLabel.stringValue = [NSString stringWithUTF8String:label.c_str()];
    self.seekSlider.enabled = dur > 0;
    if (!self.scrubbing && dur > 0) {
        self.seekSlider.doubleValue = std::clamp(static_cast<double>(pos) / static_cast<double>(dur), 0.0, 1.0);
    }
    std::string subText;
    {
        std::lock_guard<std::mutex> lock(self.player->stateMutex);
        auto &cues = self.player->subtitles;
        while (!cues.empty() && cues.front().endMs <= pos) cues.pop_front();
        for (const auto &cue : cues) {
            if (cue.startMs <= pos && pos < cue.endMs) subText = cue.text;
        }
    }
    NSString *parsedSub = [NSString stringWithUTF8String:subText.c_str()];
    NSString *nsSub = parsedSub != nil ? parsedSub : @"";
    if (![self.subtitleLabel.stringValue isEqualToString:nsSub]) {
        self.subtitleLabel.stringValue = nsSub;
    }
}

- (void)populateTracks {
    if (!self.player) return;
    std::vector<TrackMeta> audio;
    std::vector<TrackMeta> subs;
    int activeAudio = -1;
    int activeSub = -1;
    {
        std::lock_guard<std::mutex> lock(self.player->stateMutex);
        audio = self.player->audioTracks;
        subs = self.player->subtitleTracks;
        activeAudio = self.player->activeAudioStream;
        activeSub = self.player->activeSubtitleStream;
    }
    [self.audioPopup removeAllItems];
    if (audio.empty()) {
        [self.audioPopup addItemWithTitle:@"无音轨"];
        self.audioPopup.enabled = NO;
    } else {
        self.audioPopup.enabled = YES;
        for (const auto &t : audio) {
            NSString *label = [NSString stringWithUTF8String:t.label.c_str()];
            [self.audioPopup addItemWithTitle:(label != nil ? label : @"音轨")];
            self.audioPopup.lastItem.tag = t.streamIndex;
        }
        [self.audioPopup selectItemWithTag:activeAudio];
    }
    [self.subtitlePopup removeAllItems];
    [self.subtitlePopup addItemWithTitle:@"字幕：关"];
    self.subtitlePopup.lastItem.tag = -1;
    self.subtitlePopup.enabled = !subs.empty();
    for (const auto &t : subs) {
        NSString *label = [NSString stringWithUTF8String:t.label.c_str()];
        [self.subtitlePopup addItemWithTitle:(label != nil ? label : @"字幕")];
        self.subtitlePopup.lastItem.tag = t.streamIndex;
    }
    [self.subtitlePopup selectItemWithTag:activeSub];
}

- (void)togglePlay:(id)sender {
    (void)sender;
    if (!self.player) return;
    if (self.player->paused.load()) ycore_session_play(self.player->session);
    else ycore_session_pause(self.player->session);
}

- (void)seekChanged:(NSSlider *)slider {
    if (!self.player) return;
    int64_t dur = self.player->durationMs.load();
    if (dur > 0) {
        int64_t target = static_cast<int64_t>(slider.doubleValue * static_cast<double>(dur));
        ycore_session_seek_to(self.player->session, target);
    }
}

- (void)volumeChanged:(NSSlider *)slider {
    if (!self.player) return;
    ycore_mac_ffmpeg_set_volume(self.player, static_cast<float>(slider.doubleValue), false);
}

- (void)speedChanged:(NSPopUpButton *)popup {
    if (!self.player) return;
    ycore_session_set_speed(self.player->session, popup.selectedItem.tag / 100.0f);
}

- (void)audioChanged:(NSPopUpButton *)popup {
    if (!self.player) return;
    self.player->requestedAudioStream.store(static_cast<int>(popup.selectedItem.tag));
}

- (void)subtitleChanged:(NSPopUpButton *)popup {
    if (!self.player) return;
    self.player->requestedSubtitleStream.store(static_cast<int>(popup.selectedItem.tag));
}

- (void)toggleFullscreen:(id)sender {
    (void)sender;
    [self.window toggleFullScreen:nil];
}

- (void)windowWillClose:(NSNotification *)note {
    (void)note;
    if (self.player) {
        self.player->closed.store(true);
        self.player->stopRequested.store(true);
        self.player->control.notify_all();
    }
}

- (void)teardown {
    [NSWorkspace.sharedWorkspace.notificationCenter removeObserver:self];
    [self.hudTimer invalidate];
    self.hudTimer = nil;
    self.timeline.rate = 0;
    [self.audioRenderer flush];
    [self.videoRenderer flush];
    [self.displayLayer flushAndRemoveImage];
    self.window.delegate = nil;
    if (self.window.isVisible) [self.window close];
    self.videoContainer.player = nullptr;
    self.player = nullptr;
}
@end

namespace {

int interruptCallback(void *opaque) {
    auto *p = static_cast<ycore_mac_ffmpeg_player_t *>(opaque);
    return (p && p->stopRequested.load()) ? 1 : 0;
}

// Submit both streams with media timestamps. The synchronizer follows the output device
// and presents video independently of main-thread work, packet reads, and decoder bursts.
bool enqueuePixelBuffer(YFFmpegWindowController *ui, CVPixelBufferRef pixelBuffer, int64_t ptsUs) {
    if (!ui || !pixelBuffer) return false;
    CMVideoFormatDescriptionRef desc = nullptr;
    if (CMVideoFormatDescriptionCreateForImageBuffer(kCFAllocatorDefault, pixelBuffer, &desc) != noErr || !desc) {
        return false;
    }
    CMSampleTimingInfo timing = {kCMTimeInvalid, CMTimeMake(ptsUs, AV_TIME_BASE), kCMTimeInvalid};
    CMSampleBufferRef sample = nullptr;
    bool ok = CMSampleBufferCreateReadyWithImageBuffer(kCFAllocatorDefault, pixelBuffer, desc,
                                                       &timing, &sample) == noErr && sample;
    if (ok) {
        if (ui.displayLayer.status == AVQueuedSampleBufferRenderingStatusFailed) [ui.videoRenderer flush];
        [ui.videoRenderer enqueueSampleBuffer:sample];
        ok = ui.displayLayer.status != AVQueuedSampleBufferRenderingStatusFailed;
        CFRelease(sample);
    }
    CFRelease(desc);
    return ok;
}

class MacAudioSamples {
    CMAudioFormatDescriptionRef description = nullptr;
    int64_t nextFrame = -1;
public:
    MacAudioSamples() {
        AudioStreamBasicDescription fmt = {};
        fmt.mSampleRate = 48000.0;
        fmt.mFormatID = kAudioFormatLinearPCM;
        fmt.mFormatFlags = kAudioFormatFlagIsFloat | kAudioFormatFlagIsPacked;
        fmt.mFramesPerPacket = 1;
        fmt.mChannelsPerFrame = 2;
        fmt.mBitsPerChannel = 32;
        fmt.mBytesPerFrame = fmt.mBytesPerPacket = 2 * sizeof(float);
        CMAudioFormatDescriptionCreate(kCFAllocatorDefault, &fmt, 0, nullptr, 0, nullptr, nullptr, &description);
    }
    ~MacAudioSamples() { if (description) CFRelease(description); }
    void reset() { nextFrame = -1; }
    int64_t endMs() const { return nextFrame / 48; }

    bool enqueue(AVSampleBufferAudioRenderer *renderer, const float *samples, int count,
                 int64_t ptsUs, int64_t targetMs) {
        if (!description || count <= 0) return false;
        int64_t start = av_rescale(ptsUs, 48000, AV_TIME_BASE);
        // Quantized container PTS can alternate by a millisecond. Preserve the exact PCM cadence.
        if (nextFrame >= 0 && std::abs(start - nextFrame) < 480) start = nextFrame;
        int64_t first = std::max<int64_t>(targetMs * 48, 0);
        if (start + count <= first) return true;
        if (start < first) {
            samples += (first - start) * 2;
            count -= static_cast<int>(first - start);
            start = first;
        }
        const size_t stride = sizeof(float) * 2;
        const size_t size = static_cast<size_t>(count) * stride;
        CMBlockBufferRef data = nullptr;
        if (CMBlockBufferCreateWithMemoryBlock(kCFAllocatorDefault, nullptr, size, kCFAllocatorDefault,
                                               nullptr, 0, size, 0, &data) != noErr) return false;
        CMSampleTimingInfo timing = {CMTimeMake(1, 48000), CMTimeMake(start, 48000), kCMTimeInvalid};
        CMSampleBufferRef buffer = nullptr;
        bool ok = CMBlockBufferReplaceDataBytes(samples, data, 0, size) == noErr &&
                  CMSampleBufferCreateReady(kCFAllocatorDefault, data, description, count,
                                            1, &timing, 1, &stride, &buffer) == noErr && buffer;
        if (ok) {
            if (renderer.status == AVQueuedSampleBufferRenderingStatusFailed) [renderer flush];
            [renderer enqueueSampleBuffer:buffer];
            ok = renderer.status != AVQueuedSampleBufferRenderingStatusFailed;
            if (ok) nextFrame = start + count;
            CFRelease(buffer);
        }
        CFRelease(data);
        return ok;
    }
};

AVCodecContext *openVideoDecoder(AVStream *stream, AVBufferRef **hwDeviceOut, bool *hwActiveOut) {
    const AVCodec *codec = avcodec_find_decoder(stream->codecpar->codec_id);
    if (!codec) return nullptr;

    // Try macOS VideoToolbox hardware decoding first.
    AVBufferRef *hwCtx = nullptr;
    if (av_hwdevice_ctx_create(&hwCtx, AV_HWDEVICE_TYPE_VIDEOTOOLBOX, nullptr, nullptr, 0) == 0 && hwCtx) {
        AVCodecContext *ctx = avcodec_alloc_context3(codec);
        if (ctx) {
            if (avcodec_parameters_to_context(ctx, stream->codecpar) >= 0) {
                ctx->hw_device_ctx = av_buffer_ref(hwCtx);
                ctx->get_format = chooseVideoToolboxFormat;
                if (avcodec_open2(ctx, codec, nullptr) == 0) {
                    *hwDeviceOut = hwCtx;
                    *hwActiveOut = true;
                    return ctx;
                }
            }
            avcodec_free_context(&ctx);
        }
        av_buffer_unref(&hwCtx);
    }

    // Software fallback for codecs unsupported by VideoToolbox (e.g. VC-1 or non-standard profiles).
    AVCodecContext *sw = avcodec_alloc_context3(codec);
    if (!sw) return nullptr;
    if (avcodec_parameters_to_context(sw, stream->codecpar) < 0) {
        avcodec_free_context(&sw);
        return nullptr;
    }
    sw->thread_count = 0;
    if (avcodec_open2(sw, codec, nullptr) < 0) {
        avcodec_free_context(&sw);
        return nullptr;
    }
    *hwDeviceOut = nullptr;
    *hwActiveOut = false;
    return sw;
}

AVCodecContext *openStreamDecoder(const AVCodecParameters *params) {
    if (!params) return nullptr;
    const AVCodec *codec = avcodec_find_decoder(params->codec_id);
    if (!codec) return nullptr;
    AVCodecContext *ctx = avcodec_alloc_context3(codec);
    if (!ctx) return nullptr;
    if (avcodec_parameters_to_context(ctx, params) < 0 || avcodec_open2(ctx, codec, nullptr) < 0) {
        avcodec_free_context(&ctx);
        return nullptr;
    }
    return ctx;
}

void setFailure(ycore_mac_ffmpeg_player_t *p, int32_t category, const std::string &msg) {
    {
        std::lock_guard<std::mutex> lock(p->stateMutex);
        p->reason = msg;
    }
    p->failureCategory.store(category);
    p->buffering.store(false);
    p->phase.store(YCORE_PHASE_FAILED);
}

void workerMain(ycore_mac_ffmpeg_player_t *p, int64_t initialStartMs) {
    YFFmpegWindowController *uiRef = p->ui;
    AVFormatContext *fmt = avformat_alloc_context();
    if (!fmt) {
        setFailure(p, YCORE_FAILURE_UNKNOWN, "无法分配解封装上下文");
        return;
    }
    fmt->interrupt_callback.callback = interruptCallback;
    fmt->interrupt_callback.opaque = p;

    std::string openTarget = p->uri;
    // File.toURI() uses file:/path, while Foundation often emits file:///path.
    // Decode escaped paths once before FFmpeg opens them through the local filesystem.
    if (openTarget.rfind("file:/", 0) == 0) {
        @autoreleasepool {
            NSURL *fileUrl = [NSURL URLWithString:[NSString stringWithUTF8String:openTarget.c_str()]];
            if (fileUrl.isFileURL && fileUrl.path.length > 0) {
                openTarget = fileUrl.path.fileSystemRepresentation;
            }
        }
    }

    AVDictionary *opts = nullptr;
    bool isHttp = openTarget.rfind("http://", 0) == 0 || openTarget.rfind("https://", 0) == 0;
    if (isHttp) {
        av_dict_set(&opts, "reconnect", "1", 0);
        av_dict_set(&opts, "reconnect_streamed", "1", 0);
        av_dict_set(&opts, "reconnect_on_network_error", "1", 0);
        av_dict_set(&opts, "reconnect_on_http_error", "5xx", 0);
        av_dict_set(&opts, "reconnect_delay_max", "5", 0);
        av_dict_set(&opts, "rw_timeout", "20000000", 0);
        av_dict_set(&opts, "user_agent", "Yfuse/3.2 (Macintosh; macOS)", 0);
        @autoreleasepool {
            NSDictionary<NSString *, NSString *> *hdrs = ycore_apple_parse_headers_json(p->headersJson.c_str());
            if (hdrs.count > 0) {
                NSMutableString *joined = [NSMutableString string];
                for (NSString *k in hdrs) {
                    NSString *v = hdrs[k];
                    if ([k.lowercaseString isEqualToString:@"user-agent"]) {
                        av_dict_set(&opts, "user_agent", v.UTF8String, 0);
                    } else {
                        [joined appendFormat:@"%@: %@\r\n", k, v];
                    }
                }
                if (joined.length > 0) {
                    av_dict_set(&opts, "headers", joined.UTF8String, 0);
                }
            }
        }
    }

    int err = avformat_open_input(&fmt, openTarget.c_str(), nullptr, &opts);
    av_dict_free(&opts);
    if (err < 0) {
        if (!p->stopRequested.load()) {
            setFailure(p, classifyAvError(err), "无法打开片源: " + avErrorString(err));
        }
        avformat_free_context(fmt);
        return;
    }

    err = avformat_find_stream_info(fmt, nullptr);
    if (err < 0) {
        if (!p->stopRequested.load()) {
            setFailure(p, classifyAvError(err), "无法解析流信息: " + avErrorString(err));
        }
        avformat_close_input(&fmt);
        return;
    }

    if (fmt->duration != AV_NOPTS_VALUE && fmt->duration > 0) {
        p->durationMs.store(av_rescale_q(fmt->duration, AVRational{1, AV_TIME_BASE}, AVRational{1, 1000}));
    }

    int videoIdx = av_find_best_stream(fmt, AVMEDIA_TYPE_VIDEO, -1, -1, nullptr, 0);
    int audioIdx = av_find_best_stream(fmt, AVMEDIA_TYPE_AUDIO, -1, videoIdx, nullptr, 0);
    int subIdx = -1;

    std::vector<TrackMeta> audioList;
    std::vector<TrackMeta> subList;
    for (unsigned i = 0; i < fmt->nb_streams; ++i) {
        AVStream *st = fmt->streams[i];
        AVDictionaryEntry *title = av_dict_get(st->metadata, "title", nullptr, 0);
        AVDictionaryEntry *lang = av_dict_get(st->metadata, "language", nullptr, 0);
        std::string label;
        // NSPopUpButton coalesces duplicate titles. Preserve distinct tracks in the same language.
        label = "#" + std::to_string(i + 1);
        if (title && title->value[0]) label += " " + std::string(title->value);
        else if (lang && lang->value[0]) label += " " + std::string(lang->value);
        const char *codecName = avcodec_get_name(st->codecpar->codec_id);
        if (codecName && codecName[0]) label += " (" + std::string(codecName) + ")";
        if (st->codecpar->codec_type == AVMEDIA_TYPE_AUDIO) {
            audioList.push_back({static_cast<int>(i), label});
        } else if (st->codecpar->codec_type == AVMEDIA_TYPE_SUBTITLE) {
            subList.push_back({static_cast<int>(i), label});
            if (subIdx < 0 && (st->disposition & AV_DISPOSITION_DEFAULT)) {
                subIdx = static_cast<int>(i);
            }
        }
    }
    if (videoIdx < 0) {
        setFailure(p, YCORE_FAILURE_CONTAINER, "媒体流中不含视频轨道");
        avformat_close_input(&fmt);
        return;
    }

    AVBufferRef *hwDevice = nullptr;
    bool hwActive = false;
    AVCodecContext *vDec = openVideoDecoder(fmt->streams[videoIdx], &hwDevice, &hwActive);
    if (!vDec) {
        setFailure(p, YCORE_FAILURE_DECODER, "无法初始化视频解码器");
        avformat_close_input(&fmt);
        return;
    }
    p->hwVideoActive.store(hwActive);
    const int64_t originUs = fmt->start_time == AV_NOPTS_VALUE ? 0 : fmt->start_time;
    const AVRational fps = av_guess_frame_rate(fmt, fmt->streams[videoIdx], nullptr);
    const int64_t frameUs = fps.num > 0 && fps.den > 0 ?
        av_rescale_q(1, av_inv_q(fps), AVRational{1, AV_TIME_BASE}) : 40000;
    std::vector<MacStreamInfo> streams;
    for (unsigned i = 0; i < fmt->nb_streams; ++i) streams.emplace_back(fmt->streams[i]);

    AVCodecContext *aDec = (audioIdx >= 0) ? openStreamDecoder(streams[audioIdx].params.get()) : nullptr;
    AVCodecContext *sDec = (subIdx >= 0) ? openStreamDecoder(streams[subIdx].params.get()) : nullptr;

    {
        std::lock_guard<std::mutex> lock(p->stateMutex);
        p->audioTracks = audioList;
        p->subtitleTracks = subList;
        p->activeAudioStream = audioIdx;
        p->activeSubtitleStream = subIdx;
        const char *cname = avcodec_get_name(fmt->streams[videoIdx]->codecpar->codec_id);
        p->decoderName = std::string(hwActive ? "VideoToolbox · " : "FFmpeg SW · ") + (cname ? cname : "video");
        p->rendererName = (p->displayCaps.eligible_for_hdr && p->hdrPrefs.hdr_enabled)
            ? "YCore FFmpeg + Apple EDR"
            : "YCore FFmpeg + SampleBuffer";
    }
    dispatch_async(dispatch_get_main_queue(), ^{
        [uiRef populateTracks];
    });

    SwrContext *swr = nullptr;
    auto rebuildSwr = [&](AVCodecContext *ctx) {
        if (swr) swr_free(&swr);
        if (!ctx) return;
        AVChannelLayout outLayout;
        av_channel_layout_default(&outLayout, 2);
        AVChannelLayout inLayout = ctx->ch_layout;
        if (inLayout.nb_channels <= 0) {
            av_channel_layout_default(&inLayout, 2);
        }
        if (swr_alloc_set_opts2(&swr, &outLayout, AV_SAMPLE_FMT_FLT, 48000,
                                &inLayout, ctx->sample_fmt, ctx->sample_rate > 0 ? ctx->sample_rate : 48000,
                                0, nullptr) < 0 || swr_init(swr) < 0) {
            if (swr) swr_free(&swr);
        }
    };
    if (aDec) rebuildSwr(aDec);

    // MPEG-TS seeks can land on a predicted frame. Decode from the preceding GOP and
    // discard preroll by PTS, without moving the visible position back.
    const bool transportStream = fmt->iformat && std::strcmp(fmt->iformat->name, "mpegts") == 0;
    auto seekTimeUs = [&](int64_t target) {
        const int64_t start = transportStream ? std::max<int64_t>(0, target - 3000) : target;
        return originUs + av_rescale(start, AV_TIME_BASE, 1000);
    };
    if (initialStartMs > 0) {
        av_seek_frame(fmt, -1, seekTimeUs(initialStartMs), AVSEEK_FLAG_BACKWARD);
        avcodec_flush_buffers(vDec);
        if (aDec) avcodec_flush_buffers(aDec);
        if (sDec) avcodec_flush_buffers(sDec);
    }

    AVPacket *pkt = av_packet_alloc();
    AVFrame *vFrame = av_frame_alloc();
    AVFrame *aFrame = av_frame_alloc();
    SwsContext *sws = nullptr;
    int swsW = 0, swsH = 0, swsFmt = AV_PIX_FMT_NONE;
    CVPixelBufferPoolRef bgraPool = nullptr;
    int poolW = 0, poolH = 0;

    auto ensureBgraPool = [&](int w, int h) -> CVPixelBufferPoolRef {
        if (bgraPool && poolW == w && poolH == h) return bgraPool;
        poolW = w;
        poolH = h;
        if (bgraPool) {
            CVPixelBufferPoolRelease(bgraPool);
            bgraPool = nullptr;
        }
        NSDictionary *attrs = @{
            (__bridge id)kCVPixelBufferPixelFormatTypeKey: @(kCVPixelFormatType_32BGRA),
            (__bridge id)kCVPixelBufferWidthKey: @(w),
            (__bridge id)kCVPixelBufferHeightKey: @(h),
            (__bridge id)kCVPixelBufferIOSurfacePropertiesKey: @{}
        };
        CVPixelBufferPoolCreate(kCFAllocatorDefault, nullptr, (__bridge CFDictionaryRef)attrs, &bgraPool);
        return bgraPool;
    };

    auto displayVideoFrame = [&](AVFrame *frame, int64_t ptsUs) -> bool {
        const bool surface = frame->format == AV_PIX_FMT_VIDEOTOOLBOX && frame->data[3];
        if (p->hwVideoActive.exchange(surface) != surface) {
            std::lock_guard<std::mutex> lock(p->stateMutex);
            p->decoderName = std::string(surface ? "VideoToolbox · " : "FFmpeg SW · ") + avcodec_get_name(vDec->codec_id);
        }
        if (surface) {
            CVPixelBufferRef pb = reinterpret_cast<CVPixelBufferRef>(frame->data[3]);
            return enqueuePixelBuffer(uiRef, pb, ptsUs);
        }
        int w = frame->width;
        int h = frame->height;
        if (w <= 0 || h <= 0) return false;
        if (!sws || swsW != w || swsH != h || swsFmt != frame->format) {
            if (sws) sws_freeContext(sws);
            sws = sws_getContext(w, h, static_cast<AVPixelFormat>(frame->format),
                                 w, h, AV_PIX_FMT_BGRA, SWS_BILINEAR, nullptr, nullptr, nullptr);
            swsW = w;
            swsH = h;
            swsFmt = frame->format;
        }
        CVPixelBufferPoolRef pool = ensureBgraPool(w, h);
        if (!sws || !pool) return false;
        CVPixelBufferRef pb = nullptr;
        if (CVPixelBufferPoolCreatePixelBuffer(kCFAllocatorDefault, pool, &pb) != kCVReturnSuccess || !pb) return false;
        CVPixelBufferLockBaseAddress(pb, 0);
        uint8_t *dstData[4] = {static_cast<uint8_t *>(CVPixelBufferGetBaseAddress(pb)), nullptr, nullptr, nullptr};
        int dstLinesize[4] = {static_cast<int>(CVPixelBufferGetBytesPerRow(pb)), 0, 0, 0};
        sws_scale(sws, frame->data, frame->linesize, 0, h, dstData, dstLinesize);
        CVPixelBufferUnlockBaseAddress(pb, 0);
        bool enqueued = enqueuePixelBuffer(uiRef, pb, ptsUs);
        CVPixelBufferRelease(pb);
        return enqueued;
    };

    MacPacketReader reader(fmt, videoIdx, originUs, p->stopRequested);
    if (isHttp) reader.start();
    MacAudioSamples audio;
    std::vector<float> pcm;
    int64_t targetMs = initialStartMs;
    int64_t lastVideoUs = -1;
    int64_t clockStartMs = targetMs;
    bool filling = false;
    auto mediaUs = [&](int64_t pts, int index, int64_t fallback) -> int64_t {
        return pts == AV_NOPTS_VALUE ? fallback :
            av_rescale_q(pts, streams[index].timeBase, AVRational{1, AV_TIME_BASE}) - originUs;
    };
    auto clockMs = [&]() -> int64_t {
        if (!p->clockStarted.load()) return clockStartMs;
        CMTime stamp = [uiRef.timeline currentTime];
        if (!CMTIME_IS_NUMERIC(stamp)) return clockStartMs;
        int64_t now = CMTimeConvertScale(stamp, 1000, kCMTimeRoundingMethod_RoundTowardZero).value;
        return std::max(clockStartMs, now);
    };
    auto startClock = [&](int64_t ms) {
        std::lock_guard<std::mutex> lock(p->controlMutex);
        clockStartMs = std::max<int64_t>(ms, 0);
        const float rate = p->paused.load() ? 0.0f : p->speed.load();
        CMTime host = CMTimeAdd(CMClockGetTime(CMClockGetHostTimeClock()), CMTimeMake(60, 1000));
        [uiRef.timeline setRate:rate time:CMTimeMake(clockStartMs, 1000) atHostTime:host];
        p->clockStarted.store(true);
        p->buffering.store(false);
    };
    auto updatePosition = [&]() {
        if (lastVideoUs < 0 || !p->clockStarted.load()) return;
        p->positionMs.store(std::min(lastVideoUs / 1000, clockMs()));
        if (!p->audioVerified.load() && audio.endMs() > 0 &&
            uiRef.audioRenderer.status == AVQueuedSampleBufferRenderingStatusRendering) p->audioVerified.store(true);
    };
    auto interrupted = [&]() { return p->stopRequested.load() || p->pendingSeekMs.load() >= 0; };
    auto waitForTime = [&](int64_t deadlineMs) {
        while (!interrupted() && p->clockStarted.load()) {
            updatePosition();
            int64_t remaining = deadlineMs - clockMs();
            if (!p->paused.load() && remaining <= 0) break;
            // Limit decoded surfaces, especially for 4K. Waiting here does not stop network input.
            int64_t delay = p->paused.load() ? 75 :
                std::clamp<int64_t>(static_cast<int64_t>(remaining / p->speed.load()), 1, 16);
            std::unique_lock<std::mutex> lock(p->controlMutex);
            p->control.wait_for(lock, std::chrono::milliseconds(delay));
        }
    };
    auto present = [&](AVFrame *frame) {
        int64_t ptsUs = mediaUs(frame->best_effort_timestamp, videoIdx,
                               lastVideoUs < 0 ? targetMs * 1000 : lastVideoUs + frameUs);
        if (ptsUs + frameUs <= targetMs * 1000) return;
        ptsUs = std::max<int64_t>(targetMs * 1000, ptsUs);
        int64_t frameMs = ptsUs / 1000;
        if (lastVideoUs >= 0 && (ptsUs - lastVideoUs > 10000000 || lastVideoUs - ptsUs > 3000000)) {
            [uiRef.videoRenderer flush];
            [uiRef.audioRenderer flush];
            audio.reset();
            startClock(frameMs);
        }
        if (p->clockStarted.load()) {
            const int64_t leadMs = std::clamp<int64_t>(frameUs * 7 / 1000, 80, 210);
            waitForTime(frameMs - leadMs);
        }
        if (interrupted()) return;
        if (!displayVideoFrame(frame, ptsUs)) {
            setFailure(p, YCORE_FAILURE_DECODER, "无法提交视频帧");
            return;
        }
        if (!p->clockStarted.load()) startClock(frameMs);
        lastVideoUs = ptsUs;
        if (!isHttp) p->bufferedMs.store(frameMs);
        if (!p->seenFrame.exchange(true)) p->phase.store(YCORE_PHASE_READY);
        updatePosition();
    };
    auto outputAudio = [&](AVFrame *frame) {
        int64_t ptsUs = mediaUs(frame->best_effort_timestamp, audioIdx, audio.endMs() * 1000);
        const int rate = aDec->sample_rate > 0 ? aDec->sample_rate : 48000;
        int64_t delaySamples = swr_get_delay(swr, rate);
        ptsUs -= av_rescale(delaySamples, AV_TIME_BASE, rate);
        int capacity = static_cast<int>(av_rescale_rnd(delaySamples + frame->nb_samples, 48000, rate, AV_ROUND_UP));
        if (capacity <= 0) return;
        pcm.resize(static_cast<size_t>(capacity) * 2);
        uint8_t *out[] = {reinterpret_cast<uint8_t *>(pcm.data())};
        int count = swr_convert(swr, out, capacity, const_cast<const uint8_t **>(frame->extended_data), frame->nb_samples);
        if (count <= 0) return;
        // Audio and video packets may be interleaved in groups. Bound decoded audio too.
        if (p->clockStarted.load() && lastVideoUs >= 0 && ptsUs / 1000 < lastVideoUs / 1000 + 5000) {
            waitForTime(ptsUs / 1000 - 1200);
        }
        if (!interrupted() && !audio.enqueue(uiRef.audioRenderer, pcm.data(), count, ptsUs, targetMs)) {
            setFailure(p, YCORE_FAILURE_DECODER, "无法提交音频数据");
        }
    };

    while (!p->stopRequested.load() && p->phase.load() != YCORE_PHASE_FAILED) {
        @autoreleasepool {
            // Apply track switches on the decoder thread.
            int reqAudio = p->requestedAudioStream.exchange(-1);
            if (reqAudio >= 0 && reqAudio != audioIdx && static_cast<unsigned>(reqAudio) < streams.size()) {
                AVCodecContext *nextAudio = openStreamDecoder(streams[reqAudio].params.get());
                if (nextAudio) {
                    if (aDec) avcodec_free_context(&aDec);
                    aDec = nextAudio;
                    audioIdx = reqAudio;
                    rebuildSwr(aDec);
                    [uiRef.audioRenderer flush];
                    audio.reset();
                    p->audioVerified.store(false);
                    std::lock_guard<std::mutex> lock(p->stateMutex);
                    p->activeAudioStream = audioIdx;
                }
            }
            int reqSub = p->requestedSubtitleStream.exchange(-2);
            if (reqSub != -2 && reqSub != subIdx) {
                if (sDec) avcodec_free_context(&sDec);
                sDec = nullptr;
                subIdx = -1;
                if (reqSub >= 0 && static_cast<unsigned>(reqSub) < streams.size()) {
                    sDec = openStreamDecoder(streams[reqSub].params.get());
                    if (sDec) subIdx = reqSub;
                }
                std::lock_guard<std::mutex> lock(p->stateMutex);
                p->activeSubtitleStream = subIdx;
                p->subtitles.clear();
            }

            // Handle pending seek
            const int64_t seekTarget = p->pendingSeekMs.exchange(-1);
            if (seekTarget >= 0) {
                const int64_t seekUs = seekTimeUs(seekTarget);
                if ((isHttp ? reader.seek(seekUs) : av_seek_frame(fmt, -1, seekUs, AVSEEK_FLAG_BACKWARD)) >= 0) {
                    {
                        std::lock_guard<std::mutex> lock(p->controlMutex);
                        p->clockStarted.store(false);
                        [uiRef.timeline setRate:0 time:CMTimeMake(seekTarget, 1000)];
                    }
                    [uiRef.audioRenderer flush];
                    [uiRef.videoRenderer flush];
                    avcodec_flush_buffers(vDec);
                    if (aDec) { avcodec_flush_buffers(aDec); rebuildSwr(aDec); }
                    if (sDec) avcodec_flush_buffers(sDec);
                    {
                        std::lock_guard<std::mutex> lock(p->stateMutex);
                        p->subtitles.clear();
                    }
                    audio.reset();
                    lastVideoUs = -1;
                    targetMs = clockStartMs = seekTarget;
                    filling = false;
                    p->positionMs.store(seekTarget);
                    p->bufferedMs.store(seekTarget);
                    p->buffering.store(true);
                    p->audioVerified.store(false);
                }
            }
            if (p->paused.load() && p->clockStarted.load()) {
                std::unique_lock<std::mutex> lock(p->controlMutex);
                p->control.wait_for(lock, std::chrono::milliseconds(80));
                continue;
            }

            updatePosition();
            int64_t buffered = p->positionMs.load();
            int readErr = isHttp ? reader.next(pkt, buffered, buffered, filling) : av_read_frame(fmt, pkt);
            if (readErr == AVERROR(EAGAIN)) {
                if (p->clockStarted.load() && lastVideoUs >= 0 && clockMs() >= lastVideoUs / 1000) {
                    std::lock_guard<std::mutex> lock(p->controlMutex);
                    clockStartMs = lastVideoUs / 1000;
                    p->clockStarted.store(false);
                    p->buffering.store(true);
                    uiRef.timeline.rate = 0;
                    filling = true;
                }
                continue;
            }
            if (isHttp) p->bufferedMs.store(std::max(buffered, p->positionMs.load()));
            if (filling) {
                startClock(clockStartMs);
                filling = false;
            }
            if (readErr == AVERROR_EOF) {
                // Flush delayed B-frames through the same scheduler and let the last audio finish.
                avcodec_send_packet(vDec, nullptr);
                while (!interrupted() && avcodec_receive_frame(vDec, vFrame) == 0) {
                    present(vFrame);
                    av_frame_unref(vFrame);
                }
                if (aDec && swr) {
                    avcodec_send_packet(aDec, nullptr);
                    while (!interrupted() && avcodec_receive_frame(aDec, aFrame) == 0) {
                        outputAudio(aFrame);
                        av_frame_unref(aFrame);
                    }
                }
                const int64_t videoEnd = (lastVideoUs + frameUs) / 1000;
                const int64_t endMs = std::max(videoEnd, std::min(videoEnd + 500, audio.endMs()));
                if (lastVideoUs >= 0) waitForTime(endMs);
                if (interrupted()) continue;
                if (p->phase.load() == YCORE_PHASE_FAILED) break;
                if (p->seenFrame.load()) {
                    uiRef.timeline.rate = 0;
                    p->clockStarted.store(false);
                    p->positionMs.store(p->durationMs.load() > 0 ? std::min(p->durationMs.load(), endMs) : endMs);
                    p->buffering.store(false);
                    p->ended.store(true);
                    p->phase.store(YCORE_PHASE_ENDED);
                } else {
                    setFailure(p, YCORE_FAILURE_DECODER, "已读至文件末尾但未解码出视频帧");
                    break;
                }
                std::unique_lock<std::mutex> lock(p->controlMutex);
                while (!interrupted()) p->control.wait_for(lock, std::chrono::milliseconds(100));
                if (p->pendingSeekMs.load() >= 0) {
                    p->ended.store(false);
                    p->phase.store(YCORE_PHASE_READY);
                    continue;
                }
                break;
            }

            if (readErr < 0) {
                if (!p->stopRequested.load()) {
                    setFailure(p, classifyAvError(readErr), "读取媒体流失败: " + avErrorString(readErr));
                }
                break;
            }

            if (pkt->stream_index == videoIdx) {
                if (avcodec_send_packet(vDec, pkt) == 0) {
                    while (!p->stopRequested.load() && avcodec_receive_frame(vDec, vFrame) == 0) {
                        present(vFrame);
                        av_frame_unref(vFrame);
                    }
                }
            } else if (aDec && swr && pkt->stream_index == audioIdx) {
                if (avcodec_send_packet(aDec, pkt) == 0) {
                    while (!p->stopRequested.load() && avcodec_receive_frame(aDec, aFrame) == 0) {
                        outputAudio(aFrame);
                        av_frame_unref(aFrame);
                    }
                }
            } else if (sDec && pkt->stream_index == subIdx) {
                AVSubtitle sub = {};
                int gotSub = 0;
                if (avcodec_decode_subtitle2(sDec, &sub, &gotSub, pkt) >= 0 && gotSub) {
                    std::string combined;
                    for (unsigned r = 0; r < sub.num_rects; ++r) {
                        AVSubtitleRect *rect = sub.rects[r];
                        if (!rect) continue;
                        const char *raw = rect->ass ? rect->ass : rect->text;
                        if (raw && raw[0]) {
                            std::string clean = stripAssTags(raw);
                            if (!clean.empty()) {
                                if (!combined.empty()) combined.push_back('\n');
                                combined += clean;
                            }
                        }
                    }
                    if (!combined.empty()) {
                        int64_t ptsMs = mediaUs(pkt->pts, subIdx, p->positionMs.load() * 1000) / 1000;
                        const int64_t startMs = ptsMs + sub.start_display_time;
                        const int64_t durationMs = pkt->duration > 0 ?
                            av_rescale_q(pkt->duration, streams[subIdx].timeBase, AVRational{1, 1000}) : 4000;
                        const int64_t endMs = sub.end_display_time > sub.start_display_time &&
                            sub.end_display_time != UINT32_MAX ? ptsMs + sub.end_display_time : startMs + durationMs;
                        std::lock_guard<std::mutex> lock(p->stateMutex);
                        // Demux and decode run ahead. Never replace a visible line before its successor is due.
                        if (p->subtitles.size() >= 64) p->subtitles.pop_front();
                        p->subtitles.push_back({std::move(combined), startMs, endMs});
                    }
                    avsubtitle_free(&sub);
                }
            }
            av_packet_unref(pkt);
        }
    }

    reader.close();
    if (bgraPool) CVPixelBufferPoolRelease(bgraPool);
    if (sws) sws_freeContext(sws);
    if (swr) swr_free(&swr);
    av_frame_free(&vFrame);
    av_frame_free(&aFrame);
    av_packet_free(&pkt);
    if (sDec) avcodec_free_context(&sDec);
    if (aDec) avcodec_free_context(&aDec);
    avcodec_free_context(&vDec);
    if (hwDevice) av_buffer_unref(&hwDevice);
    avformat_close_input(&fmt);
}

} // namespace

extern "C" {

ycore_mac_ffmpeg_player_t *ycore_mac_ffmpeg_create(
    ycore_session_t *session,
    const char *title,
    const ycore_apple_hdr_preferences_t *prefs) {
    auto *p = new ycore_mac_ffmpeg_player_t();
    p->session = session;
    p->title = title ? title : "Yfuse";
    if (prefs) p->hdrPrefs = *prefs;
    p->displayCaps.struct_size = sizeof(p->displayCaps);
    ycore_apple_query_display_caps(&p->displayCaps);
    return p;
}

int32_t ycore_mac_ffmpeg_open(ycore_mac_ffmpeg_player_t *player, const ycore_media_request_t *req) {
    if (!player || !req || !req->uri || !req->uri[0]) return YCORE_ERROR_INVALID_ARGUMENT;
    player->uri = req->uri;
    player->headersJson = req->headers_json ? req->headers_json : "";
    player->stopRequested.store(false);
    player->closed.store(false);
    player->paused.store(req->auto_play == 0);
    player->ended.store(false);
    player->buffering.store(true);
    player->clockStarted.store(false);
    player->audioVerified.store(false);
    player->seenFrame.store(false);
    player->phase.store(YCORE_PHASE_PREPARING);
    player->positionMs.store(req->start_position_ms > 0 ? req->start_position_ms : 0);

    NSString *parsedTitle = [NSString stringWithUTF8String:player->title.c_str()];
    NSString *nsTitle = parsedTitle != nil ? parsedTitle : @"Yfuse";
    player->ui = [[YFFmpegWindowController alloc] initWithPlayer:player title:nsTitle];
    int64_t startMs = req->start_position_ms > 0 ? req->start_position_ms : 0;
    player->worker = std::thread(workerMain, player, startMs);
    return YCORE_OK;
}

int32_t ycore_mac_ffmpeg_play(ycore_mac_ffmpeg_player_t *player) {
    if (!player) return YCORE_ERROR_INVALID_ARGUMENT;
    std::lock_guard<std::mutex> lock(player->controlMutex);
    player->paused.store(false);
    if (player->clockStarted.load()) player->ui.timeline.rate = player->speed.load();
    player->control.notify_all();
    return YCORE_OK;
}

int32_t ycore_mac_ffmpeg_pause(ycore_mac_ffmpeg_player_t *player) {
    if (!player) return YCORE_ERROR_INVALID_ARGUMENT;
    std::lock_guard<std::mutex> lock(player->controlMutex);
    player->paused.store(true);
    player->ui.timeline.rate = 0;
    player->control.notify_all();
    return YCORE_OK;
}

int32_t ycore_mac_ffmpeg_seek(ycore_mac_ffmpeg_player_t *player, int64_t position_ms) {
    if (!player || position_ms < 0) return YCORE_ERROR_INVALID_ARGUMENT;
    std::lock_guard<std::mutex> lock(player->controlMutex);
    const int64_t length = player->durationMs.load();
    player->pendingSeekMs.store(length > 0 ? std::min(position_ms, length - 1) : position_ms);
    player->control.notify_all();
    return YCORE_OK;
}

int32_t ycore_mac_ffmpeg_set_speed(ycore_mac_ffmpeg_player_t *player, float speed) {
    if (!player || !std::isfinite(speed) || speed < 0.25f || speed > 4.0f) return YCORE_ERROR_INVALID_ARGUMENT;
    std::lock_guard<std::mutex> lock(player->controlMutex);
    player->speed.store(speed);
    if (player->clockStarted.load() && !player->paused.load()) player->ui.timeline.rate = speed;
    player->control.notify_all();
    return YCORE_OK;
}

void ycore_mac_ffmpeg_set_volume(ycore_mac_ffmpeg_player_t *player, float volume, bool muted) {
    if (!player) return;
    float clamped = std::clamp(volume, 0.0f, 1.0f);
    player->volume.store(clamped);
    player->muted.store(muted);
    player->ui.audioRenderer.muted = muted;
    player->ui.audioRenderer.volume = clamped;
}

void ycore_mac_ffmpeg_set_hdr_prefs(ycore_mac_ffmpeg_player_t *player, const ycore_apple_hdr_preferences_t *prefs) {
    if (!player || !prefs) return;
    player->hdrPrefs = *prefs;
}

int32_t ycore_mac_ffmpeg_poll(ycore_mac_ffmpeg_player_t *player, ycore_state_t *out_state) {
    if (!player || !out_state) return YCORE_ERROR_INVALID_ARGUMENT;
    out_state->phase = player->phase.load();
    out_state->failure_category = player->failureCategory.load();
    out_state->position_ms = player->positionMs.load();
    out_state->duration_ms = player->durationMs.load();
    out_state->buffered_position_ms = player->bufferedMs.load();
    out_state->speed = player->speed.load();
    out_state->playing = (!player->paused.load() && out_state->phase == YCORE_PHASE_READY) ? 1 : 0;
    out_state->buffering = player->buffering.load() ? 1 : 0;
    out_state->video_output_verified = player->seenFrame.load() ? 1 : 0;
    out_state->audio_output_verified = player->audioVerified.load() ? 1 : 0;
    out_state->dolby_vision_output_verified = 0;
    out_state->dolby_atmos_output_verified = 0;
    std::lock_guard<std::mutex> lock(player->stateMutex);
    copyText(out_state->decoder, sizeof(out_state->decoder), player->decoderName.c_str());
    copyText(out_state->renderer, sizeof(out_state->renderer), player->rendererName.c_str());
    copyText(out_state->reason, sizeof(out_state->reason), player->reason.c_str());
    return YCORE_OK;
}

bool ycore_mac_ffmpeg_is_closed(const ycore_mac_ffmpeg_player_t *player) {
    return !player || player->closed.load();
}

void ycore_mac_ffmpeg_close(ycore_mac_ffmpeg_player_t *player) {
    if (!player) return;
    player->stopRequested.store(true);
    player->closed.store(true);
    player->control.notify_all();
    if (player->worker.joinable()) {
        player->worker.join();
    }
    if (player->ui) {
        [player->ui teardown];
        player->ui = nil;
    }
}

void ycore_mac_ffmpeg_destroy(ycore_mac_ffmpeg_player_t *player) {
    if (!player) return;
    ycore_mac_ffmpeg_close(player);
    delete player;
}

} // extern "C"
