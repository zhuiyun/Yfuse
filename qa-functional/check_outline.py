import time
import features as ui
from studio import OUT, PKG, preferences, report

def take(name):
    time.sleep(1.8)
    (OUT / ("outline-" + name + ".png")).write_bytes(ui.adb("exec-out", "screencap", "-p", output=True))

def check(name):
    ui.root("服务器")
    ui.tap(ui.grab(["添加服务器", "添加"]))
    ui.wait("服务器地址", 25)
    take(name)
    ui.tap(ui.grab("Jellyfin"))
    take(name + "-choice")
    tree = ui.snapshot()
    node = ui.find(tree, "media.example.com")
    fields = [n for n in ui.nodes(tree) if n.get("class", "").endswith("EditText")]
    if node is not None:
        ui.tap(node)
    elif len(fields) >= 2:
        ui.tap(fields[1])
    else:
        ui.shell("input", "tap", 408, 702)
    take(name + "-focus")

ui.shell("wm", "size", "720x1568")
ui.shell("wm", "density", "300")
ui.shell("wm", "dismiss-keyguard")
ui.shell("settings", "put", "secure", "show_ime_with_hard_keyboard", "0")
ui.shell("svc", "wifi", "disable")
ui.shell("svc", "data", "disable")
time.sleep(18)
assert "Success" in ui.adb("install", "studio.apk", t=150)
assert "Success" in ui.shell("pm", "clear", PKG)
try:
    try:
        ui.launch()
    except LookupError:
        ui.launch()
    check("dark")
    ui.launch()
    ui.root("我的")
    preferences()
    check("light")
finally:
    report()
    ui.shell("pm", "clear", PKG)
