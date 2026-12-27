# 02 · Anti-AI-Slop & Precision UI Craft

Distilled from `jakubkrehel/skills` (`better-ui`, `better-typography`, `better-interface`), `pbakaus/impeccable`, `LeoStehlik/no-slop-ui`, `prathameshagrawal/design-anti-slop`, `Nutlope/hallmark`, `agshinrajabov/no-slop-design`, `flohoeller/affectui`, `nextlevelbuilder/ui-ux-pro-max-skill`, and `uizze.sh/ios-design`.

---

## 1. Exact Surface & Geometry Measurements (`better-ui`)
1. **Concentric Border Radius**:
   - Formula: `outerRadius = innerRadius + padding (+ borderWidth)`.
   - Applies whenever nested surfaces share an even inset `≤ 24px`. Above `24px` or on intentionally asymmetric frames, treat as independent surface layers.
2. **Optical Alignment Over Blind Geometry**:
   - Play triangle icons (`▶`) sit optically left-heavy in circles; shift `+1.5dp` to `+2dp` right toward the triangle tip.
   - Leading-icon pill buttons need `2dp` tighter padding on the icon side than the text side so optical margins look equal.
3. **Neutral Artwork Outlines**:
   - Frame photographic posters and backdrops with a subtle `1px` neutral outline: pure white at `10–14%` opacity in dark mode, pure black at `10%` opacity in light mode.
   - **Never** tint image borders with brand accent colors — it creates an artificial colored fringe against film stills.
4. **Shadows for Elevation, Borders for Structure**:
   - Floating chrome (docks, modals, hero cards) uses layered depth shadows + specular top rim.
   - Structural dividers, inputs, and selected states retain crisp 1px borders (`≥ 3:1` non-text contrast for form controls).
5. **Consistent Detail Everywhere**:
   - Doing the same visual detail two different ways within one app (e.g., Liquid Glass on home screen vs default gray OS `Form` on settings, or thick Material progress bar on one screen vs slim rounded bar on another) is a defect.

## 2. Typography Precision (`better-typography`)
1. **Tabular Numerals (`tnum` / `.monospacedDigit()`)**: Mandatory on timecodes, percentages, EDR headroom, speed multipliers, slide counters, and statistics.
2. **Minimum Weight**: Use `400` (Regular) or heavier below `18px`. Thin/light weights belong only at display sizes (`≥ 28px`) with verified contrast.
3. **iOS Input Minimum**: Form text fields on iOS must be `≥ 16pt` (`Font.body` = 17pt).
4. **Semantic Type Scale**: Pair size + line-height + weight into a single semantic role (`display`, `hero`, `section`, `body`, `caption`) instead of ad-hoc font numbers.
5. **Hierarchy Without Clutter**: Heading sizes strictly descend by structural level; never let a card subtitle out-shout its section title.

## 3. Anti-AI-Slop Diagnosis (`design-anti-slop`, `no-slop-ui`, `hallmark`, `impeccable`)
AI slop is statistical convergence toward generic defaults. Audit every screen across three layers:

- **Visual Layer**:
  - Eliminate generic rainbow/purple-indigo gradients not grounded in the product's brand palette (`#3D64C9` deep cobalt/slate for Yfuse).
  - Eliminate "every button is primary accent" noise — max **1 primary CTA** per visual block; secondary actions use neutral glass pills.
  - Eliminate redundant text repeating information already shown in badges/chips directly above it.
- **Structural Layer**:
  - Design operational screens (Servers, History, Settings, Diagnostics) for **immediate scannability and density** (`no-slop-ui`): show status, key metadata, and primary action cleanly on one row without hiding everything behind giant bloated cards.
  - Preserve existing working conventions and product copy (`impeccable`: *Refinement preserves; redesign replaces*).
- **Conceptual Layer**:
  - Every screen must center on the **user's primary job**:
    - Library → Pick & play immediately (Hero + Continue Watching + Poster Grid).
    - Watching → Resume or open a direct stream link with minimal friction.
    - Diagnostics → See hardware HDR/EDR/Dolby/YCore health at a single glance.

## 4. Three-Tier Ship Gate (`hallmark`)
- **Floor (Hard Blocker)**: Text/control contrast, keyboard & focus accessibility, `reduceMotion` / `reduceTransparency`, zero clipping/overflow, zero broken states.
- **Reflex (Overrule Only With Reason)**: Redundant labels, inconsistent radii, missing `tnum`, unstyled default forms, uniform button emphasis.
- **Finish (Craft Excellence)**: Optical play-icon nudge, neutral 10% artwork rims, subtle haptics, shimmer skeletons, smooth poster fade-in.
