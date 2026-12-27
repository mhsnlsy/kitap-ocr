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
    @Query("SELECT * FROM pages WHERE bookId = :bookId ORDER BY position") fun observeByBook(bookId: Long): Flow<List<PageEntity>>
    @Query("SELECT * FROM pages WHERE bookId = :bookId ORDER BY position") suspend fun listByBook(bookId: Long): List<PageEntity>
    @Query("SELECT * FROM pages WHERE id = :id") suspend fun get(id: Long): PageEntity?
    @Query("SELECT * FROM pages WHERE id = :id") fun observe(id: Long): Flow<PageEntity?>
    @Query("SELECT * FROM pages ORDER BY updatedAt DESC LIMIT :n") fun observeRecent(n: Int): Flow<List<PageEntity>>
    @Query("SELECT bookId, COUNT(*) AS total, SUM(CASE WHEN status = 'DONE' THEN 1 ELSE 0 END) AS done, MAX(updatedAt) AS lastAt FROM pages GROUP BY bookId")
    fun observeStats(): Flow<List<BookStats>>
    @Query("SELECT COALESCE(MAX(position), -1) FROM pages WHERE bookId = :bookId") suspend fun maxPosition(bookId: Long): Int
    @Query("SELECT * FROM pages WHERE bookId = :bookId AND status = 'PENDING' ORDER BY position LIMIT 1")
    suspend fun nextPending(bookId: Long): PageEntity?
    @Query("SELECT COUNT(*) FROM pages WHERE bookId = :bookId AND status IN ('PENDING','RUNNING')") suspend fun pendingCount(bookId: Long): Int
    @Query("SELECT DISTINCT bookId FROM pages WHERE status IN ('PENDING','RUNNING')") suspend fun booksWithPending(): List<Long>
    @Query("UPDATE pages SET status = 'PENDING' WHERE status = 'RUNNING'") suspend fun resetRunning()
    @Insert suspend fun insert(p: PageEntity): Long
    @Update suspend fun update(p: PageEntity)
    @Update suspend fun updateAll(p: List<PageEntity>)
    @Delete suspend fun delete(p: PageEntity)
    @Query("DELETE FROM pages WHERE bookId = :bookId") suspend fun deleteByBook(bookId: Long)
    @Query("UPDATE pages SET status = 'PENDING', error = NULL WHERE bookId = :bookId AND status != 'DONE'") suspend fun requeueNotDone(bookId: Long)
}

@Database(entities = [BookEntity::class, PageEntity::class], version = 3, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    companion object {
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
