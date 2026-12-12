package kr.rnd.visionclicker.engine

import kotlinx.coroutines.flow.MutableStateFlow

/** 서비스·오버레이·UI 가 공유하는 실행 상태 저장소. */
object AutomationHub {
    val status = MutableStateFlow(EngineStatus())
    val running = MutableStateFlow(false)
    val accessibilityConnected = MutableStateFlow(false)

    /** 오버레이가 차지하는 실제 화면 영역. 인식·변화 감지에서 제외한다. */
    @Volatile
    var overlayBounds: Box? = null
}
