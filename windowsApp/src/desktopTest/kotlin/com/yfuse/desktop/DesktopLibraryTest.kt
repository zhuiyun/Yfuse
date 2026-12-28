package com.yfuse.desktop

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.yfuse.core.designsystem.ThemeMode
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.*
import kotlinx.coroutines.swing.Swing
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
internal abstract class DesktopLibraryTest {
    protected abstract val pageSize: Int

    @androidx.compose.runtime.Composable
    protected abstract fun render(app: DesktopController)


    private val server = DesktopServerConfig("primary", "家庭影院", "https://media.invalid", "test",
        "viewer", "session", movies = 56, series = 3, deviceId = "test-device")
    private val directory = """{"Items":[{"Id":"films","Name":"华语电影"},{"Id":"series","Name":"电视剧"},
        {"Id":"films","Name":"重复"},{"Id":"docs","Name":"纪录片"},{"Id":"../bad","Name":"无效"}]}"""
    private val paths = CopyOnWriteArrayList<String>()
    private fun client() = DesktopEmbyClient(HttpClient(MockEngine { request ->
        val path = request.url.encodedPath
        assertEquals("media.invalid", request.url.host)
        if ("/Images/" in path) return@MockEngine respond("", HttpStatusCode.NotFound)
        paths.add(request.url.toString())
        assertEquals("session", request.headers["X-Emby-Token"])
        val query = request.url.parameters
        when (path) {
            "/Users/viewer/Views" -> respond(directory)
            "/Genres" -> {
                assertEquals("films", query["ParentId"])
                respond("""{"Items":[{"Name":"科幻"},{"Name":"剧情"},{"Name":"科幻"}]}""")
            }
            "/Playlists/family/Items" -> respond("""{"Items":[{"Id":"video","Name":"片单影片"}],"TotalRecordCount":1}""")
            "/Users/viewer/Items" -> {
                val parent = query["ParentId"]
                if (parent == "docs") return@MockEngine respond("{}", HttpStatusCode.ServiceUnavailable)
                if (parent == "films" && query["Limit"] == "12") delay(40)
                if (query["IncludeItemTypes"] == "Playlist") {
                    return@MockEngine respond("""{"Items":[{"Id":"family","Name":"周末片单","Type":"Playlist"}]}""")
                }
                val offset = query["StartIndex"]?.toInt() ?: 0
                val name = when {
                    parent == "series" -> "新剧"
                    query["Genres"] == "科幻" -> "星际信号"
                    else -> "夜班列车"
                }
                val id = "item-${parent ?: "all"}-$offset"
                val total = if (query["Limit"] == "12") 56 else 2
                respond("""{"Items":[{"Id":"$id","Name":"$name$offset","CommunityRating":8.5,"ProductionYear":2026}],
                    "TotalRecordCount":$total}""")
            }
            else -> error("Unexpected endpoint $path")
        }
    }))

    @Test
    fun shelfQueriesKeepFiltersAndSortForEveryPage(): Unit = runBlocking {
        client().use { api ->
            val shelf = Shelf("华语电影", ShelfKind.Library, "films")
            assertEquals(listOf("科幻", "剧情"), api.genres(server, "films"))
            val page = api.shelfPage(server, shelf, pageSize, "科幻", LibraryOrder.Name)
            assertEquals(8.5, page.items.single().rating)
            assertEquals("星际信号$pageSize", page.items.single().title)
            val url = paths.last()
            for (part in listOf("StartIndex=$pageSize", "ParentId=films", "SortBy=SortName", "SortOrder=Ascending", "Genres=")) {
                assertTrue(part in url, url)
            }
            val list = api.shelfPage(server, Shelf("播放列表", ShelfKind.Playlists), 0, null, LibraryOrder.Name).items.single()
            assertEquals("family", list.id)
            val item = api.shelfPage(server, Shelf(list.title, ShelfKind.Playlist, list.id), 0, null, LibraryOrder.Name)
            assertEquals("片单影片", item.items.single().title)
            assertTrue("UserId=viewer" in paths.last())
        }
    }

    @Test
    fun searchSuggestionsAreSessionOnlyBoundedAndEditable() {
        val recent = DesktopSearchHistory()
        repeat(14) { recent.record("   Test-$it  ") }
        recent.record("TEST-12")
        recent.record("  ")
        assertEquals("TEST-12", recent.terms.first())
        assertEquals(12, recent.terms.size)
        assertFalse("Test-12" in recent.terms)
        recent.forget("TEST-12")
        assertEquals(11, recent.terms.size)
        recent.clear()
        assertTrue(recent.terms.isEmpty())
    }

    @Test
    fun staleResultsCannotCrossServers(): Unit = runBlocking {
        val scope = CoroutineScope(Dispatchers.Swing + SupervisorJob())
        client().use { api ->
            try {
                withContext(Dispatchers.Swing) {
                    val library = DesktopLibrary(scope, api)
                    library.refresh(server)
                    withTimeout(3000) { while (library.sections.isEmpty()) delay(5) }
                    library.open(Shelf("华语电影", ShelfKind.Library, "films"))
                    val entry = DesktopMediaItem("first", server.id, "第一集")
                    library.updateResume(server, listOf(entry))
                    assertEquals(setOf(entry.key), library.resumeKeys)
                    library.updateResume(server.copy(accessToken = "stale"), emptyList())
                    assertEquals(setOf(entry.key), library.resumeKeys)
                    library.clear()
                    assertTrue(library.resumeKeys.isEmpty())
                    delay(90)
                    assertTrue(library.sections.isEmpty())
                    assertNull(library.playlistCover)
                    assertNull(library.destination)
                    assertFalse(library.loading)
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun categoriesRespondToClicksAtBothDesktopSizes(): Unit = runBlocking(Dispatchers.Swing) {
        for ((width, height, scale) in listOf(Triple(900, 630, 1.4f), Triple(1280, 800, 1f))) {
            val scope = CoroutineScope(Dispatchers.Swing + SupervisorJob())
            val app = DesktopController(scope, smoke = true, emby = client())
            app.ready = true
            app.status = ""
            app.themeMode = if (width == 900) ThemeMode.Light else ThemeMode.Dark
            val missing = server.copy(id = "missing", name = "另一台服务器", accessToken = "")
            val sample = DesktopMediaItem("feature", server.id, "夜班列车", year = 2026, overview = "沿海岸线行驶的最后一班列车。")
            app.change { it.copy(servers = listOf(server, missing), activeServerId = server.id,
                favorites = listOf(sample), watchlist = listOf(sample)) }
            app.items = listOf(sample)
            app.countMedia(server)
            app.library.refresh(server)
            val scene = ImageComposeScene(width, height, density = Density(1f, scale)) {
                render(app)
            }
            try {
                var time = 0L
                suspend fun frame(count: Int = 5) {
                    repeat(count) {
                        delay(7)
                        Snapshot.sendApplyNotifications()
                        time += 120_000_000L
                        scene.render(time).close()
                    }
                }
                fun capture(name: String) {
                    val folder = System.getenv("YFUSE_PAGE_CAPTURE")?.let(::File) ?: return
                    folder.mkdirs()
                    scene.render(time).use { File(folder, "$width-$name.png").writeBytes(checkNotNull(it.encodeToData()).bytes) }
                }
                fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::all)
                fun find(label: String): SemanticsNode? = scene.semanticsOwners.flatMap { all(it.unmergedRootSemanticsNode) }
                    .firstOrNull { node ->
                        node.boundsInRoot.height > 0 && node.boundsInRoot.width > 0 && (
                            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true ||
                            node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
                        )
                    }
                suspend fun click(label: String) {
                    val node = assertNotNull(find(label), "$label missing in ${app.tab} at $width")
                    val pos = node.boundsInRoot.center
                    scene.sendPointerEvent(PointerEventType.Press, pos)
                    scene.sendPointerEvent(PointerEventType.Release, pos)
                    frame(8)
                }
                withTimeout(5000) {
                    while (app.library.sections.firstOrNull()?.total == null || app.accessFor(server) == ServerAccess.Checking) delay(5)
                }
                assertEquals(ServerAccess.Available, app.accessFor(server))
                assertEquals(ServerAccess.Missing, app.accessFor(missing))
                assertEquals(listOf("films", "series", "docs"), app.library.sections.map { it.id })
                assertTrue(app.library.sections.last().failed)
                frame()
                capture("library-categories")
                assertNotNull(find("家庭影院"))
                assertNotNull(find("播放影片"))
                assertNotNull(find(if (width == 900) "点击重试" else "加载失败，点击重试"))
                assertEquals("family", app.library.playlistCover?.id)
                val attempts = paths.count { "ParentId=docs" in it }
                click("纪录片")
                assertNull(app.library.destination)
                withTimeout(5000) { while (paths.count { "ParentId=docs" in it } <= attempts || !app.library.sections.last().failed) delay(10) }
                assertEquals(attempts + 1, paths.count { "ParentId=docs" in it })
                val feed = app.items
                val directory = app.library.sections
                app.navigate(DesktopTab.Search)
                frame()
                click("沙丘")
                assertEquals(DesktopTab.Search, app.tab)
                assertNotNull(find("搜索结果"))
                assertNotNull(find("夜班列车0"))
                assertTrue(paths.any { "SearchTerm=" in it && "StartIndex=0" in it })
                capture("search-results")
                click("剧集")
                assertTrue(paths.any { "SearchTerm=" in it && "IncludeItemTypes=Series" in it })
                assertEquals(listOf("沙丘"), app.recentSearches.terms)
                click("返回")
                assertEquals(DesktopTab.Library, app.tab)
                assertEquals(feed, app.items)
                assertEquals(directory, app.library.sections)
                assertNotNull(find("华语电影"))
                capture("after-search")
                if (width == 900) click("下一组分类")
                assertNotNull(find("播放列表"))
                click("播放列表")
                assertEquals(ShelfKind.Playlists, app.library.destination?.kind)
                click("周末片单")
                assertEquals(ShelfKind.Playlist, app.library.destination?.kind)
                assertNotNull(find("片单影片"))
                capture("library-playlist")
                click("返回")
                assertEquals(ShelfKind.Playlists, app.library.destination?.kind)
                click("返回")
                assertNull(app.library.destination)
                if (find("上一组分类") != null) click("上一组分类")
                assertNotNull(find("我的收藏"))
                assertNotNull(find("稍后观看"))
                assertNotNull(find("56 部"))
                click("华语电影")
                assertEquals("films", app.library.destination?.id)
                capture("library-grid")
                click("科幻")
                assertNotNull(find("星际信号0"))
                click("名称")
                assertTrue(paths.any { "Genres=" in it && "SortBy=SortName" in it && "ParentId=films" in it })
                capture("library-filter")
                click("返回")
                assertNull(app.library.destination)
                click("我的收藏")
                assertNotNull(find("夜班列车"))
                click("返回")
                app.showFeature = false
                val first = DesktopHistoryEntry("record", server.id, "沿海旅行", "Movie", progressPercent = 16.0)
                val resume = DesktopHistoryEntry(sample.id, server.id, sample.title, "Movie", progressPercent = 53.0)
                val other = List(15) { first.copy(mediaId = "unrelated$it", serverId = missing.id, updatedAtEpochMs = it + 20L) }
                app.change { it.copy(history = other + listOf(first, resume)) }
                app.library.updateResume(server, listOf(sample))
                frame()
                assertNotNull(find("观看记录"))
                assertNotNull(find("服务器续播"))
                assertNotNull(find("沿海旅行"))
                assertNotNull(find("夜班列车"))
                capture("library-resume")
                app.showFeature = true
                frame(10)
                capture("library-hero")
                assertTrue(app.library.heroActionsVisible)
                click("家庭影院")
                assertEquals(DesktopTab.Servers, app.tab)
                capture("servers-sessions")
                assertNotNull(find("缺少登录授权"))
                assertNotNull(find("已连接"))
                click("筛选与排序")
                click("需要登录")
                click("完成")
                assertNull(find("家庭影院"))
                assertNotNull(find("另一台服务器"))
            } finally {
                scene.close()
                assertTrue(app.shutdown())
                scope.cancel()
            }
        }
    }
}
