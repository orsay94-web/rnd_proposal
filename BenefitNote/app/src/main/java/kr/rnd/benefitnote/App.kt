package kr.rnd.benefitnote

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    lateinit var db: AppDb
        private set

    override fun onCreate() {
        super.onCreate()
        db = AppDb.create(this)
        scope.launch {
            // 첫 실행 시 기본 바로가기. 사용자가 자유롭게 고치거나 지울 수 있다.
            if (db.shortcuts().count() == 0) {
                db.shortcuts().insert(Shortcut(name = "네이버페이", url = "https://m.pay.naver.com/", sortOrder = 1))
                db.shortcuts().insert(Shortcut(name = "네이버 쇼핑라이브", url = "https://shoppinglive.naver.com/", sortOrder = 2))
            }
            // 방문 기록은 7일만 보관한다.
            db.visits().deleteBefore(LocalDate.now().minusDays(7).toString())
        }
    }

    /** 사용자가 직접 연 페이지를 오늘 기록에 남긴다. 이미 있으면 횟수만 올린다. 반환값: 오늘 이전 방문 횟수. */
    suspend fun recordVisit(url: String, title: String): Int {
        val day = Urls.today()
        val key = Urls.visitKey(url)
        val now = System.currentTimeMillis()
        val old = db.visits().find(day, key)
        return if (old == null) {
            db.visits().insert(Visit(day = day, url = key, title = title, firstMs = now, lastMs = now))
            0
        } else {
            db.visits().update(old.copy(title = title.ifBlank { old.title }, lastMs = now, count = old.count + 1))
            old.count
        }
    }
}
