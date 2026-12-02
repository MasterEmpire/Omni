package com.omni.plugin.miron.services

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import com.omni.hub.api.HostBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream

class ScreenCaptureEngine(
    private val context: Context,
    private val bridge: HostBridge
) {
    @Volatile private var mediaProjection: MediaProjection? = null
    @Volatile private var virtualDisplay: VirtualDisplay? = null
    @Volatile private var imageReader: ImageReader? = null
    @Volatile private var captureWidth: Int = 720
    @Volatile private var captureHeight: Int = 1520

    fun isProjectionReady(): Boolean = mediaProjection != null && imageReader != null

    suspend fun ensureProjection(): Boolean {
        if (isProjectionReady()) return true

        val permDeferred = CompletableDeferred<Pair<Int, android.content.Intent?>>()
        bridge.requestMediaProjection { resultCode, data ->
            permDeferred.complete(Pair(resultCode, data))
        }

        val (resCode, data) = withTimeoutOrNull(45_000L) { permDeferred.await() }
            ?: return false

        if (resCode != Activity.RESULT_OK || data == null) {
            MironLogBuffer.log(bridge, "VISION", "Screen capture permission denied by user")
            return false
        }

        val projDeferred = CompletableDeferred<MediaProjection?>()
        bridge.startProjectionService(
            resultCode = resCode,
            data = data,
            title = "Miron Vision",
            message = "Screen Vision Ready"
        ) { projection ->
            projDeferred.complete(projection)
        }

        val projection = withTimeoutOrNull(10_000L) { projDeferred.await() } ?: return false
        mediaProjection = projection

        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)

        val targetW = 720
        val scale = targetW.toFloat() / dm.widthPixels.coerceAtLeast(1)
        captureWidth = targetW
        captureHeight = (dm.heightPixels * scale).toInt().coerceAtLeast(320)

        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                releaseInternal(stopService = false)
            }
        }, Handler(Looper.getMainLooper()))

        val reader = ImageReader.newInstance(captureWidth, captureHeight, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        virtualDisplay = projection.createVirtualDisplay(
            "MironScreenVision",
            captureWidth,
            captureHeight,
            dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            Handler(Looper.getMainLooper())
        )

        MironLogBuffer.log(bridge, "VISION", "VirtualDisplay started (${captureWidth}x${captureHeight})")
        delay(220L)
        return true
    }

    suspend fun captureJpegBytes(quality: Int = 68): ByteArray? {
        val reader = imageReader ?: return null
        var img = reader.acquireLatestImage()
        if (img == null) {
            for (attempt in 0 until 6) {
                delay(65L)
                img = reader.acquireLatestImage()
                if (img != null) break
            }
        }
        val frame = img ?: return null

        return try {
            val plane = frame.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * captureWidth
            val paddedWidth = captureWidth + (rowPadding / pixelStride.coerceAtLeast(1))

            val paddedBmp = Bitmap.createBitmap(paddedWidth, captureHeight, Bitmap.Config.ARGB_8888)
            paddedBmp.copyPixelsFromBuffer(buffer)

            val cropped = if (rowPadding > 0) {
                val c = Bitmap.createBitmap(paddedBmp, 0, 0, captureWidth, captureHeight)
                paddedBmp.recycle()
                c
            } else {
                paddedBmp
            }

            val baos = ByteArrayOutputStream()
            cropped.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(30, 95), baos)
            cropped.recycle()
            baos.toByteArray()
        } catch (e: Exception) {
            MironLogBuffer.log(bridge, "VISION_ERR", "Frame capture failed: ${e.message}")
            null
        } finally {
            try { frame.close() } catch (_: Exception) {}
        }
    }

    fun stop() {
        releaseInternal(stopService = true)
    }

    private fun releaseInternal(stopService: Boolean) {
        try { virtualDisplay?.release() } catch (_: Exception) {}
        virtualDisplay = null
        try { imageReader?.close() } catch (_: Exception) {}
        imageReader = null
        try { mediaProjection?.stop() } catch (_: Exception) {}
        mediaProjection = null
        if (stopService) {
            bridge.stopProjectionService()
        }
    }
}