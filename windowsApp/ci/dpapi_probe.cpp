// No window, media URL, persistent key store, or user data needed.
#define NOMINMAX
#include <windows.h>
#include <dpapi.h>
#include <cstring>

int main() {
    static_assert(sizeof(void*) == 8);
    BYTE fixture[] = "Yfuse ephemeral DPAPI test";
    DATA_BLOB input{sizeof(fixture), fixture}, ciphertext{}, opened{};
    if (!CryptProtectData(&input, nullptr, nullptr, nullptr, nullptr,
                          CRYPTPROTECT_UI_FORBIDDEN, &ciphertext)) return 1;
    const bool valid = CryptUnprotectData(&ciphertext, nullptr, nullptr, nullptr, nullptr,
                                          CRYPTPROTECT_UI_FORBIDDEN, &opened) &&
        opened.cbData == sizeof(fixture) && std::memcmp(fixture, opened.pbData, sizeof(fixture)) == 0;
    LocalFree(opened.pbData);
    LocalFree(ciphertext.pbData);
    if (!valid) return 2;
    return 0;
}
