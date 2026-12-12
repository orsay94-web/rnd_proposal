package kr.rnd.visionclicker.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kr.rnd.visionclicker.engine.AutomationHub
import kr.rnd.visionclicker.engine.Box
import kr.rnd.visionclicker.engine.EngineStatus
import kr.rnd.visionclicker.service.AutomationService

/**
 * 화면 상단의 반투명 상태 패널.
 * - 정보 패널 창은 터치를 받지 않아(FLAG_NOT_TOUCHABLE) 아래 화면 조작을 방해하지 않는다.
 * - 작은 손잡이 창만 터치를 받아 이동(드래그)·접기·정지를 처리한다.
 * 접근성 오버레이 창을 쓰므로 "다른 앱 위에 표시" 권한이 따로 필요 없다.
 */
class OverlayController(private val context: Context) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    private var handle: LinearLayout? = null
    private var panel: TextView? = null
    private var toggle: TextView? = null
    private var collapsed = false
    private var posX = dp(8)
    private var posY = dp(40)

    private val handleParams = params(touchable = true)
    private val panelParams = params(touchable = false)

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()

    private fun params(touchable: Boolean) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START }

    private fun bg(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(8).toFloat()
    }

    private fun button(label: String) = TextView(context).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 16f
        gravity = Gravity.CENTER
        minWidth = dp(40)
        minHeight = dp(36)
    }

    fun show() {
        if (handle != null) return
        val grip = button("✥")
        val fold = button("▲")
        val stop = button("■").apply { setTextColor(0xFFFF6B6B.toInt()) }
        val h = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = bg(0xCC202124.toInt())
            addView(grip); addView(fold); addView(stop)
        }
        val p = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = bg(0x99000000.toInt())
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        grip.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = posX; startY = posY
                }
                MotionEvent.ACTION_MOVE -> {
                    posX = (startX + (e.rawX - downX).toInt()).coerceAtLeast(0)
                    posY = (startY + (e.rawY - downY).toInt()).coerceAtLeast(0)
                    layout()
                }
                MotionEvent.ACTION_UP -> v.performClick()
            }
            true
        }
        fold.setOnClickListener {
            collapsed = !collapsed
            fold.text = if (collapsed) "▼" else "▲"
            p.visibility = if (collapsed) View.GONE else View.VISIBLE
            reportBounds()
        }
        stop.setOnClickListener {
            if (AutomationHub.running.value) AutomationService.stop(context) else hide()
        }
        val relayout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> layout() }
        h.addOnLayoutChangeListener(relayout)
        p.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> reportBounds() }

        handle = h
        panel = p
        toggle = fold
        handleParams.x = posX; handleParams.y = posY
        panelParams.x = posX; panelParams.y = posY + dp(40)
        wm.addView(p, panelParams)
        wm.addView(h, handleParams)

        render(AutomationHub.status.value)
        job = scope.launch { AutomationHub.status.collect { render(it) } }
    }

    private fun layout() {
        val h = handle ?: return
        val p = panel ?: return
        handleParams.x = posX; handleParams.y = posY
        panelParams.x = posX; panelParams.y = posY + h.height + dp(4)
        runCatching {
            wm.updateViewLayout(h, handleParams)
            wm.updateViewLayout(p, panelParams)
        }
        reportBounds()
    }

    /** 오버레이가 덮는 영역을 엔진에 알려 인식·변화 감지에서 제외시킨다. */
    private fun reportBounds() {
        val h = handle ?: return
        val p = panel ?: return
        val panelVisible = p.visibility == View.VISIBLE
        val right = posX + maxOf(h.width, if (panelVisible) p.width else 0)
        val bottom = if (panelVisible) panelParams.y + p.height else posY + h.height
        AutomationHub.overlayBounds = Box(posX, posY, right, bottom)
    }

    private fun render(s: EngineStatus) {
        val p = panel ?: return
        val coords = if (s.clickX >= 0) "(${s.clickX}, ${s.clickY})" else "-"
        p.text = buildString {
            append("상태: ${s.state.label}\n")
            append("작업: ${s.taskNo}/${s.taskTotal}\n")
            append("이미지: ${s.templateName}\n")
            append("매칭 점수: ${"%.3f".format(s.score)}\n")
            append("클릭 좌표: $coords\n")
            append("실행 ${s.runCount}회 · 오류 ${s.errorCount}회")
            if (s.message.isNotBlank()) append("\n${s.message}")
        }
    }

    fun hide() {
        job?.cancel()
        job = null
        handle?.let { runCatching { wm.removeView(it) } }
        panel?.let { runCatching { wm.removeView(it) } }
        handle = null
        panel = null
        toggle = null
        AutomationHub.overlayBounds = null
    }
}
