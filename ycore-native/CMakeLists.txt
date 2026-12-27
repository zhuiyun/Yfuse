cmake_minimum_required(VERSION 3.20)
project(ycore_native LANGUAGES C CXX)

option(YCORE_IOS "Include the iOS YCore AVFoundation/EDR/Dolby backend" OFF)
if(APPLE AND YCORE_IOS)
    add_library(ycore STATIC src/ycore.cpp src/ycore_build.cpp)
else()
    add_library(ycore SHARED src/ycore.cpp src/ycore_build.cpp)
endif()

target_include_directories(ycore PUBLIC include)
target_compile_features(ycore PUBLIC cxx_std_17)
if(MSVC)
    target_compile_options(ycore PRIVATE /W4 /EHsc)
else()
    target_compile_options(ycore PRIVATE -Wall -Wextra -Wpedantic -Werror)
endif()
target_compile_definitions(ycore PRIVATE YCORE_BUILDING_LIBRARY=1)
set_target_properties(ycore PROPERTIES CXX_VISIBILITY_PRESET hidden VISIBILITY_INLINES_HIDDEN YES)

option(YCORE_MAC_DESKTOP "Include the macOS YCore playback, EDR HDR/Dolby, and Keychain bridge" OFF)
option(YCORE_MAC_FFMPEG "Link pinned static FFmpeg into macOS YCore for MKV and 302 direct playback" OFF)
set(YCORE_MAC_FFMPEG_PREFIX "" CACHE PATH "Install prefix of static macOS FFmpeg libraries")
if(APPLE AND YCORE_MAC_DESKTOP)
    enable_language(OBJCXX)
    target_sources(ycore PRIVATE src/apple_hdr_dolby.mm src/mac_desktop.mm)
    target_include_directories(ycore PRIVATE src "$ENV{JAVA_HOME}/include" "$ENV{JAVA_HOME}/include/darwin")
    set_source_files_properties(src/apple_hdr_dolby.mm src/mac_desktop.mm
        PROPERTIES COMPILE_OPTIONS "-fobjc-arc;-Wno-deprecated-declarations")
    target_link_libraries(ycore PRIVATE
        "-framework Foundation" "-framework CoreFoundation"
        "-framework AppKit" "-framework AVKit" "-framework AVFoundation"
        "-framework AudioToolbox" "-framework CoreAudio"
        "-framework CoreMedia" "-framework CoreVideo" "-framework Security")
    if(YCORE_MAC_FFMPEG)
        if(NOT EXISTS "${YCORE_MAC_FFMPEG_PREFIX}/lib/libavformat.a")
            message(FATAL_ERROR "YCORE_MAC_FFMPEG=ON requires static FFmpeg at YCORE_MAC_FFMPEG_PREFIX (${YCORE_MAC_FFMPEG_PREFIX})")
        endif()
        target_sources(ycore PRIVATE src/mac_ffmpeg_player.mm)
        target_compile_definitions(ycore PRIVATE YCORE_MAC_FFMPEG=1)
        target_include_directories(ycore SYSTEM PRIVATE "${YCORE_MAC_FFMPEG_PREFIX}/include")
        set_source_files_properties(src/mac_ffmpeg_player.mm
            PROPERTIES COMPILE_OPTIONS "-fobjc-arc;-Wno-deprecated-declarations")
        target_link_libraries(ycore PRIVATE
            "${YCORE_MAC_FFMPEG_PREFIX}/lib/libavformat.a"
            "${YCORE_MAC_FFMPEG_PREFIX}/lib/libavcodec.a"
            "${YCORE_MAC_FFMPEG_PREFIX}/lib/libswresample.a"
            "${YCORE_MAC_FFMPEG_PREFIX}/lib/libswscale.a"
            "${YCORE_MAC_FFMPEG_PREFIX}/lib/libavutil.a"
            "-framework VideoToolbox" "-framework QuartzCore"
            z bz2 iconv)
    endif()
endif()

if(APPLE AND YCORE_IOS)
    enable_language(OBJCXX)
    target_sources(ycore PRIVATE src/apple_hdr_dolby.mm src/ios_player.mm)
    target_include_directories(ycore PRIVATE src)
    set_source_files_properties(src/apple_hdr_dolby.mm src/ios_player.mm
        PROPERTIES COMPILE_OPTIONS "-fobjc-arc;-Wno-deprecated-declarations")
    target_link_libraries(ycore PRIVATE
        "-framework Foundation" "-framework CoreFoundation"
        "-framework UIKit" "-framework AVKit" "-framework AVFoundation"
        "-framework AudioToolbox" "-framework CoreMedia"
        "-framework CoreVideo" "-framework QuartzCore" "-framework Security")
endif()

option(YCORE_WIN_DESKTOP "Include the Windows Media Foundation YCore backend" OFF)
if(WIN32 AND YCORE_WIN_DESKTOP)
    target_sources(ycore PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../windowsApp/native/WindowsMedia.cpp")
    target_compile_definitions(ycore PRIVATE _WIN32_WINNT=0x0A00)
    target_link_libraries(ycore PRIVATE mfplat mfuuid ole32 oleaut32 user32)
endif()

option(YCORE_BUILD_TESTS "Build host-side YCore ABI tests" ON)
if(YCORE_BUILD_TESTS AND NOT YCORE_IOS)
    enable_testing()
    add_executable(ycore_test tests/ycore_test.cpp)
    target_link_libraries(ycore_test PRIVATE ycore)
    target_compile_features(ycore_test PRIVATE cxx_std_17)
    if(MSVC)
        target_compile_options(ycore_test PRIVATE /W4 /EHsc)
    else()
        target_compile_options(ycore_test PRIVATE -Wall -Wextra -Wpedantic -Werror)
    endif()
    add_test(NAME ycore_test COMMAND ycore_test)
endif()
