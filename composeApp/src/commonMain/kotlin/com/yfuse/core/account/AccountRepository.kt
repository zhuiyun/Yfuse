package com.yfuse.core.account

import com.yfuse.backend.BackendAccess
import com.yfuse.backend.BackendFeature
import com.yfuse.backend.BackendUnavailableException
import com.yfuse.core.data.CalendarFollowStore
import com.yfuse.core.data.DanmakuPreferences
import com.yfuse.core.data.ServerRegistry
import com.yfuse.core.data.SkipSegmentPreferences
import com.yfuse.core.data.ThemePreferences
import com.yfuse.core.data.UserAgentPreferences
import com.yfuse.core.data.WatchTogetherPreferences
import com.yfuse.core.logging.AppLog
import com.yfuse.core.personal.PersonalLibraryRepository
import com.yfuse.core.security.AccountKeys
import com.yfuse.core.security.AesGcmPayload
import com.yfuse.core.security.RecoveryKeyEnvelope
import com.yfuse.core.security.SecureStore
import com.yfuse.core.security.SecureStoreCorruptedException
import com.yfuse.core.security.VaultAuthenticationException
import com.yfuse.core.security.VaultCrypto
import com.yfuse.core.security.base64UrlToBytes
import com.yfuse.core.security.toBase64Url
import com.yfuse.core.sync.CloudSyncSnapshotV1
import com.yfuse.core.sync.ServerSyncManager
import com.yfuse.core.sync.applyCloudSyncSnapshot
import com.yfuse.core.sync.captureCloudSyncSnapshot
import com.yfuse.core.sync.encodeCloudSyncDocument
import com.yfuse.core.sync.largestPartName
import com.yfuse.core.sync.omitOversizedParts
import com.yfuse.core.sync.oversizedParts
import com.yfuse.core.sync.personalWithLegacyFollows
import com.yfuse.core.sync.playback.EncryptedPlaybackEntity
import com.yfuse.core.sync.playback.PlaybackSyncDocument
import com.yfuse.core.sync.requireWritableByThisBuild
import com.yfuse.deviceModel
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * Owns the account session and the client-encrypted sync document.
 *
 * Access tokens are memory-only. The rotating refresh token, vault key, and password-wrapped key
 * envelope are stored through Android Keystore-backed [SecureStore]. Sync is deliberately manual:
 * login only reads the cloud version; local data changes only after an explicit upload or restore.
 */
class AccountRepository(
    private val api: AccountApi,
    private val secureStore: SecureStore,
    private val crypto: VaultCrypto,
    private val registry: ServerRegistry,
    private val theme: ThemePreferences,
    private val userAgent: UserAgentPreferences,
    private val watch: WatchTogetherPreferences,
    private val danmaku: DanmakuPreferences,
    private val skip: SkipSegmentPreferences,
    private val serverSync: ServerSyncManager,
    private val nowEpochMs: () -> Long = { System.currentTimeMillis() },
    /** Production supplies Main.immediate, the same serial dispatcher used by settings UI. */
    private val mutationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    /** PBKDF2 and AES work must never block the Compose main thread. */
    private val cryptoDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val accessTokenSource: AccountAccessTokenSource = AccountAccessTokenSource(),
    private val calendarFollows: CalendarFollowStore? = null,
    /** A stalled session request must always return the account page to a retryable state. */
    private val restoreRequestTimeoutMillis: Long = 15_000,
    private val personal: PersonalLibraryRepository? = null,
    private val backendAccess: BackendAccess = BackendAccess.Default,
) {
    val enabled: Boolean get() = backendAccess.enabled

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private val protocolMemory = AccountProtocolMemory(secureStore, crypto)

    /** Stops in-flight session work when the DI graph is torn down. */
    fun close() {
        scope.cancel()
    }

    /**
     * The cloud version whose 个人内容 this device has merged, for the automatic check to ask
     * whether anything moved since. Only a personal merge or upload sets it: a version merely
     * read, or restored by 下载云端, may lack the 个人内容 this device still has to send.
     */
    private var personalMergedAtVersion: Long? = null
    private val restoreAttempts = MutableStateFlow(0L)
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    private val _state = MutableStateFlow<AccountState>(if (enabled) AccountState.Restoring else AccountState.SignedOut)
    val state: StateFlow<AccountState> = _state.asStateFlow()

    @Volatile
    private var started = false

    init {
        accessTokenSource.bind(::validAccessTokenForWatch, ::refreshAccessTokenForWatch)
        if (!enabled) accessTokenSource.markUnavailable()
    }

    fun start() {
        if (!enabled) return
        if (started) return
        started = true
        enqueueRestore("startup")
    }

    /**
     * Runs account work on this repository's scope instead of the caller's.
     *
     * Callers live in Compose, so their scope dies with the screen. Deriving a vault key takes
     * hundreds of thousands of PBKDF2 rounds, and leaving the account page mid-registration used
     * to cancel that step after the session had already been stored, leaving an account that was
     * signed in but permanently had no sync key.
     */
    private suspend fun <T> detached(block: suspend () -> T): T = scope.async { block() }.await()

    /**
     * The shape every account operation shares: [detached] from the calling screen, one at a
     * time under [mutex], a failure reported through [onFailure] (the account card's message by
     * default), and every password buffer in [secrets] wiped whatever the outcome.
     */
    private suspend fun <T> guarded(
        vararg secrets: CharArray,
        onFailure: (Throwable) -> Unit = ::recordFailure,
        block: suspend () -> T,
    ): Result<T> =
        detached {
            try {
                com.yfuse.core.util
                    .suspendRunCatching {
                        backendAccess.requireEnabled(BackendFeature.Account)
                        mutex.withLock { block() }
                    }.onFailure(onFailure)
            } finally {
                secrets.forEach { it.fill('\u0000') }
            }
        }

    fun retryRestore() {
        if (!enabled) return
        val previous = _state.value
        AppLog.info(
            category = "account",
            event = "restore_retry_clicked",
            message = "Account restore retry tapped",
            attributes = mapOf("state" to restoreStateLabel(previous)),
        )
        // Multiple taps (or two observers) must not queue rotating-token requests behind a mutex.
        if (previous !is AccountState.RestoreFailed || !_state.compareAndSet(previous, AccountState.Restoring)) {
            AppLog.info(
                category = "account",
                event = "restore_retry_skipped",
                message = "Account retry was not eligible or another restore already started",
                attributes = mapOf("state" to restoreStateLabel(_state.value)),
            )
            return
        }
        enqueueRestore("manual_retry")
    }

    private fun enqueueRestore(trigger: String) {
        val attempt = restoreAttempts.updateAndGet { it + 1L }
        AppLog.info(
            category = "account",
            event = "restore_scheduled",
            message = "Account restore attempt accepted",
            attributes = mapOf("attempt" to attempt.toString(), "trigger" to trigger),
        )
        scope.launch {
            val startedAt = nowEpochMs()
            var finished = false
            try {
                AppLog.info(
                    category = "account",
                    event = "restore_started",
                    message = "Account restore attempt started",
                    attributes = mapOf("attempt" to attempt.toString(), "trigger" to trigger),
                )
                restoreSession(attempt)
                finished = true
            } finally {
                AppLog.info(
                    category = "account",
                    event = "restore_finished",
                    message = "Account restore attempt finished",
                    attributes =
                        mapOf(
                            "attempt" to attempt.toString(),
                            "trigger" to trigger,
                            "state" to restoreStateLabel(_state.value),
                            "outcome" to if (finished) restoreStateLabel(_state.value) else "cancelled",
                            "durationMs" to (nowEpochMs() - startedAt).coerceAtLeast(0L).toString(),
                        ),
                )
            }
        }
    }

    private fun restoreStateLabel(state: AccountState): String =
        when (state) {
            AccountState.Restoring -> "restoring"
            is AccountState.SignedIn -> "signed_in"
            is AccountState.RestoreFailed -> "retryable_failure"
            is AccountState.SignedOut -> "signed_out"
        }

    suspend fun register(
        username: String,
        password: CharArray,
        nickname: String? = null,
        avatarId: Int? = null,
        inviteCode: String? = null,
    ): Result<Unit> =
        guarded(password) {
            personal?.requireServerManagement()
            validateCredentials(username, password)
            val name = username.trim()
            val profileNickname = nickname?.trim()?.takeIf(String::isNotEmpty)
            val invite = inviteCode?.trim()?.takeIf(String::isNotEmpty)
            // Only whether the service knows protocol 2 matters here; a new account gets its own
            // salt rather than the parameters prelogin hands out for unknown names.
            if (api.prelogin(name) == null) {
                protocolMemory.requirePasswordMayBeSent(name)
                val auth =
                    api.register(
                        username = name,
                        password = password.concatToString(),
                        nickname = profileNickname,
                        avatarId = avatarId,
                        inviteCode = invite,
                        deviceName = deviceModel().take(64),
                    )
                acceptAuth(auth)
                initializeEmptyVaultLocked(auth.user.id, password)
            } else {
                registerWithDerivedKeyLocked(name, password, profileNickname, avatarId, invite)
            }
            _state.value =
                requireSignedIn().copy(
                    cloudHasData = false,
                    message = "账号已创建，可手动上传本机数据",
                )
        }

    private suspend fun registerWithDerivedKeyLocked(
        name: String,
        password: CharArray,
        nickname: String?,
        avatarId: Int?,
        inviteCode: String?,
    ) {
        val salt = crypto.randomBytes(ACCOUNT_KDF_SALT_BYTES)
        val keys = deriveAccountKeys(password, salt, ACCOUNT_KDF_MIN_ITERATIONS)
        val vaultKey = crypto.generateVaultKey()
        try {
            val auth =
                api.registerV2(
                    RegisterRequestV2(
                        username = name,
                        authKey = keys.authKey.toBase64Url(),
                        kdfSalt = salt.toBase64Url(),
                        kdfIterations = ACCOUNT_KDF_MIN_ITERATIONS,
                        vault = sealVault(vaultKey, keys.wrapKey, FIRST_KEY_VERSION),
                        nickname = nickname,
                        avatarId = avatarId,
                        inviteCode = inviteCode,
                        deviceName = deviceModel().take(64),
                    ),
                )
            acceptAuth(auth)
            storeDerivedVault(auth.user.id, vaultKey, FIRST_KEY_VERSION)
            protocolMemory.rememberDerivedKey(name)
        } finally {
            keys.wipe()
            vaultKey.fill(0)
        }
    }

    suspend fun login(
        username: String,
        password: CharArray,
    ): Result<Unit> =
        guarded(password) {
            personal?.requireServerManagement()
            validateCredentials(username, password)
            val name = username.trim()
            when (val proof = api.prelogin(name).toLoginProof()) {
                is LoginProof.DerivedKey -> loginWithDerivedKeyLocked(name, password, proof)
                LoginProof.Password -> {
                    protocolMemory.requirePasswordMayBeSent(name)
                    loginWithPasswordLocked(name, password)
                    _state.value = requireSignedIn().copy(encryptionUpgradeAvailable = true)
                }
                LoginProof.Legacy -> {
                    protocolMemory.requirePasswordMayBeSent(name)
                    loginWithPasswordLocked(name, password)
                }
            }
        }

    /**
     * Protocol 2: the password is stretched here, the account service only sees the derived auth
     * key, and the vault it returns opens with the other half, so every device gets the same key.
     */
    private suspend fun loginWithDerivedKeyLocked(
        name: String,
        password: CharArray,
        proof: LoginProof.DerivedKey,
    ) {
        val keys = deriveAccountKeys(password, proof.salt, proof.iterations)
        try {
            val auth = api.loginV2(name, keys.authKey.toBase64Url(), deviceModel().take(64))
            val envelope = requireNotNull(auth.vault) { "账号服务没有返回加密密钥库，请稍后重试" }
            // Opened before the session is kept, so a vault that does not open leaves no half
            // signed-in account behind.
            val vaultKey = withContext(cryptoDispatcher) { openVault(envelope, keys.wrapKey) }
            try {
                acceptAuth(auth)
                storeDerivedVault(auth.user.id, vaultKey, envelope.keyVersion)
            } finally {
                vaultKey.fill(0)
            }
            protocolMemory.rememberDerivedKey(name)
        } finally {
            keys.wipe()
        }
        val remote = authorized { api.getSync(it) }
        _state.value =
            requireSignedIn().copy(
                syncVersion = remote.version,
                cloudHasData = remote.payload != null,
                message =
                    if (remote.payload == null) {
                        "账号已登录，云端暂无数据，可手动上传"
                    } else {
                        "云端版本 ${remote.version} 已就绪，点“恢复云端”后才会覆盖本机"
                    },
            )
    }

    /** Protocol 1: the password itself, its key unwrapped from the cloud copy when there is one. */
    private suspend fun loginWithPasswordLocked(
        name: String,
        password: CharArray,
    ) {
        val auth =
            api.login(
                name,
                password.concatToString(),
                deviceModel().take(64),
            )
        acceptAuth(auth)
        val remote = authorized { api.getSync(it) }
        val payload = remote.payload
        if (payload == null) {
            initializeEmptyVaultLocked(auth.user.id, password)
            _state.value =
                requireSignedIn().copy(
                    syncVersion = remote.version,
                    cloudHasData = false,
                    message = "账号已登录，云端暂无数据，可手动上传",
                )
        } else {
            require(remote.version > 0L) { "云端同步版本无效" }
            val recovery = payload.toRecoveryEnvelope()
            val vaultKey =
                withContext(cryptoDispatcher) {
                    crypto.unwrapVaultKey(
                        envelope = recovery,
                        passphrase = password,
                        aad = payload.recoveryAad(auth.user.id),
                    )
                }
            try {
                storeVault(auth.user.id, vaultKey, recovery)
            } finally {
                vaultKey.fill(0)
            }
            _state.value =
                requireSignedIn().copy(
                    syncVersion = remote.version,
                    cloudHasData = true,
                    message = "云端版本 ${remote.version} 已就绪，点“恢复云端”后才会覆盖本机",
                )
        }
    }

    /**
     * Asked by the account page: whether the service knows protocol 2 while this account still
     * signs in with its password, so the page can offer [upgradeEncryption].
     */
    suspend fun refreshEncryptionUpgradeOffer(): Result<Unit> =
        guarded(onFailure = {}) {
            val signedIn = requireSignedIn()
            if (usesDerivedKeys()) return@guarded
            val offered = api.prelogin(signedIn.session.user.username).toLoginProof() == LoginProof.Password
            val current = requireSignedIn()
            if (current.encryptionUpgradeAvailable != offered) {
                _state.value = current.copy(encryptionUpgradeAvailable = offered)
            }
        }

    /**
     * Upgrades a protocol 1 account from the account page, without signing out: the password is
     * checked by the account service and the vault key is replaced along with it.
     */
    suspend fun upgradeEncryption(password: CharArray): Result<Unit> =
        guarded(password) {
            personal?.requireServerManagement()
            require(password.isNotEmpty()) { "请输入当前密码" }
            val username = requireSignedIn().session.user.username
            when (api.prelogin(username).toLoginProof()) {
                LoginProof.Password -> {
                    protocolMemory.requirePasswordMayBeSent(username)
                    rekeyLocked(RekeyProof.Password(password), password, UPGRADED_MESSAGE)
                }
                is LoginProof.DerivedKey ->
                    _state.value =
                        requireSignedIn().copy(
                            encryptionUpgradeAvailable = false,
                            message = "账号已在使用更安全的登录方式",
                        )
                LoginProof.Legacy -> error("账号服务暂不支持升级，请稍后再试")
            }
        }

    /** Merges personal assets only, preserving cloud server/settings fields and CAS conflicts. */
    suspend fun syncPersonalNow(): Result<Unit> = syncPersonal(automatic = false)

    /**
     * The same merge, run by [PersonalAutoSync] rather than asked for. It writes only when this
     * device holds something the cloud lacks, since an unchanged upload would still bump the
     * version every device sees, and never into an empty cloud. The account card's message is not
     * its to set: 个人中心 shows how it went.
     */
    suspend fun syncPersonalAutomatically(): Result<Unit> = syncPersonal(automatic = true)

    private suspend fun syncPersonal(automatic: Boolean): Result<Unit> {
        if (!enabled) return Result.failure(BackendUnavailableException(BackendFeature.Account))
        val library = personal ?: return Result.failure(IllegalStateException("个人资料未初始化"))
        library.beginSync()
        return guarded(
            onFailure = { error ->
                library.failSync(error.message ?: "同步失败，请重试")
                if (automatic) {
                    (_state.value as? AccountState.SignedIn)?.let { _state.value = it.copy(syncing = false) }
                } else {
                    recordFailure(error)
                }
            },
        ) {
            requireSignedIn()
            val vaultKey = requireVaultKey()
            try {
                var completed = false
                repeat(3) { attempt ->
                    if (completed) return@repeat
                    // Taken before pendingSync is read: a change landing after this stays pending.
                    val held =
                        if (automatic && attempt == 0 && personalMergedAtVersion != null) library.snapshot() else null
                    val known = personalMergedAtVersion?.takeIf { held != null && !library.state.value.pendingSync }
                    val remote = authorized { api.getSync(it, known) }
                    if (remote.unchanged) {
                        // Nothing new in the cloud, nothing new here: no download, no upload.
                        require(known != null && held != null) { "服务器同步响应无效" }
                        noteCloudVersion(remote.version)
                        library.finishSync(held, nowEpochMs())
                        completed = true
                        return@repeat
                    }
                    if (automatic && remote.payload == null) {
                        // Filling an empty cloud uploads this device's servers and settings too, and
                        // would undo a 清空云端; that first upload stays someone's choice.
                        library.failSync("云端暂无同步数据，点「立即同步」或在账号页「上传本机」后开始自动同步")
                        completed = true
                        return@repeat
                    }
                    val cloud = remote.payload?.let { decryptSnapshotLocked(remote, vaultKey) }
                    val cloudSnapshot = cloud?.snapshot
                    cloudSnapshot?.personalWithLegacyFollows()?.let(library::mergeRemote)
                    val sent = library.snapshot()
                    if (automatic && sent == cloudSnapshot?.personal) {
                        noteCloudVersion(remote.version)
                    } else {
                        cloudSnapshot?.requireWritableByThisBuild()
                        // With nothing in the cloud yet, this device's own settings are the base.
                        val base = cloudSnapshot ?: withContext(mutationDispatcher) { captureSnapshot() }
                        try {
                            uploadLocked(
                                remote.version,
                                vaultKey,
                                remote.payload,
                                "个人清单、历史和追剧已合并同步".takeUnless { automatic },
                                base.copy(personal = sent, formatLevel = CloudSyncSnapshotV1.CURRENT_FORMAT_LEVEL),
                                cloud?.fields,
                            )
                        } catch (error: AccountApiException) {
                            if (error.status != HttpStatusCode.Conflict || attempt == 2) throw error
                            return@repeat
                        }
                    }
                    library.finishSync(sent, nowEpochMs())
                    personalMergedAtVersion = requireSignedIn().syncVersion
                    completed = true
                }
            } finally {
                vaultKey.fill(0)
            }
        }
    }

    /** The cloud version an automatic merge found; a message about an older one would mislead. */
    private fun noteCloudVersion(version: Long) {
        val current = _state.value as? AccountState.SignedIn ?: return
        if (current.cloudHasData && current.syncVersion == version) return
        _state.value = current.copy(syncVersion = version, cloudHasData = true, message = null)
    }

    /** The cloud's document, typed and as the fields it holds, which may include newer builds' ones. */
    private class OpenedCloudDocument(
        val snapshot: CloudSyncSnapshotV1,
        val fields: JsonObject,
    )

    private suspend fun decryptSnapshotLocked(
        remote: SyncResponse,
        vaultKey: ByteArray,
    ): OpenedCloudDocument {
        val payload = requireNotNull(remote.payload)
        payload.requireSupportedMetadata()
        requireLocalKeyVersion(payload)
        val plaintext =
            withContext(cryptoDispatcher) {
                crypto.decrypt(
                    vaultKey,
                    AesGcmPayload(payload.nonce.base64UrlToBytes(), payload.ciphertext.base64UrlToBytes()),
                    syncAad(requireSignedIn().session.user.id, remote.version, payload.keyVersion),
                )
            }
        return try {
            val fields = json.parseToJsonElement(decodeSyncDocument(plaintext)).jsonObject
            OpenedCloudDocument(json.decodeFromJsonElement(CloudSyncSnapshotV1.serializer(), fields), fields)
        } finally {
            plaintext.fill(0)
        }
    }

    suspend fun serverPassword(
        owner: String,
        target: PasswordTarget,
        action: PasswordAction,
    ): Result<PasswordStatus> =
        guarded(onFailure = {}) {
            personal?.requireServerManagement()
            val user = requireSignedIn().session.user.id
            require(owner == user)
            if (!usesDerivedKeys()) {
                throw PasswordProblem("请先在安卓端升级 Yfuse 账号加密")
            }
            val remote = authorized { api.getSync(it) }
            val payload = remote.payload ?: throw PasswordProblem("请先在账号页上传本机数据")
            val key = requireVaultKey()
            try {
                val fields = decryptSnapshotLocked(remote, key).fields
                editServerPassword(fields, remote.version, target, action) { updated ->
                    val encrypted =
                        withContext(cryptoDispatcher) {
                            val plain = requireNotNull(encodeSyncDocument(updated.toString()))
                            try {
                                crypto.encrypt(key, plain, syncAad(user, remote.version + 1, payload.keyVersion))
                            } finally {
                                plain.fill(0)
                            }
                        }
                    val sealed =
                        EncryptedSyncPayload(
                            keyVersion = payload.keyVersion,
                            nonce = encrypted.nonce.toBase64Url(),
                            ciphertext = encrypted.ciphertext.toBase64Url(),
                        )
                    val result = authorized { api.putSync(it, remote.version, sealed) }
                    noteCloudVersion(result.version)
                    result.version
                }
            } finally {
                key.fill(0)
            }
        }

    suspend fun uploadNow(): Result<Unit> =
        guarded {
            personal?.requireServerManagement()
            requireSignedIn()
            val remote = authorized { api.getSync(it) }
            val vaultKey = requireVaultKey()
            try {
                val cloud =
                    if (remote.payload != null) decryptSnapshotLocked(remote, vaultKey) else null
                cloud?.snapshot?.requireWritableByThisBuild()
                cloud?.snapshot?.personalWithLegacyFollows()?.let { personal?.mergeRemote(it) }
                val sentPersonal = personal?.snapshot()
                uploadLocked(
                    baseVersion = remote.version,
                    vaultKey = vaultKey,
                    remotePayload = remote.payload,
                    successMessage = "已用本机数据覆盖云端",
                    previousFields = cloud?.fields,
                )
                sentPersonal?.let {
                    personal?.finishSync(it, nowEpochMs())
                    personalMergedAtVersion = requireSignedIn().syncVersion
                }
                Unit
            } finally {
                vaultKey.fill(0)
            }
        }

    class PartialRestore internal constructor(
        internal val owner: String,
        internal val version: Long,
        val parts: List<String>,
    ) : IllegalArgumentException("部分数据超过本机限制：" + parts.joinToString("、"))

    suspend fun downloadNow(): Result<Unit> = downloadNow(null)

    internal suspend fun downloadNow(consent: PartialRestore?): Result<Unit> =
        guarded {
            personal?.requireServerManagement()
            val expectedLocal = capturePlaintext()
            val remote = authorized { api.getSync(it) }
            if (remote.payload == null) {
                _state.value =
                    requireSignedIn().copy(
                        syncVersion = remote.version,
                        cloudHasData = false,
                        message = "服务器暂无同步数据",
                    )
                return@guarded
            }
            val vaultKey = requireVaultKey()
            try {
                decryptAndApplyLocked(remote, vaultKey, expectedLocal, consent)
            } finally {
                vaultKey.fill(0)
            }
        }

    suspend fun clearRemoteSync(): Result<Unit> =
        guarded {
            personal?.requireServerManagement()
            val cleared = authorized { api.clearSync(it) }
            require(cleared.payload == null) { "服务器清空响应无效" }
            personalMergedAtVersion = null
            _state.value =
                requireSignedIn().copy(
                    syncVersion = cleared.version,
                    cloudHasData = false,
                    syncing = false,
                    lastSyncedAtEpochMs = null,
                    message = "服务器同步数据已清空，本机数据和账号仍保留",
                )
        }

    suspend fun changePassword(
        currentPassword: CharArray,
        newPassword: CharArray,
    ): Result<Unit> =
        guarded(currentPassword, newPassword) {
            personal?.requireServerManagement()
            require(currentPassword.size in 1..128) { "请输入当前密码" }
            require(newPassword.size in MIN_PASSWORD_CHARS..128) {
                "新密码需为 $MIN_PASSWORD_CHARS–128 个字符"
            }
            require(!currentPassword.contentEquals(newPassword)) { "新密码不能与当前密码相同" }
            val username = requireSignedIn().session.user.username
            when (val proof = api.prelogin(username).toLoginProof()) {
                is LoginProof.DerivedKey -> {
                    val current = deriveAccountKeys(currentPassword, proof.salt, proof.iterations)
                    try {
                        rekeyLocked(RekeyProof.AuthKey(current.authKey), newPassword, PASSWORD_CHANGED_MESSAGE)
                    } finally {
                        current.wipe()
                    }
                }
                LoginProof.Password -> {
                    protocolMemory.requirePasswordMayBeSent(username)
                    // Changing a password does not consent to retiring older clients.
                    changePasswordLegacyLocked(currentPassword, newPassword)
                }
                LoginProof.Legacy -> {
                    protocolMemory.requirePasswordMayBeSent(username)
                    changePasswordLegacyLocked(currentPassword, newPassword)
                }
            }
        }

    /** Retains protocol 1 compatibility and re-wraps its existing vault with the new password. */
    private suspend fun changePasswordLegacyLocked(
        currentPassword: CharArray,
        newPassword: CharArray,
    ) {
        val signedIn = requireSignedIn()
        val remote = authorized { api.getSync(it) }
        remote.payload?.requireSupportedMetadata()
        val cloudKeyVersion = remote.payload?.keyVersion ?: KEY_VERSION
        require(cloudKeyVersion == KEY_VERSION) { "暂不支持这个云端密钥版本" }
        val vaultKey =
            remote.payload?.let { payload ->
                val remoteRecovery = payload.toRecoveryEnvelope()
                withContext(cryptoDispatcher) {
                    val key =
                        runCatching {
                            crypto.unwrapVaultKey(
                                envelope = remoteRecovery,
                                passphrase = currentPassword,
                                aad = payload.recoveryAad(signedIn.session.user.id),
                            )
                        }.getOrElse {
                            throw IllegalArgumentException("当前密码错误或云端加密数据无效")
                        }
                    try {
                        val verifiedPlaintext =
                            crypto.decrypt(
                                key = key,
                                payload =
                                    AesGcmPayload(
                                        nonce = payload.nonce.base64UrlToBytes(),
                                        ciphertext = payload.ciphertext.base64UrlToBytes(),
                                    ),
                                aad =
                                    syncAad(
                                        signedIn.session.user.id,
                                        remote.version,
                                        cloudKeyVersion,
                                    ),
                            )
                        verifiedPlaintext.fill(0)
                        key
                    } catch (error: Throwable) {
                        if (error is CancellationException) throw error
                        key.fill(0)
                        throw IllegalArgumentException("当前密码错误或云端加密数据无效", error)
                    }
                }
            } ?: requireVaultKey()
        try {
            val recovery =
                withContext(cryptoDispatcher) {
                    crypto.wrapVaultKey(
                        vaultKey = vaultKey,
                        passphrase = newPassword,
                        aad =
                            recoveryAad(
                                userId = signedIn.session.user.id,
                                keyVersion = cloudKeyVersion,
                                wrapVersion = WRAP_VERSION,
                                wrapKdf = WRAP_KDF,
                                wrapIterations = VaultCrypto.DEFAULT_PBKDF2_ITERATIONS,
                            ),
                    )
                }
            val auth =
                authorized { accessToken ->
                    api.changePassword(
                        accessToken = accessToken,
                        request =
                            ChangePasswordRequest(
                                currentPassword = currentPassword.concatToString(),
                                newPassword = newPassword.concatToString(),
                                expectedSyncVersion = remote.version,
                                keyVersion = cloudKeyVersion,
                                wrappedVaultKey = recovery.wrappedKey.ciphertext.toBase64Url(),
                                wrapSalt = recovery.salt.toBase64Url(),
                                wrapNonce = recovery.wrappedKey.nonce.toBase64Url(),
                                wrapVersion = recovery.version,
                                wrapKdf = WRAP_KDF,
                                wrapIterations = recovery.iterations,
                                deviceName = deviceModel().take(64),
                            ),
                    )
                }
            acceptAuth(auth)
            storeVault(signedIn.session.user.id, vaultKey, recovery)
            _state.value =
                requireSignedIn().copy(
                    syncVersion = remote.version,
                    cloudHasData = remote.payload != null,
                    message = "登录密码已修改，加密密钥已同步更新",
                )
        } finally {
            vaultKey.fill(0)
        }
    }

    private sealed interface RekeyProof {
        /** A protocol 1 account proves the password itself. */
        class Password(
            val password: CharArray,
        ) : RekeyProof

        /** A protocol 2 account proves the auth key derived from it. */
        class AuthKey(
            val authKey: ByteArray,
        ) : RekeyProof
    }

    /**
     * Replaces the credentials and the vault key in one request: the upgrade to protocol 2 and
     * every protocol 2 password change. The sync document is re-encrypted under the new key as it
     * stands; if another device writes in between, the service refuses and the step is redone
     * against the newer document. Every other device is signed out by the service, because it
     * still holds the retired key.
     */
    private suspend fun rekeyLocked(
        proof: RekeyProof,
        newPassword: CharArray,
        successMessage: String,
    ) {
        val user = requireSignedIn().session.user
        for (attempt in 1..REKEY_ATTEMPTS) {
            val remote = authorized { api.getSync(it) }
            val payload = remote.payload
            val source = payload?.let { decryptForRekeyLocked(remote, it, proof) }
            val document = source?.first
            val localKey = requireVaultKey()
            val keyVersion = maxOf(localKeyVersion(), payload?.keyVersion ?: 0, KEY_VERSION) + 1
            val salt = crypto.randomBytes(ACCOUNT_KDF_SALT_BYTES)
            val keys = deriveAccountKeys(newPassword, salt, ACCOUNT_KDF_MIN_ITERATIONS)
            val vaultKey = crypto.generateVaultKey()
            val migrationId = crypto.randomBytes(32).toBase64Url()
            var committed = false
            try {
                val sync =
                    document?.let { plaintext ->
                        val encrypted =
                            withContext(cryptoDispatcher) {
                                crypto.encrypt(vaultKey, plaintext, syncAad(user.id, remote.version + 1, keyVersion))
                            }
                        PutSyncRequest(
                            baseVersion = remote.version,
                            payload =
                                EncryptedSyncPayload(
                                    keyVersion = keyVersion,
                                    nonce = encrypted.nonce.toBase64Url(),
                                    ciphertext = encrypted.ciphertext.toBase64Url(),
                                ),
                        )
                    }
                val playbackCursor =
                    migratePlaybackLocked(
                        user.id,
                        migrationId,
                        listOfNotNull(source?.second, localKey),
                        maxOf(localKeyVersion(), payload?.keyVersion ?: KEY_VERSION),
                        vaultKey,
                        keyVersion,
                    )
                val request =
                    RekeyRequest(
                        currentPassword = (proof as? RekeyProof.Password)?.password?.concatToString(),
                        currentAuthKey = (proof as? RekeyProof.AuthKey)?.authKey?.toBase64Url(),
                        authKey = keys.authKey.toBase64Url(),
                        kdfSalt = salt.toBase64Url(),
                        kdfIterations = ACCOUNT_KDF_MIN_ITERATIONS,
                        vault = sealVault(vaultKey, keys.wrapKey, keyVersion),
                        sync = sync,
                        deviceName = deviceModel().take(64),
                        playbackMigrationId = migrationId,
                        playbackCursor = playbackCursor,
                    )
                val auth =
                    try {
                        authorized { api.rekey(it, request) }
                    } catch (error: AccountApiException) {
                        if (error.code in setOf("sync_version_conflict", "playback_version_conflict") &&
                            attempt < REKEY_ATTEMPTS
                        ) {
                            continue
                        }
                        throw error
                    }
                committed = true
                acceptAuth(auth)
                storeDerivedVault(user.id, vaultKey, keyVersion)
                protocolMemory.rememberDerivedKey(user.username)
                personalMergedAtVersion = null
                _state.value =
                    requireSignedIn().copy(
                        syncVersion = if (sync != null) remote.version + 1 else remote.version,
                        cloudHasData = payload != null,
                        encryptionUpgradeAvailable = false,
                        message = successMessage,
                    )
                return
            } catch (error: AccountApiException) {
                if (!committed &&
                    error.code in setOf("sync_version_conflict", "playback_version_conflict") &&
                    attempt < REKEY_ATTEMPTS
                ) {
                    continue
                }
                throw error
            } finally {
                if (!committed) {
                    com.yfuse.core.util.suspendRunCatching {
                        authorized {
                            api.discardPlaybackRekey(
                                it,
                                migrationId,
                            )
                        }
                    }
                }
                document?.fill(0)
                source?.second?.fill(0)
                localKey.fill(0)
                keys.wipe()
                vaultKey.fill(0)
            }
        }
    }

    /**
     * The sync document's plaintext under the key it was written with. This device's key is tried
     * first; for a protocol 1 account the cloud copy's own password wrap is the fallback, because
     * the local key may be one generated against an empty cloud before another device uploaded.
     */
    private suspend fun decryptForRekeyLocked(
        remote: SyncResponse,
        payload: EncryptedSyncPayload,
        proof: RekeyProof,
    ): Pair<ByteArray, ByteArray> {
        payload.requireSupportedMetadata()
        val userId = requireSignedIn().session.user.id
        if (payload.keyVersion == localKeyVersion()) {
            secureStore.get(KEY_VAULT_KEY)?.let { local ->
                try {
                    openSyncDocument(local, remote, payload, userId)?.let { return it to local.copyOf() }
                } finally {
                    local.fill(0)
                }
            }
        }
        require(proof is RekeyProof.Password && payload.wrapVersion != null) {
            "云端数据无法用本机密钥打开，请退出后重新登录"
        }
        val cloudKey =
            withContext(cryptoDispatcher) {
                runCatching {
                    crypto.unwrapVaultKey(
                        envelope = payload.toRecoveryEnvelope(),
                        passphrase = proof.password,
                        aad = payload.recoveryAad(userId),
                    )
                }.getOrElse { error ->
                    if (error is CancellationException) throw error
                    throw IllegalArgumentException("当前密码错误或云端加密数据无效", error)
                }
            }
        return try {
            val plaintext =
                openSyncDocument(cloudKey, remote, payload, userId)
                    ?: throw IllegalArgumentException("当前密码错误或云端加密数据无效")
            plaintext to cloudKey
        } catch (failure: Throwable) {
            cloudKey.fill(0)
            throw failure
        }
    }

    /** Reads the complete relay even when this device has never enabled playback synchronization. */
    private suspend fun migratePlaybackLocked(
        userId: String,
        migrationId: String,
        oldKeys: List<ByteArray>,
        oldVersion: Int,
        newKey: ByteArray,
        newVersion: Int,
    ): Long {
        try {
            authorized { api.stagePlaybackRekey(it, PlaybackRekeyBatch(migrationId, newVersion)) }
        } catch (error: AccountApiException) {
            if (error.status == HttpStatusCode.NotFound || error.status == HttpStatusCode.MethodNotAllowed) {
                throw IllegalStateException("账号服务尚不支持无损更换密钥，请先升级服务端；原密钥和云端数据已保留", error)
            }
            throw error
        }
        var cursor = 0L
        val seen = hashSetOf<String>()
        var ciphertextBytes = 0L
        while (true) {
            val page = authorized { api.pullPlaybackForRekey(it, cursor) }
            require(page.cursor >= cursor && (!page.hasMore || page.cursor > cursor)) { "播放记录迁移游标无效" }
            val items = mutableListOf<PlaybackRekeyItem>()

            suspend fun flush() {
                if (items.isNotEmpty()) {
                    authorized {
                        api.stagePlaybackRekey(
                            it,
                            PlaybackRekeyBatch(migrationId, newVersion, items.toList()),
                        )
                    }
                    items.clear()
                }
            }
            for (entity in page.changes) {
                require(
                    entity.cursor > cursor && entity.cursor <= page.cursor && seen.add(entity.entityKey),
                ) { "播放记录迁移版本冲突，请重试" }
                require(seen.size <= 1_024) { "播放记录数量超过迁移上限" }
                ciphertextBytes += entity.ciphertext.base64UrlToBytes().size
                require(ciphertextBytes <= 64L * 1024 * 1024) { "播放记录大小超过迁移上限" }
                val replacement =
                    withContext(cryptoDispatcher) {
                        reencryptPlayback(userId, entity, oldKeys, oldVersion, newKey, newVersion)
                    }
                val item = PlaybackRekeyItem(entity.entityKey, entity.cursor, replacement)
                // Includes JSON metadata and escaping; stays below the existing HTTP body cap.
                val candidate = PlaybackRekeyBatch(migrationId, newVersion, items + item)
                if (items.size == 64 || json.encodeToString(candidate).encodeToByteArray().size > 300 * 1024) flush()
                items += item
            }
            flush()
            cursor = page.cursor
            if (!page.hasMore) return cursor
        }
    }

    private fun reencryptPlayback(
        userId: String,
        entity: EncryptedPlaybackEntity,
        oldKeys: List<ByteArray>,
        oldVersion: Int,
        newKey: ByteArray,
        newVersion: Int,
    ): EncryptedPlaybackEntity {
        require(entity.schemaVersion == 1 && entity.algorithm == "AES-256-GCM" && entity.keyVersion == oldVersion) {
            "暂不支持这个播放记录加密版本，请更新 Yfuse"
        }
        val encrypted = AesGcmPayload(entity.nonce.base64UrlToBytes(), entity.ciphertext.base64UrlToBytes())
        require(encrypted.ciphertext.size <= 96 * 1024 + 16)
        var plaintext: ByteArray? = null
        var sourceKey: ByteArray? = null
        for (key in oldKeys) {
            try {
                plaintext =
                    crypto.decrypt(key, encrypted, "yfuse-playback:v1:$userId:${entity.entityKey}".encodeToByteArray())
                sourceKey = key
                break
            } catch (_: VaultAuthenticationException) {
                // Legacy devices may have generated distinct keys before a main sync was uploaded.
            }
        }
        val clear = requireNotNull(plaintext) { "云端播放记录无法解密，已保留原密钥和所有云端数据" }
        try {
            val document = json.decodeFromString<PlaybackSyncDocument>(clear.decodeToString())
            require(document.schemaVersion == 1)
            val identity =
                if (document.state.profileId == com.yfuse.core.personal.DEFAULT_PERSONAL_PROFILE) {
                    document.state.mediaKey
                } else {
                    "profile:${document.state.profileId}\u0000${document.state.mediaKey}"
                }

            fun opaqueKey(key: ByteArray): String {
                val digest = crypto.hmacSha256(key, "yfuse-playback-entity-v1\u0000$identity".encodeToByteArray())
                return try {
                    digest.toBase64Url()
                } finally {
                    digest.fill(0)
                }
            }
            require(opaqueKey(requireNotNull(sourceKey)) == entity.entityKey) { "播放记录身份验证失败" }
            val entityKey = opaqueKey(newKey)
            // Re-encrypt the original bytes, including fields introduced by newer clients.
            val replacement = crypto.encrypt(newKey, clear, "yfuse-playback:v1:$userId:$entityKey".encodeToByteArray())
            return entity.copy(
                entityKey = entityKey,
                keyVersion = newVersion,
                nonce = replacement.nonce.toBase64Url(),
                ciphertext = replacement.ciphertext.toBase64Url(),
                cursor = 0L,
            )
        } finally {
            clear.fill(0)
        }
    }

    /** Null when [key] is not the one the document was encrypted with. */
    private suspend fun openSyncDocument(
        key: ByteArray,
        remote: SyncResponse,
        payload: EncryptedSyncPayload,
        userId: String,
    ): ByteArray? =
        withContext(cryptoDispatcher) {
            try {
                crypto.decrypt(
                    key = key,
                    payload =
                        AesGcmPayload(
                            nonce = payload.nonce.base64UrlToBytes(),
                            ciphertext = payload.ciphertext.base64UrlToBytes(),
                        ),
                    aad = syncAad(userId, remote.version, payload.keyVersion),
                )
            } catch (_: VaultAuthenticationException) {
                null
            }
        }

    private suspend fun deriveAccountKeys(
        password: CharArray,
        salt: ByteArray,
        iterations: Int,
    ): AccountKeys = withContext(cryptoDispatcher) { crypto.deriveAccountKeys(password, salt, iterations) }

    private fun sealVault(
        vaultKey: ByteArray,
        wrapKey: ByteArray,
        keyVersion: Int,
    ): VaultEnvelope {
        val wrapped = crypto.wrapAccountVaultKey(vaultKey, wrapKey, keyVersion)
        return VaultEnvelope(
            keyVersion = keyVersion,
            wrapVersion = ACCOUNT_VAULT_WRAP_VERSION,
            nonce = wrapped.nonce.toBase64Url(),
            wrappedKey = wrapped.ciphertext.toBase64Url(),
        )
    }

    private fun openVault(
        envelope: VaultEnvelope,
        wrapKey: ByteArray,
    ): ByteArray {
        require(envelope.wrapVersion == ACCOUNT_VAULT_WRAP_VERSION && envelope.keyVersion in 1..MAX_KEY_VERSION) {
            "暂不支持这个加密密钥库版本，请更新 Yfuse"
        }
        return crypto.unwrapAccountVaultKey(
            wrapped = AesGcmPayload(envelope.nonce.base64UrlToBytes(), envelope.wrappedKey.base64UrlToBytes()),
            wrapKey = wrapKey,
            keyVersion = envelope.keyVersion,
        )
    }

    suspend fun updateProfile(
        nickname: String,
        avatarId: Int,
    ): Result<Unit> =
        guarded {
            val updated =
                authorized {
                    api.updateProfile(
                        accessToken = it,
                        nickname = nickname.trim(),
                        avatarId = avatarId,
                    )
                }
            val current = requireSignedIn()
            _state.value = current.copy(session = current.session.copy(user = updated), message = null)
            watch.setProfile(updated.nickname, updated.avatarId)
        }

    suspend fun logout(): Result<Unit> =
        guarded(onFailure = {}) {
            personal?.requireServerManagement()
            val access = (_state.value as? AccountState.SignedIn)?.session?.accessToken
            if (access != null) {
                com.yfuse.core.util
                    .suspendRunCatching { api.logout(access) }
            }
            clearAccountSecrets()
            setSignedOut()
        }

    suspend fun sessions(): Result<List<AccountDeviceSession>> = guarded(onFailure = {}) { authorized(api::sessions) }

    suspend fun issueInvite(): Result<IssuedInviteCode> =
        guarded(
            onFailure = { error ->
                if (error is AccountApiException && error.status == HttpStatusCode.Forbidden) {
                    removeInviteCapability()
                }
                recordFailure(error)
            },
        ) {
            val signedIn = requireSignedIn()
            require(signedIn.session.user.canIssueInvites()) {
                "你没有生成邀请码的权限"
            }
            authorized(api::issueInvite).also { issued ->
                require(issued.code.length in 12..128) { "服务器返回的邀请码无效" }
                require(issued.expiresAtEpochMs > nowEpochMs()) { "服务器返回的邀请码已过期" }
            }
        }

    suspend fun revokeSession(sessionId: String): Result<Unit> =
        guarded {
            requireSignedIn()
            personal?.requireServerManagement()
            val target =
                authorized(api::sessions).firstOrNull { it.id == sessionId }
                    ?: error("设备会话不存在")
            authorized { api.revokeSession(it, sessionId) }
            if (target.current) {
                clearAccountSecrets()
                setSignedOut()
            } else {
                // Read after the requests: the state taken before them may be out of date by now.
                _state.value = requireSignedIn().copy(message = "设备已退出")
            }
        }

    suspend fun revokeOtherSessions(): Result<Unit> =
        guarded {
            personal?.requireServerManagement()
            authorized(api::revokeOtherSessions)
            _state.value = requireSignedIn().copy(message = "其他设备已全部退出")
        }

    suspend fun revokeAllSessions(): Result<Unit> =
        guarded(onFailure = {}) {
            personal?.requireServerManagement()
            authorized(api::revokeAllSessions)
            clearAccountSecrets()
            setSignedOut()
        }

    suspend fun exportAccount(): Result<String> =
        guarded {
            personal?.requireServerManagement()
            val value = authorized(api::exportAccount)
            json.encodeToString(value)
        }

    suspend fun deleteAccount(password: CharArray): Result<Unit> =
        guarded(password) {
            personal?.requireServerManagement()
            require(password.isNotEmpty()) { "请输入当前密码" }
            val username = requireSignedIn().session.user.username
            when (val proof = api.prelogin(username).toLoginProof()) {
                is LoginProof.DerivedKey -> {
                    val keys = deriveAccountKeys(password, proof.salt, proof.iterations)
                    try {
                        authorized { api.deleteAccountV2(it, keys.authKey.toBase64Url()) }
                    } finally {
                        keys.wipe()
                    }
                }
                else -> {
                    protocolMemory.requirePasswordMayBeSent(username)
                    authorized { api.deleteAccount(it, password.concatToString()) }
                }
            }
            // The name is free again, and whoever registers it next owes nothing to this account.
            protocolMemory.forget(username)
            clearAccountSecrets()
            setSignedOut()
        }

    private suspend fun restoreSession(attempt: Long) {
        mutex.withLock {
            var restoringCredentials = true
            runCatching {
                val refresh = secureStore.get(KEY_REFRESH_TOKEN)?.decodeToString()
                if (refresh.isNullOrBlank()) {
                    setSignedOut()
                    return@runCatching
                }
                val auth =
                    withTimeout(restoreRequestTimeoutMillis) {
                        requestRefresh(refresh)
                    }
                acceptAuth(auth)
                restoringCredentials = false
                val remote =
                    withTimeout(restoreRequestTimeoutMillis) {
                        authorized { api.getSync(it) }
                    }
                val localVaultKey = secureStore.get(KEY_VAULT_KEY)
                if (localVaultKey == null) {
                    // The session itself is still good; only the sync key is missing, which is
                    // what a registration that failed to finish its vault leaves behind. Signing
                    // out here looked to the user like the login had never been saved.
                    _state.value =
                        requireSignedIn().copy(
                            syncVersion = remote.version,
                            cloudHasData = remote.payload != null,
                            syncing = false,
                            message = "本机同步密钥缺失，请重新登录一次以恢复同步",
                        )
                    return@runCatching
                }
                try {
                    require(localVaultKey.size == VaultCrypto.AES_KEY_SIZE_BYTES) {
                        "本机同步密钥无效"
                    }
                } finally {
                    localVaultKey.fill(0)
                }
                // Repair a vault whose wrap entries were lost, so the next sync does not report a
                // missing key for material the server can hand back. Protocol 2 keeps no wrap here.
                val derivedKeys = usesDerivedKeys()
                if (!derivedKeys && readStoredRecovery() == null) healLocalWrapFromCloud(remote.payload)
                require(remote.version >= 0L) { "云端同步版本无效" }
                _state.value =
                    requireSignedIn().copy(
                        syncVersion = remote.version,
                        cloudHasData = remote.payload != null,
                        message =
                            if (remote.payload == null) {
                                "云端暂无数据，可手动上传"
                            } else {
                                "云端版本 ${remote.version} 已就绪，点“恢复云端”后才会覆盖本机"
                            },
                    )
            }.onFailure { error ->
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                if (!restoringCredentials && _state.value is AccountState.SignedOut) return@onFailure
                val phase = if (restoringCredentials) "refresh" else "sync"
                if (
                    restoringCredentials &&
                    (
                        error is SecureStoreCorruptedException ||
                            error is AccountApiException &&
                            error.status == HttpStatusCode.Unauthorized
                    )
                ) {
                    logRestoreFailure(error, phase = phase, outcome = "signed_out", attempt = attempt)
                    runCatching { clearAccountSecrets() }
                    setSignedOut()
                } else {
                    val current = _state.value as? AccountState.SignedIn
                    if (current != null) {
                        logRestoreFailure(error, phase = phase, outcome = "signed_in_without_cloud", attempt = attempt)
                        _state.value =
                            current.copy(
                                syncing = false,
                                message = "已登录，暂时无法读取云端数据",
                            )
                    } else {
                        logRestoreFailure(error, phase = phase, outcome = "retryable", attempt = attempt)
                        _state.value = AccountState.RestoreFailed(restoreFailureMessage(error))
                    }
                }
            }
        }
    }

    /**
     * The diagnostic package used to carry nothing about the account page: a device that showed
     * "暂时无法恢复账号" exported a log with no account entry at all, so the cause (server down,
     * expired refresh token, timeout) could only be guessed. Tokens never enter the log; the
     * status and exception type are enough to tell those apart.
     */
    private fun logRestoreFailure(
        error: Throwable,
        phase: String,
        outcome: String,
        attempt: Long,
    ) {
        AppLog.warning(
            category = "account",
            event = "restore_failed",
            message = "Account session restore failed",
            throwable = error,
            attributes =
                mapOf(
                    "attempt" to attempt.toString(),
                    "phase" to phase,
                    "reason" to restoreFailureReason(error),
                    "outcome" to outcome,
                ),
        )
    }

    private suspend fun validAccessTokenForWatch(): String? =
        if (!enabled) {
            null
        } else {
            detached {
                mutex.withLock {
                    if (_state.value !is AccountState.SignedIn) return@withLock null
                    authorized { it }
                }
            }
        }

    private suspend fun refreshAccessTokenForWatch(): String? =
        if (!enabled) {
            null
        } else {
            detached {
                mutex.withLock {
                    if (_state.value !is AccountState.SignedIn) return@withLock null
                    refreshLocked().session.accessToken
                }
            }
        }

    private suspend fun uploadLocked(
        baseVersion: Long,
        vaultKey: ByteArray,
        remotePayload: EncryptedSyncPayload?,
        /** Null for an automatic merge: it announces nothing, and the old message named the old version. */
        successMessage: String? = "已安全同步",
        snapshotOverride: CloudSyncSnapshotV1? = null,
        /** The cloud copy's fields, so the ones this build does not know are carried forward. */
        previousFields: JsonObject? = null,
    ) {
        val signedIn = requireSignedIn()
        val derivedKeys = usesDerivedKeys()
        val keyVersion = localKeyVersion()
        // Protocol 2 keeps the wrapped key in the account's vault record, never in the document.
        // Under protocol 1 the wrap only opens with the account password, so the copy the server
        // already holds is as good as the local one. Rebuild from it when this device's copy is
        // gone, and fall back to letting the server carry its own wrap forward rather than refusing.
        val recovery = if (derivedKeys) null else readStoredRecovery() ?: healLocalWrapFromCloud(remotePayload)
        require(derivedKeys || recovery != null || remotePayload?.keyVersion == KEY_VERSION) {
            "本机缺少同步密钥信息，请重新登录后再上传"
        }
        // Keep the previous message in place. Dropping it here and restoring it a moment later
        // collapses and re-expands the card, which reads as the whole screen flashing.
        _state.value = signedIn.copy(syncing = true)
        val snapshot = snapshotOverride ?: withContext(mutationDispatcher) { captureSnapshot() }
        val nextVersion = baseVersion + 1
        val encrypted =
            withContext(cryptoDispatcher) {
                val plaintext =
                    requireNotNull(encodeSyncDocument(encodeCloudSyncDocument(json, snapshot, previousFields))) {
                        "同步数据压缩后仍超出云端 ${MAX_SYNC_CIPHERTEXT_BYTES / 1024} KB 上限，" +
                            "其中${snapshot.largestPartName(json)}占用最多"
                    }
                try {
                    crypto.encrypt(
                        key = vaultKey,
                        plaintext = plaintext,
                        aad = syncAad(signedIn.session.user.id, nextVersion, keyVersion),
                    )
                } finally {
                    plaintext.fill(0)
                }
            }
        val payload =
            EncryptedSyncPayload(
                keyVersion = keyVersion,
                nonce = encrypted.nonce.toBase64Url(),
                ciphertext = encrypted.ciphertext.toBase64Url(),
                wrappedVaultKey = recovery?.wrappedKey?.ciphertext?.toBase64Url(),
                wrapSalt = recovery?.salt?.toBase64Url(),
                wrapNonce = recovery?.wrappedKey?.nonce?.toBase64Url(),
                wrapVersion = recovery?.version,
                wrapKdf = recovery?.let { WRAP_KDF },
                wrapIterations = recovery?.iterations,
            )
        val response = authorized { api.putSync(it, baseVersion, payload) }
        val current = requireSignedIn()
        _state.value =
            current.copy(
                syncVersion = response.version,
                cloudHasData = true,
                syncing = false,
                lastSyncedAtEpochMs = response.updatedAtEpochMs ?: nowEpochMs(),
                message = successMessage,
            )
    }

    private suspend fun decryptAndApplyLocked(
        remote: SyncResponse,
        vaultKey: ByteArray,
        expectedLocalPlaintext: String? = null,
        consent: PartialRestore? = null,
    ) {
        val signedIn = requireSignedIn()
        val payload = requireNotNull(remote.payload) { "云端同步数据为空" }
        payload.requireSupportedMetadata()
        requireLocalKeyVersion(payload)
        val plaintextBytes =
            withContext(cryptoDispatcher) {
                crypto.decrypt(
                    key = vaultKey,
                    payload =
                        AesGcmPayload(
                            nonce = payload.nonce.base64UrlToBytes(),
                            ciphertext = payload.ciphertext.base64UrlToBytes(),
                        ),
                    aad = syncAad(signedIn.session.user.id, remote.version, payload.keyVersion),
                )
            }
        try {
            val decoded = json.decodeFromString<CloudSyncSnapshotV1>(decodeSyncDocument(plaintextBytes))
            val problems = decoded.oversizedParts()
            if (consent != null) {
                require(
                    consent.owner == signedIn.session.user.id &&
                        consent.version == remote.version &&
                        consent.parts == problems,
                ) { "云端版本已变化，请重新核对" }
            } else if (problems.isNotEmpty()) {
                throw PartialRestore(signedIn.session.user.id, remote.version, problems)
            }
            val snapshot = if (problems.isEmpty()) decoded else decoded.omitOversizedParts()
            withContext(mutationDispatcher) {
                val localChanged =
                    expectedLocalPlaintext != null &&
                        json.encodeToString(captureSnapshot()) != expectedLocalPlaintext
                if (localChanged) {
                    error("同步期间本机设置发生变化，已取消云端覆盖，请重试")
                }
                // This synchronous apply now runs on the same serial dispatcher as Compose UI
                // mutations, so no server edit can interleave after the second snapshot check.
                applyCloudSyncSnapshot(
                    snapshot,
                    registry,
                    theme,
                    userAgent,
                    watch,
                    danmaku,
                    skip,
                    serverSync,
                    calendarFollows,
                    personal,
                ).getOrThrow()
                snapshot.personal?.let { personal?.finishSync(it, remote.updatedAtEpochMs ?: nowEpochMs()) }
            }
            _state.value =
                signedIn.copy(
                    syncVersion = remote.version,
                    cloudHasData = true,
                    syncing = false,
                    lastSyncedAtEpochMs = remote.updatedAtEpochMs ?: nowEpochMs(),
                    message = if (problems.isEmpty()) "已从云端恢复" else "已恢复可用分类，保留本机超限分类",
                )
        } finally {
            plaintextBytes.fill(0)
        }
    }

    private fun acceptAuth(auth: AuthResponse) {
        if ((_state.value as? AccountState.SignedIn)?.session?.user?.id != auth.user.id) personalMergedAtVersion = null
        secureStore.put(KEY_REFRESH_TOKEN, auth.refreshToken.encodeToByteArray())
        secureStore.remove(KEY_PENDING_REFRESH)
        watch.setProfile(auth.user.nickname, auth.user.avatarId)
        personal?.bindAccount(auth.user.id)
        val previous = _state.value as? AccountState.SignedIn
        _state.value =
            AccountState.SignedIn(
                session =
                    AccountSession(
                        user = auth.user,
                        accessToken = auth.accessToken,
                        accessExpiresAtEpochMs = auth.accessExpiresAtEpochMs,
                        refreshExpiresAtEpochMs = auth.refreshExpiresAtEpochMs,
                    ),
                syncVersion = previous?.syncVersion ?: 0,
                cloudHasData = previous?.cloudHasData ?: false,
                lastSyncedAtEpochMs = previous?.lastSyncedAtEpochMs,
                encryptionUpgradeAvailable =
                    previous?.encryptionUpgradeAvailable == true && previous.session.user.id == auth.user.id,
            )
        accessTokenSource.markAvailable(auth.user.id)
    }

    private fun removeInviteCapability() {
        val current = _state.value as? AccountState.SignedIn ?: return
        val user = current.session.user
        if (INVITE_ISSUE_CAPABILITY !in user.capabilities) return
        _state.value =
            current.copy(
                session =
                    current.session.copy(
                        user =
                            user.copy(
                                capabilities = user.capabilities - INVITE_ISSUE_CAPABILITY,
                            ),
                    ),
            )
    }

    private fun setSignedOut() {
        personalMergedAtVersion = null
        personal?.bindAccount(null)
        _state.value = AccountState.SignedOut
        accessTokenSource.markUnavailable()
    }

    private suspend fun <T> authorized(block: suspend (String) -> T): T {
        backendAccess.requireEnabled(BackendFeature.Account)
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

    private suspend fun refreshLocked(): AccountState.SignedIn {
        val token = secureStore.get(KEY_REFRESH_TOKEN)?.decodeToString()?.takeIf(String::isNotBlank)
        if (token == null) {
            runCatching { clearAccountSecrets() }
            setSignedOut()
            error("登录状态已失效，请重新登录")
        }
        try {
            acceptAuth(requestRefresh(token))
        } catch (error: AccountApiException) {
            if (error.status == HttpStatusCode.Unauthorized) {
                clearAccountSecrets()
                setSignedOut()
            }
            throw error
        }
        return requireSignedIn()
    }

    private suspend fun requestRefresh(token: String): AuthResponse {
        val stored = secureStore.get(KEY_PENDING_REFRESH)?.decodeToString()
        val pending =
            stored
                ?.let { json.decodeFromString<PendingAccountRefresh>(it) }
                ?.takeIf { it.refreshToken == token }
                ?: PendingAccountRefresh(
                    refreshToken = token,
                    requestId =
                        crypto.generateVaultKey().let { bytes ->
                            try {
                                bytes.toBase64Url()
                            } finally {
                                bytes.fill(0)
                            }
                        },
                )
        // Persist before sending, and reuse after timeout, process death, or a failed token write.
        secureStore.put(KEY_PENDING_REFRESH, json.encodeToString(pending).encodeToByteArray())
        return api.refresh(token, deviceModel().take(64), pending.requestId)
    }

    /**
     * Writes the vault key last, so its presence means the whole bundle landed. A half-written
     * vault is rolled back instead of being left for the next sync to trip over.
     */
    private fun storeVault(
        userId: String,
        vaultKey: ByteArray,
        recovery: RecoveryKeyEnvelope,
    ) {
        try {
            secureStore.remove(KEY_AUTH_PROTOCOL)
            secureStore.remove(KEY_VAULT_KEY_VERSION)
            storeWrap(recovery)
            secureStore.put(KEY_VAULT_USER_ID, userId.encodeToByteArray())
            secureStore.put(KEY_VAULT_KEY, vaultKey)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            runCatching { clearVaultSecrets() }
            throw error
        }
    }

    /**
     * Protocol 2: the key and the version it encrypts under; the wrapped copy lives with the
     * account service. The previous key is removed first and the new one written last, so an
     * interrupted write can never pair a key with another key's version.
     */
    private fun storeDerivedVault(
        userId: String,
        vaultKey: ByteArray,
        keyVersion: Int,
    ) {
        try {
            secureStore.remove(KEY_VAULT_KEY)
            listOf(
                KEY_WRAP_SALT,
                KEY_WRAP_NONCE,
                KEY_WRAPPED_VAULT,
                KEY_WRAP_VERSION,
                KEY_WRAP_KDF,
                KEY_WRAP_ITERATIONS,
            ).forEach { secureStore.remove(it) }
            secureStore.put(KEY_AUTH_PROTOCOL, ACCOUNT_PROTOCOL_DERIVED_KEY.toString().encodeToByteArray())
            secureStore.put(KEY_VAULT_KEY_VERSION, keyVersion.toString().encodeToByteArray())
            secureStore.put(KEY_VAULT_USER_ID, userId.encodeToByteArray())
            secureStore.put(KEY_VAULT_KEY, vaultKey)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            runCatching { clearVaultSecrets() }
            throw error
        }
    }

    private fun usesDerivedKeys(): Boolean =
        secureStore.get(KEY_AUTH_PROTOCOL)?.decodeToString() == ACCOUNT_PROTOCOL_DERIVED_KEY.toString()

    private fun localKeyVersion(): Int =
        secureStore.get(KEY_VAULT_KEY_VERSION)?.decodeToString()?.toIntOrNull() ?: KEY_VERSION

    /** A document under any other key version was written after this device's key was retired. */
    private fun requireLocalKeyVersion(payload: EncryptedSyncPayload) {
        require(payload.keyVersion == localKeyVersion()) { "云端数据已换用新的加密密钥，请退出后重新登录" }
    }

    /** Every sign-out wipes the account's secrets but keeps what protects the password next time. */
    private fun clearAccountSecrets() {
        // Never delete then rewrite downgrade protection: a failed write would silently lose it.
        secureStore.remove(KEY_REFRESH_TOKEN)
        secureStore.remove(KEY_PENDING_REFRESH)
        clearVaultSecrets()
    }

    private fun storeWrap(recovery: RecoveryKeyEnvelope) {
        secureStore.put(KEY_WRAP_SALT, recovery.salt)
        secureStore.put(KEY_WRAP_NONCE, recovery.wrappedKey.nonce)
        secureStore.put(KEY_WRAPPED_VAULT, recovery.wrappedKey.ciphertext)
        secureStore.put(KEY_WRAP_VERSION, recovery.version.toString().encodeToByteArray())
        secureStore.put(KEY_WRAP_KDF, WRAP_KDF.encodeToByteArray())
        secureStore.put(KEY_WRAP_ITERATIONS, recovery.iterations.toString().encodeToByteArray())
    }

    private fun readStoredRecovery(): RecoveryKeyEnvelope? {
        val salt = secureStore.get(KEY_WRAP_SALT) ?: return null
        val nonce = secureStore.get(KEY_WRAP_NONCE) ?: return null
        val wrapped = secureStore.get(KEY_WRAPPED_VAULT) ?: return null
        val version =
            secureStore.get(KEY_WRAP_VERSION)?.decodeToString()?.toIntOrNull()
                ?: return null
        val kdf = secureStore.get(KEY_WRAP_KDF)?.decodeToString() ?: return null
        val iterations =
            secureStore.get(KEY_WRAP_ITERATIONS)?.decodeToString()?.toIntOrNull()
                ?: return null
        if (version != WRAP_VERSION || kdf != WRAP_KDF) return null
        // Sizes and iteration bounds are enforced by the envelope itself; treat a stored bundle
        // that no longer satisfies them as absent so the cloud copy can replace it.
        return runCatching {
            RecoveryKeyEnvelope(
                version = version,
                salt = salt,
                iterations = iterations,
                wrappedKey = AesGcmPayload(nonce, wrapped),
            )
        }.getOrNull()
    }

    /** Restores the local key-wrap entries from the copy the sync response already carries. */
    private fun healLocalWrapFromCloud(payload: EncryptedSyncPayload?): RecoveryKeyEnvelope? {
        if (payload == null || payload.keyVersion != KEY_VERSION) return null
        val recovery = runCatching { payload.toRecoveryEnvelope() }.getOrNull() ?: return null
        runCatching { storeWrap(recovery) }
        return recovery
    }

    private suspend fun initializeEmptyVaultLocked(
        userId: String,
        password: CharArray,
    ) {
        val vaultKey = crypto.generateVaultKey()
        try {
            val recovery =
                withContext(cryptoDispatcher) {
                    crypto.wrapVaultKey(
                        vaultKey = vaultKey,
                        passphrase = password,
                        aad =
                            recoveryAad(
                                userId = userId,
                                keyVersion = KEY_VERSION,
                                wrapVersion = WRAP_VERSION,
                                wrapKdf = WRAP_KDF,
                                wrapIterations = VaultCrypto.DEFAULT_PBKDF2_ITERATIONS,
                            ),
                    )
                }
            storeVault(userId, vaultKey, recovery)
        } finally {
            vaultKey.fill(0)
        }
    }

    private fun clearVaultSecrets() {
        listOf(
            KEY_VAULT_KEY,
            KEY_VAULT_USER_ID,
            KEY_VAULT_KEY_VERSION,
            KEY_AUTH_PROTOCOL,
            KEY_WRAP_SALT,
            KEY_WRAP_NONCE,
            KEY_WRAPPED_VAULT,
            KEY_WRAP_VERSION,
            KEY_WRAP_KDF,
            KEY_WRAP_ITERATIONS,
        ).forEach { secureStore.remove(it) }
    }

    /** Reads every synced setting. Call it on [mutationDispatcher], the one that mutates them. */
    private fun captureSnapshot(): CloudSyncSnapshotV1 =
        captureCloudSyncSnapshot(
            registry,
            theme,
            userAgent,
            watch,
            danmaku,
            skip,
            serverSync,
            calendarFollows,
            personal,
        )

    private suspend fun capturePlaintext(): String {
        // Only the snapshot read has to share the UI's serial dispatcher. Serializing it there
        // too would block the main thread for the whole encode, which janks the sync screen.
        val snapshot = withContext(mutationDispatcher) { captureSnapshot() }
        return withContext(cryptoDispatcher) { json.encodeToString(snapshot) }
    }

    private fun EncryptedSyncPayload.toRecoveryEnvelope(): RecoveryKeyEnvelope {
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

    private fun EncryptedSyncPayload.requireSupportedMetadata() {
        require(
            schemaVersion == SYNC_SCHEMA_VERSION &&
                algorithm == "AES-256-GCM" &&
                keyVersion in KEY_VERSION..MAX_KEY_VERSION,
        ) { "暂不支持这个加密数据版本" }
    }

    private fun EncryptedSyncPayload.recoveryAad(userId: String): ByteArray =
        recoveryAad(
            userId = userId,
            keyVersion = keyVersion,
            wrapVersion = requireNotNull(wrapVersion) { "云端缺少密钥恢复版本" },
            wrapKdf = requireNotNull(wrapKdf) { "云端缺少密钥恢复算法" },
            wrapIterations = requireNotNull(wrapIterations) { "云端缺少密钥恢复参数" },
        )

    private fun requireSignedIn(): AccountState.SignedIn =
        _state.value as? AccountState.SignedIn ?: error("请先登录 Yfuse 账号")

    private fun requireVaultKey(): ByteArray {
        val userId = requireSignedIn().session.user.id
        val vaultKey = secureStore.get(KEY_VAULT_KEY) ?: error("本机缺少同步密钥，请重新登录")
        require(vaultKey.size == VaultCrypto.AES_KEY_SIZE_BYTES) { "本机同步密钥无效，请重新登录" }
        when (secureStore.get(KEY_VAULT_USER_ID)?.decodeToString()) {
            // Installs that predate the owner tag hold a vault for the account that stored it.
            null -> secureStore.put(KEY_VAULT_USER_ID, userId.encodeToByteArray())
            userId -> Unit
            else -> {
                vaultKey.fill(0)
                error("本机保存的是其他账号的同步密钥，请重新登录")
            }
        }
        return vaultKey
    }

    private fun recordFailure(error: Throwable) {
        val current = _state.value as? AccountState.SignedIn ?: return
        val message =
            when (error) {
                is AccountApiException ->
                    when (error.code) {
                        "invalid_credentials" -> "账号或密码错误"
                        "current_password_invalid" -> "当前密码错误"
                        "password_invalid" -> "新密码不符合要求"
                        "username_unavailable" -> "这个账号名已被使用"
                        "sync_version_conflict" -> "云端已有更新，请先从云端恢复"
                        "rate_limited" -> "尝试次数过多，请稍后再试"
                        "invite_invalid" -> "邀请码无效或已使用"
                        "forbidden" -> "你没有生成邀请码的权限"
                        "sync_key_version_conflict" -> "云端数据已换用新的加密密钥，请退出后重新登录"
                        "vault_key_version_conflict" -> "加密密钥已在其他设备更换，请退出后重新登录"
                        else -> error.message
                    }
                else -> error.message ?: "账号同步失败"
            }
        _state.value = current.copy(syncing = false, message = message)
    }

    private fun validateCredentials(
        username: String,
        password: CharArray,
    ) {
        val normalized = username.trim()
        require(USERNAME_PATTERN.matches(normalized)) {
            "账号名需为 3–40 位字母、数字、点、横线或下划线，且以字母或数字开头"
        }
        require(password.size in MIN_PASSWORD_CHARS..128) { "密码需为 $MIN_PASSWORD_CHARS–128 个字符" }
    }

    private fun syncAad(
        userId: String,
        version: Long,
        keyVersion: Int,
    ): ByteArray = "yfuse-sync:v$SYNC_SCHEMA_VERSION:$userId:$version:$keyVersion".encodeToByteArray()

    private fun recoveryAad(
        userId: String,
        keyVersion: Int,
        wrapVersion: Int,
        wrapKdf: String,
        wrapIterations: Int,
    ): ByteArray =
        "yfuse-vault-key:v1:$userId:$keyVersion:$wrapVersion:$wrapKdf:$wrapIterations"
            .encodeToByteArray()

    private companion object {
        const val MIN_PASSWORD_CHARS = 8
        const val KEY_VERSION = 1
        const val FIRST_KEY_VERSION = 1
        const val MAX_KEY_VERSION = 1_000_000
        const val REKEY_ATTEMPTS = 3
        const val KEY_AUTH_PROTOCOL = "account_auth_protocol"
        const val KEY_VAULT_KEY_VERSION = "vault_key_version"
        const val UPGRADED_MESSAGE = "账号已升级为更安全的登录方式，其他设备需要重新登录"
        const val PASSWORD_CHANGED_MESSAGE = "登录密码已修改，加密密钥已更换，其他设备需要重新登录"
        const val KEY_REFRESH_TOKEN = "refresh_token"
        const val KEY_PENDING_REFRESH = "pending_refresh"
        const val KEY_VAULT_KEY = "vault_key"
        const val KEY_VAULT_USER_ID = "vault_user_id"
        const val KEY_WRAP_SALT = "vault_wrap_salt"
        const val KEY_WRAP_NONCE = "vault_wrap_nonce"
        const val KEY_WRAPPED_VAULT = "wrapped_vault_key"
        const val KEY_WRAP_VERSION = "vault_wrap_version"
        const val KEY_WRAP_KDF = "vault_wrap_kdf"
        const val KEY_WRAP_ITERATIONS = "vault_wrap_iterations"
        const val SYNC_SCHEMA_VERSION = 1
        const val WRAP_VERSION = RecoveryKeyEnvelope.CURRENT_VERSION
        const val WRAP_KDF = "PBKDF2-HMAC-SHA256"
        const val ACCESS_REFRESH_SKEW_MS = 30_000L
        val USERNAME_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{2,39}")
    }
}
