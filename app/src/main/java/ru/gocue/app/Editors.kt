package ru.gocue.app

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
internal fun DeleteConfirmation(title: String, onClose: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(onDismissRequest = onClose, title = { Text(title) },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Удалить", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onClose) { Text("Отмена") } })
}

@Composable
internal fun TaskEditor(task: Task?, places: List<Place>, initialPlace: Long?, busy: Boolean,
                       onSave: (String, Long) -> Unit, onDelete: () -> Unit) {
    var title by rememberSaveable(task?.id) { mutableStateOf(task?.title.orEmpty()) }
    var pid by rememberSaveable(task?.id) { mutableStateOf(task?.placeId ?: initialPlace ?: places.firstOrNull()?.id) }
    var showMenu by remember { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val selected = places.find { it.id == pid }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pageInsets),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PageTitle(if (task == null) "Новое дело" else "Изменить дело")
        Panel {
            OutlinedTextField(title, { title = it.take(200) }, modifier = Modifier.fillMaxWidth(),
                label = { Text("Что сделать?") }, placeholder = { Text("Купить молоко") }, maxLines = 4)
            Spacer(Modifier.height(4.dp))
            Text("Где напомнить", fontWeight = FontWeight.SemiBold)
            Box(Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { showMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.LocationOn, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(selected?.name ?: "Выберите место", Modifier.weight(1f))
                    Icon(Icons.Default.ArrowDropDown, null)
                }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    places.forEach { place -> DropdownMenuItem(text = { Text(place.name) },
                        onClick = { pid = place.id; showMenu = false }) }
                }
            }
        }
        FullAction("Сохранить дело", Icons.Default.Check, !busy && selected != null && title.isNotBlank()) {
            selected?.let { onSave(title.trim(), it.id) }
        }
        if (task != null) TextButton(onClick = { deleting = true }, enabled = !busy) {
            Text("Удалить дело", color = MaterialTheme.colorScheme.error)
        }
    }
    if (deleting) DeleteConfirmation("Удалить это дело?", { deleting = false }) { deleting = false; onDelete() }
}

private fun String.coordinate() = trim().replace(',', '.').toDoubleOrNull()

@Composable
internal fun PlaceEditor(place: Place?, busy: Boolean, onSave: (String, Double, Double, Int) -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by rememberSaveable(place?.id) { mutableStateOf(place?.name.orEmpty()) }
    var lat by rememberSaveable(place?.id) { mutableStateOf(place?.latitude?.toString().orEmpty()) }
    var lon by rememberSaveable(place?.id) { mutableStateOf(place?.longitude?.toString().orEmpty()) }
    var radius by rememberSaveable(place?.id) { mutableStateOf((place?.radiusMeters ?: 150).toString()) }
    var locating by remember { mutableStateOf(false) }
    var locationMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    fun locate() {
        if (locating) return
        locating = true
        locationMessage = null
        scope.launch {
            try {
                val point = VisitMonitoring.currentCoordinates(context)
                if (point == null) {
                    locationMessage = "Координаты пока недоступны. Проверьте геолокацию телефона или введите их вручную."
                } else {
                    lat = String.format(Locale.US, "%.6f", point.latitude)
                    lon = String.format(Locale.US, "%.6f", point.longitude)
                    locationMessage = "Координаты подставлены."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                locationMessage = "Не удалось определить координаты. Введите их вручную."
            } finally { locating = false }
        }
    }
    val requestLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (VisitMonitoring.hasPreciseLocation(context)) locate()
        else locationMessage = "Для автоопределения дайте точный доступ к геолокации или введите координаты вручную."
    }
    val latitude = lat.coordinate()
    val longitude = lon.coordinate()
    val meters = radius.toIntOrNull()
    val latOk = latitude != null && latitude in -90.0..90.0
    val lonOk = longitude != null && longitude in -180.0..180.0
    val radiusOk = meters != null && meters in 50..1000
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pageInsets),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PageTitle(if (place == null) "Новое место" else "Изменить место")
        Panel {
            OutlinedTextField(name, { name = it.take(80) }, label = { Text("Название места") },
                placeholder = { Text("Мой магазин") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(4.dp))
            Text("Координаты", fontWeight = FontWeight.SemiBold)
            SecondaryText("Используйте эту кнопку, если вы уже в нужном месте. Координаты также можно ввести с карты.")
            OutlinedButton(onClick = {
                if (VisitMonitoring.hasPreciseLocation(context)) locate()
                else requestLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }, enabled = !locating && !busy, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.LocationOn, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (locating) "Определяем координаты…" else "Где я сейчас")
            }
            locationMessage?.let { SecondaryText(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(lat, { lat = it }, Modifier.weight(1f), label = { Text("Широта") },
                    singleLine = true, isError = lat.isNotBlank() && !latOk,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text))
                OutlinedTextField(lon, { lon = it }, Modifier.weight(1f), label = { Text("Долгота") },
                    singleLine = true, isError = lon.isNotBlank() && !lonOk,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text))
            }
            if ((lat.isNotBlank() && !latOk) || (lon.isNotBlank() && !lonOk))
                SecondaryText("Широта от −90 до 90, долгота от −180 до 180.")
            OutlinedTextField(radius, { radius = it }, label = { Text("Радиус, м") }, isError = !radiusOk,
                supportingText = { Text("От 50 до 1000 метров") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
        FullAction("Сохранить место", Icons.Default.Check,
            !busy && !locating && name.isNotBlank() && latOk && lonOk && radiusOk) {
            if (latitude != null && longitude != null && meters != null) onSave(name.trim(), latitude, longitude, meters)
        }
        if (place != null) TextButton(onClick = { deleting = true }, enabled = !busy) {
            Text("Удалить место", color = MaterialTheme.colorScheme.error)
        }
    }
    if (deleting) DeleteConfirmation("Удалить это место?", { deleting = false }) { deleting = false; onDelete() }
}
