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


def visit(label, name):
    ui.tap(ui.grab(label, 4))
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
        ui.adb("pull", path, OUT / (name + ".mp4"), t=90)
        gfx = ui.shell("dumpsys", "gfxinfo", PKG)
        section["gfx"] = [s.strip() for s in gfx.splitlines() if
                          re.match(r"\s*(Total frames rendered:|Janky frames:|\d+th percentile:)", s)]
        mem = ui.shell("dumpsys", "meminfo", PKG)
        section["memory"] = re.findall(r"TOTAL PSS:\s*(\d+)", mem)
        report()


def server():
    visit(["添加服务器", "添加"], "add")
    for provider in ("Jellyfin", "Emby"):
        ui.tap(ui.grab(provider))
        time.sleep(1)
    ui.shell("input", "swipe", 396, 1020, 396, 425, 460)
    time.sleep(1)
    ui.snap("fields")


def watching():
    visit("发现", "discover")
    for _ in range(2):
        ui.shell("input", "swipe", 370, 975, 370, 420, 520)
        time.sleep(1.6)


def tabs():
    for tab in ["观看", "媒体库", "服务器", "我的"]:
        ui.tap(ui.dock(ui.snapshot(), tab))
        time.sleep(1.25)
    ui.snap("profile")
    ui.shell("input", "swipe", 355, 955, 355, 330, 680)
    time.sleep(1)
    ui.snap("profile2")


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
    record("nav", tabs)
    ui.root("服务器")
    record("server", server)
    ui.root("观看")
    record("watching", watching)
    for name, keys in [("list", ["我的片单"]), ("appearance", ["外观与交互", "外观设置"]),
                       ("player", ["播放设置", "播放与字幕", "播放与兼容"]),
                       ("calendar", ["追剧日历"]), ("addons", ["组件管理", "Stremio 插件", "插件"])]:
        ui.root("我的")
        record(name, lambda: visit(keys, name))


if __name__ == "__main__":
    try:
        main()
    finally:
        report()
        ui.shell("pm", "clear", PKG)

