// Link the same five bridge functions as JNA, without creating a player window.
#define NOMINMAX
#include <windows.h>
#include <mfapi.h>
#include <mfidl.h>
#include <mfmediaengine.h>
#include <cstdint>
#include <cstdio>

extern "C" {
__declspec(dllimport) int winOpen(HWND, const char*, int64_t);
__declspec(dllimport) void winState(int64_t*);
__declspec(dllimport) void winSeek(int64_t);
__declspec(dllimport) void winPause(int);
__declspec(dllimport) void winClose();
}

int main() {
    static_assert(sizeof(void*) == 8);
    // Link all five bridge entry points. An absent HWND must not start playback.
    int64_t state[6]{};
    if (winOpen(nullptr, "", 0) != 0) return 3;
    winPause(1);
    winSeek(0);
    winClose();
    winState(state);
    if (state[0] != 4 || state[5] != 0) return 4;

    // A server image may ship the SDK but not have the media engine registered.
    const HRESULT init = CoInitializeEx(nullptr, COINIT_MULTITHREADED);
    if (FAILED(init)) return 5;
    HRESULT result = MFStartup(MF_VERSION);
    if (SUCCEEDED(result)) {
        IMFMediaEngineClassFactory* factory = nullptr;
        result = CoCreateInstance(CLSID_MFMediaEngineClassFactory, nullptr, CLSCTX_INPROC_SERVER,
                                  IID_PPV_ARGS(&factory));
        if (factory) factory->Release();
        MFShutdown();
    }
    CoUninitialize();
    if (FAILED(result)) {
        std::printf("Media Foundation startup or engine factory unavailable (HRESULT 0x%08lX)\n",
                    static_cast<unsigned long>(result));
        return 6;
    }
    std::puts("YCore bridge and Media Foundation factory ready (no decoding tested)");
    return 0;
}
