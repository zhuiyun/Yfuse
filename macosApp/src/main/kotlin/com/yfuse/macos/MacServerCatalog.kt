package com.yfuse.macos

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.GlassActionPill
import com.yfuse.desktop.DesktopServerCatalog

@Composable
internal fun ServerCatalog(app: MacController) {
    val signedIn = app.accountState is MacAccountState.SignedIn
    DesktopServerCatalog(
        app,
        recover = if (signedIn && !app.accountBusy) app::recoverServerSessions else null,
        openAccount = { app.navigate(Tab.Account) },
        automaticConnection = !app.manualStartup,
        setAutomaticConnection = app::setAutomaticConnection,
    ) {
        GlassActionPill(
            if (signedIn || !app.accountChecked) "账号与同步" else "登录 Yfuse 账号",
            { app.navigate(Tab.Account) }, Modifier.weight(1f), AppIcons.SettingsAccount,
        )
        if (app.requiresLogin() && signedIn) {
            GlassActionPill(
                if (app.accountBusy) "恢复中…" else "恢复授权",
                app::recoverServerSessions, Modifier.weight(1f), AppIcons.SettingsSync,
                prominent = true, enabled = !app.accountBusy && !app.connecting,
            )
        }
    }
}
