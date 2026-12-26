package com.yfuse.windows

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.awt.BorderLayout
import java.awt.Canvas
import java.awt.Color
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.nio.file.Files
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.Executors
import javax.swing.*

internal interface WindowsMedia : Library {
    fun winOpen(window: Pointer, uri: ByteArray, start: Long): Int
    fun winState(output: LongArray)
    fun winPause(paused: Int)
    fun winSeek(ms: Long)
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

internal object DesktopPlayer : PlayerPort {
    private val api get() = checkNotNull(YCoreNativeBridge.probeAndLoad().api)
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "YCore-MTA").apply { isDaemon = true } }
    private var frame: JFrame? = null
    private var closed = false
    private var last = PlayerSample(1, 0, 0, false, true, false)
    private var sample = java.util.concurrent.CompletableFuture.completedFuture(last)

    // UI and playback coroutine live on the Swing event thread. MF lives on the MTA.
    override fun open(url: String, title: String, start: Long): Boolean {
        if (!YCoreNativeBridge.probeAndLoad().loaded || '\u0000' in url) return false
        check(SwingUtilities.isEventDispatchThread())
        close()
        closed = false
        last = PlayerSample(1, 0, 0, false, true, false)
        val canvas = Canvas().apply { background = Color.BLACK; ignoreRepaint = true }
        val window = JFrame(title).apply {
            defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
            addWindowListener(object : WindowAdapter() {
                override fun windowClosing(e: WindowEvent) { closed = true }
            })
            add(canvas, BorderLayout.CENTER)
            add(JPanel().apply {
                add(JButton("后退 10 秒").apply { addActionListener { seek((last.position - 10000).coerceAtLeast(0)) } })
                add(JToggleButton("暂停").apply {
                    addActionListener {
                        val paused = isSelected
                        text = if (paused) "继续" else "暂停"
                        worker.execute { api.winPause(if (paused) 1 else 0) }
                    }
                })
                add(JButton("前进 10 秒").apply { addActionListener { seek(last.position + 10000) } })
            }, BorderLayout.SOUTH)
            setSize(960, 580)
            setLocationRelativeTo(null)
            isVisible = true
        }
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

    override fun close() {
        val old = frame ?: return
        frame = null
        old.isVisible = false
        worker.execute {
            try { api.winClose() } finally { SwingUtilities.invokeLater { old.dispose() } }
        }
    }
}
