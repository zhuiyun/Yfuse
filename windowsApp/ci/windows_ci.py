"""Windows x64 checks using preinstalled tools. Never install or publish a package."""
import hashlib
import os
from pathlib import Path
import platform
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile

CI = Path(__file__).resolve().parent
APP = CI.parent
ROOT = APP.parent
CORE = ROOT / "ycore-native"
BUILD = APP / "build"
sys.path.insert(0, str(ROOT / "scripts"))
from release_metadata import read_release

VERSION = r"[0-9]\.[0-9]\.[0-9]"
GRADLE = "9.9.4"
DISTRIBUTION_SHA = "b2e9488498a2495d12f499d55c9a16fc48b1961ef051d384e13276e333de9f9b"
WRAPPER_SHA = "621008afc4f5d59357fcf06ffa644dd5aade5e091bdc363742710445f73cdaf8"


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def report(line):
    print(line, flush=True)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as out:
            out.write(f"- {line}\n")


def check_delivery(root, previous):
    """The operator supplies verified APK metadata, never a file name or a Gradle override."""
    match = re.fullmatch(rf"({VERSION})/([1-9][0-9]{{0,9}})", previous)
    require(match, "Installers need the independently verified prior APK versionName/versionCode")
    prior, code = match.groups()
    info = read_release(root)
    name = info["versionName"]
    require(re.fullmatch(VERSION, name) and name > prior and info["versionCode"] > int(code),
            "Increment both root version fields after checking the last delivered APK")
    lines = (root / "release-notes.txt").read_text(encoding="utf-8-sig").splitlines()
    require(lines[0] == name and prior in lines[1:], "Keep the previous notes and match the first line exactly")
    require(re.search("Windows", info["releaseNotes"], re.I), "Current notes must describe Windows changes")
    return name, info["versionCode"]


def check_pe(path, *, dll):
    with path.open("rb") as f:
        require(f.read(2) == b"MZ", "Missing Windows MZ header")
        f.seek(0x3C)
        offset = int.from_bytes(f.read(4), "little")
        require(64 <= offset <= path.stat().st_size - 26, "Invalid PE offset")
        f.seek(offset)
        signature, machine, flags, magic = struct.unpack("<4sH16xHH", f.read(26))
        require(signature == b"PE\0\0" and machine == 0x8664 and magic == 0x20B,
                f"{path.name}: expected AMD64 PE32+")
        require(bool(flags & 0x2000) == dll and flags & 2, "Unexpected executable type")


def system_dpapi(work):
    # Keep this probe independent of Gradle, JNA, YCore and the media stack.
    subprocess.run(["cl.exe", "/nologo", "/std:c++17", "/EHsc", "/MT", CI / "dpapi_probe.cpp",
                    "crypt32.lib", "/link", "/MACHINE:X64", "/OUT:dpapi_probe.exe"], cwd=work, check=True)
    subprocess.run([work / "dpapi_probe.exe"], cwd=work, check=True, timeout=30)
    report("Windows DPAPI current-user round trip passed with synthetic data.")


def native_checks(work, built=None):
    common = ["cl.exe", "/nologo", "/std:c++17", "/EHsc", "/MT", "/O2", "/utf-8",
              "/I" + str(CORE / "include")]
    if built is None:
        subprocess.run([*common, "/LD", "/DYCORE_BUILDING_LIBRARY=1", "/D_WIN32_WINNT=0x0A00",
                        APP / "native/WindowsMedia.cpp", CORE / "src/ycore.cpp", CORE / "src/ycore_build.cpp",
                        "/link", "/MACHINE:X64", "/OUT:ycore.dll", "mfplat.lib", "mfuuid.lib",
                        "ole32.lib", "oleaut32.lib", "user32.lib"], cwd=work, check=True)
    else:
        # Exercise the actual Gradle output, not a separately compiled copy.
        for ext in ("dll", "lib"):
            shutil.copyfile(built / f"ycore.{ext}", work / f"ycore.{ext}")
    binary = work / "ycore.dll"
    check_pe(binary, dll=True)
    digest = sha(binary)
    if built:
        require(digest == (built / "ycore.sha256").read_text().strip(), "Wrong YCore checksum")
    report(f"MSVC AMD64 ycore.dll, {binary.stat().st_size} bytes, SHA-256 {digest}")
    for source in (CORE / "tests/ycore_test.cpp", CI / "windows_probe.cpp"):
        exe = work / (source.stem + ".exe")
        subprocess.run([*common, source, "ycore.lib", "mfplat.lib", "mfuuid.lib", "ole32.lib",
                        "/link", "/MACHINE:X64",
                        "/OUT:" + exe.name], cwd=work, check=True)
        subprocess.run([exe], cwd=work, check=True, timeout=60)
        report(f"{source.stem} passed against the checked x64 DLL.")
    report("Loaded all five bridge exports and instantiated the Media Foundation factory. No video decoded.")
    return digest


def check_junit(directory, sources=None):
    passed = set()
    marker = False
    for xml in directory.glob("TEST-*.xml"):
        suite = ET.parse(xml).getroot()
        require(suite.tag == "testsuite" and not any(int(suite.get(k, "0")) for k in
                ("errors", "failures", "skipped")), f"Incomplete tests in {xml.name}")
        for case in suite.findall("testcase"):
            require(not any(case.find(k) is not None for k in ("error", "failure", "skipped")),
                    "Failed or skipped test")
            cls = case.attrib["classname"]
            method = case.attrib["name"].removesuffix("[jvm]").removesuffix("()")
            passed.add((cls, method))
            if cls == "com.yfuse.windows.WindowsRuntimeTest" and method == "verifyDesktopRuntimeAndVault":
                outputs = [node.text or "" for node in suite.iter("system-out")]
                marker = any("YFUSE_CI_WINDOWS_JNA_DPAPI_OK" in s.splitlines() for s in outputs)
    required = [
        ("WindowsPlatformTest", "windowsDpapiRoundTripInTemporaryDirectory"),
        ("WindowsRuntimeTest", "verifyDesktopRuntimeAndVault"),
        ("WinPlaybackTest", "directPlayFailureRetriesHlsAndOnlyReportsDecodedFrames"),
        ("ProfileInteractionTest", "profileLinksAndCollectionTabsRespondToClicks"),
    ]
    for cls, method in required:
        require(("com.yfuse.windows." + cls, method) in passed, f"Missing {cls}.{method}")
    require(marker, "No evidence that the Windows JNA and vault test reached the end")
    if sources:
        # Gradle must discover every current Kotlin test, including the offscreen cases.
        for file in sources.glob("*Test.kt"):
            for method in re.findall(r"@Test\s+fun (\w+)\(", file.read_text(encoding="utf-8")):
                require(("com.yfuse.windows." + file.stem, method) in passed, f"Missing {file.stem}.{method}")
    return len(passed)


def gradle_command(allow_downloads, home):
    wrapper = ROOT / "gradle/wrapper"
    props = (wrapper / "gradle-wrapper.properties").read_text(encoding="utf-8").splitlines()
    expected = [f"distributionUrl=https\\://services.gradle.org/distributions/gradle-{GRADLE}-bin.zip",
                "distributionSha256Sum=" + DISTRIBUTION_SHA]
    require([p for p in props if p.startswith(("distributionUrl", "distributionSha256Sum"))] == expected
            and sha(wrapper / "gradle-wrapper.jar") == WRAPPER_SHA, "Review changed Gradle wrapper inputs")
    if allow_downloads:
        cmd = [ROOT / "gradlew.bat"]
    else:
        # --offline is parsed too late to stop the wrapper from fetching its distribution.
        candidates = list(home.glob(f"wrapper/dists/gradle-{GRADLE}-bin/*/gradle-{GRADLE}/bin/gradle.bat"))
        require(len(candidates) == 1, f"Need one existing Gradle {GRADLE} distribution. Downloads disabled")
        cmd = [candidates[0], "--offline"]
    return [*cmd, "-p", "windowsApp", "--no-daemon", "--no-build-cache", "--max-workers=2",
            "-PwindowsYCore=true", "-Porg.gradle.java.installations.auto-download=false",
            "-Pcompose.desktop.application.downloadWix=false"]


def application_environment(packaging):
    java = Path(os.environ["JAVA_HOME_17_X64"])
    require(java.is_absolute() and (java / "bin/javac.exe").is_file(), "Need the hosted x64 JDK 17")
    details = subprocess.check_output([java / "bin/java.exe", "-XshowSettings:properties", "-version"],
                                      stderr=subprocess.STDOUT)
    require(b"java.specification.version = 17" in details and b"os.arch = amd64" in details,
            "Expected JDK 17 AMD64")
    subprocess.run([java / "bin/java.exe", "-version"], check=True)
    os.environ.update(JAVA_HOME=str(java), PYTHON=sys.executable, YFUSE_WINDOWS_X64_CI="1",
                      YFUSE_WINDOWS_SMOKE="1", PATH=str(java / "bin") + os.pathsep + os.environ["PATH"])
    os.environ.pop("WIX_PATH", None)
    if packaging:
        for tool in ("jlink", "jpackage"):
            subprocess.run([java / "bin" / (tool + ".exe"), "--version"], check=True)
        bins = [Path(os.environ["ProgramFiles(x86)"]) / "WiX Toolset v3.14/bin"]
        if os.getenv("WIX"):
            bins.append(Path(os.environ["WIX"]) / "bin")
        if shutil.which("candle.exe"):
            bins.append(Path(shutil.which("candle.exe")).parent)
        wix = next((p for p in bins if all((p / f"{tool}.exe").is_file() for tool in ("candle", "light"))), None)
        require(wix, "Preinstalled WiX 3 candle and light required. Automatic download is disabled")
        for tool in ("candle", "light"):
            banner = subprocess.check_output([wix / (tool + ".exe"), "-?"], stderr=subprocess.STDOUT)
            require(re.search(rb"\b3\.\d+\.\d+", banner), "Expected WiX 3")
            print(banner.splitlines()[0].decode(errors="replace"))
        os.environ["WIX_PATH"] = str(wix)


def check_build_config(javap, classpath, delivery):
    # Compare the compiled values with the release files, including the internal version code.
    constants = subprocess.check_output([javap, "-constants", "-classpath", classpath,
                                         "com.yfuse.windows.WinBuildConfig"], text=True)
    for key, value in zip(("VERSION_NAME", "VERSION_CODE"), delivery):
        require(f' {key} = "{value}";' in constants, f"Compiled {key} disagrees with release metadata")


def check_image(image, digest, delivery=None):
    launcher = image / "Yfuse.exe"
    check_pe(launcher, dll=False)
    check_pe(image / "runtime/bin/server/jvm.dll", dll=True)
    app = image / "app"
    require("com.yfuse.windows.MainKt" in (app / "Yfuse.cfg").read_text(encoding="utf-8"),
            "Unexpected launcher configuration")
    found = 0
    for jar in app.glob("*.jar"):
        with zipfile.ZipFile(jar) as z:
            if "ycore.dll" not in z.namelist():
                continue
            require(z.namelist().count("ycore.dll") == 1 and
                    hashlib.sha256(z.read("ycore.dll")).hexdigest() == digest and
                    z.read("ycore.sha256").decode("ascii").strip() == digest,
                    "Application image does not contain tested YCore bytes")
            require({"com/yfuse/windows/MainKt.class", "yfuse-mark.png", "manrope_variable.ttf"}
                    .issubset(z.namelist()), "Missing Windows main class or assets")
            if delivery:
                check_build_config(Path(os.environ["JAVA_HOME"]) / "bin/javap.exe", jar, delivery)
            found += 1
    require(found == 1, "Need one bundled YCore")
    return launcher


def check_installers(work, delivery, digest):
    name, code = delivery
    output = BUILD / "compose/binaries/main"
    launcher = check_image(output / "app/Yfuse", digest, delivery)
    exe = output / "exe" / f"Yfuse-{name}.exe"
    msi = output / "msi" / f"Yfuse-{name}.msi"
    check_pe(exe, dll=False)
    with msi.open("rb") as f:
        require(f.read(8) == bytes.fromhex("D0CF11E0A1B11AE1"), "Missing MSI structured storage header")
    subprocess.run(["cl.exe", "/nologo", "/std:c++17", "/EHsc", "/MT", CI / "package_probe.cpp",
                    "msi.lib", "version.lib", "/link", "/MACHINE:X64", "/OUT:package_probe.exe"],
                   cwd=work, check=True)
    subprocess.run([work / "package_probe.exe", name, launcher, exe, msi], cwd=work, check=True, timeout=60)
    report(f"Unsigned {name} (project code {code}). No installation, signing, upload or publication.")
    for path in (exe, msi):
        report(f"{path.name}, {path.stat().st_size} bytes, SHA-256 {sha(path)}")


def main():
    require(sys.platform == "win32" and platform.machine().lower() in {"amd64", "x86_64"}
            and struct.calcsize("P") == 8, "Needs an actual Windows x64 host and x64 Python")
    require(os.getenv("VSCMD_ARG_TGT_ARCH") == "x64", "Use msvc.bat for x64 compiler setup")
    stage = os.environ.get("YFUSE_STAGE", "native")
    require(stage in {"native", "test", "installers"}, "Unknown stage")
    hosted = os.getenv("GITHUB_ACTIONS") == "true"
    if hosted:
        head = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
        require(head == os.environ["GITHUB_SHA"] and os.getenv("RUNNER_ARCH") == "X64"
                and os.getenv("RUNNER_ENVIRONMENT") == "github-hosted", "Wrong commit or runner")
        report(f"Windows x64 / {stage} / {head}")
        print("Image", os.getenv("ImageVersion", "unknown"), "Python", platform.python_version())
    with tempfile.TemporaryDirectory(prefix="yfuse-windows-") as temp:
        work = Path(temp)
        packaging = stage == "installers"
        delivery = check_delivery(ROOT, os.environ.get("YFUSE_PREVIOUS_DELIVERY", "")) if packaging else None
        system_dpapi(work)
        if stage == "native":
            native_checks(work)
            report("Native checks only. No JVM tests, installer, interactive desktop or video validation.")
            return
        require(hosted and not BUILD.exists(), "Full CI requires a fresh GitHub-hosted workspace")
        application_environment(packaging)
        home = Path(os.getenv("GRADLE_USER_HOME", Path.home() / ".gradle"))
        cmd = gradle_command(os.getenv("YFUSE_ALLOW_DOWNLOADS") == "true", home)
        subprocess.run([*cmd, "jvmTest"], cwd=ROOT, check=True)
        count = check_junit(BUILD / "test-results/jvmTest", APP / "src/test/kotlin/com/yfuse/windows")
        report(f"{count} JVM tests including Windows JNA, DPAPI, offscreen UI and simulated playback passed.")
        digest = native_checks(work, BUILD / "windowsNative")
        if packaging:
            subprocess.run([*cmd, "packageExe", "packageMsi"], cwd=ROOT, check=True)
            check_installers(work, delivery, digest)
    report("Interactive desktop, actual video and installer lifecycle still require separate acceptance.")


if __name__ == "__main__":
    main()
