package com.autoglm.app.core

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import com.autoglm.app.service.ScreenCaptureService
import com.autoglm.app.util.FileLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Screen capture for Android 10 without root or Shizuku.
 *
 * Android 10 has no AccessibilityService.takeScreenshot(), and shell
 * screencap needs ADB/root. MediaProjection + VirtualDisplay + ImageReader
 * works with a normal user consent dialog instead.
 */
object ScreenCaptureManager {
    private const val TAG = "ScreenCaptureManager"
    private const val VIRTUAL_DISPLAY_NAME = "AutoGLMCapture"
    private const val CAPTURE_TIMEOUT_MS = 2000L

    @Volatile private var projection: MediaProjection? = null
    @Volatile private var appContext: Context? = null

    /** Lý do gần nhất khiến việc chụp bằng MediaProjection thất bại. */
    @Volatile var lastError: String? = null
        private set

    fun clearLastError() {
        lastError = null
    }

    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var captureWidth = 0
    private var captureHeight = 0
    private var captureDensity = 0

    fun isReady(): Boolean = projection != null

    /** Intent for MainActivity.startActivityForResult(). */
    fun createCaptureIntent(context: Context): Intent? = try {
        val manager = context.getSystemService(MediaProjectionManager::class.java)
        manager?.createScreenCaptureIntent()
    } catch (e: Exception) {
        lastError = "createScreenCaptureIntent thất bại: ${e.javaClass.simpleName}: ${e.message}"
        FileLogger.e(TAG, "createScreenCaptureIntent failed: ${e.message}", e)
        null
    }

    /** Call from MainActivity.onActivityResult() after user grants consent. */
    fun onActivityResult(context: Context, resultCode: Int, data: Intent?) {
        if (resultCode != Activity.RESULT_OK || data == null) {
            lastError = "Người dùng từ chối hoặc hủy hộp thoại cấp quyền"
            release()
            return
        }

        try {
            appContext = context.applicationContext
            FileLogger.i(TAG, "Đã nhận kết quả cấp quyền MediaProjection")
            val manager = context.getSystemService(MediaProjectionManager::class.java)
            if (manager == null) {
                lastError = "Không lấy được MediaProjectionManager từ hệ thống"
                FileLogger.e(TAG, "MediaProjectionManager unavailable")
                return
            }

            releaseDisplay()

            // Chỉ Android 14+ (targetSdk 34) bắt buộc FGS mediaProjection chạy
            // TRƯỚC getMediaProjection(). Trên Android 10 việc này có thể gây
            // crash hoặc bị ROM từ chối — nên bỏ qua hoàn toàn ở API cũ.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startCaptureService(context)
            }

            projection = try {
                manager.getMediaProjection(resultCode, data)
            } catch (e: Exception) {
                lastError = "getMediaProjection thất bại: ${e.javaClass.simpleName}: ${e.message}"
                FileLogger.e(
                        TAG,
                        "getMediaProjection failed: ${e.javaClass.simpleName}: ${e.message}",
                        e
                )
                null
            }

            val activeProjection = projection
            if (activeProjection == null) {
                if (lastError == null) {
                    lastError = "Không lấy được MediaProjection từ kết quả cấp quyền"
                }
                FileLogger.e(TAG, "Không lấy được MediaProjection: $lastError")
                release()
                return
            }
            FileLogger.i(TAG, "MediaProjection đã sẵn sàng")

            activeProjection.registerCallback(
                    object : MediaProjection.Callback() {
                        override fun onStop() {
                            // Callback của token cũ có thể chạy trễ sau khi token mới
                            // được cấp; không được làm ảnh hưởng token hiện tại.
                            if (projection !== activeProjection) {
                                FileLogger.w(TAG, "Bỏ qua onStop() của MediaProjection cũ")
                                return
                            }
                            FileLogger.w(TAG, "MediaProjection stopped by system")
                            release()
                        }
                    },
                    null
            )
        } catch (e: Throwable) {
            lastError = "Lỗi khi xử lý quyền ghi màn hình: ${e.javaClass.simpleName}: ${e.message}"
            FileLogger.e(TAG, "onActivityResult crash: ${e.javaClass.simpleName}: ${e.message}", e)
            release()
        }
    }

    /** Grab the latest frame. Must be called after onActivityResult(). */
    suspend fun captureBitmap(context: Context): Bitmap? = withContext(Dispatchers.IO) {
        val activeProjection = projection
        if (activeProjection == null) {
            // Giữ lại lý do cụ thể do onActivityResult() ghi nhận (ví dụ SecurityException)
            // thay vì ghi đè bằng thông báo chung chung.
            if (lastError == null) {
                lastError = "Chưa có MediaProjection (chưa cấp quyền hoặc token đã hết hạn)"
            }
            FileLogger.w(TAG, "Chưa có MediaProjection: $lastError")
            return@withContext null
        }

        try {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager)
                    .defaultDisplay.getRealMetrics(metrics)

            val width = metrics.widthPixels
            val height = metrics.heightPixels
            val density = metrics.densityDpi
            if (width <= 0 || height <= 0) {
                lastError = "Kích thước màn hình không hợp lệ (${width}x${height})"
                return@withContext null
            }

            if (imageReader == null || width != captureWidth || height != captureHeight) {
                releaseDisplay()
                captureWidth = width
                captureHeight = height
                captureDensity = density

                val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
                imageReader = reader
                virtualDisplay =
                        activeProjection.createVirtualDisplay(
                                VIRTUAL_DISPLAY_NAME,
                                width,
                                height,
                                density,
                                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                                reader.surface,
                                null,
                                null
                        )
                // Give the virtual display a moment to produce its first frame.
                delay(100)
            }

            var image: Image? = null
            val deadline = System.currentTimeMillis() + CAPTURE_TIMEOUT_MS
            while (image == null && System.currentTimeMillis() < deadline) {
                image = imageReader?.acquireLatestImage()
                if (image == null) delay(50)
            }

            if (image == null) {
                lastError = "Không nhận được khung hình từ VirtualDisplay (${width}x${height})"
                FileLogger.e(TAG, "Không nhận được khung hình từ VirtualDisplay (${width}x${height})")
                return@withContext null
            }

            try {
                imageToBitmap(image, captureWidth, captureHeight)
            } finally {
                image.close()
            }
        } catch (e: Exception) {
            lastError = "Chụp MediaProjection thất bại: ${e.javaClass.simpleName}: ${e.message}"
            FileLogger.e(TAG, "Chụp MediaProjection thất bại: ${e.javaClass.simpleName}: ${e.message}")
            // Token cũ có thể đã hết hạn; xóa để lần sau xin quyền lại từ đầu.
            release()
            null
        }
    }

    private fun imageToBitmap(image: Image, width: Int, height: Int): Bitmap? {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * width
        if (pixelStride <= 0) return null

        val bufferWidth = width + rowPadding / pixelStride
        val bitmap = Bitmap.createBitmap(bufferWidth, height, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsFromBuffer(buffer)

        return if (bufferWidth == width) {
            bitmap
        } else {
            Bitmap.createBitmap(bitmap, 0, 0, width, height)
        }
    }

    private fun startCaptureService(context: Context) {
        try {
            val intent = Intent(context, ScreenCaptureService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start ScreenCaptureService", e)
        }
    }

    private fun releaseDisplay() {
        try {
            virtualDisplay?.release()
        } catch (e: Exception) {
            Log.w(TAG, "VirtualDisplay release failed", e)
        }
        virtualDisplay = null
        try {
            imageReader?.close()
        } catch (e: Exception) {
            Log.w(TAG, "ImageReader close failed", e)
        }
        imageReader = null
    }

    /** Stop projection and its foreground service. */
    fun release() {
        releaseDisplay()
        val context = appContext
        val activeProjection = projection
        projection = null
        appContext = null
        try {
            activeProjection?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "MediaProjection stop failed", e)
        }
        if (context != null) {
            try {
                context.stopService(Intent(context, ScreenCaptureService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "ScreenCaptureService stop failed", e)
            }
        }
    }
}
