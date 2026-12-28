"""Exercise empty onboarding, incomplete input and wide layout on one disposable profile."""
import time
import features as ui
from studio import OUT, PKG, report, stats, record, profile_row

def still(name):
    time.sleep(1.7)
    tree = ui.snapshot()
    if not any(n.get("package") == PKG for n in ui.nodes(tree)):
        raise RuntimeError("Expected Yfuse window")
    (OUT / (name + ".png")).write_bytes(ui.adb("exec-out", "screencap", "-p", output=True))
    stats.setdefault("screens", {})[name] = {"ime": ui.keyboard_visible(), "size": ui.size()}
    report()

def form():
    ui.tap(ui.grab(["添加服务器", "添加"]))
    ui.wait("服务器地址", 25)
    still("empty-form")
    fields = [n for n in ui.nodes(ui.snapshot()) if n.get("class", "").endswith("EditText")]
    if len(fields) < 2:
        raise LookupError("address field")
    ui.tap(fields[1])
    still("input")
    ui.shell("input", "text", "127.0.0.1")
    still("editing")
    ui.hide_keyboard()
    tree = ui.snapshot()
    stats["incomplete"] = {"login_label_present":any("登录" in ui.labels(n) for n in ui.nodes(tree))}
    for node in ui.nodes(tree):
        if "登录" in ui.labels(node):
            ui.tap(node)
            break
    still("incomplete")
    ui.field("用户名", "Demo")
    ui.hide_keyboard()
    still("ready")
    submit = ui.find(ui.snapshot(), "登录")
    stats["submitted"] = submit is not None
    if submit is not None:
        ui.tap(submit)
        time.sleep(4)
    still("feedback")
    ui.pressback()
    still("back")

def wide():
    for label, name in [("观看", "watch"), ("媒体库", "media"), ("服务器", "servers"), ("我的", "profile")]:
        ui.root(label)
        still("wide-" + name)
    ui.tap(profile_row("外观与交互"))
    ui.wait("主题", 20)
    still("wide-settings")

def first_home():
    ui.root("首页")
    still("first-home")

def keyboard():
    ui.tap(ui.grab(["添加服务器", "添加"]))
    ui.wait("登录服务器", 25)
    still("land-before")
    edits = [n for n in ui.nodes(ui.snapshot()) if n.get("class", "").endswith("EditText")]
    ui.tap(edits[0])
    time.sleep(2)
    ui.shell("input", "text", "Cinema")
    still("land-edit")
    tree = ui.snapshot()
    stats["screens"]["land-edit"]["visible_edits"] = sum(
        n.get("class", "").endswith("EditText") for n in ui.nodes(tree))
    ui.hide_keyboard()
    still("land-after")

if ui.shell("getprop", "ro.kernel.qemu").strip() != "1":
    raise RuntimeError("Use a disposable Android emulator for this test")

ui.shell("wm", "size", "720x1568")
ui.shell("wm", "density", "300")
ui.shell("wm", "dismiss-keyguard")
ui.shell("settings", "put", "secure", "show_ime_with_hard_keyboard", "1")
for key in ["window_animation_scale", "transition_animation_scale", "animator_duration_scale"]:
    ui.shell("settings", "put", "global", key, 1)
ui.shell("svc", "wifi", "disable")
ui.shell("svc", "data", "disable")
time.sleep(15)
assert "Success" in ui.adb("install", "studio.apk", t=150)
assert "Success" in ui.shell("pm", "clear", PKG)
try:
    ui.launch()
    record("first-home", first_home)
    for tab, name in [("观看","watch"), ("媒体库","media-tab"), ("服务器","servers")]:
        ui.root(tab)
        still(name)
    record("validation", form)
    ui.shell("wm", "size", "1600x1000")
    ui.shell("wm", "density", "240")
    time.sleep(5)
    ui.launch()
    record("tablet", wide)
    ui.shell("wm", "size", "1400x720")
    ui.shell("wm", "density", "300")
    time.sleep(5)
    ui.launch()
    ui.root("服务器")
    record("keyboard", keyboard)
finally:
    report()
    ui.shell("pm", "clear", PKG)
