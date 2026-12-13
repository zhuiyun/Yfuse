"""Run only with qa-scrub's disposable, network-isolated Emby fixture and a fresh emulator."""
import subprocess
import sys
import time
from pathlib import Path

from PIL import Image, ImageOps
import features as ui
from studio import OUT, PKG, record, report, stats

ART = Path("composeApp/src/androidMain/assets/widget-preview")
TITLES = {"Orbit": "space", "Horizon": "lake", "Midnight": "rain", "Voyager": "breakout-astronaut"}


def generate():
    folder = Path("qa-media")
    folder.mkdir(exist_ok=True)
    for name, art in TITLES.items():
        image = Image.open(ART / (art + ".webp")).convert("RGB")
        ImageOps.fit(image, (600, 900)).save(folder / (name + ".jpg"), quality=92)
        ImageOps.fit(image, (1280, 720)).save(folder / (name + "-fanart.jpg"), quality=92)
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", str(folder / (name + "-fanart.jpg")),
                        "-f", "lavfi", "-i", "sine=frequency=260", "-vf",
                        "zoompan=z='1+0.0004*on':x='iw/2-iw/zoom/2':y='ih/2-ih/zoom/2':d=960:s=960x540:fps=24",
                        "-t", "40", "-c:v", "libx264", "-crf", "18", "-pix_fmt", "yuv420p",
                        "-preset", "veryfast", "-g", "24", "-c:a", "aac", "-movflags", "faststart",
                        str(folder / (name + ".mp4"))], check=True)


def edit(label, value):
    # Six simultaneous EditTexts on the tall portrait device, in Compose traversal order.
    index = ["显示名称", "服务器地址", "端口", "路径", "用户名", "密码"].index(label)
    for _ in range(3):
        r = ui.adb("shell", "am", "instrument", "-w", "-e", "mode", "studioField", "-e", "slot", index,
                   "-e", "payload", value, "qa.yfuse.gesture/.Driver", t=30)
        if "outcome=filled" in r:
            time.sleep(.9)
            return
        ui.hide_keyboard()
        time.sleep(2)
    raise RuntimeError("Fixture field not ready")


def login():
    ui.tap(ui.grab("添加服务器"))
    ui.wait(["登录服务器", "服务器地址"], 30)
    time.sleep(2)
    stats["phase"] = "address"
    edit("服务器地址", "http://127.0.0.1:18196/emby")
    stats["phase"] = "user"
    edit("用户名", "seekqa")
    stats["phase"] = "password"
    edit("密码", Path("qa-emby-local/local.secret").read_text().strip())
    stats["phase"] = "name"
    edit("显示名称", "Cinema")
    ui.hide_keyboard()
    time.sleep(1)
    labels = [w for n in ui.nodes(ui.snapshot()) for w in ui.labels(n)]
    stats["fields_confirmed"] = {"host": any("127.0.0.1" in w for w in labels),
                                 "port": "18196" in labels, "user": "seekqa" in labels,
                                 "proxy": "/emby" in labels}
    stats["phase"] = "submit"
    tree = ui.snapshot()
    stats["submit_visible"] = ui.find(tree, ["登录", "连接到服务器"]) is not None
    ui.tap(ui.grab(["登录", "连接到服务器"]))
    time.sleep(5)
    stats["phase"] = "verify"
    for _ in range(10):
        tree = ui.snapshot()
        if ui.find(tree, ["媒体库", "我的服务器"]) is not None and ui.find(tree, ["登录服务器", "服务器地址"]) is None:
            return
        time.sleep(1)
    raise RuntimeError("Fixture login could not be confirmed")


def library():
    ui.root("媒体库")
    for _ in range(5):
        tree = ui.snapshot()
        if ui.find(tree, list(TITLES)) is not None:
            return
        album = ui.find(tree, "Seek")
        if album is not None:
            ui.tap(album)
        time.sleep(1)
    ui.wait(list(TITLES), 20)


def details():
    ui.tap(ui.grab(list(TITLES)))
    ui.wait(["播放", "立即播放", "从头播放", "继续播放", "演职人员"], 35)
    time.sleep(2.5)
    ui.snap("detail")
    ui.shell("input", "swipe", 330, 948, 330, 450, 720)
    time.sleep(2)
    ui.pressback()
    time.sleep(1.5)


def main():
    ui.shell("wm", "size", "720x1660")
    ui.shell("wm", "density", "260")
    ui.shell("wm", "dismiss-keyguard")
    # Coil refuses fresh image loads without an active Android network. Only fictional data is used.
    ui.shell("svc", "wifi", "enable")
    ui.shell("svc", "data", "disable")
    ui.adb("reverse", "tcp:18196", "tcp:18196")
    assert "Success" in ui.adb("install", "-r", "studio.apk", t=150)
    assert "Success" in ui.shell("pm", "clear", PKG)
    time.sleep(12)
    ui.launch()
    # Never start a recorder on a credential page, even for the local fixture.
    try:
        login()
    except RuntimeError:
        if stats.get("phase") not in {"address", "user", "password", "name"}:
            raise
        # Activity recreation or an IME transition can temporarily hide the editable nodes.
        assert "Success" in ui.shell("pm", "clear", PKG)
        stats["field_retry"] = True
        ui.launch()
        login()
    stats["phase"] = "library"
    library()
    stats["fixture_login"] = True
    time.sleep(5)
    if not any("Cinema" in word for node in ui.nodes(ui.snapshot()) for word in ui.labels(node)):
        raise RuntimeError("Missing demo server label")
    ui.snap("library")
    record("collection", details)
    shot = stats["sessions"]["collection"]
    if not shot.get("completed") or shot.get("recording_error"):
        raise RuntimeError("Incomplete library scene")
    stats["phase"] = "edit"
    ui.root("服务器")
    more = next(n for n in ui.nodes(ui.snapshot()) if any("更多操作" in v for v in ui.labels(n)))
    ui.tap(more)
    ui.tap(ui.wait("管理"))
    ui.tap(ui.wait("编辑服务器"))
    ui.wait("服务器地址")
    stats["edit_opened"] = True
    edit("显示名称", "Studio")
    ui.tap(ui.grab("保存修改"))
    ui.wait(["Studio", "Studio更多操作"], 25)
    stats["rename"] = True
    stats["phase"] = "complete"


if __name__ == "__main__":
    if "--generate" in sys.argv:
        generate()
    else:
        try:
            main()
        except Exception as exc:
            stats["error"] = type(exc).__name__
            # Expose only allowlisted markers, input positions and counts.
            tree = ui.snapshot()
            stats["visible"] = [k for k in ("服务器地址", "用户名", "密码", "登录", "连接到服务器", "添加服务器",
                                         "管理", "编辑服务器", "媒体库", "Seek", *TITLES) if ui.find(tree, k) is not None]
            stats["feedback"] = [k for k in ("用户名或密码", "登录失败", "超时", "不可达", "拒绝", "证书", "无法连接",
                                         "地址", "校验", "网络", "失败", "无效", "密码错误", "端口", "输入", "Studio")
                             if any(k in w for n in ui.nodes(tree) for w in ui.labels(n))]
            stats["inputs"] = sum(n.get("class", "").endswith("EditText") for n in ui.nodes(tree))
            print("Review isolated fixture stage", stats.get("phase"), type(exc).__name__)
            sys.exit(1)
        finally:
            report()
            ui.shell("pm", "clear", PKG)
