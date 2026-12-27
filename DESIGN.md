# Yfuse Multiplatform Design System (`DESIGN.md`)

> Single source of truth for Yfuse UI & interaction engineering across **Android (Phone/TV)**, **macOS**, **Windows**, **iOS/iPadOS**, and **HarmonyOS**.
> Synthesized from Apple HIG, Google Material Design 3, Microsoft Fluent 2, IBM Carbon, and anti-AI-slop design engineering skills ([`docs/design-kb/`](docs/design-kb/README.md)).

---

## 1. Product Aesthetic & Platform Modes

Yfuse is a **cinematic Liquid Glass media player** ("把影院带回家"). Scale ambition to each screen's mode (`impeccable` principle):

- **Experience Surfaces** (Hero Carousel, Library Poster Wall, Media Detail, Theater Player): Atmospheric depth, artwork-first framing, multi-stop dark vignettes, subtle optical specular rims.
- **Operate Surfaces** (Servers, Settings, Playback/HDR Controls, Diagnostics, Calendar, History): Precision, density, scannable alignment, zero decorative fluff (`no-slop-ui` + IBM Carbon).

### Platform Adaptation Matrix
| Platform | Primary System Influence | Navigation & Ergonomics |
|---|---|---|
| **Android Phone / TV** | Material Design 3 Canonical Layouts + Yfuse Liquid Glass | Floating liquid capsule dock + detached Search orb; TV D-pad focus rings & 10-foot safe margins |
| **macOS** | Apple HIG + Liquid Glass | Wide dual-pane (`≥840dp`), keyboard shortcuts (`Esc`, `Cmd+K`, `Cmd+R`), pointer hover feedback, native AVKit EDR window |
| **Windows** | Microsoft Fluent 2 (4px grid & control states) + Liquid Glass | Same shared Compose KMP UI as macOS, `Ctrl+K`/`Ctrl+R`, dark theater Media Foundation HUD |
| **iOS / iPadOS** | Apple HIG + SwiftUI Liquid Glass | Matched-geometry liquid dock, `16pt+` inputs, haptics, native AVPlayerViewController EDR & PiP |
| **HarmonyOS** | Yfuse Liquid Glass tokens (`DesignTokens`) | Primary/secondary button hierarchy (`darkAccent` vs `glassControl`), surface cards (`darkSurface`/`glassPanel`) |

---

## 2. Quantified Design Tokens

### 2.1 Color System (`Tokens.kt` / `YfuseTheme.swift` / `DesignTokens`)
- **Brand Primary**: `#3D64C9` · Gradient `#8FB2E8 → #5B7FD1`
- **Dark Canvas**: `#080D17` · Primary Text `#EEF0F3` · Secondary `#9AA4B4`
- **Light Canvas**: `#F3F5F8` · Primary Text `#151A22` · Secondary `#5F6876`
- **Player Scrim**: `#080B12` · Elevated Panel `#141824`
- **Semantic Status** (never repurpose brand accent for status):
  - Online / Verified: `#4FB56A`
  - Warning / Buffering: `#D58A3A` / `#FFC857`
  - Error / Danger: `#C9584A`
- **Image Outlines (`better-ui` exact rule)**:
  - Always outline content posters/backdrops in **neutral white (`10–14%` alpha) on dark** or **neutral black (`10%` alpha) on light** — **never tint artwork outlines with brand accent**, which causes colored fringing against movie photography.

### 2.2 Spacing Scale (Fluent 2 + IBM Carbon 4px/8px Grid)
- Micro: `4dp` (icon-to-label tight gap, badge internals)
- Compact: `8dp` (chip gaps, compact padding)
- Standard: `12dp` / `16dp` (card padding, grid gutters, list item spacing)
- Section: `20dp` / `24dp` (section separation, modal outer padding)
- Page Max Content Width (Desktop): `1440dp`

### 2.3 Concentric Border Radius Formula (`better-ui` + Apple HIG)
Where nested surfaces share an even inset `p <= 24dp`:
$$R_{\text{outer}} = R_{\text{inner}} + p$$
- Example (Poster Card): inner poster `12dp` + padding `8dp` = outer card `20dp`.
- Example (History Row): inner card art `10dp` + padding `10dp` = outer row `20dp` (or treat `> 24dp` / asymmetric layouts as independent surface layers).
- Pills & Action Buttons: full capsule (`50%` / `CircleShape` / `Capsule()`).

### 2.4 Optical Alignment (`better-ui`)
- **Play Triangles**: Always nudge play glyphs `+1.5dp` / `+1.5pt` right inside circular medallions so the visual centroid matches the circle center.
- **Icon-Label Buttons**: Give icon side `2dp` tighter padding than text side.

### 2.5 Typography & Tabular Numerals (`better-typography`)
- **Minimum Body Weight**: Never below `400` under `18sp`.
- **iOS Form Inputs**: Minimum `16pt` (`Font.body` = 17pt) to maintain native legibility and prevent zoom/cramping.
- **Tabular Numerals (`tnum` / `.monospacedDigit()`)**: **Mandatory** on all dynamic/changing values — playback timestamps, progress percentages (`续播 42%`), EDR headroom (`2.00×`), item counters, playback rates (`1.25×`), and slide indices (`2 / 6`).
- **Reading Measure**: Overview/synopsis text capped at `60–75` characters or cleanly constrained inside `640–660dp` detail dialogs with `1.45–1.5×` line height.

---

## 3. Motion & Micro-Interaction Spec (`emilkowalski/skills` + `better-motion`)

| Interaction Class | Duration Budget | Curve / Physics | Rule |
|---|---|---|---|
| Keystrokes, row hover, tab body swap | `≤ 120–150ms` | Ease-out (`FastOutSlowIn`) | Never sluggish; tab indicator pill may travel smoothly |
| Hover lift / Press scale | `130–150ms` | Spring (`response: 0.24, damping: 0.78`) / Ease-out | Press `0.97×`; desktop hover lift `1.02–1.03×` |
| Dropdowns, menus, popovers | Enter `220–250ms` / Exit `140–150ms` | Ease-out | Origin from trigger; never `scale(0)`, start `≥ 0.92` |
| Modals, sheets, hero crossfade | Enter `320–400ms` / Exit `200ms` | Ease-out / Spring | Exits always faster than enters |
| **Reduced Motion (`reduceMotion`)** | `100–120ms` opacity only | Linear / Ease-out | **Gentler, not jarring zero**: drop travel/scale, preserve soft opacity & color transitions |

- **Interruptible by default**: Use transitions/springs that retarget mid-flight; never lock UI in uninterruptible keyframes.
- **Pointer capability**: Desktop hover effects only on pointer devices; touch devices use press feedback + haptics (never sticky hover).
- **Non-motion feedback**: Every animated state change must retain a static visual cue (color, icon, badge, or label).

---

## 4. Three-Tier Anti-Slop Quality Gate (`hallmark` + `no-slop-ui` + `impeccable`)

1. **Tier 1 — Floor (Never Ship Broken)**:
   - Contrast ≥ 4.5:1 for text, ≥ 3:1 for non-text inputs/icons in both Dark & Light themes.
   - Focus/keyboard accessibility (`Esc`, `Cmd/Ctrl+K`, `Cmd/Ctrl+R`, TV D-pad focus).
   - `reduceMotion` and `reduceTransparency` respected on every screen.
   - Zero clipped text, zero overlapping dock/content, zero unstyled default OS gray forms breaking Liquid Glass.
2. **Tier 2 — Reflex (Eliminate AI Slop)**:
   - No duplicate information stacked right next to itself (e.g. capability chips AND plain text repeating the exact same capability string).
   - No every-button-is-accent visual noise: strict 1 primary CTA per visual group, secondary actions use neutral glass pills.
   - No arbitrary unaligned spacing or inconsistent radii (`R_outer ≠ R_inner + padding`).
   - No jittering numbers missing `tnum` / `.monospacedDigit()`.
3. **Tier 3 — Finish (Craft Polish)**:
   - Optical play-icon centering (`+1.5dp` right).
   - Neutral white/black 10% artwork outlines (zero colored fringe).
   - Asymmetric enter/exit timings, shimmer loading skeletons, and subtle haptics on iOS.

---

## 5. Mandatory Closed-Loop Verification Workflow

Before modifying or shipping any Yfuse UI screen:
1. **Read `DESIGN.md` and relevant `docs/design-kb/*.md`** to align tokens, layout mode, and motion budgets.
2. **Implement** changes across all affected platforms cleanly (maintaining macOS/Windows/iOS/Android/Harmony parity).
3. **Render & Screenshot** real frames:
   - Desktop (macOS + Windows): run `./scripts/ui-visual-audit.sh [output-dir]` (or `./gradlew -p macosApp|windowsApp -PyfuseUseRunningJdk jvmTest -Dyfuse.uiEvidence=<dir>`) to capture live Skia/Compose PNG screenshots across tabs, light/dark modes, large-text accessibility, and dialogs.
   - iOS / macOS native: verify via `.github/workflows/verify-multiplatform-ci.yml`.
4. **Visually Audit** every captured screenshot against Tier 1–3 gates (alignment, whitespace, contrast, overflow, hierarchy).
5. **Auto-Fix & Re-Verify** any findings until all visual and automated tests pass.
