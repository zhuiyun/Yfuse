package com.yfuse.feature.servers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import com.yfuse.core.account.AccountRepository
import com.yfuse.core.account.AccountState
import com.yfuse.core.account.PasswordTarget

internal fun ServersState.passwordTarget(): PasswordTarget? {
    if (!dialogVisible) return null
    val saved = servers.firstOrNull { it.id == editingServerId } ?: return null
    val target = PasswordTarget.forServer(saved.kind.name, saved.baseUrl, saved.userId, saved.userName) ?: return null
    return target.takeIf { it == PasswordTarget.forServer(form.kind.name, form.url, saved.userId, form.username) }
}

@Composable
fun AccountPasswordControl(
    account: AccountRepository,
    state: ServersState,
    send: (ServersIntent) -> Unit,
) {
    val target = state.passwordTarget() ?: return
    val owner = (account.state.collectAsState().value as? AccountState.SignedIn)?.session?.user ?: return
    ServerPasswordButton(
        owner.id,
        owner.username,
        target,
        state.form.password,
        !state.form.submitting,
        perform = { account.serverPassword(owner.id, target, it).getOrThrow() },
        login = { send(ServersIntent.LoginWithPassword(target, it)) },
    )
}
