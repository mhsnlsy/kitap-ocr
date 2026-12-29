package tr.kitapocr.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface BookDao {
    @Query("SELECT * FROM books ORDER BY updatedAt DESC") fun observeAll(): Flow<List<BookEntity>>
    @Query("SELECT * FROM books WHERE id = :id") fun observe(id: Long): Flow<BookEntity?>
    @Query("SELECT * FROM books WHERE id = :id") suspend fun get(id: Long): BookEntity?
    @Insert suspend fun insert(b: BookEntity): Long
    @Update suspend fun update(b: BookEntity)
    @Delete suspend fun delete(b: BookEntity)
}

data class BookStats(val bookId: Long, val total: Int, val done: Int, val lastAt: Long)

@Dao
interface PageDao {
    @Query("SELECT id, bookId, position, imagePath, status, engine, dupOf, updatedAt, basePath, spreadMode, cleanOff, note, printed FROM pages WHERE bookId = :bookId ORDER BY position") fun observeByBook(bookId: Long): Flow<List<PageLite>>
    @Query("SELECT id, bookId, position, imagePath, status, engine, dupOf, updatedAt, basePath, spreadMode, cleanOff, note, printed FROM pages WHERE bookId = :bookId ORDER BY position") suspend fun liteByBook(bookId: Long): List<PageLite>
    @Query("SELECT id, position, dupOf, dupKeep, status, COALESCE(correctedText, ocrText, '') AS text FROM pages WHERE bookId = :bookId ORDER BY position") suspend fun textsByBook(bookId: Long): List<PageText>
    @Query("UPDATE pages SET dupOf = :dupOf WHERE id = :id") suspend fun setDupOf(id: Long, dupOf: Long?)
    @Query("UPDATE pages SET position = :position WHERE id = :id") suspend fun setPosition(id: Long, position: Int)
    @Query("UPDATE pages SET status = 'PENDING', error = NULL WHERE bookId = :bookId") suspend fun requeueAll(bookId: Long)
    @Query("SELECT * FROM pages WHERE bookId = :bookId ORDER BY position") suspend fun listByBook(bookId: Long): List<PageEntity>
    @Query("SELECT * FROM pages WHERE id = :id") suspend fun get(id: Long): PageEntity?
    @Query("SELECT * FROM pages WHERE id = :id") fun observe(id: Long): Flow<PageEntity?>
    @Query("SELECT id, bookId, position, imagePath, status, engine, dupOf, updatedAt, basePath, spreadMode, cleanOff, note, printed FROM pages ORDER BY updatedAt DESC LIMIT :n") fun observeRecent(n: Int): Flow<List<PageLite>>
    @Query("SELECT language, SUM(wordCount) AS words FROM pages WHERE bookId = :bookId AND status = 'DONE' GROUP BY language") suspend fun languages(bookId: Long): List<LangWords>
    @Query("SELECT bookId, COUNT(*) AS total, SUM(CASE WHEN status = 'DONE' THEN 1 ELSE 0 END) AS done, MAX(updatedAt) AS lastAt FROM pages GROUP BY bookId")
    fun observeStats(): Flow<List<BookStats>>
    @Query("SELECT COALESCE(MAX(position), -1) FROM pages WHERE bookId = :bookId") suspend fun maxPosition(bookId: Long): Int
    @Query("SELECT * FROM pages WHERE bookId = :bookId AND status = 'PENDING' ORDER BY position LIMIT 1")
    suspend fun nextPending(bookId: Long): PageEntity?
    @Query("SELECT COUNT(*) FROM pages WHERE bookId = :bookId AND status IN ('PENDING','RUNNING')") suspend fun pendingCount(bookId: Long): Int
    @Query("SELECT DISTINCT bookId FROM pages WHERE status IN ('PENDING','RUNNING')") suspend fun booksWithPending(): List<Long>
    @Query("UPDATE pages SET status = 'PENDING' WHERE status = 'RUNNING'") suspend fun resetRunning()
    @Query("SELECT COUNT(*) FROM pages WHERE originalPath = :path") suspend fun countByOriginal(path: String): Int
    @Insert suspend fun insert(p: PageEntity): Long
    @Update suspend fun update(p: PageEntity)
    @Delete suspend fun delete(p: PageEntity)
    @Query("DELETE FROM pages WHERE bookId = :bookId") suspend fun deleteByBook(bookId: Long)
    @Query("UPDATE pages SET status = 'PENDING', error = NULL WHERE bookId = :bookId AND status != 'DONE'") suspend fun requeueNotDone(bookId: Long)
}

@Database(entities = [BookEntity::class, PageEntity::class], version = 8, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    companion object {
        val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { db.execSQL("ALTER TABLE pages ADD COLUMN printed INTEGER") }
        }
        val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { db.execSQL("ALTER TABLE books ADD COLUMN doc INTEGER NOT NULL DEFAULT 0"); db.execSQL("ALTER TABLE pages ADD COLUMN crop TEXT") }
        }
        val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { db.execSQL("ALTER TABLE books ADD COLUMN langAuto INTEGER NOT NULL DEFAULT 1") }
        }
        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pages ADD COLUMN basePath TEXT")
                db.execSQL("ALTER TABLE pages ADD COLUMN pairId INTEGER")
                db.execSQL("ALTER TABLE pages ADD COLUMN splitRotation INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE pages ADD COLUMN spreadMode INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE pages ADD COLUMN cleanOff INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE pages ADD COLUMN note TEXT")
            }
        }
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pages ADD COLUMN dupKeep INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE pages ADD COLUMN orientFixed INTEGER NOT NULL DEFAULT 0")
                // eski sürümde aslı silinmiş tekrarlar dışa aktarılmıyordu
                db.execSQL("UPDATE pages SET dupOf = NULL WHERE dupOf IS NOT NULL AND dupOf NOT IN (SELECT id FROM pages)")
            }
        }
        val MIGRATIONS get() = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pages ADD COLUMN dupOf INTEGER")
            }
        }
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN isbn TEXT NOT NULL DEFAULT ''")
            }
        }
    }
    abstract fun books(): BookDao
    abstract fun pages(): PageDao
}

class LangWords(val language: String, val words: Int)
