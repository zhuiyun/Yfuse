package com.yfuse.macos

import com.yfuse.backend.BackendAccess
import com.yfuse.core.account.ACCOUNT_BASE_URL
import com.yfuse.core.account.AccountApi
import com.yfuse.core.account.AccountApiException
import com.yfuse.core.account.AccountDeviceSession
import com.yfuse.core.account.AccountUser
import com.yfuse.core.account.AuthResponse
import com.yfuse.core.account.EncryptedSyncPayload
import com.yfuse.core.account.PreloginResponse
import com.yfuse.core.account.RegisterRequestV2
import com.yfuse.core.account.SyncResponse
import com.yfuse.core.account.VaultEnvelope
import com.yfuse.core.account.createBackendAccountClient
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.model.SavedServer
import com.yfuse.core.model.ServersData
import com.yfuse.core.personal.DEFAULT_PERSONAL_PROFILE
import com.yfuse.core.personal.PersonalCollection
import com.yfuse.core.personal.PersonalEntry
import com.yfuse.core.personal.PersonalMediaRef
import com.yfuse.core.personal.PersonalSnapshot
import com.yfuse.core.personal.PersonalStamp
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal data class MacAccountSession(
    val user: AccountUser,
    val accessToken: String,
    val accessExpiresAtEpochMs: Long,
    val refreshExpiresAtEpochMs: Long,
)

internal sealed interface MacAccountState {
    data object SignedOut : MacAccountState

    data object Restoring : MacAccountState

    data class RestoreFailed(
        val message: String,
    ) : MacAccountState

    data class SignedIn(
        val session: MacAccountSession,
        val syncVersion: Long = 0,
        val cloudHasData: Boolean = false,
        val syncing: Boolean = false,
        val lastSyncedAtEpochMs: Long? = null,
        val message: String? = null,
    ) : MacAccountState
}

internal data class CloudRestoreOutcome(
    val snapshot: MacAppSnapshot,
    val version: Long,
    val importedServers: Int,
    val skippedNonEmbyServers: Int,
)

internal data class MacAesGcmPayload(
    val nonce: ByteArray,
    val ciphertext: ByteArray,
)

internal data class MacRecoveryEnvelope(
    val version: Int,
    val salt: ByteArray,
    val iterations: Int,
    val wrappedKey: MacAesGcmPayload,
)

internal class MacAccountKeys(
    val authKey: ByteArray,
    val wrapKey: ByteArray,
) {
    fun wipe() {
        authKey.fill(0)
        wrapKey.fill(0)
    }
}

/**
 * Pure-JVM cryptographic primitives matching Android's `VaultCrypto.kt` and `SyncDocumentCodec.kt`
 * byte-for-byte so macOS and Android share the exact same end-to-end encrypted Yfuse cloud vault.
 */
internal object MacVaultCrypto {
    const val AES_KEY_SIZE_BYTES = 32
    const val GCM_NONCE_SIZE_BYTES = 12
    const val GCM_TAG_SIZE_BYTES = 16
    const val RECOVERY_SALT_SIZE_BYTES = 16
    const val DEFAULT_PBKDF2_ITERATIONS = 600_000
    const val MIN_PBKDF2_ITERATIONS = 100_000
    const val MAX_PBKDF2_ITERATIONS = 2_000_000
    const val MAX_SYNC_CIPHERTEXT_BYTES = 256 * 1024
    const val MAX_SYNC_PLAINTEXT_BYTES = MAX_SYNC_CIPHERTEXT_BYTES - GCM_TAG_SIZE_BYTES
    const val MAX_SYNC_DOCUMENT_BYTES = 8 * 1024 * 1024

    private const val HMAC_BLOCK_SIZE_BYTES = 64
    private const val SHA256_SIZE_BYTES = 32
    private val RECOVERY_AAD_PREFIX = "yfuse-recovery-key-v1".encodeToByteArray()
    private val ACCOUNT_AUTH_INFO = "yfuse-auth-v2".encodeToByteArray()
    private val ACCOUNT_WRAP_INFO = "yfuse-wrap-v2".encodeToByteArray()
    private val secureRandom = SecureRandom()

    fun randomBytes(size: Int): ByteArray = ByteArray(size).also(secureRandom::nextBytes)

    fun generateVaultKey(): ByteArray = randomBytes(AES_KEY_SIZE_BYTES)

    fun sha256(value: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(value)

    fun toBase64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun fromBase64Url(value: String): ByteArray = Base64.getUrlDecoder().decode(value)

    fun encrypt(
        key: ByteArray,
        plaintext: ByteArray,
        aad: ByteArray = byteArrayOf(),
    ): MacAesGcmPayload {
        require(key.size == AES_KEY_SIZE_BYTES) { "AES-256 key must be 32 bytes" }
        val nonce = randomBytes(GCM_NONCE_SIZE_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_SIZE_BYTES * 8, nonce))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        return MacAesGcmPayload(nonce, cipher.doFinal(plaintext))
    }

    fun decrypt(
        key: ByteArray,
        payload: MacAesGcmPayload,
        aad: ByteArray = byteArrayOf(),
    ): ByteArray {
        require(key.size == AES_KEY_SIZE_BYTES) { "AES-256 key must be 32 bytes" }
        require(payload.nonce.size == GCM_NONCE_SIZE_BYTES) { "Invalid GCM nonce length" }
        require(payload.ciphertext.size >= GCM_TAG_SIZE_BYTES) { "Invalid GCM ciphertext length" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(GCM_TAG_SIZE_BYTES * 8, payload.nonce),
        )
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        return cipher.doFinal(payload.ciphertext)
    }

    fun pbkdf2HmacSha256(
        passphrase: CharArray,
        salt: ByteArray,
        iterations: Int,
    ): ByteArray {
        require(passphrase.isNotEmpty()) { "密码不能为空" }
        require(salt.size in 16..64) { "盐长度无效" }
        require(iterations in MIN_PBKDF2_ITERATIONS..MAX_PBKDF2_ITERATIONS) { "KDF 迭代参数无效" }
        val spec = PBEKeySpec(passphrase, salt, iterations, AES_KEY_SIZE_BYTES * 8)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun hmacSha256(
        key: ByteArray,
        message: ByteArray,
    ): ByteArray {
        val block = if (key.size > HMAC_BLOCK_SIZE_BYTES) sha256(key) else key.copyOf()
        val padded = block.copyOf(HMAC_BLOCK_SIZE_BYTES)
        val innerPad = ByteArray(HMAC_BLOCK_SIZE_BYTES) { (padded[it].toInt() xor 0x36).toByte() }
        val outerPad = ByteArray(HMAC_BLOCK_SIZE_BYTES) { (padded[it].toInt() xor 0x5c).toByte() }
        val inner = sha256(innerPad + message)
        return try {
            sha256(outerPad + inner)
        } finally {
            block.fill(0)
            padded.fill(0)
            innerPad.fill(0)
            outerPad.fill(0)
            inner.fill(0)
        }
    }

    fun hkdfExpandSha256(
        prk: ByteArray,
        info: ByteArray,
        length: Int,
    ): ByteArray {
        require(length in 1..255 * SHA256_SIZE_BYTES)
        val output = ByteArray(length)
        var previous = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val block = hmacSha256(prk, previous + info + byteArrayOf(counter.toByte()))
            previous.fill(0)
            block.copyInto(output, offset, 0, minOf(block.size, length - offset))
            offset += block.size
            previous = block
            counter++
        }
        previous.fill(0)
        return output
    }

    fun deriveAccountKeys(
        password: CharArray,
        salt: ByteArray,
        iterations: Int,
    ): MacAccountKeys {
        val master = pbkdf2HmacSha256(password, salt, iterations)
        return try {
            MacAccountKeys(
                authKey = hkdfExpandSha256(master, ACCOUNT_AUTH_INFO, AES_KEY_SIZE_BYTES),
                wrapKey = hkdfExpandSha256(master, ACCOUNT_WRAP_INFO, AES_KEY_SIZE_BYTES),
            )
        } finally {
            master.fill(0)
        }
    }

    fun wrapAccountVaultKey(
        vaultKey: ByteArray,
        wrapKey: ByteArray,
        keyVersion: Int,
    ): MacAesGcmPayload = encrypt(wrapKey, vaultKey, "yfuse-vault:v2:$keyVersion".encodeToByteArray())

    fun unwrapAccountVaultKey(
        wrapped: MacAesGcmPayload,
        wrapKey: ByteArray,
        keyVersion: Int,
    ): ByteArray = decrypt(wrapKey, wrapped, "yfuse-vault:v2:$keyVersion".encodeToByteArray())

    fun wrapVaultKeyLegacy(
        vaultKey: ByteArray,
        passphrase: CharArray,
        callerAad: ByteArray,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS,
    ): MacRecoveryEnvelope {
        val salt = randomBytes(RECOVERY_SALT_SIZE_BYTES)
        val wrappingKey = pbkdf2HmacSha256(passphrase, salt, iterations)
        return try {
            MacRecoveryEnvelope(
                version = 1,
                salt = salt,
                iterations = iterations,
                wrappedKey = encrypt(wrappingKey, vaultKey, recoveryAad(1, salt, iterations, callerAad)),
            )
        } finally {
            wrappingKey.fill(0)
        }
    }

    fun unwrapVaultKeyLegacy(
        envelope: MacRecoveryEnvelope,
        passphrase: CharArray,
        callerAad: ByteArray,
    ): ByteArray {
        val wrappingKey = pbkdf2HmacSha256(passphrase, envelope.salt, envelope.iterations)
        return try {
            decrypt(
                wrappingKey,
                envelope.wrappedKey,
                recoveryAad(envelope.version, envelope.salt, envelope.iterations, callerAad),
            )
        } finally {
            wrappingKey.fill(0)
        }
    }

    fun recoveryAad(
        version: Int,
        salt: ByteArray,
        iterations: Int,
        callerAad: ByteArray,
    ): ByteArray {
        val result = ByteArray(RECOVERY_AAD_PREFIX.size + 1 + Int.SIZE_BYTES + 1 + salt.size + callerAad.size)
        var offset = 0
        RECOVERY_AAD_PREFIX.copyInto(result, destinationOffset = offset)
        offset += RECOVERY_AAD_PREFIX.size
        result[offset++] = version.toByte()
        result[offset++] = (iterations ushr 24).toByte()
        result[offset++] = (iterations ushr 16).toByte()
        result[offset++] = (iterations ushr 8).toByte()
        result[offset++] = iterations.toByte()
        result[offset++] = salt.size.toByte()
        salt.copyInto(result, destinationOffset = offset)
        offset += salt.size
        callerAad.copyInto(result, destinationOffset = offset)
        return result
    }

    fun encodeSyncDocument(document: String): ByteArray? {
        val plain = document.encodeToByteArray()
        if (plain.size <= MAX_SYNC_PLAINTEXT_BYTES) return plain
        return try {
            if (plain.size > MAX_SYNC_DOCUMENT_BYTES) return null
            val compressed =
                ByteArrayOutputStream().use { out ->
                    object : GZIPOutputStream(out) {
                        init {
                            def.setLevel(Deflater.BEST_COMPRESSION)
                        }
                    }.use { it.write(plain) }
                    out.toByteArray()
                }
            compressed.takeIf { it.size <= MAX_SYNC_PLAINTEXT_BYTES }
        } finally {
            plain.fill(0)
        }
    }

    fun decodeSyncDocument(plaintext: ByteArray): String {
        require(plaintext.size <= MAX_SYNC_PLAINTEXT_BYTES) { "云端同步数据过大" }
        if (plaintext.size < 2 || plaintext[0] != 0x1f.toByte() || plaintext[1] != 0x8b.toByte()) {
            return plaintext.decodeToString()
        }
        val decoded =
            try {
                GZIPInputStream(ByteArrayInputStream(plaintext)).use { stream ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = stream.read(buf)
                        if (read < 0) break
                        require(out.size() <= MAX_SYNC_DOCUMENT_BYTES - read) { "云端同步数据过大" }
                        out.write(buf, 0, read)
                    }
                    out.toByteArray()
                }
            } catch (error: IOException) {
                throw IllegalArgumentException("云端同步数据已损坏", error)
            }
        return try {
            decoded.decodeToString()
        } finally {
            decoded.fill(0)
        }
    }
}

internal class MacAccountService(
    private val vault: Vault,
    engine: HttpClientEngine = OkHttp.create(),
    baseUrl: String = ACCOUNT_BASE_URL,
    private val backendAccess: BackendAccess = BackendAccess.Default,
    private val nowEpochMs: () -> Long = { System.currentTimeMillis() },
    private val deviceNameProvider: () -> String = { "Mac (${System.getProperty("os.arch").orEmpty()})" },
    private val pbkdf2Iterations: Int = MacVaultCrypto.DEFAULT_PBKDF2_ITERATIONS,
) : AutoCloseable {
    private val client: HttpClient = createBackendAccountClient(engine, backendAccess)
    private val api = AccountApi(client, baseUrl, backendAccess)
    private val mutex = Mutex()
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    var state: MacAccountState = MacAccountState.SignedOut
        private set

    private fun deviceLabel(): String = deviceNameProvider().trim().ifBlank { "Mac" }.take(64)

    suspend fun restore(): MacAccountState =
        mutex.withLock {
            val refreshToken =
                withContext(Dispatchers.IO) { vault.read(KEY_REFRESH_TOKEN) }?.takeIf(String::isNotBlank)
                    ?: run {
                        state = MacAccountState.SignedOut
                        return@withLock state
                    }
            state = MacAccountState.Restoring
            try {
                val auth = api.refresh(refreshToken, deviceLabel())
                acceptAuth(auth)
                val remote = authorized { api.getSync(it) }
                val signedIn = requireSignedIn()
                state =
                    signedIn.copy(
                        syncVersion = remote.version,
                        cloudHasData = remote.payload != null,
                        lastSyncedAtEpochMs = remote.updatedAtEpochMs,
                        message = null,
                    )
            } catch (error: CancellationException) {
                throw error
            } catch (error: AccountApiException) {
                if (error.status == HttpStatusCode.Unauthorized) {
                    withContext(Dispatchers.IO) { clearAccountSecrets() }
                    state = MacAccountState.SignedOut
                } else {
                    state = MacAccountState.RestoreFailed(friendlyError(error))
                }
            } catch (error: Throwable) {
                state = MacAccountState.RestoreFailed(friendlyError(error))
            }
            state
        }

    suspend fun register(
        username: String,
        password: CharArray,
        nickname: String? = null,
        avatarId: Int = 0,
        inviteCode: String? = null,
    ): MacAccountState.SignedIn =
        try {
            mutex.withLock {
                validateCredentials(username, password)
                val name = username.trim()
                val nick = nickname?.trim()?.takeIf(String::isNotEmpty)
                val invite = inviteCode?.trim()?.takeIf(String::isNotEmpty)
                val prelogin = api.prelogin(name)
                if (prelogin == null) {
                    requirePasswordMayBeSent(name)
                    val auth = api.register(name, password.concatToString(), nick, avatarId, invite, deviceLabel())
                    acceptAuth(auth)
                    initializeEmptyVaultLegacy(auth.user.id, password)
                } else {
                    val salt = MacVaultCrypto.randomBytes(ACCOUNT_KDF_SALT_BYTES)
                    val keys = withContext(Dispatchers.Default) {
                        MacVaultCrypto.deriveAccountKeys(password, salt, pbkdf2Iterations)
                    }
                    val vaultKey = MacVaultCrypto.generateVaultKey()
                    try {
                        val wrapped = MacVaultCrypto.wrapAccountVaultKey(vaultKey, keys.wrapKey, FIRST_KEY_VERSION)
                        val auth =
                            api.registerV2(
                                RegisterRequestV2(
                                    username = name,
                                    authKey = MacVaultCrypto.toBase64Url(keys.authKey),
                                    kdfSalt = MacVaultCrypto.toBase64Url(salt),
                                    kdfIterations = pbkdf2Iterations,
                                    vault =
                                        VaultEnvelope(
                                            keyVersion = FIRST_KEY_VERSION,
                                            wrapVersion = ACCOUNT_VAULT_WRAP_VERSION,
                                            nonce = MacVaultCrypto.toBase64Url(wrapped.nonce),
                                            wrappedKey = MacVaultCrypto.toBase64Url(wrapped.ciphertext),
                                        ),
                                    nickname = nick,
                                    avatarId = avatarId,
                                    inviteCode = invite,
                                    deviceName = deviceLabel(),
                                ),
                            )
                        acceptAuth(auth)
                        withContext(Dispatchers.IO) {
                            storeDerivedVault(auth.user.id, vaultKey, FIRST_KEY_VERSION)
                            rememberDerivedKey(name)
                        }
                    } finally {
                        keys.wipe()
                        vaultKey.fill(0)
                    }
                }
                val signedIn =
                    requireSignedIn().copy(
                        syncVersion = 0,
                        cloudHasData = false,
                        message = "账号已创建，可手动上传或同步本机数据",
                    )
                state = signedIn
                signedIn
            }
        } finally {
            password.fill('\u0000')
        }

    suspend fun login(
        username: String,
        password: CharArray,
    ): MacAccountState.SignedIn =
        try {
            mutex.withLock {
                validateCredentials(username, password)
                val name = username.trim()
                val prelogin = api.prelogin(name)
                if (prelogin != null && prelogin.authProtocol == ACCOUNT_PROTOCOL_DERIVED_KEY) {
                    loginProtocol2(name, password, prelogin)
                } else {
                    requirePasswordMayBeSent(name)
                    loginProtocol1(name, password)
                }
                requireSignedIn()
            }
        } finally {
            password.fill('\u0000')
        }

    private suspend fun loginProtocol2(
        name: String,
        password: CharArray,
        prelogin: PreloginResponse,
    ) {
        require(prelogin.kdf == ACCOUNT_KDF) { "账号服务要求的密钥算法不受支持，请更新 Yfuse" }
        val rounds = requireNotNull(prelogin.kdfIterations) { "账号服务没有返回密钥参数" }
        require(rounds in MacVaultCrypto.MIN_PBKDF2_ITERATIONS..MacVaultCrypto.MAX_PBKDF2_ITERATIONS) {
            "账号服务返回的密钥参数不安全，已停止登录"
        }
        val salt = MacVaultCrypto.fromBase64Url(requireNotNull(prelogin.kdfSalt) { "账号服务没有返回密钥参数" })
        require(salt.size == ACCOUNT_KDF_SALT_BYTES) { "账号服务返回的密钥参数无效" }
        val keys = withContext(Dispatchers.Default) { MacVaultCrypto.deriveAccountKeys(password, salt, rounds) }
        try {
            val auth = api.loginV2(name, MacVaultCrypto.toBase64Url(keys.authKey), deviceLabel())
            val envelope = requireNotNull(auth.vault) { "账号服务没有返回加密密钥库，请稍后重试" }
            val vaultKey =
                withContext(Dispatchers.Default) {
                    MacVaultCrypto.unwrapAccountVaultKey(
                        MacAesGcmPayload(
                            MacVaultCrypto.fromBase64Url(envelope.nonce),
                            MacVaultCrypto.fromBase64Url(envelope.wrappedKey),
                        ),
                        keys.wrapKey,
                        envelope.keyVersion,
                    )
                }
            try {
                acceptAuth(auth)
                withContext(Dispatchers.IO) {
                    storeDerivedVault(auth.user.id, vaultKey, envelope.keyVersion)
                    rememberDerivedKey(name)
                }
            } finally {
                vaultKey.fill(0)
            }
        } finally {
            keys.wipe()
        }
        val remote = authorized { api.getSync(it) }
        state =
            requireSignedIn().copy(
                syncVersion = remote.version,
                cloudHasData = remote.payload != null,
                lastSyncedAtEpochMs = remote.updatedAtEpochMs,
                message =
                    if (remote.payload == null) {
                        "账号已登录，云端暂无数据，可手动上传"
                    } else {
                        "云端版本 ${remote.version} 已就绪，点“恢复云端”同步手机端服务器与片单"
                    },
            )
    }

    private suspend fun loginProtocol1(
        name: String,
        password: CharArray,
    ) {
        val auth = api.login(name, password.concatToString(), deviceLabel())
        acceptAuth(auth)
        val remote = authorized { api.getSync(it) }
        val payload = remote.payload
        if (payload == null) {
            initializeEmptyVaultLegacy(auth.user.id, password)
            state =
                requireSignedIn().copy(
                    syncVersion = remote.version,
                    cloudHasData = false,
                    message = "账号已登录，云端暂无数据，可手动上传",
                )
        } else {
            require(remote.version > 0L) { "云端同步版本无效" }
            val recovery = payload.toRecoveryEnvelope()
            val vaultKey =
                withContext(Dispatchers.Default) {
                    MacVaultCrypto.unwrapVaultKeyLegacy(recovery, password, payload.recoveryAad(auth.user.id))
                }
            try {
                withContext(Dispatchers.IO) { storeLegacyVault(auth.user.id, vaultKey, recovery) }
            } finally {
                vaultKey.fill(0)
            }
            state =
                requireSignedIn().copy(
                    syncVersion = remote.version,
                    cloudHasData = true,
                    lastSyncedAtEpochMs = remote.updatedAtEpochMs,
                    message = "云端版本 ${remote.version} 已就绪，点“恢复云端”同步手机端服务器与片单",
                )
        }
    }

    suspend fun refreshSyncStatus(): MacAccountState.SignedIn =
        mutex.withLock {
            val remote = authorized { api.getSync(it) }
            val next =
                requireSignedIn().copy(
                    syncVersion = remote.version,
                    cloudHasData = remote.payload != null,
                    lastSyncedAtEpochMs = remote.updatedAtEpochMs,
                )
            state = next
            next
        }

    /** Refresh only matching server sessions, never switch accounts or restore unrelated preferences. */
    suspend fun serverSessions(): List<SavedServer> =
        mutex.withLock {
            val signedIn = requireSignedIn()
            val remote = authorized { api.getSync(it) }
            val payload = remote.payload ?: error("云端暂无已保存的服务器")
            val key = withContext(Dispatchers.IO) { requireVaultKey(signedIn.session.user.id) }
            try {
                val fields = decryptCloudFields(signedIn.session.user.id, remote, payload, key)
                decodeServers(fields)?.servers.orEmpty()
            } finally {
                key.fill(0)
            }
        }

    private fun decodeServers(fields: JsonObject?): ServersData? {
        val raw = fields?.get("servers") ?: return null
        return try {
            json.decodeFromJsonElement(ServersData.serializer(), raw).also { data ->
                require(data.servers.all { it.id.isNotBlank() } && data.servers.distinctBy { it.id }.size == data.servers.size)
            }
        } catch (_: IllegalArgumentException) {
            error("云端服务器资料不完整，已保留原有资料")
        }
    }

    suspend fun restoreFromCloud(
        current: MacAppSnapshot,
        verified: Set<String> = emptySet(),
    ): CloudRestoreOutcome =
        mutex.withLock {
            val signedIn = requireSignedIn()
            val remote = authorized { api.getSync(it) }
            val payload = remote.payload ?: error("服务器暂无同步数据")
            val vaultKey = withContext(Dispatchers.IO) { requireVaultKey(signedIn.session.user.id) }
            try {
                val fields = decryptCloudFields(signedIn.session.user.id, remote, payload, vaultKey)
                val outcome = withContext(Dispatchers.IO) {
                    applyCloudFieldsToMacSnapshot(current, fields, remote.version, verified)
                }
                state =
                    requireSignedIn().copy(
                        syncVersion = remote.version,
                        cloudHasData = true,
                        syncing = false,
                        lastSyncedAtEpochMs = remote.updatedAtEpochMs ?: nowEpochMs(),
                        message =
                            buildString {
                                append("已从云端版本 ${remote.version} 恢复")
                                if (outcome.importedServers > 0) append("（${outcome.importedServers} 台服务器）")
                                if (outcome.skippedNonEmbyServers > 0) {
                                    append(" · 保留了 ${outcome.skippedNonEmbyServers} 台非 Emby/Jellyfin 服务器")
                                }
                            },
                    )
                outcome
            } finally {
                vaultKey.fill(0)
            }
        }

    suspend fun uploadToCloud(current: MacAppSnapshot): MacAccountState.SignedIn =
        mutex.withLock {
            val signedIn = requireSignedIn()
            val remote = authorized { api.getSync(it) }
            val vaultKey = withContext(Dispatchers.IO) { requireVaultKey(signedIn.session.user.id) }
            try {
                val existingFields =
                    remote.payload?.let { payload ->
                        decryptCloudFields(signedIn.session.user.id, remote, payload, vaultKey)
                    }
                val formatLevel = existingFields?.get("formatLevel")?.jsonPrimitive?.intOrNull ?: 0
                require(formatLevel <= CURRENT_FORMAT_LEVEL) { "云端数据由更新版本的应用写入，请先更新本机应用再同步" }

                val mergedDoc = buildCloudDocumentFromMacSnapshot(current, existingFields)
                val nextVersion = remote.version + 1
                val keyVersion = withContext(Dispatchers.IO) { localKeyVersion() }
                val derived = withContext(Dispatchers.IO) { usesDerivedKeys() }
                val recovery =
                    if (derived) {
                        null
                    } else {
                        withContext(Dispatchers.IO) { readStoredLegacyWrap() }
                            ?: remote.payload?.let { runCatching { it.toRecoveryEnvelope() }.getOrNull() }
                    }
                require(derived || recovery != null || remote.payload?.keyVersion == KEY_VERSION) {
                    "本机缺少同步密钥信息，请重新登录后再上传"
                }

                val encrypted =
                    withContext(Dispatchers.Default) {
                        val plain =
                            requireNotNull(MacVaultCrypto.encodeSyncDocument(mergedDoc)) {
                                "同步数据压缩后仍超出云端 ${MacVaultCrypto.MAX_SYNC_CIPHERTEXT_BYTES / 1024} KB 上限"
                            }
                        try {
                            MacVaultCrypto.encrypt(
                                key = vaultKey,
                                plaintext = plain,
                                aad = syncAad(signedIn.session.user.id, nextVersion, keyVersion),
                            )
                        } finally {
                            plain.fill(0)
                        }
                    }
                val payload =
                    EncryptedSyncPayload(
                        keyVersion = keyVersion,
                        nonce = MacVaultCrypto.toBase64Url(encrypted.nonce),
                        ciphertext = MacVaultCrypto.toBase64Url(encrypted.ciphertext),
                        wrappedVaultKey = recovery?.let { MacVaultCrypto.toBase64Url(it.wrappedKey.ciphertext) },
                        wrapSalt = recovery?.let { MacVaultCrypto.toBase64Url(it.salt) },
                        wrapNonce = recovery?.let { MacVaultCrypto.toBase64Url(it.wrappedKey.nonce) },
                        wrapVersion = recovery?.version,
                        wrapKdf = recovery?.let { ACCOUNT_KDF },
                        wrapIterations = recovery?.iterations,
                    )
                val response = authorized { api.putSync(it, remote.version, payload) }
                val next =
                    requireSignedIn().copy(
                        syncVersion = response.version,
                        cloudHasData = true,
                        syncing = false,
                        lastSyncedAtEpochMs = response.updatedAtEpochMs ?: nowEpochMs(),
                        message = "已加密上传至云端（版本 ${response.version}）",
                    )
                state = next
                next
            } finally {
                vaultKey.fill(0)
            }
        }

    suspend fun clearCloudSync(): MacAccountState.SignedIn =
        mutex.withLock {
            val cleared = authorized { api.clearSync(it) }
            val next =
                requireSignedIn().copy(
                    syncVersion = cleared.version,
                    cloudHasData = false,
                    syncing = false,
                    lastSyncedAtEpochMs = null,
                    message = "云端同步数据已清空，本机数据保留",
                )
            state = next
            next
        }

    suspend fun updateProfile(
        nickname: String,
        avatarId: Int,
    ): MacAccountState.SignedIn =
        mutex.withLock {
            val clean = nickname.trim()
            require(clean.isNotEmpty() && clean.length <= 24) { "昵称需为 1–24 个字符" }
            val updated = authorized { api.updateProfile(it, clean, avatarId) }
            val current = requireSignedIn()
            val next =
                current.copy(
                    session = current.session.copy(user = updated),
                    message = "账号资料已保存",
                )
            state = next
            next
        }

    suspend fun sessions(): List<AccountDeviceSession> =
        mutex.withLock {
            authorized { api.sessions(it) }
        }

    suspend fun revokeSession(sessionId: String) =
        mutex.withLock {
            authorized { api.revokeSession(it, sessionId) }
        }

    suspend fun revokeOtherSessions() =
        mutex.withLock {
            authorized { api.revokeOtherSessions(it) }
        }

    suspend fun logout() =
        mutex.withLock {
            val token = (state as? MacAccountState.SignedIn)?.session?.accessToken
            if (token != null) {
                runCatching { api.logout(token) }
            }
            withContext(Dispatchers.IO) { clearAccountSecrets() }
            state = MacAccountState.SignedOut
        }

    private suspend fun decryptCloudFields(
        userId: String,
        remote: SyncResponse,
        payload: EncryptedSyncPayload,
        vaultKey: ByteArray,
    ): JsonObject {
        require(
            payload.schemaVersion == SYNC_SCHEMA_VERSION &&
                payload.algorithm == "AES-256-GCM" &&
                payload.keyVersion in KEY_VERSION..MAX_KEY_VERSION,
        ) { "暂不支持这个加密数据版本" }
        val localKv = withContext(Dispatchers.IO) { localKeyVersion() }
        require(payload.keyVersion == localKv) { "云端数据已换用新的加密密钥，请退出后重新登录" }
        val plaintext =
            withContext(Dispatchers.Default) {
                MacVaultCrypto.decrypt(
                    key = vaultKey,
                    payload =
                        MacAesGcmPayload(
                            MacVaultCrypto.fromBase64Url(payload.nonce),
                            MacVaultCrypto.fromBase64Url(payload.ciphertext),
                        ),
                    aad = syncAad(userId, remote.version, payload.keyVersion),
                )
            }
        return try {
            val text = MacVaultCrypto.decodeSyncDocument(plaintext)
            val fields = json.parseToJsonElement(text).jsonObject
            val schema = fields["schemaVersion"]?.jsonPrimitive?.intOrNull ?: SYNC_SCHEMA_VERSION
            require(schema == SYNC_SCHEMA_VERSION) { "暂不支持这个同步数据版本" }
            fields
        } finally {
            plaintext.fill(0)
        }
    }

    internal fun applyCloudFieldsToMacSnapshot(
        current: MacAppSnapshot,
        fields: JsonObject,
        version: Long,
        verified: Set<String> = emptySet(),
    ): CloudRestoreOutcome {
        val serversData = decodeServers(fields) ?: ServersData()
        val existingById = current.servers.associateBy { it.id }
        val supportedServers =
            serversData.servers.filter { it.kind == MediaServerKind.Emby || it.kind == MediaServerKind.Jellyfin }
        val skipped = serversData.servers.size - supportedServers.size
        val mappedServers =
            supportedServers.map { saved ->
                val existing = existingById[saved.id]
                // Servers can have platform-specific IDs. Only a unique match on all three
                // identity fields may lend its session. Never reuse a token after an address edit.
                val prior = if (existing != null) existing.takeIf { it.matchesSession(saved) }
                    else current.servers.singleOrNull { it.matchesSession(saved) }
                val token = saved.accessToken.trim()
                // Preserve an unopened local item on a normal restore. If this explicit restore
                // changes its ID and the cloud has no replacement, migrate the exact match
                // before the old ID can be removed. A denied read aborts the restore.
                val pending = prior?.accessPending == true && prior.id == saved.id
                val migrated = if (prior?.accessPending == true && prior.id != saved.id && token.isBlank()) {
                    vault.read("server:${prior.id}").orEmpty()
                } else null
                require(existing == null || prior != null || token.isNotBlank()) {
                    "云端地址或账号已更改且缺少授权，已保留本机资料"
                }
                MacServerConfig(
                    id = saved.id,
                    name = saved.serverName.ifBlank { saved.baseUrl },
                    baseUrl = MacEmbyClient.normalizeBaseUrl(saved.baseUrl),
                    username = saved.userName,
                    userId = saved.userId.requireId(),
                    accessPending = pending,
                    accessToken = if (pending) "" else migrated ?: prior?.accessToken?.takeIf {
                        it.isNotBlank() && (prior.id in verified || token.isBlank())
                    } ?: token,
                    serverKind = saved.kind.name,
                    iconEmoji = saved.iconEmoji,
                    iconTint = saved.iconTint,
                    note = saved.note,
                    aggregateEnabled = saved.aggregateEnabled,
                    routes = saved.routes,
                    movies = prior?.movies,
                    series = prior?.series,
                    deviceId = prior?.deviceId?.ifBlank { current.deviceId } ?: current.deviceId,
                )
            }
        // A partial cloud restore must not remove local-only connections or leave their
        // watch history pointing at the old ID. Exact endpoint matches keep the cloud ID.
        val byId = mappedServers.associateBy { it.id }
        val aliases = current.servers.filterNot { it.id in byId }.mapNotNull { local ->
            val saved = supportedServers.singleOrNull { local.matchesSession(it) } ?: return@mapNotNull null
            if (current.servers.count { it.matchesSession(saved) } != 1) return@mapNotNull null
            local.id to saved.id
        }.toMap()
        val restoredServers = mappedServers + current.servers.filterNot { it.id in byId || it.id in aliases }
        val local = current.remapServers(aliases)
        val nextActiveId =
            serversData.defaultServerId?.takeIf { id -> restoredServers.any { it.id == id } }
                ?: local.activeServerId?.takeIf { id -> restoredServers.any { it.id == id } }
                ?: restoredServers.firstOrNull()?.id

        val appearanceObj = fields["appearance"] as? JsonObject
        val nextAppearance =
            if (appearanceObj != null) {
                current.appearance.copy(
                    theme = appearanceObj["themeMode"]?.jsonPrimitive?.contentOrNull ?: current.appearance.theme,
                    reduceTransparency =
                        appearanceObj["reduceTransparency"]?.jsonPrimitive?.booleanOrNull
                            ?: current.appearance.reduceTransparency,
                    largeText =
                        appearanceObj["largeText"]?.jsonPrimitive?.booleanOrNull ?: current.appearance.largeText,
                    reduceMotion =
                        appearanceObj["reduceMotion"]?.jsonPrimitive?.booleanOrNull ?: current.appearance.reduceMotion,
                )
            } else {
                current.appearance
            }

        val personalSnapshot =
            fields["personal"]?.let {
                runCatching { json.decodeFromJsonElement(PersonalSnapshot.serializer(), it) }.getOrNull()
            }
        var nextFavorites = local.favorites
        var nextWatchlist = local.watchlist
        var nextHistory = local.history
        if (personalSnapshot != null) {
            val activeEntries = personalSnapshot.entries.filter { it.profileId == DEFAULT_PERSONAL_PROFILE && !it.deleted }
            val importedFavs =
                activeEntries
                    .filter { it.collection == PersonalCollection.Favorite }
                    .mapNotNull { it.toMacMediaItem(nextActiveId) }
            val importedWatch =
                activeEntries
                    .filter { it.collection == PersonalCollection.WatchLater }
                    .mapNotNull { it.toMacMediaItem(nextActiveId) }
            val importedHist =
                activeEntries
                    .filter { it.collection == PersonalCollection.History }
                    .mapNotNull { it.toMacHistoryEntry(nextActiveId) }
            if (importedFavs.isNotEmpty()) {
                nextFavorites = (importedFavs + local.favorites).distinctBy { it.key }
            }
            if (importedWatch.isNotEmpty()) {
                nextWatchlist = (importedWatch + local.watchlist).distinctBy { it.key }
            }
            if (importedHist.isNotEmpty()) {
                nextHistory = local.mergeHistory(importedHist).history
            }
        }

        val restored =
            local.copy(
                servers = restoredServers,
                activeServerId = nextActiveId,
                appearance = nextAppearance,
                favorites = nextFavorites,
                watchlist = nextWatchlist,
                history = nextHistory,
            )
        return CloudRestoreOutcome(
            snapshot = restored,
            version = version,
            importedServers = mappedServers.size,
            skippedNonEmbyServers = skipped,
        )
    }

    internal fun buildCloudDocumentFromMacSnapshot(
        current: MacAppSnapshot,
        existingFields: JsonObject?,
    ): String {
        val baseMap = existingFields?.toMutableMap() ?: linkedMapOf<String, JsonElement>()
        val existingServersData = decodeServers(existingFields) ?: ServersData()
        val existingById = existingServersData.servers.associateBy { it.id }
        val remoteOnly = existingServersData.servers.filter { saved ->
            current.servers.none { it.id == saved.id }
        }
        val macServers =
            current.servers.map { srv ->
                val prior = existingById[srv.id]
                require(prior == null || srv.matchesSession(prior)) {
                    "同一服务器的地址或账号有变化，请先核对云端资料"
                }
                val token = srv.accessToken.takeIf { it.isNotBlank() }
                    ?: prior?.takeIf { srv.matchesSession(it) }?.accessToken?.takeIf { it.isNotBlank() }
                    ?: error("有服务器缺少授权，已停止上传。请先恢复授权或登录。")
                val kind = if (srv.serverKind.equals("Jellyfin", ignoreCase = true)) MediaServerKind.Jellyfin else MediaServerKind.Emby
                if (prior != null) {
                    prior.copy(
                        // Keep Android's original route string and its matching stable ID.
                        serverName = srv.name,
                        userId = srv.userId,
                        userName = srv.username,
                        accessToken = token,
                        kind = kind,
                        note = srv.note ?: prior.note,
                        aggregateEnabled = srv.aggregateEnabled ?: prior.aggregateEnabled,
                        iconEmoji = (srv.iconEmoji ?: prior.iconEmoji)?.takeIf(String::isNotBlank),
                        iconTint = srv.iconTint ?: prior.iconTint,
                        routes = srv.routes.ifEmpty { prior.routes },
                    )
                } else {
                    SavedServer(
                        id = srv.id,
                        baseUrl = srv.baseUrl,
                        serverName = srv.name,
                        userId = srv.userId,
                        userName = srv.username,
                        accessToken = token,
                        kind = kind,
                        note = srv.note.orEmpty(),
                        aggregateEnabled = srv.aggregateEnabled != false,
                        iconEmoji = srv.iconEmoji?.takeIf(String::isNotBlank),
                        iconTint = srv.iconTint,
                        routes = srv.routes,
                    )
                }
            }
        val mergedServers =
            ServersData(
                servers = macServers + remoteOnly,
                defaultServerId = current.activeServerId ?: existingServersData.defaultServerId,
            )
        baseMap["schemaVersion"] = JsonPrimitive(SYNC_SCHEMA_VERSION)
        baseMap["formatLevel"] = JsonPrimitive(CURRENT_FORMAT_LEVEL)
        baseMap["servers"] = json.encodeToJsonElement(ServersData.serializer(), mergedServers)

        val appearanceMap = (existingFields?.get("appearance") as? JsonObject)?.toMutableMap() ?: linkedMapOf()
        appearanceMap["themeMode"] = JsonPrimitive(current.appearance.theme)
        appearanceMap["reduceTransparency"] = JsonPrimitive(current.appearance.reduceTransparency)
        appearanceMap["largeText"] = JsonPrimitive(current.appearance.largeText)
        appearanceMap["reduceMotion"] = JsonPrimitive(current.appearance.reduceMotion)
        baseMap["appearance"] = JsonObject(appearanceMap)

        val existingPersonal =
            existingFields?.get("personal")?.let {
                runCatching { json.decodeFromJsonElement(PersonalSnapshot.serializer(), it) }.getOrNull()
            } ?: PersonalSnapshot()
        val macPersonalEntries = buildMacPersonalEntries(current)
        val mergedEntries =
            (existingPersonal.entries + macPersonalEntries)
                .groupBy { it.identity }
                .values
                .map { group -> group.maxWith(compareBy<PersonalEntry> { it.stamp }.thenBy { it.watchedAtEpochMs }) }
        val mergedPersonal = existingPersonal.copy(entries = mergedEntries)
        baseMap["personal"] = json.encodeToJsonElement(PersonalSnapshot.serializer(), mergedPersonal)

        return json.encodeToString(JsonObject.serializer(), JsonObject(baseMap))
    }

    private fun buildMacPersonalEntries(snapshot: MacAppSnapshot): List<PersonalEntry> {
        val stamp = PersonalStamp(counter = nowEpochMs(), deviceId = snapshot.deviceId)
        val favs =
            snapshot.favorites.map { item ->
                PersonalEntry(
                    profileId = DEFAULT_PERSONAL_PROFILE,
                    collection = PersonalCollection.Favorite,
                    media = item.toPersonalMediaRef(),
                    stamp = stamp,
                )
            }
        val watch =
            snapshot.watchlist.map { item ->
                PersonalEntry(
                    profileId = DEFAULT_PERSONAL_PROFILE,
                    collection = PersonalCollection.WatchLater,
                    media = item.toPersonalMediaRef(),
                    stamp = stamp,
                )
            }
        val hist =
            snapshot.history.map { entry ->
                val item = entry.item()
                PersonalEntry(
                    profileId = DEFAULT_PERSONAL_PROFILE,
                    collection = PersonalCollection.History,
                    media = item.toPersonalMediaRef(),
                    stamp = PersonalStamp(counter = maxOf(entry.updatedAtEpochMs, 1L), deviceId = snapshot.deviceId),
                    watchedAtEpochMs = entry.updatedAtEpochMs,
                    positionMs = item.positionMs,
                    durationMs = item.durationMs,
                    completed = entry.completed,
                )
            }
        return favs + watch + hist
    }

    private fun MacMediaItem.toPersonalMediaRef(): PersonalMediaRef {
        val tmdb = ids["tmdb"]?.toIntOrNull()
        val mediaKey =
            when {
                tmdb != null -> "tmdb:$tmdb"
                ids["imdb"] != null -> "imdb:${ids["imdb"]}"
                else -> "emby:$id"
            }
        return PersonalMediaRef(
            mediaKey = mediaKey,
            title = title,
            mediaType = type,
            tmdbId = tmdb,
            year = year,
            serverId = serverId.takeUnless { it == DUCK },
            serverItemId = id,
        )
    }

    private fun PersonalEntry.toMacMediaItem(fallbackServerId: String?): MacMediaItem? {
        val srvId = media.serverId?.takeIf(String::isNotBlank) ?: fallbackServerId ?: return null
        val itemId = media.serverItemId?.takeIf(String::isNotBlank) ?: media.mediaKey.substringAfter(':', media.mediaKey)
        val ids =
            buildMap {
                media.tmdbId?.let { put("tmdb", it.toString()) }
                if (media.mediaKey.startsWith("imdb:", ignoreCase = true)) {
                    put("imdb", media.mediaKey.substringAfter(':'))
                }
            }
        return MacMediaItem(
            id = itemId,
            serverId = srvId,
            title = media.title,
            type = media.mediaType.ifBlank { "Movie" },
            year = media.year,
            isFavorite = collection == PersonalCollection.Favorite,
            played = completed,
            playedPercentage = if (completed) 100.0 else if (durationMs > 0) positionMs * 100.0 / durationMs else null,
            durationMs = durationMs,
            positionMs = positionMs,
            lastPlayed = watchedAtEpochMs,
            ids = ids,
        )
    }

    private fun PersonalEntry.toMacHistoryEntry(fallbackServerId: String?): MacHistoryEntry? {
        val mediaItem = toMacMediaItem(fallbackServerId) ?: return null
        val pct =
            when {
                completed -> 100.0
                durationMs > 0 -> (positionMs * 100.0 / durationMs).coerceIn(0.0, 100.0)
                else -> 0.0
            }
        return MacHistoryEntry(
            mediaId = mediaItem.id,
            serverId = mediaItem.serverId,
            title = mediaItem.title,
            type = mediaItem.type,
            year = mediaItem.year,
            progressPercent = pct,
            completed = completed,
            updatedAtEpochMs = watchedAtEpochMs,
            media = mediaItem,
        )
    }

    private suspend fun acceptAuth(auth: AuthResponse) {
        withContext(Dispatchers.IO) { vault.put(KEY_REFRESH_TOKEN, auth.refreshToken) }
        val previous = state as? MacAccountState.SignedIn
        state =
            MacAccountState.SignedIn(
                session =
                    MacAccountSession(
                        user = auth.user,
                        accessToken = auth.accessToken,
                        accessExpiresAtEpochMs = auth.accessExpiresAtEpochMs,
                        refreshExpiresAtEpochMs = auth.refreshExpiresAtEpochMs,
                    ),
                syncVersion = previous?.takeIf { it.session.user.id == auth.user.id }?.syncVersion ?: 0,
                cloudHasData = previous?.takeIf { it.session.user.id == auth.user.id }?.cloudHasData ?: false,
                lastSyncedAtEpochMs = previous?.takeIf { it.session.user.id == auth.user.id }?.lastSyncedAtEpochMs,
            )
    }

    private suspend fun <T> authorized(block: suspend (String) -> T): T {
        var session = requireSignedIn().session
        if (session.accessExpiresAtEpochMs <= nowEpochMs() + ACCESS_REFRESH_SKEW_MS) {
            session = refreshLocked().session
        }
        return try {
            block(session.accessToken)
        } catch (error: AccountApiException) {
            if (error.status != HttpStatusCode.Unauthorized) throw error
            block(refreshLocked().session.accessToken)
        }
    }

    private suspend fun refreshLocked(): MacAccountState.SignedIn {
        val token = withContext(Dispatchers.IO) { vault.read(KEY_REFRESH_TOKEN) }?.takeIf(String::isNotBlank)
        if (token == null) {
            withContext(Dispatchers.IO) { clearAccountSecrets() }
            state = MacAccountState.SignedOut
            error("登录状态已失效，请重新登录")
        }
        try {
            acceptAuth(api.refresh(token, deviceLabel()))
        } catch (error: AccountApiException) {
            if (error.status == HttpStatusCode.Unauthorized) {
                withContext(Dispatchers.IO) { clearAccountSecrets() }
                state = MacAccountState.SignedOut
            }
            throw error
        }
        return requireSignedIn()
    }

    private suspend fun initializeEmptyVaultLegacy(
        userId: String,
        password: CharArray,
    ) {
        val vaultKey = MacVaultCrypto.generateVaultKey()
        try {
            val recovery =
                withContext(Dispatchers.Default) {
                    MacVaultCrypto.wrapVaultKeyLegacy(
                        vaultKey = vaultKey,
                        passphrase = password,
                        callerAad = recoveryCallerAad(userId, KEY_VERSION, WRAP_VERSION, ACCOUNT_KDF, pbkdf2Iterations),
                        iterations = pbkdf2Iterations,
                    )
                }
            withContext(Dispatchers.IO) { storeLegacyVault(userId, vaultKey, recovery) }
        } finally {
            vaultKey.fill(0)
        }
    }

    private fun storeDerivedVault(
        userId: String,
        vaultKey: ByteArray,
        keyVersion: Int,
    ) {
        vault.remove(KEY_VAULT_KEY)
        LEGACY_WRAP_KEYS.forEach(vault::remove)
        vault.put(KEY_AUTH_PROTOCOL, ACCOUNT_PROTOCOL_DERIVED_KEY.toString())
        vault.put(KEY_VAULT_KEY_VERSION, keyVersion.toString())
        vault.put(KEY_VAULT_USER_ID, userId)
        vault.put(KEY_VAULT_KEY, MacVaultCrypto.toBase64Url(vaultKey))
    }

    private fun storeLegacyVault(
        userId: String,
        vaultKey: ByteArray,
        recovery: MacRecoveryEnvelope,
    ) {
        vault.remove(KEY_AUTH_PROTOCOL)
        vault.remove(KEY_VAULT_KEY_VERSION)
        vault.put(KEY_WRAP_SALT, MacVaultCrypto.toBase64Url(recovery.salt))
        vault.put(KEY_WRAP_NONCE, MacVaultCrypto.toBase64Url(recovery.wrappedKey.nonce))
        vault.put(KEY_WRAPPED_VAULT, MacVaultCrypto.toBase64Url(recovery.wrappedKey.ciphertext))
        vault.put(KEY_WRAP_VERSION, recovery.version.toString())
        vault.put(KEY_WRAP_KDF, ACCOUNT_KDF)
        vault.put(KEY_WRAP_ITERATIONS, recovery.iterations.toString())
        vault.put(KEY_VAULT_USER_ID, userId)
        vault.put(KEY_VAULT_KEY, MacVaultCrypto.toBase64Url(vaultKey))
    }

    private fun readStoredLegacyWrap(): MacRecoveryEnvelope? {
        val salt = vault.read(KEY_WRAP_SALT)?.let(MacVaultCrypto::fromBase64Url) ?: return null
        val nonce = vault.read(KEY_WRAP_NONCE)?.let(MacVaultCrypto::fromBase64Url) ?: return null
        val wrapped = vault.read(KEY_WRAPPED_VAULT)?.let(MacVaultCrypto::fromBase64Url) ?: return null
        val version = vault.read(KEY_WRAP_VERSION)?.toIntOrNull() ?: return null
        val kdf = vault.read(KEY_WRAP_KDF) ?: return null
        val iterations = vault.read(KEY_WRAP_ITERATIONS)?.toIntOrNull() ?: return null
        if (version != WRAP_VERSION || kdf != ACCOUNT_KDF) return null
        return MacRecoveryEnvelope(version, salt, iterations, MacAesGcmPayload(nonce, wrapped))
    }

    private fun usesDerivedKeys(): Boolean = vault.read(KEY_AUTH_PROTOCOL) == ACCOUNT_PROTOCOL_DERIVED_KEY.toString()

    private fun localKeyVersion(): Int = vault.read(KEY_VAULT_KEY_VERSION)?.toIntOrNull() ?: KEY_VERSION

    private fun requireVaultKey(userId: String): ByteArray {
        val raw = vault.read(KEY_VAULT_KEY) ?: error("本机缺少同步密钥，请重新登录")
        val key = MacVaultCrypto.fromBase64Url(raw)
        require(key.size == MacVaultCrypto.AES_KEY_SIZE_BYTES) { "本机同步密钥无效，请重新登录" }
        val owner = vault.read(KEY_VAULT_USER_ID)
        if (owner != null && owner != userId) {
            key.fill(0)
            error("本机保存的是其他账号的同步密钥，请重新登录")
        }
        return key
    }

    private fun clearAccountSecrets() {
        vault.remove(KEY_REFRESH_TOKEN)
        vault.remove(KEY_VAULT_KEY)
        vault.remove(KEY_VAULT_USER_ID)
        vault.remove(KEY_VAULT_KEY_VERSION)
        vault.remove(KEY_AUTH_PROTOCOL)
        LEGACY_WRAP_KEYS.forEach(vault::remove)
    }

    private fun protocol2Tag(username: String): String {
        val digest = MacVaultCrypto.sha256("yfuse-protocol2-account\u0000${username.trim().lowercase()}".encodeToByteArray())
        return try {
            MacVaultCrypto.toBase64Url(digest)
        } finally {
            digest.fill(0)
        }
    }

    private fun requirePasswordMayBeSent(username: String) {
        val stored = vault.read(KEY_PROTOCOL2_NAMES)?.split('\n')?.filterTo(linkedSetOf(), String::isNotEmpty).orEmpty()
        check(protocol2Tag(username) !in stored) {
            "此账号已在本机使用更安全的登录方式，服务器却要求直接发送密码，已停止登录。"
        }
    }

    private fun rememberDerivedKey(username: String) {
        val stored = vault.read(KEY_PROTOCOL2_NAMES)?.split('\n')?.filterTo(linkedSetOf(), String::isNotEmpty).orEmpty()
        val tag = protocol2Tag(username)
        if (tag !in stored) {
            vault.put(KEY_PROTOCOL2_NAMES, (stored + tag).toList().takeLast(64).joinToString("\n"))
        }
    }

    private fun requireSignedIn(): MacAccountState.SignedIn =
        state as? MacAccountState.SignedIn ?: error("请先登录 Yfuse 账号")

    private fun EncryptedSyncPayload.toRecoveryEnvelope(): MacRecoveryEnvelope {
        require(schemaVersion == SYNC_SCHEMA_VERSION && algorithm == "AES-256-GCM" && keyVersion == KEY_VERSION) {
            "暂不支持这个加密数据版本"
        }
        val version = requireNotNull(wrapVersion) { "云端缺少密钥恢复版本" }
        val kdf = requireNotNull(wrapKdf) { "云端缺少密钥恢复算法" }
        val iterations = requireNotNull(wrapIterations) { "云端缺少密钥恢复参数" }
        require(version == WRAP_VERSION && kdf == ACCOUNT_KDF) { "暂不支持这个密钥恢复版本" }
        return MacRecoveryEnvelope(
            version = version,
            salt = MacVaultCrypto.fromBase64Url(requireNotNull(wrapSalt) { "云端缺少密钥恢复信息" }),
            iterations = iterations,
            wrappedKey =
                MacAesGcmPayload(
                    MacVaultCrypto.fromBase64Url(requireNotNull(wrapNonce) { "云端缺少密钥恢复信息" }),
                    MacVaultCrypto.fromBase64Url(requireNotNull(wrappedVaultKey) { "云端缺少密钥恢复信息" }),
                ),
        )
    }

    private fun EncryptedSyncPayload.recoveryAad(userId: String): ByteArray =
        recoveryCallerAad(
            userId = userId,
            keyVersion = keyVersion,
            wrapVersion = requireNotNull(wrapVersion),
            wrapKdf = requireNotNull(wrapKdf),
            wrapIterations = requireNotNull(wrapIterations),
        )

    private fun validateCredentials(
        username: String,
        password: CharArray,
    ) {
        require(USERNAME_PATTERN.matches(username.trim())) {
            "账号名需为 3–40 位字母、数字、点、横线或下划线，且以字母或数字开头"
        }
        require(password.size in MIN_PASSWORD_CHARS..128) { "密码需为 $MIN_PASSWORD_CHARS–128 个字符" }
    }

    override fun close() = client.close()

    companion object {
        const val MIN_PASSWORD_CHARS = 8
        private const val ACCOUNT_PROTOCOL_DERIVED_KEY = 2
        private const val ACCOUNT_KDF = "PBKDF2-HMAC-SHA256"
        private const val ACCOUNT_KDF_SALT_BYTES = 16
        private const val ACCOUNT_VAULT_WRAP_VERSION = 2
        private const val KEY_VERSION = 1
        private const val FIRST_KEY_VERSION = 1
        private const val MAX_KEY_VERSION = 1_000_000
        private const val SYNC_SCHEMA_VERSION = 1
        private const val CURRENT_FORMAT_LEVEL = 1
        private const val WRAP_VERSION = 1
        private const val ACCESS_REFRESH_SKEW_MS = 30_000L

        private const val KEY_REFRESH_TOKEN = "account:refresh_token"
        private const val KEY_VAULT_KEY = "account:vault_key"
        private const val KEY_VAULT_USER_ID = "account:vault_user_id"
        private const val KEY_VAULT_KEY_VERSION = "account:vault_key_version"
        private const val KEY_AUTH_PROTOCOL = "account:auth_protocol"
        private const val KEY_WRAP_SALT = "account:wrap_salt"
        private const val KEY_WRAP_NONCE = "account:wrap_nonce"
        private const val KEY_WRAPPED_VAULT = "account:wrapped_vault"
        private const val KEY_WRAP_VERSION = "account:wrap_version"
        private const val KEY_WRAP_KDF = "account:wrap_kdf"
        private const val KEY_WRAP_ITERATIONS = "account:wrap_iterations"
        private const val KEY_PROTOCOL2_NAMES = "account:protocol2_names"
        private val LEGACY_WRAP_KEYS =
            listOf(KEY_WRAP_SALT, KEY_WRAP_NONCE, KEY_WRAPPED_VAULT, KEY_WRAP_VERSION, KEY_WRAP_KDF, KEY_WRAP_ITERATIONS)
        private val USERNAME_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{2,39}")

        internal fun syncAad(
            userId: String,
            version: Long,
            keyVersion: Int,
        ): ByteArray = "yfuse-sync:v$SYNC_SCHEMA_VERSION:$userId:$version:$keyVersion".encodeToByteArray()

        internal fun recoveryCallerAad(
            userId: String,
            keyVersion: Int,
            wrapVersion: Int,
            wrapKdf: String,
            wrapIterations: Int,
        ): ByteArray =
            "yfuse-vault-key:v1:$userId:$keyVersion:$wrapVersion:$wrapKdf:$wrapIterations".encodeToByteArray()

        internal fun friendlyError(error: Throwable): String =
            when (error) {
                is AccountApiException ->
                    when (error.code) {
                        "invalid_credentials" -> "账号或密码错误"
                        "username_unavailable" -> "这个账号名已被使用"
                        "sync_version_conflict" -> "云端已有更新，请先从云端恢复"
                        "rate_limited" -> "尝试次数过多，请稍后再试"
                        "invite_invalid" -> "邀请码无效或已使用"
                        "sync_key_version_conflict", "vault_key_version_conflict" ->
                            "云端数据已换用新的加密密钥，请退出后重新登录"
                        else -> error.message.takeIf { it.isNotBlank() && !it.contains("://") } ?: "账号服务暂时不可用"
                    }
                is IllegalArgumentException, is IllegalStateException ->
                    error.message?.takeIf { !it.contains("://") && it.length < 120 } ?: "账号操作失败"
                is IOException -> "无法连接 Yfuse 账号服务，请检查网络"
                else -> "账号操作失败，请稍后重试"
            }
    }
}
