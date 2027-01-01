package app.goftar.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** One dictation. Text only: audio is never stored. */
@Entity(tableName = "history")
data class HistoryEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val rawText: String,
    val appPackage: String,
    val createdAt: Long,
    val words: Int,
    val speakingMs: Long,
    val usedAi: Boolean = false,
)

/** Personal dictionary: terms to bias recognition toward, with optional Persian-script spellings to restore. */
@Entity(tableName = "dictionary")
data class DictionaryEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val term: String,
    /** Persian-script spellings separated by "،" or ",". */
    val spokenForms: String = "",
    val enabled: Boolean = true,
)

@Entity(tableName = "snippets")
data class SnippetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trigger: String,
    val expansion: String,
)

@Entity(tableName = "app_styles")
data class AppStyleEntity(
    @PrimaryKey val packageName: String,
    val label: String,
    val style: String,
)

/** The user's edits to the bundled lexicon (same English replaces the bundled entry). */
@Entity(tableName = "lexicon_overrides")
data class LexiconOverrideEntity(
    @PrimaryKey val english: String,
    /** Persian-script spellings separated by "،" or ",". */
    val persianForms: String,
    val enabled: Boolean = true,
    val neverConvert: Boolean = false,
)

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history ORDER BY createdAt DESC LIMIT 500")
    fun observe(): Flow<List<HistoryEntry>>
    @Insert suspend fun insert(e: HistoryEntry): Long
    @Delete suspend fun delete(e: HistoryEntry)
    @Query("DELETE FROM history") suspend fun clear()
}

@Dao
interface DictionaryDao {
    @Query("SELECT * FROM dictionary ORDER BY term COLLATE NOCASE") fun observe(): Flow<List<DictionaryEntry>>
    @Query("SELECT * FROM dictionary WHERE enabled = 1") suspend fun enabled(): List<DictionaryEntry>
    @Upsert suspend fun upsert(e: DictionaryEntry)
    @Delete suspend fun delete(e: DictionaryEntry)
}

@Dao
interface SnippetDao {
    @Query("SELECT * FROM snippets ORDER BY `trigger` COLLATE NOCASE") fun observe(): Flow<List<SnippetEntity>>
    @Query("SELECT * FROM snippets") suspend fun all(): List<SnippetEntity>
    @Upsert suspend fun upsert(e: SnippetEntity)
    @Delete suspend fun delete(e: SnippetEntity)
}

@Dao
interface AppStyleDao {
    @Query("SELECT * FROM app_styles ORDER BY label COLLATE NOCASE") fun observe(): Flow<List<AppStyleEntity>>
    @Query("SELECT * FROM app_styles WHERE packageName = :pkg") suspend fun get(pkg: String): AppStyleEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(e: AppStyleEntity)
    @Delete suspend fun delete(e: AppStyleEntity)
}

@Dao
interface LexiconOverrideDao {
    @Query("SELECT * FROM lexicon_overrides ORDER BY english COLLATE NOCASE") fun observe(): Flow<List<LexiconOverrideEntity>>
    @Query("SELECT * FROM lexicon_overrides") suspend fun all(): List<LexiconOverrideEntity>
    @Upsert suspend fun upsert(e: LexiconOverrideEntity)
    @Delete suspend fun delete(e: LexiconOverrideEntity)
}

@Database(
    entities = [HistoryEntry::class, DictionaryEntry::class, SnippetEntity::class, AppStyleEntity::class, LexiconOverrideEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class GoftarDatabase : RoomDatabase() {
    abstract fun history(): HistoryDao
    abstract fun dictionary(): DictionaryDao
    abstract fun snippets(): SnippetDao
    abstract fun styles(): AppStyleDao
    abstract fun lexicon(): LexiconOverrideDao

    companion object {
        @Volatile private var instance: GoftarDatabase? = null
        fun get(context: Context): GoftarDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, GoftarDatabase::class.java, "goftar.db")
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build().also { instance = it }
        }
    }
}

fun splitForms(s: String): List<String> = s.split('،', ',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
