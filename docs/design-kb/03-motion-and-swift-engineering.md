# 03 · Motion Engineering & Modern Swift Craft

Distilled from `emilkowalski/skills` (`motion`, `ui-research`, `write-swift`) and `jakubkrehel/skills/better-motion`.

---

## 1. Motion Engineering Laws

1. **Frequency Decides Whether It Moves**:
   - High-frequency actions (keystrokes, row hovers, tab body swaps) happen **instantly or in `≤ 120–150ms`** using opacity/background/light transform only.
   - Reserve expressive springs and transitions for infrequent moments: active tab pill gliding, first content reveal, modal presentation, hero slide crossfade.
2. **Duration Follows Element Size & Direction**:
   - Small elements (tooltips, badges, hover states): `120–150ms`.
   - Medium elements (dropdowns, menus, popovers): enter `220–250ms`, exit `140–150ms`.
   - Large elements (modals, drawers, hero crossfades): enter `320–420ms`, exit `180–220ms`.
   - **Asymmetric enter/exit**: Exits are always shorter than enters so dismissing never feels sticky.
3. **Physical Origin & Scale Bounds**:
   - Popovers/menus scale from their trigger point; modals stay centered.
   - **Never animate from `scale(0)`** — start from `scale(0.92–0.97)` + opacity.
   - Press feedback: `0.96–0.97×`; Desktop hover lift: `1.02–1.03×` (subtle, never bouncy cartoon).
4. **Interruptibility First**:
   - Interactive states use transitions or springs (`animateFloatAsState`, SwiftUI `.spring`) that retarget smoothly mid-flight if the user reverses direction. Never lock interactive controls in non-reversible keyframes.
5. **GPU-Only Properties**:
   - Animate `transform` (`graphicsLayer { scaleX; scaleY; alpha; translationY }`) and `opacity`. Avoid animating layout-triggering dimensions (`width`, `height`, `padding`) on hot paths.
6. **Reduced Motion = Gentler, Not Harsh**:
   - When `reduceMotion` is enabled, **drop spatial travel and scale animations**, but retain a gentle short opacity/color crossfade (`80–120ms`) so state changes remain legible rather than jarring instant flashes.
7. **Pointer-Capability Gating**:
   - Hover states apply only on hover-capable desktop pointers (`PointerIcon.Hand` + hover lift); touch devices use press-scale + tactile haptics (`UISelectionFeedbackGenerator` / `UIImpactFeedbackGenerator`).
8. **Never Motion-Only Feedback**:
   - Every animated transition must pair with a static cue (active color, filled icon, status dot, or badge).

---

## 2. Modern Swift 6 & SwiftUI Craft (`emilkowalski/skills/write-swift`)

Apply these rules whenever editing `iosApp/`:

- **Progressive Disclosure & Value Types**:
  - Default to `struct` and `enum`; reserve `class` for reference identity, `ObservableObject` controllers, or OS resource lifetimes (`AVPlayer`, `URLSession`).
  - Prefer `let` by default; `var` only on actual mutation.
- **Swift 6 Concurrency Safety**:
  - Never call a `@MainActor`-isolated initializer inside a nonisolated default parameter expression (`player: Bridge = Bridge()` fails in Swift 6 / Xcode 16 — use `player: Bridge? = nil` and initialize inside the `@MainActor init`).
  - Keep pure domain models (`YfuseIOSCore`) `Sendable`, `Equatable`, and free of UIKit/SwiftUI imports so `swift test` runs headless and fast.
- **iOS Deployment Target Discipline**:
  - `iosApp` targets **iOS 16.0+**. Guard any iOS 17+ API (`appliesPerFrameHDRDisplayMetadata`, etc.) with `if #available(iOS 17.0, *)`, and avoid iOS 17-only SwiftUI modifiers (`navigationDestination(item:)`) in unguarded paths — use `navigationDestination(isPresented:)` instead.
- **UI Research Discipline**:
  - Never guess measurements from memory; verify real rendered output via screenshots (`ImageComposeScene` / Simulator) and cite exact observed behavior.
