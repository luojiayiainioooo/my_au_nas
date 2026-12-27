package io.github.auconputer.app.ui.screens

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.BuildConfig
import io.github.auconputer.app.data.ConfigBackupCodec
import io.github.auconputer.app.data.ConfigBackupException
import io.github.auconputer.app.data.HomeHubClient
import io.github.auconputer.app.data.ServerConfig
import io.github.auconputer.app.service.HubNsdPublisher
import io.github.auconputer.app.ui.glass.IosGroupedRow
import io.github.auconputer.app.ui.glass.IosGroupedSection
import io.github.auconputer.app.ui.glass.IosLargeHeader
import io.github.auconputer.app.ui.glass.IosSwitch
import io.github.auconputer.app.ui.glass.LiquidGlassButton
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.LocalThemeAppearance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 服务端专属精简配置页：聚焦本机中枢端口、Token 与可选 Root 能力开关
 */
@Composable
fun HubSettingsScreen(
    config: ServerConfig,
    onSave: (ServerConfig) -> Unit
) {
    var terminalName by remember(config.terminalName) { mutableStateOf(config.terminalName) }
    var hubPortText by remember(config.hubPort) { mutableStateOf(config.hubPort.toString()) }
    var hubToken by remember(config.hubToken) { mutableStateOf(config.hubToken) }
    var useRootFeatures by remember(config.hubUseRootFeatures) { mutableStateOf(config.hubUseRootFeatures) }
    var showThemeStudio by remember { mutableStateOf(false) }
    val currentAppearance = LocalThemeAppearance.current
    val context = LocalContext.current

    // 保存和恢复备份都可能更换入口。旧端口的发现授权不能跟着配置迁移到新服务。
    fun saveConfig(updated: ServerConfig) {
        if (updated.hubPort != config.hubPort || updated.directTlsPort != config.directTlsPort) {
            HubNsdPublisher.stop(context)
        }
        onSave(updated)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        IosLargeHeader(title = "中枢配置")

        IosGroupedSection(title = "本机连接 (127.0.0.1)") {
            val tfColors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = LiquidPalette.FireflyTeal,
                unfocusedBorderColor = LiquidPalette.CardBorder,
                focusedContainerColor = LiquidPalette.SecondarySurface,
                unfocusedContainerColor = LiquidPalette.SecondarySurface,
                focusedTextColor = LiquidPalette.TextPrimary,
                unfocusedTextColor = LiquidPalette.TextPrimary,
                focusedLabelColor = LiquidPalette.FireflyTeal,
                unfocusedLabelColor = LiquidPalette.TextSecondary
            )

            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = terminalName,
                    onValueChange = { terminalName = it },
                    label = { Text("中枢名称", fontSize = 12.sp) },
                    textStyle = TextStyle(fontSize = 14.sp),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = tfColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = hubPortText,
                    onValueChange = { hubPortText = it.filter { c -> c.isDigit() } },
                    label = { Text("Home Hub 端口", fontSize = 12.sp) },
                    textStyle = TextStyle(fontSize = 14.sp),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = tfColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = hubToken,
                    onValueChange = { hubToken = it },
                    label = { Text("Home Hub Token", fontSize = 12.sp) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    textStyle = TextStyle(fontSize = 14.sp),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = tfColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        IosGroupedSection(title = "外观") {
            IosGroupedRow(
                title = "外观与皮肤",
                subtitle = currentAppearance.resolvedPreset().name,
                icon = Icons.Rounded.Palette,
                iconTint = LiquidPalette.FireflyTeal,
                showDivider = false,
                onClick = { showThemeStudio = true },
                trailing = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = LiquidPalette.TextMuted
                    )
                }
            )
        }

        if (showThemeStudio) {
            ThemeStudioDialog(
                current = currentAppearance,
                isFirstLaunch = false,
                onDismiss = { showThemeStudio = false }
            )
        }

        IosGroupedSection(title = "硬件能力") {
            IosGroupedRow(
                title = "启用 Root 增强",
                subtitle = "充电阈值控制与时钟强跳，无 Root 自动跳过",
                showDivider = false,
                trailing = {
                    IosSwitch(
                        checked = useRootFeatures,
                        onCheckedChange = { useRootFeatures = it }
                    )
                }
            )
        }

        LiquidGlassButton(
            text = "保存",
            icon = Icons.Rounded.Check,
            accentStart = LiquidPalette.FireflyTeal,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val updated = config.copy(
                    terminalName = terminalName.trim().ifBlank { "my_au_nas中枢" },
                    lanHost = "127.0.0.1",
                    hubPort = hubPortText.toIntOrNull()?.coerceIn(1, 65535) ?: 5245,
                    hubToken = hubToken.trim(),
                    hubUseRootFeatures = useRootFeatures
                )
                saveConfig(updated)
            }
        )

        // 这是即时开关，只读取上方已经保存的配置，不广告输入框里尚未确认的端口。
        IosGroupedSection(title = "局域网发现") {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HubDiscoveryControl(config, "局域网零配置发现（mDNS）")
                Text(
                    "开关即时生效，应用进程重启后默认关闭。修改端口请先保存。外部 Termux 和内置引擎都需要可用的局域网 TLS 入口。",
                    color = LiquidPalette.TextSecondary,
                    fontSize = 13.sp
                )
                Text(
                    "同一局域网内的设备可看到随机服务名、端口和协议标记。广播不含凭据或证书指纹。发现后仍需通过可信渠道核对证书与凭据。",
                    color = LiquidPalette.TextSecondary,
                    fontSize = 13.sp
                )
            }
        }

        // 仅说明接入步骤；此页不修改 nas.env，不启动桥接程序，也不会自动把资料发给 AI。
        IosGroupedSection(title = "AI MCP 只读数据接口") {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("1. 在 Hub 的 nas.env 中单独添加一行：", color = LiquidPalette.TextPrimary, fontSize = 14.sp)
                Text("HUB_MCP_ENABLED=1", color = LiquidPalette.FireflyTeal, fontSize = 14.sp)
                Text(
                    "2. 让 Hub 重新加载配置。在电脑的 AI 客户端中，将本地 Python 设为 MCP 启动命令，参数填写 pc-tools/mcp_bridge.py 的完整路径。",
                    color = LiquidPalette.TextSecondary,
                    fontSize = 13.sp
                )
                Text(
                    "3. 先确认桥接程序只能读取允许分享的学习资料，再让 AI 检索，例如“查找三角函数复习笔记”。",
                    color = LiquidPalette.TextSecondary,
                    fontSize = 13.sp
                )
                Text(
                    "只读不等于保密，检索结果可能发送给模型。不要授权私密目录，也不要把 Token 写入对话。开启 mDNS 不会开启 MCP。",
                    color = LiquidPalette.TextSecondary,
                    fontSize = 13.sp
                )
            }
        }

        // 备份以 DataStore 已提交的配置为准，输入框里的未保存草稿不能误当作持久状态。
        HubMaintenance(config) { restored ->
            terminalName = restored.terminalName
            hubPortText = restored.hubPort.toString()
            hubToken = restored.hubToken
            useRootFeatures = restored.hubUseRootFeatures
            saveConfig(restored)
        }

        Spacer(Modifier.height(92.dp))
    }
}

/**
 * 备份只走系统文档选择器，不授予目录访问权，不保留长期 URI 授权。
 * 导出先加密再创建文档，跨选择器只保留密文；导入先选文件再输口令，校验后仍需确认。
 * 口令、解密结果不进 rememberSaveable，进程重建后必须重新选择/输入。
 */
@Composable
private fun HubMaintenance(config: ServerConfig, onRestore: (ServerConfig) -> Unit) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf<Uri?>(null) }
    var encrypted by remember { mutableStateOf<ByteArray?>(null) }
    var preview by remember { mutableStateOf<ServerConfig?>(null) }
    var release by remember { mutableStateOf("当前版本 ${BuildConfig.VERSION_NAME} · 仅点击时访问 GitHub") }

    fun notifyUser(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    fun runTask(task: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                task()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ConfigBackupException) {
                notifyUser(e.message ?: "备份处理失败")
            } catch (_: Exception) {
                // 文档提供方或网络库的异常可能包含 URI、路径等私密信息。
                notifyUser("操作失败，请检查文件、授权或网络后重试")
            } finally {
                busy = false
            }
        }
    }

    val createDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ConfigBackupCodec.MIME_TYPE)
    ) { uri ->
        val blob = encrypted
        encrypted = null
        if (uri != null && blob != null) {
            runTask {
                withContext(Dispatchers.IO) {
                    require(uri.scheme == "content")
                    requireNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(blob) }
                }
                notifyUser("加密配置已导出，请妥善保管口令")
            }
        } else if (uri != null) notifyUser("导出会话已过期，请重新操作")
    }
    val openDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && uri.scheme == "content") source = uri
    }

    IosGroupedSection(title = if (busy) "正在处理…" else "配置备份与更新") {
        IosGroupedRow(
            title = "导出加密配置", subtitle = "仅导出已保存的连接配置 · .myaunas-cfg",
            showDivider = true, onClick = { if (!busy) exporting = true },
            trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null) }
        )
        IosGroupedRow(
            title = "导入加密配置", subtitle = "验证口令并预览后再覆盖",
            showDivider = true, onClick = {
                // 部分文档提供方不识别自定义扩展名；内容边界由大小、魔数、认证标签和字段校验保证。
                if (!busy) runCatching { openDocument.launch(arrayOf("*/*")) }
                    .onFailure { notifyUser("无法打开系统文档选择器") }
            },
            trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null) }
        )
        IosGroupedRow(
            title = "手动检查更新", subtitle = release, showDivider = false,
            onClick = {
                runTask {
                    val latest = HomeHubClient().checkLatestRelease().getOrThrow()
                    val tag = latest.tag.trim().take(64)
                    require(tag.isNotBlank())
                    release = if (tag.removePrefix("v") == BuildConfig.VERSION_NAME) {
                        "当前已是最新版本 · $tag"
                    } else "当前 ${BuildConfig.VERSION_NAME} · 最新发布 $tag"
                }
            },
            trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null) }
        )
    }

    val selected = source
    if (exporting || selected != null) {
        BackupPasswordDialog(exporting, onDismiss = { source = null; exporting = false }) { password ->
            source = null
            exporting = false
            runTask {
                try {
                    if (selected == null) {
                        encrypted = withContext(Dispatchers.Default) {
                            val raw = config.toJsonString()
                            // 不能生成本机自身都无法恢复的备份（例如尚未配置 Token）。
                            validatedBackup(raw)
                            ConfigBackupCodec.encrypt(raw, password)
                        }
                        try {
                            createDocument.launch(ConfigBackupCodec.suggestedFileName())
                        } catch (e: Exception) {
                            encrypted = null
                            throw e
                        }
                    } else {
                        preview = withContext(Dispatchers.IO) {
                            val blob = requireNotNull(resolver.openInputStream(selected)).use {
                                ConfigBackupCodec.readBounded(it)
                            }
                            validatedBackup(ConfigBackupCodec.decrypt(blob, password))
                        }
                    }
                } finally {
                    password.fill('\u0000')
                }
            }
        }
    }

    preview?.let { restored ->
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text("覆盖中枢配置？") },
            text = {
                val root = if (restored.hubUseRootFeatures) "开启" else "关闭"
                Text("中枢：${restored.terminalName}\n本机端口：${restored.hubPort}\nRoot 增强：$root\n将替换连接配置与凭据，不更改 NAS 文件或外部守护。")
            },
            confirmButton = {
                TextButton(onClick = { preview = null; onRestore(restored) }) { Text("确认导入") }
            },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("取消") } }
        )
    }
}

/** 认证通过只证明口令与密文匹配。禁止缺字段的任意 JSON 借默认值覆盖配置或改写本机目标。 */
private fun validatedBackup(raw: String): ServerConfig {
    val json = JSONObject(raw)
    val schema = JSONObject(ServerConfig().toJsonString())
    val keys = schema.keys()
    while (keys.hasNext()) {
        val key = keys.next()
        if (json.opt(key)?.javaClass != schema.get(key).javaClass) {
            throw ConfigBackupException("配置字段缺失或类型不匹配，未导入")
        }
    }
    val cfg = ServerConfig.fromJsonString(raw)
    if (cfg.hubPort !in 1..65535 || cfg.nasPort !in 1..65535 || cfg.directTlsPort !in 1..65535 ||
        cfg.hubToken.isBlank() || cfg.hubToken.startsWith("enc:v1:") || cfg.hubToken.any { it.code !in 32..126 } ||
        cfg.terminalName.length > 128 || cfg.terminalName.any { it.isISOControl() } ||
        cfg.lanHost !in setOf("", "127.0.0.1", "localhost", "::1") ||
        cfg.directHost.isNotBlank() || cfg.tailscaleHost.isNotBlank()
    ) throw ConfigBackupException("只接受有效的本机 Hub 配置，请检查地址、端口和 Token")
    return cfg.copy(lanHost = "127.0.0.1")
}

@Composable
private fun BackupPasswordDialog(export: Boolean, onDismiss: () -> Unit, onSubmit: (CharArray) -> Unit) {
    var password by remember { mutableStateOf("") }
    var repeatPassword by remember { mutableStateOf("") }
    val ready = password.length >= ConfigBackupCodec.MIN_PASSWORD_LEN && (!export || password == repeatPassword)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (export) "设置备份口令" else "解密备份") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("至少 ${ConfigBackupCodec.MIN_PASSWORD_LEN} 位。建议使用长口令，遗失后无法找回。")
                OutlinedTextField(
                    value = password, onValueChange = { password = it }, singleLine = true,
                    label = { Text("备份口令") }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                )
                if (export) {
                    OutlinedTextField(
                        value = repeatPassword, onValueChange = { repeatPassword = it }, singleLine = true,
                        label = { Text("再次输入口令") }, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = ready, onClick = {
                val chars = password.toCharArray()
                password = ""
                repeatPassword = ""
                onSubmit(chars)
            }) { Text(if (export) "选择保存位置" else "解密预览") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
