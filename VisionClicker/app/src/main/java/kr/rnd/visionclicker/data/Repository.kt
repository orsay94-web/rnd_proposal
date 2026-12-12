package kr.rnd.visionclicker.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kr.rnd.visionclicker.engine.AutoState
import kr.rnd.visionclicker.engine.LoadedTemplate
import kr.rnd.visionclicker.engine.LogLevel
import java.io.File
import java.util.UUID

/** 템플릿 이미지와 실행 로그를 모두 기기 내부 저장소에만 보관한다. */
class Repository(private val ctx: Context, private val db: AppDb, private val scope: CoroutineScope) {
    val templates: Flow<List<TemplateEntity>> = db.templates().observeAll()
    fun logs(limit: Int): Flow<List<LogEntity>> = db.logs().observeRecent(limit)

    private val dir: File get() = File(ctx.filesDir, "templates").apply { mkdirs() }
    private var logCount = 0

    suspend fun addImage(name: String, bitmap: Bitmap, sourceShortSide: Int) = withContext(Dispatchers.IO) {
        val file = File(dir, "${UUID.randomUUID()}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        db.templates().insert(
            TemplateEntity(
                name = name, type = TemplateType.IMAGE, imagePath = file.absolutePath,
                sourceShortSide = sourceShortSide, sortOrder = db.templates().maxOrder() + 1,
            )
        )
    }

    suspend fun addText(name: String, keyword: String) {
        db.templates().insert(
            TemplateEntity(
                name = name, type = TemplateType.TEXT, keyword = keyword,
                sortOrder = db.templates().maxOrder() + 1,
            )
        )
    }

    suspend fun update(t: TemplateEntity) = db.templates().update(t)

    suspend fun delete(t: TemplateEntity) = withContext(Dispatchers.IO) {
        db.templates().delete(t)
        t.imagePath?.let { File(it).delete() }
    }

    /** 목록에서 [t] 를 한 칸 위/아래로 옮긴다. */
    suspend fun move(all: List<TemplateEntity>, t: TemplateEntity, up: Boolean) {
        val i = all.indexOfFirst { it.id == t.id }
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j !in all.indices) return
        val reordered = all.toMutableList().apply { add(j, removeAt(i)) }
        db.templates().updateAll(reordered.mapIndexed { idx, e -> e.copy(sortOrder = idx) })
    }

    suspend fun loadEnabled(): List<LoadedTemplate> = withContext(Dispatchers.IO) {
        db.templates().enabled().mapNotNull { e ->
            if (e.type == TemplateType.IMAGE) {
                val bmp = e.imagePath?.let { BitmapFactory.decodeFile(it) } ?: return@mapNotNull null
                LoadedTemplate(e, bmp)
            } else {
                LoadedTemplate(e, null)
            }
        }
    }

    fun log(level: LogLevel, state: AutoState, message: String) {
        scope.launch(Dispatchers.IO) {
            db.logs().insert(LogEntity(timeMs = System.currentTimeMillis(), level = level.name, state = state.name, message = message))
            if (++logCount % 200 == 0) db.logs().prune(2000)
        }
    }

    fun clearLogs() {
        scope.launch(Dispatchers.IO) { db.logs().clear() }
    }
}
