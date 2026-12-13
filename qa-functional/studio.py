"""Clean public demo only. Never accept a server, account, or pre-existing device data."""
import hashlib
import json
from pathlib import Path
import re
import subprocess
import time

import features as ui

OUT = Path("studio")
PKG = ui.pkg = "com.yfuse"
ui.out = OUT
OUT.mkdir(exist_ok=True)
stats = {"apk": hashlib.sha256(Path("studio.apk").read_bytes()).hexdigest(), "sessions": {}}


def report():
    (OUT / "audit.json").write_text(json.dumps(stats, ensure_ascii=False, indent=2))


def visit(label, name, expected=None):
    ui.tap(ui.grab(label, 4))
    if expected:
        ui.wait(expected, 25)
    time.sleep(1.5)
    ui.snap(name)


def record(name, fn):
    ui.shell("dumpsys", "gfxinfo", PKG, "reset")
    path = "/sdcard/" + name + ".mp4"
    process = subprocess.Popen(["adb", "shell", "screenrecord", "--time-limit", "115",
                                "--bit-rate", "6500000", path])
    start = time.monotonic()
    section = stats["sessions"][name] = {}
    time.sleep(1)
    try:
        fn()
        time.sleep(1.5)
        section["completed"] = True
    except Exception as exc:
        section["error"] = type(exc).__name__
        ui.snap(name + "-stop")
    finally:
        section["elapsed"] = round(time.monotonic() - start, 2)
        subprocess.run(["adb", "shell", "pkill", "-INT", "screenrecord"], check=False)
        process.wait(timeout=25)
        target = OUT / (name + ".mp4")
        ui.adb("pull", path, target, t=90)
        if process.returncode not in (0, 130) or target.stat().st_size < 1000:
            section["recording_error"] = True
        gfx = ui.shell("dumpsys", "gfxinfo", PKG)
        section["gfx"] = [s.strip() for s in gfx.splitlines() if
                          re.match(r"\s*(Total frames rendered:|Janky frames:|\d+th percentile:)", s)]
        mem = ui.shell("dumpsys", "meminfo", PKG)
        section["memory"] = re.findall(r"TOTAL PSS:\s*(\d+)", mem)
        report()


def server():
    visit(["添加服务器", "添加"], "add", ["服务器地址", "Jellyfin"])
    for provider in ("Jellyfin", "Plex", "Emby"):
        ui.tap(ui.grab(provider))
        time.sleep(1)
    ui.shell("input", "swipe", 396, 1020, 396, 425, 460)
    time.sleep(1)
    ui.snap("fields")


def tabs():
    for tab in ["观看", "媒体库", "服务器", "我的"]:
        ui.tap(ui.dock(ui.snapshot(), tab))
        time.sleep(1.25)
    ui.snap("profile")


def measure():
    # Keep screenrecord and hierarchy polling out of the timing interval.
    ui.root("服务器")
    coords = {}
    tree = ui.snapshot()
    for tab in ("观看", "媒体库", "服务器", "我的"):
        coords[tab] = ui.coords(ui.dock(tree, tab))
    ui.shell("dumpsys", "gfxinfo", PKG, "reset")
    for name in ("观看", "媒体库", "我的", "服务器") * 2:
        ui.shell("input", "tap", *coords[name])
        time.sleep(2.5)
    result = ui.shell("dumpsys", "gfxinfo", PKG)
    stats["unrecorded_nav"] = [s.strip() for s in result.splitlines()
                               if re.match(r"\s*(Total frames rendered:|Janky frames:|\d+th percentile:)", s)]
    report()


def playlist():
    visit("我的片单", "list", ["观看历史", "想看"])
    for tab in ["收藏", "观看历史", "想看"]:
        ui.tap(ui.grab(tab))
        time.sleep(.65)


def preferences():
    # A cropped label near the status bar can still be in the accessibility tree.
    for _ in range(4):
        node = ui.find(ui.snapshot(), "外观与交互")
        if node is not None and 150 < ui.coords(node)[1] < 940:
            break
        ui.shell("input", "swipe", 360, 320, 360, 1010, 500)
        time.sleep(1.4)
    visit(["外观与交互", "外观设置"], "appearance", "主题")
    ui.tap(ui.grab("浅色"))
    time.sleep(2.2)
    ui.wait("浅色")
    ui.snap("light")


def player():
    visit(["播放设置", "播放与字幕", "播放与兼容"], "player", "默认倍速")
    ui.tap(ui.grab("默认倍速"))
    time.sleep(2)
    ui.snap("speeds")


def main():
    ui.shell("wm", "size", "720x1280")
    ui.shell("wm", "density", "280")
    ui.shell("input", "keyevent", 224)
    ui.shell("wm", "dismiss-keyguard")
    for key in ["window_animation_scale", "transition_animation_scale", "animator_duration_scale"]:
        ui.shell("settings", "put", "global", key, 1)
    # No restored accounts, feeds, real metadata or incoming notifications.
    ui.shell("svc", "wifi", "disable")
    ui.shell("svc", "data", "disable")
    time.sleep(12)
    assert "Success" in ui.adb("install", "studio.apk", t=150)
    assert "Success" in ui.shell("pm", "clear", PKG)
    launch = ui.adb("shell", "am", "start", "-W", "-n", PKG + "/.MainActivity", t=90)
    stats["cold_ms"] = re.findall(r"TotalTime:\s*(\d+)", launch)
    report()
    ui.wait(["我的", "服务器", "媒体库"], 80)
    ui.snap("start")
    measure()
    for tab, name, fn in [
        ("服务器", "server", server),
        ("服务器", "nav", tabs),
        ("观看", "calendar", lambda: visit("追剧日历", "calendar", ["返回", "今天"])),
        ("我的", "list", playlist),
        ("我的", "appearance", preferences),
        ("服务器", "light-server", server),
        ("我的", "player", player),
        ("我的", "downloads", lambda: visit(["下载与离线库", "下载中心"], "downloads", "返回")),
        ("我的", "danmaku", lambda: visit("弹幕设置", "danmaku", "返回")),
        ("我的", "together", lambda: visit("一起看", "together", ["登录账号", "返回"])),
    ]:
        try:
            ui.root(tab)
            record(name, fn)
        except Exception as exc:
            stats["sessions"][name] = {"error": type(exc).__name__}
            report()
    if any(not r.get("completed") or r.get("recording_error") for r in stats["sessions"].values()):
        raise RuntimeError("One or more guided scenes are incomplete. Check audit.json.")


if __name__ == "__main__":
    try:
        main()
    finally:
        report()
        ui.shell("pm", "clear", PKG)

