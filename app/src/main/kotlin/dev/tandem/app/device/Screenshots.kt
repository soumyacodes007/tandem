package dev.tandem.app.device

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.view.Display
import androidx.core.graphics.scale
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/** Screenshots through the accessibility service, scaled down and JPEG-encoded for the model. */
class Screenshots(private val service: AccessibilityService) {

    private val direct = Executor { it.run() }

    /** A JPEG of the screen, or null when Android refuses (secure windows, too frequent). */
    suspend fun capture(maxWidth: Int = MAX_WIDTH, quality: Int = QUALITY): ByteArray? {
        repeat(3) { attempt ->
            when (val shot = takeOnce()) {
                is Shot.Image -> return shot.bitmap.let { encode(it, maxWidth, quality) }
                Shot.TooSoon -> delay(350L * (attempt + 1))
                Shot.Refused -> return null
            }
        }
        return null
    }

    private sealed interface Shot {
        class Image(val bitmap: Bitmap) : Shot
        data object TooSoon : Shot
        data object Refused : Shot
    }

    private suspend fun takeOnce(): Shot = suspendCancellableCoroutine { continuation ->
        service.takeScreenshot(
            Display.DEFAULT_DISPLAY,
            direct,
            object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    val buffer = result.hardwareBuffer
                    val shot = try {
                        val hardware = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                        val software = hardware?.copy(Bitmap.Config.ARGB_8888, false)
                        hardware?.recycle()
                        if (software != null) Shot.Image(software) else Shot.Refused
                    } finally {
                        buffer.close()
                    }
                    if (continuation.isActive) continuation.resume(shot)
                }

                override fun onFailure(errorCode: Int) {
                    val shot = if (errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) Shot.TooSoon else Shot.Refused
                    if (continuation.isActive) continuation.resume(shot)
                }
            },
        )
    }

    private fun encode(bitmap: Bitmap, maxWidth: Int, quality: Int): ByteArray {
        val scaled = if (bitmap.width > maxWidth) {
            val height = (bitmap.height * maxWidth.toFloat() / bitmap.width).roundToInt()
            bitmap.scale(maxWidth, height).also { if (it !== bitmap) bitmap.recycle() }
        } else {
            bitmap
        }
        return ByteArrayOutputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            scaled.recycle()
            out.toByteArray()
        }
    }

    private companion object {
        const val MAX_WIDTH = 640
        const val QUALITY = 60
    }
}
