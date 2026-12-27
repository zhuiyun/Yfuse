"""One-commit Windows probe. Uses only Git, Python's standard library and the installed SDK."""
import hashlib
import os
from pathlib import Path
import platform
import struct
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
CORE = ROOT / "ycore-native"
WIN = ROOT / "windowsApp"
BASE = "258242c7462410c623e000e7001ae1d37d02c801"
REF = "refs/heads/ci/win-native-x64-20261226"
ADDITIONS = {
    ".github/workflows/windows-native-x64.yml",
    "windowsApp/ci/native_x64.py",
    "windowsApp/ci/dpapi_probe.cpp",
    "windowsApp/ci/windows_probe.cpp",
    "windowsApp/native/WindowsMedia.cpp",
}


def verify_source():
    env = os.environ
    if not (env.get("GITHUB_REPOSITORY") == "zhuiyun/Yfuse" and env.get("GITHUB_REF") == REF
            and env.get("GITHUB_EVENT_NAME") == "push" and env.get("RUNNER_ENVIRONMENT") == "github-hosted"
            and env.get("RUNNER_OS") == "Windows" and env.get("RUNNER_ARCH") == "X64"
            and env.get("VSCMD_ARG_TGT_ARCH") == "x64" and platform.machine().upper() == "AMD64"
            and os.name == "nt" and struct.calcsize("P") == 8):
        raise RuntimeError("Requires the designated branch, hosted Windows x64 and native x64 MSVC")
    head = subprocess.check_output(["git", "rev-list", "--parents", "-1", "HEAD"], cwd=ROOT, text=True)
    if head.split() != [env["GITHUB_SHA"], BASE]:
        raise RuntimeError("Expected exactly one new commit on the reviewed parent")
    changes = subprocess.check_output(
        ["git", "diff", "--no-renames", "--name-status", BASE, "HEAD", "--"], cwd=ROOT, text=True)
    if set(changes.splitlines()) != {"A\t" + path for path in ADDITIONS}:
        raise RuntimeError("Commit differs from the five reviewed additions")
    return env["GITHUB_SHA"]


def report(message):
    print(message, flush=True)
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as fp:
        fp.write("- " + message + "\n")


def check_dll(path):
    data = path.read_bytes()
    if data[:2] != b"MZ" or len(data) < 64:
        raise ValueError("No Windows executable header")
    offset = struct.unpack_from("<I", data, 60)[0]
    if not 64 <= offset <= len(data) - 26:
        raise ValueError("Invalid PE offset")
    signature, machine, flags, magic = struct.unpack_from("<4sH16xHH", data, offset)
    if (signature, machine, flags & 0x2002, magic) != (b"PE\0\0", 0x8664, 0x2002, 0x20B):
        raise ValueError("Expected an executable AMD64 PE32+ DLL")
    return f"{len(data)} bytes, SHA-256 {hashlib.sha256(data).hexdigest()}"


def run_checks(work):
    compiler = ["cl.exe", "/nologo", "/std:c++17", "/O2", "/EHsc", "/MT", "/utf-8",
                "/D_WIN32_WINNT=0x0A00", "/I" + str(CORE / "include")]
    linker = ["/link", "/MACHINE:X64"]
    errors = []

    def check(label, command, executable=None):
        print(f"Checking {label}", flush=True)
        try:
            subprocess.run(command, cwd=work, check=True, timeout=180)
            if executable:
                subprocess.run([work / executable], cwd=work, check=True, timeout=60)
                report(f"PASS {label}")
            else:
                report(f"PASS {label} / " + check_dll(work / "ycore.dll"))
            return True
        except (subprocess.SubprocessError, OSError, ValueError) as error:
            errors.append(label)
            report(f"FAIL {label}")
            print(error, flush=True)
            return False

    # Keep OS credential support independent of the optional Windows media runtime.
    check("DPAPI current-user round trip with synthetic data",
          [*compiler, WIN / "ci/dpapi_probe.cpp", "crypt32.lib", *linker, "/OUT:dpapi_probe.exe"],
          "dpapi_probe.exe")
    built = check("YCore Windows x64 DLL",
                  [*compiler, "/LD", "/DYCORE_BUILDING_LIBRARY=1", WIN / "native/WindowsMedia.cpp",
                   CORE / "src/ycore.cpp", CORE / "src/ycore_build.cpp", *linker, "/OUT:ycore.dll",
                   "/IMPLIB:ycore.lib", "mfplat.lib", "mfuuid.lib", "ole32.lib", "oleaut32.lib", "user32.lib"])
    if built:
        check("YCore session tests linked to the new DLL",
              [*compiler, CORE / "tests/ycore_test.cpp", "ycore.lib", *linker, "/OUT:ycore_test.exe"],
              "ycore_test.exe")
        check("Five bridge exports, invalid window and Media Foundation factory",
              [*compiler, WIN / "ci/windows_probe.cpp", "ycore.lib", "mfplat.lib", "mfuuid.lib",
               "ole32.lib", *linker, "/OUT:windows_probe.exe"], "windows_probe.exe")
    else:
        report("SKIP DLL-dependent checks because the build failed")
    if errors:
        raise RuntimeError("Failed checks: " + ", ".join(errors))


if __name__ == "__main__":
    commit = verify_source()
    report(f"Native-only Windows x64 probe at {commit}")
    report("No app, user accounts, media decoding, installer or release tested.")
    print("Runner image", os.getenv("ImageVersion", "unknown"), "Python", platform.python_version())
    with tempfile.TemporaryDirectory(dir=os.environ["RUNNER_TEMP"], prefix="yfuse-") as scratch:
        run_checks(Path(scratch))
