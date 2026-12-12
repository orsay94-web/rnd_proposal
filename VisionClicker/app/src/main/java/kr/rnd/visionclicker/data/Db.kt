package kr.rnd.visionclicker.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

object TemplateType {
    const val IMAGE = "IMAGE"
    const val TEXT = "TEXT"
}

@Entity(tableName = "templates")
data class TemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: String = TemplateType.IMAGE,
    /** IMAGE: 앱 내부 저장소의 PNG 경로. */
    val imagePath: String? = null,
    /** TEXT: 화면에서 찾을 키워드. */
    val keyword: String? = null,
    /** IMAGE: 매칭 영역 주변에 함께 있어야 하는 텍스트(선택). */
    val requiredText: String? = null,
    val threshold: Float = 0.85f,
    val preClickDelayMs: Long = 300,
    val sortOrder: Int = 0,
    val enabled: Boolean = true,
    /** 템플릿을 잘라낸 원본 스크린샷의 짧은 변(px). 해상도 차이 보정에 쓴다. */
    val sourceShortSide: Int = 0,
)

@Entity(tableName = "logs")
data class LogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timeMs: Long,
    val level: String,
    val state: String,
    val message: String,
)

@Dao
interface TemplateDao {
    @Query("SELECT * FROM templates ORDER BY sortOrder, id")
    fun observeAll(): Flow<List<TemplateEntity>>

    @Query("SELECT * FROM templates WHERE enabled = 1 ORDER BY sortOrder, id")
    suspend fun enabled(): List<TemplateEntity>

    @Query("SELECT COALESCE(MAX(sortOrder), 0) FROM templates")
    suspend fun maxOrder(): Int

    @Insert
    suspend fun insert(t: TemplateEntity): Long

    @Update
    suspend fun update(t: TemplateEntity)

    @Update
    suspend fun updateAll(list: List<TemplateEntity>)

    @Delete
    suspend fun delete(t: TemplateEntity)
}

@Dao
interface LogDao {
    @Query("SELECT * FROM logs ORDER BY id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<LogEntity>>

    @Insert
    suspend fun insert(l: LogEntity)

    @Query("DELETE FROM logs WHERE id NOT IN (SELECT id FROM logs ORDER BY id DESC LIMIT :keep)")
    suspend fun prune(keep: Int)

    @Query("DELETE FROM logs")
    suspend fun clear()
}

@Database(entities = [TemplateEntity::class, LogEntity::class], version = 1, exportSchema = false)
abstract class AppDb : RoomDatabase() {
    abstract fun templates(): TemplateDao
    abstract fun logs(): LogDao

    companion object {
        fun create(ctx: Context): AppDb =
            Room.databaseBuilder(ctx, AppDb::class.java, "visionclicker.db").build()
    }
}
