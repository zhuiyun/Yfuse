package com.yfuse.core.designsystem

import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.RadialGradientShader
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

// ---------------------------------------------------------------- brand colours

/*
 * Design tokens transcribed 1:1 from the "Emby 液态玻璃 UI · 设计规范" spec sheet.
 * CSS px map directly to dp; every literal here has a counterpart in the spec.
 */

/** 品牌与功能色 — spec section "品牌与功能色". */
object Brand {
    val Primary = Color(0xFF3D64C9)
    val PrimaryGradTop = Color(0xFF8FB2E8)
    val PrimaryGradBottom = Color(0xFF5B7FD1)
    val Online = Color(0xFF4FB56A)
    val Offline = Color(0xFFC2C9D3)
    val Danger = Color(0xFFC9584A)
    val Imdb = Color(0xFFF5C518)
    val Douban = Color(0xFF2F9E5E)
}

/** Meaningful status colours; feature code should not repurpose the brand accent for state. */
object Semantic {
    val Success = Brand.Online
    val Warning = Color(0xFFD58A3A)
    val Buffering = Color(0xFFFFC857)
    val Error = Brand.Danger
    val Offline = Brand.Offline
}

/** Canonical disabled-state opacities (solid controls, icon/text controls, and form fields). */
object DisabledAlpha {
    const val SOLID = 0.44f
    const val CONTENT = 0.42f
    const val FIELD = 0.52f
}

/** Shared dark surface tones for the video player chrome so feature files never repeat raw hexes. */
object PlayerSurfaceColors {
    val DarkBase = Color(0xFF121622)
    val DarkElevated = Color(0xFF141A26)

    /** The scrim under floating chrome over artwork — the darkest tone the player draws. */
    val Scrim = Color(0xFF080B12)

    /** Hero/key fill over a poster, where the picture must still read through. */
    val HeroFill = Color(0xFF11151F)

    /** Player panel body, a step above [Scrim]. */
    val PanelBody = Color(0xFF141824)

    /** Player panel body on the tabletop deck, a step below [PanelBody]. */
    val DeckBody = Color(0xFF0A0E16)
}

/**
 * Decorative hues for telling unrelated categories apart inside one sheet's own chrome —
 * not status colours ([Semantic]) and not identity colours ([ServerIconTints]).
 *
 * [teal]/[coral]/[amber]/[plum]/[emerald]/[lavender] were three literal copies of the same
 * six values (详情页更多操作、剧集播出日历各一份) before this became the one definition; [ramp]
 * folds in a fourth, differently-valued six-colour list that 文件来源列表 rotated through by
 * index for a per-server accent.
 */
object DecorativeTints {
    val teal = Color(0xFF147E79)
    val coral = Color(0xFFC96662)
    val amber = Color(0xFFC4872E)
    val plum = Color(0xFF76527E)
    val emerald = Color(0xFF238963)
    val lavender = Color(0xFF9582B3)

    /** Index-addressable ramp for per-item colour rotation, e.g. `ramp[hash % ramp.size]`. */
    val ramp: List<Color> =
        listOf(
            Color(0xFF4C7DF0),
            Color(0xFF41A98A),
            Color(0xFFD1705C),
            Color(0xFF8B6FD1),
            Color(0xFFD19A3F),
            Color(0xFF3FA3C4),
        )
}

/**
 * Stable per-server solid colour, deliberately free of gradients.
 *
 * A saved server has no artwork of its own, so its badge is the only thing that tells two
 * of them apart at a glance in a list or a grid. Derived from the id so the same machine
 * keeps the same colour across launches, renames and devices.
 */
fun serverBadgeColor(id: String): Color =
    ServerBadgeColors[(if (id.hashCode() == Int.MIN_VALUE) 0 else abs(id.hashCode())) % ServerBadgeColors.size]

private val ServerBadgeColors =
    listOf(
        Color(0xFF6689D3),
        Color(0xFFC98F5B),
        Color(0xFF8298C1),
        Color(0xFF7198CB),
    )

/**
 * The tints a server can be given by hand.
 *
 * Wider and more saturated than [ServerBadgeColors], which only ever had to keep four
 * auto-assigned badges apart. Once the colour is a choice it also washes the whole card, so
 * the set has to span the hue circle: a grid of twelve servers the user has coloured
 * themselves is navigated by colour before it is read.
 */
val ServerIconTints: List<Color> =
    listOf(
        Color(0xFF5B8DEF),
        Color(0xFF6E62D8),
        Color(0xFF9B5FC0),
        Color(0xFFD1588F),
        Color(0xFFD1584F),
        Color(0xFFD98A3C),
        Color(0xFFC9A227),
        Color(0xFF4FA36B),
        Color(0xFF34A0A4),
        Color(0xFF5E7A8C),
    )

/**
 * A server's colour: the one it was given, or the stable one derived from its id.
 *
 * Falling back to the derived colour rather than to a neutral means a user who never opens
 * the icon picker still gets a grid where no two neighbours look alike.
 */
fun serverTintColor(
    id: String,
    customTint: Long?,
): Color = customTint?.let { Color(it) } ?: serverBadgeColor(id)

/**
 * Fixed per-row colours for settings glyph tiles.
 *
 * Deliberately not the user's accent: every row would then be the same colour and the tiles
 * would be decoration rather than landmarks. These are stable across themes and launches, so
 * a row is found by its colour before its label is read.
 */
object SettingTint {
    val appearance = Color(0xFF7B5CFA)
    val language = Color(0xFF0EA5C6)
    val general = Color(0xFF4F6DF5)
    val library = Color(0xFFE07A2F)
    val components = Color(0xFFA855F7)
    val subtitle = Color(0xFF0284C7)
    val audio = Color(0xFFE14D64)
    val playback = Color(0xFFEF5A3C)
    val danmaku = Color(0xFF10B981)
    val watchTogether = Color(0xFFEC4899)
    val account = Color(0xFF3B82F6)
    val servers = Color(0xFF06B6D4)
    val downloads = Color(0xFF16A34A)
    val sync = Color(0xFF6366F1)
    val advanced = Color(0xFF64748B)
    val cache = Color(0xFFD97706)
}

/**
 * 一起看 avatar gradients, one pair per avatar id. Identity colours like [ServerIconTints]: the
 * same avatar keeps the same tint on every device, in both themes.
 */
val WatchAvatarTints: List<Pair<Color, Color>> =
    listOf(
        Color(0xFF7C4DFF) to Color(0xFFB388FF),
        Color(0xFFFF5252) to Color(0xFFFF8A80),
        Color(0xFF536DFE) to Color(0xFF82B1FF),
        Color(0xFF00BFA5) to Color(0xFF64FFDA),
        Color(0xFFFF6D00) to Color(0xFFFFAB40),
        Color(0xFF455A64) to Color(0xFF90A4AE),
        Color(0xFFD81B60) to Color(0xFFFF80AB),
        Color(0xFF6A1B9A) to Color(0xFFE040FB),
    )

/** 主色渐变 135deg — used for avatars, server badges, category cards. */
val PrimaryGradient: Brush =
    cssLinearGradient(
        135f,
        0f to Brand.PrimaryGradTop,
        1f to Brand.PrimaryGradBottom,
    )

// ---------------------------------------------------------------- theme palette

/**
 * 设计说明文档 §8.2 色彩. Light / dark are one variable set switched under two themes.
 * [Brand.Primary] is the fixed product identity; user-selected interactive emphasis is
 * exposed separately through [LocalAccentColors], so brand artwork never changes with a
 * preference and controls never have to hard-code the brand blue.
 *
 * The product direction uses liquid glass as the primary material. Page backgrounds
 * carry the colour and depth; cards, sheets and controls remain translucent so the
 * surrounding artwork and ambient colour continue through the whole app.
 */
@Immutable
data class Palette(
    /** 页面底色 — the base under the ambient gradient. */
    val background: Color,
    /** 主文字 */
    val text: Color,
    /** 次文字 */
    val sub: Color,
    /** `--pg-sub2` */
    val sub2: Color,
    /** `--pg-body` */
    val body: Color,
    /** `--pg-hint` */
    val hint: Color,
    /** Accessible error text/action colour on [background]. */
    val error: Color,
    /** Content drawn on a solid [error] fill. */
    val onError: Color,
    /** Quiet opaque error-state fill. */
    val errorContainer: Color,
    /** Content drawn on [errorContainer]. */
    val onErrorContainer: Color,
    /**
     * Accessible text for a healthy or finished state (在线、已入库) on [background] and the
     * translucent surfaces. [Semantic.Success] stays the colour of the dot and the fill.
     */
    val success: Color,
    /** Accessible text for a degraded or retrying state; [Semantic.Warning] stays the dot and fill. */
    val warning: Color,
    /** Primary content glass. */
    val card: Color,
    /** `--pg-card2` */
    val card2: Color,
    /** `--pg-card3` */
    val card3: Color,
    /** `--pg-sheet` — media-library content sheet. */
    val sheet: Color,
    /** 浮层玻璃底 — §8.1, 浅色 0.74–0.82 半透明白 / 深色半透明深底. */
    val glass: Color,
    /**
     * The same material for overlays that sit directly over dense content — tab bar,
     * 迷你播放器, sheets.
     *
     * §8.1 pairs its 0.74–0.82 fill with `blur(20-22px)`; that blur is what keeps the bar
     * legible over artwork, and for a long time it did not exist — Compose Multiplatform
     * has no backdrop filter, so this alpha was raised until posters stopped reading
     * through. [backdropBlur] supplies the blur now, and the fill is back to being an
     * ordinary §8.1 fill rather than a compensation for a missing one.
     */
    val glassStrong: Color,
    /** `--pg-border` */
    val border: Color,
    /** `--pg-tabbar-border` */
    val tabbarBorder: Color,
    val isDark: Boolean,
    /** Material tokens start here. Modal scrim, alpha included: what the page is dimmed by while a dialog is up. */
    val scrim: Color,
    /** The dialog panel's own tint, alpha included — see [Modifier.mutedGlassPanel]. */
    val dialogTint: Color,
    /** [body] recalibrated for text that sits on [dialogTint] rather than on [background]. */
    val dialogBody: Color,
    /** [sub2] recalibrated for [dialogTint]. */
    val dialogSub2: Color,
    /** [sub] recalibrated for [dialogTint]. */
    val dialogSub: Color,
    /** [hint] recalibrated for [dialogTint]: placeholder and empty-state copy inside a dialog. */
    val dialogHint: Color,
    /** The neutral plate controls inside a dialog fall back to under 减弱透明度. */
    val mutedControl: Color,
    /** 毛玻璃's cool haze, mixed into every frosted fill. */
    val mist: Color,
    /** 毛玻璃's shade at the foot of the pane. */
    val depth: Color,
    /** 液态玻璃 plate shade — the foot of a card or sheet's body ramp. */
    val liquidDepth: Color,
    /** 液态玻璃 control shade — the foot of a button's body ramp, denser than a plate's. */
    val controlDepth: Color,
    /** Opaque stand-ins for every translucent fill under 减弱透明度. */
    val reducedFill: OpaqueFills,
    /** Loading placeholder blocks. */
    val skeleton: Color,
    /** The navigation lens's two pearl ends, blended through the accent. */
    val pearlRose: Color,
    val pearlBlue: Color,
) {
    /**
     * The ink for a label beside a [Semantic] status dot.
     *
     * The [Semantic] colours are picked to read as dots and fills; as text they fell to 1.5–4:1
     * on the light theme's glass. Offline is plain secondary text: it needs no hue to be read.
     */
    fun statusText(fill: Color): Color =
        when (fill) {
            Semantic.Success -> success
            Semantic.Warning -> warning
            Semantic.Error -> error
            Semantic.Offline -> sub
            else -> fill
        }
}

/**
 * What each translucent fill becomes when the user asks for 减弱透明度. Opaque, so nothing
 * shows through, and still tinted towards the surface it replaces so the hierarchy survives.
 */
@Immutable
data class OpaqueFills(
    val card: Color,
    val card2: Color,
    val card3: Color,
    val sheet: Color,
    val glass: Color,
    val glassStrong: Color,
    /** For translucent-white controls that carry white glyphs over artwork: a dark plate in both themes. */
    val control: Color,
    /** What [Palette.border] and [Palette.tabbarBorder] become: an edge that reads on an opaque plate. */
    val border: Color,
)

/**
 * The greys were transcribed from the prototype and never measured against the page they
 * landed on. On [background] (`#F3F5F8`): `sub2` was 2.80:1 and `hint` 1.93:1 — and `sub2`
 * carries 年份, 条目数 and every card's second line, at the smallest sizes in the app.
 * `sub` was 4.47:1, missing 4.5:1 by a hair.
 *
 * All three now clear 4.5:1. `hint` is not decoration — it is placeholder copy, 「正在读取
 * 服务器状态…」 and empty-state text — so it takes the same floor as the rest.
 *
 * That floor compresses the quiet end: `sub2` and `hint` land within a couple of units of
 * each other, because on a background this light there is simply no room for two more steps
 * below `sub` that are still legible. The four-step hierarchy survives in the three above
 * them; between those last two, size and weight carry the difference, which is what they
 * were already doing.
 */
val LightPalette =
    Palette(
        background = Color(0xFFF3F5F8),
        text = Color(0xFF151A22),
        // 4.47:1 → 5.10:1
        sub = Color(0xFF5F6876),
        // 2.80:1 → 4.65:1
        sub2 = Color(0xFF666E7C),
        // 5.43:1 — already passed.
        body = Color(0xFF5A6472),
        // 1.93:1 → 4.57:1
        hint = Color(0xFF686F7D),
        // 5.98:1 on the page background; Brand.Danger itself is only 3.86:1 here.
        error = Color(0xFFB3261E),
        onError = Color.White,
        errorContainer = Color(0xFFF9E3E0),
        onErrorContainer = Color(0xFF410E0B),
        // 5.3:1 on the page and 5.6:1 on `card`. As text, Semantic.Success and Semantic.Warning
        // were 2.4:1 and 2.6:1 on the page.
        success = Color(0xFF1F743A),
        warning = Color(0xFF94570F),
        card = Color.White.copy(alpha = 0.62f),
        card2 = Color.White.copy(alpha = 0.46f),
        card3 = Color.White.copy(alpha = 0.72f),
        sheet = Color.White.copy(alpha = 0.58f),
        glass = Color.White.copy(alpha = 0.54f),
        glassStrong = Color.White.copy(alpha = 0.72f),
        border = Color.White.copy(alpha = 0.70f),
        tabbarBorder = Color.White.copy(alpha = 0.82f),
        isDark = false,
        scrim = Color(0xFF0A0E16).copy(alpha = 0.30f),
        // Keep the dialog tokens in step with the default material in both themes.
        dialogTint = Color(0xFFF5F8FB).copy(alpha = 0.54f),
        dialogBody = Color(0xFF505866),
        dialogSub2 = Color(0xFF525B69),
        dialogSub = Color(0xFF505968),
        dialogHint = Color(0xFF545C6A),
        mutedControl = Color(0xFFBEC3CB),
        mist = Color(0xFFDCE7F4),
        depth = Color(0xFFC8D6E6),
        liquidDepth = Color(0xFFDCE5F1),
        controlDepth = Color(0xFF8CA1C1),
        reducedFill =
            OpaqueFills(
                card = Color(0xFFF6F8FC),
                card2 = Color(0xFFEEF2F7),
                card3 = Color(0xFFF3F6FA),
                sheet = Color(0xFFF4F7FB),
                glass = Color(0xFFEDF2F8),
                glassStrong = Color(0xFFE8EEF7),
                control = Color(0xFF303A4D),
                border = Color(0xFFD3DBE7),
            ),
        skeleton = Color(0x2996A0B4),
        pearlRose = Color(0xFFE5A4EE),
        pearlBlue = Color(0xFFB4DAFA),
    )

val DarkPalette =
    Palette(
        background = Color(0xFF080D17),
        text = Color(0xFFEEF0F3),
        sub = Color(0xFF9AA4B4),
        sub2 = Color(0xFF9199A8),
        body = Color(0xFFB7BFCB),
        // 4.02:1 on this background → 4.76:1. The dark palette's other greys already cleared
        // 4.5:1 by a wide margin; this was the one that did not.
        hint = Color(0xFF767E8C),
        // 11.45:1 on the page background and 10.07:1 against its dark on-error ink.
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF31111D),
        errorContainer = Color(0xFF35171A),
        onErrorContainer = Color(0xFFFFDAD6),
        // The same tone as `error`: above 11:1 on the page and 10:1 on `card`.
        success = Color(0xFF8ED8A0),
        warning = Color(0xFFFFB870),
        card = Color(0xFF182235).copy(alpha = 0.62f),
        card2 = Color(0xFF111A2A).copy(alpha = 0.48f),
        card3 = Color(0xFF202D43).copy(alpha = 0.70f),
        sheet = Color(0xFF111A2A).copy(alpha = 0.62f),
        glass = Color(0xFF111A29).copy(alpha = 0.58f),
        glassStrong = Color(0xFF111A29).copy(alpha = 0.76f),
        border = Color.White.copy(alpha = 0.18f),
        tabbarBorder = Color.White.copy(alpha = 0.24f),
        isDark = true,
        scrim = Color(0xFF0A0E16).copy(alpha = 0.28f),
        dialogTint = Color(0xFF17222C).copy(alpha = 0.64f),
        dialogBody = Color(0xFFB7BFCB),
        dialogSub2 = Color(0xFF9199A8),
        dialogSub = Color(0xFF9AA4B4),
        // The page's hint is 4.3:1 on the lighter pane.
        dialogHint = Color(0xFF7E8694),
        mutedControl = Color(0xFF353B45),
        mist = Color(0xFF213149),
        depth = Color(0xFF09111F),
        liquidDepth = Color(0xFF070C16),
        controlDepth = Color(0xFF04070E),
        reducedFill =
            OpaqueFills(
                card = Color(0xFF1A2437),
                card2 = Color(0xFF151F31),
                card3 = Color(0xFF202D43),
                sheet = Color(0xFF131D2D),
                glass = Color(0xFF172235),
                glassStrong = Color(0xFF1B273B),
                control = Color(0xFF273246),
                border = Color.White.copy(alpha = 0.24f),
            ),
        skeleton = Color.White.copy(alpha = 0.08f),
        pearlRose = Color(0xFFE5A4EE),
        pearlBlue = Color(0xFFB4DAFA),
    )

// ---------------------------------------------------------------- player colours

/** 播放器背景 `linear-gradient(155deg,#2C3B57,#0C1018 60%)`. */
val PlayerBackground: Brush =
    cssLinearGradient(
        155f,
        0f to Color(0xFF2C3B57),
        0.6f to Color(0xFF0C1018),
    )

/** `radial-gradient(circle at 30% 20%,rgba(120,150,220,.25),transparent 60%)`. */
val PlayerGlowPortrait: Brush =
    cssRadialGradient(
        centerX = 0.30f,
        centerY = 0.20f,
        endStop = 0.60f,
        inner = Color(0xFF7896DC).copy(alpha = 0.25f),
    )

/** Landscape variant: `circle at 25% 30%,rgba(120,150,220,.22)`. */
val PlayerGlowLandscape: Brush =
    cssRadialGradient(
        centerX = 0.25f,
        centerY = 0.30f,
        endStop = 0.60f,
        inner = Color(0xFF7896DC).copy(alpha = 0.22f),
    )

/** Player chrome literals shared by the portrait and landscape surfaces. */
object PlayerTokens {
    val panelFill = Color(0xFF121622).copy(alpha = 0.45f) // rgba(18,22,34,.45)
    val topBarFill = Color(0xFF141A28).copy(alpha = 0.40f) // rgba(20,26,40,.4)
    val drawerFill = Color(0xFF121622).copy(alpha = 0.75f) // rgba(18,22,34,.75)
    val drawerFillLandscape = Color(0xFF121622).copy(alpha = 0.70f)
    val nextUpFill = Color(0xFF141826).copy(alpha = 0.72f) // rgba(20,24,38,.72)
    val hairline = Color.White.copy(alpha = 0.18f)
    val chipFill = Color.White.copy(alpha = 0.14f)
    val chipBorder = Color.White.copy(alpha = 0.22f)

    /**
     * Opaque, now that the play key has no ring to define it. At 0.68 the picture showed
     * through the one control that has to be found at a glance in a dark room.
     */
    val playFill = Color.White.copy(alpha = 0.94f)
    val onPlay = Color(0xFF141A26)
    val trackFill = Color.White.copy(alpha = 0.22f)
    val trackFillLandscape = Color.White.copy(alpha = 0.24f)
    val timeText = Color.White.copy(alpha = 0.70f)
    val timeTextLandscape = Color.White.copy(alpha = 0.75f)
    val footerText = Color.White.copy(alpha = 0.65f)
    val sheetFill = Color.White.copy(alpha = 0.76f)
    val sheetFillLandscape = Color.White.copy(alpha = 0.80f)
    val nextUpRing = Color(0xFF7FA2E8)
    val nextUpRingTrack = Color.White.copy(alpha = 0.15f)
    val nextUpCore = Color(0xFF151A26)

    /** Calm blue used only until artwork extraction resolves (or when artwork is unavailable). */
    val progressAccentFallback = Color(0xFF6F9FEA)

    /** Progress fill `linear-gradient(90deg,#7FA2E8,#A7C0F2)`. */
    val progress: Brush =
        cssLinearGradient(
            90f,
            0f to Color(0xFF7FA2E8),
            1f to Color(0xFFA7C0F2),
        )
}

/** Mini player — `.miniplayer`. */
object MiniPlayerTokens {
    val fill = Color(0xFF121622).copy(alpha = 0.75f)
    val border = Color.White.copy(alpha = 0.16f)
    val artwork: Brush =
        cssLinearGradient(
            135f,
            0f to Color(0xFF3A4A6B),
            1f to Color(0xFF1B2436),
        )
}

// ---------------------------------------------------------------- metrics

/**
 * 设计说明文档 §8.4 圆角与间距.
 *
 * Values are the spec's prototype-canvas px carried over as dp, which is the convention
 * the whole codebase uses. The spec's ×1.31 canvas→pt factor is *not* applied: it targets
 * a 393 pt iPhone baseline, and scaling by it on a typical 360 dp Android phone visibly
 * inflates the layout.
 *
 * **圆角三档，不允许中间值** — anything that needs a radius picks [small], [medium] or
 * [large]. The old 14 / 20 / 24 / 31 px steps are gone.
 */
object Dimens {
    /** 页面水平内边距统一 18px */
    val pageHorizontal = 18.dp

    /**
     * Gap between the status bar and the first row. The prototype's screens use
     * `padding-top:52px` over a `40px` status bar, so the real inset is 12px —
     * applied on top of `statusBarsPadding()`, whose height varies by device.
     */
    val contentTop = 20.dp

    /**
     * 滚动容器底部预留供浮层组避让（tab bar + its inset, plus breathing room).
     *
     * The spec's 134px was written for a 68px bar; the bar is [tabBarHeight] now, so this is
     * `tabBarHeight + 2 × tabBarInset + 32` rather than the literal.
     */
    val contentBottom = 122.dp

    /** 卡片间距 8–14px */
    val cardGap = 14.dp

    /** 大区块间距 18–22px */
    val sectionGap = 22.dp

    // ------------------------------------------------------------ 间距阶梯

    /**
     * The 4dp spacing ladder — `Dimens.space.md` and so on. Every gap, inset and padding in
     * the app should be one of these; a value between two steps is a sign that a component
     * is compensating for its neighbour.
     */
    val space: SpaceScale = SpaceScale

    // ------------------------------------------------------------ 圆角三档

    /** 小 10px — 缩略图、内嵌小块. */
    val small = 10.dp

    /** 中 16px — 海报、按钮、胶囊、菜单. */
    val medium = 16.dp

    /** 大 26px — sheet、迷你播放器、tab bar. */
    val large = 26.dp

    /** The same three steps, named for what they are — `Dimens.radius.medium`. */
    val radius: RadiusScale = RadiusScale

    /**
     * 悬浮 Tab Bar — 参考大胶囊导航，保留 14dp 左右悬浮边距.
     *
     * 68dp was a full quarter of the smallest phone's usable height once the inset and the
     * navigation bar were counted. 52dp is the floor: a 34dp glyph box, one caption line and
     * the padding around them — see `dockHeight` in the app shell, which grows this with the
     * font scale so the caption is never clipped under 大号文字.
     */
    val tabBarHeight = 52.dp
    val tabBarInset = 14.dp

    /** 卡片描边 */
    val hairline = 1.dp

    /**
     * The glyph box for an icon-only control sitting in a [MinTouchTarget] slot — the toolbar
     * cluster, the tab bar, the card overflow key.
     *
     * These call sites had drifted to 16 / 17 / 18dp with no reason given for the difference, so
     * two capsules on adjacent pages did not match. 18dp leaves 15dp of air around the glyph in a
     * 48dp slot, which is the ratio the stroked 24-viewport icons are drawn for.
     */
    val iconToolbar = 18.dp
}

/** The 4dp ladder behind [Dimens.space]. */
object SpaceScale {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
}

/** The three radii behind [Dimens.radius]; the values are [Dimens.small] / [medium] / [large]. */
object RadiusScale {
    val small = 10.dp
    val medium = 16.dp
    val large = 26.dp
}

/**
 * Space the scrollable content must leave for the floating overlay stack — the one
 * definition; the app shell used to carry a duplicate.
 */
val TabBarInset = Dimens.contentBottom

// ---------------------------------------------------------------- motion

/**
 * 设计说明文档 §3.1 转场体系 — five transitions, all on one iOS curve. Durations are ms.
 *
 * 开启「减弱动态效果」后全部降为瞬时切换（see [AccessibilityPreferences] consumers).
 */
object Motion {
    /** `cubic-bezier(.32,.72,0,1)` — the default easing; tuned dialog curves are kept in [Dialog]. */
    val Curve =
        androidx.compose.animation.core
            .CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

    /**
     * A duration on the house curve — how a timed animation is written outside this file.
     *
     * A bare `tween(ms)` falls back to Compose's FastOutSlowIn, which is how 32 transitions came
     * to disagree with the rest of the app about how things arrive: the toast faded on one curve
     * and slid on another, list items entered on a third.
     */
    fun <T> tween(
        durationMillis: Int,
        delayMillis: Int = 0,
        easing: Easing = Curve,
    ): TweenSpec<T> = TweenSpec(durationMillis, delayMillis, easing)

    /**
     * The size half of an `AnimatedContent` swap.
     *
     * `togetherWith` quietly adds a default spring [SizeTransform] that answers only to the
     * system's animator scale, so under our own 减弱动态效果 the fade was already instant while the
     * container still sprang to its new size. Pass this through `using`.
     */
    fun sizeTransform(reduceMotion: Boolean): SizeTransform? =
        if (reduceMotion) {
            null
        } else {
            SizeTransform(clip = true) { _, _ -> settle() }
        }

    // Semantic duration defaults. PUSH, TAB, MODAL, ACCENT, and CAROUSEL reuse this vocabulary.
    // Other transitions retain individually tuned durations.
    const val QUICK = 120
    const val STANDARD = 180
    const val EMPHASIZED = 280
    const val AMBIENT = 500

    const val STATE_HANDOFF = 150
    const val DISCLOSURE = 160

    /**
     * A wait shorter than this never shows its indicator. A request answered from cache would
     * otherwise flash a skeleton or an orb for a frame or two, which reads as a glitch.
     */
    const val BUSY_SHOW_AFTER = STANDARD

    /** Once a wait indicator has appeared it stays at least this long, so it reads as an answer. */
    const val BUSY_MIN_VISIBLE = 400

    /**
     * Under 减弱动态效果 a change of scene still fades — no movement, no scale — for this long.
     * A cut from a light page to a black player is the one "instant" change harsher than motion.
     */
    const val REDUCED_FADE = 150

    /** How long the hero reel rests on a page before it moves on by itself. */
    const val CAROUSEL_DWELL = 6_000

    // Decorative periods and individually tuned arrivals retain their existing timing.
    const val DETAIL_LOADING_BLOOM = 6_000
    const val DOWNLOAD_FLOW = 1_400
    const val DOWNLOAD_COMPLETE = 380
    const val THEME_CROSSFADE = 380
    const val ARTWORK_REVEAL = 400
    const val POSTER_FADE = 180
    const val NEXT_UP_INTERPOLATION = 500
    const val SEARCH_REVEAL = 1100
    const val SEARCH_ROW_STAGGER = 55
    const val WAIT_HALF_CYCLE = 850
    const val ARRIVAL_REVEAL = 480
    const val ATTENTION_SWEEP = 520
    const val BURST = 420
    const val SKELETON_PULSE = 1_600
    const val SKELETON_SWEEP = 2_800
    const val SKELETON_PHASE_STEP = 110
    const val PLAYER_SEEK_FEEDBACK = 420
    const val AMBIENT_LIGHT_FADE = 600
    const val CONTINUITY_ENTER = 140
    const val CONTINUITY_EXIT = 320
    const val OLED_PROTECTION = 450
    const val PLAYER_CHROME_STAGGER = 40
    const val WATCH_REACTION = 2_600
    const val SEARCH_WIGGLE_OUT = 90
    const val SEARCH_WIGGLE_BACK = 110
    const val TAB_BOUNCE_SELECT = 100
    const val TAB_BOUNCE_RESELECT = 95
    const val DOLBY_SHEEN = 900
    const val RANDOM_PICK_SWEEP = 540
    const val TAB_SWEEP = 220
    const val COMPLETION_EDGE = 240

    /** Shared dialog timing slots; stored enum names and all existing durations stay intact. */
    object Dialog {
        const val ENTER_QUICK = 360
        const val ENTER_STANDARD = 380
        const val ENTER_EMPHASIZED = 400
        const val ENTER_EXTENDED = 420
        const val EXIT_QUICK = 240
        const val EXIT_COMPACT = 250
        const val EXIT_STANDARD = 260
        const val EXIT_EMPHASIZED = 280
        const val EXIT_EXTENDED = 300
        val EnterCurve =
            androidx.compose.animation.core
                .CubicBezierEasing(0.2f, 0.45f, 0.25f, 1f)
        val ExitCurve =
            androidx.compose.animation.core
                .CubicBezierEasing(0.4f, 0f, 0.75f, 0.65f)
    }

    // ------------------------------------------------------------ 弹簧
    //
    // Durations belong to transitions — a page arriving takes as long as it takes, and the
    // user is not steering it. They are the wrong model for anything the user can interrupt,
    // because a `tween` restarts from wherever it had got to and runs the full duration
    // again: press the same key twice quickly and the second answer is slower and shallower
    // than the first. A spring carries the current velocity into the new animation instead,
    // which is why every direct-manipulation surface on iOS is one.

    /**
     * M3 Expressive spatial spring (`compose-graphics/m3-expressive-deep.md`): subtle organic
     * overshoot for hero reveals, 3D card flips, and elastic glass controls.
     */
    fun <T> expressiveSpatial(reduceMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reduceMotion) snap() else spring(dampingRatio = 0.72f, stiffness = 380f)

    /** Fast spatial spring for crisp direct-manipulation snaps and small controls. */
    fun <T> fastSpatial(reduceMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reduceMotion) snap() else spring(dampingRatio = 0.85f, stiffness = 900f)

    /**
     * Critically damped (`dampingRatio = 1.0f`) effects spring for opacity & color transitions:
     * zero overshoot so alpha and color never bounce past bounds.
     */
    fun <T> effectsSpring(reduceMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reduceMotion) snap() else spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f)

    /** 按下 — 90ms，无回弹. The finger is already there; anything slower reads as lag. */
    const val PRESS_IN = 90

    /** How much overshoot the release carries. Low enough to feel taut, not springy. */
    private const val PRESS_DAMPING = 0.6f

    /**
     * The two halves of a press. Down is a short ease, up is a spring — see [PRESS_IN].
     * Instant under 减弱动态效果, in both directions.
     */
    fun pressSpec(
        pressed: Boolean,
        reduceMotion: Boolean,
    ): AnimationSpec<Float> =
        when {
            reduceMotion -> snap()
            pressed -> tween(PRESS_IN, easing = Curve)
            else -> spring(dampingRatio = PRESS_DAMPING, stiffness = Spring.StiffnessMedium)
        }

    /**
     * Moving between two resting states — the tab pill, a chip, an indicator. Barely
     * overshoots; the point is interruptibility rather than bounce.
     */
    fun <T> settle(): SpringSpec<T> = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)

    /** Rubber-band release: carries the user's fling home without a visible second bounce. */
    fun <T> overscroll(): SpringSpec<T> = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessLow)

    /** Right-edge drawers remain interruptible while opening, settling, or cancelling back. */
    fun <T> drawer(): SpringSpec<T> = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)

    /**
     * 浮起菜单: a poster lifting into its preview card, and settling back into the grid. A touch
     * under-damped, so the card arrives with some weight instead of a bounce.
     */
    fun <T> lift(): SpringSpec<T> = spring(dampingRatio = 0.8f, stiffness = 380f)

    /** Something turning on — a favourite, a follow: one dip, one small rebound, rest. */
    fun <T> burst(): SpringSpec<T> = spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMediumLow)

    /** Something turning off: a brief swell that settles without passing rest. */
    fun <T> burstRelease(): SpringSpec<T> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium)

    /** [settle], or an instant cut under 减弱动态效果. */
    fun <T> settle(reduceMotion: Boolean): FiniteAnimationSpec<T> = if (reduceMotion) snap() else settle<T>()

    /**
     * The edge at the front of the root-tab selection pill. It gets to the new cell first,
     * briefly pulling the glass wider in the direction of travel.
     */
    fun <T> tabIndicatorLeading(): SpringSpec<T> = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium)

    /**
     * The edge behind the moving root-tab selection pill. A softer spring makes it trail the
     * leading edge, while drawing code caps the stretch so a long jump never spans icons.
     */
    fun <T> tabIndicatorTrailing(): SpringSpec<T> = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow)

    /** Dock width expansion/collapse spring; snaps when reduceMotion is active. */
    fun dockWidth(reduceMotion: Boolean): FiniteAnimationSpec<androidx.compose.ui.unit.Dp> =
        if (reduceMotion) snap() else spring(dampingRatio = 0.92f, stiffness = 360f)

    /** Widget carousel/orbit snap spring; snaps when reduceMotion is active. */
    fun carouselSnap(reduceMotion: Boolean): FiniteAnimationSpec<Float> =
        if (reduceMotion) snap() else spring(dampingRatio = 0.94f, stiffness = 340f)

    /** Selected tab glyphs arrive with one restrained overshoot, then settle at full size. */
    fun tabIcon(reduceMotion: Boolean): FiniteAnimationSpec<Float> =
        if (reduceMotion) {
            snap()
        } else {
            spring(dampingRatio = 0.76f, stiffness = 460f)
        }

    /** The dragged liquid edge is tighter than its tail; release retains the tuned weight. */
    fun liquidTabEdge(
        reduceMotion: Boolean,
        dragging: Boolean,
        leading: Boolean,
    ): FiniteAnimationSpec<Float> =
        if (reduceMotion) {
            snap()
        } else {
            val stiffness =
                when {
                    dragging && leading -> 700f
                    dragging -> 240f
                    leading -> 300f
                    else -> 155f
                }
            spring(dampingRatio = 0.92f, stiffness = stiffness)
        }

    /**
     * 跟手返回: a page flying back into the poster it came from, or springing back to full screen
     * when let go short. Barely under-damped, so the card lands without a bounce.
     */
    fun <T> zoomBack(): SpringSpec<T> = oneTake()

    /**
     * 一镜到底 — poster → 详情 → back as one shot on one clock. The shared artwork morph, a lifted
     * card opening into the page it names and 跟手返回's flight all run on this spring (the
     * [zoomBack] one, ζ 0.86 · k 380), so any leg can be caught mid-flight and sent back the other
     * way from where it is, at the speed it has. The three used to run on three clocks — a 280 ms
     * tween, the player's wall clock and this spring — and only the spring could turn round.
     *
     * [visibilityThreshold] is where it may stop: pixels land to the pixel, a 0..1 progress needs
     * [ONE_TAKE_PROGRESS_THRESHOLD] to do the same over a screen's worth of travel.
     */
    fun <T> oneTake(visibilityThreshold: T? = null): SpringSpec<T> =
        spring(
            dampingRatio = ONE_TAKE_DAMPING,
            stiffness = ONE_TAKE_STIFFNESS,
            visibilityThreshold = visibilityThreshold,
        )

    /**
     * [oneTake]'s opacity: the same stiffness, critically damped. A fade on the bounds' own clock
     * arrives with them, and never passes its end the way the bounds' slight overshoot may.
     */
    fun <T> oneTakeFade(): SpringSpec<T> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = ONE_TAKE_STIFFNESS)

    private const val ONE_TAKE_DAMPING = 0.86f
    private const val ONE_TAKE_STIFFNESS = 380f

    /**
     * Where a 0..1 [oneTake] progress stops: 0.2% of the way, a few pixels of even a full-screen
     * flight. The default 1% ended it early and snapped the last stretch in a single frame.
     */
    const val ONE_TAKE_PROGRESS_THRESHOLD = 0.002f

    /**
     * 片尾接管: the whole picture drawing back into its corner as the credits start, and growing
     * back for 看完片尾. Softer than a control's spring — a screen's worth of picture is moving — and
     * without a bounce, which on a film reads as the video glitching.
     */
    fun <T> creditsTakeover(): SpringSpec<T> = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessLow)

    /** 推进（详情 / 类型 / 下载）— 右侧 30px 滑入 + 淡入. */
    const val PUSH = EMPHASIZED
    val pushOffset = 30.dp

    /** 返回 — 左侧 22px 滑入 + 淡入. */
    const val POP = 260
    val popOffset = 22.dp

    /** How far a route's corners round while it is leaving under a predictive back — 0 at rest. */
    val routeReturnCorner = 24.dp

    /** 搜索 arrives from just below its resting place; a full slide would read as a sheet. */
    val searchTravel = 14.dp

    /**
     * 平级切 tab — 0.97 缩放淡入.
     *
     * It was 0.986, which is a scale nobody can see: the tab switch read as a plain crossfade
     * while 搜索 — the one tab with its own entrance — arrived from 0.97 alongside it. Equal-level
     * destinations now share that figure, and 搜索 keeps its slide as the thing that sets it apart.
     */
    const val TAB = STANDARD
    const val TAB_SCALE_FROM = 0.97f

    /** 覆盖（播放器 / 菜单）— 上滑淡入；每处覆盖层自带其行程. */
    const val MODAL = EMPHASIZED

    /** 展开（迷你播放器 / 顶图）— 详情页顶图只做克制的 1.08 → 1. */
    const val EXPAND = 300
    const val DETAIL_HERO_SCALE_FROM = 1.08f

    /**
     * 作品主色跟随切换 — the artwork accent easing from one title's colour to the next.
     *
     * Slower than a tab switch and faster than the image it belongs to: the wash is
     * background, and a page that recolours as fast as it redraws reads as a flicker.
     */
    const val ACCENT = AMBIENT

    /** A full-width artwork change deserves more time than local component movement. */
    const val CAROUSEL = 650
    const val CAROUSEL_CAPTION = 440
    const val CAROUSEL_CAPTION_STAGE = 360
    const val CAROUSEL_CAPTION_STAGGER = 40
    const val CAROUSEL_COLOR = 600

    /**
     * One turn of an indeterminate spinner — the arc round the player's play key while it stalls.
     *
     * Slow enough to read as "working" rather than "frantic".
     */
    const val SPINNER_TURN = 900
}

// ---------------------------------------------------------------- typography

/**
 * The spec pairs Noto Sans SC (Chinese) with Manrope (Latin/numerals).
 *
 * Chinese resolves through the platform default, which on Android *is* Noto Sans CJK.
 * Manrope is bundled — see [NumericFontFamily] for why it is worth the file. Sizes,
 * weights and line heights below are the annotated values.
 */
private val SansSc = FontFamily.Default
private val Manrope = NumericFontFamily

/**
 * The smallest type the app is allowed to set, and the smallest it is allowed to set for
 * running copy.
 *
 * [Dimens] explains why the spec's ×1.31 canvas→pt factor is not applied: it inflates the
 * layout on a 360dp phone. The side effect nobody costed is that the *type* came over at
 * canvas scale too, so 年份 and 条目数 were being set at 9.5sp and card titles at 11sp.
 * Apple's floor for a caption is 11pt and for running text 17pt; Android's Material scale
 * bottoms out at 11sp for labels and 14sp for body.
 *
 * These two floors lift the bottom of the ladder without touching its top, so the four-step
 * hierarchy and every relative relationship in the spec survive — 9.5 and 10 both become
 * 11, and the 11.5/12.5/13 body sizes become 12.5/13/13. Sizes already above the floor are
 * passed through untouched.
 */
private const val MIN_TYPE_SP = 12f
private const val MIN_BODY_SP = 12.5f

/**
 * `font: <weight> <size>px 'Noto Sans SC'`
 *
 * Chinese glyphs carry far more detail per em than Latin, so this is the one that has to
 * clear [MIN_BODY_SP] rather than [MIN_TYPE_SP] — a 9.5sp 宋体-weight glyph is not small,
 * it is unreadable.
 */
internal fun sc(
    size: Float,
    weight: Int,
    lineHeight: Float? = null,
): TextStyle {
    val resolved = size.coerceAtLeast(MIN_BODY_SP)
    return TextStyle(
        fontFamily = SansSc,
        fontSize = resolved.sp,
        fontWeight = FontWeight(weight),
        // Scaled from the requested size so a lifted size keeps the caller's intended ratio
        // rather than inheriting a line height tuned for smaller type.
        lineHeight = (lineHeight?.let { it * resolved / size } ?: (resolved * 1.35f)).sp,
    )
}

/**
 * `font: <weight> <size>px Manrope`
 *
 * Numerals and short Latin labels — years, counts, durations, badges. Manrope's figures are
 * open enough to hold together at [MIN_TYPE_SP], which Chinese is not.
 */
internal fun mr(
    size: Float,
    weight: Int,
    lineHeight: Float? = null,
): TextStyle {
    val resolved = size.coerceAtLeast(MIN_TYPE_SP)
    return TextStyle(
        fontFamily = Manrope,
        fontSize = resolved.sp,
        fontWeight = FontWeight(weight),
        lineHeight = (lineHeight?.let { it * resolved / size } ?: (resolved * 1.35f)).sp,
    )
}

/**
 * 设计说明文档 §8.3 字体四级体系 — 四级层次，不新增字号. Sizes are the spec's canvas px
 * carried over as sp; see [Dimens] on why the ×1.31 factor is not applied.
 *
 * Feature code reaches for [AppTypography], which is the same four levels with their three
 * weights; this is the raw ladder behind it and stays inside the design system.
 */
internal object Type {
    /** Display · 800 · 22–26px — 页面主标题、hero 片名. */
    fun display(size: Float = 26f) = sc(size, 800)

    /** Section · 700 · 15–18px — 货架标题、顶栏标题. */
    fun section(size: Float = 18f) = sc(size, 700)

    /** Body · 400–600 · 11.5–13px — 卡片标题、简介、列表行. */
    fun body(
        size: Float = 13f,
        weight: Int = 400,
    ) = sc(size, weight)

    /** Caption · 400–700 · 9–11px — 年份、条目数、徽章. */
    fun caption(
        size: Float = 11f,
        weight: Int = 400,
    ) = mr(size, weight)
}

// ---------------------------------------------------------------- gradient helpers

/**
 * The one light every glass surface in the app is lit by.
 *
 * Highlights were written per surface and had drifted into five directions — a vertical body
 * ramp here, a 145° one there, 165° further on, a rim that assumed an upper-left source, and a
 * page ground whose radial glow sat in the *lower* left. Material lit from five sides does not
 * read as one material. These are the shared numbers; a surface that needs a different angle
 * should say why in a comment rather than pick one.
 */
object GlassLight {
    /**
     * The direction the light travels in, as CSS `linear-gradient` degrees: 0 points up and
     * angles advance clockwise, so 155° runs from the upper left down to the lower right. Every
     * body ramp, sheen and rim in the app derives from this.
     */
    const val DIRECTION = 155f

    /** Where the key light sits inside a surface, as fractions of its width and height. */
    const val ORIGIN_X = 0.14f
    const val ORIGIN_Y = 0.06f
}

/**
 * CSS `linear-gradient(<deg>, …)`: 0deg points up, angles advance clockwise, and the
 * gradient line is sized so the first and last stops land on the box corners.
 */
fun cssLinearGradient(
    degrees: Float,
    vararg stops: Pair<Float, Color>,
): Brush =
    object : ShaderBrush() {
        override fun createShader(size: Size): Shader {
            val rad = degrees * PI.toFloat() / 180f
            val dx = sin(rad)
            val dy = -cos(rad)
            val length = abs(size.width * dx) + abs(size.height * dy)
            val cx = size.width / 2f
            val cy = size.height / 2f
            return LinearGradientShader(
                from = Offset(cx - dx * length / 2f, cy - dy * length / 2f),
                to = Offset(cx + dx * length / 2f, cy + dy * length / 2f),
                colors = stops.map { it.second },
                colorStops = stops.map { it.first },
                tileMode = TileMode.Clamp,
            )
        }
    }

/** CSS `radial-gradient(circle at x% y%, <inner>, transparent <endStop>)`. */
fun cssRadialGradient(
    centerX: Float,
    centerY: Float,
    endStop: Float,
    inner: Color,
): Brush =
    object : ShaderBrush() {
        override fun createShader(size: Size): Shader {
            // `circle` with no explicit extent defaults to farthest-corner.
            val cx = size.width * centerX
            val cy = size.height * centerY
            val radius =
                maxOf(
                    hypot(cx, cy),
                    hypot(size.width - cx, cy),
                    hypot(cx, size.height - cy),
                    hypot(size.width - cx, size.height - cy),
                ) * endStop
            return RadialGradientShader(
                center = Offset(cx, cy),
                radius = radius.coerceAtLeast(1f),
                colors = listOf(inner, inner.copy(alpha = 0f)),
                colorStops = listOf(0f, 1f),
                tileMode = TileMode.Clamp,
            )
        }
    }

private fun hypot(
    a: Float,
    b: Float,
): Float = kotlin.math.sqrt(a * a + b * b)

/** CSS `linear-gradient(0deg, …)` scrim over artwork, expressed as stop pairs. */
fun scrim(vararg stops: Pair<Float, Color>): Brush = cssLinearGradient(0f, *stops)
