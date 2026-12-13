"""Offline playback matrix. Verify pictures by decoding the clock painted in the source."""
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import re
import subprocess as sp
import threading
import time
import sys

from ext_run import marker, screen, rail
import features as ui
from studio import PKG, OUT, record, report, stats

sys.path.insert(0, "qa-scrub")
from fixture import create

MEDIA = Path("media-fixtures")
MATRIX = {"avc.mp4": "mp4", "hevc10.mkv": "x-matroska", "vp9.webm": "webm",
          "av1.mp4": "mp4", "stream.m3u8": "mpegurl"}


def generate():
    MEDIA.mkdir(exist_ok=True)
    create(str(MEDIA / "avc.mp4"), 60, "A")
    for name, options in {
        "hevc10.mkv": "-c:v libx265 -preset ultrafast -pix_fmt yuv420p10le -g 16 -c:a aac",
        "vp9.webm": "-c:v libvpx-vp9 -speed 7 -deadline realtime -g 16 -c:a libopus",
        "av1.mp4": "-c:v libaom-av1 -cpu-used 8 -row-mt 1 -threads 3 -g 16 -c:a aac",
        "stream.m3u8": "-c copy -f hls -hls_time 4 -hls_list_size 0",
    }.items():
        sp.run(["ffmpeg", "-v", "error", "-y", "-i", "avc.mp4", *options.split(), name],
               cwd=MEDIA, check=True)
    # A second, original animated sequence for a clean player demonstration.
    sp.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i",
            "mandelbrot=size=960x540:rate=24:end_pts=700:end_scale=0.002",
            "-f", "lavfi", "-i", "sine=frequency=110", "-t", "30",
            "-vf", "hue=h=184:s=1.35,format=yuv420p", "-c:v", "libx264",
            "-preset", "veryfast", "-crf", "18", "-g", "24", "-c:a", "aac",
            "-movflags", "faststart", "Continuum.mp4"], cwd=MEDIA, check=True)


class Server(SimpleHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        path = MEDIA / self.path.lstrip("/")
        if path.parent != MEDIA or not path.is_file():
            return self.send_error(404)
        size = path.stat().st_size
        match = re.fullmatch(r"bytes=(\d+)-(\d*)", self.headers.get("Range", ""))
        lo, hi = (int(match[1]), min(size - 1, int(match[2] or size - 1))) if match else (0, size - 1)
        if lo > hi:
            return self.send_error(416)
        self.send_response(206 if match else 200)
        if match:
            self.send_header("Content-Range", f"bytes {lo}-{hi}/{size}")
        self.send_header("Content-Type", self.guess_type(path.name))
        self.send_header("Content-Length", str(hi - lo + 1))
        self.send_header("Accept-Ranges", "bytes")
        self.end_headers()
        with path.open("rb") as f:
            f.seek(lo)
            try:
                self.wfile.write(f.read(hi - lo + 1))
            except (ConnectionResetError, BrokenPipeError):
                pass


def open_clip(name):
    ui.shell("am", "force-stop", PKG)
    ui.shell("am", "start", "-a", "android.intent.action.VIEW", "-n",
             PKG + "/com.yfuse.feature.player.ExternalPlaybackActivity",
             "-t", ("application/vnd.apple.mpegurl" if name.endswith(".m3u8") else "video/" + MATRIX.get(name, "mp4")), "-d", "http://127.0.0.1:18207/" + name)
    time.sleep(2)
    for _ in range(4):
        node = ui.find(ui.snapshot(), ["打开", "Open", "允许", "Allow"])
        if node is not None:
            ui.tap(node)
            break
        if screen().width > 800:
            break


def advancing(target=0, wait=23):
    start = time.monotonic()
    first = None
    while time.monotonic() - start < wait:
        image = screen()
        pts = marker(image) if image.width > image.height else None
        elapsed = time.monotonic() - start
        if pts is not None and target - 2 <= pts <= target + elapsed + 5:
            if first is None:
                first = pts
            elif .375 <= pts - first < elapsed + 2:
                return [first, pts]
        time.sleep(.35)
    return None


def seek(row, precise):
    for _ in range(4):
        bounds = rail(ui.snapshot())
        if bounds:
            x0, y0, x1, y1 = bounds
            y = (y0 + y1) // 2
            x, end = x0 + (x1-x0)//5, x0 + (x1-x0)*2//3
            row["bar"] = bounds
            row["origin_seconds"] = marker(screen())
            if precise:
                result = ui.adb("shell", "am", "instrument", "-w", "-e", "x", x, "-e", "end", end,
                                "-e", "y", y, "-e", "moves", 12, "qa.yfuse.gesture/.Driver", t=38)
                row["injected"] = "outcome=injected" in result
                if not row["injected"]:
                    return None
            else:
                ui.shell("input", "swipe", x, y, end, y, 360)
            return advancing(40, 16)
        img = screen()
        ui.shell("input", "tap", int(img.width*.49), int(img.height*.35))
        time.sleep(.35)


def showcase():
    time.sleep(3)
    img = screen()
    ui.shell("input", "tap", img.width//2, img.height//3)
    time.sleep(2.5)
    ui.shell("input", "swipe", img.width//4, img.height//2, img.width*2//3, img.height//2, 700)
    time.sleep(4)


def main():
    ui.shell("wm", "size", "720x1280")
    ui.shell("wm", "density", "280")
    ui.shell("settings", "put", "secure", "immersive_mode_confirmations", "confirmed")
    ui.shell("settings", "put", "secure", "accessibility_interactive_ui_timeout_ms", "12000")
    ui.shell("wm", "dismiss-keyguard")
    ui.shell("svc", "wifi", "disable")
    ui.shell("svc", "data", "disable")
    assert "Success" in ui.adb("install", "studio.apk", t=120)
    assert "Success" in ui.shell("pm", "clear", PKG)
    ui.adb("reverse", "tcp:18207", "tcp:18207")
    server = ThreadingHTTPServer(("127.0.0.1", 18207), partial(Server, directory=MEDIA))
    threading.Thread(target=server.serve_forever, daemon=True).start()
    outcomes = stats["media"] = {}
    cases = ["av1.mp4"] * 3 if "--av1" in sys.argv else list(MATRIX)
    for index, name in enumerate(cases):
        key = str(index) + "-" + name
        row = outcomes[key] = {}
        try:
            open_clip(name)
            row["decoded_seconds"] = advancing()
            if row["decoded_seconds"]:
                row["precise"] = "--av1" not in sys.argv or index != 0
                row["after_drag_seconds"] = seek(row, row["precise"])
            img = screen()
            img.thumbnail((800, 480))
            img.save(OUT / (key + ".png"))
        except Exception as exc:
            row["error"] = type(exc).__name__
        print(name, row, flush=True)
        report()
    if "--av1" not in sys.argv:
        open_clip("Continuum.mp4")
        time.sleep(4)
        if screen().width > 800:
            record("continuum", showcase)
    server.shutdown()
    if "--av1" not in sys.argv and not stats["sessions"].get("continuum", {}).get("completed"):
        raise RuntimeError("Missing player demonstration")
    if not all(row.get("after_drag_seconds") for row in outcomes.values()):
        raise RuntimeError("Review playback matrix. No unconfirmed result is a pass.")


if __name__ == "__main__":
    if "--generate" in sys.argv:
        generate()
    else:
        try:
            main()
        finally:
            report()
            ui.shell("pm", "clear", PKG)
