"""Check Android window entry points. Custom in-tree overlays still require UI review."""
from collections import Counter
from pathlib import Path
import re

root = Path(__file__).resolve().parents[1]
allowed = {
    "core/designsystem/Dialogs.kt": ("Dialog", ".mutedGlassPanel("),
    "feature/widgets/WidgetScreens.kt": ("Dialog", ".mutedGlassPanel("),
    "app/ProductBindings.android.kt": ("Popup", "HandoffBanner("),
}
windows = re.compile(r"\b(Dialog|AlertDialog|BasicAlertDialog|Popup|DropdownMenu|ModalBottomSheet|BottomSheetDialog|PopupWindow|DatePickerDialog|TimePickerDialog|ExposedDropdownMenu)\s*(?:\.Builder\s*)?\(")
calls = Counter()
errors = []
seen = Counter()
for module in ("composeApp", "tvApp", "phoneShared"):
    for source in ("androidMain", "commonMain", "main"):
        for path in (root / module / "src" / source).rglob("*.kt"):
            text = re.sub(r"/\*.*?\*/|//[^\n]*", "", path.read_text(), flags=re.S)
            name = str(path).split("/com/yfuse/")[-1]
            for alias in re.finditer(r"import [\w.]+\.(\w+) as (\w+)", text):
                text = re.sub(r"\b" + alias[2] + r"\b", alias[1], text)
            for match in windows.finditer(text):
                expected, surface = allowed.get(name, (None, None))
                seen[name] += 1
                if match[1] != expected or surface not in text[match.end():]:
                    errors.append(f"{name}: inspect {match[1]}")
            for match in re.finditer(r"\b(GlassDialog|PageGlassMenu|playerPanelGlass|mutedGlassPanel|PlayerPopupPanel|PlayerSidePanel|FullWidgetDialog)\s*\(", text):
                if not re.search(r"fun (?:Modifier\.)?$", text[:match.start()]):
                    calls[match[1]] += 1
            if name == "feature/handoff/HandoffBanner.kt" and ".mutedGlassPanel(" not in text:
                errors.append(name)
if seen != Counter(allowed.keys()):
    errors.append(f"Window inventory changed: {seen}")
print("Window hosts:", seen)
print("Call sites (including wrappers):", calls)
if errors:
    raise SystemExit("\n".join(errors))
