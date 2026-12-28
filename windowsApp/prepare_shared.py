"""Bind the desktop UI to files in commonMain. Never write to the mobile tree."""
from pathlib import Path
import sys

HERE = Path(__file__).resolve().parent
COMMON = HERE.parent / "composeApp/src/commonMain/kotlin/com/yfuse"
DS = "core/designsystem/"


def extract(path, start, end):
    """Share declarations that currently live in files with mobile-only dependencies."""
    body = (COMMON / path).read_text(encoding="utf-8")
    if body.count(start) != 1:
        raise ValueError(f"Review desktop source selection in {path}: {start}")
    start_at = body.index(start)
    return body[start_at:body.index(end, start_at)].strip() + "\n"


# No Coil, Android window flags or Android service bindings in the desktop target.
TAB = ("import com.yfuse.app.RootComponent.Tab", "import com.yfuse.app.NavigationTab as Tab")
STATS = "feature/personal/ViewingStatisticsScreen.kt"
BINDINGS = {
    "app/BottomNavigationDock.kt": [TAB],
    "app/AdaptiveWindow.kt": [TAB],
    DS + "Indicators.kt": [
        # Desktop uses the full accessible hit area for mouse and keyboard selection.
        ("val screenReader = rememberScreenReaderActive()", ""),
        ("val expandedTouch = screenReader || accessibility.largeText", "val expandedTouch = true"),
    ],
    DS + "SharedMediaTransition.kt": [
        ("import androidx.navigation3.ui.LocalNavAnimatedContentScope", ""),
        ("val base = tracked.zoomBackSource(key)", "val base = tracked"),
        ("LocalNavAnimatedContentScope.current", "LocalDesktopTransition.current ?: return base"),
    ],
    DS + "Glass.kt": [
        ("import coil3.compose.AsyncImage", "import com.yfuse.core.designsystem.DesktopWallpaper as AsyncImage"),
    ],
    DS + "Dialogs.kt": [
        (", decorFitsSystemWindows = false", ""),
        ("!properties.decorFitsSystemWindows && !properties.usePlatformDefaultWidth", "!properties.usePlatformDefaultWidth"),
    ],
    "feature/profile/PersonalHomeScreen.kt": [
        ("import com.yfuse.core.personal.PersonalLibraryRepository",
         "import com.yfuse.windows.DesktopPersonalLibrary as PersonalLibraryRepository"),
        ('label = "累计时长"', 'label = "进度估算"'),
    ],
    STATS: [
        ("import com.yfuse.core.data.ServerRegistry", "import com.yfuse.core.model.SavedServer"),
        ("import com.yfuse.core.personal.LocalViewingStore", ""),
        ("import org.koin.core.context.GlobalContext", ""),
        ("import androidx.compose.runtime.collectAsState", ""),
        ("store: LocalViewingStore,",
         "sessions: List<LocalViewingSession>,\n    servers: List<SavedServer>,\n    profileName: String,"),
    ],
}


def bind_statistics(source):
    # Feed the original calendar, range controls and history from the desktop snapshot.
    # The share sheet also needs Android's bookmarks, identity and sharing services.
    def between(text, start, end):
        if text.count(start) != 1 or end not in text:
            raise ValueError(f"Review statistics binding: {start}")
        i = text.index(start)
        return text[:i] + text[text.index(end, i):]
    source = between(source, "    val sessions by store.sessions", "    val zone =")
    source = between(source, "    val registry = remember", "    val palette = LocalPalette.current")
    source = between(source, "            MonthlyTicket(", "            val busiest =")
    return source[:source.index("@Composable\nprivate fun MonthlyTicket(")].rstrip() + "\n"


def sources(desktop_package="com.yfuse.windows"):
    bound = set()
    for name in (HERE / "shared-ui.txt").read_text(encoding="utf-8").splitlines():
        if not name or name.startswith("#"):
            continue
        if not name.startswith("@"):
            if not (COMMON / name).is_file():
                raise ValueError("Missing shared source " + name)
            continue
        name = name[1:]
        bound.add(name)
        text = (COMMON / name).read_text(encoding="utf-8")
        for old, new in BINDINGS[name]:
            replacement = new.replace("com.yfuse.windows", desktop_package)
            if text.count(old) != 1:
                raise ValueError(f"Review desktop binding in {name}: {old}")
            text = text.replace(old, replacement)
        yield name, bind_statistics(text) if name == STATS else text
    if bound != set(BINDINGS):
        raise ValueError("shared-ui.txt and desktop bindings disagree")
    yield "app/NavigationTabs.kt", (
        "package com.yfuse.app\nimport androidx.compose.ui.graphics.Color\n"
        "import com.yfuse.core.designsystem.AppIcons\nimport com.yfuse.app.NavigationTab as Tab\n" +
        extract("app/RootComponent.kt", "enum class Tab {", "\n").replace("class Tab", "class NavigationTab") +
        extract("app/App.kt", "internal data class NavigationGlassVisuals(", "@Composable"))
    effects = (COMMON / "app/DockInteractiveEffects.kt").read_text(encoding="utf-8")
    effects = effects[:effects.index("internal sealed interface DockQuickAction")]
    yield "app/DesktopDockEffects.kt", "\n".join(line for line in effects.splitlines() if not
        line.startswith(("import com.yfuse.core.designsystem.PlatformBackHandler",
                         "import com.yfuse.core.data.", "import com.yfuse.feature.servers."))) + "\n"
    yield "core/data/FollowedSeries.kt", (
        "package com.yfuse.core.data\nimport kotlinx.serialization.Serializable\n\n" +
        extract("core/data/CalendarFollowStore.kt", "@Serializable\nenum class CalendarReminderMode",
                "internal data class CalendarAutoFollowReconcileResult"))
    yield DS + "PosterCaption.kt", (
        "package com.yfuse.core.designsystem\nimport androidx.compose.runtime.*\n"
        "import androidx.compose.foundation.layout.*\nimport androidx.compose.ui.Modifier\n"
        "import androidx.compose.ui.unit.dp\n\n" +
        extract(DS + "Poster.kt", "internal val LocalPosterCaptionsVisible", "/**\n * A poster with"))
    yield "feature/personal/PersonalCenterTab.kt", (
        "package com.yfuse.feature.personal\n" +
        extract("feature/personal/PersonalCenterScreen.kt", "enum class PersonalCenterTab(", "/**"))
    yield "feature/profile/SettingsBackButton.kt", (
        "package com.yfuse.feature.profile\nimport androidx.compose.runtime.staticCompositionLocalOf\n" +
        extract("feature/profile/ProfileSettingsScreens.kt", "val LocalSettingsShowBackButton =", "\n"))
    # Desktop clients use YCore directly. Keep the same parser, rejection reasons and link input.
    stream = "feature/player/ExternalPlayback.kt"
    yield "feature/player/ExternalStreamUrl.kt", (
        "package com.yfuse.feature.player\n" +
        extract(stream, "internal const val MAX_EXTERNAL_STREAM_URL_CHARS", "\n") +
        extract(stream, "internal sealed interface ExternalStreamUrl", "/**\n * Whether an http(s)"))
    dialog = "feature/profile/OpenStreamLinkDialog.kt"
    field = extract(dialog, "        YfFormField(", "        OverlayButtonRow(")
    yield "feature/profile/StreamLinkField.kt", (
        extract(dialog, "package com.yfuse.feature.profile", "import com.yfuse.core.personal.PersonalEntry") +
        """import com.yfuse.feature.player.*
import com.yfuse.core.designsystem.ThemeText as Text

@Composable
internal fun StreamLinkField(
    onDismiss: () -> Unit,
    canPlay: Boolean,
    onPlay: (ExternalStreamUrl.Accepted) -> Boolean,
) {
    val palette = LocalPalette.current
    var launchError by remember { mutableStateOf<String?>(null) }
""" + extract(dialog, "    var draft by remember", "    // A form:").replace("remember(previous?.identity)", "remember") +
        field.replace("enabled = !opening,", "") +
        """
    OverlayButtonRow(
        dismissLabel = "取消", confirmLabel = "播放",
        onDismiss = onDismiss, confirmEnabled = canPlay && verdict is ExternalStreamUrl.Accepted,
        onConfirm = {
            if (verdict is ExternalStreamUrl.Accepted) {
                if (onPlay(verdict)) onDismiss() else launchError = "请检查播放内核或先结束当前播放。"
            }
        },
    )
}
""")
    yield "feature/profile/SettingSegmentRow.kt", ("""package com.yfuse.feature.profile
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.*
import com.yfuse.core.designsystem.ThemeText as Text
""" + extract("feature/profile/ProfileScreen.kt", "@Composable\ninternal fun SettingSegmentRow(",
              "@Composable\nprivate fun OptionSheet("))
    yield "feature/profile/SettingsPage.kt", ("""package com.yfuse.feature.profile
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.yfuse.app.systemNavigationContentInset
import com.yfuse.core.designsystem.*
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text
""" + extract("feature/profile/ProfileScreen.kt", "@Composable\ninternal fun SettingsPage(",
              "@Composable\nprivate fun SettingsSearchResults("))
    viewing = "core/personal/LocalViewingStore.kt"
    original = (COMMON / viewing).read_text(encoding="utf-8")
    yield "core/personal/LocalViewingSession.kt", (
        "package com.yfuse.core.personal\nimport kotlinx.serialization.Serializable\nimport java.time.*\n" +
        extract(viewing, "@Serializable\ndata class LocalViewingSession(", "class LocalViewingStore(") +
        original[original.index("data class ViewingSummary("):])
    color = (COMMON / DS / "DominantColor.kt").read_text(encoding="utf-8")
    yield DS + "AnimatedColorState.kt", (color[:color.index("/**")] +
        color[color.index("@Stable\nclass AnimatedColorState"):])
    tmdb = (COMMON / "core/network/Tmdb.kt").read_text(encoding="utf-8")
    yield "core/network/TmdbImages.kt", ("package com.yfuse.core.network\n" +
        tmdb[tmdb.index("object TmdbImages {"):])
    yield "backend/BackendAccess.kt", (
        HERE.parent / "yfuseBackendClient/src/commonMain/kotlin/com/yfuse/backend/BackendAccess.kt"
    ).read_text(encoding="utf-8")


if __name__ == "__main__":
    dest = Path(sys.argv[1]) / "com/yfuse"
    pkg = sys.argv[2] if len(sys.argv) > 2 else "com.yfuse.windows"
    for path, source in sources(pkg):
        target = dest / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(source, encoding="utf-8")
