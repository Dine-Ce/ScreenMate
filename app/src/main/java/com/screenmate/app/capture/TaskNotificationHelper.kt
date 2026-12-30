package com.screenmate.app.capture

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.core.app.NotificationCompat
import com.screenmate.app.MainActivity
import com.screenmate.app.R
import com.screenmate.app.data.AppStore
import com.screenmate.app.data.GuidedTask
import java.io.File

object TaskNotificationHelper {
    const val CHANNEL_SERVICE = "screenmate_service"
    const val CHANNEL_BANNER = "screenmate_banner"
    const val NOTIF_SERVICE_ID = 1001
    const val NOTIF_BANNER_ID = 2001

    const val ACTION_CAPTURE = "com.screenmate.app.ACTION_CAPTURE"
    const val ACTION_NEXT_STEP = "com.screenmate.app.ACTION_NEXT_STEP"
    const val ACTION_DONE = "com.screenmate.app.ACTION_DONE"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val serviceChannel = NotificationChannel(
                CHANNEL_SERVICE,
                "ScreenMate 本地服务",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "维持本地 MCP 服务与录屏通道运行"
            }
            val bannerChannel = NotificationChannel(
                CHANNEL_BANNER,
                "ScreenMate 陪玩横幅通知",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "分步引导与途中截屏横幅提示"
                enableVibration(false)
            }
            nm.createNotificationChannel(serviceChannel)
            nm.createNotificationChannel(bannerChannel)
        }
    }

    fun loadDisplayIconBitmap(context: Context, maxPx: Int = 256): Bitmap? {
        val customPath = AppStore.settings.value.customIconPath
        val raw = if (!customPath.isNullOrBlank() && File(customPath).exists()) {
            runCatching { BitmapFactory.decodeFile(customPath) }.getOrNull()
        } else {
            null
        } ?: runCatching {
            BitmapFactory.decodeResource(context.resources, R.drawable.ic_petal_default)
        }.getOrNull() ?: return null

        val size = minOf(raw.width, raw.height)
        val x = (raw.width - size) / 2
        val y = (raw.height - size) / 2
        val square = if (raw.width != raw.height) {
            Bitmap.createBitmap(raw, x, y, size, size).also { raw.recycle() }
        } else {
            raw
        }
        return if (square.width > maxPx) {
            Bitmap.createScaledBitmap(square, maxPx, maxPx, true).also { square.recycle() }
        } else {
            square
        }
    }

    fun buildServiceNotification(context: Context, port: Int, watchActive: Boolean) =
        NotificationCompat.Builder(context, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_notif_petal)
            .setLargeIcon(loadDisplayIconBitmap(context, 192))
            .setContentTitle("ScreenMate 本地 MCP 运行中")
            .setContentText(if (watchActive) "127.0.0.1:$port · 悬浮弹幕陪看中" else "127.0.0.1:$port · 等待连接")
            .setOngoing(true)
            .setContentIntent(openAppIntent(context))
            .build()

    fun showGuidedStepBanner(context: Context, task: GuidedTask) {
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val step = task.steps.getOrNull(task.currentStepIndex)
        val contentText = step?.instruction ?: task.returnHint
        val stepTitle = if (step != null) {
            "${task.title} (${task.currentStepIndex + 1}/${task.steps.size})"
        } else {
            "${task.title} · 已完成"
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_BANNER)
            .setSmallIcon(R.drawable.ic_notif_petal)
            .setLargeIcon(loadDisplayIconBitmap(context, 256))
            .setContentTitle(stepTitle)
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(false)
            .setContentIntent(openAppIntent(context))
            .addAction(0, "截屏", actionIntent(context, ACTION_CAPTURE, 1))

        if (step != null && task.currentStepIndex < task.steps.lastIndex) {
            builder.addAction(0, step.buttonLabel.ifBlank { "下一步" }, actionIntent(context, ACTION_NEXT_STEP, 2))
        }
        builder.addAction(0, "完成", actionIntent(context, ACTION_DONE, 3))

        nm.notify(NOTIF_BANNER_ID, builder.build())
    }

    fun showCustomBanner(
        context: Context,
        title: String,
        message: String,
        captureAction: Boolean,
        doneAction: Boolean
    ) {
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val builder = NotificationCompat.Builder(context, CHANNEL_BANNER)
            .setSmallIcon(R.drawable.ic_notif_petal)
            .setLargeIcon(loadDisplayIconBitmap(context, 256))
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))

        if (captureAction) {
            builder.addAction(0, "截屏", actionIntent(context, ACTION_CAPTURE, 11))
        }
        if (doneAction) {
            builder.addAction(0, "完成", actionIntent(context, ACTION_DONE, 12))
        }
        nm.notify(NOTIF_BANNER_ID, builder.build())
    }

    fun cancelBanner(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIF_BANNER_ID)
    }

    private fun openAppIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun actionIntent(context: Context, action: String, reqCode: Int): PendingIntent {
        val intent = Intent(context, TaskActionReceiver::class.java).apply {
            this.action = action
        }
        return PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
