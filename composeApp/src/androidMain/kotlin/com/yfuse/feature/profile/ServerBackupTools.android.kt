package com.yfuse.feature.profile

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.ContextCompat
import com.yfuse.backend.BackendAccess
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ExclusiveUiOperation
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.MinTouchTarget
import com.yfuse.core.designsystem.OperationFeedback
import com.yfuse.core.designsystem.OperationTone
import com.yfuse.core.designsystem.OverlayButton
import com.yfuse.core.designsystem.OverlayButtonRow
import com.yfuse.core.designsystem.OverlayButtonTone
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.YfButton
import com.yfuse.core.designsystem.YfButtonTone
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.logging.AppLog
import com.yfuse.core.migration.MigrationRelayApi
import com.yfuse.core.migration.createMigrationRelayApi
import com.yfuse.core.security.RelayMigrationDescriptor
import com.yfuse.core.security.RelayMigrationPackage
import com.yfuse.core.security.ServerMigrationCrypto
import com.yfuse.core.security.toBase64Url
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text
import com.yfuse.core.designsystem.flatGlass as glass

@Composable
actual fun ServerBackupTools(
    serverCount: Int,
    onExport: (CharArray, Long) -> Result<String>,
    onImport: (String, CharArray, Long) -> Result<Int>,
    onExportRelay: (Long) -> Result<RelayMigrationPackage>,
    onInspectRelay: (String) -> RelayMigrationDescriptor,
    onIsRelay: (String) -> Boolean,
    onImportRelay: (String, ByteArray, Long) -> Result<Int>,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    val activity = context.findActivity()
    var showQr by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var passphrase by remember { mutableStateOf("") }
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var pendingFilePayload by remember { mutableStateOf<String?>(null) }
    var pendingFileSavedMessage by remember { mutableStateOf<String?>(null) }
    var pendingImportPayload by remember { mutableStateOf<String?>(null) }
    var activeMigrationCode by remember { mutableStateOf<String?>(null) }
    var showProtectedExport by remember { mutableStateOf(false) }
    var exportPassphrase by remember { mutableStateOf("") }
    var exportConfirmation by remember { mutableStateOf("") }
    var exportPassphraseError by remember { mutableStateOf<String?>(null) }
    var protectedExportRunning by remember { mutableStateOf(false) }
    val relayApi = migrationRelayApi
    val work = remember { ExclusiveUiOperation() }
    var messageTone by remember { mutableStateOf(OperationTone.Error) }

    DisposableEffect(activity) {
        val existingFlags = activity?.window?.attributes?.flags ?: 0
        val wasAlreadySecure = existingFlags.and(WindowManager.LayoutParams.FLAG_SECURE) != 0
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            if (!wasAlreadySecure) {
                activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    fun validateLegacyPassphrase(): Boolean {
        if (passphrase.length !in
            ServerMigrationCrypto.MIN_PASSPHRASE_LENGTH..ServerMigrationCrypto.MAX_PASSPHRASE_LENGTH
        ) {
            message = "迁移口令至少 ${ServerMigrationCrypto.MIN_PASSPHRASE_LENGTH} 个字符"
            return false
        }
        return true
    }

    suspend fun createProtectedPayload(): String? {
        messageTone = OperationTone.Error
        val now = System.currentTimeMillis() / 1_000L
        if (!BackendAccess.Default.enabled) {
            if (!validateLegacyPassphrase()) return null
            val secret = passphrase.toCharArray()
            return withContext(Dispatchers.Default) {
                try {
                    onExport(secret, now)
                } finally {
                    secret.fill('\u0000')
                }
            }.onFailure { message = it.message ?: "生成受保护备份失败" }
                .getOrNull()
        }
        val migration =
            withContext(Dispatchers.Default) { onExportRelay(now) }
                .onFailure {
                    AppLog.warning(
                        category = "server.migration",
                        event = "protected_content_create_failed",
                        message = "Protected server migration content could not be created",
                        throwable = it,
                    )
                    messageTone = OperationTone.Error
                    message = it.message ?: "生成受保护迁移包失败"
                }.getOrNull() ?: return null
        return try {
            val ticket =
                relayApi.create(
                    migration.relayId,
                    migration.transferSecret.toBase64Url(),
                    migration.payloadSha256,
                )
            activeMigrationCode = ticket.code
            messageTone = OperationTone.Success
            message = "迁移码 ${ticket.code}，15 分钟内有效且只能使用一次"
            migration.envelope
        } catch (error: Exception) {
            AppLog.warning(
                category = "server.migration",
                event = "relay_create_failed",
                message = "One-time migration relay could not be created",
                throwable = error,
            )
            messageTone = OperationTone.Error
            message = error.message ?: "迁移服务暂不可用，请检查网络"
            null
        } finally {
            migration.clearSecret()
        }
    }

    fun importText(text: String) {
        if (work.busy || protectedExportRunning) return
        messageTone = OperationTone.Info
        val decoded =
            runCatching { decodeQrPayload(text) }.getOrElse {
                messageTone = OperationTone.Error
                message = it.message ?: "迁移包无效"
                return
            }
        if (!BackendAccess.Default.enabled && onIsRelay(decoded)) {
            pendingImportPayload = null
            message = "此版本支持强口令离线备份，请从原设备导出强口令文件后导入"
            return
        }
        pendingImportPayload = decoded
        passphrase = ""
        message =
            if (onIsRelay(decoded)) {
                "已读取迁移包，请输入源设备显示的 6 位迁移码"
            } else {
                "这是口令保护的迁移包，请输入导出时设置的至少 12 位口令"
            }
    }

    fun importPendingPayload() {
        if (work.busy || protectedExportRunning) return
        messageTone = OperationTone.Error
        val payload =
            pendingImportPayload ?: run {
                message = "请先扫描二维码或选择迁移文件"
                return
            }
        work.launch(scope, "正在验证并导入服务器…") {
            val now = System.currentTimeMillis() / 1_000L
            val result =
                if (onIsRelay(payload)) {
                    if (passphrase.length != 6 || passphrase.any { it !in '0'..'9' }) {
                        message = "请输入 6 位数字迁移码"
                        return@launch
                    }
                    runCatching {
                        val descriptor = onInspectRelay(payload)
                        val secret = relayApi.redeem(descriptor.relayId, passphrase, descriptor.payloadSha256)
                        try {
                            withContext(Dispatchers.Default) {
                                onImportRelay(payload, secret, now).getOrThrow()
                            }
                        } finally {
                            secret.fill(0)
                        }
                    }
                } else {
                    if (!validateLegacyPassphrase()) return@launch
                    val secret = passphrase.toCharArray()
                    withContext(Dispatchers.Default) {
                        try {
                            onImport(payload, secret, now)
                        } finally {
                            secret.fill('\u0000')
                        }
                    }
                }
            result
                .onSuccess {
                    AppLog.info(
                        category = "server.migration",
                        event = "protected_content_imported",
                        message = "Protected server migration content imported",
                        attributes = mapOf("serverCount" to it.toString()),
                    )
                    passphrase = ""
                    pendingImportPayload = null
                    messageTone = OperationTone.Success
                    message = "已安全导入 $it 个服务器；迁移码已失效，请删除文件/二维码"
                }.onFailure {
                    AppLog.warning(
                        category = "server.migration",
                        event = "protected_content_import_failed",
                        message = "Protected server migration content import failed",
                        throwable = it,
                    )
                    messageTone = OperationTone.Error
                    message = it.message ?: "导入失败"
                }
        }
    }

    val exportFile =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/json"),
        ) { uri ->
            val payload = pendingFilePayload
            val savedMessage = pendingFileSavedMessage ?: "服务器备份已保存"
            pendingFilePayload = null
            pendingFileSavedMessage = null
            if (uri != null && payload != null) {
                runCatching {
                    context.contentResolver
                        .openOutputStream(uri)
                        ?.bufferedWriter()
                        ?.use { it.write(payload) }
                        ?: error("无法写入文件")
                }.onSuccess {
                    AppLog.info(
                        category = "server.migration",
                        event = "file_exported",
                        message = "Server backup file exported",
                    )
                    messageTone = OperationTone.Success
                    message = savedMessage
                }.onFailure {
                    AppLog.error(
                        category = "server.migration",
                        event = "file_export_failed",
                        message = "Server backup file export failed",
                        throwable = it,
                    )
                    messageTone = OperationTone.Error
                    message = it.message ?: "保存失败"
                }
            }
        }
    val importFile =
        rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument(),
        ) { uri ->
            if (uri != null) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use(::readLimitedText)
                        ?: error("无法读取文件")
                }.onSuccess(::importText)
                    .onFailure {
                        AppLog.warning(
                            category = "server.migration",
                            event = "file_read_failed",
                            message = "Server backup file could not be read",
                            throwable = it,
                        )
                        messageTone = OperationTone.Error
                        message = it.message ?: "读取失败"
                    }
            }
        }
    val saveQr =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("image/png"),
        ) { uri ->
            val bitmap = qrBitmap
            if (uri != null && bitmap != null) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use {
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                    } ?: error("无法写入图片")
                }.onSuccess {
                    AppLog.info(
                        category = "server.migration",
                        event = "qr_exported",
                        message = "Server migration QR image exported",
                    )
                    messageTone = OperationTone.Success
                    message = "二维码已保存"
                }.onFailure {
                    AppLog.error(
                        category = "server.migration",
                        event = "qr_export_failed",
                        message = "Server migration QR image export failed",
                        throwable = it,
                    )
                    messageTone = OperationTone.Error
                    message = it.message ?: "保存失败"
                }
            }
        }
    val importQrImage =
        rememberLauncherForActivityResult(
            ActivityResultContracts.GetContent(),
        ) { uri ->
            if (uri != null) {
                runCatching {
                    val bitmap =
                        context.contentResolver
                            .openInputStream(uri)
                            ?.use(BitmapFactory::decodeStream)
                            ?: error("无法读取图片")
                    decodeQrBitmap(bitmap)
                }.onSuccess(::importText)
                    .onFailure {
                        AppLog.warning(
                            category = "server.migration",
                            event = "qr_image_unrecognized",
                            message = "Selected image did not contain a valid server migration QR code",
                            throwable = it,
                        )
                        messageTone = OperationTone.Error
                        message = "未识别到有效的服务器二维码"
                    }
            }
        }
    val scanner =
        rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            result.data?.getStringExtra(QrScannerActivity.EXTRA_RESULT)?.let(::importText)
        }
    val cameraPermission =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            if (granted) {
                scanner.launch(Intent(context, QrScannerActivity::class.java))
            } else {
                AppLog.warning(
                    category = "server.migration",
                    event = "camera_permission_denied",
                    message = "Camera permission denied for server migration scanner",
                )
                messageTone = OperationTone.Error
                message = "需要相机权限才能扫码；仍可从相册导入二维码"
            }
        }

    fun closeProtectedExport() {
        // A String cannot be wiped, but no reference to the typed passphrase outlives the dialog.
        exportPassphrase = ""
        exportConfirmation = ""
        exportPassphraseError = null
        showProtectedExport = false
    }

    /**
     * 口令导出: the passphrase-protected package the TV also writes, for a move without the online
     * relay. It goes through the same document picker as 导出文件; the passphrase only ever exists
     * here as a CharArray that is zeroed as soon as the package is sealed.
     */
    fun exportWithPassphrase() {
        if (work.busy || protectedExportRunning) return
        messageTone = OperationTone.Error
        protectedExportPassphraseError(exportPassphrase, exportConfirmation)?.let { reason ->
            exportPassphraseError = reason
            return
        }
        val secret = exportPassphrase.toCharArray()
        closeProtectedExport()
        protectedExportRunning = true
        scope.launch {
            val now = System.currentTimeMillis() / 1_000L
            val result =
                try {
                    withContext(Dispatchers.Default) { onExport(secret, now) }
                } finally {
                    secret.fill('\u0000')
                    protectedExportRunning = false
                }
            result
                .onSuccess { payload ->
                    pendingFilePayload = payload
                    pendingFileSavedMessage =
                        "口令保护备份已保存，请在 $PROTECTED_EXPORT_TTL_MINUTES 分钟内用同一口令导入"
                    exportFile.launch("Yfuse-servers.protected.json")
                }.onFailure {
                    // ServerRegistry has already logged the failure; the message names no secret.
                    messageTone = OperationTone.Error
                    message = it.message ?: "生成口令保护备份失败"
                }
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .glass(AppShapes.card, palette.card, palette.border)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(42.dp)
                    .glass(
                        CircleShape,
                        LocalAccentColors.current.accent.copy(alpha = 0.14f),
                        LocalAccentColors.current.accent.copy(alpha = 0.24f),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    AppIcons.Server,
                    contentDescription = null,
                    tint = LocalAccentColors.current.accent,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text("迁移服务器", style = AppTypography.body.strong, color = palette.text)
                Spacer(Modifier.height(3.dp))
                Text(
                    if (serverCount > 0) {
                        "$serverCount 个服务器；登录状态仅通过受保护迁移包传输"
                    } else {
                        "暂无可迁移的服务器"
                    },
                    style = AppTypography.caption.reading,
                    color = palette.sub2,
                )
            }
        }

        val importingRelay = pendingImportPayload?.let(onIsRelay) == true
        if (pendingImportPayload != null || !BackendAccess.Default.enabled) {
            OutlinedTextField(
                value = passphrase,
                enabled = !work.busy && !protectedExportRunning,
                onValueChange = {
                    passphrase = migrationCredentialInput(it, importingRelay)
                    message = null
                },
                modifier = Modifier.fillMaxWidth(),
                label = {
                    Text(
                        if (importingRelay) {
                            "6 位数字迁移码"
                        } else {
                            "保护口令（至少 12 个字符）"
                        },
                    )
                },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType =
                            if (importingRelay) {
                                KeyboardType.NumberPassword
                            } else {
                                KeyboardType.Password
                            },
                    ),
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
            )
        }
        if (pendingImportPayload != null) {
            Text(
                if (serverCount == 0) {
                    "导入后会添加迁移包中的服务器和登录状态。"
                } else {
                    "本机已有 $serverCount 个服务器。相同地址和用户的配置将更新，其他服务器和已有的默认选择将保留。"
                },
                style = AppTypography.body.medium,
                color = palette.text,
            )
            YfButton(
                label = if (work.busy) "正在导入…" else "确认导入",
                enabled = !protectedExportRunning && !work.busy && migrationCredentialReady(passphrase, importingRelay),
                loading = work.busy,
                modifier = Modifier.fillMaxWidth(),
                onClick = ::importPendingPayload,
            )
            YfButton(
                label = "取消本次导入",
                enabled = !work.busy && !protectedExportRunning,
                modifier = Modifier.fillMaxWidth(),
                tone = YfButtonTone.Secondary,
                onClick = {
                    pendingImportPayload = null
                    passphrase = ""
                    message = null
                },
            )
        } else {
            Text(
                if (BackendAccess.Default.enabled) {
                    "现在换设备可生成一次性迁移码。保存受保护文件请选择口令导出。两种方式均需在 15 分钟内导入。"
                } else {
                    "离线迁移请设置保护口令，接收设备须在 15 分钟内使用同一口令导入。"
                },
                style = AppTypography.body.medium,
                color = palette.sub2,
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            YfButton(
                label = if (BackendAccess.Default.enabled) "生成迁移码" else "生成离线二维码",
                onClick = {
                    work.launch(scope, "正在生成受保护迁移包…") {
                        val payload = createProtectedPayload() ?: return@launch
                        val encoded =
                            runCatching { encodeQrPayload(payload) }.getOrElse {
                                messageTone = OperationTone.Error
                                message = it.message ?: "迁移包无法编码为二维码"
                                return@launch
                            }
                        qrBitmap =
                            runCatching { qrBitmap(encoded) }
                                .onFailure {
                                    AppLog.warning(
                                        category = "server.migration",
                                        event = "qr_generation_failed",
                                        message = "Protected server migration QR code generation failed",
                                        throwable = it,
                                        attributes = mapOf("payloadChars" to encoded.length.toString()),
                                    )
                                }.getOrNull()
                        if (qrBitmap == null) {
                            messageTone = OperationTone.Error
                            message = "服务器过多，二维码容量不足，请使用受保护文件导出"
                        } else {
                            showQr = true
                        }
                    }
                },
                enabled = serverCount > 0 && !work.busy && !protectedExportRunning,
                modifier = Modifier.weight(1f),
            )
            YfButton(
                label = "扫描迁移码",
                onClick = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        scanner.launch(Intent(context, QrScannerActivity::class.java))
                    } else {
                        cameraPermission.launch(Manifest.permission.CAMERA)
                    }
                },
                enabled = !work.busy && !protectedExportRunning,
                modifier = Modifier.weight(1f),
                tone = YfButtonTone.Secondary,
            )
        }

        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .glass(
                    RoundedCornerShape(13.dp),
                    palette.card2,
                    palette.border.copy(alpha = 0.72f),
                ),
        ) {
            // Keep exports together and imports together when all four labels no longer fit.
            val measurer = rememberTextMeasurer()
            val exportLabel = if (BackendAccess.Default.enabled) "迁移文件" else "导出文件"
            val passwordExportLabel = "口令导出"
            val importLabel = "导入文件"
            val scanLabel = "相册识别"
            val labels = listOf(exportLabel, passwordExportLabel, importLabel, scanLabel)
            val longest = labels.maxOf { measurer.measure(it, AppTypography.caption.strong).size.width }
            val compact = maxWidth < (with(LocalDensity.current) { longest.toDp() } + 12.dp) * labels.size

            @Composable
            fun RowScope.ExportActions() {
                MigrationLink(
                    exportLabel,
                    Modifier.weight(1f),
                    serverCount > 0 && !work.busy && !protectedExportRunning,
                ) {
                    work.launch(scope, "正在生成受保护备份…") {
                        createProtectedPayload()?.let {
                            pendingFilePayload = it
                            exportFile.launch("Yfuse-servers.secure.json")
                        }
                    }
                }
                MigrationDivider()
                MigrationLink(
                    passwordExportLabel,
                    Modifier.weight(1f),
                    serverCount > 0 && !protectedExportRunning && !work.busy,
                ) {
                    message = null
                    showProtectedExport = true
                }
            }

            @Composable
            fun RowScope.ImportActions() {
                MigrationLink(importLabel, Modifier.weight(1f), !work.busy && !protectedExportRunning) {
                    importFile.launch(arrayOf("application/json", "text/plain", "*/*"))
                }
                MigrationDivider()
                MigrationLink(scanLabel, Modifier.weight(1f), !work.busy && !protectedExportRunning) {
                    importQrImage.launch("image/*")
                }
            }

            if (compact) {
                Column {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { ExportActions() }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(palette.border))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { ImportActions() }
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    ExportActions()
                    MigrationDivider()
                    ImportActions()
                }
            }
        }

        when {
            work.busy -> OperationFeedback(work.label.orEmpty(), OperationTone.Working)
            protectedExportRunning -> OperationFeedback("正在加密备份…", OperationTone.Working)
            message != null -> OperationFeedback(message.orEmpty(), messageTone)
        }
        Text(
            if (BackendAccess.Default.enabled) {
                "新迁移包由随机 256 位密钥使用 AES-256-GCM 加密；6 位迁移码仅能在线尝试 5 次，" +
                    "15 分钟后失效且只能兑换一次。服务端不接收或保存备份内容。" +
                    "口令导出不经过迁移服务，由你设置的至少 12 位口令加密，同样 15 分钟内有效，电视端也可导入。" +
                    "导入后请删除文件/二维码；" +
                    "若曾外泄，请在 Emby 注销会话以轮换访问令牌。"
            } else {
                "使用至少 12 个字符的保护口令在本机加密备份；接收设备需输入同一口令。" +
                    "备份 15 分钟内有效，电视端也可导入。" +
                    "文件和二维码包含服务器登录信息，导入后请妥善清理。"
            },
            style = AppTypography.caption.reading,
            color = palette.sub2,
        )
    }

    if (showProtectedExport) {
        GlassDialog(
            onDismiss = ::closeProtectedExport,
            // The window already holds FLAG_SECURE; the dialog's own window says so explicitly.
            properties =
                DialogProperties(
                    usePlatformDefaultWidth = false,
                    decorFitsSystemWindows = false,
                    securePolicy = SecureFlagPolicy.SecureOn,
                ),
        ) {
            OverlayHeader(
                title = "口令保护导出",
                subtitle =
                    "用自设口令加密服务器与登录信息，不经过迁移服务；" +
                        "文件 $PROTECTED_EXPORT_TTL_MINUTES 分钟内有效，导入时输入同一口令。",
                onClose = ::closeProtectedExport,
            )
            OutlinedTextField(
                value = exportPassphrase,
                onValueChange = {
                    exportPassphrase = it.take(ServerMigrationCrypto.MAX_PASSPHRASE_LENGTH)
                    exportPassphraseError = null
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("保护口令（至少 ${ServerMigrationCrypto.MIN_PASSPHRASE_LENGTH} 位）") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = exportConfirmation,
                onValueChange = {
                    exportConfirmation = it.take(ServerMigrationCrypto.MAX_PASSPHRASE_LENGTH)
                    exportPassphraseError = null
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("再次输入口令") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                exportPassphraseError ?: "口令无法找回；请勿与备份文件放在同一处。",
                style = AppTypography.caption.medium,
                color = if (exportPassphraseError != null) palette.error else palette.sub2,
            )
            OverlayButtonRow(
                dismissLabel = "取消",
                confirmLabel = "导出",
                onDismiss = ::closeProtectedExport,
                onConfirm = ::exportWithPassphrase,
                confirmEnabled = exportPassphrase.isNotEmpty() && exportConfirmation.isNotEmpty(),
            )
        }
    }

    val displayedQr = qrBitmap
    if (showQr && displayedQr != null) {
        GlassDialog(onDismiss = { showQr = false }) {
            OverlayHeader(
                title = "受保护的服务器迁移码",
                subtitle =
                    if (BackendAccess.Default.enabled) {
                        "迁移码 ${activeMigrationCode ?: "------"} · 15 分钟内仅可使用一次"
                    } else {
                        "接收设备需输入相同的保护口令"
                    },
                onClose = { showQr = false },
            )
            Image(
                bitmap = displayedQr.asImageBitmap(),
                contentDescription = "服务器迁移二维码",
                modifier = Modifier.fillMaxWidth(),
            )
            Column(
                Modifier.fillMaxWidth().padding(top = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OverlayButton(
                    label = "关闭",
                    onClick = { showQr = false },
                    modifier = Modifier.fillMaxWidth(),
                )
                OverlayButton(
                    label = "保存二维码",
                    onClick = { saveQr.launch("Yfuse-servers-qr.png") },
                    modifier = Modifier.fillMaxWidth(),
                    tone = OverlayButtonTone.Primary,
                )
            }
        }
    }
}

/** Process-wide, immutable client; it owns a pooled HTTP engine and is safe to reuse. */
private val migrationRelayApi: MigrationRelayApi by lazy { createMigrationRelayApi() }

/** How long a 口令导出 package stays importable: the registry seals it with the default lifetime. */
private const val PROTECTED_EXPORT_TTL_MINUTES = ServerMigrationCrypto.DEFAULT_TTL_SECONDS / 60

/**
 * Why a 口令导出 passphrase cannot be used, or null when it can.
 *
 * The rules are the ones [ServerMigrationCrypto] enforces when it seals the package, and so the ones
 * every import — this screen's and the TV's — asks for; checking them first lets the dialog say which
 * one failed. The confirmation is the only addition: a typo here would lock the file for good.
 */
internal fun protectedExportPassphraseError(
    passphrase: String,
    confirmation: String,
): String? =
    when {
        passphrase.length < ServerMigrationCrypto.MIN_PASSPHRASE_LENGTH ->
            "保护口令至少需要 ${ServerMigrationCrypto.MIN_PASSPHRASE_LENGTH} 个字符"
        passphrase.length > ServerMigrationCrypto.MAX_PASSPHRASE_LENGTH ->
            "保护口令最多 ${ServerMigrationCrypto.MAX_PASSPHRASE_LENGTH} 个字符"
        passphrase.all(Char::isWhitespace) -> "保护口令不能只包含空白字符"
        passphrase != confirmation -> "两次输入的口令不一致"
        else -> null
    }

@Composable
private fun MigrationLink(
    label: String,
    modifier: Modifier,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Text(
        label,
        style = AppTypography.caption.strong,
        color = if (enabled) LocalAccentColors.current.accent else LocalPalette.current.sub2,
        modifier =
            modifier
                .pressable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
                .heightIn(min = MinTouchTarget)
                .wrapContentHeight()
                .padding(vertical = 8.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

@Composable
private fun MigrationDivider() {
    val palette = LocalPalette.current
    Box(
        Modifier
            .size(width = 1.dp, height = 18.dp)
            .background(palette.border.copy(alpha = if (palette.isDark) 0.24f else 0.48f)),
    )
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

internal fun migrationCredentialInput(
    value: String,
    relay: Boolean,
): String =
    if (relay) value.filter { it in '0'..'9' }.take(6) else value.take(ServerMigrationCrypto.MAX_PASSPHRASE_LENGTH)

internal fun migrationCredentialReady(
    value: String,
    relay: Boolean,
): Boolean =
    if (relay) {
        value.length == 6 && value.all { it in '0'..'9' }
    } else {
        value.length in ServerMigrationCrypto.MIN_PASSPHRASE_LENGTH..ServerMigrationCrypto.MAX_PASSPHRASE_LENGTH
    }
