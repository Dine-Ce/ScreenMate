package com.screenmate.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.screenmate.app.capture.TaskNotificationHelper
import com.screenmate.app.data.AppStore
import com.screenmate.app.mcp.ScreenMateService
import com.screenmate.app.ui.ScreenMateApp
import java.io.File
import java.io.FileOutputStream

class MainActivity : ComponentActivity() {

    private val notifLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        AppStore.updateRuntime { it.copy(hasNotificationPermission = granted) }
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val svc = Intent(this, ScreenMateService::class.java).apply {
                action = ScreenMateService.ACTION_SET_PROJECTION
                putExtra(ScreenMateService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenMateService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(this, svc)
        } else {
            Toast.makeText(this, "未授予录屏权限", Toast.LENGTH_SHORT).show()
        }
    }

    private val wallpaperLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            val dest = File(filesDir, "custom_wallpaper.jpg")
            runCatching {
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { output -> input.copyTo(output) }
                }
                val updated = AppStore.settings.value.copy(customWallpaperPath = dest.absolutePath)
                AppStore.saveSettings(this, updated)
                Toast.makeText(this, "背景已更新", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(this, "读取图片失败", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val iconLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            val dest = File(filesDir, "custom_icon_${System.currentTimeMillis()}.jpg")
            runCatching {
                filesDir.listFiles { f -> f.name.startsWith("custom_icon_") }?.forEach { it.delete() }
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { output -> input.copyTo(output) }
                }
                val updated = AppStore.settings.value.copy(customIconPath = dest.absolutePath)
                AppStore.saveSettings(this, updated)
                Toast.makeText(this, "通知与快捷图标已更新", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(this, "读取图标失败", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AppStore.init(this)
        refreshPermissionStates()

        setContent {
            ScreenMateApp(
                onRequestNotificationPermission = { requestNotifPermission() },
                onRequestOverlayPermission = { requestOverlayPermission() },
                onRequestProjectionPermission = { requestProjectionPermission() },
                onStartMcpService = {
                    val svc = Intent(this, ScreenMateService::class.java).apply {
                        action = ScreenMateService.ACTION_START_SERVER
                    }
                    ContextCompat.startForegroundService(this, svc)
                },
                onStopMcpService = {
                    val svc = Intent(this, ScreenMateService::class.java).apply {
                        action = ScreenMateService.ACTION_STOP_SERVER
                    }
                    startService(svc)
                },
                onStartLocalWatch = { minutes, brief ->
                    val svc = Intent(this, ScreenMateService::class.java).apply {
                        action = ScreenMateService.ACTION_START_WATCH_LOCAL
                        putExtra(ScreenMateService.EXTRA_DURATION_MIN, minutes)
                        putExtra(ScreenMateService.EXTRA_CONTEXT_BRIEF, brief)
                    }
                    ContextCompat.startForegroundService(this, svc)
                },
                onStopLocalWatch = {
                    val svc = Intent(this, ScreenMateService::class.java).apply {
                        action = ScreenMateService.ACTION_STOP_WATCH_LOCAL
                    }
                    startService(svc)
                },
                onPickWallpaper = { wallpaperLauncher.launch("image/*") },
                onResetWallpaper = {
                    val updated = AppStore.settings.value.copy(customWallpaperPath = null)
                    AppStore.saveSettings(this, updated)
                    Toast.makeText(this, "已恢复默认落樱背景", Toast.LENGTH_SHORT).show()
                },
                onPickCustomIcon = { iconLauncher.launch("image/*") },
                onResetCustomIcon = {
                    val updated = AppStore.settings.value.copy(customIconPath = null)
                    AppStore.saveSettings(this, updated)
                    Toast.makeText(this, "已恢复默认水波花瓣图标", Toast.LENGTH_SHORT).show()
                },
                onPinCustomShortcut = { pinCustomDesktopShortcut() },
                onSaveSettings = { updated ->
                    AppStore.saveSettings(this, updated)
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionStates()
    }

    private fun pinCustomDesktopShortcut() {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(this)) {
            Toast.makeText(this, "当前桌面不支持添加自定义快捷图标", Toast.LENGTH_SHORT).show()
            return
        }
        val bmp = TaskNotificationHelper.loadDisplayIconBitmap(this, 256)
        if (bmp == null) {
            Toast.makeText(this, "图标加载失败", Toast.LENGTH_SHORT).show()
            return
        }
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
        }
        val shortcut = ShortcutInfoCompat.Builder(this, "screenmate_custom_${System.currentTimeMillis()}")
            .setShortLabel("ScreenMate")
            .setIcon(IconCompat.createWithAdaptiveBitmap(bmp))
            .setIntent(launchIntent)
            .build()
        val ok = ShortcutManagerCompat.requestPinShortcut(this, shortcut, null)
        if (ok) {
            Toast.makeText(this, "已请求添加自定义桌面图标，请在系统弹窗确认", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "系统拒绝了桌面快捷方式请求，请在应用权限中开启「创建桌面快捷方式」", Toast.LENGTH_LONG).show()
        }
    }

    private fun refreshPermissionStates() {
        val hasOverlay = Settings.canDrawOverlays(this)
        val hasNotif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        AppStore.updateRuntime {
            it.copy(hasOverlayPermission = hasOverlay, hasNotificationPermission = hasNotif)
        }
    }

    private fun requestNotifPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            refreshPermissionStates()
        }
    }

    private fun requestOverlayPermission() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } else {
            refreshPermissionStates()
        }
    }

    private fun requestProjectionPermission() {
        val pm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(pm.createScreenCaptureIntent())
    }
}
