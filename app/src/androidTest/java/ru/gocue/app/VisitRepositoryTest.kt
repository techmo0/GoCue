package ru.gocue.app

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class VisitRepositoryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val databaseName = "visit-test-${UUID.randomUUID()}.db"
    private lateinit var database: TaskDatabase
    private var time = 10_000L

    private fun openRepository(): GoCueRepository {
        database = Room.databaseBuilder(context, TaskDatabase::class.java, databaseName)
            .addMigrations(TaskDatabase.FROM_PROTOTYPE)
            .build()
        return GoCueRepository(database) { time }
    }

    @After
    fun removeTestDatabase() {
        if (::database.isInitialized) database.close()
        context.deleteDatabase(databaseName)
    }

    @Test
    fun prototypeMigrationPreservesTasksAndTheirStatus() = runBlocking {
        context.openOrCreateDatabase(databaseName, 0, null).use { prototype ->
            prototype.execSQL(
                """CREATE TABLE tasks (
                    title TEXT NOT NULL, id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, completed INTEGER NOT NULL
                )"""
            )
            prototype.execSQL("INSERT INTO tasks (title, id, completed) VALUES ('Молоко', 12, 0), ('Хлеб', 13, 1)")
            prototype.version = 1
        }
        val repo = openRepository()
        val store = repo.allPlaces().single()
        assertEquals("Магазин", store.name)
        assertNull(store.latitude)
        val tasks = repo.tasks.first()
        assertEquals(listOf(12L, 13L), tasks.map { it.id })
        assertEquals(listOf("Молоко", "Хлеб"), tasks.map { it.title })
        assertFalse(tasks[0].completed)
        assertTrue(tasks[1].completed)
        assertTrue(tasks.all { it.placeId == store.id })
    }

    @Test
    fun dwellGroupsTheRightTasksOnceEvenAcrossRestarts() = runBlocking {
        var repo = openRepository()
        val store = repo.savePlace(null, "Магазин", 54.0, 73.0, 150)
        val home = repo.savePlace(null, "Дом", 54.1, 73.1, 150)
        val first = repo.saveTask(null, "Молоко", store)
        val second = repo.saveTask(null, "Чай", store)
        repo.saveTask(null, "Полить цветы", home)
        repo.completeTask(repo.saveTask(null, "Хлеб", store))
        repeat(20) {
            repo.enter(store)
            repo.exit(store)
        }
        assertTrue(repo.visits.first().isEmpty())
        repo.enter(store)
        time += 60_000
        val reminders = coroutineScope { (1..20).map { async { repo.dwell(store) } }.awaitAll() }
        val reminder = reminders.filterNotNull().single()
        assertEquals(listOf(first, second), reminder.tasks.map { it.id })
        database.close()
        repo = openRepository()
        assertNull(repo.dwell(store))
        repo.clearHistory()
        assertTrue(repo.events.first().isEmpty())
        assertNull(repo.dwell(store))
        assertEquals(reminder.visitId, repo.visits.first().single().id)
    }

    @Test
    fun deferralSurvivesBriefExitAndExpiresOnNextVisit() = runBlocking {
        val repo = openRepository()
        val place = repo.savePlace(null, "Магазин", 54.0, 73.0, 150)
        val task = repo.saveTask(null, "Молоко", place)
        val first = requireNotNull(repo.dwell(place))
        repo.deferVisit(first.visitId)
        repo.deferVisit(first.visitId)
        assertTrue(repo.visitTasks(first.visitId).first().isEmpty())
        assertFalse(repo.tasks.first().single().completed)
        repo.exit(place)
        time += 59_999
        repo.enter(place)
        assertEquals(first.visitId, repo.visits.first().single().id)
        assertNull(repo.dwell(place))
        repo.exit(place)
        time += 60_000
        repo.enter(place)
        val next = requireNotNull(repo.dwell(place))
        assertTrue(next.visitId != first.visitId)
        assertEquals(listOf(task), next.tasks.map { it.id })
    }

    @Test
    fun simulationAndMonitoringResetKeepVisitStateSeparate() = runBlocking {
        val repo = openRepository()
        val place = repo.savePlace(null, "Магазин", 54.0, 73.0, 150)
        val task = repo.saveTask(null, "Молоко", place)
        val actual = requireNotNull(repo.dwell(place))
        val simulated = requireNotNull(repo.simulateVisit(place))
        repo.deferVisit(simulated.visitId)
        assertEquals(listOf(task), repo.visitTasks(actual.visitId).first().map { it.id })
        repo.resetRealVisits()
        assertEquals(simulated.visitId, repo.visits.first().single().id)
        val newVisit = requireNotNull(repo.dwell(place))
        assertTrue(actual.visitId != newVisit.visitId)
        assertEquals(listOf(task), newVisit.tasks.map { it.id })
    }
}
