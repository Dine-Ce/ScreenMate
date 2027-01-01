package com.screenmate.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.screenmate.app.ai.VisionClient
import com.screenmate.app.music.NeteaseMusicClient
import com.screenmate.app.music.NeteaseWebLoginDialog
import com.screenmate.app.xhs.XhsWebLoginDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.screenmate.app.BuildConfig
import com.screenmate.app.R
import com.screenmate.app.capture.TaskNotificationHelper
import com.screenmate.app.data.AppSettings
import com.screenmate.app.data.AppStore
import com.screenmate.app.data.PersonaPreset
import com.screenmate.app.data.RuntimeSnapshot
import java.io.File
import java.util.UUID

@Composable
fun ScreenMateApp(
    onRequestNotificationPermission: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRequestProjectionPermission: () -> Unit,
    onStartMcpService: () -> Unit,
    onStopMcpService: () -> Unit,
    onStartLocalWatch: (Int, String) -> Unit,
    onStopLocalWatch: () -> Unit,
    onPickWallpaper: () -> Unit,
    onResetWallpaper: () -> Unit,
    onPickCustomIcon: () -> Unit,
    onResetCustomIcon: () -> Unit,
    onSaveSettings: (AppSettings) -> Unit
) {
    val settings by AppStore.settings.collectAsState()
    val runtime by AppStore.runtime.collectAsState()
    val palette = if (settings.darkTheme) DarkGlassPalette else LightGlassPalette
    var activeTab by remember { mutableIntStateOf(0) }

    CompositionLocalProvider(LocalGlassPalette provides palette) {
        MaterialTheme {
            Box(modifier = Modifier.fillMaxSize()) {
                WallpaperLayer(customPath = settings.customWallpaperPath, palette = palette)

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                ) {
                    TopGlassBar(
                        mcpRunning = runtime.mcpRunning,
                        isDark = settings.darkTheme,
                        onToggleTheme = {
                            onSaveSettings(settings.copy(darkTheme = !settings.darkTheme))
                        },
                        onPickWallpaper = onPickWallpaper
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        Crossfade(targetState = activeTab, label = "tabs") { tab ->
                            when (tab) {
                                0 -> StatusTab(
                                    settings = settings,
                                    runtime = runtime,
                                    onRequestNotificationPermission = onRequestNotificationPermission,
                                    onRequestOverlayPermission = onRequestOverlayPermission,
                                    onRequestProjectionPermission = onRequestProjectionPermission,
                                    onStartMcpService = onStartMcpService,
                                    onStopMcpService = onStopMcpService
                                )
                                1 -> CompanionTab(
                                    settings = settings,
                                    runtime = runtime,
                                    onStartLocalWatch = onStartLocalWatch,
                                    onStopLocalWatch = onStopLocalWatch,
                                    onSaveSettings = onSaveSettings
                                )
                                else -> SettingsTab(
                                    settings = settings,
                                    onSaveSettings = onSaveSettings,
                                    onPickWallpaper = onPickWallpaper,
                                    onResetWallpaper = onResetWallpaper,
                                    onPickCustomIcon = onPickCustomIcon,
                                    onResetCustomIcon = onResetCustomIcon
                                )
                            }
                        }
                    }

                    BottomGlassDock(
                        activeTab = activeTab,
                        onSelect = { activeTab = it }
                    )
                }
            }
        }
    }
}

@Composable
private fun WallpaperLayer(customPath: String?, palette: GlassPalette) {
    val customBitmap = remember(customPath) {
        customPath?.let { path ->
            val f = File(path)
            if (f.exists()) runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull() else null
        }
    }
    Box(modifier = Modifier.fillMaxSize()) {
        if (customBitmap != null) {
            Image(
                bitmap = customBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Image(
                painter = painterResource(id = R.drawable.bg_default_sakura),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(palette.scrimTop, palette.scrimBottom)
                    )
                )
        )
    }
}

@Composable
private fun TopGlassBar(
    mcpRunning: Boolean,
    isDark: Boolean,
    onToggleTheme: () -> Unit,
    onPickWallpaper: () -> Unit
) {
    val p = LocalGlassPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        GlassIconCircle(icon = Icons.Outlined.Image, onClick = onPickWallpaper)

        GlassCard(cornerRadius = 22.dp, strong = true) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (mcpRunning) p.statusOk else p.textMuted)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "ScreenMate v${BuildConfig.VERSION_NAME}",
                    color = p.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.5.sp
                )
            }
        }

        GlassIconCircle(
            icon = if (isDark) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
            onClick = onToggleTheme
        )
    }
}

@Composable
private fun GlassIconCircle(icon: ImageVector, onClick: () -> Unit) {
    val p = LocalGlassPalette.current
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(p.cardFillStrong)
            .border(1.dp, p.cardBorder, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = p.textPrimary, modifier = Modifier.size(19.dp))
    }
}

@Composable
private fun StatusTab(
    settings: AppSettings,
    runtime: RuntimeSnapshot,
    onRequestNotificationPermission: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRequestProjectionPermission: () -> Unit,
    onStartMcpService: () -> Unit,
    onStopMcpService: () -> Unit
) {
    val p = LocalGlassPalette.current
    val context = LocalContext.current
    val activePreset = AppStore.getActivePreset()
    val endpoint = "http://127.0.0.1:${settings.mcpPort}/mcp"

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "LOCAL MCP BRIDGE",
                                color = p.textMuted,
                                fontSize = 11.sp,
                                letterSpacing = 1.4.sp
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (runtime.mcpRunning) "本地服务运行中" else "等待启动服务",
                                color = p.textPrimary,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        GlassPillButton(
                            label = if (runtime.mcpRunning) "停止" else "启动",
                            icon = if (runtime.mcpRunning) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
                            active = !runtime.mcpRunning,
                            onClick = { if (runtime.mcpRunning) onStopMcpService() else onStartMcpService() }
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(p.pillFill)
                            .clickable {
                                copyToClipboard(context, "MCP Endpoint", endpoint)
                            }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = endpoint,
                            color = p.textSecondary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = null,
                            tint = p.textMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "当前人设：${activePreset.name} · ${runtime.statusLog}",
                        color = p.textSecondary,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (settings.neteaseCookie.isNotBlank() && settings.neteaseUserId > 0L) {
                            "网易云一起听：${settings.neteaseNickname.ifBlank { "已登录" }} · ${runtime.neteaseRoomStatus}"
                        } else {
                            "网易云一起听：未登录（可在「设置」内置登录绑定）"
                        },
                        color = p.textMuted,
                        fontSize = 11.sp
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (settings.xhsCookie.isNotBlank()) {
                            "小红书后台引擎：${settings.xhsNickname.ifBlank { "已登录" }} · ${runtime.xhsStatus}"
                        } else {
                            "小红书后台引擎：未登录（可在「设置」内置登录绑定）"
                        },
                        color = p.textMuted,
                        fontSize = 11.sp
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (settings.emailAddress.isNotBlank() && settings.emailAuthCode.isNotBlank()) {
                            "163 邮箱：${settings.emailAddress} · 已配置"
                        } else {
                            "163 邮箱：未配置（可在「设置」中填写地址与授权码）"
                        },
                        color = p.textMuted,
                        fontSize = 11.sp
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "分欣三代：${runtime.fenhinStatus}${if (settings.fenhinBridgeUrl.isNotBlank()) " · 已填桥接地址" else " · 本地状态模式"}",
                        color = p.textMuted,
                        fontSize = 11.sp
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PermissionTile(
                    modifier = Modifier.weight(1f),
                    title = "录屏通道",
                    ready = runtime.hasProjectionPermission,
                    icon = Icons.Outlined.Visibility,
                    onClick = onRequestProjectionPermission
                )
                PermissionTile(
                    modifier = Modifier.weight(1f),
                    title = "悬浮弹幕",
                    ready = runtime.hasOverlayPermission,
                    icon = Icons.Outlined.AutoAwesome,
                    onClick = onRequestOverlayPermission
                )
                PermissionTile(
                    modifier = Modifier.weight(1f),
                    title = "横幅通知",
                    ready = runtime.hasNotificationPermission,
                    icon = Icons.Outlined.NotificationsNone,
                    onClick = onRequestNotificationPermission
                )
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = "双模式并存状态",
                        color = p.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    ModeStatusRow(
                        tag = "模式一 · 横幅引导",
                        value = runtime.activeTask?.let { "${it.title} · 已存 ${it.captures.size} 张截图" } ?: "待机，可在聊天框直接下发"
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ModeStatusRow(
                        tag = "模式二 · 悬浮弹幕",
                        value = runtime.activeWatch?.let {
                            if (it.status == "running") "陪看中 · ${it.timeline.size} 条互动" else "已结束 · ${it.timeline.size} 条回放待拉取"
                        } ?: "待机，单场上限 30 分钟"
                    )
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "缓存管理",
                            color = p.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        GlassPillButton(
                            label = "清空截图",
                            icon = Icons.Outlined.DeleteOutline,
                            active = false,
                            onClick = {
                                AppStore.clearAllCaptures(context)
                                Toast.makeText(context, "已清空本地截图缓存", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "所有截图仅保存在本机私有缓存，MCP 仅监听 127.0.0.1 回环地址。",
                        color = p.textMuted,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionTile(
    modifier: Modifier,
    title: String,
    ready: Boolean,
    icon: ImageVector,
    onClick: () -> Unit
) {
    val p = LocalGlassPalette.current
    GlassCard(
        modifier = modifier.clickable(onClick = onClick),
        cornerRadius = 22.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 15.dp, horizontal = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = p.textPrimary, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = title, color = p.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (ready) "已就绪" else "点击开启",
                color = if (ready) p.statusOk else p.statusWarn,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun ModeStatusRow(tag: String, value: String) {
    val p = LocalGlassPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(p.pillFill)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text(text = tag, color = p.textMuted, fontSize = 11.sp)
        Spacer(modifier = Modifier.height(2.dp))
        Text(text = value, color = p.textPrimary, fontSize = 13.sp)
    }
}

@Composable
private fun CompanionTab(
    settings: AppSettings,
    runtime: RuntimeSnapshot,
    onStartLocalWatch: (Int, String) -> Unit,
    onStopLocalWatch: () -> Unit,
    onSaveSettings: (AppSettings) -> Unit
) {
    val p = LocalGlassPalette.current
    val context = LocalContext.current
    val activePreset = AppStore.getActivePreset()
    var durationSlider by remember { mutableFloatStateOf(30f) }
    var contextBrief by remember(settings.defaultContextBrief) { mutableStateOf(settings.defaultContextBrief) }
    var editName by remember(activePreset.id, activePreset.name) { mutableStateOf(activePreset.name) }
    var editPrompt by remember(activePreset.id, activePreset.personaPrompt) { mutableStateOf(activePreset.personaPrompt) }
    val watchRunning = runtime.activeWatch?.status == "running"

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(text = "悬浮球弹幕陪看", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "单场时长 ${durationSlider.toInt()} 分钟（上限 30 分钟）",
                                color = p.textSecondary,
                                fontSize = 12.sp
                            )
                        }
                        GlassPillButton(
                            label = if (watchRunning) "结束陪看" else "开启悬浮球",
                            icon = if (watchRunning) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
                            active = !watchRunning,
                            onClick = {
                                if (watchRunning) onStopLocalWatch()
                                else onStartLocalWatch(durationSlider.toInt(), contextBrief)
                            }
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Slider(
                        value = durationSlider,
                        onValueChange = { durationSlider = it },
                        valueRange = 5f..30f,
                        steps = 4,
                        colors = SliderDefaults.colors(
                            thumbColor = p.pillActiveFill,
                            activeTrackColor = p.pillActiveFill,
                            inactiveTrackColor = p.pillFill
                        )
                    )
                    GlassTextField(
                        value = contextBrief,
                        onValueChange = { contextBrief = it },
                        placeholder = "可选：补充刚才聊了什么或前情梗（支持 AI 通过 MCP 自动填写）",
                        minLines = 2
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassPillButton(
                            label = "保存前情",
                            active = false,
                            onClick = {
                                onSaveSettings(settings.copy(defaultContextBrief = contextBrief.trim()))
                                Toast.makeText(context, "前情摘要已保存", Toast.LENGTH_SHORT).show()
                            }
                        )
                        if (contextBrief.isNotBlank()) {
                            GlassPillButton(
                                label = "清空",
                                active = false,
                                onClick = {
                                    contextBrief = ""
                                    onSaveSettings(settings.copy(defaultContextBrief = ""))
                                }
                            )
                        }
                    }
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = "固定人设槽位", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        GlassPillButton(
                            label = "+ 新建槽位",
                            active = false,
                            onClick = {
                                val newPreset = PersonaPreset(
                                    id = "slot_${UUID.randomUUID().toString().take(6)}",
                                    name = "新搭子 ${settings.presets.size + 1}",
                                    personaPrompt = ""
                                )
                                onSaveSettings(
                                    settings.copy(
                                        activePresetId = newPreset.id,
                                        presets = settings.presets + newPreset
                                    )
                                )
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(settings.presets, key = { it.id }) { preset ->
                            val selected = preset.id == settings.activePresetId
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(if (selected) p.pillActiveFill else p.pillFill)
                                    .border(1.dp, p.cardBorder, RoundedCornerShape(18.dp))
                                    .clickable {
                                        onSaveSettings(settings.copy(activePresetId = preset.id))
                                    }
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = preset.name,
                                    color = if (selected) p.pillActiveText else p.textPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    GlassTextField(
                        value = editName,
                        onValueChange = { editName = it },
                        placeholder = "人设名称（如：毒舌搭子 / 温柔陪玩）"
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    GlassTextField(
                        value = editPrompt,
                        onValueChange = { editPrompt = it },
                        placeholder = "手动填写固定人设提示词、语气口癖与相处规则...",
                        minLines = 5
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassPillButton(
                            label = "保存人设",
                            active = true,
                            onClick = {
                                val updatedList = settings.presets.map {
                                    if (it.id == activePreset.id) it.copy(name = editName.ifBlank { "未命名" }, personaPrompt = editPrompt)
                                    else it
                                }
                                onSaveSettings(settings.copy(presets = updatedList))
                                Toast.makeText(context, "人设已保存", Toast.LENGTH_SHORT).show()
                            }
                        )
                        if (settings.presets.size > 1) {
                            GlassPillButton(
                                label = "删除槽位",
                                active = false,
                                onClick = {
                                    val remaining = settings.presets.filterNot { it.id == activePreset.id }
                                    onSaveSettings(
                                        settings.copy(
                                            activePresetId = remaining.first().id,
                                            presets = remaining
                                        )
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }

        if (runtime.latestDanmaku.isNotEmpty()) {
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Text(text = "最近弹幕记录", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(10.dp))
                        runtime.latestDanmaku.forEach { entry ->
                            Text(
                                text = if (entry.role == "user") "我：${entry.text}" else "✦ ${entry.text}",
                                color = if (entry.role == "user") p.textPrimary else p.textSecondary,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(vertical = 3.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsTab(
    settings: AppSettings,
    onSaveSettings: (AppSettings) -> Unit,
    onPickWallpaper: () -> Unit,
    onResetWallpaper: () -> Unit,
    onPickCustomIcon: () -> Unit,
    onResetCustomIcon: () -> Unit
) {
    val p = LocalGlassPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var baseUrl by remember(settings.apiConfig.baseUrl) { mutableStateOf(settings.apiConfig.baseUrl) }
    var apiKey by remember(settings.apiConfig.apiKey) { mutableStateOf(settings.apiConfig.apiKey) }
    var model by remember(settings.apiConfig.model) { mutableStateOf(settings.apiConfig.model) }
    var fetchedModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var fetchingModels by remember { mutableStateOf(false) }
    var fetchStatus by remember { mutableStateOf<String?>(null) }
    var mcpPort by remember(settings.mcpPort) { mutableStateOf(settings.mcpPort.toString()) }
    var mcpToken by remember(settings.mcpToken) { mutableStateOf(settings.mcpToken) }
    val iconPreview = remember(settings.customIconPath) {
        settings.customIconPath?.let { path ->
            val f = File(path)
            if (f.exists()) runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull() else null
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(text = "视觉主题与背景", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassPillButton(
                            label = "浅色毛玻璃",
                            active = !settings.darkTheme,
                            onClick = { onSaveSettings(settings.copy(darkTheme = false)) }
                        )
                        GlassPillButton(
                            label = "黑夜透玻璃",
                            active = settings.darkTheme,
                            onClick = { onSaveSettings(settings.copy(darkTheme = true)) }
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassPillButton(
                            label = "更换自定义背景",
                            icon = Icons.Outlined.Image,
                            active = false,
                            onClick = onPickWallpaper
                        )
                        GlassPillButton(
                            label = "恢复默认落樱",
                            icon = Icons.Outlined.Refresh,
                            active = false,
                            onClick = onResetWallpaper
                        )
                    }
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .border(1.dp, p.cardBorder, RoundedCornerShape(16.dp))
                        ) {
                            if (iconPreview != null) {
                                Image(
                                    bitmap = iconPreview,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_petal_default),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "自定义横幅头像", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = "上传图片后，将直接显示在悬浮横幅的左侧头像位置。",
                                color = p.textMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassPillButton(
                            label = "上传图标",
                            icon = Icons.Outlined.Image,
                            active = true,
                            onClick = onPickCustomIcon
                        )
                        GlassPillButton(
                            label = "恢复默认",
                            icon = Icons.Outlined.Refresh,
                            active = false,
                            onClick = onResetCustomIcon
                        )
                    }
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(text = "模式二视觉模型 API（仅存本机）", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(text = "填入支持看图的多模态模型（OpenAI 兼容接口），用于悬浮球后台看屏生成弹幕。", color = p.textMuted, fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(12.dp))
                    GlassTextField(value = baseUrl, onValueChange = { baseUrl = it }, placeholder = "Base URL (如 https://api.openai.com/v1)")
                    Spacer(modifier = Modifier.height(8.dp))
                    GlassTextField(value = apiKey, onValueChange = { apiKey = it }, placeholder = "API Key", isSecret = true)
                    Spacer(modifier = Modifier.height(8.dp))
                    GlassTextField(value = model, onValueChange = { model = it }, placeholder = "支持视觉的模型名 (如 gpt-4o-mini / gemini-2.5-flash)")
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        GlassPillButton(
                            label = if (fetchingModels) "获取中..." else "获取模型列表",
                            icon = Icons.Outlined.Refresh,
                            active = false,
                            onClick = {
                                if (fetchingModels) return@GlassPillButton
                                fetchingModels = true
                                fetchStatus = null
                                scope.launch {
                                    val res = VisionClient.fetchModels(baseUrl, apiKey)
                                    fetchingModels = false
                                    res.onSuccess { list ->
                                        fetchedModels = list
                                        fetchStatus = if (list.isEmpty()) "接口未返回模型列表" else "已获取 ${list.size} 个模型，点击下方标签选用"
                                    }.onFailure { err ->
                                        fetchStatus = "获取失败：${err.message ?: "请检查地址和密钥"}"
                                    }
                                }
                            }
                        )
                    }
                    if (!fetchStatus.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(text = fetchStatus!!, color = p.textMuted, fontSize = 11.sp)
                    }
                    if (fetchedModels.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(fetchedModels, key = { it }) { m ->
                                val selected = m == model.trim()
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(if (selected) p.pillActiveFill else p.pillFill)
                                        .border(1.dp, p.cardBorder, RoundedCornerShape(16.dp))
                                        .clickable { model = m }
                                        .padding(horizontal = 12.dp, vertical = 7.dp)
                                ) {
                                    Text(
                                        text = m,
                                        color = if (selected) p.pillActiveText else p.textPrimary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            NeteaseMusicCard(
                settings = settings,
                onSaveSettings = onSaveSettings
            )
        }

        item {
            XhsAccountCard(
                settings = settings,
                onSaveSettings = onSaveSettings
            )
        }

        item {
            Email163Card(
                settings = settings,
                onSaveSettings = onSaveSettings
            )
        }

        item {
            FenhinBridgeCard(
                settings = settings,
                onSaveSettings = onSaveSettings
            )
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(text = "本地 MCP 连接参数", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.height(12.dp))
                    GlassTextField(value = mcpPort, onValueChange = { mcpPort = it.filter(Char::isDigit) }, placeholder = "本地端口（默认 28765）")
                    Spacer(modifier = Modifier.height(8.dp))
                    GlassTextField(value = mcpToken, onValueChange = { mcpToken = it }, placeholder = "可选访问令牌（留空则仅本机免密直连）", isSecret = true)
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassPillButton(
                            label = "保存全部设置",
                            active = true,
                            onClick = {
                                val portNum = mcpPort.toIntOrNull()?.coerceIn(1024, 65535) ?: 28765
                                onSaveSettings(
                                    settings.copy(
                                        mcpPort = portNum,
                                        mcpToken = mcpToken.trim(),
                                        apiConfig = settings.apiConfig.copy(
                                            baseUrl = baseUrl.trim(),
                                            apiKey = apiKey.trim(),
                                            model = model.trim()
                                        )
                                    )
                                )
                                Toast.makeText(context, "配置已保存", Toast.LENGTH_SHORT).show()
                            }
                        )
                        GlassPillButton(
                            label = "复制 Kelivo 地址",
                            icon = Icons.Outlined.ContentCopy,
                            active = false,
                            onClick = {
                                val portNum = mcpPort.toIntOrNull() ?: 28765
                                copyToClipboard(context, "ScreenMate MCP", "http://127.0.0.1:$portNum/mcp")
                            }
                        )
                    }
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(text = "使用说明", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "1. 在「状态」页依次开启录屏通道、悬浮弹幕与横幅通知权限，再点「启动」运行本地 MCP 服务。\n" +
                            "2. 复制本地地址（默认 http://127.0.0.1:28765/mcp），在 Kelivo 等客户端的 MCP 设置中新增 HTTP 服务即可直连。\n" +
                            "3. 模式一（横幅引导）：在聊天框让助手下发步骤横幅，切到别的 App 按步骤操作并点横幅里的「截屏」，回聊天框后让助手拉取截图复盘。\n" +
                            "4. 模式二（30分钟悬浮弹幕）：在「设置」页填好视觉模型 API、在「陪玩」页保存固定人设槽位；启动后飘出弹幕，点悬浮球可随时回复弹幕，结束后回主聊天拉取本场流水。\n" +
                            "5. 网易云一起听：在「设置」页通过内置网页登录副号（或粘贴 Cookie），即可通过 MCP 创建/加入一起听房间、后台自动保活心跳、读取当前精确歌词并远程点歌切歌。\n" +
                            "6. 小红书静默引擎：在「设置」页通过内置网页登录小红书账号（并可切到创作页同步发帖态），即可通过 MCP 在后台静默刷推荐、搜笔记、看评论、点赞回复或发布图文笔记。\n" +
                            "7. 后续新版本均使用同一固定签名，下载新版 APK 直接覆盖安装即可，无需卸载，人设与配置全部保留。",
                        color = p.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 19.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "当前版本：v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE}) · 支持覆盖更新",
                        color = p.textMuted,
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun NeteaseMusicCard(
    settings: AppSettings,
    onSaveSettings: (AppSettings) -> Unit
) {
    val p = LocalGlassPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showWebLogin by remember { mutableStateOf(false) }
    var statusHint by remember { mutableStateOf<String?>(null) }
    var showCookieInput by remember { mutableStateOf(false) }
    var manualCookie by remember(settings.neteaseCookie) { mutableStateOf(settings.neteaseCookie) }

    if (showWebLogin) {
        NeteaseWebLoginDialog(
            onDismiss = { showWebLogin = false },
            onLoginSuccess = { acc ->
                onSaveSettings(
                    settings.copy(
                        neteaseCookie = acc.cookie,
                        neteaseUserId = acc.userId,
                        neteaseNickname = acc.nickname
                    )
                )
                AppStore.updateRuntime {
                    it.copy(
                        neteaseLoggedIn = true,
                        neteaseNickname = acc.nickname,
                        neteaseRoomStatus = "已登录，待进房"
                    )
                }
                showWebLogin = false
                statusHint = "登录成功：${acc.nickname} (ID: ${acc.userId})"
                Toast.makeText(context, "网易云账号绑定成功", Toast.LENGTH_SHORT).show()
            }
        )
    }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.MusicNote,
                    contentDescription = null,
                    tint = p.textPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "网易云一起听账号（仅存本机）",
                    color = p.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            val isLoggedIn = settings.neteaseCookie.isNotBlank() && settings.neteaseUserId > 0L
            Text(
                text = if (isLoggedIn) {
                    "已绑定：${settings.neteaseNickname.ifBlank { "网易云用户" }} (ID: ${settings.neteaseUserId}) · 后台自动保活心跳"
                } else {
                    "在内置网页中登录副号后，AI 可直接进你的「一起听」房间、实时看歌词并帮你切歌点歌。"
                },
                color = p.textMuted,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassPillButton(
                    label = if (isLoggedIn) "重新内置登录" else "打开内置登录",
                    active = !isLoggedIn,
                    onClick = { showWebLogin = true }
                )
                GlassPillButton(
                    label = if (showCookieInput) "收起 Cookie" else "手动 Cookie",
                    active = false,
                    onClick = { showCookieInput = !showCookieInput }
                )
                if (isLoggedIn) {
                    GlassPillButton(
                        label = "退出",
                        active = false,
                        onClick = {
                            onSaveSettings(settings.copy(neteaseCookie = "", neteaseUserId = 0L, neteaseNickname = ""))
                            AppStore.updateRuntime {
                                it.copy(neteaseLoggedIn = false, neteaseNickname = "", neteaseRoomId = "", neteaseRoomStatus = "未登录")
                            }
                            statusHint = "已清除网易云登录态"
                        }
                    )
                }
            }
            if (!statusHint.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(text = statusHint!!, color = p.textSecondary, fontSize = 12.sp)
            }
            if (showCookieInput) {
                Spacer(modifier = Modifier.height(10.dp))
                GlassTextField(
                    value = manualCookie,
                    onValueChange = { manualCookie = it },
                    placeholder = "粘贴含 MUSIC_U=... 的 Cookie",
                    minLines = 2,
                    isSecret = true
                )
                Spacer(modifier = Modifier.height(8.dp))
                GlassPillButton(
                    label = "验证并保存 Cookie",
                    active = true,
                    onClick = {
                        scope.launch {
                            statusHint = "正在校验 Cookie..."
                            val acc = withContext(Dispatchers.IO) {
                                NeteaseMusicClient.fetchAccount(manualCookie.trim())
                            }.getOrNull()
                            if (acc != null && acc.loggedIn) {
                                onSaveSettings(
                                    settings.copy(
                                        neteaseCookie = acc.cookie,
                                        neteaseUserId = acc.userId,
                                        neteaseNickname = acc.nickname
                                    )
                                )
                                AppStore.updateRuntime {
                                    it.copy(
                                        neteaseLoggedIn = true,
                                        neteaseNickname = acc.nickname,
                                        neteaseRoomStatus = "已登录，待进房"
                                    )
                                }
                                statusHint = "校验通过：${acc.nickname} (ID: ${acc.userId})"
                                showCookieInput = false
                            } else {
                                statusHint = "Cookie 无效或已过期，请检查 MUSIC_U 字段"
                            }
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun Email163Card(
    settings: AppSettings,
    onSaveSettings: (AppSettings) -> Unit
) {
    val p = LocalGlassPalette.current
    val context = LocalContext.current
    var address by remember(settings.emailAddress) { mutableStateOf(settings.emailAddress) }
    var authCode by remember(settings.emailAuthCode) { mutableStateOf(settings.emailAuthCode) }
    var smtpHost by remember(settings.emailSmtpHost) { mutableStateOf(settings.emailSmtpHost) }
    var imapHost by remember(settings.emailImapHost) { mutableStateOf(settings.emailImapHost) }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                text = "163 邮箱（SMTP / IMAP 仅存本机）",
                color = p.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(6.dp))
            val configured = settings.emailAddress.isNotBlank() && settings.emailAuthCode.isNotBlank()
            Text(
                text = if (configured) {
                    "已配置：${settings.emailAddress} · AI 可通过 MCP 查信、搜信、回信、发悄悄话"
                } else {
                    "填写 163 邮箱地址与客户端授权码后，本地 MCP 会自动开放 send_email / read_emails / search_emails / reply_email / delete_email。"
                },
                color = p.textMuted,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )
            Spacer(modifier = Modifier.height(10.dp))
            GlassTextField(value = address, onValueChange = { address = it }, placeholder = "邮箱地址（如 xxx@163.com）")
            Spacer(modifier = Modifier.height(8.dp))
            GlassTextField(value = authCode, onValueChange = { authCode = it }, placeholder = "IMAP/SMTP 授权码", isSecret = true)
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(modifier = Modifier.weight(1f)) {
                    GlassTextField(value = smtpHost, onValueChange = { smtpHost = it }, placeholder = "smtp.163.com")
                }
                Box(modifier = Modifier.weight(1f)) {
                    GlassTextField(value = imapHost, onValueChange = { imapHost = it }, placeholder = "imap.163.com")
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassPillButton(
                    label = "保存邮箱配置",
                    active = true,
                    onClick = {
                        onSaveSettings(
                            settings.copy(
                                emailAddress = address.trim(),
                                emailAuthCode = authCode.trim(),
                                emailSmtpHost = smtpHost.trim().ifBlank { "smtp.163.com" },
                                emailImapHost = imapHost.trim().ifBlank { "imap.163.com" }
                            )
                        )
                        Toast.makeText(context, "邮箱配置已保存", Toast.LENGTH_SHORT).show()
                    }
                )
                if (configured) {
                    GlassPillButton(
                        label = "清除",
                        active = false,
                        onClick = {
                            address = ""
                            authCode = ""
                            onSaveSettings(settings.copy(emailAddress = "", emailAuthCode = ""))
                            Toast.makeText(context, "已清除邮箱配置", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun FenhinBridgeCard(
    settings: AppSettings,
    onSaveSettings: (AppSettings) -> Unit
) {
    val p = LocalGlassPalette.current
    val context = LocalContext.current
    var bridgeUrl by remember(settings.fenhinBridgeUrl) { mutableStateOf(settings.fenhinBridgeUrl) }
    var roomCode by remember(settings.fenhinRoomCode) { mutableStateOf(settings.fenhinRoomCode) }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                text = "分欣三代远程控制（桥接 / 状态）",
                color = p.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (settings.fenhinBridgeUrl.isNotBlank()) {
                    "已配置桥接地址 · MCP 已开放 fenhin_status / fenhin_control / fenhin_stop"
                } else {
                    "留空也可先用本地状态模式；填写本地或局域网桥接服务 URL 后，控档位会直接转发到对应接口。"
                },
                color = p.textMuted,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )
            Spacer(modifier = Modifier.height(10.dp))
            GlassTextField(value = bridgeUrl, onValueChange = { bridgeUrl = it }, placeholder = "可选：桥接服务 URL（如 http://127.0.0.1:8765/control）")
            Spacer(modifier = Modifier.height(8.dp))
            GlassTextField(value = roomCode, onValueChange = { roomCode = it }, placeholder = "默认房间码（可选）")
            Spacer(modifier = Modifier.height(12.dp))
            GlassPillButton(
                label = "保存分欣配置",
                active = true,
                onClick = {
                    onSaveSettings(
                        settings.copy(
                            fenhinBridgeUrl = bridgeUrl.trim(),
                            fenhinRoomCode = roomCode.trim()
                        )
                    )
                    Toast.makeText(context, "分欣配置已保存", Toast.LENGTH_SHORT).show()
                }
            )
        }
    }
}

@Composable
private fun XhsAccountCard(
    settings: AppSettings,
    onSaveSettings: (AppSettings) -> Unit
) {
    val p = LocalGlassPalette.current
    val context = LocalContext.current
    var showWebLogin by remember { mutableStateOf(false) }
    var statusHint by remember { mutableStateOf<String?>(null) }
    var showCookieInput by remember { mutableStateOf(false) }
    var manualCookie by remember(settings.xhsCookie) { mutableStateOf(settings.xhsCookie) }

    if (showWebLogin) {
        XhsWebLoginDialog(
            onDismiss = { showWebLogin = false },
            onLoginSuccess = { acc ->
                onSaveSettings(
                    settings.copy(
                        xhsCookie = acc.cookie,
                        xhsUserId = acc.userId,
                        xhsNickname = acc.nickname,
                        xhsRedId = acc.redId
                    )
                )
                AppStore.updateRuntime {
                    it.copy(
                        xhsLoggedIn = true,
                        xhsNickname = acc.nickname,
                        xhsStatus = "已登录"
                    )
                }
                showWebLogin = false
                statusHint = "登录成功：${acc.nickname}${if (acc.redId.isNotBlank()) " (${acc.redId})" else ""}"
                Toast.makeText(context, "小红书账号绑定成功", Toast.LENGTH_SHORT).show()
            }
        )
    }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = p.textPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "小红书静默账号（仅存本机）",
                    color = p.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            val isLoggedIn = settings.xhsCookie.isNotBlank()
            Text(
                text = if (isLoggedIn) {
                    val idLabel = settings.xhsRedId.ifBlank { settings.xhsUserId }
                    "已绑定：${settings.xhsNickname.ifBlank { "小红书已登录" }}${if (idLabel.isNotBlank()) " ($idLabel)" else ""} · 后台无头浏览器静默执行"
                } else {
                    "在内置网页中登录小红书后，AI 可通过 MCP 在后台静默刷推荐、搜笔记、看评论、点赞回复及发布图文笔记。"
                },
                color = p.textMuted,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassPillButton(
                    label = if (isLoggedIn) "重新内置登录" else "打开内置登录",
                    active = !isLoggedIn,
                    onClick = { showWebLogin = true }
                )
                GlassPillButton(
                    label = if (showCookieInput) "收起 Cookie" else "手动 Cookie",
                    active = false,
                    onClick = { showCookieInput = !showCookieInput }
                )
                if (isLoggedIn) {
                    GlassPillButton(
                        label = "退出",
                        active = false,
                        onClick = {
                            onSaveSettings(
                                settings.copy(
                                    xhsCookie = "",
                                    xhsUserId = "",
                                    xhsNickname = "",
                                    xhsRedId = ""
                                )
                            )
                            AppStore.updateRuntime {
                                it.copy(xhsLoggedIn = false, xhsNickname = "", xhsStatus = "未登录")
                            }
                            statusHint = "已清除小红书登录态"
                        }
                    )
                }
            }
            if (!statusHint.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(text = statusHint!!, color = p.textSecondary, fontSize = 12.sp)
            }
            if (showCookieInput) {
                Spacer(modifier = Modifier.height(10.dp))
                GlassTextField(
                    value = manualCookie,
                    onValueChange = { manualCookie = it },
                    placeholder = "粘贴含 web_session=... 的 Cookie",
                    minLines = 2,
                    isSecret = true
                )
                Spacer(modifier = Modifier.height(8.dp))
                GlassPillButton(
                    label = "保存 Cookie",
                    active = true,
                    onClick = {
                        val clean = manualCookie.trim()
                        if (!clean.contains("web_session=")) {
                            statusHint = "Cookie 中缺少 web_session 字段"
                        } else {
                            onSaveSettings(settings.copy(xhsCookie = clean))
                            AppStore.updateRuntime {
                                it.copy(xhsLoggedIn = true, xhsStatus = "已保存 Cookie")
                            }
                            statusHint = "已保存小红书 Cookie，调用 xhs_status 可刷新账号信息"
                            showCookieInput = false
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun GlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    minLines: Int = 1,
    isSecret: Boolean = false
) {
    val p = LocalGlassPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(p.inputFill)
            .border(1.dp, p.cardBorder.copy(alpha = 0.6f), RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        if (value.isEmpty()) {
            Text(text = placeholder, color = p.textMuted, fontSize = 13.sp)
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = TextStyle(color = p.textPrimary, fontSize = 13.sp, lineHeight = 19.sp),
            cursorBrush = SolidColor(p.textPrimary),
            minLines = minLines,
            visualTransformation = if (isSecret) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun GlassPillButton(
    label: String,
    icon: ImageVector? = null,
    active: Boolean,
    onClick: () -> Unit
) {
    val p = LocalGlassPalette.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(22.dp))
            .background(if (active) p.pillActiveFill else p.pillFill)
            .border(1.dp, p.cardBorder, RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (active) p.pillActiveText else p.textPrimary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Text(
            text = label,
            color = if (active) p.pillActiveText else p.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun BottomGlassDock(activeTab: Int, onSelect: (Int) -> Unit) {
    val p = LocalGlassPalette.current
    val items = listOf(
        Triple(0, "状态", Icons.Outlined.Tune),
        Triple(1, "陪玩", Icons.Outlined.AutoAwesome),
        Triple(2, "设置", Icons.Outlined.Settings)
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        GlassCard(cornerRadius = 32.dp, strong = true) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items.forEach { (idx, label, icon) ->
                    val selected = idx == activeTab
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(24.dp))
                            .background(if (selected) p.pillActiveFill else Color.Transparent)
                            .clickable { onSelect(idx) }
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = label,
                            tint = if (selected) p.pillActiveText else p.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = label,
                            color = if (selected) p.pillActiveText else p.textSecondary,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
                        )
                    }
                }
            }
        }
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "已复制：$text", Toast.LENGTH_SHORT).show()
}
