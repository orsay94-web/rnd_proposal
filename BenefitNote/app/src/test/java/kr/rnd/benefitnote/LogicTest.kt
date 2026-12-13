package kr.rnd.benefitnote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class LogicTest {
    private val seoul = ZoneId.of("Asia/Seoul")
    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int) =
        LocalDateTime.of(y, mo, d, h, mi).atZone(seoul).toInstant().toEpochMilli()

    @Test
    fun `아직 안 지난 시각은 오늘로 예약한다`() {
        val now = LocalDateTime.of(2026, 12, 13, 9, 30)
        assertEquals(ms(2026, 12, 13, 10, 0), ReminderScheduler.nextTrigger(10, 0, now, seoul))
    }

    @Test
    fun `이미 지났거나 같은 시각이면 내일로 예약한다`() {
        assertEquals(ms(2026, 12, 14, 10, 0), ReminderScheduler.nextTrigger(10, 0, LocalDateTime.of(2026, 12, 13, 10, 0, 5), seoul))
        assertEquals(ms(2026, 12, 14, 10, 0), ReminderScheduler.nextTrigger(10, 0, LocalDateTime.of(2026, 12, 13, 10, 0), seoul))
        assertEquals(ms(2027, 1, 1, 0, 5), ReminderScheduler.nextTrigger(0, 5, LocalDateTime.of(2026, 12, 31, 23, 0), seoul))
    }

    @Test
    fun `주소 입력을 다듬는다`() {
        assertEquals("https://m.pay.naver.com", Urls.normalizeInput(" m.pay.naver.com "))
        assertEquals("http://example.com/a?b=1", Urls.normalizeInput("http://example.com/a?b=1"))
        assertNull(Urls.normalizeInput(""))
        assertNull(Urls.normalizeInput("그냥 글자"))
        assertNull(Urls.normalizeInput("javascript://alert.x"))
        assertNull(Urls.normalizeInput("localhost"))
    }

    @Test
    fun `방문 기록 키와 호스트`() {
        assertEquals("https://a.com/p?x=1", Urls.visitKey("https://a.com/p?x=1#top"))
        assertEquals("a.com", Urls.host("https://a.com/p?x=1"))
        assertEquals("a.com", Urls.host("https://a.com?x=1"))
    }
}
