package com.yfuse.windows

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.awt.BorderLayout
import java.awt.Canvas
import java.awt.Color
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.nio.file.Files
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.Executors
import javax.swing.*
import javax.swing.border.EmptyBorder

internal interface WindowsMedia : Library {
    fun winOpen(window: Pointer, uri: ByteArray, start: Long): Int
    fun winState(output: LongArray)
    fun winPause(paused: Int)
    fun winSeek(ms: Long)
    fun winSetSpeed(speed: Float)
    fun winSetVolume(volume: Float, muted: Int)
    fun winClose()
}

internal data class YCoreNativeStatus(val architecture: String, val api: WindowsMedia? = null) {
    val loaded get() = api != null
    val detail get() = if (loaded) "YCore · Windows Media Foundation" else "YCore 未加载，暂不可播放"
}

internal object YCoreNativeBridge {
    fun accepts(bytes: ByteArray, digest: String): Boolean =
        bytes.isNotEmpty() && HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)) == digest

    private val status by lazy {
        val arch = System.getProperty("os.arch")
        val unavailable = YCoreNativeStatus(arch)
        if (!System.getProperty("os.name").startsWith("Windows") || arch !in setOf("amd64", "x86_64"))
            return@lazy unavailable
        // Only use the bundled binary. Never search PATH or the working directory.
        runCatching {
            val bytes = javaClass.getResourceAsStream("/ycore.dll")?.use { it.readBytes() } ?: return@lazy unavailable
            val hash = javaClass.getResourceAsStream("/ycore.sha256")?.bufferedReader()?.use { it.readText().trim() }
            check(hash != null && accepts(bytes, hash))
            val directory = Files.createTempDirectory("yfuse-ycore-").toFile().apply { deleteOnExit() }
            val dll = directory.resolve("ycore.dll").apply { deleteOnExit() }
            Files.write(dll.toPath(), bytes, java.nio.file.StandardOpenOption.CREATE_NEW)
            YCoreNativeStatus(arch, Native.load(dll.absolutePath, WindowsMedia::class.java))
        }.getOrDefault(unavailable)
    }

    fun probeAndLoad() = status
}

internal fun formatPlaybackClock(ms: Long): String {
    val total = (ms.coerceAtLeast(0L) / 1000L)
    val h = total / 3600L
    val m = (total % 3600L) / 60L
    val s = total % 60L
    return if (h > 0L) "%02d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

internal object DesktopPlayer : PlayerPort {
    private val api get() = checkNotNull(YCoreNativeBridge.probeAndLoad().api)
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "YCore-MTA").apply { isDaemon = true } }
    private var frame: JFrame? = null
    private var keyDispatcher: KeyEventDispatcher? = null
    private var timeLabel: JLabel? = null
    private var timeline: JSlider? = null
    private var pauseButton: JToggleButton? = null
    private var updatingSlider = false
    private var muted = false
    private var fullscreen = false
    private var closed = false
    private var last = PlayerSample(1, 0, 0, false, true, false)
    private var sample = java.util.concurrent.CompletableFuture.completedFuture(last)

    private val barBg = Color(0x14, 0x18, 0x24)
    private val buttonBg = Color(0x20, 0x28, 0x3B)
    private val textFg = Color(0xEE, 0xF0, 0xF3)
    private val mutedFg = Color(0x9A, 0xA4, 0xB4)
    private val speedRates = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

    private fun styleButton(button: AbstractButton) {
        button.background = buttonBg
        button.foreground = textFg
        button.isFocusPainted = false
        button.isOpaque = true
        button.border = BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(Color(0x30, 0x3A, 0x52)),
            EmptyBorder(5, 12, 5, 12),
        )
    }

    private fun toggleFullscreen(window: JFrame) {
        fullscreen = !fullscreen
        val device = window.graphicsConfiguration?.device
        if (fullscreen) {
            if (device != null && device.isFullScreenSupported) {
                device.fullScreenWindow = window
            } else {
                window.extendedState = window.extendedState or java.awt.Frame.MAXIMIZED_BOTH
            }
        } else {
            if (device != null && device.fullScreenWindow === window) {
                device.fullScreenWindow = null
            }
            window.extendedState = java.awt.Frame.NORMAL
        }
    }

    // UI and playback coroutine live on the Swing event thread. MF lives on the MTA.
    override fun open(url: String, title: String, start: Long): Boolean {
        if (!YCoreNativeBridge.probeAndLoad().loaded || '\u0000' in url) return false
        check(SwingUtilities.isEventDispatchThread())
        close()
        closed = false
        muted = false
        fullscreen = false
        last = PlayerSample(1, 0, 0, false, true, false)
        val canvas = Canvas().apply { background = Color.BLACK; ignoreRepaint = true }
        val clock = JLabel("00:00 / 00:00").apply {
            foreground = mutedFg
            font = Font(Font.MONOSPACED, Font.PLAIN, 12)
        }
        val slider = JSlider(0, 1000, 0).apply {
            background = barBg
            foreground = textFg
            isOpaque = false
            addChangeListener {
                if (!updatingSlider && !valueIsAdjusting && last.duration > 0L) {
                    seek(last.duration * value / 1000L)
                }
            }
        }
        val playPause = JToggleButton("暂停").apply {
            styleButton(this)
            addActionListener {
                val paused = isSelected
                text = if (paused) "继续" else "暂停"
                setPaused(paused)
            }
        }
        val rewind = JButton("↺ 10秒").apply {
            styleButton(this)
            addActionListener { seek((last.position - 10_000L).coerceAtLeast(0L)) }
        }
        val forward = JButton("10秒 ↻").apply {
            styleButton(this)
            addActionListener { seek(last.position + 10_000L) }
        }
        val speeds = JComboBox(speedRates.map { "${if (it % 1f == 0f) it.toInt() else it}×" }.toTypedArray()).apply {
            selectedIndex = 2
            background = buttonBg
            foreground = textFg
            addActionListener {
                val rate = speedRates.getOrNull(selectedIndex) ?: 1.0f
                setSpeed(rate)
            }
        }
        val muteBtn = JToggleButton("静音").apply {
            styleButton(this)
            addActionListener {
                muted = isSelected
                text = if (muted) "取消静音" else "静音"
                setVolume(1.0f, muted)
            }
        }
        lateinit var window: JFrame
        val fullBtn = JButton("全屏").apply {
            styleButton(this)
            addActionListener { toggleFullscreen(window) }
        }
        val buttons = JPanel(FlowLayout(FlowLayout.CENTER, 8, 4)).apply {
            background = barBg
            add(rewind)
            add(playPause)
            add(forward)
            add(speeds)
            add(muteBtn)
            add(fullBtn)
        }
        val seekRow = JPanel(BorderLayout(10, 0)).apply {
            background = barBg
            border = EmptyBorder(6, 14, 0, 14)
            add(slider, BorderLayout.CENTER)
            add(clock, BorderLayout.EAST)
        }
        val chrome = JPanel(BorderLayout()).apply {
            background = barBg
            border = BorderFactory.createMatteBorder(1, 0, 0, 0, Color(0x26, 0x30, 0x45))
            add(seekRow, BorderLayout.NORTH)
            add(buttons, BorderLayout.SOUTH)
        }
        window = JFrame(title).apply {
            background = Color.BLACK
            contentPane.background = Color.BLACK
            defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
            addWindowListener(object : WindowAdapter() {
                override fun windowClosing(e: WindowEvent) { closed = true }
            })
            add(canvas, BorderLayout.CENTER)
            add(chrome, BorderLayout.SOUTH)
            minimumSize = Dimension(520, 320)
            setSize(1024, 620)
            setLocationRelativeTo(null)
            isVisible = true
        }
        val dispatcher = KeyEventDispatcher { event ->
            if (event.id == KeyEvent.KEY_PRESSED && SwingUtilities.getWindowAncestor(event.component) === window) {
                when (event.keyCode) {
                    KeyEvent.VK_SPACE -> { playPause.doClick(); true }
                    KeyEvent.VK_LEFT -> { seek((last.position - 10_000L).coerceAtLeast(0L)); true }
                    KeyEvent.VK_RIGHT -> { seek(last.position + 10_000L); true }
                    KeyEvent.VK_M -> { muteBtn.doClick(); true }
                    KeyEvent.VK_F -> { toggleFullscreen(window); true }
                    KeyEvent.VK_ESCAPE -> {
                        if (fullscreen) toggleFullscreen(window) else closed = true
                        true
                    }
                    else -> false
                }
            } else false
        }
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(dispatcher)
        keyDispatcher = dispatcher
        timeLabel = clock
        timeline = slider
        pauseButton = playPause
        frame = window
        val handle = Native.getComponentPointer(canvas)
        val uri = (url + '\u0000').encodeToByteArray()
        val initial = last
        sample = java.util.concurrent.CompletableFuture.supplyAsync({
            if (api.winOpen(handle, uri, start) == 1) initial else initial.copy(phase = 4)
        }, worker)
        return true
    }

    override fun poll(duration: Long): PlayerSample {
        if (closed) return last.copy(phase = -1)
        if (sample.isDone) {
            last = sample.join()
            SwingUtilities.invokeLater {
                timeLabel?.text = "${formatPlaybackClock(last.position)} / ${formatPlaybackClock(last.duration)}"
                val slider = timeline
                if (slider != null && !slider.valueIsAdjusting && last.duration > 0L) {
                    updatingSlider = true
                    slider.value = ((last.position * 1000L) / last.duration).toInt().coerceIn(0, 1000)
                    updatingSlider = false
                }
            }
            if (last.phase != 4L && !last.ended) {
                sample = java.util.concurrent.CompletableFuture.supplyAsync({
                    val s = LongArray(6)
                    api.winState(s)
                    PlayerSample(s[0], s[1], s[2].takeIf { it > 0 } ?: duration, s[3] == 1L, s[4] == 1L, s[5] == 1L)
                }, worker)
            }
        }
        return last
    }

    override fun seek(ms: Long) { worker.execute { api.winSeek(ms) } }

    override fun setPaused(paused: Boolean) { worker.execute { api.winPause(if (paused) 1 else 0) } }

    override fun setSpeed(speed: Float) { worker.execute { api.winSetSpeed(speed) } }

    override fun setVolume(volume: Float, muted: Boolean) {
        worker.execute { api.winSetVolume(volume, if (muted) 1 else 0) }
    }

    override fun close() {
        keyDispatcher?.let { KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(it) }
        keyDispatcher = null
        timeLabel = null
        timeline = null
        pauseButton = null
        val old = frame ?: return
        frame = null
        if (fullscreen) {
            val device = old.graphicsConfiguration?.device
            if (device != null && device.fullScreenWindow === old) device.fullScreenWindow = null
            fullscreen = false
        }
        old.isVisible = false
        worker.execute {
            try { api.winClose() } finally { SwingUtilities.invokeLater { old.dispose() } }
        }
    }
}
