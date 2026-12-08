package ru.gocue.app

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "places")
data class Place(
    val name: String,
    val latitude: Double?,
    val longitude: Double?,
    val radiusMeters: Int,
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val archived: Boolean = false,
)

@Entity(
    tableName = "tasks",
    foreignKeys = [ForeignKey(entity = Place::class, parentColumns = ["id"], childColumns = ["placeId"])],
    indices = [Index("placeId")],
)
data class Task(
    val title: String,
    val placeId: Long,
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val completed: Boolean = false,
)

@Entity(tableName = "visits", indices = [Index("placeId", "simulated", "closed")])
data class Visit(
    val placeId: Long,
    val enteredAt: Long,
    val simulated: Boolean,
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val confirmed: Boolean = false,
    val notified: Boolean = false,
    val exitedAt: Long? = null,
    val closed: Boolean = false,
)

@Entity(
    tableName = "deferrals",
    primaryKeys = ["visitId", "taskId"],
    foreignKeys = [
        ForeignKey(entity = Visit::class, parentColumns = ["id"], childColumns = ["visitId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Task::class, parentColumns = ["id"], childColumns = ["taskId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("taskId")],
)
data class Deferral(val visitId: Long, val taskId: Long)

@Entity(tableName = "visit_events")
data class VisitEvent(
    val placeId: Long,
    val message: String,
    val at: Long,
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
)

private const val ELIGIBLE_TASKS = """
    SELECT tasks.* FROM tasks JOIN visits ON visits.placeId = tasks.placeId
    WHERE visits.id = :visitId AND visits.confirmed = 1 AND visits.closed = 0
      AND visits.exitedAt IS NULL AND tasks.completed = 0
      AND NOT EXISTS (SELECT 1 FROM deferrals
                      WHERE deferrals.visitId = visits.id AND deferrals.taskId = tasks.id)
    ORDER BY tasks.id
"""

@Dao
interface TaskDao {
    @Query("SELECT * FROM places WHERE archived = 0 ORDER BY id")
    fun observePlaces(): Flow<List<Place>>

    @Query("SELECT * FROM places WHERE archived = 0 ORDER BY id")
    suspend fun places(): List<Place>

    @Query("SELECT * FROM places WHERE id = :id AND archived = 0")
    suspend fun place(id: Long): Place?

    @Insert
    suspend fun insert(place: Place): Long

    @Update
    suspend fun update(place: Place)

    @Query("SELECT * FROM tasks ORDER BY completed, id DESC")
    fun observeTasks(): Flow<List<Task>>

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun task(id: Long): Task?

    @Query("SELECT COUNT(*) FROM tasks WHERE placeId = :placeId AND completed = 0")
    suspend fun activeCount(placeId: Long): Int

    @Insert
    suspend fun insert(task: Task): Long

    @Update
    suspend fun update(task: Task)

    @Query("UPDATE tasks SET completed = :completed WHERE id = :id")
    suspend fun setCompleted(id: Long, completed: Boolean)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun deleteTask(id: Long)

    @Query("DELETE FROM deferrals WHERE taskId = :taskId")
    suspend fun resetTaskDeferrals(taskId: Long)

    @Query("SELECT * FROM visits WHERE closed = 0 AND exitedAt IS NULL ORDER BY id DESC")
    fun observeVisits(): Flow<List<Visit>>

    @Query("SELECT * FROM visits WHERE placeId = :placeId AND simulated = :simulated AND closed = 0 ORDER BY id DESC LIMIT 1")
    suspend fun currentVisit(placeId: Long, simulated: Boolean): Visit?

    @Query("SELECT * FROM visits WHERE id = :id")
    suspend fun visit(id: Long): Visit?

    @Insert
    suspend fun insert(visit: Visit): Long

    @Update
    suspend fun update(visit: Visit)

    @Query("UPDATE visits SET closed = 1 WHERE placeId = :placeId AND closed = 0")
    suspend fun closeVisits(placeId: Long)

    @Query("UPDATE visits SET closed = 1 WHERE simulated = 0 AND closed = 0")
    suspend fun resetRealVisits()

    @Query("UPDATE visits SET closed = 1 WHERE simulated = 1 AND closed = 0")
    suspend fun closeSimulations()

    @Query(ELIGIBLE_TASKS)
    fun observeEligible(visitId: Long): Flow<List<Task>>

    @Query(ELIGIBLE_TASKS)
    suspend fun eligible(visitId: Long): List<Task>

    @Insert
    suspend fun defer(rows: List<Deferral>)

    @Insert
    suspend fun insert(event: VisitEvent)

    @Query("SELECT * FROM visit_events ORDER BY id DESC LIMIT 150")
    fun observeEvents(): Flow<List<VisitEvent>>

    @Query("DELETE FROM visit_events WHERE id <= (SELECT MAX(id) - 150 FROM visit_events)")
    suspend fun trimEvents()

    @Query("DELETE FROM visit_events")
    suspend fun clearEvents()

    @Query("DELETE FROM visits WHERE closed = 1 OR simulated = 1 OR (exitedAt IS NOT NULL AND exitedAt <= :cutoff)")
    suspend fun clearPastVisits(cutoff: Long)
}

@Database(
    entities = [Task::class, Place::class, Visit::class, Deferral::class, VisitEvent::class],
    version = 2,
    exportSchema = false,
)
abstract class TaskDatabase : RoomDatabase() {
    abstract fun tasks(): TaskDao

    companion object {
        val FROM_PROTOTYPE = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE places (
                    name TEXT NOT NULL, latitude REAL, longitude REAL, radiusMeters INTEGER NOT NULL,
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, archived INTEGER NOT NULL)""")
                // Version 1 had a single implicit store with no geographic coordinates.
                db.execSQL("""INSERT INTO places (id, name, radiusMeters, archived)
                    SELECT 1, 'Магазин', 150, 0 WHERE EXISTS (SELECT 1 FROM tasks)""")
                db.execSQL("ALTER TABLE tasks RENAME TO prototype_tasks")
                db.execSQL("""CREATE TABLE tasks (
                    title TEXT NOT NULL, placeId INTEGER NOT NULL, id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    completed INTEGER NOT NULL, FOREIGN KEY(placeId) REFERENCES places(id))""")
                db.execSQL("INSERT INTO tasks (title, placeId, id, completed) SELECT title, 1, id, completed FROM prototype_tasks")
                db.execSQL("DROP TABLE prototype_tasks")
                db.execSQL("CREATE INDEX index_tasks_placeId ON tasks(placeId)")
                db.execSQL("""CREATE TABLE visits (
                    placeId INTEGER NOT NULL, enteredAt INTEGER NOT NULL, simulated INTEGER NOT NULL,
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, confirmed INTEGER NOT NULL, notified INTEGER NOT NULL,
                    exitedAt INTEGER, closed INTEGER NOT NULL)""")
                db.execSQL("CREATE INDEX index_visits_placeId_simulated_closed ON visits(placeId, simulated, closed)")
                db.execSQL("""CREATE TABLE deferrals (
                    visitId INTEGER NOT NULL, taskId INTEGER NOT NULL, PRIMARY KEY(visitId, taskId),
                    FOREIGN KEY(visitId) REFERENCES visits(id) ON DELETE CASCADE,
                    FOREIGN KEY(taskId) REFERENCES tasks(id) ON DELETE CASCADE)""")
                db.execSQL("CREATE INDEX index_deferrals_taskId ON deferrals(taskId)")
                db.execSQL("""CREATE TABLE visit_events (
                    placeId INTEGER NOT NULL, message TEXT NOT NULL, at INTEGER NOT NULL,
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL)""")
            }
        }
    }
}
