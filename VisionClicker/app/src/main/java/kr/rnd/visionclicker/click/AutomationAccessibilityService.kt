package kr.rnd.visionclicker.click

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import kr.rnd.visionclicker.engine.AutomationHub
import kr.rnd.visionclicker.engine.ClickGateway
import kr.rnd.visionclicker.overlay.OverlayController
import kotlin.coroutines.resume

/**
 * 자동 클릭 엔진. 접근성 서비스의 제스처 전달로 지정 좌표를 탭한다.
 * 화면 내용은 "현재 앱 패키지"와 "비밀번호 입력란 존재 여부" 확인에만 쓰며 저장·전송하지 않는다.
 */
class AutomationAccessibilityService : AccessibilityService() {

    @Volatile
    private var lastPackage: String? = null
    var overlay: OverlayController? = null
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        overlay = OverlayController(this)
        AutomationHub.accessibilityConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            event.packageName?.toString()?.let { lastPackage = it }
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        overlay?.hide()
        overlay = null
        instance = null
        AutomationHub.accessibilityConnected.value = false
        super.onDestroy()
    }

    fun foregroundPackage(): String? =
        runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull() ?: lastPackage

    /** 현재 창에 비밀번호 입력란이 있는지(로그인 화면 판별용). */
    fun passwordFieldVisible(): Boolean {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val node = queue.removeFirst()
            visited++
            if (node.isPassword) return true
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return false
    }

    suspend fun tap(x: Int, y: Int): Boolean = suspendCancellableCoroutine { c ->
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, TAP_DURATION_MS))
            .build()
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) {
                if (c.isActive) c.resume(true)
            }

            override fun onCancelled(g: GestureDescription?) {
                if (c.isActive) c.resume(false)
            }
        }, null)
        if (!accepted && c.isActive) c.resume(false)
    }

    companion object {
        private const val TAP_DURATION_MS = 60L
        private const val MAX_NODES = 600

        @Volatile
        var instance: AutomationAccessibilityService? = null
            private set
    }
}

/** 엔진이 쓰는 클릭 창구. 접근성 서비스가 꺼지면 [ready] 가 false 가 된다. */
object AccessibilityClickGateway : ClickGateway {
    private val service get() = AutomationAccessibilityService.instance
    override val ready: Boolean get() = service != null
    override fun foregroundPackage(): String? = service?.foregroundPackage()
    override fun passwordFieldVisible(): Boolean = service?.passwordFieldVisible() ?: false
    override suspend fun tap(x: Int, y: Int): Boolean = service?.tap(x, y) ?: false
}
