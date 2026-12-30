package com.screenmate.app.capture

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import com.screenmate.app.data.AppStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

class ScreenCaptureManager(private val context: Context) {
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var width: Int = 720
    private var height: Int = 1280
    private var densityDpi: Int = 320

    val isReady: Boolean
        get() = projection != null && imageReader != null

    @SuppressLint("WrongConstant")
    fun startProjection(resultCode: Int, data: Intent): Boolean {
        stop()
        return runCatching {
            val pm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mp = pm.getMediaProjection(resultCode, data) ?: return false

            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)

            val scale = minOf(1.0f, 720f / metrics.widthPixels.toFloat())
            width = (metrics.widthPixels * scale).toInt().coerceAtLeast(360)
            height = (metrics.heightPixels * scale).toInt().coerceAtLeast(640)
            densityDpi = metrics.densityDpi

            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            mp.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stop()
                }
            }, Handler(Looper.getMainLooper()))

            val vd = mp.createVirtualDisplay(
                "ScreenMateCapture",
                width,
                height,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                null
            )

            projection = mp
            imageReader = reader
            virtualDisplay = vd
            AppStore.updateRuntime { it.copy(hasProjectionPermission = true, statusLog = "录屏通道已就绪") }
            true
        }.getOrElse { err ->
            AppStore.updateRuntime { it.copy(hasProjectionPermission = false, statusLog = "录屏启动失败: ${err.message}") }
            false
        }
    }

    fun captureJpeg(maxWidth: Int = 720, quality: Int = 75): ByteArray? {
        val reader = imageReader ?: return null
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return null
        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val bitmapWidth = image.width + rowPadding / pixelStride
            val rawBitmap = Bitmap.createBitmap(bitmapWidth, image.height, Bitmap.Config.ARGB_8888)
            rawBitmap.copyPixelsFromBuffer(buffer)

            val cropped = if (rowPadding != 0) {
                Bitmap.createBitmap(rawBitmap, 0, 0, image.width, image.height).also {
                    rawBitmap.recycle()
                }
            } else {
                rawBitmap
            }

            val finalBmp = if (cropped.width > maxWidth) {
                val targetH = (cropped.height * (maxWidth.toFloat() / cropped.width)).toInt()
                Bitmap.createScaledBitmap(cropped, maxWidth, targetH, true).also {
                    cropped.recycle()
                }
            } else {
                cropped
            }

            val out = ByteArrayOutputStream()
            finalBmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
            finalBmp.recycle()
            out.toByteArray()
        } catch (_: Throwable) {
            null
        } finally {
            image.close()
        }
    }

    fun saveJpegToCache(prefix: String, jpeg: ByteArray): File {
        val file = File(AppStore.capturesDir(context), "${prefix}_${System.currentTimeMillis()}.jpg")
        FileOutputStream(file).use { it.write(jpeg) }
        return file
    }

    fun stop() {
        runCatching { virtualDisplay?.release() }
        runCatching { imageReader?.close() }
        runCatching { projection?.stop() }
        virtualDisplay = null
        imageReader = null
        projection = null
        AppStore.updateRuntime { it.copy(hasProjectionPermission = false) }
    }
}
