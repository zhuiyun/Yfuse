package com.yfuse.core.account

import com.yfuse.core.security.AesGcmPayload
import com.yfuse.core.security.RecoveryKeyEnvelope
import com.yfuse.core.security.base64UrlToBytes

internal const val KEY_VERSION = 1
internal const val MAX_KEY_VERSION = 1_000_000
private const val SYNC_SCHEMA_VERSION = 1
internal const val WRAP_VERSION = RecoveryKeyEnvelope.CURRENT_VERSION
internal const val WRAP_KDF = "PBKDF2-HMAC-SHA256"

internal fun EncryptedSyncPayload.toRecoveryEnvelope(): RecoveryKeyEnvelope {
    requireSupportedMetadata()
    require(keyVersion == KEY_VERSION) { "暂不支持这个加密数据版本" }
    val version = requireNotNull(wrapVersion) { "云端缺少密钥恢复版本" }
    val kdf = requireNotNull(wrapKdf) { "云端缺少密钥恢复算法" }
    val iterations = requireNotNull(wrapIterations) { "云端缺少密钥恢复参数" }
    require(version == WRAP_VERSION && kdf == WRAP_KDF) { "暂不支持这个密钥恢复版本" }
    val salt = requireNotNull(wrapSalt) { "云端缺少密钥恢复信息" }.base64UrlToBytes()
    val nonce = requireNotNull(wrapNonce) { "云端缺少密钥恢复信息" }.base64UrlToBytes()
    val wrapped =
        requireNotNull(wrappedVaultKey) { "云端缺少密钥恢复信息" }
            .base64UrlToBytes()
    return RecoveryKeyEnvelope(
        version = version,
        salt = salt,
        iterations = iterations,
        wrappedKey = AesGcmPayload(nonce, wrapped),
    )
}

internal fun EncryptedSyncPayload.requireSupportedMetadata() {
    require(
        schemaVersion == SYNC_SCHEMA_VERSION &&
            algorithm == "AES-256-GCM" &&
            keyVersion in KEY_VERSION..MAX_KEY_VERSION,
    ) { "暂不支持这个加密数据版本" }
}

internal fun EncryptedSyncPayload.recoveryAad(userId: String): ByteArray =
    recoveryAad(
        userId = userId,
        keyVersion = keyVersion,
        wrapVersion = requireNotNull(wrapVersion) { "云端缺少密钥恢复版本" },
        wrapKdf = requireNotNull(wrapKdf) { "云端缺少密钥恢复算法" },
        wrapIterations = requireNotNull(wrapIterations) { "云端缺少密钥恢复参数" },
    )

internal fun syncAad(
    userId: String,
    version: Long,
    keyVersion: Int,
): ByteArray = "yfuse-sync:v$SYNC_SCHEMA_VERSION:$userId:$version:$keyVersion".encodeToByteArray()

internal fun recoveryAad(
    userId: String,
    keyVersion: Int,
    wrapVersion: Int,
    wrapKdf: String,
    wrapIterations: Int,
): ByteArray =
    "yfuse-vault-key:v1:$userId:$keyVersion:$wrapVersion:$wrapKdf:$wrapIterations"
        .encodeToByteArray()
