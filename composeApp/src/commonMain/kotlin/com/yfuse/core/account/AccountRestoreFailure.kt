package com.yfuse.core.account

import com.yfuse.core.security.SecureStoreCorruptedException
import com.yfuse.core.security.SecureStoreException
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.TimeoutCancellationException

/**
 * Wording for a restore that failed without invalidating the stored session.
 *
 * Every non-Keystore failure used to read "网络暂不可用". When the account service itself is down,
 * or a Cloudflare edge in front of it answers 530, or the request times out, that copy sends
 * the user off to toggle Wi-Fi while nothing on the phone is wrong. Name the layer that failed.
 */
internal fun restoreFailureMessage(error: Throwable): String =
    when {
        error is SecureStoreException -> "本机登录信息暂时无法读取或保存，请重试。"
        error is AccountApiException ->
            if (error.status.value >= 500) {
                "账号服务暂时不可用（HTTP ${error.status.value}），本机登录信息仍已安全保留。"
            } else {
                "账号服务返回异常（HTTP ${error.status.value}），本机登录信息仍已安全保留。"
            }
        error.isRestoreTimeout() -> "账号服务响应超时，本机登录信息仍已安全保留。"
        else -> "网络暂不可用，本机登录信息仍已安全保留。"
    }

/** Compact, token-free classification for the diagnostic log. */
internal fun restoreFailureReason(error: Throwable): String =
    when {
        error is SecureStoreCorruptedException -> "secure_store_corrupted"
        error is SecureStoreException -> "secure_store"
        error is AccountApiException -> "http_${error.status.value}:${error.code}"
        error.isRestoreTimeout() -> "timeout"
        else -> "network:${error::class.simpleName ?: "unknown"}"
    }

private fun Throwable.isRestoreTimeout(): Boolean =
    this is TimeoutCancellationException ||
        this is HttpRequestTimeoutException ||
        this is ConnectTimeoutException ||
        this is SocketTimeoutException
