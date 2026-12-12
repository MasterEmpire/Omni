package com.omni.plugin.host.server

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.view.WindowManager
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class ScreenMirrorEngine(
    private val context: Context,
    private val onStopped: () -> Unit,
    private val onStats: (actualFps: Int, width: Int, height: Int) -> Unit,
    private val onLog: (String) -> Unit
) {
    private val running = AtomicBoolean(false)
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    @Volatile var targetFps: Int = 15
    @Volatile var jpegQuality: Int = 65
    @Volatile var maxWidth: Int = 720

    @Volatile var realScreenWidth: Int = 1080
        private set
    @Volatile var realScreenHeight: Int = 2400
        private set
    @Volatile private var streamWidth: Int = 720
    @Volatile private var streamHeight: Int = 1600
    @Volatile private var screenDpi: Int = 320

    private val frameLock = Object()
    @Volatile private var latestJpeg: ByteArray? = null
    @Volatile private var latestFrameSeq: Long = 0L
    private val activeViewers = AtomicInteger(0)

    private var lastEncodeMs: Long = 0L
    private var fpsWindowStartMs: Long = 0L
    private var fpsFrameCount: Int = 0
    private var lastRotateCheckMs: Long = 0L
    private var scratchBitmap: Bitmap? = null
    private var croppedBitmap: Bitmap? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            onLog("System stopped MediaProjection")
            stop()
            onStopped()
        }
    }

    fun isRunning(): Boolean = running.get()

    fun addViewer(): Int = activeViewers.incrementAndGet()

    fun removeViewer(): Int = activeViewers.decrementAndGet().coerceAtLeast(0)

    fun getViewerCount(): Int = activeViewers.get()

    fun getLatestFrame(): Pair<Long, ByteArray?> {
        synchronized(frameLock) {
            return latestFrameSeq to latestJpeg
        }
    }

    fun waitForNextFrame(lastSeenSeq: Long, timeoutMs: Long = 1000L): Pair<Long, ByteArray?> {
        synchronized(frameLock) {
            if (running.get() && latestFrameSeq == lastSeenSeq) {
                try {
                    frameLock.wait(timeoutMs)
                } catch (_: InterruptedException) {}
            }
            return latestFrameSeq to latestJpeg
        }
    }

    fun start(mediaProjection: MediaProjection, fps: Int, quality: Int, maxW: Int) {
        stop()
        targetFps = fps.coerceIn(1, 30)
        jpegQuality = quality.coerceIn(25, 95)
        maxWidth = maxW.coerceIn(360, 1080)

        projection = mediaProjection
        val ht = HandlerThread("host-screen-capture").apply { start() }
        handlerThread = ht
        val handler = Handler(ht.looper)
        captureHandler = handler

        running.set(true)
        lastEncodeMs = 0L
        fpsWindowStartMs = System.currentTimeMillis()
        fpsFrameCount = 0

        try {
            mediaProjection.registerCallback(projectionCallback, handler)
        } catch (e: Exception) {
            onLog("Failed registering projection callback: ${e.message}")
        }

        setupDisplayAndReader(handler)
        onLog("Screen mirror started (${streamWidth}x${streamHeight} @ ${targetFps}fps, q=$jpegQuality)")
    }

    fun updateConfig(fps: Int, quality: Int, maxW: Int) {
        val prevMaxW = maxWidth
        targetFps = fps.coerceIn(1, 30)
        jpegQuality = quality.coerceIn(25, 95)
        maxWidth = maxW.coerceIn(360, 1080)

        if (running.get() && prevMaxW != maxWidth) {
            captureHandler?.post {
                if (running.get()) {
                    recreateSurfaceSize()
                }
            }
        }
    }

    fun stop() {
        if (!running.getAndSet(false) && projection == null) return
        try { virtualDisplay?.release() } catch (_: Exception) {}
        virtualDisplay = null
        try { imageReader?.setOnImageAvailableListener(null, null) } catch (_: Exception) {}
        try { imageReader?.close() } catch (_: Exception) {}
        imageReader = null
        try { projection?.unregisterCallback(projectionCallback) } catch (_: Exception) {}
        try { projection?.stop() } catch (_: Exception) {}
        projection = null
        try { handlerThread?.quitSafely() } catch (_: Exception) {}
        handlerThread = null
        captureHandler = null
        scratchBitmap?.recycle()
        scratchBitmap = null
        croppedBitmap?.recycle()
        croppedBitmap = null
        synchronized(frameLock) {
            latestJpeg = null
            frameLock.notifyAll()
        }
        onStats(0, streamWidth, streamHeight)
    }

    private fun refreshRealMetrics() {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        screenDpi = dm.densityDpi.coerceAtLeast(160)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds: Rect = wm.maximumWindowMetrics.bounds
            realScreenWidth = bounds.width().coerceAtLeast(1)
            realScreenHeight = bounds.height().coerceAtLeast(1)
        } else {
            realScreenWidth = dm.widthPixels.coerceAtLeast(1)
            realScreenHeight = dm.heightPixels.coerceAtLeast(1)
        }

        val scale = if (realScreenWidth > maxWidth) {
            maxWidth.toFloat() / realScreenWidth.toFloat()
        } else {
            1f
        }
        streamWidth = ((realScreenWidth * scale).toInt() and 0xFFFE).coerceAtLeast(240)
        streamHeight = ((realScreenHeight * scale).toInt() and 0xFFFE).coerceAtLeast(240)
    }

    private fun setupDisplayAndReader(handler: Handler) {
        refreshRealMetrics()
        val reader = ImageReader.newInstance(streamWidth, streamHeight, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        attachReaderListener(reader, handler)

        val scaledDpi = ((screenDpi.toFloat() * streamWidth.toFloat()) / realScreenWidth.toFloat())
            .toInt()
            .coerceIn(72, 640)

        virtualDisplay = projection?.createVirtualDisplay(
            "OmniHostMirror",
            streamWidth,
            streamHeight,
            scaledDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )
        onStats(0, streamWidth, streamHeight)
    }

    private fun recreateSurfaceSize() {
        val handler = captureHandler ?: return
        val vd = virtualDisplay ?: return
        val oldW = streamWidth
        val oldH = streamHeight
        refreshRealMetrics()
        if (oldW == streamWidth && oldH == streamHeight) return

        val oldReader = imageReader
        val newReader = ImageReader.newInstance(streamWidth, streamHeight, PixelFormat.RGBA_8888, 2)
        attachReaderListener(newReader, handler)
        imageReader = newReader
        scratchBitmap?.recycle()
        scratchBitmap = null
        croppedBitmap?.recycle()
        croppedBitmap = null

        val scaledDpi = ((screenDpi.toFloat() * streamWidth.toFloat()) / realScreenWidth.toFloat())
            .toInt()
            .coerceIn(72, 640)
        try {
            vd.resize(streamWidth, streamHeight, scaledDpi)
            vd.surface = newReader.surface
        } catch (e: Exception) {
            onLog("Resize virtual display failed: ${e.message}")
        }
        try { oldReader?.setOnImageAvailableListener(null, null) } catch (_: Exception) {}
        try { oldReader?.close() } catch (_: Exception) {}
        onStats(0, streamWidth, streamHeight)
    }

    private fun attachReaderListener(reader: ImageReader, handler: Handler) {
        reader.setOnImageAvailableListener({ r ->
            if (!running.get()) return@setOnImageAvailableListener
            var img: Image? = null
            try {
                img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                val now = System.currentTimeMillis()

                if (now - lastRotateCheckMs >= 1500L) {
                    lastRotateCheckMs = now
                    val prevRW = realScreenWidth
                    val prevRH = realScreenHeight
                    refreshRealMetrics()
                    if (prevRW != realScreenWidth || prevRH != realScreenHeight) {
                        recreateSurfaceSize()
                        return@setOnImageAvailableListener
                    }
                }

                // Skip encoding when no browser viewer is connected (keep 1 initial frame warm)
                if (activeViewers.get() <= 0 && latestJpeg != null) {
                    return@setOnImageAvailableListener
                }

                val minInterval = (1000L / targetFps.coerceIn(1, 30))
                if (now - lastEncodeMs < minInterval) {
                    return@setOnImageAvailableListener
                }
                lastEncodeMs = now

                val jpeg = encodeImageToJpeg(img)
                if (jpeg != null) {
                    synchronized(frameLock) {
                        latestJpeg = jpeg
                        latestFrameSeq++
                        frameLock.notifyAll()
                    }
                    fpsFrameCount++
                    if (now - fpsWindowStartMs >= 1000L) {
                        val actual = ((fpsFrameCount * 1000L) / (now - fpsWindowStartMs).coerceAtLeast(1L)).toInt()
                        fpsFrameCount = 0
                        fpsWindowStartMs = now
                        onStats(actual, streamWidth, streamHeight)
                    }
                }
            } catch (_: Exception) {
            } finally {
                try { img?.close() } catch (_: Exception) {}
            }
        }, handler)
    }

    private fun encodeImageToJpeg(img: Image): ByteArray? {
        val plane = img.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        if (pixelStride <= 0) return null

        val w = img.width
        val h = img.height
        val rowPadding = rowStride - pixelStride * w
        val bufWidth = w + rowPadding / pixelStride

        var scratch = scratchBitmap
        if (scratch == null || scratch.width != bufWidth || scratch.height != h) {
            scratch?.recycle()
            scratch = Bitmap.createBitmap(bufWidth, h, Bitmap.Config.ARGB_8888)
            scratchBitmap = scratch
        }
        buffer.rewind()
        scratch.copyPixelsFromBuffer(buffer)

        val outBitmap: Bitmap
        if (bufWidth != w) {
            var cropped = croppedBitmap
            if (cropped == null || cropped.width != w || cropped.height != h) {
                cropped?.recycle()
                cropped = Bitmap.createBitmap(scratch, 0, 0, w, h)
                croppedBitmap = cropped
            } else {
                val canvas = android.graphics.Canvas(cropped)
                canvas.drawBitmap(scratch, android.graphics.Rect(0, 0, w, h), android.graphics.Rect(0, 0, w, h), null)
            }
            outBitmap = cropped
        } else {
            outBitmap = scratch
        }

        val baos = ByteArrayOutputStream(32768)
        outBitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(25, 95), baos)
        return baos.toByteArray()
    }
}