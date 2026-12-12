package kr.rnd.visionclicker.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.view.Display
import kr.rnd.visionclicker.engine.Box
import kr.rnd.visionclicker.engine.Frame
import kr.rnd.visionclicker.engine.FrameSource
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * MediaProjection 기반 화면 캡처 엔진.
 * - 짧은 변을 [TARGET_SHORT_SIDE] 로 줄여 캡처해 인식 비용을 낮춘다(해상도·DPI 자동 대응).
 * - 화면이 바뀌지 않으면 시스템이 새 이미지를 만들지 않으므로 직전 프레임을 재사용한다.
 * - 회전·해상도 변경 시 가상 디스플레이 크기를 다시 맞춘다.
 * - 사용자가 캡처 권한을 회수하면 [expired] 가 true 가 된다.
 */
class ScreenCaptureManager(
    context: Context,
    private val projection: MediaProjection,
    private val overlayMask: () -> Box?,
) : FrameSource {

    private val displayManager = context.getSystemService(DisplayManager::class.java)
    private val thread = HandlerThread("vc-capture").apply { start() }
    private val handler = Handler(thread.looper)

    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var real = Point()
    private var capW = 0
    private var capH = 0
    private var scale = 1f
    private var last: Frame? = null

    @Volatile
    override var expired = false
        private set

    private val callback = object : MediaProjection.Callback() {
        override fun onStop() {
            expired = true
        }
    }

    @Synchronized
    fun start() {
        // Android 14+ 는 가상 디스플레이 생성 전에 콜백 등록을 요구한다.
        projection.registerCallback(callback, handler)
        configure()
    }

    private fun realMetrics(): DisplayMetrics {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        displayManager.getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(dm)
        return dm
    }

    private fun configure() {
        val dm = realMetrics()
        real = Point(dm.widthPixels, dm.heightPixels)
        scale = min(1f, TARGET_SHORT_SIDE.toFloat() / min(real.x, real.y))
        capW = (real.x * scale).roundToInt().coerceAtLeast(2)
        capH = (real.y * scale).roundToInt().coerceAtLeast(2)
        val dpi = (dm.densityDpi * scale).roundToInt().coerceAtLeast(72)
        val newReader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2)
        val vd = display
        if (vd == null) {
            display = projection.createVirtualDisplay(
                "vision-clicker", capW, capH, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                newReader.surface, null, handler,
            )
        } else {
            vd.resize(capW, capH, dpi)
            vd.surface = newReader.surface
        }
        reader?.close()
        reader = newReader
        last = null
    }

    @Synchronized
    override fun acquire(): Frame? {
        if (expired) return null
        try {
            val dm = realMetrics()
            if (dm.widthPixels != real.x || dm.heightPixels != real.y) configure()
            val image = reader?.acquireLatestImage() ?: return last
            val bitmap = image.use { img ->
                val plane = img.planes[0]
                val rowPixels = plane.rowStride / plane.pixelStride
                val padded = Bitmap.createBitmap(rowPixels, img.height, Bitmap.Config.ARGB_8888)
                padded.copyPixelsFromBuffer(plane.buffer)
                if (rowPixels == img.width) padded
                else Bitmap.createBitmap(padded, 0, 0, img.width, img.height).also { padded.recycle() }
            }
            val mask = overlayMask()?.scaled(scale)
            val frame = Frame(bitmap, scale, real.x, real.y, FrameSignature.compute(bitmap, mask))
            last = frame
            return frame
        } catch (e: Exception) {
            // 캡처 세션이 끝나는 순간의 경합 등. 호출자는 expired 로 원인을 구분한다.
            return null
        }
    }

    @Synchronized
    fun stop() {
        runCatching { projection.unregisterCallback(callback) }
        runCatching { display?.release() }
        runCatching { reader?.close() }
        display = null
        reader = null
        last = null
        thread.quitSafely()
    }

    companion object {
        const val TARGET_SHORT_SIDE = 720
    }
}
