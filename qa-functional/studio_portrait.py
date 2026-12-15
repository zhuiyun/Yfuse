"""Check the new server sheet on tall, compact and landscape displays with a clean profile."""
import time
import features as ui
from studio import PKG, record, report, stats, preferences, player, server


def check_form(name):
    ui.wait("登录服务器", 20)
    ui.snap(name)
    stats.setdefault("displays", {})[name] = {
        "pixels": ui.size(),
        "submit": any("登录" in ui.labels(n) for n in ui.nodes(ui.snapshot())),
    }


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
    record("player", player)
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
        if ui.find(ui.snapshot(), "登录服务器") is None:
            ui.tap(ui.grab("添加服务器"))
        time.sleep(2)
        check_form("compact")
        for _ in range(2):
            ui.shell("input", "swipe", 334, 740, 334, 270, 530)
            time.sleep(1)
        ui.wait("密码", 20)
        ui.snap("compact-end")
        stats["displays"]["compact"]["scrolled_to_password"] = True
        ui.shell("wm", "size", "1400x720")
        time.sleep(5)
        if ui.find(ui.snapshot(), "登录服务器") is None:
            ui.tap(ui.grab("添加服务器"))
        ui.wait("登录服务器", 20)
        ui.snap("landscape")
        stats["displays"]["landscape"] = {
            "pixels": ui.size(),
            "submit": any("登录" in ui.labels(n) for n in ui.nodes(ui.snapshot())),
        }
        if any(not r.get("completed") or r.get("recording_error") for r in stats["sessions"].values()):
            raise RuntimeError("Incomplete settings or form scene")
        if not all(v["submit"] for v in stats["displays"].values()):
            raise RuntimeError("Login action is not visible")
    finally:
        ui.shell("settings", "put", "system", "font_scale", "1")
        ui.shell("wm", "size", "720x1568")
        ui.shell("wm", "density", "300")
        report()
        ui.shell("pm", "clear", PKG)


if __name__ == "__main__":
    probe()
