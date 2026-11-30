package com.yfuse.feature.servers

import com.arkivanov.mvikotlin.core.store.Reducer
import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.arkivanov.mvikotlin.extensions.coroutines.CoroutineExecutor
import com.arkivanov.mvikotlin.extensions.coroutines.coroutineBootstrapper
import com.yfuse.core.data.AuthedServer
import com.yfuse.core.data.EmbyRepository
import com.yfuse.core.data.PlexCloudResource
import com.yfuse.core.data.PlexPinSession
import com.yfuse.core.data.ServerRegistry
import com.yfuse.core.data.dto.PublicUserDto
import com.yfuse.core.logging.AppLog
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.model.SavedServer
import com.yfuse.core.network.DiscoveredServer
import com.yfuse.core.network.LanDiscovery
import com.yfuse.core.network.LocalNetworkPermissionRequiredException
import com.yfuse.core.network.createLanDiscovery
import com.yfuse.core.network.toUserMessage
import com.yfuse.core.network.validateEmbyServerEndpoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/** 添加服务器 form: protocol segment + address + port, plus the credentials. */
data class LoginForm(
    /** Emby/Jellyfin share one login protocol; Plex uses a server-issued token. */
    val kind: MediaServerKind = MediaServerKind.Emby,
    /** Optional on first login; prefilled with the saved display name while editing. */
    val serverName: String = "",
    /**
     * HTTPS on 443 until the address says otherwise: a LAN host moves an untouched protocol to
     * HTTP and an untouched port to 8096 — see [protocolChosen] and [isLanServerHost].
     */
    val https: Boolean = true,
    val host: String = "",
    val port: String = "443",
    val basePath: String = "",
    val username: String = "",
    val password: String = "",
    /** Legacy persisted flag retained for backward-compatible server data. */
    val httpRiskAccepted: Boolean = false,
    val submitting: Boolean = false,
    val error: String? = null,
    /**
     * Whether the person has picked the protocol — tapped a segment, or wrote a scheme into the
     * address. Until then it follows the host: the usual first server is a LAN address, where
     * Emby and Jellyfin answer plain HTTP, and the HTTPS guess made that first connection fail.
     */
    val protocolChosen: Boolean = false,
    /** Whether the person has picked the port — typed one, here or in the address. */
    val portChosen: Boolean = false,
) {
    val url: String
        get() {
            val parsed = parseServerAddress(host)
            val resolvedHttps = parsed?.https ?: https
            val resolvedHost = parsed?.host?.takeIf(String::isNotBlank) ?: host.trim()
            val resolvedPort = parsed?.port ?: port.trim()
            val resolvedBasePath = parsed?.basePath?.takeIf(String::isNotBlank) ?: basePath
            return buildString {
                append(if (resolvedHttps) "https://" else "http://")
                append(resolvedHost)
                val p = resolvedPort.trim()
                if (p.isNotEmpty()) {
                    append(':')
                    append(p)
                }
                append(normalizeBasePath(resolvedBasePath))
            }
        }

    val canStartQuickConnect: Boolean
        get() =
            kind != MediaServerKind.Plex &&
                hasValidEndpoint &&
                !submitting

    private val hasValidEndpoint: Boolean
        get() =
            parseServerAddress(host)?.host?.isNotBlank() == true &&
                validServerPort(port) &&
                validateEmbyServerEndpoint(url, httpRiskAccepted).allowed

    val canSubmit: Boolean
        get() =
            hasValidEndpoint &&
                !submitting &&
                if (kind == MediaServerKind.Plex) password.isNotBlank() else username.isNotBlank()
}

/**
 * Whether the form holds anything entered since it [opened] — typed, picked, or filled in from a
 * discovered server — that closing it would throw away. [LoginForm.submitting] and
 * [LoginForm.error] are the form's progress, not its content, and the two `…Chosen` flags are
 * bookkeeping about fields that are compared themselves.
 */
internal fun LoginForm.hasInputSince(opened: LoginForm): Boolean = contentOnly() != opened.contentOnly()

private fun LoginForm.contentOnly(): LoginForm =
    copy(submitting = false, error = null, protocolChosen = false, portChosen = false)

internal data class ParsedServerAddress(
    val https: Boolean?,
    val host: String,
    val port: String?,
    val basePath: String,
)

internal fun defaultServerPort(https: Boolean): String = if (https) "443" else "8096"

/**
 * A port that only HTTPS answers on — 443, or Emby and Jellyfin's 8920 — names the protocol as
 * well, so `192.168.1.8:8920` is not sent over the LAN host's HTTP guess.
 */
internal fun portImpliesHttps(port: String?): Boolean = port == "443" || port == "8920"

/**
 * A host that is almost certainly on the user's own network: a private IPv4 address (10/8,
 * 172.16/12, 192.168/16), loopback, `localhost`, or an mDNS `.local` name. Emby and Jellyfin
 * answer those on plain HTTP, port 8096; HTTPS there needs a certificate few home servers have.
 *
 * Narrower than `isLocalServiceHost`, which also takes any single-label name: a domain being
 * typed passes through one ("media" before ".example.com"), and the protocol would flip with
 * every keystroke. An IPv4 address only counts once all four parts are there.
 */
internal fun isLanServerHost(host: String): Boolean {
    val name = host.trim().trimEnd('.').lowercase()
    if (name == "localhost" || name.endsWith(".local")) return true
    val parts = name.split('.').map { part -> part.takeIf { it.all(Char::isDigit) }?.toIntOrNull() }
    if (parts.size != 4 || parts.any { it == null || it > 255 }) return false
    val (first, second) = parts.filterNotNull()
    return first == 10 || first == 127 || (first == 172 && second in 16..31) || (first == 192 && second == 168)
}

/**
 * Accepts `host`, `host:port`, and complete HTTP(S) URLs with an optional base path.
 * A partial scheme such as `http://` is deliberately left untouched while typing.
 */
internal fun parseServerAddress(value: String): ParsedServerAddress? {
    val trimmed = value.trim()
    if (trimmed.isBlank() || trimmed.any(Char::isWhitespace)) return null

    val schemeEnd = trimmed.indexOf("://")
    val scheme = if (schemeEnd >= 0) trimmed.substring(0, schemeEnd) else null
    if (scheme != null && !scheme.equals("http", true) && !scheme.equals("https", true)) {
        return null
    }
    val remainder = if (schemeEnd >= 0) trimmed.substring(schemeEnd + 3) else trimmed
    val authorityEnd =
        listOf(remainder.indexOf('/'), remainder.indexOf('?'), remainder.indexOf('#'))
            .filter { it >= 0 }
            .minOrNull()
            ?: remainder.length
    val authority = remainder.substring(0, authorityEnd)
    if (authority.isBlank() || '@' in authority) return null

    val host: String
    val port: String?
    if (authority.startsWith('[')) {
        val closing = authority.indexOf(']')
        if (closing <= 1) return null
        host = authority.substring(0, closing + 1)
        val suffix = authority.substring(closing + 1)
        port =
            when {
                suffix.isBlank() -> null
                suffix.startsWith(':') && suffix.drop(1).all(Char::isDigit) -> suffix.drop(1)
                else -> return null
            }
    } else {
        val colon = authority.lastIndexOf(':')
        if (colon >= 0) {
            val candidatePort = authority.substring(colon + 1)
            if (candidatePort.isBlank() || !candidatePort.all(Char::isDigit)) return null
            host = authority.substring(0, colon)
            port = candidatePort
        } else {
            host = authority
            port = null
        }
    }
    if (host.isBlank()) return null
    val path =
        remainder
            .substring(authorityEnd)
            .substringBefore('?')
            .substringBefore('#')
    return ParsedServerAddress(
        https = scheme?.equals("https", ignoreCase = true),
        host = host,
        port = port,
        basePath = normalizeBasePath(path),
    )
}

internal fun normalizeBasePath(value: String): String {
    val path =
        value
            .trim()
            .substringBefore('?')
            .substringBefore('#')
            .trim('/')
    return if (path.isBlank()) "" else "/$path"
}

internal fun validServerPort(value: String): Boolean =
    value.isBlank() || value.toIntOrNull()?.let { it in 1..65_535 } == true

/**
 * Splits a saved server's absolute baseUrl (e.g. `https://demo.example.com:8096`) back into
 * the (https, host, port) triple the add-server form expects. Falls back to the form's
 * defaults when the URL is missing components, so editing never throws.
 */
internal fun parseBaseUrl(baseUrl: String): ParsedServerAddress {
    val parsed = parseServerAddress(baseUrl)
    val https = parsed?.https ?: true
    return parsed?.copy(
        https = https,
        port = parsed.port ?: defaultServerPort(https),
    ) ?: ParsedServerAddress(
        https = true,
        host = baseUrl.trim(),
        port = defaultServerPort(true),
        basePath = "",
    )
}

sealed interface QuickConnectUiState {
    data object Idle : QuickConnectUiState

    data object CheckingSupport : QuickConnectUiState

    data class AwaitingApproval(
        val code: String,
        val expiresAtEpochMs: Long,
    ) : QuickConnectUiState

    data class Unsupported(
        val reason: String,
    ) : QuickConnectUiState

    data object Expired : QuickConnectUiState

    data object Cancelled : QuickConnectUiState

    data class Error(
        val message: String,
    ) : QuickConnectUiState
}

data class PlexHomeUserOption(
    val id: String,
    val name: String,
    val pinProtected: Boolean,
    val admin: Boolean,
)

data class PlexServerOption(
    val id: String,
    val name: String,
    val owned: Boolean,
    val routeCount: Int,
)

sealed interface PlexAccountUiState {
    data object Idle : PlexAccountUiState

    data object Starting : PlexAccountUiState

    data class AwaitingAuthorization(
        val code: String,
        val authUrl: String,
        val expiresAtEpochMs: Long,
    ) : PlexAccountUiState

    data object LoadingAccount : PlexAccountUiState

    data class SelectingHomeUser(
        val users: List<PlexHomeUserOption>,
        val error: String? = null,
    ) : PlexAccountUiState

    data object LoadingServers : PlexAccountUiState

    data class SelectingServer(
        val servers: List<PlexServerOption>,
    ) : PlexAccountUiState

    data object Connecting : PlexAccountUiState

    data object Expired : PlexAccountUiState

    data object Cancelled : PlexAccountUiState

    data class Error(
        val message: String,
    ) : PlexAccountUiState
}

data class ServersState(
    val initialized: Boolean = false,
    val servers: List<SavedServer> = emptyList(),
    val defaultServerId: String? = null,
    val dialogVisible: Boolean = false,
    val form: LoginForm = LoginForm(),
    val scanning: Boolean = false,
    val scanError: String? = null,
    val discovered: List<DiscoveredServer> = emptyList(),
    val publicUsers: List<PublicUserDto> = emptyList(),
    val quickConnect: QuickConnectUiState = QuickConnectUiState.Idle,
    val plexAccount: PlexAccountUiState = PlexAccountUiState.Idle,
    val plexHomePin: String = "",
    /** True once an edit touches address/account fields; name changes do not set it. */
    val connectionEdited: Boolean = false,
    /** Non-null when the dialog is open in "edit existing server" mode; the saved server's
     *  id is preserved so [ServersStore] can replace it on submit (the user may change the
     *  host or account, which would otherwise create a new entry). */
    val editingServerId: String? = null,
    /**
     * The edit was opened to sign in again, after the server stopped accepting the saved
     * session: the password field takes focus, and saving signs in even with the password left
     * blank rather than taking the rename-only shortcut that would keep the refused session.
     */
    val reauthenticating: Boolean = false,
    /**
     * One-shot notice — 「已连接…」 for a save the form closed on, or why the registry refused an
     * edit; cleared by [ServersIntent.DismissNotice].
     */
    val notice: String? = null,
)

sealed interface ServersIntent {
    data object OpenAddDialog : ServersIntent

    data object DismissDialog : ServersIntent

    /** Open the dialog in edit mode, prefilled from the saved server. Renaming is local;
     *  changing the host or account still requires re-authentication. [reauthenticate] opens
     *  it to sign in again; see [ServersState.reauthenticating]. */
    data class EditServer(
        val server: SavedServer,
        val reauthenticate: Boolean = false,
    ) : ServersIntent

    data class ServerNameChanged(
        val value: String,
    ) : ServersIntent

    data class ProviderChanged(
        val kind: MediaServerKind,
    ) : ServersIntent

    data class ProtocolChanged(
        val https: Boolean,
    ) : ServersIntent

    data class HostChanged(
        val value: String,
    ) : ServersIntent

    data class PortChanged(
        val value: String,
    ) : ServersIntent

    data class BasePathChanged(
        val value: String,
    ) : ServersIntent

    data class UsernameChanged(
        val value: String,
    ) : ServersIntent

    data class PasswordChanged(
        val value: String,
    ) : ServersIntent

    data class HttpRiskAcceptedChanged(
        val accepted: Boolean,
    ) : ServersIntent

    data object StartQuickConnect : ServersIntent

    data object CancelQuickConnect : ServersIntent

    data object StartPlexAccountSignIn : ServersIntent

    data object CancelPlexAccountSignIn : ServersIntent

    data class PlexHomePinChanged(
        val value: String,
    ) : ServersIntent

    data class SelectPlexHomeUser(
        val id: String,
    ) : ServersIntent

    data class SelectPlexCloudServer(
        val id: String,
    ) : ServersIntent

    data object Submit : ServersIntent

    /**
     * 用手机登录: a session a phone of the same account handed this device. It is checked with its
     * server and saved the way a sign-in here would have been — a password never comes, and none is
     * needed. [localNetworkDenied] says the permission a LAN server needs was just refused, so the
     * phone can be told at once instead of waiting on a request that cannot go.
     */
    data class SignInWithSession(
        val server: AuthedServer,
        val localNetworkDenied: Boolean = false,
    ) : ServersIntent

    data object Scan : ServersIntent

    /** The confirmation toast finished or was swiped away. */
    data object DismissNotice : ServersIntent

    /**
     * A result reached outside this store — an edit the tab made on the registry directly — to be
     * shown the way the store's own notices are.
     */
    data class ShowNotice(
        val message: String,
    ) : ServersIntent

    data object LocalNetworkPermissionDenied : ServersIntent

    data class SelectDiscovered(
        val server: DiscoveredServer,
    ) : ServersIntent

    data class SelectPublicUser(
        val name: String,
    ) : ServersIntent

    data class SelectDefault(
        val id: String,
    ) : ServersIntent

    data class Remove(
        val id: String,
    ) : ServersIntent
}

sealed interface ServersLabel {
    /**
     * A server was just added or signed in to again. [first] is set when the registry had no
     * server before it — the one a first run was waiting for — and the tab then moves on to 库.
     * [signedInAgain] names the server whose lapsed sign-in this replaced: the person asked to
     * open it, and was stopped by the refused session, so the tab carries on there.
     */
    data class ServerAdded(
        val first: Boolean,
        val signedInAgain: String? = null,
    ) : ServersLabel

    /**
     * How a session handed over by a phone went — [saved], or not — for the phone that sent it to
     * hear. A saved one is followed by [ServerAdded], as any sign-in is.
     */
    data class SessionHandedOver(
        val saved: Boolean,
    ) : ServersLabel
}

private sealed interface Action {
    data class Data(
        val servers: List<SavedServer>,
        val defaultId: String?,
    ) : Action
}

private sealed interface Msg {
    data class Data(
        val servers: List<SavedServer>,
        val defaultId: String?,
    ) : Msg

    data object DialogOpen : Msg

    data object DialogClose : Msg

    data class EditOpen(
        val server: SavedServer,
        val reauthenticate: Boolean,
    ) : Msg

    data class ServerName(
        val v: String,
    ) : Msg

    data class Provider(
        val kind: MediaServerKind,
    ) : Msg

    data class Protocol(
        val https: Boolean,
    ) : Msg

    data class Host(
        val v: String,
    ) : Msg

    data class Port(
        val v: String,
    ) : Msg

    data class BasePath(
        val v: String,
    ) : Msg

    data class Username(
        val v: String,
    ) : Msg

    data class Password(
        val v: String,
    ) : Msg

    data class HttpRiskAccepted(
        val accepted: Boolean,
    ) : Msg

    data class QuickConnect(
        val state: QuickConnectUiState,
    ) : Msg

    data class PlexAccount(
        val state: PlexAccountUiState,
    ) : Msg

    data class PlexHomePin(
        val value: String,
    ) : Msg

    data object Submitting : Msg

    /** The form's save went through; [serverName] is what the confirmation calls the server. */
    data class SubmitDone(
        val serverName: String,
    ) : Msg

    data class Notice(
        val value: String?,
    ) : Msg

    data class SubmitError(
        val m: String,
    ) : Msg

    data object ScanStarted : Msg

    data class ScanDone(
        val servers: List<DiscoveredServer>,
        val error: String? = null,
    ) : Msg

    data class PublicUsers(
        val users: List<PublicUserDto>,
    ) : Msg
}

class ServersStoreFactory(
    private val storeFactory: StoreFactory,
    private val repo: EmbyRepository,
    private val registry: ServerRegistry,
    private val discovery: LanDiscovery = createLanDiscovery(),
    private val quickConnectGateway: QuickConnectGateway = UnsupportedQuickConnectGateway,
    private val nowEpochMs: () -> Long = { System.currentTimeMillis() },
    private val onAuthenticated: (String) -> Unit = {},
) {
    fun create(): Store<ServersIntent, ServersState, ServersLabel> =
        storeFactory.create(
            name = "ServersStore",
            initialState = ServersState(),
            bootstrapper =
                coroutineBootstrapper<Action> {
                    registry.data
                        .onEach { dispatch(Action.Data(it.servers, it.defaultServerId)) }
                        .launchIn(this)
                },
            executorFactory = ::ExecutorImpl,
            reducer = ReducerImpl,
        )

    private inner class ExecutorImpl :
        CoroutineExecutor<ServersIntent, Action, ServersState, Msg, ServersLabel>() {
        private var scanJob: Job? = null
        private var publicUsersJob: Job? = null
        private var quickConnectJob: Job? = null
        private var plexAccountJob: Job? = null
        private var activeQuickConnect: Pair<String, QuickConnectSession>? = null
        private var activePlexPin: PlexPinSession? = null
        private var plexAccountToken: String? = null
        private var plexOwnerToken: String? = null
        private var plexResources: Map<String, PlexCloudResource> = emptyMap()
        private var scanRequestId = 0
        private var publicUsersRequestId = 0
        private var quickConnectRequestId = 0
        private var plexAccountRequestId = 0

        private fun cancelDialogJobs() {
            scanRequestId++
            publicUsersRequestId++
            scanJob?.cancel()
            publicUsersJob?.cancel()
            stopQuickConnect(resetState = false, notifyGateway = true)
            stopPlexAccount(resetState = false)
            scanJob = null
            publicUsersJob = null
        }

        private fun stopPlexAccount(resetState: Boolean) {
            plexAccountRequestId++
            plexAccountJob?.cancel()
            plexAccountJob = null
            activePlexPin = null
            plexAccountToken = null
            plexOwnerToken = null
            plexResources = emptyMap()
            if (resetState) dispatch(Msg.PlexAccount(PlexAccountUiState.Idle))
        }

        private fun stopQuickConnect(
            resetState: Boolean,
            notifyGateway: Boolean,
        ) {
            quickConnectRequestId++
            quickConnectJob?.cancel()
            quickConnectJob = null
            val active = activeQuickConnect
            activeQuickConnect = null
            if (notifyGateway && active != null) {
                scope.launch {
                    quickConnectGateway.cancel(active.first, active.second.id)
                }
            }
            if (resetState) dispatch(Msg.QuickConnect(QuickConnectUiState.Idle))
        }

        override fun executeAction(action: Action) =
            when (action) {
                is Action.Data -> dispatch(Msg.Data(action.servers, action.defaultId))
            }

        override fun executeIntent(intent: ServersIntent) {
            when (intent) {
                ServersIntent.OpenAddDialog -> {
                    cancelDialogJobs()
                    dispatch(Msg.DialogOpen)
                }
                ServersIntent.DismissDialog -> {
                    cancelDialogJobs()
                    dispatch(Msg.DialogClose)
                }
                ServersIntent.DismissNotice -> dispatch(Msg.Notice(null))
                is ServersIntent.ShowNotice -> dispatch(Msg.Notice(intent.message))
                is ServersIntent.EditServer -> {
                    cancelDialogJobs()
                    dispatch(Msg.EditOpen(intent.server, intent.reauthenticate))
                }
                is ServersIntent.ServerNameChanged -> dispatch(Msg.ServerName(intent.value))
                is ServersIntent.ProviderChanged -> {
                    stopQuickConnect(resetState = true, notifyGateway = true)
                    stopPlexAccount(resetState = true)
                    dispatch(Msg.Provider(intent.kind))
                }
                is ServersIntent.ProtocolChanged -> {
                    stopQuickConnect(resetState = true, notifyGateway = true)
                    dispatch(Msg.Protocol(intent.https))
                }
                is ServersIntent.HostChanged -> {
                    stopQuickConnect(resetState = true, notifyGateway = true)
                    dispatch(Msg.Host(intent.value))
                }
                is ServersIntent.PortChanged -> {
                    stopQuickConnect(resetState = true, notifyGateway = true)
                    dispatch(Msg.Port(intent.value))
                }
                is ServersIntent.BasePathChanged -> {
                    stopQuickConnect(resetState = true, notifyGateway = true)
                    dispatch(Msg.BasePath(intent.value))
                }
                is ServersIntent.UsernameChanged -> dispatch(Msg.Username(intent.value))
                is ServersIntent.PasswordChanged -> dispatch(Msg.Password(intent.value))
                is ServersIntent.HttpRiskAcceptedChanged ->
                    dispatch(Msg.HttpRiskAccepted(intent.accepted))
                ServersIntent.StartQuickConnect -> startQuickConnect()
                ServersIntent.CancelQuickConnect -> {
                    stopQuickConnect(resetState = false, notifyGateway = true)
                    dispatch(Msg.QuickConnect(QuickConnectUiState.Cancelled))
                }
                ServersIntent.StartPlexAccountSignIn -> startPlexAccountSignIn()
                ServersIntent.CancelPlexAccountSignIn -> {
                    stopPlexAccount(resetState = false)
                    dispatch(Msg.PlexAccount(PlexAccountUiState.Cancelled))
                }
                is ServersIntent.PlexHomePinChanged ->
                    dispatch(Msg.PlexHomePin(intent.value.filter(Char::isDigit).take(4)))
                is ServersIntent.SelectPlexHomeUser -> selectPlexHomeUser(intent.id)
                is ServersIntent.SelectPlexCloudServer -> selectPlexCloudServer(intent.id)
                ServersIntent.Submit -> submit()
                is ServersIntent.SignInWithSession -> signInWithSession(intent)
                ServersIntent.Scan -> scan()
                ServersIntent.LocalNetworkPermissionDenied -> {
                    dispatch(Msg.ScanDone(emptyList(), LocalNetworkPermissionRequiredException().message))
                    dispatch(Msg.SubmitError(LocalNetworkPermissionRequiredException().message.orEmpty()))
                }
                is ServersIntent.SelectDiscovered -> selectDiscovered(intent.server)
                is ServersIntent.SelectPublicUser ->
                    dispatch(Msg.Username(intent.name))
                is ServersIntent.SelectDefault ->
                    writeRegistry { registry.setDefault(intent.id) }
                        .onFailure { dispatch(Msg.Notice(it.registryEditMessage())) }
                is ServersIntent.Remove ->
                    writeRegistry { registry.remove(intent.id) }
                        .onFailure { dispatch(Msg.Notice(it.registryEditMessage())) }
            }
        }

        /**
         * Runs one write to the registry and hands back what went wrong instead of throwing it.
         *
         * The registry refuses every change from a child profile by throwing. Unguarded, that
         * throw left through the tap (移除) or the login coroutine (添加, 编辑) that asked for the
         * change and took the app down; each caller now reports it through the channel it has.
         */
        private fun <T> writeRegistry(write: () -> T): Result<T> =
            runCatching(write).onFailure {
                AppLog.warning(
                    category = "server.registry",
                    event = "edit_refused",
                    message = "Saved server edit was refused",
                    throwable = it,
                )
            }

        private fun scan() {
            scanJob?.cancel()
            val requestId = ++scanRequestId
            dispatch(Msg.ScanStarted)
            scanJob =
                scope.launch {
                    val result = com.yfuse.core.util.suspendRunCatching { discovery.discover() }
                    if (requestId != scanRequestId) return@launch
                    result
                        .onSuccess {
                            AppLog.info(
                                category = "server.discovery",
                                event = "scan_completed",
                                message = "Local server discovery completed",
                                attributes = mapOf("serverCount" to it.size.toString()),
                            )
                        }.onFailure {
                            AppLog.warning(
                                category = "server.discovery",
                                event = "scan_failed",
                                message = "Local server discovery failed",
                                throwable = it,
                            )
                        }
                    dispatch(
                        Msg.ScanDone(
                            servers = result.getOrDefault(emptyList()),
                            error = result.exceptionOrNull()?.toUserMessage("局域网扫描失败"),
                        ),
                    )
                    scanJob = null
                }
        }

        private fun selectDiscovered(server: DiscoveredServer) {
            publicUsersJob?.cancel()
            val requestId = ++publicUsersRequestId
            val parsed = parseServerAddress(server.address) ?: return
            val https = parsed.https ?: true
            dispatch(Msg.Provider(MediaServerKind.Emby))
            dispatch(Msg.Protocol(https))
            dispatch(Msg.Host(parsed.host))
            dispatch(Msg.Port(parsed.port ?: defaultServerPort(https)))
            dispatch(Msg.BasePath(parsed.basePath))
            dispatch(Msg.HttpRiskAccepted(https))
            dispatch(Msg.PublicUsers(emptyList()))
            // Discovery commonly returns HTTP. Populate the form, but do not transmit even a
            // public-users request until the user acknowledges this server's LAN risk.
            if (!validateEmbyServerEndpoint(server.address).allowed) return
            publicUsersJob =
                scope.launch {
                    val result = repo.publicUsers(server.address)
                    if (requestId != publicUsersRequestId) return@launch
                    result.onFailure {
                        AppLog.warning(
                            category = "server.auth",
                            event = "public_users_failed",
                            message = "Failed to load public users from discovered server",
                            throwable = it,
                        )
                    }
                    dispatch(Msg.PublicUsers(result.getOrDefault(emptyList())))
                    publicUsersJob = null
                }
        }

        private fun startPlexAccountSignIn() {
            if (state().form.kind != MediaServerKind.Plex) return
            stopPlexAccount(resetState = false)
            val requestId = ++plexAccountRequestId
            dispatch(Msg.PlexAccount(PlexAccountUiState.Starting))
            plexAccountJob =
                scope.launch {
                    val session =
                        repo.startPlexCloudSignIn(nowEpochMs()).getOrElse {
                            if (requestId == plexAccountRequestId) {
                                dispatch(
                                    Msg.PlexAccount(
                                        PlexAccountUiState.Error(it.toUserMessage("Plex 登录启动失败")),
                                    ),
                                )
                            }
                            plexAccountJob = null
                            return@launch
                        }
                    if (requestId != plexAccountRequestId) return@launch
                    activePlexPin = session
                    dispatch(
                        Msg.PlexAccount(
                            PlexAccountUiState.AwaitingAuthorization(
                                code = session.code,
                                authUrl = session.authUrl,
                                expiresAtEpochMs = session.expiresAtEpochMs,
                            ),
                        ),
                    )
                    pollPlexAccount(requestId, session)
                }
        }

        private suspend fun pollPlexAccount(
            requestId: Int,
            session: PlexPinSession,
        ) {
            while (requestId == plexAccountRequestId) {
                val remainingMs = session.expiresAtEpochMs - nowEpochMs()
                if (remainingMs <= 0L) {
                    activePlexPin = null
                    plexAccountJob = null
                    dispatch(Msg.PlexAccount(PlexAccountUiState.Expired))
                    return
                }
                delay(minOf(PLEX_PIN_POLL_INTERVAL_MS, remainingMs))
                if (requestId != plexAccountRequestId) return
                val poll =
                    repo.pollPlexCloudSignIn(session, nowEpochMs()).getOrElse {
                        activePlexPin = null
                        plexAccountJob = null
                        dispatch(
                            Msg.PlexAccount(
                                PlexAccountUiState.Error(it.toUserMessage("Plex 授权检查失败")),
                            ),
                        )
                        return
                    }
                if (poll.expired) {
                    activePlexPin = null
                    plexAccountJob = null
                    dispatch(Msg.PlexAccount(PlexAccountUiState.Expired))
                    return
                }
                val token = poll.accessToken ?: continue
                activePlexPin = null
                dispatch(Msg.PlexAccount(PlexAccountUiState.LoadingAccount))
                loadPlexHome(requestId, token)
                return
            }
        }

        private suspend fun loadPlexHome(
            requestId: Int,
            accountToken: String,
        ) {
            plexAccountToken = accountToken
            if (plexOwnerToken == null) plexOwnerToken = accountToken
            val users = repo.plexHomeUsers(accountToken).getOrElse { emptyList() }
            if (requestId != plexAccountRequestId) return
            if (users.size > 1) {
                dispatch(
                    Msg.PlexAccount(
                        PlexAccountUiState.SelectingHomeUser(
                            users.map {
                                PlexHomeUserOption(
                                    id = it.id,
                                    name = it.name,
                                    pinProtected = it.pinProtected,
                                    admin = it.admin,
                                )
                            },
                        ),
                    ),
                )
                plexAccountJob = null
            } else {
                loadPlexResources(requestId, accountToken)
            }
        }

        private fun selectPlexHomeUser(userId: String) {
            val homeState = state().plexAccount as? PlexAccountUiState.SelectingHomeUser ?: return
            val user = homeState.users.firstOrNull { it.id == userId } ?: return
            val pin = state().plexHomePin
            if (user.pinProtected && pin.length != 4) {
                dispatch(Msg.PlexAccount(homeState.copy(error = "该 Plex Home 用户需要 4 位 PIN")))
                return
            }
            val accountToken = plexAccountToken ?: return
            val requestId = plexAccountRequestId
            dispatch(Msg.PlexAccount(PlexAccountUiState.LoadingServers))
            plexAccountJob =
                scope.launch {
                    val switched =
                        repo.switchPlexHomeUser(accountToken, userId, pin).getOrElse {
                            if (requestId == plexAccountRequestId) {
                                dispatch(Msg.PlexAccount(homeState.copy(error = it.toUserMessage("Plex Home 切换失败"))))
                            }
                            plexAccountJob = null
                            return@launch
                        }
                    if (requestId != plexAccountRequestId) return@launch
                    plexAccountToken = switched
                    loadPlexResources(requestId, switched)
                }
        }

        private suspend fun loadPlexResources(
            requestId: Int,
            accountToken: String,
        ) {
            dispatch(Msg.PlexAccount(PlexAccountUiState.LoadingServers))
            val resources =
                repo.plexCloudResources(accountToken).getOrElse {
                    if (requestId == plexAccountRequestId) {
                        dispatch(
                            Msg.PlexAccount(
                                PlexAccountUiState.Error(it.toUserMessage("读取 Plex 服务器失败")),
                            ),
                        )
                    }
                    plexAccountJob = null
                    return
                }
            if (requestId != plexAccountRequestId) return
            plexResources = resources.associateBy { it.id }
            if (resources.isEmpty()) {
                dispatch(Msg.PlexAccount(PlexAccountUiState.Error("此 Plex 账号没有可连接的媒体服务器")))
            } else {
                dispatch(
                    Msg.PlexAccount(
                        PlexAccountUiState.SelectingServer(
                            resources.map {
                                PlexServerOption(
                                    id = it.id,
                                    name = it.name,
                                    owned = it.owned,
                                    routeCount = it.connections.size,
                                )
                            },
                        ),
                    ),
                )
            }
            plexAccountJob = null
        }

        private fun selectPlexCloudServer(resourceId: String) {
            val resource = plexResources[resourceId] ?: return
            val accountToken = plexAccountToken ?: return
            val requestId = plexAccountRequestId
            val editingId = state().editingServerId
            val requestedName = sanitizeServerName(state().form.serverName)
            dispatch(Msg.PlexAccount(PlexAccountUiState.Connecting))
            plexAccountJob =
                scope.launch {
                    repo
                        .authenticatePlexCloudResource(
                            accountToken = accountToken,
                            resource = resource,
                            ownerAccountToken = plexOwnerToken ?: accountToken,
                        ).onSuccess { authenticated ->
                            if (requestId != plexAccountRequestId) return@onSuccess
                            val existing = editingId?.let { registry.serverById(it) }
                            val savedServer =
                                authenticated.toSavedServer(
                                    serverName = requestedName.takeIf(String::isNotBlank) ?: existing?.serverName,
                                )
                            val firstServer = editingId == null && state().servers.isEmpty()
                            val saved =
                                writeRegistry {
                                    if (editingId == null) {
                                        registry.addOrUpdate(savedServer)
                                        true
                                    } else {
                                        registry.replace(editingId, savedServer)
                                    }
                                }.getOrElse {
                                    dispatch(Msg.PlexAccount(PlexAccountUiState.Error(it.registryEditMessage())))
                                    return@onSuccess
                                }
                            if (!saved) {
                                dispatch(Msg.PlexAccount(PlexAccountUiState.Error("原服务器已不存在，请重新添加")))
                                return@onSuccess
                            }
                            AppLog.info(
                                category = "server.auth",
                                event = "plex_cloud_login_succeeded",
                                message = "Plex cloud account server login succeeded",
                                attributes = mapOf("serverId" to savedServer.id),
                            )
                            finishSignIn(savedServer, firstServer)
                        }.onFailure {
                            if (requestId == plexAccountRequestId) {
                                dispatch(
                                    Msg.PlexAccount(
                                        PlexAccountUiState.Error(it.toUserMessage("连接 Plex 服务器失败")),
                                    ),
                                )
                            }
                        }
                    plexAccountJob = null
                }
        }

        private fun startQuickConnect() {
            val form = state().form
            if (!form.canStartQuickConnect) {
                val endpoint = validateEmbyServerEndpoint(form.url, form.httpRiskAccepted)
                val message =
                    endpoint.message
                        ?: "请先填写有效的服务器地址、端口和基础路径"
                dispatch(Msg.QuickConnect(QuickConnectUiState.Error(message)))
                return
            }
            stopQuickConnect(resetState = false, notifyGateway = true)
            val requestId = ++quickConnectRequestId
            val baseUrl = form.url
            val editingId = state().editingServerId
            val requestedName = sanitizeServerName(form.serverName)
            dispatch(Msg.QuickConnect(QuickConnectUiState.CheckingSupport))
            quickConnectJob =
                scope.launch {
                    val started = quickConnectGateway.start(baseUrl)
                    if (requestId != quickConnectRequestId) return@launch
                    started.fold(
                        onSuccess = { result ->
                            when (result) {
                                is QuickConnectStartResult.Unsupported -> {
                                    dispatch(Msg.QuickConnect(QuickConnectUiState.Unsupported(result.reason)))
                                    quickConnectJob = null
                                }
                                is QuickConnectStartResult.AwaitingApproval -> {
                                    val session = result.session
                                    activeQuickConnect = baseUrl to session
                                    dispatch(
                                        Msg.QuickConnect(
                                            QuickConnectUiState.AwaitingApproval(
                                                code = session.code,
                                                expiresAtEpochMs = session.expiresAtEpochMs,
                                            ),
                                        ),
                                    )
                                    pollQuickConnect(
                                        requestId = requestId,
                                        baseUrl = baseUrl,
                                        session = session,
                                        requestedName = requestedName,
                                        editingId = editingId,
                                    )
                                }
                            }
                        },
                        onFailure = {
                            dispatch(
                                Msg.QuickConnect(
                                    QuickConnectUiState.Error(
                                        it.toUserMessage("Quick Connect 启动失败"),
                                    ),
                                ),
                            )
                            quickConnectJob = null
                        },
                    )
                }
        }

        private suspend fun pollQuickConnect(
            requestId: Int,
            baseUrl: String,
            session: QuickConnectSession,
            requestedName: String,
            editingId: String?,
        ) {
            while (requestId == quickConnectRequestId) {
                val remainingMs = session.expiresAtEpochMs - nowEpochMs()
                if (remainingMs <= 0L) {
                    activeQuickConnect = null
                    quickConnectJob = null
                    dispatch(Msg.QuickConnect(QuickConnectUiState.Expired))
                    return
                }
                delay(minOf(QUICK_CONNECT_POLL_INTERVAL_MS, remainingMs))
                if (requestId != quickConnectRequestId) return
                val polled = quickConnectGateway.poll(baseUrl, session.id)
                if (requestId != quickConnectRequestId) return
                val result =
                    polled.getOrElse {
                        activeQuickConnect = null
                        quickConnectJob = null
                        dispatch(
                            Msg.QuickConnect(
                                QuickConnectUiState.Error(it.toUserMessage("Quick Connect 检查失败")),
                            ),
                        )
                        return
                    }
                when (result) {
                    QuickConnectPollResult.Pending -> Unit
                    QuickConnectPollResult.Expired -> {
                        activeQuickConnect = null
                        quickConnectJob = null
                        dispatch(Msg.QuickConnect(QuickConnectUiState.Expired))
                        return
                    }
                    is QuickConnectPollResult.Rejected -> {
                        activeQuickConnect = null
                        quickConnectJob = null
                        dispatch(Msg.QuickConnect(QuickConnectUiState.Error(result.reason)))
                        return
                    }
                    is QuickConnectPollResult.Authenticated -> {
                        activeQuickConnect = null
                        quickConnectJob = null
                        if (result.server.baseUrl.trimEnd('/') != baseUrl.trimEnd('/')) {
                            dispatch(
                                Msg.QuickConnect(
                                    QuickConnectUiState.Error("服务器返回的认证地址不一致，已拒绝保存"),
                                ),
                            )
                            return
                        }
                        persistAuthenticated(
                            authResult = result.server,
                            requestedName = requestedName,
                            editingId = editingId,
                        )
                        return
                    }
                }
            }
        }

        private fun persistAuthenticated(
            authResult: com.yfuse.core.data.AuthedServer,
            requestedName: String,
            editingId: String?,
        ) {
            val existing = editingId?.let { id -> state().servers.firstOrNull { it.id == id } }
            val savedServer =
                authResult.toSavedServer(
                    serverName = requestedName.takeIf { it.isNotBlank() } ?: existing?.serverName,
                    localCleartextConfirmed = state().form.httpRiskAccepted,
                )
            val firstServer = editingId == null && state().servers.isEmpty()
            val saved =
                writeRegistry {
                    if (editingId == null) {
                        registry.addOrUpdate(savedServer)
                        true
                    } else {
                        registry.replace(editingId, savedServer)
                    }
                }.getOrElse {
                    dispatch(Msg.QuickConnect(QuickConnectUiState.Error(it.registryEditMessage())))
                    return
                }
            if (!saved) {
                dispatch(Msg.QuickConnect(QuickConnectUiState.Error("原服务器已不存在，请重新添加")))
                return
            }
            AppLog.info(
                category = "server.auth",
                event = "quick_connect_succeeded",
                message = "Server Quick Connect succeeded",
                attributes = mapOf("serverId" to savedServer.id),
            )
            finishSignIn(savedServer, firstServer)
        }

        /**
         * 用手机登录: a phone handed over [intent]'s session. As a sign-in here would, the server has
         * to take it first; then it is saved where every sign-in goes, the session in the secure
         * store. Only fixed labels are logged — nothing of the server, its address or its session.
         */
        private fun signInWithSession(intent: ServersIntent.SignInWithSession) {
            val refused = { message: String ->
                dispatch(Msg.SubmitError(message))
                publish(ServersLabel.SessionHandedOver(saved = false))
            }
            if (intent.localNetworkDenied) {
                refused(LocalNetworkPermissionRequiredException().message.orEmpty())
                return
            }
            // Only the add form takes one: in an edit it would replace that server with another.
            if (!state().dialogVisible || state().editingServerId != null || state().form.submitting) {
                publish(ServersLabel.SessionHandedOver(saved = false))
                return
            }
            dispatch(Msg.Submitting)
            val server = intent.server
            scope.launch {
                repo.probeAddress(server.baseUrl, server.accessToken, server.kind).onFailure {
                    AppLog.warning(
                        category = "server.auth",
                        event = "handed_session_refused",
                        message = "A server did not take a session handed over from a phone",
                        attributes = mapOf("error" to (it::class.simpleName ?: "unknown")),
                    )
                    refused(it.toUserMessage("服务器没有接受手机发来的登录"))
                    return@launch
                }
                val savedServer = server.toSavedServer()
                val firstServer = state().servers.isEmpty()
                writeRegistry { registry.addOrUpdate(savedServer) }.onFailure {
                    refused(it.registryEditMessage())
                    return@launch
                }
                AppLog.info(
                    category = "server.auth",
                    event = "handed_session_saved",
                    message = "A session handed over from a phone was saved",
                )
                publish(ServersLabel.SessionHandedOver(saved = true))
                finishSignIn(savedServer, firstServer)
            }
        }

        /** How every sign-in that reached the registry ends, whichever part of the form it came from. */
        private fun finishSignIn(
            savedServer: SavedServer,
            firstServer: Boolean,
        ) {
            // Read before SubmitDone resets it.
            val signedInAgain = state().reauthenticating
            onAuthenticated(savedServer.id)
            cancelDialogJobs()
            dispatch(Msg.SubmitDone(savedServer.serverName))
            publish(
                ServersLabel.ServerAdded(
                    first = firstServer,
                    signedInAgain = savedServer.id.takeIf { signedInAgain },
                ),
            )
        }

        private fun submit() {
            val form = state().form
            if (form.submitting) return
            val endpoint = validateEmbyServerEndpoint(form.url, form.httpRiskAccepted)
            val editingId = state().editingServerId
            val existing = editingId?.let { id -> state().servers.firstOrNull { it.id == id } }
            val requestedName = sanitizeServerName(form.serverName)
            // A display-name-only edit is local metadata. Keep the token, server id and
            // default selection intact instead of asking the user to enter their password.
            // Not when signing in again: the kept token is the one the server refused. Decided
            // before the credential check, which a Plex server's empty token field always failed.
            val renameOnly =
                existing != null &&
                    endpoint.allowed &&
                    form.password.isBlank() &&
                    !state().connectionEdited &&
                    !state().reauthenticating
            if (!renameOnly && !form.canSubmit) {
                // Said out loud: returning quietly left 重新登录 on a Plex server doing nothing.
                val message =
                    when {
                        !endpoint.allowed -> endpoint.message
                        form.kind == MediaServerKind.Plex -> "请填写 Plex Token，或使用上方的 Plex 账号登录"
                        else -> "请输入用户名"
                    }
                message?.let { dispatch(Msg.SubmitError(it)) }
                return
            }
            if (existing != null && requestedName.isBlank()) {
                dispatch(Msg.SubmitError("服务器名称不能为空"))
                return
            }

            if (renameOnly && existing != null) {
                val renamed =
                    writeRegistry { registry.rename(existing.id, requestedName) }.getOrElse {
                        dispatch(Msg.SubmitError(it.registryEditMessage()))
                        return
                    }
                if (!renamed) {
                    dispatch(Msg.SubmitError("服务器已不存在，请重新打开编辑页面"))
                    return
                }
                cancelDialogJobs()
                dispatch(Msg.SubmitDone(requestedName))
                return
            }
            dispatch(Msg.Submitting)
            scope.launch {
                repo
                    .authenticate(form.url, form.username.trim(), form.password, form.kind)
                    .onSuccess {
                        val authResult = it
                        // Preserve the user's chosen server name when editing — otherwise
                        // a fresh login would clobber it with whatever the server reports
                        // as the user's display name. New servers fall back to that name.
                        val savedServer =
                            authResult.toSavedServer(
                                serverName =
                                    requestedName.takeIf { it.isNotBlank() }
                                        ?: existing?.serverName,
                                localCleartextConfirmed = form.httpRiskAccepted,
                            )
                        val firstServer = editingId == null && state().servers.isEmpty()
                        val saved =
                            writeRegistry {
                                if (editingId == null) {
                                    registry.addOrUpdate(savedServer)
                                    true
                                } else {
                                    registry.replace(editingId, savedServer)
                                }
                            }.getOrElse {
                                dispatch(Msg.SubmitError(it.registryEditMessage()))
                                return@onSuccess
                            }
                        if (!saved) {
                            dispatch(Msg.SubmitError("原服务器已不存在，请重新添加"))
                            return@onSuccess
                        }
                        AppLog.info(
                            category = "server.auth",
                            event = "login_succeeded",
                            message = "Server login succeeded",
                            attributes = mapOf("serverId" to savedServer.id),
                        )
                        finishSignIn(savedServer, firstServer)
                    }.onFailure {
                        AppLog.warning(
                            category = "server.auth",
                            event = "login_failed",
                            message = "Server login failed",
                            throwable = it,
                            attributes =
                                mapOf(
                                    "scheme" to if (form.https) "https" else "http",
                                ),
                        )
                        dispatch(Msg.SubmitError(it.toUserMessage("登录失败")))
                    }
            }
        }
    }

    private object ReducerImpl : Reducer<ServersState, Msg> {
        override fun ServersState.reduce(msg: Msg): ServersState =
            when (msg) {
                is Msg.Data -> copy(initialized = true, servers = msg.servers, defaultServerId = msg.defaultId)
                Msg.DialogOpen ->
                    copy(
                        dialogVisible = true,
                        form = LoginForm(),
                        editingServerId = null,
                        scanning = false,
                        discovered = emptyList(),
                        publicUsers = emptyList(),
                        quickConnect = QuickConnectUiState.Idle,
                        plexAccount = PlexAccountUiState.Idle,
                        plexHomePin = "",
                        connectionEdited = false,
                        reauthenticating = false,
                    )
                Msg.DialogClose ->
                    copy(
                        dialogVisible = false,
                        form = LoginForm(),
                        editingServerId = null,
                        scanning = false,
                        discovered = emptyList(),
                        publicUsers = emptyList(),
                        quickConnect = QuickConnectUiState.Idle,
                        plexAccount = PlexAccountUiState.Idle,
                        plexHomePin = "",
                        connectionEdited = false,
                        reauthenticating = false,
                    )
                is Msg.EditOpen -> {
                    // Reuse the add dialog in-place by prefilling the form from the saved
                    // server. Password is deliberately left blank — the stored access token
                    // can't be reversed to a password, and any host/account change requires
                    // re-authenticating anyway. editingServerId tells submit() to treat the
                    // result as a replacement rather than a brand-new server.
                    // The identity address, not whichever route is live: editing the connection
                    // re-derives the server's id, and a failover to a backup must not turn into
                    // a permanent change of which machine this entry stands for.
                    val parsed = parseBaseUrl(msg.server.primaryUrl)
                    val https = parsed.https ?: true
                    copy(
                        dialogVisible = true,
                        editingServerId = msg.server.id,
                        scanning = false,
                        discovered = emptyList(),
                        publicUsers = emptyList(),
                        quickConnect = QuickConnectUiState.Idle,
                        plexAccount = PlexAccountUiState.Idle,
                        plexHomePin = "",
                        connectionEdited = false,
                        reauthenticating = msg.reauthenticate,
                        form =
                            LoginForm(
                                kind = msg.server.kind,
                                serverName = msg.server.serverName,
                                https = https,
                                host = parsed.host,
                                port = parsed.port ?: defaultServerPort(https),
                                basePath = parsed.basePath,
                                username = msg.server.userName,
                                password = "",
                                httpRiskAccepted = msg.server.localCleartextConfirmed,
                                // What the server was saved with was chosen; a new host keeps it.
                                protocolChosen = true,
                                portChosen = true,
                            ),
                    )
                }
                is Msg.ServerName ->
                    copy(
                        form = form.copy(serverName = msg.v.take(60), error = null),
                    )
                is Msg.Provider ->
                    copy(
                        form =
                            form.copy(
                                kind = msg.kind,
                                username = if (msg.kind == MediaServerKind.Plex) "" else form.username,
                                password = "",
                                port =
                                    when {
                                        msg.kind == MediaServerKind.Plex &&
                                            form.port in setOf("443", "8096") -> "32400"
                                        form.kind == MediaServerKind.Plex &&
                                            msg.kind != MediaServerKind.Plex &&
                                            form.port == "32400" -> defaultServerPort(form.https)
                                        else -> form.port
                                    },
                                error = null,
                            ),
                        publicUsers = emptyList(),
                        connectionEdited = true,
                    )
                is Msg.Protocol ->
                    copy(
                        form =
                            form.copy(
                                https = msg.https,
                                port =
                                    if (form.kind == MediaServerKind.Plex) {
                                        "32400"
                                    } else {
                                        defaultServerPort(msg.https)
                                    },
                                httpRiskAccepted = false,
                                error = null,
                                // The port was just reset to the protocol's own, so it follows again.
                                protocolChosen = true,
                                portChosen = false,
                            ),
                        connectionEdited = true,
                    )
                is Msg.Host -> {
                    val parsed = parseServerAddress(msg.v)
                    if (parsed == null) {
                        copy(
                            form = form.copy(host = msg.v, error = null),
                            connectionEdited = true,
                        )
                    } else {
                        // A scheme or port written into the address is as much a choice as the
                        // segment or the port field; whatever is still unchosen follows the host.
                        val protocolChosen = form.protocolChosen || parsed.https != null
                        val portChosen = form.portChosen || parsed.port != null
                        val resolvedHttps =
                            parsed.https ?: when {
                                protocolChosen -> form.https
                                portImpliesHttps(parsed.port) -> true
                                else -> !isLanServerHost(parsed.host)
                            }
                        val explicitAbsoluteUrl = "://" in msg.v
                        copy(
                            form =
                                form.copy(
                                    https = resolvedHttps,
                                    host = parsed.host,
                                    port =
                                        parsed.port
                                            ?: when {
                                                parsed.https != null -> defaultServerPort(resolvedHttps)
                                                // Plex keeps its own 32400 on either protocol.
                                                portChosen || form.kind == MediaServerKind.Plex -> form.port
                                                else -> defaultServerPort(resolvedHttps)
                                            },
                                    basePath =
                                        if (explicitAbsoluteUrl || parsed.basePath.isNotEmpty()) {
                                            parsed.basePath
                                        } else {
                                            form.basePath
                                        },
                                    httpRiskAccepted =
                                        if (parsed.https == false) {
                                            false
                                        } else {
                                            form.httpRiskAccepted
                                        },
                                    error = null,
                                    protocolChosen = protocolChosen,
                                    portChosen = portChosen,
                                ),
                            connectionEdited = true,
                        )
                    }
                }
                is Msg.Port ->
                    copy(
                        form =
                            form.copy(
                                port = msg.v,
                                error = null,
                                portChosen = true,
                                // An unpicked protocol follows the port as it follows the host.
                                https = form.https || (!form.protocolChosen && portImpliesHttps(msg.v.trim())),
                            ),
                        connectionEdited = true,
                    )
                is Msg.BasePath ->
                    copy(
                        form = form.copy(basePath = msg.v, error = null),
                        connectionEdited = true,
                    )
                is Msg.Username ->
                    copy(
                        form = form.copy(username = msg.v, error = null),
                        connectionEdited = true,
                    )
                is Msg.Password -> copy(form = form.copy(password = msg.v, error = null))
                is Msg.HttpRiskAccepted ->
                    copy(
                        form = form.copy(httpRiskAccepted = msg.accepted, error = null),
                    )
                is Msg.QuickConnect -> copy(quickConnect = msg.state)
                is Msg.PlexAccount -> copy(plexAccount = msg.state)
                is Msg.PlexHomePin -> copy(plexHomePin = msg.value)
                Msg.Submitting -> copy(form = form.copy(submitting = true, error = null))
                is Msg.SubmitDone ->
                    copy(
                        dialogVisible = false,
                        form = LoginForm(),
                        // Read before the copy clears it: an edit and a first login close the
                        // same form and are otherwise indistinguishable afterwards. The name says
                        // which server it was, which a bare 「已添加」 does not once there are several.
                        notice =
                            when {
                                editingServerId == null -> "已连接「${msg.serverName}」"
                                reauthenticating -> "已重新登录「${msg.serverName}」"
                                else -> "已更新「${msg.serverName}」"
                            },
                        editingServerId = null,
                        scanning = false,
                        discovered = emptyList(),
                        publicUsers = emptyList(),
                        quickConnect = QuickConnectUiState.Idle,
                        plexAccount = PlexAccountUiState.Idle,
                        plexHomePin = "",
                        connectionEdited = false,
                        reauthenticating = false,
                    )
                is Msg.SubmitError -> copy(form = form.copy(submitting = false, error = msg.m))
                Msg.ScanStarted -> copy(scanning = true, discovered = emptyList(), scanError = null)
                is Msg.ScanDone ->
                    if (dialogVisible) {
                        copy(scanning = false, discovered = msg.servers, scanError = msg.error)
                    } else {
                        this
                    }
                is Msg.PublicUsers -> if (dialogVisible) copy(publicUsers = msg.users) else this
                is Msg.Notice -> copy(notice = msg.value)
            }
    }
}

private const val QUICK_CONNECT_POLL_INTERVAL_MS = 2_000L
private const val PLEX_PIN_POLL_INTERVAL_MS = 2_000L

private fun sanitizeServerName(value: String): String =
    value
        .replace('\r', ' ')
        .replace('\n', ' ')
        .trim()
        .take(60)

/**
 * What to tell the user when the registry refused an edit. Its refusals are written for them —
 * a child profile's 「请先使用家长 PIN 切换到成人资料」 above all — so the wording is kept.
 */
internal fun Throwable.registryEditMessage(): String = message?.takeIf(String::isNotBlank) ?: "操作没有完成，请重试"
