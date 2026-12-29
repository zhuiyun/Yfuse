package com.yfuse.feature.servers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yfuse.core.account.AccountApiException
import com.yfuse.core.account.PasswordAction
import com.yfuse.core.account.PasswordProblem
import com.yfuse.core.account.PasswordStatus
import com.yfuse.core.account.PasswordTarget
import com.yfuse.core.designsystem.GlassActionPill
import com.yfuse.core.designsystem.LocalPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** No saved state, clipboard or background retry. Only an explicit login receives the secret. */
@Composable
fun ServerPasswordButton(
    owner: String,
    accountName: String,
    target: PasswordTarget,
    typed: String,
    enabled: Boolean,
    perform: suspend (PasswordAction) -> PasswordStatus,
    login: (String) -> Unit,
) = key(owner, target) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<PasswordStatus?>(null) }
    var message by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf(false) }
    val currentLogin by rememberUpdatedState(login)

    fun run(action: PasswordAction) {
        if (busy || !enabled) return
        busy = true
        deleting = false
        message = ""
        scope.launch {
            try {
                val result = perform(action)
                ensureActive()
                if (result.login != null) {
                    open = false
                    currentLogin(requireNotNull(result.login))
                } else {
                    status = result
                    message =
                        when (action) {
                            is PasswordAction.Save -> "已加密保存。登录失败时请检查密码并更新。"
                            is PasswordAction.Delete -> "已从云端删除，现有登录授权仍然有效。"
                            else -> ""
                        }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                status = null
                message =
                    when {
                        failure is PasswordProblem -> failure.notice
                        failure is AccountApiException && failure.code == "sync_version_conflict" ->
                            "其他设备已修改云端数据，请重新检查"
                        else -> "未能确认云端状态。请检查网络、账号和同步空间后重试。"
                    }
            } finally {
                busy = false
            }
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassActionPill(if (open) "收起同步密码" else "管理同步密码", {
            open = !open
            deleting = false
            if (open) {
                status = null
                run(PasswordAction.Inspect)
            }
        }, Modifier.fillMaxWidth(), enabled = enabled && !busy, compact = true)
        if (open) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${target.username} · ${target.endpoint}", color = LocalPalette.current.text)
                Text(
                    "使用 Yfuse 账号 $accountName 端到端加密同步。其他设备登录同一账号后可使用。移除服务器或更换地址前，请先单独删除云端密码。",
                    color = LocalPalette.current.sub,
                )
                if (message.isNotEmpty()) Text(message, color = LocalPalette.current.text)
                val checked = status
                when {
                    busy -> Text("正在同步…", color = LocalPalette.current.sub)
                    checked == null -> GlassActionPill("重新检查", { run(PasswordAction.Inspect) }, Modifier.fillMaxWidth())
                    deleting -> {
                        Text("删除后所有设备都无法再从云端取回此密码。", color = LocalPalette.current.text)
                        GlassActionPill(
                            "确认删除云端密码",
                            { run(PasswordAction.Delete(checked.version)) },
                            Modifier.fillMaxWidth(),
                        )
                        GlassActionPill("取消", { deleting = false }, Modifier.fillMaxWidth())
                    }
                    else -> {
                        if (checked.saved) {
                            GlassActionPill(
                                "使用云端密码登录",
                                { run(PasswordAction.Use(checked.version)) },
                                Modifier.fillMaxWidth(),
                                prominent = true,
                            )
                            GlassActionPill("删除云端密码", { deleting = true }, Modifier.fillMaxWidth())
                        } else {
                            Text("尚未保存。旧授权不能恢复原密码。", color = LocalPalette.current.sub)
                        }
                        if (typed.isEmpty()) {
                            Text("在上方密码栏输入后，可在此加密保存或更新。", color = LocalPalette.current.sub)
                        } else {
                            GlassActionPill(
                                if (checked.saved) "用输入的密码覆盖云端" else "加密保存输入的密码",
                                { run(PasswordAction.Save(checked.version, typed)) },
                                Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}
