"""Keep TV presentation out of the phone compilation, without requiring Android tools."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def verify(root: Path = ROOT) -> None:
    for source_set in ("androidMain", "androidUnitTest"):
        old = root / "composeApp/src" / source_set / "kotlin/com/yfuse/tv/ui"
        if old.exists() and any(old.rglob("*.kt")):
            raise SystemExit(f"TV presentation belongs to tvApp, not {old.relative_to(root)}")
    phone = root / "composeApp/src/androidMain/kotlin"
    offenders = [
        str(path.relative_to(root)) for path in phone.rglob("*.kt")
        if "import com.yfuse.tv.ui." in path.read_text(encoding="utf-8")
    ]
    if offenders:
        raise SystemExit("Phone imports TV presentation: " + ", ".join(offenders))
    tv_build = (root / "tvShared/build.gradle.kts").read_text(encoding="utf-8")
    if "../composeApp/src/commonMain" in tv_build or "../composeApp/src/androidMain" in tv_build:
        raise SystemExit("TV must use the shared compilation and must not duplicate the phone source roots")
    if 'api(project(":phoneShared"))' not in tv_build:
        raise SystemExit("The TV shell must depend on the shared player and stores")
    print("Verified phone/TV presentation boundary and shared compilation")


if __name__ == "__main__":
    verify()
