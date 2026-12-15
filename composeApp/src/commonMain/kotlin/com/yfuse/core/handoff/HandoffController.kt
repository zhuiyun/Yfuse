package com.yfuse.core.handoff

import com.yfuse.core.logging.AppLog
import com.yfuse.watch.protocol.HandoffDevice
import com.yfuse.watch.protocol.HandoffEnvelope
import com.yfuse.watch.protocol.HandoffHeartbeat
import com.yfuse.watch.protocol.HandoffInbox
import com.yfuse.watch.protocol.HandoffOffer
import com.yfuse.watch.protocol.HandoffPull
import com.yfuse.watch.protocol.HandoffRequest
import com.yfuse.watch.protocol.HandoffStatus
import com.yfuse.watch.protocol.HandoffTransition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.concurrent.Volatile

data class HandoffUiState(
    val online: Boolean = false,
    val devices: List<HandoffDevice> = emptyList(),
    val incoming: HandoffRequest? = null,
    val busy: Boolean = false,
    val targetSessionId: String? = null,
    val message: String? = null,
    val error: String? = null,
    val connectionError: String? = null,
    val signedIn: Boolean = false,
    /**
     * Why this device could not take over a transfer. The receiving player has closed by then, so
     * [error] alone - shown only on the 设备接力 page - left the viewer with no answer at all.
     */
    val receiveFailure: String? = null,
    /** Other devices of this account playing something this one could continue — 在此继续. */
    val playingElsewhere: List<HandoffElsewhere> = emptyList(),
    /** What this device has asked to continue, until the transfer it asked for has run its course. */
    val continuing: HandoffElsewhere? = null,
    val joiningTogether: HandoffElsewhere? = null,
    val togetherFailure: String? = null,
    /** Whether this device told the service it can take a transfer: foreground, idle, a player to open. */
    val canReceive: Boolean = false,
    /** Televisions of this account taking 手机遥控 now; always empty on a device that hosts it. */
    val remotes: List<HandoffDevice> = emptyList(),
    /**
     * Those of [remotes] whose 添加服务器 waits for a phone to hand them a server — 用手机登录.
     * Always empty on a device that hosts, as [remotes] is.
     */
    val signInAsks: List<HandoffDevice> = emptyList(),
    /** Final source position, published only once the receiver acknowledges playback. */
    val confirmedPositionMs: Long? = null,
) {
    val connectionLabel: String
        get() =
            when {
                !signedIn -> "请先登录 Yfuse 账号"
                online -> "已连接"
                connectionError != null -> "账号已登录，接力服务未连接"
                else -> "账号已登录，正在连接接力服务"
            }
}

/** One instance per application; [owner] must change on sign-out or account/profile switches. */
class HandoffController(
    private val api: HandoffApi,
    private val cipher: HandoffPayloadCipher,
    private val playback: HandoffPlaybackBridge,
    private val owner: StateFlow<String?>,
    private val scope: CoroutineScope,
    private val deviceName: String,
    private val platform: String,
    private val canReceive: () -> Boolean,
    /** Where the vault's key is read to seal and open 正在播放 cards: never the main thread. */
    private val cryptoDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val rooms: HandoffWatchRooms? = null,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(HandoffUiState())
    val state: StateFlow<HandoffUiState> = _state.asStateFlow()
    private val requests = MutableStateFlow<List<HandoffRequest>>(emptyList())
    private var sessionId: String? = null
    private var clockOffset = 0L
    private var lifetime: Job? = null
    private var activeScope: CoroutineScope? = null
    private var transfer: Job? = null
    private var together: HandoffTogether? = null
    private val cards = MutableStateFlow<Map<String, HandoffMedia>>(emptyMap())

    /** 在此继续 on its way: sent with every heartbeat until the source offers, or gives up. */
    private var pull: PendingPull? = null

    /** Pulls this device has answered with an offer, so a slow heartbeat never answers twice. */
    private val answeredPulls = ArrayDeque<String>()

    /** Decryption is authenticated for one session; another device cannot reuse its cached card. */
    private val opened = mutableMapOf<Pair<String, HandoffEnvelope>, HandoffMedia>()

    /** Cuts the wait for the next heartbeat short, so 在此继续 is sent at once. */
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** 手机遥控: bound once by a television, read on every heartbeat. */
    @Volatile
    private var remoteHosting: (() -> Boolean)? = null

    /** 用手机登录: bound with [remoteHosting], read on every heartbeat. */
    @Volatile
    private var remoteSignIn: (() -> Boolean)? = null

    /**
     * Makes this device a 手机遥控 host: every heartbeat advertises [accepting], and whether its
     * 添加服务器 is [askingForServer] — 用手机登录 — and the device lists no remotes of its own: a
     * television does not offer to be one.
     */
    fun hostRemoteControl(
        accepting: () -> Boolean,
        askingForServer: () -> Boolean = { false },
    ) {
        remoteSignIn = askingForServer
        remoteHosting = accepting
        wake.trySend(Unit)
    }

    /** Sends the next heartbeat now, so a change such as 手机遥控 starting reaches phones without the wait. */
    fun refreshPresence() {
        wake.trySend(Unit)
    }

    fun start() {
        if (lifetime != null) return
        lifetime =
            scope.launch {
                owner.collectLatest { identity ->
                    _state.value = HandoffUiState(signedIn = identity != null)
                    requests.value = emptyList()
                    sessionId = null
                    pull = null
                    answeredPulls.clear()
                    opened.clear()
                    cards.value = emptyMap()
                    together = rooms?.let(::HandoffTogether)
                    if (identity == null) return@collectLatest
                    coroutineScope {
                        activeScope = this
                        rooms?.let { watch ->
                            launch {
                                watch.state
                                    .map { it.connected to it.roomCode }
                                    .distinctUntilChanged()
                                    .drop(1)
                                    .collect { wake.trySend(Unit) }
                            }
                        }
                        try {
                            while (true) {
                                try {
                                    val receiving = canReceive()
                                    val asking = pull
                                    val hostsRemote = remoteHosting
                                    val accepting = hostsRemote?.invoke() == true
                                    val inbox =
                                        api.heartbeat(
                                            HandoffHeartbeat(
                                                deviceName.take(80),
                                                platform.take(32),
                                                receiving && _state.value.joiningTogether == null,
                                                nowPlaying = sealNowPlaying(receiving),
                                                pull = asking?.let { HandoffPull(it.target.sessionId, it.id) },
                                                acceptsRemote = accepting,
                                                asksRemoteSignIn = accepting && remoteSignIn?.invoke() == true,
                                            ),
                                        )
                                    clockOffset = inbox.serverTimeEpochMs - now()
                                    sessionId = inbox.currentSessionId
                                    requests.value = inbox.requests
                                    val elsewhere = openNowPlaying(inbox)
                                    val requested =
                                        inbox.requests.firstOrNull {
                                            it.targetSessionId == sessionId &&
                                                it.status == HandoffStatus.Requested
                                        }
                                    // 在此继续 asked for exactly this transfer: it is taken without asking again.
                                    val answer =
                                        requested?.takeIf { reply ->
                                            asking != null &&
                                                pull === asking &&
                                                reply.id == asking.id &&
                                                reply.sourceSessionId == asking.target.sessionId &&
                                                now() - asking.startedAt < HANDOFF_PULL_TIMEOUT_MS &&
                                                runCatching {
                                                    val candidate = cipher.decrypt(reply.id, reply.payload)
                                                    candidate.mediaKey == asking.target.mediaKey &&
                                                        candidate.profileId == asking.target.profileId
                                                }.getOrDefault(false)
                                        }
                                    val remotes =
                                        if (hostsRemote != null) {
                                            emptyList()
                                        } else {
                                            inbox.devices.filter { it.acceptsRemote }
                                        }
                                    _state.update { current ->
                                        current.copy(
                                            online = true,
                                            connectionError = null,
                                            devices = inbox.devices.filter { it.canReceive },
                                            incoming = requested?.takeIf { answer == null },
                                            playingElsewhere = elsewhere,
                                            canReceive = receiving,
                                            remotes = remotes,
                                            signInAsks = remotes.filter { it.asksRemoteSignIn },
                                        )
                                    }
                                    if (answer != null && pull === asking) {
                                        pull = null
                                        accept(answer)
                                    } else if (asking != null && pull === asking) {
                                        abandonUnansweredPull(asking, elsewhere)
                                    }
                                    answerPull(inbox)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (error: Exception) {
                                    _state.update {
                                        it.copy(
                                            online = false,
                                            playingElsewhere = emptyList(),
                                            devices = emptyList(),
                                            remotes = emptyList(),
                                            signInAsks = emptyList(),
                                            incoming = null,
                                            connectionError =
                                                (error as? HandoffApiException)?.message
                                                    ?: "无法连接设备接力服务，请检查网络后重试",
                                        )
                                    }
                                }
                                val interval =
                                    if (_state.value.busy ||
                                        pull != null ||
                                        requests.value.any { !it.status.terminal }
                                    ) {
                                        2_000L
                                    } else {
                                        10_000L
                                    }
                                withTimeoutOrNull(interval) { wake.receive() }
                            }
                        } finally {
                            activeScope = null
                            transfer?.cancel()
                            transfer = null
                        }
                    }
                }
            }
    }

    fun close() {
        lifetime?.cancel()
        lifetime = null
    }

    fun send(targetSessionId: String) = offerMedia(targetSessionId, UUID.randomUUID().toString())

    private fun offerMedia(
        targetSessionId: String,
        id: String,
    ) {
        val currentOwner = owner.value ?: return
        if (_state.value.busy) return
        val media =
            playback.snapshot() ?: run {
                _state.update {
                    it.copy(
                        targetSessionId = targetSessionId,
                        confirmedPositionMs = null,
                        error = "请先打开要接力的影片",
                        message = null,
                    )
                }
                return
            }
        val transferScope = activeScope ?: return
        _state.update {
            it.copy(
                busy = true,
                targetSessionId = targetSessionId,
                confirmedPositionMs = null,
                error = null,
                message = "等待另一台设备确认",
            )
        }
        transfer =
            transferScope.launch {
                val startedAt = now()
                var paused = false
                var completed = false
                try {
                    // The longest the service allows: the receiving viewer has to confirm, and the
                    // receiving player then has to load the title over whatever link it has.
                    val offered =
                        api.offer(
                            HandoffOffer(
                                id,
                                targetSessionId,
                                cipher.encrypt(id, media),
                                lifetimeSeconds = HANDOFF_OFFER_LIFETIME_SECONDS,
                            ),
                        )
                    log("offer_sent", id, startedAt)
                    withTimeout(remaining(offered)) {
                        awaitStatus(id, HandoffStatus.Ready)
                        check(owner.value == currentOwner)
                        _state.update { it.copy(message = "对方已就绪，正在接续播放") }
                        // The latest position is captured only after the receiving player is ready.
                        paused = true
                        log("source_paused", id, startedAt)
                        val finalMedia = playback.pauseAndSnapshot() ?: error("来源影片已关闭")
                        check(
                            finalMedia.mediaKey == media.mediaKey &&
                                finalMedia.itemId == media.itemId &&
                                finalMedia.serverId == media.serverId &&
                                finalMedia.mediaSourceId == media.mediaSourceId,
                        ) {
                            "来源影片已经改变，接力已取消"
                        }
                        api.transition(id, HandoffTransition(HandoffStatus.Committed, cipher.encrypt(id, finalMedia)))
                        awaitStatus(id, HandoffStatus.Completed)
                        completed = true
                        log("completed", id, startedAt)
                        _state.update {
                            val receiver =
                                it.devices.firstOrNull { device -> device.sessionId == targetSessionId }?.name
                                    ?: "另一台设备"
                            val minutes = finalMedia.positionMs / 60000
                            val seconds = finalMedia.positionMs / 1000 % 60
                            it.copy(
                                message = "${receiver}已接续《${finalMedia.title}》 · ${minutes}分${seconds}秒",
                                error = null,
                                confirmedPositionMs = finalMedia.positionMs,
                            )
                        }
                    }
                } catch (cancelled: CancellationException) {
                    log("failed", id, startedAt, "paused" to paused.toString(), failure = cancelled)
                    _state.update { it.copy(message = null, error = "接力已取消或超时") }
                    throw cancelled
                } catch (failure: Exception) {
                    log("failed", id, startedAt, "paused" to paused.toString(), failure = failure)
                    _state.update { it.copy(message = null, error = "接力未完成，来源播放已保留") }
                } finally {
                    try {
                        if (!completed) {
                            withContext(NonCancellable) {
                                // A lost reply must not restart an accepted transfer.
                                try {
                                    withTimeout(3_000) {
                                        completed =
                                            api.inbox().requests.any {
                                                it.id == id &&
                                                    it.status == HandoffStatus.Completed
                                            }
                                        if (!completed) api.transition(id, HandoffTransition(HandoffStatus.Cancelled))
                                    }
                                } catch (_: Exception) {
                                }
                                if (!completed && paused && owner.value == currentOwner) {
                                    runCatching { playback.resumeSource() }.onFailure {
                                        _state.update { state -> state.copy(error = "来源播放器未能恢复，请手动继续") }
                                    }
                                }
                            }
                        }
                    } finally {
                        runCatching { playback.finishTransfer() }
                        _state.update { it.copy(busy = false) }
                    }
                }
            }
    }

    fun accept(request: HandoffRequest) {
        if (_state.value.busy || request.targetSessionId != sessionId) return
        val transferScope = activeScope ?: return
        _state.update {
            it.copy(
                busy = true,
                targetSessionId = null,
                confirmedPositionMs = null,
                incoming = null,
                error = null,
                message = "正在准备接收影片",
            )
        }
        transfer =
            transferScope.launch {
                val startedAt = now()
                var completed = false
                log("accepted", request.id, startedAt, "remainingMs" to remaining(request).toString())
                try {
                    withTimeout(remaining(request)) {
                        api.transition(request.id, HandoffTransition(HandoffStatus.Preparing))
                        val media = cipher.decrypt(request.id, request.payload)
                        check(playback.prepare(media)) { "接收设备无法准备该影片" }
                        log("prepared", request.id, startedAt)
                        api.transition(request.id, HandoffTransition(HandoffStatus.Ready))
                        val committed = awaitStatus(request.id, HandoffStatus.Committed)
                        val finalMedia = cipher.decrypt(request.id, committed.payload)
                        check(
                            finalMedia.mediaKey == media.mediaKey &&
                                finalMedia.serverId == media.serverId &&
                                finalMedia.itemId == media.itemId &&
                                finalMedia.mediaSourceId == media.mediaSourceId,
                        )
                        check(remaining(committed) > 3_000)
                        log("committed", request.id, startedAt, "remainingMs" to remaining(committed).toString())
                        check(playback.startPrepared(finalMedia)) { "接收播放失败" }
                        completeWithConfirmation(request.id)
                        completed = true
                        log("completed", request.id, startedAt)
                        _state.update { it.copy(message = "已接收影片", error = null) }
                    }
                } catch (cancelled: CancellationException) {
                    // Read before the finally block releases the receiver that knows the reason.
                    val reason = playback.receiveFailureReason()
                    log("failed", request.id, startedAt, "reason" to reason.orEmpty(), failure = cancelled)
                    val error =
                        when {
                            reason != null -> "$reason，来源设备会继续播放"
                            cancelled is TimeoutCancellationException -> "接力超时，来源设备会继续播放"
                            else -> null
                        }
                    // A transfer the viewer cancelled needs no explanation.
                    _state.update {
                        it.copy(message = null, error = error ?: "接力已取消或超时", receiveFailure = error)
                    }
                    throw cancelled
                } catch (failure: Exception) {
                    val reason = playback.receiveFailureReason()
                    log("failed", request.id, startedAt, "reason" to reason.orEmpty(), failure = failure)
                    val error = "${reason ?: "无法接收影片"}，来源设备会继续播放"
                    _state.update { it.copy(message = null, error = error, receiveFailure = error) }
                } finally {
                    try {
                        if (!completed) {
                            withContext(NonCancellable) {
                                // Stop prepared/started output before asking the source to resume.
                                try {
                                    runCatching { playback.releasePrepared() }.onFailure {
                                        _state.update { state -> state.copy(error = "接收播放器未能关闭，请手动关闭") }
                                    }
                                } finally {
                                    try {
                                        withTimeout(
                                            3_000,
                                        ) { api.transition(request.id, HandoffTransition(HandoffStatus.Failed)) }
                                    } catch (
                                        _: Exception,
                                    ) {
                                    }
                                }
                            }
                        }
                    } finally {
                        runCatching { playback.finishTransfer() }
                        _state.update { it.copy(busy = false, continuing = null) }
                    }
                }
            }
    }

    /**
     * 在此继续: asks [target] to hand over what it is playing. It answers with an ordinary transfer,
     * which this device takes without asking again — and the source still pauses only once this
     * device is ready. Gives up after [HANDOFF_PULL_TIMEOUT_MS] without an answer.
     */
    fun continueHere(target: HandoffElsewhere) {
        if (target.roomOnly || _state.value.busy || pull != null || activeScope == null) return
        val pending = PendingPull(target, UUID.randomUUID().toString(), now())
        pull = pending
        activeScope?.launch {
            kotlinx.coroutines.delay(HANDOFF_PULL_TIMEOUT_MS)
            if (pull === pending) {
                pull = null
                val reason = "${pending.target.deviceName}没有回应，请检查连接后重试"
                _state.update { it.copy(continuing = null, message = null, error = reason, receiveFailure = reason) }
                wake.trySend(Unit)
            }
        }
        _state.update {
            it.copy(
                continuing = target,
                targetSessionId = null,
                confirmedPositionMs = null,
                error = null,
                message = "正在请求${target.deviceName}接力",
            )
        }
        wake.trySend(Unit)
    }

    /** Uses the account room protocol exclusively. Never issues a pull or prepares a transfer. */
    fun watchTogether(target: HandoffElsewhere) {
        val session = activeScope ?: return
        val state = _state.value
        if (state.busy || pull != null || !canReceive() || state.incoming != null) return
        val card = cards.value[target.sessionId]
        val watch = together
        if (watch == null ||
            card == null ||
            card.mediaKey != target.mediaKey ||
            card.profileId != target.profileId ||
            card.together?.ticket != target.watchTicket
        ) {
            _state.update { it.copy(togetherFailure = "播放状态已变化，请刷新后重试") }
            return
        }
        _state.update { it.copy(busy = true, joiningTogether = target, togetherFailure = null) }
        transfer =
            session.launch {
                var failure: String? = null
                try {
                    failure =
                        watch.watch(target, card, now() + clockOffset, canReceive) {
                            wake.trySend(Unit)
                            cards.first { latest ->
                                val next = latest[target.sessionId] ?: return@first false
                                next.together?.ticket != target.watchTicket || next.together?.room != null
                            }[target.sessionId]
                        }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failure = "未能加入一起看，请重试"
                } finally {
                    _state.update {
                        it.copy(
                            busy = false,
                            joiningTogether = null,
                            togetherFailure = failure,
                            canReceive = canReceive(),
                        )
                    }
                    wake.trySend(Unit)
                }
            }
    }

    fun dismissTogetherFailure() {
        _state.update { it.copy(togetherFailure = null) }
    }

    /** Withdraws 在此继续, or stops the transfer it already started. */
    fun cancelContinue() {
        if (pull == null) {
            if (_state.value.continuing != null) cancelTransfer()
            return
        }
        pull = null
        _state.update { it.copy(continuing = null, message = null) }
        wake.trySend(Unit)
    }

    fun reject(request: HandoffRequest) {
        activeScope?.launch {
            try {
                api.transition(request.id, HandoffTransition(HandoffStatus.Rejected))
                _state.update { it.copy(incoming = null) }
            } catch (
                cancelled: CancellationException,
            ) {
                throw cancelled
            } catch (_: Exception) {
                _state.update { it.copy(error = "未能拒绝请求，请重试") }
            }
        }
    }

    fun cancelTransfer() {
        transfer?.cancel()
    }

    fun dismissReceiveFailure() {
        _state.update { it.copy(receiveFailure = null) }
    }

    /** What this device is playing, sealed for the account's other devices; null when idle or unsealable. */
    private suspend fun sealNowPlaying(receiving: Boolean): HandoffEnvelope? {
        val session = sessionId ?: return null
        val playing = playback.nowPlaying()?.forNowPlaying()
        val watch = together
        val media =
            when {
                watch == null -> playing
                receiving && playing == null && watch.request != null -> watch.request
                else -> watch.presence(playing)
            } ?: return null
        val purpose = if (media.watchOnly()) watchId(session) else nowPlayingId(session)
        return try {
            withContext(cryptoDispatcher) { cipher.encrypt(purpose, media) }
                .takeIf { it.ciphertext.length <= HANDOFF_NOW_PLAYING_MAX_CHARS }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /** The account's other devices that are playing, opened; a card that cannot be opened is skipped. */
    private suspend fun openNowPlaying(inbox: HandoffInbox): List<HandoffElsewhere> {
        val sealed = inbox.devices.mapNotNull { device -> device.nowPlaying?.let { device to it } }
        opened.keys.retainAll(sealed.mapTo(HashSet()) { (device, envelope) -> device.sessionId to envelope })
        val latest = mutableMapOf<String, HandoffMedia>()
        val result =
            sealed.mapNotNull { (device, envelope) ->
                val cacheKey = device.sessionId to envelope
                val media =
                    opened[cacheKey] ?: try {
                        withContext(cryptoDispatcher) { openCard(device.sessionId, envelope) }
                            .also { opened[cacheKey] = it }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    } ?: return@mapNotNull null
                if (media.together?.requestFor != null) {
                    if (!_state.value.busy && pull == null) {
                        together?.answer(inbox.currentSessionId, playback.nowPlaying(), media, inbox.serverTimeEpochMs)
                    }
                    return@mapNotNull null
                }
                latest[device.sessionId] = media
                // It is playing: it has moved on since the heartbeat that carried the card.
                val elapsed = (inbox.serverTimeEpochMs - device.lastSeenAtEpochMs).coerceAtLeast(0L)
                HandoffElsewhere(
                    sessionId = device.sessionId,
                    deviceName = device.name,
                    title = media.title,
                    positionMs =
                        (media.positionMs + elapsed).let {
                            if (media.durationMs > 0L) it.coerceAtMost(media.durationMs) else it
                        },
                    durationMs = media.durationMs,
                    mediaKey = media.mediaKey,
                    profileId = media.profileId,
                    watchTicket = media.together?.ticket,
                    roomOnly = media.together?.room != null,
                )
            }
        cards.value = latest
        return result
    }

    private fun openCard(
        session: String,
        envelope: HandoffEnvelope,
    ): HandoffMedia =
        try {
            cipher.decrypt(nowPlayingId(session), envelope).also { require(!it.watchOnly()) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (together == null) throw error
            cipher.decrypt(watchId(session), envelope).also { require(it.watchOnly()) }
        }

    /** A source that stopped playing, or never answered, is not waited on any longer. */
    private fun abandonUnansweredPull(
        asking: PendingPull,
        elsewhere: List<HandoffElsewhere>,
    ) {
        val stopped = elsewhere.none { it.sessionId == asking.target.sessionId }
        if (!stopped && now() - asking.startedAt < HANDOFF_PULL_TIMEOUT_MS) return
        pull = null
        val error =
            if (stopped) {
                "${asking.target.deviceName}已停止播放"
            } else {
                "${asking.target.deviceName}没有回应，可以在那台设备上发起接力"
            }
        // The viewer asked for this on this device, so the answer is told here, not only on 设备接力.
        _state.update { it.copy(continuing = null, message = null, error = error, receiveFailure = error) }
    }

    /** Another device asked for what this one is playing: it gets an ordinary transfer. */
    private fun answerPull(inbox: HandoffInbox) {
        val asking =
            inbox.devices.firstOrNull { device ->
                val request = device.pull ?: return@firstOrNull false
                request.sourceSessionId == inbox.currentSessionId &&
                    request.id !in answeredPulls &&
                    device.canReceive
            } ?: return
        val id = asking.pull?.id ?: return
        if (_state.value.busy || playback.snapshot() == null) return
        answeredPulls.addLast(id)
        while (answeredPulls.size > 16) answeredPulls.removeFirst()
        log("pull_answered", id, now())
        offerMedia(asking.sessionId, id)
    }

    /** Every step of a transfer, on both devices: a failed one used to leave no trace at all. */
    private fun log(
        event: String,
        id: String,
        startedAt: Long,
        vararg extra: Pair<String, String>,
        failure: Throwable? = null,
    ) {
        val attributes =
            mapOf(
                "transfer" to id.take(8),
                "elapsedMs" to (now() - startedAt).coerceAtLeast(0L).toString(),
            ) + extra
        if (failure == null) {
            AppLog.info(category = "handoff", event = event, message = "Device handoff $event", attributes = attributes)
        } else {
            AppLog.warning(
                category = "handoff",
                event = event,
                message = "Device handoff did not complete",
                throwable = failure,
                attributes = attributes,
            )
        }
    }

    private fun remaining(request: HandoffRequest): Long =
        (request.expiresAtEpochMs - (now() + clockOffset)).coerceAtLeast(1)

    private suspend fun completeWithConfirmation(id: String) {
        try {
            api.transition(id, HandoffTransition(HandoffStatus.Completed))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // Completed is idempotent. Confirm ambiguous responses before rolling back a working receiver.
            if (api.inbox().requests.none { it.id == id && it.status == HandoffStatus.Completed }) {
                api.transition(id, HandoffTransition(HandoffStatus.Completed))
            }
        }
    }

    private suspend fun awaitStatus(
        id: String,
        desired: HandoffStatus,
    ): HandoffRequest {
        val request =
            requests.first { list -> list.any { it.id == id && (it.status == desired || it.status.terminal) } }.first {
                it.id ==
                    id
            }
        check(request.status == desired) { "接力被拒绝、取消或已超时" }
        return request
    }
}

/** The most the handoff service accepts. */
internal const val HANDOFF_OFFER_LIFETIME_SECONDS = 120

/**
 * How long 在此继续 waits for the source to offer. A playing source checks in every ten seconds,
 * so this is three chances.
 */
internal const val HANDOFF_PULL_TIMEOUT_MS = 30_000L

/** A heartbeat stays small: a sealed 正在播放 card larger than this is not sent. Matches the service. */
internal const val HANDOFF_NOW_PLAYING_MAX_CHARS = 1_600

/** Another device of this account playing something this one can take over — 在此继续. */
data class HandoffElsewhere(
    val sessionId: String,
    val deviceName: String,
    val title: String,
    /** Where it has got to, counting the time since the device last checked in. */
    val positionMs: Long,
    val durationMs: Long,
    val mediaKey: String,
    val profileId: String? = null,
    val watchTicket: String? = null,
    val roomOnly: Boolean = false,
)

private class PendingPull(
    val target: HandoffElsewhere,
    val id: String,
    val startedAt: Long,
)

/** The associated data a 正在播放 card is sealed with: the vault's key, and the device it describes. */
private fun nowPlayingId(sessionId: String): String = "now-playing:$sessionId"

private fun watchId(sessionId: String): String = "together:$sessionId"

private fun HandoffMedia.watchOnly(): Boolean = together?.room != null || together?.requestFor != null

/** A 正在播放 card carries the title and where it is, not the tracks and offsets a transfer does. */
private fun HandoffMedia.forNowPlaying(): HandoffMedia =
    HandoffMedia(
        mediaKey = mediaKey,
        title = title.take(120),
        serverId = serverId,
        itemId = itemId,
        positionMs = positionMs,
        durationMs = durationMs,
        profileId = profileId,
        mediaSourceId = mediaSourceId,
    )
