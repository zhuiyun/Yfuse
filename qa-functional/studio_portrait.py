"""Light theme and display stress probes, prior to isolated fixture sign-in."""
import time
import features as ui
from studio import OUT, PKG, record, report, stats, preferences, server


def probe():
    ui.shell("wm", "size", "720x1568")
    ui.shell("wm", "density", "300")
    ui.shell("wm", "dismiss-keyguard")
    ui.shell("svc", "wifi", "disable")
    ui.shell("svc", "data", "disable")
    time.sleep(18)
    assert "Success" in ui.adb("install", "studio.apk", t=150)
    assert "Success" in ui.shell("pm", "clear", PKG)
    try:
        ui.launch()
    except LookupError:
        ui.launch()
    ui.root("我的")
    record("theme", preferences)
    ui.root("服务器")
    record("portrait", server)
    try:
        ui.shell("settings", "put", "system", "font_scale", "1.3")
        ui.shell("wm", "size", "640x1060")
        ui.shell("wm", "density", "300")
        time.sleep(5)
        if ui.find(ui.snapshot(), "服务器地址") is None:
            ui.tap(ui.grab("添加服务器"))
        time.sleep(2)
        ui.snap("compact")
        for _ in range(2):
            ui.shell("input", "swipe", 334, 740, 334, 270, 530)
            time.sleep(1)
        ui.snap("compact-end")
        ui.shell("wm", "size", "1400x720")
        time.sleep(5)
        ui.snap("landscape")
    finally:
        ui.shell("settings", "put", "system", "font_scale", "1")
        ui.shell("wm", "size", "720x1568")
        ui.shell("wm", "density", "300")
        report()
        ui.shell("pm", "clear", PKG)


if __name__ == "__main__":
    probe()
