package io.github.behedwin.navigationbuddy.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * A generated text, cached by (place, prompt version, model, style, tone, language, fact mode,
 * interests) so the same place isn't paid for twice (PLAN 4.3).
 */
@Entity(tableName = "narration", indices = [Index("poiKey")])
data class NarrationEntity(
  @PrimaryKey val cacheKey: String,
  val poiKey: String,
  val text: String,
  val model: String,
  val createdMs: Long,
)

/** A place that has been told, so it isn't repeated within the repeat window. */
@Entity(tableName = "told")
data class ToldEntity(
  @PrimaryKey val poiKey: String,
  val wikidata: String?,
  val kind: String,
  val timeMs: Long,
)

@Dao
interface NarrationDao {
  @Query("SELECT * FROM narration WHERE cacheKey = :key")
  suspend fun get(key: String): NarrationEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun put(n: NarrationEntity)

  @Query("DELETE FROM narration WHERE createdMs < :beforeMs")
  suspend fun deleteOlderThan(beforeMs: Long)

  @Query("DELETE FROM narration")
  suspend fun clear()
}

@Dao
interface ToldDao {
  @Query("SELECT * FROM told WHERE timeMs >= :sinceMs ORDER BY timeMs")
  suspend fun since(sinceMs: Long): List<ToldEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun put(t: ToldEntity)

  @Query("DELETE FROM told")
  suspend fun clear()
}

@Database(entities = [NarrationEntity::class, ToldEntity::class], version = 1, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
  abstract fun narrations(): NarrationDao
  abstract fun told(): ToldDao

  companion object {
    fun create(context: Context): AppDatabase =
      Room.databaseBuilder(context, AppDatabase::class.java, "navigation-buddy.db")
        // Only caches and history: starting over beats a failed migration.
        .fallbackToDestructiveMigration(dropAllTables = true)
        .build()
  }
}
