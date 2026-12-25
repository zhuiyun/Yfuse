package com.yfuse.core.ducklog

import com.yfuse.core.personal.PersonalCollection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * One worker per grant, on the product session dispatcher. Never cancel a write just because
 * another item changed. Edits during a request are collected for the next pass.
 */
internal class DucklogAutoSync(
    private val revisions: StateFlow<Map<PersonalCollection, Long>>?,
    private val foreground: StateFlow<Boolean>,
    private val now: () -> Long,
    private val retryAt: () -> Long,
    private val sync: suspend (Set<PersonalCollection>) -> Set<PersonalCollection>,
) {
    private val historyRequests = Channel<Unit>(Channel.CONFLATED)

    fun refreshHistory() {
        historyRequests.trySend(Unit)
    }

    fun start(scope: CoroutineScope): Job =
        scope.launch {
            val wake = Channel<Unit>(Channel.CONFLATED)
            val pending = mutableSetOf<PersonalCollection>()

            fun request(collections: Collection<PersonalCollection>) {
                if (collections.isEmpty()) return
                pending.addAll(collections)
                wake.trySend(Unit)
            }
            request(PersonalCollection.entries)
            launch {
                var lastRequest = now()
                for (ignored in historyRequests) {
                    if (now() - lastRequest < 10_000L) continue
                    lastRequest = now()
                    request(listOf(PersonalCollection.History))
                }
            }
            if (revisions != null) {
                var previous = revisions.value
                launch {
                    revisions.collect { revision ->
                        request(revision.keys.filter { revision[it] != previous[it] })
                        previous = revision
                    }
                }
            }
            launch {
                var lastRefresh = now()
                var initial = true
                foreground.collectLatest { visible ->
                    val atStartup = initial
                    initial = false
                    if (!visible) return@collectLatest
                    // The initial batch already runs at launch. On a quick return from another
                    // device, wait only for the cooldown, not for the five-minute periodic poll.
                    if (atStartup) delay(5 * 60_000L)
                    while (isActive) {
                        delay((lastRefresh + 30_000L - now()).coerceIn(0L, 30_000L))
                        lastRefresh = now()
                        request(PersonalCollection.entries)
                        delay(5 * 60_000L)
                    }
                }
            }
            var failures = 0
            while (isActive) {
                wake.receive()
                delay(800L)
                // Respect Retry-After even if a new local edit arrived during backoff.
                delay((retryAt() - now()).coerceIn(0L, 3_600_000L))
                wake.tryReceive()
                val batch = pending.toSet()
                pending.clear()
                val retry =
                    try {
                        sync(batch)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        batch
                    }
                if (retry.isEmpty()) {
                    failures = 0
                } else {
                    val wait = (5_000L shl failures).coerceAtMost(300_000L)
                    failures = (failures + 1).coerceAtMost(6)
                    delay(wait)
                    request(retry)
                }
            }
        }
}
