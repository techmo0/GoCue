package ru.gocue.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val pageInsets = PaddingValues(start = 16.dp, end = 16.dp, top = 7.dp, bottom = 22.dp)

@Composable
internal fun FullAction(label: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = RoundedCornerShape(14.dp)) {
        Icon(icon, null, Modifier.size(19.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun TasksScreen(tasks: List<Task>, places: List<Place>, add: () -> Unit, edit: (Long) -> Unit, toggle: (Task) -> Unit,
                         setup: (() -> Unit)? = null) {
    var completed by rememberSaveable { mutableStateOf(false) }
    val activeCount = tasks.count { !it.completed }
    val filtered = tasks.filter { it.completed == completed }
    LazyColumn(contentPadding = pageInsets, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { SummaryCard(activeCount) }
        item { FullAction(if (places.isEmpty()) "Добавить первое место" else "Добавить дело", Icons.Default.Add, onClick = add) }
        if (setup != null && places.isNotEmpty()) item {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                Row(Modifier.fillMaxWidth().clickable(onClick = setup).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Notifications, null)
                    Text("Настроить напоминания по месту", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Icon(Icons.Default.KeyboardArrowRight, null)
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(!completed, { completed = false }, label = { Text("Активные") })
                FilterChip(completed, { completed = true }, label = { Text("Готовые") })
            }
        }
        if (filtered.isEmpty()) item {
            when {
                completed -> EmptyPanel(Icons.Default.Check, "Здесь будут готовые дела", "Отметьте дело галочкой, когда выполните его.")
                places.isEmpty() -> EmptyPanel(Icons.Default.Place, "Где вам напомнить?", "Сохраните магазин, дом или другое место. Затем добавьте дело для следующего визита.")
                else -> EmptyPanel(Icons.Default.List, "Список свободен", "Добавьте дело и выберите, в каком месте о нём напомнить.")
            }
        }
        items(filtered, key = { it.id }) { task ->
            TaskRow(task, places.find { it.id == task.placeId }?.name ?: "Удалённое место", { edit(task.id) }, { toggle(task) })
        }
    }
}

@Composable
private fun TaskRow(task: Task, placeName: String, edit: () -> Unit, toggle: () -> Unit) {
    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Checkbox(task.completed, { toggle() }, modifier = Modifier.semantics {
                contentDescription = if (task.completed) "Вернуть в активные: ${task.title}" else "Завершить: ${task.title}"
            })
            Row(Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = "Редактировать дело", onClick = edit)
                .padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(task.title, fontWeight = FontWeight.SemiBold,
                        textDecoration = if (task.completed) TextDecoration.LineThrough else null)
                    Text(placeName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.Default.KeyboardArrowRight, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun PlacesScreen(places: List<Place>, tasks: List<Task>, edit: (Long?) -> Unit,
                          settings: () -> Unit, simulate: (Place) -> Unit) {
    LazyColumn(contentPadding = pageInsets, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { PageTitle("Мои места") }
        item { FullAction("Добавить место", Icons.Default.Add) { edit(null) } }
        if (places.isEmpty()) item {
            EmptyPanel(Icons.Default.LocationOn, "Пока нет мест", "Добавьте точку по координатам или определите ваше текущее местоположение.")
        }
        items(places, key = { it.id }) { place ->
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconTile(Icons.Default.Place)
                    Column(Modifier.weight(1f)) {
                        Text(place.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        SecondaryText(if (place.latitude == null) "Укажите координаты" else "Радиус ${place.radiusMeters} м")
                    }
                    IconButton(onClick = { edit(place.id) }) { Icon(Icons.Default.Edit, "Изменить место ${place.name}") }
                }
                val count = tasks.count { !it.completed && it.placeId == place.id }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SecondaryText("В планах: $count ${taskCountLabel(count)}")
                TextButton(onClick = { simulate(place) }) {
                    Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp))
                    Text("Проверить визит")
                }
            }
        }
        item { TextButton(onClick = settings) { Icon(Icons.Default.Settings, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Настройки напоминаний") } }
    }
}

@Composable
internal fun HistoryScreen(events: List<VisitEvent>, places: List<Place>, clear: () -> Unit) {
    val format = remember { DateTimeFormatter.ofPattern("d MMM · HH:mm", Locale.forLanguageTag("ru-RU")).withZone(ZoneId.systemDefault()) }
    LazyColumn(contentPadding = pageInsets, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { PageTitle("Журнал визитов") }
                if (events.isNotEmpty()) IconButton(onClick = clear) { Icon(Icons.Default.Delete, "Очистить журнал") }
            }
        }
        if (events.isEmpty()) item {
            EmptyPanel(Icons.Default.DateRange, "Визитов пока нет", "Здесь появятся события геозон и результаты пробных визитов.")
        }
        items(events, key = { it.id }) { event ->
            Panel {
                val name = places.find { it.id == event.placeId }?.name
                Text(listOfNotNull(name, format.format(Instant.ofEpochMilli(event.at))).joinToString("  ·  "),
                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                Text(event.message, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
internal fun VisitScreen(placeName: String, tasks: List<Task>?, simulated: Boolean, busy: Boolean,
                         onComplete: (Long) -> Unit, onDefer: () -> Unit, onClose: () -> Unit) {
    LazyColumn(contentPadding = pageInsets, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text(if (simulated) "ПРОБНЫЙ ВИЗИТ" else "НАПОМИНАНИЕ ПО МЕСТУ",
                color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
            PageTitle(placeName)
        }
        if (tasks == null) item { CircularProgressIndicator() }
        else if (tasks.isEmpty()) item {
            EmptyPanel(Icons.Default.Check, "Список пуст", "Для этого визита больше нет подходящих дел.")
        } else {
            items(tasks, key = { it.id }) { task ->
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(false, { onComplete(task.id) }, enabled = !busy, modifier = Modifier.semantics { contentDescription = "Завершить: ${task.title}" })
                        Text(task.title, Modifier.padding(8.dp), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            item { OutlinedButton(onClick = onDefer, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Напомнить в следующий визит") } }
        }
        item { FullAction("Закрыть", Icons.Default.Done, !busy, onClose) }
    }
}
