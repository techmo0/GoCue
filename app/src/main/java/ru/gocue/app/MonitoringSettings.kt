package ru.gocue.app

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private fun Context.appSettings() {
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
}

internal data class ReminderAccess(val precise: Boolean, val background: Boolean, val notifications: Boolean, val location: Boolean) {
    val ready get() = precise && background && notifications && location
}

@Composable
internal fun reminderAccess(): ReminderAccess {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) revision++ }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return remember(revision, context) {
        ReminderAccess(VisitMonitoring.hasPreciseLocation(context), VisitMonitoring.hasBackgroundLocation(context),
            VisitMonitoring.hasNotifications(context), VisitMonitoring.locationEnabled(context))
    }
}

@Composable
internal fun MonitoringSettings() {
    val context = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    val access = key(revision) { reminderAccess() }
    val status by VisitMonitoring.status.collectAsStateWithLifecycle()
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { revision++ }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { revision++ }
    LaunchedEffect(access, revision) { VisitMonitoring.sync(context) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pageInsets),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PageTitle("Напоминания")
        Panel {
            IconTile(Icons.Default.Notifications)
            Text("При посещении места", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
            SecondaryText("Когда вы задержитесь в сохранённом месте, GoCue соберёт подходящие дела в одно уведомление. Android может доставить его с задержкой.")
            if (status != null) Text(status.orEmpty(), color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        }
        SettingStep("Геолокация телефона", access.location, "Включить геолокацию", "Включите определение местоположения на устройстве.") {
            context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
        SettingStep("Точное местоположение", access.precise, "Разрешить геолокацию", "Выберите точное местоположение для определения визита.") {
            permissions.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            SettingStep("Фоновый доступ", access.background, "Настроить фоновый доступ",
                "В разрешениях местоположения выберите «Разрешать всегда». Это нужно для напоминаний при закрытом экране.", access.precise) {
                if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) permission.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                else context.appSettings()
            }
        }
        SettingStep("Уведомления", access.notifications, "Включить уведомления", "Разрешите показ напоминаний GoCue.") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                val manager = context.getSystemService(NotificationManager::class.java)
                val intent = if (manager.areNotificationsEnabled()) {
                    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_CHANNEL_ID, VisitMonitoring.CHANNEL_ID)
                } else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                context.startActivity(intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }
        }
        TextButton(onClick = { context.appSettings() }) { Text("Системные настройки GoCue") }
    }
}

@Composable
private fun SettingStep(title: String, allowed: Boolean, action: String, explanation: String,
                        enabled: Boolean = true, onClick: () -> Unit) {
    Panel {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (allowed) Icon(Icons.Default.CheckCircle, "Включено", tint = MaterialTheme.colorScheme.primary)
        }
        if (!allowed) {
            SecondaryText(explanation)
            OutlinedButton(onClick = onClick, enabled = enabled) { Text(action) }
        }
    }
}
