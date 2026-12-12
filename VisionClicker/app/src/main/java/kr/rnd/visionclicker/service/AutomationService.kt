package kr.rnd.visionclicker.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kr.rnd.visionclicker.App
import kr.rnd.visionclicker.capture.ScreenCaptureManager
import kr.rnd.visionclicker.click.AccessibilityClickGateway
import kr.rnd.visionclicker.click.AutomationAccessibilityService
import kr.rnd.visionclicker.engine.AutoState
import kr.rnd.visionclicker.engine.AutomationEngine
import kr.rnd.visionclicker.engine.AutomationHub
import kr.rnd.visionclicker.engine.EngineStatus
import kr.rnd.visionclicker.engine.LogLevel
import kr.rnd.visionclicker.ocr.OcrEngine
import kr.rnd.visionclicker.ui.MainActivity
import kr.rnd.visionclicker.vision.TemplateMatcher

/**
 * 자동화 실행을 담당하는 포그라운드 서비스(mediaProjection 유형).
 * 실행 중에는 항상 알림이 떠 있고, 알림·오버레이·앱 화면 어디서든 즉시 정지할 수 있다.
 */
class AutomationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val main = Handler(Looper.getMainLooper())
    private var job: Job? = null
    private var engine: AutomationEngine? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                // 긴급 정지: 진행 중인 대기·인식을 즉시 취소한다.
                engine?.requestStop()
                job?.cancel()
                if (job == null) stopSelf()
            }
            ACTION_START -> {
                val data = IntentCompat.getParcelableExtra(intent, EXTRA_DATA, Intent::class.java)
                val code = intent.getIntExtra(EXTRA_CODE, 0)
                if (data == null || job != null) {
                    if (job == null) stopSelf()
                } else {
                    begin(code, data)
                }
            }
            else -> if (job == null) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun begin(resultCode: Int, data: Intent) {
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
        )
        val app = application as App
        val projection: MediaProjection = try {
            getSystemService(MediaProjectionManager::class.java).getMediaProjection(resultCode, data)!!
        } catch (e: Exception) {
            app.repo.log(LogLevel.ERROR, AutoState.ERROR, "화면 캡처를 시작하지 못했습니다: ${e.message}")
            stopSelf()
            return
        }
        AutomationHub.running.value = true
        AutomationHub.status.value = EngineStatus()
        main.post { AutomationAccessibilityService.instance?.overlay?.show() }

        job = scope.launch {
            val capture = ScreenCaptureManager(this@AutomationService, projection) { AutomationHub.overlayBounds }
            val matcher = TemplateMatcher()
            val ocr = OcrEngine()
            try {
                capture.start()
                val eng = AutomationEngine(
                    frames = capture,
                    matcher = matcher,
                    ocr = ocr,
                    clicker = AccessibilityClickGateway,
                    templates = app.repo.loadEnabled(),
                    config = app.settings.load(),
                    overlayMask = { AutomationHub.overlayBounds },
                    log = app.repo::log,
                    publish = { AutomationHub.status.value = it },
                )
                engine = eng
                eng.run()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                app.repo.log(LogLevel.ERROR, AutoState.ERROR, "예기치 않은 오류: ${e.javaClass.simpleName}: ${e.message}")
                AutomationHub.status.value = AutomationHub.status.value.copy(
                    state = AutoState.ERROR, message = "예기치 않은 오류: ${e.message}",
                )
            } finally {
                withContext(NonCancellable) {
                    capture.stop()
                    runCatching { projection.stop() }
                    runCatching { ocr.close() }
                    matcher.release()
                    engine = null
                    job = null
                    AutomationHub.running.value = false
                    withContext(Dispatchers.Main) {
                        ServiceCompat.stopForeground(this@AutomationService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
        }
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "자동화 실행", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, AutomationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("자동화 실행 중")
            .setContentText("화면을 분석하고 있습니다. '정지'를 누르면 즉시 멈춥니다.")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "정지", stop).build())
            .build()
    }

    override fun onDestroy() {
        engine?.requestStop()
        scope.cancel()
        AutomationHub.running.value = false
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "automation"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_START = "kr.rnd.visionclicker.START"
        private const val ACTION_STOP = "kr.rnd.visionclicker.STOP"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"

        fun start(context: Context, resultCode: Int, data: Intent) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, AutomationService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_CODE, resultCode)
                    .putExtra(EXTRA_DATA, data),
            )
        }

        fun stop(context: Context) {
            context.startService(Intent(context, AutomationService::class.java).setAction(ACTION_STOP))
        }
    }
}
