package ru.gocue.app

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow

data class VisitReminder(val visitId: Long, val place: Place, val tasks: List<Task>)

class GoCueRepository(
    private val database: TaskDatabase,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao = database.tasks()

    val tasks = dao.observeTasks()
    val places = dao.observePlaces()
    val visits = dao.observeVisits()
    val events = dao.observeEvents()

    fun visitTasks(visitId: Long): Flow<List<Task>> = dao.observeEligible(visitId)
    suspend fun allPlaces(): List<Place> = dao.places()

    suspend fun savePlace(
        id: Long?,
        name: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Int,
    ): Long = database.withTransaction {
        val label = name.trim()
        require(label.length in 1..80) { "Укажите название места до 80 символов." }
        require(latitude in -90.0..90.0 && longitude in -180.0..180.0) { "Проверьте координаты места." }
        require(radiusMeters in 50..1000) { "Укажите радиус от 50 до 1000 метров." }
        if (id == null) {
            require(dao.places().size < 100) { "Можно сохранить до 100 мест." }
            dao.insert(Place(label, latitude, longitude, radiusMeters))
        } else {
            val old = requireNotNull(dao.place(id)) { "Место уже удалено." }
            if (old.latitude != latitude || old.longitude != longitude || old.radiusMeters != radiusMeters) {
                dao.closeVisits(id)
            }
            dao.update(old.copy(name = label, latitude = latitude, longitude = longitude, radiusMeters = radiusMeters))
            id
        }
    }

    suspend fun deletePlace(id: Long) = database.withTransaction {
        val place = dao.place(id) ?: return@withTransaction
        require(dao.activeCount(id) == 0) { "Сначала перенесите или завершите активные дела в этом месте." }
        dao.closeVisits(id)
        // Keep the place identity for completed tasks and forget its geographic coordinates.
        dao.update(place.copy(latitude = null, longitude = null, archived = true))
    }

    suspend fun saveTask(id: Long?, title: String, placeId: Long): Long = database.withTransaction {
        val text = title.trim()
        require(text.length in 1..200) { "Укажите название дела до 200 символов." }
        requireNotNull(dao.place(placeId)) { "Выберите сохранённое место." }
        if (id == null) {
            dao.insert(Task(text, placeId))
        } else {
            val task = requireNotNull(dao.task(id)) { "Дело уже удалено." }
            if (task.placeId != placeId) dao.resetTaskDeferrals(id)
            dao.update(task.copy(title = text, placeId = placeId))
            id
        }
    }

    suspend fun completeTask(id: Long) = dao.setCompleted(id, true)

    suspend fun reopenTask(id: Long) = database.withTransaction {
        val task = dao.task(id) ?: return@withTransaction
        requireNotNull(dao.place(task.placeId)) { "Для этого дела нужно выбрать новое место." }
        dao.setCompleted(id, false)
    }

    suspend fun deleteTask(id: Long) = dao.deleteTask(id)

    suspend fun enter(placeId: Long) = database.withTransaction {
        val place = dao.place(placeId) ?: return@withTransaction
        realVisit(place, now())
        Unit
    }

    // Geofencing API supplies DWELL after the configured loitering delay. An initial
    // DWELL can be the first callback after registration, even without a prior ENTER.
    suspend fun dwell(placeId: Long): VisitReminder? = database.withTransaction {
        val place = dao.place(placeId) ?: return@withTransaction null
        val visit = realVisit(place, now())
        confirm(place, visit, now(), allowEmpty = false)
    }

    suspend fun reminderForActiveVisit(placeId: Long): VisitReminder? = database.withTransaction {
        val place = dao.place(placeId) ?: return@withTransaction null
        val visit = dao.currentVisit(placeId, simulated = false) ?: return@withTransaction null
        if (!visit.confirmed || visit.exitedAt != null) return@withTransaction null
        confirm(place, visit, now(), allowEmpty = false)
    }

    suspend fun exit(placeId: Long) = database.withTransaction {
        val visit = dao.currentVisit(placeId, simulated = false) ?: return@withTransaction
        if (visit.exitedAt != null) return@withTransaction
        val time = now()
        dao.update(visit.copy(exitedAt = time, closed = !visit.confirmed))
        val label = if (visit.confirmed) "Выход из геозоны" else "Короткий визит без напоминания"
        record(placeId, label, time)
    }

    private suspend fun realVisit(place: Place, time: Long): Visit {
        val previous = dao.currentVisit(place.id, simulated = false)
        if (previous != null) {
            val exitedAt = previous.exitedAt ?: return previous
            if (previous.confirmed && time - exitedAt in 0 until RETURN_WINDOW_MS) {
                val resumed = previous.copy(exitedAt = null)
                dao.update(resumed)
                record(place.id, "Возврат в рамках того же визита", time)
                return resumed
            }
            dao.update(previous.copy(closed = true))
        }
        record(place.id, "Вход в геозону", time)
        return newVisit(place.id, time, simulated = false)
    }

    private suspend fun newVisit(placeId: Long, time: Long, simulated: Boolean): Visit {
        val visit = Visit(placeId, time, simulated)
        return visit.copy(id = dao.insert(visit))
    }

    suspend fun simulateVisit(placeId: Long): VisitReminder? = database.withTransaction {
        val place = dao.place(placeId) ?: return@withTransaction null
        dao.closeSimulations()
        val time = now()
        val visit = newVisit(placeId, time, simulated = true)
        confirm(place, visit, time, allowEmpty = true)
    }

    private suspend fun confirm(place: Place, visit: Visit, time: Long, allowEmpty: Boolean): VisitReminder? {
        val confirmed = visit.copy(confirmed = true)
        if (!visit.confirmed) {
            dao.update(confirmed)
            val label = if (visit.simulated) "Проверка визита" else "Визит подтверждён"
            record(place.id, label, time)
        }
        if (visit.notified) return null
        val matching = dao.eligible(visit.id)
        if (matching.isEmpty()) {
            return if (allowEmpty) VisitReminder(visit.id, place, matching) else null
        }
        // Reserve before dispatch so repeated callbacks and process restarts cannot emit a second group.
        dao.update(confirmed.copy(notified = true))
        record(place.id, "Подходящих дел: ${matching.size}", time)
        return VisitReminder(visit.id, place, matching)
    }

    suspend fun deferVisit(visitId: Long) = database.withTransaction {
        val visit = dao.visit(visitId) ?: return@withTransaction
        val matching = dao.eligible(visitId)
        if (matching.isEmpty()) return@withTransaction
        dao.defer(matching.map { Deferral(visitId, it.id) })
        record(visit.placeId, "Отложено до следующего визита: ${matching.size}", now())
    }

    suspend fun resetRealVisits() = dao.resetRealVisits()

    suspend fun clearHistory() = database.withTransaction {
        dao.clearPastVisits(now() - RETURN_WINDOW_MS)
        dao.clearEvents()
    }

    private suspend fun record(placeId: Long, message: String, time: Long) {
        dao.insert(VisitEvent(placeId, message, time))
        dao.trimEvents()
    }

    private companion object {
        const val RETURN_WINDOW_MS = 60_000L
    }
}
