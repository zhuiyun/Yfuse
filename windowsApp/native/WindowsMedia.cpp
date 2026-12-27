// One YCore session, owned by the JVM's dedicated MTA worker. MF callbacks
// can outlive a session, so they only write to their own reference-counted flags.
#define NOMINMAX
#include <windows.h>
#include <mfapi.h>
#include <mfidl.h>
#include <mfmediaengine.h>
#include <wrl.h>
#include <algorithm>
#include <atomic>
#include <cmath>
#include "ycore/ycore.h"

using namespace Microsoft::WRL;

namespace {
struct Events final : RuntimeClass<RuntimeClassFlags<ClassicCom>, IMFMediaEngineNotify> {
    std::atomic<bool> failed{false}, frame{false}, buffering{true}, metadata{false};
    HRESULT STDMETHODCALLTYPE EventNotify(DWORD event, DWORD_PTR param, DWORD) override {
        switch (event) {
            case MF_MEDIA_ENGINE_EVENT_NOTIFYSTABLESTATE:
                SetEvent(reinterpret_cast<HANDLE>(param));
                break;
            case MF_MEDIA_ENGINE_EVENT_LOADEDMETADATA: metadata = true; break;
            case MF_MEDIA_ENGINE_EVENT_FIRSTFRAMEREADY: frame = true; break;
            case MF_MEDIA_ENGINE_EVENT_WAITING: buffering = true; break;
            case MF_MEDIA_ENGINE_EVENT_CANPLAY:
            case MF_MEDIA_ENGINE_EVENT_SEEKED:
            case MF_MEDIA_ENGINE_EVENT_PLAYING: buffering = false; break;
            case MF_MEDIA_ENGINE_EVENT_ERROR: failed = true; break;
        }
        return S_OK;
    }
};

ComPtr<IMFMediaEngine> media;
ComPtr<Events> events;
ycore_session_t* session = nullptr;
HWND window = nullptr;
int64_t resume = 0;
bool initialized = false;

int32_t classifyMfError() {
    if (!media) return YCORE_FAILURE_UNKNOWN;
    ComPtr<IMFMediaError> error;
    if (FAILED(media->GetError(&error)) || !error) return YCORE_FAILURE_UNKNOWN;
    switch (error->GetErrorCode()) {
        case MF_MEDIA_ENGINE_ERR_NETWORK: return YCORE_FAILURE_NETWORK;
        case MF_MEDIA_ENGINE_ERR_DECODE: return YCORE_FAILURE_DECODER;
        case MF_MEDIA_ENGINE_ERR_SRC_NOT_SUPPORTED: return YCORE_FAILURE_CONTAINER;
        default: return YCORE_FAILURE_UNKNOWN;
    }
}

int32_t openMedia(void*, const ycore_media_request_t* request) {
    ComPtr<IMFAttributes> attrs;
    ComPtr<IMFMediaEngineClassFactory> factory;
    events = Make<Events>();
    if (!events || FAILED(MFCreateAttributes(&attrs, 2)) ||
        FAILED(attrs->SetUnknown(MF_MEDIA_ENGINE_CALLBACK, events.Get())) ||
        FAILED(attrs->SetUINT64(MF_MEDIA_ENGINE_PLAYBACK_HWND, reinterpret_cast<UINT_PTR>(window))) ||
        FAILED(CoCreateInstance(CLSID_MFMediaEngineClassFactory, nullptr, CLSCTX_INPROC_SERVER,
                                IID_PPV_ARGS(factory.GetAddressOf()))) ||
        FAILED(factory->CreateInstance(0, attrs.Get(), &media))) return YCORE_ERROR_ENGINE_OPEN;
    const int count = MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, request->uri, -1, nullptr, 0);
    if (count <= 1) return YCORE_ERROR_INVALID_ARGUMENT;
    BSTR url = SysAllocStringLen(nullptr, count - 1);
    if (!url) return YCORE_ERROR_INTERNAL;
    MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, request->uri, -1, url, count);
    resume = request->start_position_ms;
    HRESULT hr = media->SetSource(url);
    SysFreeString(url);
    return SUCCEEDED(hr) ? YCORE_OK : YCORE_ERROR_ENGINE_OPEN;
}

int32_t play(void*) { return SUCCEEDED(media->Play()) ? YCORE_OK : YCORE_ERROR_NOT_READY; }
int32_t pauseMedia(void*) { return SUCCEEDED(media->Pause()) ? YCORE_OK : YCORE_ERROR_NOT_READY; }
int32_t seek(void*, int64_t ms) {
    resume = 0;
    return SUCCEEDED(media->SetCurrentTime(ms / 1000.0)) ? YCORE_OK : YCORE_ERROR_NOT_READY;
}
int32_t setSpeed(void*, float speed) {
    if (!media || speed < 0.25f || speed > 4.0f) return YCORE_ERROR_INVALID_ARGUMENT;
    media->SetDefaultPlaybackRate(static_cast<double>(speed));
    return SUCCEEDED(media->SetPlaybackRate(static_cast<double>(speed))) ? YCORE_OK : YCORE_ERROR_NOT_READY;
}
int64_t millis(double value) {
    return std::isfinite(value) && value > 0 && value < 9e15 ? static_cast<int64_t>(value * 1000) : 0;
}
int64_t bufferedMillis() {
    ComPtr<IMFMediaTimeRange> ranges;
    if (!media || FAILED(media->GetBuffered(&ranges)) || !ranges) return 0;
    const DWORD count = ranges->GetLength();
    int64_t maxEnd = 0;
    for (DWORD i = 0; i < count; ++i) {
        double endSec = 0.0;
        if (SUCCEEDED(ranges->GetEnd(i, &endSec))) {
            maxEnd = std::max(maxEnd, millis(endSec));
        }
    }
    return maxEnd;
}
int32_t poll(void*, ycore_state_t* state) {
    if (events->metadata && resume > 0 && seek(nullptr, resume) != YCORE_OK) events->failed = true;
    RECT rect{};
    ComPtr<IMFMediaEngineEx> display;
    if (GetClientRect(window, &rect) && rect.right && rect.bottom && SUCCEEDED(media.As(&display))) {
        display->UpdateVideoStream(nullptr, &rect, nullptr);
    }
    state->position_ms = millis(media->GetCurrentTime());
    state->duration_ms = millis(media->GetDuration());
    state->buffered_position_ms = bufferedMillis();
    const double rate = media->GetPlaybackRate();
    state->speed = (std::isfinite(rate) && rate > 0.0) ? static_cast<float>(rate) : 1.0f;
    state->playing = !media->IsPaused() && !media->IsEnded();
    state->buffering = events->buffering;
    state->video_output_verified = events->frame && !resume && !media->IsSeeking();
    if (events->failed) {
        state->phase = YCORE_PHASE_FAILED;
        state->failure_category = classifyMfError();
    } else if (media->IsEnded()) state->phase = YCORE_PHASE_ENDED;
    else state->phase = state->video_output_verified ? YCORE_PHASE_READY : YCORE_PHASE_PREPARING;
    return YCORE_OK;
}
void closeMedia(void*) {
    if (media) media->Shutdown();
    media.Reset();
    events.Reset();
}
}

#define EXPORT extern "C" __declspec(dllexport)
EXPORT void winClose() {
    if (session) ycore_session_destroy(session);
    session = nullptr;
    closeMedia(nullptr);
    if (initialized) {
        MFShutdown();
        CoUninitialize();
        initialized = false;
    }
}
EXPORT int winOpen(HWND target, const char* url, int64_t start) {
    winClose();
    if (!IsWindow(target) || !url || FAILED(CoInitializeEx(nullptr, COINIT_MULTITHREADED))) return 0;
    if (FAILED(MFStartup(MF_VERSION))) { CoUninitialize(); return 0; }
    initialized = true;
    window = target;
    session = ycore_session_create();
    ycore_engine_registration_t engine{};
    engine.struct_size = sizeof(engine);
    engine.abi_version = YCORE_ABI_VERSION;
    engine.name = "YCore Windows";
    engine.route = YCORE_ROUTE_SYSTEM;
    engine.capabilities = YCORE_CAP_REMOTE_URL | YCORE_CAP_HARDWARE_VIDEO | YCORE_CAP_NATIVE_WINDOW;
    engine.vtable.struct_size = sizeof(engine.vtable);
    engine.vtable.abi_version = YCORE_ABI_VERSION;
    engine.vtable.open = openMedia;
    engine.vtable.play = play;
    engine.vtable.pause = pauseMedia;
    engine.vtable.seek_to = seek;
    engine.vtable.set_speed = setSpeed;
    engine.vtable.poll_state = poll;
    engine.vtable.close = closeMedia;
    if (!session || ycore_session_register_engine(session, &engine) != YCORE_OK ||
        ycore_session_open_values(session, "media", url, "", "", "desktop", start, 1,
                                  YCORE_CAP_NATIVE_WINDOW) != YCORE_OK) {
        winClose();
        return 0;
    }
    return 1;
}
EXPORT void winSeek(int64_t ms) { if (session) ycore_session_seek_to(session, ms); }
EXPORT void winPause(int paused) {
    if (!session) return;
    if (paused) ycore_session_pause(session);
    else ycore_session_play(session);
}
EXPORT void winSetSpeed(float speed) {
    if (session && speed >= 0.25f && speed <= 4.0f) ycore_session_set_speed(session, speed);
}
EXPORT void winSetVolume(float volume, int muted) {
    if (!media) return;
    const double clamped = std::clamp(static_cast<double>(volume), 0.0, 1.0);
    media->SetVolume(clamped);
    media->SetMuted(muted ? TRUE : FALSE);
}
EXPORT void winState(int64_t* out) {
    ycore_state_t s{};
    s.struct_size = sizeof(s);
    s.abi_version = YCORE_ABI_VERSION;
    if (!session || ycore_session_tick(session) != YCORE_OK ||
        ycore_session_get_state(session, &s) != YCORE_OK) {
        out[0] = YCORE_PHASE_FAILED;
        return;
    }
    out[0] = s.phase;
    out[1] = s.position_ms;
    out[2] = s.duration_ms;
    out[3] = s.playing;
    out[4] = s.buffering;
    out[5] = s.video_output_verified;
}
