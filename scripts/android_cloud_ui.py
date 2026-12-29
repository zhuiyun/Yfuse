"""Evidence-first checks of a pinned, unmodified APK on a disposable emulator.

No account credentials, server tokens, cloud restore, production build or publishing.
Passing captures establish page reachability only; screenshots need visual review.
Emulator timing/memory observations are not physical-device performance benchmarks.
"""
from __future__ import annotations

import argparse
from datetime import datetime, timedelta, timezone
import hashlib
import json
import math
import os
from pathlib import Path
import re
import struct
import subprocess
import time
import traceback
import xml.etree.ElementTree as ET
import zipfile

PACKAGE = "com.yfuse"
CERT_SHA256 = "373e36d363965b6c1ae0a68c3db9537831d137ea6c38f094608bf243e7be3e84"
TAB_LABELS = {"Browse": "媒体库", "Watching": "观看", "Servers": "服务器", "Profile": "我的"}
LIBRARY_EMPTY = "连接你的媒体库"
HISTORY_EMPTY = "还没有播放记录"


class EnvironmentBlocked(RuntimeError):
    pass


def boot_readiness_evidence(device_utc, uptime_raw, boot_log):
    """Parse supported shell counters and a current-boot, framework-tagged u0 callback."""
    now = datetime.strptime(device_utc, "%Y-%m-%dT%H:%M:%S").replace(tzinfo=timezone.utc)
    if now.year <= 1970:
        raise ValueError("Emulator wall clock is uninitialized")
    lines = uptime_raw.splitlines()
    fields = lines[0].split() if lines else []
    if len(fields) != 2 or any(not re.fullmatch(r"[0-9]+(?:\.[0-9]+)?", value) for value in fields):
        raise ValueError("Invalid emulator uptime counters")
    uptime, idle = map(float, fields)
    if not all(math.isfinite(value) for value in (uptime, idle)) or uptime <= 0:
        raise ValueError("Non-finite or nonpositive emulator uptime")
    boot_started = now - timedelta(seconds=uptime)
    pattern = re.compile(
        r"([0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2}\.[0-9]{3})"
        r"[ \t]+\+0000[ \t]+[0-9]+[ \t]+[0-9]+[ \t]+I[ \t]+(?:ActivityManager|UserController)[ \t]*:"
        r"[ \t]*Finished processing BOOT_COMPLETED for u0[ \t]*"
    )
    marker = None
    for line in boot_log.splitlines():
        match = pattern.fullmatch(line)
        if match:
            stamp = datetime.strptime(match.group(1), "%Y-%m-%d %H:%M:%S.%f").replace(tzinfo=timezone.utc)
            # Two seconds cover the shell date's one-second resolution and command ordering.
            if boot_started - timedelta(seconds=2) <= stamp <= now + timedelta(seconds=2):
                marker = line
    return {"uptime_seconds": uptime, "combined_idle_seconds": idle, "boot_completed": marker}


def command(args, *, timeout=60, check=True, binary=False, include_stderr=False):
    result = subprocess.run(args, capture_output=True, timeout=timeout)
    if check and result.returncode:
        raise RuntimeError(f"Command failed ({result.returncode}): {args[0]}: " +
                           (result.stdout + result.stderr).decode(errors="replace")[-3000:])
    if binary:
        return result.stdout
    output = result.stdout + result.stderr if include_stderr else result.stdout
    return output.decode(errors="replace").strip()


def sdk_tool(name):
    sdk = Path(os.environ.get("ANDROID_HOME", os.environ.get("ANDROID_SDK_ROOT", "")))
    candidates = sorted((sdk / "build-tools").glob(f"*/{name}"), reverse=True)
    if not candidates:
        raise EnvironmentBlocked(f"Android SDK tool unavailable: {name}")
    return str(candidates[0])


def nodes_for(root, label):
    return [node for node in root.iter("node") if node.get("enabled") != "false" and
            label in (node.get("text"), node.get("content-desc"))]


def center(node):
    values = [int(value) for value in re.findall(r"-?\d+", node.get("bounds", ""))]
    if len(values) != 4 or values[2] <= values[0] or values[3] <= values[1]:
        raise RuntimeError("UI target has no usable bounds")
    return ((values[0] + values[2]) // 2, (values[1] + values[3]) // 2)


class Session:
    ui_package = PACKAGE

    def __init__(self, output, expected, source_run, expected_api=None):
        self.expected = expected
        self.expected_api = expected_api
        self.output = output
        self.serial = ""
        self.cases = []
        self.summary = {"scope": "unauthenticated UI smoke, not full acceptance",
                        "baseline": f"Yfuse {expected['versionName']} ({expected['versionCode']})", "cases": self.cases,
                        "source_run": source_run, "performance_valid": False,
                        "not_tested": ["account login/restore", "real media library",
                                       "playback/seek/subtitles", "downloads/order/live updates",
                                       "physical-device performance", "long-duration stability"]}

    def adb(self, *args, **kwargs):
        return command(["adb", "-s", self.serial, *args], **kwargs)

    def save(self):
        (self.output / "summary.json").write_text(json.dumps(self.summary, ensure_ascii=False, indent=2))

    def case(self, name, operation):
        began = time.monotonic()
        try:
            detail = operation()
            row = {"name": name, "status": "passed", "detail": detail}
        except Exception as error:
            row = {"name": name, "status": "blocked" if isinstance(error, EnvironmentBlocked) else "failed",
                   "detail": str(error)}
            self.cases.append(row)
            self.save()
            print(json.dumps(row, ensure_ascii=False), flush=True)
            raise
        row["elapsed_seconds_observation"] = round(time.monotonic() - began, 2)
        self.cases.append(row)
        self.save()
        print(json.dumps(row, ensure_ascii=False), flush=True)
        return detail

    def verify_apk(self, directory):
        apks = list(directory.rglob("*.apk"))
        matching = [p for p in apks if hashlib.sha256(p.read_bytes()).hexdigest() == self.expected["sha256"]]
        if len(matching) != 1:
            raise EnvironmentBlocked("Exactly one APK matching the pinned SHA-256 is required")
        self.apk = matching[0]
        signature = command([sdk_tool("apksigner"), "verify", "--verbose", "--print-certs", str(self.apk)])
        (self.output / "apk-signature.txt").write_text(signature)
        certificates = set(re.findall(r"certificate SHA-256 digest: ([a-fA-F0-9]{64})", signature))
        if {digest.lower() for digest in certificates} != {CERT_SHA256}:
            raise EnvironmentBlocked("Production signing certificate differs from the expected baseline")
        badging = command([sdk_tool("aapt"), "dump", "badging", str(self.apk)])
        (self.output / "apk-badging.txt").write_text(badging)
        package_line = next((line for line in badging.splitlines() if line.startswith("package:")), "")
        fields = dict(re.findall(r"(\w+)='([^']*)'", package_line))
        if (fields.get("name") != PACKAGE or fields.get("versionCode") != str(self.expected["versionCode"])
                or fields.get("versionName") != self.expected["versionName"]):
            raise EnvironmentBlocked("APK identity/version mismatch")
        with zipfile.ZipFile(self.apk) as archive:
            abis = sorted({p.split("/")[1] for p in archive.namelist() if p.startswith("lib/") and p.endswith(".so")})
        return {"sha256": self.expected["sha256"], "certificate": CERT_SHA256, "abis": abis}

    def connect(self):
        devices = command(["adb", "devices"]).splitlines()[1:]
        available = [line.split()[0] for line in devices if line.strip().endswith("\tdevice")]
        if len(available) != 1 or not available[0].startswith("emulator-"):
            raise EnvironmentBlocked("Requires exactly one disposable Android emulator; refuses physical devices")
        self.serial = available[0]
        if self.adb("shell", "getprop", "ro.kernel.qemu") != "1":
            raise EnvironmentBlocked("Target is not a QEMU emulator")
        if self.adb("shell", "getprop", "sys.boot_completed") != "1":
            raise EnvironmentBlocked("Android boot incomplete")
        properties = self.adb("shell", "getprop")
        (self.output / "device-properties.txt").write_text(properties)
        result = {key: self.adb("shell", "getprop", key) for key in
                  ["ro.build.version.sdk", "ro.product.cpu.abilist", "ro.dalvik.vm.native.bridge"]}
        # A release gate names each API level it covers; a mislabelled system image must not
        # stand in for one (Android 17 images carry a minor version, android-37.0).
        if self.expected_api is not None and result["ro.build.version.sdk"] != str(self.expected_api):
            raise EnvironmentBlocked(f"Emulator reports API {result['ro.build.version.sdk'] or 'unknown'}; "
                                     f"this check requires API {self.expected_api}")
        if "arm64-v8a" not in result["ro.product.cpu.abilist"].split(","):
            raise EnvironmentBlocked("System image does not advertise ARM64 ABI translation")
        self.original = {key: self.adb("shell", "settings", "get", "system", key) for key in
                         ["font_scale", "accelerometer_rotation", "user_rotation"]}
        night = re.search(r"Night mode: (\w+)", self.adb("shell", "cmd", "uimode", "night", check=False))
        self.original_night = night.group(1) if night and night.group(1) in ("yes", "no", "auto") else "auto"
        return result

    def install(self):
        installed = self.adb("shell", "pm", "list", "packages", PACKAGE)
        if f"package:{PACKAGE}" in installed.splitlines():
            raise EnvironmentBlocked("Requires a clean emulator; refuses overwriting an existing installation")
        result = self.adb("install", "--no-streaming", str(self.apk), timeout=180)
        if "Success" not in result:
            raise EnvironmentBlocked("APK install did not report success: " + result)
        self.adb("logcat", "-c")
        self.adb("shell", "input", "keyevent", "82")
        return result

    def wait_for_boot_load(self, timeout=180):
        """Wait for this boot's final broadcast and observed idle capacity before installing."""
        # The runner waits only for sys.boot_completed. Actual API 35/36/37 captures show
        # the final u0 callback later, with CPU activity continuing after it. /proc/uptime
        # supplies combined idle CPU seconds (docs.kernel.org/filesystems/proc.html).
        # Require >=1 CPU-equivalent idle capacity over three post-boot intervals, not a
        # guessed CPU percentage/core count. This is an environment prerequisite, not an
        # app-performance claim; all app timeouts and failure checks remain independent.
        # dumpsys cpuinfo is cached on these images and is retained ONLY as diagnostics.
        began = time.monotonic()
        samples = []
        stable = 0
        previous = None
        while time.monotonic() - began < timeout:
            sample = {"elapsed_seconds": round(time.monotonic() - began, 2)}
            def read(*args):
                remaining = timeout - (time.monotonic() - began)
                if remaining <= 0:
                    raise TimeoutError("Emulator boot readiness budget exhausted")
                return self.adb(*args, timeout=max(1, min(10, remaining)))
            try:
                sample["boot_log"] = read("logcat", "-d", "-b", "system", "-v", "threadtime", "-v", "UTC", "-v", "year",
                                          "-s", "UserController:I", "ActivityManager:I", "*:S")
                sample["uptime_load"] = read("shell", "cat", "/proc/uptime", "/proc/loadavg")
                sample["device_utc"] = read("shell", "date", "-u", "+%Y-%m-%dT%H:%M:%S")
                sample.update(boot_readiness_evidence(sample["device_utc"], sample["uptime_load"], sample["boot_log"]))
                if previous is not None:
                    elapsed = sample["uptime_seconds"] - previous["uptime_seconds"]
                    idle = sample["combined_idle_seconds"] - previous["combined_idle_seconds"]
                    if elapsed <= 0 or idle < 0:
                        raise ValueError("Emulator uptime counters reset or did not advance")
                    sample["idle_cpu_equivalents"] = idle / elapsed
                    interval_ready = (sample["boot_completed"] and previous["boot_completed"] and
                                      5 <= elapsed <= 30 and idle / elapsed >= 1)
                    stable = stable + 1 if interval_ready else 0
                if previous is None or stable >= 3:
                    sample["cpuinfo_note"] = "Cached system diagnostic; not a current-load readiness measurement"
                    try:
                        sample["cpuinfo"] = read("shell", "dumpsys", "cpuinfo")
                    except Exception as error:
                        sample["cpuinfo_error"] = str(error)
            except Exception as error:
                sample["error"] = str(error)
                samples.append(sample)
                (self.output / "boot-readiness.json").write_text(json.dumps(samples, indent=2))
                raise EnvironmentBlocked("Cannot establish emulator boot readiness; see boot-readiness.json") from error
            sample["consecutive_idle_intervals"] = stable
            samples.append(sample)
            (self.output / "boot-readiness.json").write_text(json.dumps(samples, indent=2))
            if stable >= 3 and time.monotonic() - began < timeout:
                return {"samples": len(samples), "idle_cpu_equivalents": sample["idle_cpu_equivalents"],
                        "boot_completed": sample["boot_completed"], "evidence": "boot-readiness.json"}
            previous = sample
            time.sleep(min(5, max(0, timeout - (time.monotonic() - began))))
        raise EnvironmentBlocked(f"Emulator boot readiness not established within {timeout} seconds; see boot-readiness.json")

    def tree(self):
        path = "/sdcard/yfuse-cloud-window.xml"
        errors = []
        attempts = [("--compressed",), ("--windows",), (), ("--windows", "--compressed"), ("--windows",)]
        for attempt, flags in enumerate(attempts):
            self.adb("shell", "rm", "-f", path)
            try:
                # After rotation the active-window shortcut can return a null root while the
                # app still owns the focused window. Ask the platform for that window directly.
                status = self.adb("shell", "uiautomator", "dump", *flags, path, timeout=30, include_stderr=True)
                value = self.adb("shell", "cat", path, check=False)
                if not value.startswith("<"):
                    raise RuntimeError(status or "uiautomator did not create a hierarchy")
                root = ET.fromstring(value)
                if "--windows" in flags:
                    windows = root.findall("./display[@id='0']//window")
                    app_windows = [w for w in windows if w.get("type") == "TYPE_APPLICATION"
                                   and any(n.get("package") == self.ui_package for n in w.findall("./hierarchy//node"))]
                    window = next((w for w in app_windows if w.get("focused") == "true"), None)
                    if window is None and len(app_windows) == 1 and self.focused_app():
                        window = app_windows[0]
                    if window is None:
                        (self.output / "hierarchy-unavailable-windows.xml").write_text(value)
                        raise RuntimeError("No accessible focused app window: " + str([
                            (w.get("title"), w.get("type"), w.get("focused")) for w in windows]))
                    root = window.find("hierarchy")
                    value = ET.tostring(root, encoding="unicode")
                return root, value
            except Exception as error:
                errors.append(f"attempt {attempt + 1}: {error}")
                time.sleep(2)
        (self.output / "hierarchy-capture-errors.txt").write_text("\n".join(errors))
        raise EnvironmentBlocked("UI hierarchy capture failed after five attempts; see screenshots/logs")

    def wait_label(self, label, timeout=45, *, include_tree=False):
        end = time.monotonic() + timeout
        last = ""
        while time.monotonic() < end:
            try:
                root, value = self.tree()
                targets = nodes_for(root, label)
                if targets:
                    return (root, value) if include_tree else targets
                # Notification prompts may appear on an otherwise clean API 33+ install.
                for node in root.iter("node"):
                    if node.get("resource-id", "").endswith(":id/permission_allow_button"):
                        self.adb("shell", "input", "tap", *map(str, center(node)))
                        break
            except Exception as error:
                last = str(error)
            time.sleep(1)
        raise RuntimeError(f"UI label not found: {label}; {last}")

    def tap(self, label, hierarchy=None):
        # Only reuse a snapshot from the same foreground frame, before sending any input.
        targets = nodes_for(hierarchy[0], label) if hierarchy is not None else self.wait_label(label)
        # Prefer the bottom tab if another heading has the same label.
        point = max((center(node) for node in targets), key=lambda p: p[1])
        self.adb("shell", "input", "tap", *map(str, point))
        time.sleep(2)

    def focused_app(self):
        windows = self.adb("shell", "dumpsys", "window")
        return [line.strip() for line in windows.splitlines()
                if "mCurrentFocus=" in line and f"{self.ui_package}/" in line]

    def capture(self, name, hierarchy=None):
        png = self.adb("exec-out", "screencap", "-p", binary=True)
        if png[:8] != b"\x89PNG\r\n\x1a\n":
            raise RuntimeError("Invalid screenshot output")
        (self.output / f"{name}.png").write_bytes(png)
        root, value = hierarchy if hierarchy is not None else self.tree()
        if not any(node.get("package") == self.ui_package for node in root.iter("node")):
            raise RuntimeError("Yfuse is not represented in the foreground UI hierarchy")
        focus = self.focused_app()
        if not focus:
            raise RuntimeError("Yfuse is not the focused application")
        (self.output / f"{name}.xml").write_text(value)
        width, height = struct.unpack(">II", png[16:24])
        pid = self.adb("shell", "pidof", self.ui_package, check=False)
        if not pid:
            raise RuntimeError("App process is missing")
        return {"screenshot": f"{name}.png", "ui_tree": f"{name}.xml",
                "width": width, "height": height, "pid": pid, "focus": focus}

    def launch(self, *, open_profile=False):
        result = self.adb("shell", "am", "start", "-W", "-n", f"{self.ui_package}/{PACKAGE}.MainActivity", timeout=90)
        (self.output / "launch.txt").write_text(result)
        if "Status: ok" not in result:
            raise RuntimeError("Launch did not report Status: ok")
        hierarchy = self.wait_label("我的", timeout=60, include_tree=True)
        frame = self.capture("01-launch", hierarchy)
        if open_profile:
            self.tap("我的", hierarchy)
        return frame

    def navigate(self, label, marker, name):
        self.tap(label)
        self.wait_label(marker)
        return self.capture(name)

    def back(self):
        self.adb("shell", "input", "keyevent", "4")
        time.sleep(2)
        self.wait_label("我的")

    def personal_lists(self):
        # Find the real profile entry even when the settings header fills a small viewport.
        for _ in range(8):
            root, _ = self.tree()
            if nodes_for(root, "我的片单"):
                break
            width, height = map(int, re.search(r"(\d+)x(\d+)", self.adb("shell", "wm", "size")).groups())
            self.adb("shell", "input", "swipe", str(width // 2), str(height * 3 // 4),
                     str(width // 2), str(height // 3), "400")
            time.sleep(1)
        self.tap("我的片单")
        self.wait_label("搜索片单")
        self.wait_label("想看什么，先记在这里")
        captures = [self.capture("03a-personal-watch-later")]
        # A clean signed-out install has no personal records; each tab must show its own
        # honest empty state rather than filling it with example media or another collection.
        for label, marker, name in (
            ("收藏，0 项", "还没有收藏", "03b-personal-favorites"),
            ("历史，0 项", "还没有观看记录", "03c-personal-history"),
        ):
            self.tap(label)
            self.wait_label(marker)
            captures.append(self.capture(name))
        self.tap("搜索片单")
        self.wait_label("收起搜索")
        captures.append(self.capture("03d-personal-search"))
        self.tap("收起搜索")
        root, _ = self.tree()
        if nodes_for(root, "导入片单"):
            raise RuntimeError("A clean install without servers offers an unavailable personal import")
        self.back()
        self.wait_label("服务器")
        captures.append(self.capture("03e-personal-back"))
        return {"captures": captures, "limit": "clean-install empty lists; existing records are not seeded"}

    def watching(self):
        self.tap(TAB_LABELS["Watching"])
        self.wait_label("追剧日历")
        self.wait_label(HISTORY_EMPTY)
        return self.capture("05a-watching")

    def discovery(self, name="05b-discovery"):
        # The former Home content remains a secondary destination of the Watching tab.
        self.tap(TAB_LABELS["Watching"])
        self.wait_label(HISTORY_EMPTY)
        self.tap("发现")
        self.wait_label("返回媒体库")
        self.wait_label("发现")
        return self.capture(name)

    def discovery_back(self):
        self.back()
        self.wait_label(HISTORY_EMPTY)
        return self.capture("05c-discovery-back")

    def configuration(self, name, *settings):
        for args in settings:
            self.adb("shell", *args)
        time.sleep(3)
        try:
            return self.capture(name)
        except EnvironmentBlocked:
            # On Android 15 a stalled status-bar rotation can leave UiAutomation with
            # just TYPE_SYSTEM even though WindowManager still focuses MainActivity.
            # Keep the first screenshot and the failed dump. A fresh foreground
            # capture must pass the same package, hierarchy and focus assertions.
            if (name != "07-landscape" or str(self.expected_api) != "35"
                    or not (self.output / "hierarchy-capture-errors.txt").is_file()
                    or not self.focused_app()):
                raise
            pid = self.adb("shell", "pidof", self.ui_package, check=False)
            if not pid:
                raise RuntimeError("App process is missing after rotation")
            try:
                self.adb("shell", "cmd", "statusbar", "expand-notifications")
                time.sleep(1)
            finally:
                self.adb("shell", "cmd", "statusbar", "collapse")
            time.sleep(3)
            recovered = self.capture("07a-landscape-refocused")
            if recovered["pid"] != pid:
                raise RuntimeError("App process changed during landscape capture")
            return {**recovered, "initial_screenshot": f"{name}.png",
                    "hierarchy_retry": "Re-established status bar focus on API 35"}

    def landscape(self):
        # Preserve the original time-based capture. A later UI tree can already contain
        # Discovery while the first screenshot still shows only the window background.
        first = self.configuration("07-landscape",
                                   ("settings", "put", "system", "accelerometer_rotation", "0"),
                                   ("settings", "put", "system", "user_rotation", "1"))
        tree = self.wait_label("发现", include_tree=True)
        settled = self.capture("07b-landscape-content", hierarchy=tree)
        if settled["width"] <= settled["height"]:
            raise RuntimeError("Discovery did not reach landscape orientation")
        return {**first, "after_discovery_visible": settled}

    def offline(self):
        self.adb("shell", "svc", "wifi", "disable")
        self.adb("shell", "svc", "data", "disable")
        time.sleep(5)
        (self.output / "offline-connectivity.txt").write_text(self.adb("shell", "dumpsys", "connectivity"))
        try:
            return self.capture("09-network-disabled-ui")
        finally:
            self.adb("shell", "svc", "wifi", "enable")
            self.adb("shell", "svc", "data", "enable")

    def soak(self, seconds):
        begin = time.monotonic()
        cycles = 0
        first_pid = self.adb("shell", "pidof", PACKAGE)
        while time.monotonic() - begin < seconds:
            self.adb("shell", "input", "keyevent", "3")
            time.sleep(2)
            self.adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
            time.sleep(3)
            pid = self.adb("shell", "pidof", PACKAGE, check=False)
            if pid != first_pid:
                raise RuntimeError(f"Process changed during short foreground/background smoke: {first_pid} -> {pid}")
            cycles += 1
        return {"cycles": cycles, "duration_seconds": round(time.monotonic() - begin, 2),
                "capture": self.capture("10-background-return"),
                "limit": "short unauthenticated smoke; not long-duration or playback stability"}

    def layout_probe(self):
        # Discovery intentionally hides the dock; return to its Watching origin first.
        self.back()
        self.wait_label(HISTORY_EMPTY)
        captures = [self.navigate(TAB_LABELS["Browse"], LIBRARY_EMPTY, "layout-library-empty"),
                    self.discovery("layout-discovery")]
        for scale in ("1.0", "1.3"):
            self.adb("shell", "settings", "put", "system", "user_rotation", "0")
            self.adb("shell", "settings", "put", "system", "font_scale", scale)
            self.adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
            time.sleep(5)
            self.adb("shell", "settings", "put", "system", "user_rotation", "1")
            began = time.monotonic()
            # Avoid hierarchy dumps between frames: their idle waits alter capture timing.
            for target in (1, 3, 10):
                time.sleep(max(0, target - (time.monotonic() - began)))
                observed = time.monotonic() - began
                name = f"layout-font-{scale}-landscape-{target}s"
                png = self.adb("exec-out", "screencap", "-p", binary=True)
                if png[:8] != b"\x89PNG\r\n\x1a\n":
                    raise RuntimeError("Invalid layout probe screenshot")
                (self.output / f"{name}.png").write_bytes(png)
                width, height = struct.unpack(">II", png[16:24])
                captures.append({"screenshot": f"{name}.png", "width": width, "height": height,
                                 "seconds_after_rotation_command": round(observed, 3)})
            root, value = self.tree()
            (self.output / f"layout-font-{scale}-landscape.xml").write_text(value)
        self.adb("shell", "settings", "put", "system", "font_scale", "1.0")
        self.adb("shell", "wm", "size", "1600x2560")
        self.adb("shell", "wm", "density", "320")
        time.sleep(10)
        captures.append(self.capture("layout-tablet-viewport"))
        self.back()
        self.wait_label(HISTORY_EMPTY)
        self.tap(TAB_LABELS["Profile"])
        self.tap("账号与同步")
        captures.append(self.settings_layout("layout-tablet-settings", paired=True))
        # 660 x 550 dp in landscape, below the 700dp two-pane threshold.
        self.adb("shell", "wm", "size", "1100x1320")
        captures.append(self.settings_layout("layout-narrow-settings", paired=False))
        self.adb("shell", "wm", "size", "1600x2560")
        captures.append(self.settings_layout("layout-tablet-settings-restored", paired=True))
        return {"captures": captures, "limit": "viewport emulation and sampled frames; not physical tablet or continuous frame timing"}

    def settings_layout(self, name, paired, *, index_label="服务器与账号", detail_label="登录账号", expected_width=None):
        # Check distinct controls: the compact account page still has its own “账号与同步” title.
        # “服务器与账号” belongs to the category list; “登录账号” belongs to the selected detail.
        deadline = time.monotonic() + 45
        while time.monotonic() < deadline:
            root, value = self.tree()
            index = nodes_for(root, index_label)
            detail = nodes_for(root, detail_label)
            matches = (any(center(left)[0] < center(right)[0] for left in index for right in detail)
                       if paired else not index)
            if detail and matches:
                frame = self.capture(name, (root, value))
                if expected_width is None or frame["width"] == expected_width:
                    return frame
            time.sleep(1)
        (self.output / f"{name}-failed.xml").write_text(ET.tostring(root, encoding="unicode"))
        self.diagnostics()
        raise RuntimeError(f"Unexpected settings layout at {name}: expected_width={expected_width}, "
                           f"paired={paired}, index={[node.get('bounds') for node in index]}, "
                           f"detail={[node.get('bounds') for node in detail]}")

    def diagnostics(self):
        if not self.serial:
            return
        try:
            (self.output / "final-screen.png").write_bytes(self.adb("exec-out", "screencap", "-p", binary=True))
        except Exception:
            pass
        for name, args in [("logcat.txt", ["logcat", "-d", "-v", "threadtime"]),
                           ("crash-buffer.txt", ["logcat", "-d", "-b", "crash"]),
                           ("meminfo.txt", ["shell", "dumpsys", "meminfo", self.ui_package]),
                           ("exit-info.txt", ["shell", "dumpsys", "activity", "exit-info", self.ui_package]),
                           ("power-state.txt", ["shell", "dumpsys", "power"]),
                           ("accessibility-state.txt", ["shell", "dumpsys", "accessibility"]),
                           ("activity-state.txt", ["shell", "dumpsys", "activity", "activities"]),
                           ("window-state.txt", ["shell", "dumpsys", "window"]),
                           ("app-anr-dropbox.txt", ["shell", "dumpsys", "dropbox", "--print", "data_app_anr"])]:
            try:
                (self.output / name).write_text(self.adb(*args, check=False))
            except Exception as error:
                (self.output / (name + ".error")).write_text(str(error))

    def reset_configuration(self, check=True):
        """Puts back the font scale, rotation and night mode the smoke cases changed."""
        for key, value in self.original.items():
            operation = ["delete", "system", key] if value == "null" else ["put", "system", key, value]
            self.adb("shell", "settings", *operation, check=check)
        self.adb("shell", "cmd", "uimode", "night", getattr(self, "original_night", "auto"), check=check)

    def restore_display(self, name="09b-display-restored"):
        """Puts back the device's own font, rotation and theme, and captures Yfuse redrawn in them."""
        self.reset_configuration()
        time.sleep(3)
        # The display/soak cases exercise discovery, where the bottom dock is hidden.
        self.wait_label("返回媒体库")
        self.wait_label("发现")
        return self.capture(name)

    def settle_for_layout_probe(self):
        # The probe samples its own rotations and font scales; it must not start from the
        # smoke's landscape, 1.3 font and dark theme.
        return self.restore_display("layout-start")

    def restore(self):
        if not hasattr(self, "original"):
            return
        self.reset_configuration(check=False)
        for args in [("wm", "size", "reset"), ("wm", "density", "reset")]:
            self.adb("shell", *args, check=False)


def tail(path, lines):
    try:
        text = path.read_text(errors="replace")
    except OSError:
        return None
    return "\n".join(text.splitlines()[-lines:])


def print_failure(summary, trace):
    """Puts the cause in the job log itself; the evidence artifact is not always reachable."""
    failed = [case for case in summary["cases"] if case.get("status") != "passed"]
    print("==== Cloud UI failure ====", flush=True)
    print(json.dumps({"result": summary.get("result"), "error": summary.get("error"),
                      "failed_case": failed[-1] if failed else None}, ensure_ascii=False, indent=2))
    print(trace, flush=True)


def print_failure_logs(output):
    """The device's own account of the failure, once diagnostics() has pulled it."""
    hierarchy = tail(output / "hierarchy-capture-errors.txt", 20)
    if hierarchy is not None:
        print("==== hierarchy-capture-errors.txt ====", flush=True)
        print(hierarchy, flush=True)
    for name, lines in (("crash-buffer.txt", 80), ("logcat.txt", 150)):
        text = tail(output / name, lines)
        if text is None:
            error = tail(output / (name + ".error"), 5)
            print(f"==== {name}: not captured" + (f" ({error})" if error else "") + " ====", flush=True)
        else:
            print(f"==== {name} (last {lines} lines) ====", flush=True)
            print(text, flush=True)


def run_cases(session, args):
    session.case("APK identity, hash and signature", lambda: session.verify_apk(args.apk_directory))
    session.case("Booted emulator and ARM64 translation", session.connect)
    session.case("Emulator boot load settled before installation", session.wait_for_boot_load)
    session.case("Clean install", session.install)
    session.case("App launch and foreground hierarchy", session.launch)
    session.case("Profile page reachable", lambda: session.navigate("我的", "账号与同步", "02-profile"))
    session.case("Account signed-out page reachable", lambda: session.navigate("账号与同步", "登录账号", "03-account-signed-out"))
    session.back()
    session.case("Personal lists, search and one-level back", session.personal_lists)
    session.case("Servers tab reachable", lambda: session.navigate(TAB_LABELS["Servers"], "服务器与来源", "04-servers"))
    session.case("Browse tab reachable", lambda: session.navigate(TAB_LABELS["Browse"], LIBRARY_EMPTY, "05-library"))
    session.case("Watching tab reachable", session.watching)
    session.case("Discovery page reachable", session.discovery)
    session.case("Discovery returns to Watching", session.discovery_back)
    # Keep the former Home content under the same display/offline/soak checks as before.
    session.case("Discovery restored for display and stability checks", lambda: session.discovery("05d-discovery-restored"))
    session.case("Large-font foreground capture", lambda: session.configuration("06-font-130",
                 ("settings", "put", "system", "font_scale", "1.3")))
    session.case("Landscape foreground capture", session.landscape)
    session.case("Dark-theme foreground capture", lambda: session.configuration("08-dark",
                 ("cmd", "uimode", "night", "yes")))
    session.case("UI survives disabling Wi-Fi and mobile data", session.offline)
    # The soak cycles home and back from the device's own display state. Left in the landscape,
    # large-font and dark state of the cases above, every cycle rotated the display between the
    # portrait launcher and Yfuse's landscape 首页, whose live glass blurs the page afresh each
    # frame. On the Android 15 image's software GPU that froze the whole emulator mid-rotation in
    # 9 of 13 runs of 1.0.99; without the rotations the soak passed 4 of 4, and with Yfuse drawn as
    # 静息, which turns the live glass off, 6 of 6. The cases above still cover landscape and dark.
    session.case("Display settings restored before the soak", session.restore_display)
    session.case("Short foreground/background stability", lambda: session.soak(args.soak_seconds))
    session.summary["result"] = "smoke_completed_visual_review_required"
    if args.layout_probe:
        # The probe follows the smoke in the same session, so the navigation cases run on every
        # workflow run instead of being skipped whenever the probe is asked for.
        session.case("Display settings restored after the smoke", session.settle_for_layout_probe)
        session.case("Targeted rotation, font and tablet viewport evidence", session.layout_probe)
        session.summary["result"] = "smoke_and_layout_probe_completed_visual_review_required"


def expected_release(parser, args):
    """Identity the APK under test must have.

    A release gate runs before any update manifest exists and may package a manually requested
    version, so it passes the signed APK's SHA-256 and version explicitly. Otherwise the
    checked-out release metadata and the package run's update.json supply them.
    """
    pinned = (args.expected_sha256, args.expected_version_code, args.expected_version_name)
    if any(pinned):
        if not all(pinned):
            parser.error("--expected-sha256, --expected-version-code and --expected-version-name go together")
        if not re.fullmatch(r"[a-f0-9]{64}", args.expected_sha256):
            parser.error("--expected-sha256 must be 64 lowercase hexadecimal digits")
        if not re.fullmatch(r"[1-9][0-9]*", args.expected_version_code):
            parser.error("--expected-version-code must be a positive integer")
        if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", args.expected_version_name):
            parser.error("--expected-version-name must use numeric major.minor.patch format")
        return {"versionCode": int(args.expected_version_code), "versionName": args.expected_version_name,
                "sha256": args.expected_sha256}
    from release_metadata import read_release
    expected = read_release(Path(__file__).resolve().parents[1])
    manifests = list(args.apk_directory.rglob("update.json"))
    if len(manifests) != 1:
        parser.error("Exactly one signed-build update manifest is required")
    manifest = json.loads(manifests[0].read_text())
    if any(manifest.get(key) != expected[key] for key in ("versionCode", "versionName")):
        parser.error("Artifact version must match the checked-out source")
    if not re.fullmatch(r"[a-f0-9]{64}", manifest.get("sha256", "")):
        parser.error("The update manifest must supply the APK SHA-256")
    expected["sha256"] = manifest["sha256"]
    return expected


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk-directory", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--soak-seconds", type=int, default=120)
    parser.add_argument("--layout-probe", action="store_true",
                        help="after the smoke cases, sample rotation, font scale and a tablet viewport")
    parser.add_argument("--source-run", type=int, required=True)
    # An empty value means "not given", so a workflow can pass these on every run.
    parser.add_argument("--expected-sha256", default="", help="SHA-256 of the signed APK under release")
    parser.add_argument("--expected-version-code", default="", help="versionCode that APK must declare")
    parser.add_argument("--expected-version-name", default="", help="versionName that APK must declare")
    parser.add_argument("--expected-api", type=int, help="API level the booted emulator must report")
    args = parser.parse_args()
    if not 0 <= args.soak_seconds <= 600:
        parser.error("soak-seconds must be between 0 and 600")
    args.output.mkdir(parents=True, exist_ok=True)
    expected = expected_release(parser, args)
    session = Session(args.output, expected, args.source_run, args.expected_api)
    code = 0
    try:
        run_cases(session, args)
    except Exception as error:
        session.summary["result"] = "environment_blocked" if isinstance(error, EnvironmentBlocked) else "failed_requires_triage"
        session.summary["error"] = str(error)
        trace = traceback.format_exc()
        (args.output / "failure.txt").write_text(trace)
        # Before diagnostics: pulling logs from an emulator that has gone away can take minutes.
        print_failure(session.summary, trace)
        code = 2 if isinstance(error, EnvironmentBlocked) else 1
    finally:
        session.diagnostics()
        try:
            session.restore()
        except Exception as error:
            session.summary["restore_error"] = str(error)
        session.save()
    if code:
        print_failure_logs(args.output)
    return code


if __name__ == "__main__":
    raise SystemExit(main())
