package kr.rnd.visionclicker.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StateMachineTest {
    private fun run(vararg events: AutoEvent): AutoState {
        var s = AutoState.IDLE
        for (e in events) s = StateMachine.transition(s, e) ?: error("$s 에서 $e 는 정의되지 않음")
        return s
    }

    @Test
    fun `성공 경로는 다음 작업으로 이어진다`() {
        assertEquals(
            AutoState.NEXT_TASK,
            run(
                AutoEvent.START, AutoEvent.FRAME_CAPTURED, AutoEvent.TARGET_MATCHED,
                AutoEvent.POSITION_CONFIRMED, AutoEvent.CLICK_DISPATCHED,
                AutoEvent.VERIFY_DELAY_ELAPSED, AutoEvent.SCREEN_CHANGED,
            ),
        )
    }

    @Test
    fun `마지막 작업이 끝나면 중단 상태가 된다`() {
        assertEquals(AutoState.STOPPED, StateMachine.transition(AutoState.NEXT_TASK, AutoEvent.ALL_TASKS_DONE))
        assertEquals(AutoState.SCREEN_CAPTURE, StateMachine.transition(AutoState.NEXT_TASK, AutoEvent.MORE_TASKS))
    }

    @Test
    fun `대상을 못 찾으면 다시 캡처하고 시간 초과면 오류`() {
        assertEquals(AutoState.SCREEN_CAPTURE, StateMachine.transition(AutoState.IMAGE_SEARCH, AutoEvent.TARGET_NOT_FOUND))
        assertEquals(AutoState.ERROR, StateMachine.transition(AutoState.IMAGE_SEARCH, AutoEvent.SEARCH_TIMED_OUT))
    }

    @Test
    fun `클릭 전 재검증에 실패하면 클릭하지 않고 다시 탐색`() {
        assertEquals(AutoState.SCREEN_CAPTURE, StateMachine.transition(AutoState.TARGET_FOUND, AutoEvent.POSITION_LOST))
        assertNull(StateMachine.transition(AutoState.TARGET_FOUND, AutoEvent.CLICK_DISPATCHED))
    }

    @Test
    fun `화면 변화가 없으면 재시도하고 한도를 넘으면 오류`() {
        assertEquals(AutoState.SCREEN_CAPTURE, StateMachine.transition(AutoState.VERIFY, AutoEvent.SCREEN_UNCHANGED))
        assertEquals(AutoState.ERROR, StateMachine.transition(AutoState.VERIFY, AutoEvent.RETRIES_EXHAUSTED))
        assertEquals(AutoState.ERROR, StateMachine.transition(AutoState.CLICK_READY, AutoEvent.RETRIES_EXHAUSTED))
    }

    @Test
    fun `정지 요청은 모든 상태에서 즉시 중단시킨다`() {
        for (s in AutoState.entries) {
            assertEquals(AutoState.STOPPED, StateMachine.transition(s, AutoEvent.STOP_REQUESTED))
        }
    }

    @Test
    fun `결함은 진행 중 상태를 오류로 보내고 종료 상태는 건드리지 않는다`() {
        for (s in AutoState.entries) {
            val next = StateMachine.transition(s, AutoEvent.FAULT)
            if (s.isTerminal) assertNull(next) else assertEquals(AutoState.ERROR, next)
        }
    }

    @Test
    fun `종료 상태에서는 초기화만 가능하다`() {
        for (s in listOf(AutoState.ERROR, AutoState.STOPPED)) {
            assertEquals(AutoState.IDLE, StateMachine.transition(s, AutoEvent.RESET))
            assertNull(StateMachine.transition(s, AutoEvent.START))
            assertNull(StateMachine.transition(s, AutoEvent.FRAME_CAPTURED))
        }
        assertNull(StateMachine.transition(AutoState.IMAGE_SEARCH, AutoEvent.RESET))
    }

    @Test
    fun `어떤 상태에서도 재검증 없이 클릭 실행으로 갈 수 없다`() {
        for (s in AutoState.entries) {
            for (e in AutoEvent.entries) {
                if (StateMachine.transition(s, e) == AutoState.CLICK_EXECUTED) {
                    assertEquals(AutoState.CLICK_READY, s)
                    assertEquals(AutoEvent.CLICK_DISPATCHED, e)
                }
                if (StateMachine.transition(s, e) == AutoState.CLICK_READY) {
                    assertEquals(AutoState.TARGET_FOUND, s)
                    assertEquals(AutoEvent.POSITION_CONFIRMED, e)
                }
            }
        }
    }
}

class GeometryTest {
    @Test
    fun `캡처 좌표를 실제 화면 좌표로 환산한다`() {
        // 1080x2400 화면을 720x1600 으로 캡처 (배율 2/3)
        assertEquals(540 to 1200, Geometry.toScreen(360, 800, 720f / 1080f, 1080, 2400))
    }

    @Test
    fun `환산 좌표는 화면 밖으로 나가지 않는다`() {
        assertEquals(1079 to 2399, Geometry.toScreen(720, 1600, 720f / 1080f, 1080, 2400))
        assertEquals(0 to 0, Geometry.toScreen(-5, -5, 0.5f, 1080, 2400))
    }

    @Test
    fun `사각형 교차와 중심 거리`() {
        val a = Box(0, 0, 100, 100)
        assertTrue(a.intersects(Box(99, 99, 120, 120)))
        assertFalse(a.intersects(Box(100, 0, 200, 100)))
        assertEquals(5f, a.centerDistance(Box(3, 4, 103, 104)), 0.001f)
    }

    @Test
    fun `확장 영역은 프레임 경계 안으로 잘린다`() {
        assertEquals(Box(0, 0, 150, 40), Box(10, 10, 110, 30).expanded(1f, 150, 40))
    }
}
