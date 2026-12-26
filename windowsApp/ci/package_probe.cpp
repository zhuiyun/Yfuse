// Inspect installer metadata through read-only Windows APIs. Never run an installer.
#define NOMINMAX
#define UNICODE
#define _UNICODE
#include <windows.h>
#include <msi.h>
#include <msiquery.h>
#include <winver.h>
#include <cstdio>
#include <string>
#include <vector>

static std::wstring property(MSIHANDLE db, const wchar_t* name) {
    const auto query = std::wstring(L"SELECT `Value` FROM `Property` WHERE `Property` = '") + name + L"'";
    PMSIHANDLE view, record;
    wchar_t value[256]{};
    DWORD count = 256;
    if (MsiDatabaseOpenViewW(db, query.c_str(), &view) != ERROR_SUCCESS ||
        MsiViewExecute(view, 0) != ERROR_SUCCESS ||
        MsiViewFetch(view, &record) != ERROR_SUCCESS ||
        MsiRecordGetStringW(record, 1, value, &count) != ERROR_SUCCESS) return {};
    return value;
}

static std::wstring productVersion(const wchar_t* path) {
    DWORD unused = 0;
    std::vector<BYTE> data(GetFileVersionInfoSizeW(path, &unused));
    if (data.empty() || !GetFileVersionInfoW(path, 0, static_cast<DWORD>(data.size()), data.data())) return {};
    void* raw = nullptr;
    UINT bytes = 0;
    if (!VerQueryValueW(data.data(), L"\\", &raw, &bytes) || bytes < sizeof(VS_FIXEDFILEINFO)) return {};
    auto info = static_cast<const VS_FIXEDFILEINFO*>(raw);
    if (info->dwSignature != 0xFEEF04BD || LOWORD(info->dwProductVersionLS) != 0) return {};
    return std::to_wstring(HIWORD(info->dwProductVersionMS)) + L"." +
           std::to_wstring(LOWORD(info->dwProductVersionMS)) + L"." +
           std::to_wstring(HIWORD(info->dwProductVersionLS));
}

int wmain(int argc, wchar_t** argv) {
    if (argc != 5) return 1;
    const std::wstring expected = argv[1];
    if (productVersion(argv[2]) != expected || productVersion(argv[3]) != expected) {
        std::puts("Launcher or installer EXE product version mismatch");
        return 2;
    }
    PMSIHANDLE db, summary;
    if (MsiOpenDatabaseW(argv[4], MSIDBOPEN_READONLY, &db) != ERROR_SUCCESS) return 3;
    if (property(db, L"ProductName") != L"Yfuse" || property(db, L"ProductVersion") != expected ||
        _wcsicmp(property(db, L"UpgradeCode").c_str(), L"{321B6DB1-09FD-44C0-A01E-4BC30C5732C1}") != 0) {
        std::puts("MSI identity, version or upgrade code mismatch");
        return 4;
    }
    wchar_t value[256]{};
    DWORD count = 256;
    UINT type = 0;
    constexpr UINT templateProperty = 7; // PID_TEMPLATE
    if (MsiGetSummaryInformationW(db, nullptr, 0, &summary) != ERROR_SUCCESS ||
        MsiSummaryInfoGetPropertyW(summary, templateProperty, &type, nullptr, nullptr, value, &count) != ERROR_SUCCESS ||
        std::wstring(value).substr(0, 4) != L"x64;") return 5;
    return 0;
}
