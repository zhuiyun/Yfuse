"""Collect read-only UI evidence in a disposable Android guest."""

import base64
from hashlib import sha256
from io import BytesIO
import json
import os
from pathlib import Path
import re
import shlex
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

sys.path.extend(("qa-power-ui", "qa-functional", "qa-arm-matrix"))
import features as ui
from ext_run import screen
from library import LibraryServer, item
from library_ui import field, submit_search
from media import MediaServer
from navigation import bounds, vertical_pane
from route_content import CONTENT
from secondary_routes import ROUTES as SECONDARY

ui.pkg = "com.yfuse"
APP = ui.pkg
lane = os.environ["QA_LANE"]
out = Path("evidence")
out.mkdir(exist_ok=True)
rows = []
dock_labels = {"媒体库", "自定义首页", "观看", "服务器", "我的", "搜索"}
window = {"size": [720, 1280], "density": 280, "font_scale": 1.0, "theme": "default-dark"}


def wait_for(probe, timeout=9):
    deadline = time.monotonic() + timeout
    while True:
        result = probe(ui.snapshot())
        if result is not None:
            return result
        if time.monotonic() >= deadline:
            raise LookupError("Expected UI state was unavailable")
        time.sleep(0.25)


def app_nodes(tree):
    return [n for n in ui.nodes(tree) if n.get("package") == APP and n.get("visible") != "false"]


def words(tree):
    return sorted({label for n in app_nodes(tree) for label in ui.labels(n) if len(label) < 200})


def present(tree, markers):
    if not isinstance(markers, (tuple, list)):
        markers = (markers,)
    labels = words(tree)
    return any(marker in label for marker in markers for label in labels)


def scroll(tree, reverse=False):
    panes = [node for node in app_nodes(tree) if vertical_pane(node) and
             node.get("scroll-down" if not reverse else "scroll-up") != "false"]
    if not panes:
        return False
    left, top, right, bottom = bounds(max(
        panes, key=lambda n: (bounds(n)[2] - bounds(n)[0]) * (bounds(n)[3] - bounds(n)[1])))
    width, height = screen().size
    dock_edges = [bounds(n)[1] for n in app_nodes(tree)
                  if n.get("content-desc") in dock_labels and bounds(n)[1] > height * 0.72]
    bottom = min(bottom, int(height * 0.96), *dock_edges)
    top = max(top, int(height * 0.045))
    if bottom - top < 70:
        return False
    x = (left + right) // 2
    start, end = int(top + 0.80 * (bottom - top)), int(top + 0.22 * (bottom - top))
    if reverse:
        start, end = end, start
    ui.shell("input", "swipe", x, start, x, end, 365)
    time.sleep(0.38)
    return True


def actuator(tree, keys):
    if isinstance(keys, str):
        keys = (keys,)
    parents = {child: parent for parent in tree.iter() for child in parent}
    for key in keys:
        partial = key.startswith("~")
        for node in app_nodes(tree):
            labels = ui.labels(node)
            if not (any(key[1:] in label for label in labels) if partial else key in labels):
                continue
            target = node
            while target is not None and target.get("clickable") != "true":
                target = parents.get(target)
            if target is None or target.get("enabled") == "false":
                continue
            left, top, right, bottom = bounds(target)
            if right - left >= 12 and bottom - top >= 12:
                return target
    return None


def click(keys, steps=6):
    for reverse in (False, True):
        for _ in range(steps + 1):
            tree = ui.snapshot()
            node = actuator(tree, keys)
            if node is not None:
                ui.tap(node)
                time.sleep(0.37)
                return
            if not steps or not scroll(tree, reverse=reverse):
                break
    raise LookupError("Control unavailable " + str(keys))


def open_root(tab):
    ui.hide_keyboard()
    if tab == "搜索":
        open_root("媒体库")
        target = ui.dock(ui.snapshot(), "搜索")
        if target is None:
            raise LookupError("Search navigation unavailable")
        ui.tap(target)
        time.sleep(0.6)
        ui.hide_keyboard()
        return
    for attempt in range(6):
        tree = ui.snapshot()
        if ui.at_root(tree, tab):
            for _ in range(5):
                if not scroll(ui.snapshot(), reverse=True):
                    return
            return
        target = ui.dock(tree, tab)
        if target is not None:
            ui.tap(target)
            time.sleep(0.55)
            if ui.at_root(ui.snapshot(), tab):
                return
        close = actuator(tree, ("关闭", "取消", "返回"))
        if close is not None:
            ui.tap(close)
        else:
            ui.pressback()
        time.sleep(0.25)
        if attempt == 3:
            ui.launch()
    ui.root(tab)


def traverse(tab, *path):
    open_root(tab)
    for label in path:
        click(label)


def viewport(key, tree=None):
    if tree is None:
        tree = ui.snapshot()
    image = screen()
    image.save(out / (key + ".png"))
    (out / (key + ".xml")).write_bytes(ET.tostring(tree, encoding="utf-8"))
    return {"key": key, "size": list(image.size), "labels": words(tree)[:60]}


def record(key, action, markers=(), scrolls=0, marker_all=False):
    row = {"page": key, "screenshots": []}
    try:
        action()
        time.sleep(0.36)

        def match(tree):
            if not app_nodes(tree):
                return None
            if not markers:
                return tree
            visible = all(present(tree, mark) for mark in markers) if marker_all else present(tree, markers)
            return tree if visible else None

        tree = wait_for(match, 12)
        shot = viewport(key, tree)
        row["screenshots"].append(shot)
        row["status"] = "captured"
        last = shot["labels"]
        row["scroll_end"] = not any(vertical_pane(n) and n.get("scroll-down") != "false"
                                    for n in app_nodes(tree))
        for index in range(1, scrolls + 1):
            if not scroll(tree):
                row["scroll_end"] = True
                break
            tree = ui.snapshot()
            if not app_nodes(tree):
                break
            current = words(tree)[:60]
            if current == last and index > 1:
                row["scroll_end"] = True
                break
            shot = viewport(key + "-scroll-" + str(index), tree)
            row["screenshots"].append(shot)
            last = current
    except Exception as error:
        row.update(status="blocked", reason=f"{type(error).__name__} {error}"[:200])
        try:
            row["screenshots"].append(viewport(key + "-blocked"))
        except Exception:
            pass
    rows.append(row)
    write_manifest()
    print(f"CLOUD_UI {lane} {key} {row['status']} {row.get('reason', '')}", flush=True)


def route(key, tab, path=(), markers=None, scrolls=1):
    markers = markers or CONTENT.get(key, ())
    record(key, lambda: traverse(tab, *path), markers, scrolls)


def write_manifest():
    (out / "manifest.json").write_text(json.dumps({
        "lane": lane, "window": window, "routes": rows,
        "source": os.environ["SOURCE_COMMIT"],
    }, ensure_ascii=False, indent=2), encoding="utf-8")


def startup():
    ui.shell("input", "keyevent", 224)
    ui.shell("wm", "dismiss-keyguard")
    ui.adb("shell", "am", "start", "-W", "-n", APP + "/com.yfuse.MainActivity", t=90)
    wait_for(lambda tree: tree if any(
        node.get("content-desc") in dock_labels for node in app_nodes(tree)) else None, 75)


def entry():
    route("servers", "服务器", markers=("我的服务器", "添加服务器", "添加文件来源"), scrolls=2)
    route("library-empty", "媒体库", markers=("还没有可用的服务器", "添加服务器", "暂无服务器"))
    route("custom-home", "自定义首页", markers=("编辑首页", "管理组件"), scrolls=2)
    route("widget-workspace", "自定义首页", (("编辑首页", "编辑"),), ("组件管理", "首页", "组件库"), 2)
    route("watching", "观看", markers=("播放记录", "继续观看", "追剧日历"), scrolls=2)
    route("calendar", "观看", ("追剧日历",), scrolls=2)
    route("calendar-followed", "观看", ("追剧日历", "追剧"))
    route("calendar-resources", "观看", ("追剧日历", "资源"))
    route("calendar-settings", "观看", ("追剧日历", "设置"))
    route("discover", "观看", ("发现",), ("影视推荐", "返回媒体库", "重新加载"), 2)
    route("search-empty", "搜索", markers=("搜索电影、剧集、演员", "试试搜索", "搜索记录"))
    route("add-server", "服务器", (("添加服务器", "添加"),), scrolls=2)
    route("add-server-jellyfin", "服务器", (("添加服务器", "添加"), "Jellyfin"),
          ("服务类型", "连接到服务器"), 1)
    route("add-server-plex", "服务器", (("添加服务器", "添加"), "Plex"),
          ("Plex 云账号", "连接 Plex"), 1)
    route("file-source", "服务器", ("添加文件来源",), scrolls=2)


def edit_visible_field(label, value, secret=False):
    tree = ui.snapshot()
    anchor = ui.find(tree, [label])
    editors = [node for node in app_nodes(tree) if node.get("class", "").endswith("EditText")]
    if anchor is None or not editors:
        raise LookupError("Missing form field " + label)
    x, y = ui.coords(anchor)
    target = min(editors, key=lambda node: abs(ui.coords(node)[1] - y) +
                 (0 if bounds(node)[0] <= x <= bounds(node)[2] else 1000))
    ex, ey = ui.coords(target)
    command = ["am", "instrument", "-w", "-e", "mode", "setText", "-e", "x", str(ex),
               "-e", "y", str(ey), "-e", "value", value, "qa.yfuse.gesture/.Driver"]
    result = ui.adb("shell", shlex.join(command))
    if "outcome=text-set" not in result:
        raise RuntimeError("Fixture field could not be filled " + label)
    time.sleep(0.45)
    ui.hide_keyboard()
    if not secret:
        wait_for(lambda tree: tree if present(tree, value) else None, 8)


def setup_library():
    library = LibraryServer(out / "fixture-requests.jsonl")
    for idx, title in enumerate(("长夜归航", "潮汐之间", "落日余声", "北方的风",
                                 "孤岛来电", "山城纪事", "不眠的海", "无人山谷"), 4):
        movie = item(f"movie-{idx}", title, ProductionYear=2025 + idx % 2)
        library.movies.append(movie)
        library.items[movie["Id"]] = movie
    library.movies[0]["People"] = [{"Id": "person-qa", "Name": "测试演员甲", "Type": "Actor",
                                   "Role": "测试角色", "PrimaryImageTag": "fixture"}]
    library.items["person-qa"] = item("person-qa", "测试演员甲", "Person",
                                     Overview="用于核对演员简介与作品列表的合成内容。")
    ui.adb("reverse", "tcp:8096", "tcp:18196")
    traverse("服务器", ("添加服务器", "添加"))
    viewport("fixture-server-form")
    click("HTTP", 2)
    time.sleep(0.45)
    edit_visible_field("服务器地址", "127.0.0.1")
    edit_visible_field("用户名", "seekqa")
    viewport("fixture-server-filled")
    click(("连接到服务器", "登录并保存", "连接服务器"))
    wait_for(lambda tree: tree if present(tree, "Cloud QA Library") else None, 35)
    return library


def library_pages():
    library = None
    try:
        library = setup_library()
        route("saved-server", "服务器", markers=("Cloud QA Library",), scrolls=1)
        route("populated-library", "媒体库", markers=("Cloud QA Library", "测试电影", "测试剧集"), scrolls=4)
        route("library-server-switch", "媒体库", (("Cloud QA Library", "切换服务器"),),
              ("切换服务器", "当前服务器"), 1)
        route("movie-library", "媒体库", ("测试电影",), ("山海之间", "长夜归航", "最近添加"), 2)
        route("movie-detail", "媒体库", ("测试电影", "山海之间"), ("山海之间",), 3)
        route("long-title-detail", "媒体库", ("测试电影", "~很长电影标题"), ("很长电影标题", "夜空下的旅程"), 3)
        route("series-library", "媒体库", ("测试剧集",), ("城市的一天",), 2)
        route("series-detail", "媒体库", ("测试剧集", "城市的一天"), ("城市的一天", "第一季"), 4)

        def search(value):
            open_root("搜索")
            edit_visible_field("搜索电影、剧集、演员", value)
            try:
                submit_search(value)
            except (AssertionError, LookupError):
                ui.shell("input", "keyevent", 66)
                ui.hide_keyboard()
            time.sleep(1.4)

        record("search-results", lambda: search("山海"), ("山海之间",), 2)
        record("search-filters", lambda: (search("山海"), click(("筛选", "~筛选"))),
               ("重置筛选", "筛选"), 2)
        record("search-no-results", lambda: search("qzxxzq"),
               ("无结果", "没有找到", "没有结果", "试试其他", "0 条", "找不到"), 1)
        route("person", "媒体库", ("测试电影", "山海之间", "测试演员甲"), ("测试演员甲",), 2)
        library.failure = True
        route("library-unavailable", "媒体库", markers=("连接失败", "暂不可用", "重试", "载入失败"), scrolls=1)
    finally:
        if library:
            library.close()


def settings():
    route("profile", "我的", markers=("搜索设置", "服务器与账号"), scrolls=6)
    route("account", "我的", ("账号与同步",), scrolls=2)
    route("account-register", "我的", ("账号与同步", ("没有账号？创建一个", "~创建一个")),
          ("创建 Yfuse 账号", "邀请码"), 2)
    route("account-encryption-info", "我的", ("账号与同步", "加密说明"))
    route("personal", "我的", ("我的片单",), scrolls=2)
    route("statistics", "我的", ("观影统计",), scrolls=2)
    route("statistics-history", "我的", ("观影统计", "观看历史"))
    route("family", "我的", ("家庭资料",), scrolls=2)
    route("family-add", "我的", ("家庭资料", "新建家庭资料"))
    route("family-pin", "我的", ("家庭资料", "设置家长 PIN"))
    route("watch-together", "我的", ("一起看",), ("一起看", "登录 Yfuse 账号"), 2)
    route("device-handoff", "我的", (("设备接力", "跨设备接力"),), scrolls=2)
    route("sync", "我的", ("同步状态与恢复",), scrolls=3)
    route("trakt", "我的", (("Trakt", "Trakt 同步"),), scrolls=2)


def appearance():
    route("appearance", "我的", ("外观与交互",), scrolls=5)
    for key, label in (("appearance-layout", "首页与导航"), ("appearance-motion", "动画与动效"),
                       ("appearance-accessibility", "辅助功能"), ("glass", ("玻璃材质", "玻璃质感")),
                       ("splash", "Logo 与开屏动画")):
        route(key, "我的", ("外观与交互", label), scrolls=3)
    for key, tab, path in SECONDARY:
        if key in {"startup-choice", "motion-theme-choice", "particle-choice",
                   "dialog-animation-choice", "loading-animation-choice", "player-transition-choice"}:
            route(key, tab, path, scrolls=2)


def playback():
    route("playback", "我的", ("播放设置",), scrolls=5)
    route("advanced", "我的", ("播放设置", "高级播放设置"),
          ("内核与解码", "硬件解码", "YCore", "缓存策略"), 5)
    route("speed-choice", "我的", ("播放设置", "默认倍速"), scrolls=2)
    route("danmaku", "我的", (("弹幕设置", "弹幕"),), scrolls=4)
    for key, tab, path in SECONDARY:
        if key in {"portrait-choice", "skip-settings", "playback-mode-choice", "version-choice",
                   "cache-size-choice", "preheat-choice", "decoder-choice", "buffer-duration-choice",
                   "danmaku-source-list", "danmaku-source-add", "danmaku-word-filter"}:
            route(key, tab, path, scrolls=2)


def tools():
    route("diagnostics", "我的", (("数据与诊断", "数据管理"),), scrolls=5)
    route("downloads", "我的", (("下载与离线库", "下载中心"),), scrolls=3)
    route("downloads-settings", "我的", (("下载与离线库", "下载中心"), "下载设置"),
          ("并发", "存储位置", "仅 Wi-Fi", "下载设置"), 3)
    route("stremio", "我的", ("Stremio 插件",), scrolls=2)
    route("stremio-add", "我的", ("Stremio 插件", "安装插件"), scrolls=2)
    route("iptv", "服务器", (("IPTV · 电视直播", "IPTV・电视直播", "~IPTV"),), scrolls=2)
    route("wifi-import", "服务器", ("Wi-Fi 导入视频",), scrolls=2)
    route("server-open-link", "服务器", (("打开串流链接", "打开视频链接", "打开链接", "~串流"),),
          ("视频地址", "链接", "串流地址"), 2)
    route("file-source-webdav", "服务器", ("添加文件来源", "WebDAV"), ("WebDAV", "地址"), 3)
    for key, tab, path in SECONDARY:
        if key.startswith("file-"):
            route(key, tab, path, scrolls=3)


def player():
    mp4 = Path(os.environ["RUNNER_TEMP"]) / "ui-audit-fixture.mp4"
    from imageio_ffmpeg import get_ffmpeg_exe
    subprocess.run([get_ffmpeg_exe(), "-loglevel", "error", "-y", "-f", "lavfi", "-i",
                    "testsrc2=size=640x360:rate=24", "-f", "lavfi", "-i",
                    "sine=sample_rate=48000", "-t", "110", "-c:v", "libx264",
                    "-threads", "2", "-preset", "ultrafast", "-crf", "32",
                    "-c:a", "aac", "-movflags", "+faststart", str(mp4)], check=True)
    server = MediaServer(mp4, out / "playback-requests.jsonl")
    ui.adb("reverse", "tcp:18389", "tcp:18389")
    player_launch = ("shell", "am", "start", "-W", "-a", "android.intent.action.VIEW",
                     "-n", APP + "/com.yfuse.feature.player.ExternalPlaybackActivity",
                     "-t", "video/mp4", "-d", "http://127.0.0.1:18389/fixture.mp4",
                     "--es", "android.intent.extra.TITLE", "山海之间")

    def pause():
        ui.adb("shell", "am", "force-stop", APP)
        ui.adb(*player_launch, t=50)
        try:
            prompt = wait_for(lambda tree: tree if present(
                tree, "打开本机或局域网中的视频") else None, 8)
            if lane == "player" and not (out / "player-local-confirmation.png").is_file():
                viewport("player-local-confirmation", prompt)
            click("打开", 0)
        except LookupError:
            pass
        time.sleep(4)
        for _ in range(3):
            result = ui.adb("shell", "am", "instrument", "-w", "-e", "mode",
                            "playerPause", "qa.yfuse.gesture/.Driver")
            if "command=paused" in result:
                return
            image = screen()
            ui.shell("input", "tap", image.width // 2, int(image.height * 0.37))
            time.sleep(0.4)
        tree = ui.snapshot()
        if present(tree, ("播放进度", "播放速度")) and actuator(tree, "暂停") is not None:
            click("暂停", 0)
            return
        raise LookupError("Visible player pause was unavailable")

    try:
        if lane == "player":
            record("player-local-confirmation", lambda: (
                   ui.adb("shell", "am", "force-stop", APP), ui.adb(*player_launch, t=50)),
                   "打开本机或局域网中的视频")
            record("player", pause, ("播放进度", "播放速度", "字幕"))
        for key, path, markers in (
            ("player-subtitle", ["字幕"], ("导入", "无字幕", "字幕轨道", "字幕设置")),
            ("player-audio", ["音轨"], ("音频同步", "音轨", "音频轨道")),
            ("player-speed", ["播放速度"], ("1.25x", "1.25×", "倍速")),
            ("player-skip", ["标记片头片尾"], ("在线获取片头片尾", "片头", "片尾")),
            ("player-danmaku", [("弹幕，已开启", "弹幕，已关闭", "~弹幕")],
             ("显示设置", "弹幕设置", "弹幕来源")),
            ("player-cast", ["投屏"], ("局域网投屏设备", "可用设备", "发现设备", "投屏")),
            ("player-more", ["更多"], ("媒体信息", "时间书签")),
            ("player-media-info", ["更多", "媒体信息"], ("视频编码", "播放问题", "播放内核", "H.264")),
            ("player-bookmarks", ["更多", "时间书签"], ("保存当前播放时间", "书签")),
            ("player-handoff", ["更多", "设备接力"], ("接力规则", "在线设备", "设备接力")),
            ("player-gesture-help", ["更多", "手势与快捷键"], ("快捷键", "滑动", "双击")),
            ("player-settings", ["更多", "播放设置"], ("画面设置", "睡眠定时", "手势设置")),
            ("player-picture", ["更多", "播放设置", "画面设置"], ("画质", "画面比例", "亮度")),
            ("player-sleep", ["更多", "播放设置", "睡眠定时"], ("分钟", "睡眠定时")),
            ("player-gesture", ["更多", "播放设置", "手势设置"], ("调节", "手势设置", "灵敏度")),
        ):
            basic = key in {"player-subtitle", "player-audio", "player-speed",
                            "player-danmaku", "player-more", "player-media-info"}
            if basic != (lane == "player"):
                continue
            record(key, lambda: (pause(), [click(label, 4) for label in path]), markers, 2)
    finally:
        server.close()


def adaptive():
    global window
    ui.shell("settings", "put", "system", "font_scale", "1.3")
    ui.shell("wm", "size", "640x1280")
    ui.shell("wm", "density", 320)
    window.update(size=[640, 1280], density=320, font_scale=1.3)
    time.sleep(1)
    route("large-library-empty", "媒体库", markers=("添加服务器", "还没有"), scrolls=2)
    route("large-profile", "我的", markers=("搜索设置", "服务器与账号"), scrolls=4)
    route("large-add-server", "服务器", (("添加服务器", "添加"),), CONTENT["add-server"], 3)
    route("large-account", "我的", ("账号与同步",), CONTENT["account"], 3)
    route("large-playback", "我的", ("播放设置",), CONTENT["playback"], 4)
    ui.shell("wm", "size", "1080x1600")
    ui.shell("wm", "density", 240)
    window.update(size=[1080, 1600], density=240)
    time.sleep(1)
    route("wide-profile", "我的", markers=("搜索设置", "服务器与账号"), scrolls=3)
    route("wide-custom-home", "自定义首页", markers=("编辑首页", "管理组件"), scrolls=2)
    route("wide-appearance", "我的", ("外观与交互",), CONTENT["appearance"], 3)
    ui.shell("settings", "put", "system", "font_scale", "1.0")
    ui.shell("wm", "size", "720x1280")
    ui.shell("wm", "density", 280)
    time.sleep(0.5)
    traverse("我的", "外观与交互")
    click("浅色")
    window.update(size=[720, 1280], density=280, font_scale=1.0, theme="light")
    route("light-appearance", "我的", ("外观与交互",), CONTENT["appearance"], 3)
    route("light-servers", "服务器", markers=("添加服务器", "添加文件来源"), scrolls=2)
    route("light-watching", "观看", markers=("播放记录", "追剧日历"), scrolls=2)


def followup():
    def wait_discovery():
        traverse("观看", "发现")
        wait_for(lambda tree: tree if any(
            label in words(tree) for label in ("热门", "热门电影", "今日趋势", "重新加载", "重试")
        ) else None, 50)

    record("discover-loaded", wait_discovery, ("发现", "影视推荐"), 5)
    route("custom-home-show-all", "自定义首页", ("查看今日趋势全部内容",),
          ("今日趋势", "筛选", "返回"), 4)
    route("settings-open-link", "我的", (("打开串流链接", "打开视频链接", "打开链接", "~串流"),),
          ("视频地址", "链接", "串流地址"), 2)
    route("settings-about", "我的", (), ("服务器与账号", "设置"), 12)


def refine():
    for key in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
        ui.shell("settings", "put", "global", key, "1")
    time.sleep(1)
    for key, tab, path in SECONDARY:
        if key in {"particle-choice", "dialog-animation-choice",
                   "loading-animation-choice", "player-transition-choice"}:
            markers = {"particle-choice": ("粒子光效", "细微光尘"),
                       "dialog-animation-choice": ("柔和浮起", "中轴展开", "弹窗动画"),
                       "loading-animation-choice": ("星轨呼吸", "水火相融", "加载动画"),
                       "player-transition-choice": ("转身", "开幕", "播放器进出场")}
            route(key, tab, path, markers[key], 5)
    route("danmaku", "我的", ("弹幕设置",),
          ("显示样式", "弹幕来源与延迟"), 6)
    route("danmaku-source-add", "我的", ("弹幕设置", ("添加弹幕来源", "添加")),
          ("编辑弹幕源", "添加弹幕源", "接口地址", "弹弹play", "保存"), 3)
    route("subtitle-translation", "我的", ("播放设置", "高级播放设置", "字幕翻译"),
          ("字幕翻译", "兼容接口", "API Key"), 4)

    def search_entry():
        open_root("搜索")
        time.sleep(1.2)
        ui.hide_keyboard()
        time.sleep(0.5)

    record("search-entry-clean", search_entry, ("试试搜索", "搜索电影、剧集、演员"), 1)


def library_more():
    first = setup_library()
    second = None
    try:
        def series_grid():
            open_root("媒体库")
            for _ in range(11):
                tree = ui.snapshot()
                heading = ui.find(tree, "测试剧集")
                if heading is not None:
                    candidates = [n for n in app_nodes(tree) if "全部" in ui.labels(n)
                                  and n.get("clickable") == "true"]
                    if candidates:
                        _, y = ui.coords(heading)
                        ui.tap(min(candidates, key=lambda n: abs(ui.coords(n)[1] - y)))
                        return
                if not scroll(tree):
                    break
            raise LookupError("Series category action was unavailable")

        record("series-library", series_grid,
               ("共 1 部", "默认排序", "列表选项", "抽片"), 2)

        def series_detail():
            open_root("搜索")
            edit_visible_field("搜索电影、剧集、演员", "城市")
            try:
                submit_search("城市")
            except (AssertionError, LookupError):
                ui.shell("input", "keyevent", 66)
                ui.hide_keyboard()
            wait_for(lambda tree: tree if present(tree, "城市的一天") else None, 25)
            click("城市的一天", 3)

        record("series-detail", series_detail, ("第一季", "选集", "剧集信息"), 6)

        def connect_second():
            nonlocal second
            second = LibraryServer(out / "fixture-second-requests.jsonl", port=18197, name="Cloud QA Second")
            ui.adb("reverse", "tcp:18197", "tcp:18197")
            traverse("服务器", ("添加服务器", "添加"))
            click("HTTP", 2)
            edit_visible_field("服务器地址", "127.0.0.1")
            edit_visible_field("端口", "18197")
            edit_visible_field("用户名", "seekqa")
            click(("连接到服务器", "登录并保存", "连接服务器"))
            wait_for(lambda tree: tree if present(tree, "Cloud QA Second") else None, 30)

        record("servers-multiple", connect_second, ("Cloud QA Second",), 2)
        route("library-server-switch", "媒体库", (("Cloud QA Second", "Cloud QA Library", "切换服务器"),),
              ("浏览全部服务器", "已登录 2 个", "切换服务器"), 2)
    finally:
        first.close()
        if second:
            second.close()


def forms():
    route("danmaku-source-list", "我的", ("弹幕设置", ("添加弹幕来源", "添加")),
          ("弹幕链接", "还没有弹幕源"), 1)
    route("danmaku-source-add", "我的", ("弹幕设置", ("添加弹幕来源", "添加"), "添加"),
          ("编辑弹幕源", "添加弹幕源", "接口地址", "danmaku.example.com", "保存"), 2)


def final_routes():
    route("danmaku-word-filter", "我的", ("弹幕设置", ("屏蔽词管理", "屏蔽词")),
          ("弹幕屏蔽词", "屏蔽词管理", "输入一个词", "添加"), 2)

    def settings_search():
        open_root("我的")
        click("搜索设置", 4)
        edit_visible_field("搜索设置", "缓存")
        ui.hide_keyboard()

    record("settings-search", settings_search, ("视频缓存大小", "清除图片缓存", "缓存"), 3)
    route("calendar-filter", "观看", ("追剧日历", "全部"),
          ("全部", "仅追剧", "重置", "筛选"), 2)
    route("discover-settings", "观看", ("发现", "调整推荐栏目"),
          ("调整推荐栏目", "已启用", "栏目", "推荐设置"), 3)


def series_views():
    library = setup_library()
    try:
        def section():
            open_root("媒体库")
            for _ in range(11):
                tree = ui.snapshot()
                title = ui.find(tree, "测试剧集")
                if title is not None and present(tree, "城市的一天"):
                    return tree, title
                if not scroll(tree):
                    break
            raise LookupError("Fixture series section was not visible")

        def open_grid():
            tree, title = section()
            width, height = screen().size
            _, y = ui.coords(title)
            if not present(tree, "全部") or y < height * .05:
                raise LookupError("Series list action was not visibly aligned")
            ui.shell("input", "tap", int(width * .905), y)

        record("series-library", open_grid, ("抽片", "共 1 部", "默认排序", "列表选项"), 3)

        def open_detail():
            tree, title = section()
            target = actuator(tree, "城市的一天")
            if target is not None:
                ui.tap(target)
            else:
                node = ui.find(tree, "城市的一天")
                if node is None:
                    raise LookupError("Series poster evidence was missing")
                ui.tap(node)

        record("series-detail", open_detail,
               ("第一季", "选集", "第1集", "第 1 集", "剧集信息"), 6)
    finally:
        library.close()


def main():
    if os.environ.get("GITHUB_ACTIONS") != "true" or ui.shell("getprop", "ro.kernel.qemu").strip() != "1":
        raise RuntimeError("Disposable cloud Android emulator required")
    ui.shell("wm", "size", "720x1280")
    ui.shell("wm", "density", "280")
    ui.shell("cmd", "uimode", "night", "yes")
    ui.shell("settings", "put", "system", "font_scale", "1.0")
    ui.shell("settings", "put", "secure", "immersive_mode_confirmations", "confirmed")
    ui.shell("settings", "put", "global", "hide_error_dialogs", "1")
    write_manifest()
    try:
        startup()
        runners = {"entry": entry, "library": library_pages, "settings": settings,
                   "appearance": appearance, "playback": playback, "tools": tools,
                   "player": player, "adaptive": adaptive, "followup": followup, "refine": refine, "library-more": library_more, "player-more": player, "forms": forms, "final-routes": final_routes, "series": series_views}
        runners[lane]()
    except Exception as error:
        record("lane-blocked", lambda: (_ for _ in ()).throw(error))
    finally:
        (out / "emulator.txt").write_text("\n".join(
            f"{prop} {ui.shell('getprop', prop).strip()}" for prop in (
                "ro.kernel.qemu", "ro.build.version.sdk", "ro.product.model",
                "ro.product.cpu.abilist", "ro.dalvik.vm.native.bridge")), encoding="utf-8")


if __name__ == "__main__":
    main()
