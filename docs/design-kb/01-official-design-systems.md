# 01 · Official Design Systems Mapped to Yfuse

Quantified rules extracted from the four industry-standard design systems and mapped directly to Yfuse's multiplatform architecture.

---

## 1. Apple Human Interface Guidelines (HIG — Layout & Spatial Craft)
- **Content first, chrome second**: Media artwork (posters, backdrops, video frames) is the hero; navigation and controls recede into translucent floating materials (Liquid Glass).
- **Consistent adaptation across form factors**: Maintain shared visual language and mental models across iPhone, iPad, and Mac while adapting layout density (single column on iPhone → adaptive grid + split pane on iPad/Mac).
- **Generous breathing room & safe areas**: Never crowd navigation docks or sheet headers against screen edges or bottom home indicators; reserve explicit bottom inset (`dockHeight + 12dp` on Desktop/Android, `92pt` on iOS).
- **Concentric corner harmony**: Nested rounded surfaces must match curvature mathematically (`R_outer = R_inner + padding`).
- **Native ergonomics**: Respect Dynamic Type (`largeText`), Reduce Transparency, Reduce Motion, and minimum `44×44pt` / `48×48dp` interactive hit targets.

## 2. Google Material Design 3 (Canonical Layouts & Adaptive Breakpoints)
- **Window Width Tiers**:
  - Compact (`< 600dp`): Single-pane vertical scroll + floating bottom dock.
  - Medium (`600–839dp`): Wider poster grids, spacious sheets.
  - Expanded (`≥ 840dp`): Dual-pane settings/profile (`SettingsPanes`), max content width `1440dp` centered so ultra-wide monitors never stretch text lines past readability.
- **Canonical Cinema Patterns**:
  - **Feed / Grid**: Hero spotlight + horizontal Continue Watching rail + adaptive poster grid (`125dp / 151dp / 188dp`).
  - **List-Detail**: Settings index on left pane, detail configuration on right pane without losing scroll context.
- **Semantic Color Roles**: Separate brand accent (`Brand.Primary`), surface elevation (`card` / `card2`), and status colors (`Semantic.Success`, `Semantic.Warning`, `Semantic.Error`). Never overload one color for unrelated meanings.

## 3. Microsoft Fluent 2 (4px Grid & Desktop Control States)
- **Strict 4px Spatial Rhythm**: All padding, margins, icon optical boxes, and component heights snap to multiples of `4dp` (`4, 8, 12, 16, 20, 24, 28, 32`).
- **Explicit Interactive State Machine**: Every clickable desktop surface must clearly distinguish:
  - `Rest` (subtle border, calm surface)
  - `Hover` (pointer hand cursor, raised rim luminosity, gentle lift/medallion)
  - `Pressed` (brief tactile compression `0.97×`)
  - `Focused` (visible keyboard focus ring)
  - `Disabled` (`0.42–0.45` alpha, default cursor)
- **Acrylic / Glass Depth**: Elevated overlays (dialogs, floating docks, player HUD) sit on higher elevation tiers with stronger backdrop scrim and rim light than inline cards.

## 4. IBM Carbon Design System (Spacing & Dense Data Clarity)
- **Structured Spacing Tokens**:
  - Within component (`4dp`, `8dp`): icon + text, chip clusters.
  - Between sibling items (`12dp`, `16dp`): poster grid gaps, history rows, form fields.
  - Between major sections (`20dp`, `24dp`, `32dp`): hero → continue watching → library grid.
- **Information-Dense Operational Views** (Diagnostics, Server Management, Viewing Statistics, Episode Lists):
  - Align key-value labels and status indicators in scannable columns rather than verbose paragraphs.
  - Use `tabular-nums` (`tnum`) for all metrics, durations, counts, and percentages so values align vertically and never jitter on live updates.
  - Show status at a glance via semantic dot badges (`● 当前`, `● EDR 2.00×`, `● 杜比视界`) without duplicating the same facts in raw prose underneath.
