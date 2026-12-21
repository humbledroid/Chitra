package com.humbledroid.chitra.media

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Where the user stopped in each video, for resume and "Continue watching". */
@Entity(tableName = "progress")
data class Progress(
    @PrimaryKey val uri: String,
    val title: String,
    val videoId: Long?,
    val positionSec: Double,
    val durationSec: Double,
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val fraction: Float get() = if (durationSec > 0) (positionSec / durationSec).toFloat().coerceIn(0f, 1f) else 0f
    val isFinished: Boolean get() = durationSec > 0 && durationSec - positionSec < 15
}

@Dao
interface ProgressDao {
    @Upsert suspend fun save(progress: Progress)
    @Query("SELECT * FROM progress WHERE uri = :uri") suspend fun get(uri: String): Progress?
    @Query("SELECT * FROM progress") fun observeAll(): Flow<List<Progress>>
    @Query("DELETE FROM progress WHERE uri = :uri") suspend fun clear(uri: String)
}

@Database(entities = [Progress::class], version = 1, exportSchema = true)
abstract class ChitraDatabase : RoomDatabase() {
    abstract fun progress(): ProgressDao

    companion object {
        @Volatile private var instance: ChitraDatabase? = null
        fun get(context: Context): ChitraDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, ChitraDatabase::class.java, "chitra.db")
                .build().also { instance = it }
        }
    }
}
