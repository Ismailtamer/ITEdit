package dev.itedit.core.storage

import android.content.Context
import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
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
    /** Home-screen folder (a label only); "" = Default. Added in schema 2, like the fields below. */
    @ColumnInfo(defaultValue = "") val folder: String = "",
    /** Set while the project sits in the home-screen trash; the bundle is untouched until "Delete forever". */
    val trashedAtMs: Long? = null,
    @ColumnInfo(defaultValue = "0") val isTemplate: Boolean = false,
    /** The document's own times, for grouping and sorting the home list. */
    @ColumnInfo(defaultValue = "0") val modifiedAtMs: Long = 0,
    @ColumnInfo(defaultValue = "0") val createdAtMs: Long = 0,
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

    @Query("SELECT * FROM recent_projects")
    suspend fun all(): List<RecentProject>

    @Query("SELECT * FROM recent_projects WHERE projectId = :projectId")
    suspend fun get(projectId: String): RecentProject?

    @Query("UPDATE recent_projects SET folder = :folder WHERE projectId IN (:ids)")
    suspend fun setFolder(ids: List<String>, folder: String)

    /** [atMs] null restores from the trash. */
    @Query("UPDATE recent_projects SET trashedAtMs = :atMs WHERE projectId IN (:ids)")
    suspend fun setTrashed(ids: List<String>, atMs: Long?)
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

@Database(entities = [RecentProject::class, JournalEntry::class], version = 2, exportSchema = true)
abstract class ProjectDatabase : RoomDatabase() {
    abstract fun recentProjects(): RecentProjectDao
    abstract fun journal(): JournalDao

    companion object {
        @Volatile private var shared: ProjectDatabase? = null

        /**
         * One instance per process: Room only notifies observers (the home list) of writes made through the same
         * instance, and the backup service writes too.
         */
        fun get(context: Context): ProjectDatabase =
            shared ?: synchronized(this) { shared ?: create(context).also { shared = it } }

        fun create(context: Context): ProjectDatabase =
            Room.databaseBuilder<ProjectDatabase>(context.applicationContext, "itedit.db")
                .setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .addMigrations(MIGRATION_1_2)
                .build()

        /** Home-screen library fields; old rows count as edited when they were last opened. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override suspend fun migrate(connection: SQLiteConnection) {
                listOf(
                    "ALTER TABLE recent_projects ADD COLUMN folder TEXT NOT NULL DEFAULT ''",
                    "ALTER TABLE recent_projects ADD COLUMN trashedAtMs INTEGER",
                    "ALTER TABLE recent_projects ADD COLUMN isTemplate INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE recent_projects ADD COLUMN modifiedAtMs INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE recent_projects ADD COLUMN createdAtMs INTEGER NOT NULL DEFAULT 0",
                    "UPDATE recent_projects SET modifiedAtMs = lastOpenedAtMs, createdAtMs = lastOpenedAtMs",
                ).forEach(connection::execSQL)
            }
        }
    }
}
