package dev.itedit.core.storage

import android.content.Context
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow

/** One row per project the user has opened, for the home screen. */
@Entity(tableName = "recent_projects")
data class RecentProject(
    @PrimaryKey val projectId: String,
    val name: String,
    /** Persisted SAF tree URI of the `.itedit` folder. */
    val bundleUri: String,
    val lastOpenedAtMs: Long,
    val durationUs: Long,
)

/**
 * Crash-recovery journal: the latest encoded [dev.itedit.core.project.ProjectDocument] snapshots, written after
 * every edit, so a killed process can restore work that was not yet saved to the bundle.
 */
@Entity(tableName = "undo_journal", primaryKeys = ["projectId", "seq"])
data class JournalEntry(
    val projectId: String,
    val seq: Long,
    val documentJson: String,
    val createdAtMs: Long,
)

@Dao
interface RecentProjectDao {
    @Query("SELECT * FROM recent_projects ORDER BY lastOpenedAtMs DESC")
    fun observeAll(): Flow<List<RecentProject>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(project: RecentProject)

    @Query("DELETE FROM recent_projects WHERE projectId = :projectId")
    suspend fun delete(projectId: String)
}

@Dao
interface JournalDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun append(entry: JournalEntry)

    @Query("SELECT * FROM undo_journal WHERE projectId = :projectId ORDER BY createdAtMs DESC, seq DESC LIMIT 1")
    suspend fun latest(projectId: String): JournalEntry?

    /** Keep only the newest [keep] entries for a project. */
    @Query(
        "DELETE FROM undo_journal WHERE projectId = :projectId AND seq NOT IN " +
            "(SELECT seq FROM undo_journal WHERE projectId = :projectId ORDER BY createdAtMs DESC, seq DESC LIMIT :keep)",
    )
    suspend fun trim(projectId: String, keep: Int)

    /** Called after a successful save to the bundle: the journal is no longer needed. */
    @Query("DELETE FROM undo_journal WHERE projectId = :projectId")
    suspend fun clear(projectId: String)
}

@Database(entities = [RecentProject::class, JournalEntry::class], version = 1, exportSchema = true)
abstract class ProjectDatabase : RoomDatabase() {
    abstract fun recentProjects(): RecentProjectDao
    abstract fun journal(): JournalDao

    companion object {
        fun create(context: Context): ProjectDatabase =
            Room.databaseBuilder<ProjectDatabase>(context.applicationContext, "itedit.db")
                .setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
    }
}
