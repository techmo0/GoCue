package ru.gocue.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var requestedVisit by mutableStateOf<Pair<Long, Long>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) readVisit(intent)
        setContent {
            GoCueTheme {
                Home((application as GoCueApplication).repository, requestedVisit) { requestedVisit = null }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        VisitMonitoring.onForeground(applicationContext)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readVisit(intent)
    }

    private fun readVisit(intent: Intent) {
        val placeId = intent.getLongExtra(VisitMonitoring.EXTRA_PLACE_ID, 0)
        val visitId = intent.getLongExtra(VisitMonitoring.EXTRA_VISIT_ID, 0)
        if (placeId > 0 && visitId > 0) requestedVisit = placeId to visitId
    }
}

private enum class Tab(val title: String) { TASKS("Дела"), PLACES("Места"), EVENTS("Журнал") }
private enum class Sheet { TASK, PLACE, VISIT, SETTINGS }

@Composable
private fun Home(repo: GoCueRepository, requestedVisit: Pair<Long, Long>?, consumeVisit: () -> Unit) {
    val context = LocalContext.current
    val taskData by repo.tasks.collectAsStateWithLifecycle(initialValue = null)
    val placeData by repo.places.collectAsStateWithLifecycle(initialValue = null)
    val tasks = taskData.orEmpty()
    val places = placeData.orEmpty()
    val events by repo.events.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    val access = reminderAccess()
    val monitoringStatus by VisitMonitoring.status.collectAsStateWithLifecycle()
    var clearHistory by rememberSaveable { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(Tab.TASKS) }
    var sheet by rememberSaveable { mutableStateOf<Sheet?>(null) }
    var selectedTask by rememberSaveable { mutableStateOf<Long?>(null) }
    var selectedPlace by rememberSaveable { mutableStateOf<Long?>(null) }
    var visitId by rememberSaveable { mutableLongStateOf(0L) }
    var simulated by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }

    fun action(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = if (e is IllegalArgumentException || e is IllegalStateException)
                    e.message ?: "Не удалось сохранить изменения." else "Операция не выполнена. Попробуйте ещё раз."
            } finally {
                busy = false
            }
        }
    }
    fun newTask() {
        selectedTask = null
        selectedPlace = null
        sheet = if (places.isEmpty()) Sheet.PLACE else Sheet.TASK
    }
    fun openPlace(id: Long?) { selectedPlace = id; sheet = Sheet.PLACE }
    fun editTask(id: Long) { selectedTask = id; sheet = Sheet.TASK }
    fun close() { if (!busy) sheet = null }
    LaunchedEffect(requestedVisit) {
        requestedVisit?.let { (place, visit) ->
            selectedPlace = place
            visitId = visit
            simulated = false
            sheet = Sheet.VISIT
            consumeVisit()
        }
    }
    BackHandler(enabled = sheet != null || tab != Tab.TASKS) {
        if (sheet != null) close() else tab = Tab.TASKS
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 18.dp, end = 10.dp).heightIn(min = 60.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                if (sheet == null) {
                    Wordmark()
                    IconButton(onClick = { sheet = Sheet.SETTINGS }) { Icon(Icons.Default.Settings, "Настройки напоминаний") }
                } else {
                    IconButton(onClick = ::close, enabled = !busy) { Icon(Icons.Default.ArrowBack, "Назад") }
                    Wordmark()
                    Spacer(Modifier.size(48.dp))
                }
            }
        },
        bottomBar = {
            if (sheet == null) NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                Tab.entries.forEach { entry ->
                    NavigationBarItem(selected = tab == entry, onClick = { tab = entry }, label = { Text(entry.title) },
                        icon = { Icon(when (entry) {
                            Tab.TASKS -> Icons.Default.List
                            Tab.PLACES -> Icons.Default.LocationOn
                            Tab.EVENTS -> Icons.Default.DateRange
                        }, null) })
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            if (taskData == null || placeData == null) {
                CircularProgressIndicator(Modifier.align(Alignment.Center))
            } else when (sheet) {
                Sheet.SETTINGS -> MonitoringSettings()
                Sheet.PLACE -> {
                    val place = places.firstOrNull { it.id == selectedPlace }
                    PlaceEditor(place, busy,
                        onSave = { name, lat, lng, radius -> action {
                            val id = repo.savePlace(place?.id, name, lat, lng, radius)
                            if (place == null && tab == Tab.TASKS) {
                                selectedTask = null
                                selectedPlace = id
                                sheet = Sheet.TASK
                            } else sheet = null
                        } },
                        onDelete = { place?.let { action { repo.deletePlace(it.id); sheet = null } } })
                }
                Sheet.TASK -> {
                    val task = tasks.firstOrNull { it.id == selectedTask }
                    TaskEditor(task, places, selectedPlace, busy,
                        onSave = { title, pid -> action {
                            repo.saveTask(task?.id, title, pid)
                            sheet = null
                            VisitMonitoring.taskChangedAt(context, pid)
                        } },
                        onDelete = { task?.let { action { repo.deleteTask(it.id); sheet = null } } })
                }
                Sheet.VISIT -> {
                    val eligible by remember(visitId) { repo.visitTasks(visitId) }.collectAsStateWithLifecycle(initialValue = null)
                    VisitScreen(places.firstOrNull { it.id == selectedPlace }?.name ?: "Сохранённое место",
                        eligible, simulated, busy, onComplete = { id -> action { repo.completeTask(id) } },
                        onDefer = { action { repo.deferVisit(visitId); sheet = null } }, onClose = ::close)
                }
                null -> when (tab) {
                    Tab.TASKS -> TasksScreen(tasks, places, ::newTask, ::editTask, toggle = { task ->
                        action {
                            if (task.completed) {
                                repo.reopenTask(task.id)
                                VisitMonitoring.taskChangedAt(context, task.placeId)
                            } else repo.completeTask(task.id)
                        }
                    }, setup = if (!access.ready || monitoringStatus != null) ({ sheet = Sheet.SETTINGS }) else null)
                    Tab.PLACES -> PlacesScreen(places, tasks, ::openPlace, { sheet = Sheet.SETTINGS }) { place ->
                        action {
                            val result = repo.simulateVisit(place.id)
                            selectedPlace = place.id
                            visitId = result?.visitId ?: 0L
                            simulated = true
                            sheet = Sheet.VISIT
                        }
                    }
                    Tab.EVENTS -> HistoryScreen(events, places) { clearHistory = true }
                }
            }
        }
    }
    if (clearHistory) DeleteConfirmation("Очистить журнал визитов?", { clearHistory = false }) {
        clearHistory = false
        action { repo.clearHistory() }
    }
    failure?.let { message -> AlertDialog(onDismissRequest = { failure = null },
        title = { Text("Не удалось выполнить действие") }, text = { Text(message) },
        confirmButton = { TextButton(onClick = { failure = null }) { Text("Закрыть") } }) }
}
