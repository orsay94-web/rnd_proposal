package kr.rnd.benefitnote

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

/** 사용자가 등록한 바로가기. */
@Entity(tableName = "shortcuts")
data class Shortcut(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val url: String,
    val sortOrder: Int = 0,
)

/** 사용자가 직접 연 페이지의 방문 기록. 하루에 같은 주소는 한 줄로 합친다. */
@Entity(tableName = "visits", indices = [Index(value = ["day", "url"], unique = true)])
data class Visit(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val day: String,
    val url: String,
    val title: String,
    val firstMs: Long,
    val lastMs: Long,
    val count: Int = 1,
)

@Entity(tableName = "reminders")
data class Reminder(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val label: String,
    val hour: Int,
    val minute: Int,
    val enabled: Boolean = true,
)

@Dao
interface ShortcutDao {
    @Query("SELECT * FROM shortcuts ORDER BY sortOrder, id")
    fun observe(): Flow<List<Shortcut>>

    @Query("SELECT COUNT(*) FROM shortcuts")
    suspend fun count(): Int

    @Query("SELECT COALESCE(MAX(sortOrder), 0) FROM shortcuts")
    suspend fun maxOrder(): Int

    @Insert
    suspend fun insert(s: Shortcut)

    @Update
    suspend fun update(s: Shortcut)

    @Delete
    suspend fun delete(s: Shortcut)
}

@Dao
interface VisitDao {
    @Query("SELECT * FROM visits WHERE day = :day ORDER BY lastMs DESC")
    fun observeDay(day: String): Flow<List<Visit>>

    @Query("SELECT * FROM visits WHERE day = :day AND url = :url LIMIT 1")
    suspend fun find(day: String, url: String): Visit?

    @Insert
    suspend fun insert(v: Visit)

    @Update
    suspend fun update(v: Visit)

    @Query("DELETE FROM visits WHERE day < :day")
    suspend fun deleteBefore(day: String)

    @Query("DELETE FROM visits")
    suspend fun clear()
}

@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminders ORDER BY hour, minute, id")
    fun observe(): Flow<List<Reminder>>

    @Query("SELECT * FROM reminders")
    suspend fun all(): List<Reminder>

    @Insert
    suspend fun insert(r: Reminder): Long

    @Update
    suspend fun update(r: Reminder)

    @Delete
    suspend fun delete(r: Reminder)
}

@Database(entities = [Shortcut::class, Visit::class, Reminder::class], version = 1, exportSchema = false)
abstract class AppDb : RoomDatabase() {
    abstract fun shortcuts(): ShortcutDao
    abstract fun visits(): VisitDao
    abstract fun reminders(): ReminderDao

    companion object {
        fun create(ctx: Context): AppDb = Room.databaseBuilder(ctx, AppDb::class.java, "benefitnote.db").build()
    }
}

object Urls {
    /** 주소창 입력을 열 수 있는 https 주소로 다듬는다. 열 수 없는 형식이면 null. */
    fun normalizeInput(input: String): String? {
        val s = input.trim()
        if (s.isEmpty() || s.any { it.isWhitespace() }) return null
        val withScheme = when {
            s.startsWith("https://", true) || s.startsWith("http://", true) -> s
            s.contains("://") -> return null
            else -> "https://$s"
        }
        val host = withScheme.substringAfter("://").substringBefore('/').substringBefore('?')
        return if (host.contains('.') && !host.startsWith('.') && !host.endsWith('.')) withScheme else null
    }

    /** 방문 기록용 키: #조각을 뗀 주소. */
    fun visitKey(url: String): String = url.substringBefore('#')

    fun host(url: String): String = url.substringAfter("://").substringBefore('/').substringBefore('?')

    fun today(): String = LocalDate.now().toString()
}
