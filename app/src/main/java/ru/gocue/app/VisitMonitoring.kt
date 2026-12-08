package ru.gocue.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.util.Log
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.LocationServices
import com.google.android.gms.tasks.Task as GoogleTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal val Context.goCue get() = applicationContext as GoCueApplication

object VisitMonitoring {
    const val EXTRA_PLACE_ID = "ru.gocue.app.PLACE_ID"
    const val EXTRA_VISIT_ID = "ru.gocue.app.VISIT_ID"
    internal const val CHANNEL_ID = "place_reminders"

    private val lock = Mutex()
    private val mutableStatus = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = mutableStatus
    private var foregroundChecked = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun granted(context: Context, permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun hasPreciseLocation(context: Context) = granted(context, Manifest.permission.ACCESS_FINE_LOCATION)

    fun hasBackgroundLocation(context: Context) = hasPreciseLocation(context) &&
        (Build.VERSION.SDK_INT < 29 || granted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION))

    fun hasNotifications(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun locationEnabled(context: Context) = LocationManagerCompat.isLocationEnabled(
        context.getSystemService(LocationManager::class.java)
    )

    fun observe(app: GoCueApplication) {
        val channel = NotificationChannel(CHANNEL_ID, "Дела рядом", NotificationManager.IMPORTANCE_DEFAULT)
        app.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        scope.launch {
            app.repository.places.collect { reconcile(app, foreground = false) }
        }
    }

    fun onForeground(context: Context) {
        scope.launch { sync(context.applicationContext) }
    }

    suspend fun sync(context: Context): String? = reconcile(context.applicationContext, foreground = true)

    internal suspend fun restore(context: Context): String? =
        reconcile(context.applicationContext, foreground = true, retryOnFailure = false)

    @SuppressLint("MissingPermission")
    private suspend fun reconcile(
        context: Context,
        foreground: Boolean,
        retryOnFailure: Boolean = true,
    ): String? = lock.withLock {
        val prefs = context.getSharedPreferences("geofence_registry", Context.MODE_PRIVATE)
        val registered = prefs.getStringSet("ids", emptySet()).orEmpty().toSet()
        val invalidated = prefs.getBoolean("invalidated", false)
        val result = try {
            val places = context.goCue.repository.allPlaces().filter { it.latitude != null && it.longitude != null }
            val reason = when {
                places.isEmpty() && registered.isEmpty() -> null
                !hasPreciseLocation(context) -> "Для визитов нужна точная геопозиция."
                !hasBackgroundLocation(context) -> "Для визитов разрешите доступ к геопозиции в фоновом режиме."
                !locationEnabled(context) -> "Включите геолокацию в настройках телефона."
                GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) != ConnectionResult.SUCCESS ->
                    "Для автоматических визитов нужны доступные сервисы Google Play."
                else -> null
            }
            if (reason != null) {
                if (registered.isNotEmpty()) prefs.edit().putBoolean("invalidated", true).apply()
                foregroundChecked = false
                reason
            } else if (places.isEmpty() && registered.isEmpty()) {
                null
            } else {
                val client = LocationServices.getGeofencingClient(context)
                val desired = places.sortedBy { it.id }.take(100).associateBy { requestId(it) }
                val obsolete = registered - desired.keys
                if (obsolete.isNotEmpty()) {
                    client.removeGeofences(obsolete.toList()).waitForResult()
                    prefs.edit().putStringSet("ids", registered - obsolete).apply()
                }
                val refresh = invalidated || (foreground && !foregroundChecked)
                val toAdd = if (refresh) desired else desired.filterKeys { it !in registered }
                if (invalidated) context.goCue.repository.resetRealVisits()
                if (toAdd.isNotEmpty()) {
                    val request = GeofencingRequest.Builder()
                        .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER or
                            GeofencingRequest.INITIAL_TRIGGER_DWELL or GeofencingRequest.INITIAL_TRIGGER_EXIT)
                        .addGeofences(toAdd.map { (id, place) ->
                            Geofence.Builder().setRequestId(id)
                                .setCircularRegion(requireNotNull(place.latitude), requireNotNull(place.longitude), place.radiusMeters.toFloat())
                                .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_DWELL or Geofence.GEOFENCE_TRANSITION_EXIT)
                                .setLoiteringDelay(60_000)
                                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                                .build()
                        }).build()
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                        (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val callback = PendingIntent.getBroadcast(context, 0, Intent(context, VisitReceiver::class.java), flags)
                    client.addGeofences(request, callback).waitForResult()
                }
                prefs.edit().putStringSet("ids", desired.keys.toSet()).remove("invalidated").apply()
                if (foreground) foregroundChecked = true
                if (places.size > 100) "Android отслеживает первые 100 мест." else null
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("GoCue", "Could not register geofences", error)
            foregroundChecked = false
            if (retryOnFailure && error !is SecurityException && hasBackgroundLocation(context) && locationEnabled(context)) {
                RestoreMonitoringJob.schedule(context)
            }
            if (error is ApiException && error.statusCode == GeofenceStatusCodes.GEOFENCE_NOT_AVAILABLE)
                "Служба геозон недоступна. Проверьте геолокацию и точность геолокации Google."
            else "Не удалось включить геозоны. Проверьте разрешения и сервисы Google Play."
        }
        mutableStatus.value = result
        result
    }

    internal fun requestId(place: Place) = "${place.id}:${place.latitude}:${place.longitude}:${place.radiusMeters}"

    internal fun invalidate(context: Context) {
        context.getSharedPreferences("geofence_registry", Context.MODE_PRIVATE)
            .edit().putBoolean("invalidated", true).apply()
        RestoreMonitoringJob.schedule(context)
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    suspend fun currentCoordinates(context: Context): Location? {
        if (!hasPreciseLocation(context) || !locationEnabled(context)) return null
        val manager = context.getSystemService(LocationManager::class.java)
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { manager.isProviderEnabled(it) }
        if (providers.isEmpty()) return null
        return withTimeoutOrNull(20_000L) {
            suspendCancellableCoroutine { continuation ->
                val signals = providers.map { CancellationSignal() }
                var pending = providers.size
                continuation.invokeOnCancellation { signals.forEach { it.cancel() } }
                providers.forEachIndexed { index, provider ->
                    try {
                        LocationManagerCompat.getCurrentLocation(manager, provider, signals[index],
                            androidx.core.content.ContextCompat.getMainExecutor(context)) { location ->
                            pending--
                            if (continuation.isActive && (location != null || pending == 0)) {
                                continuation.resume(location)
                                signals.forEach { it.cancel() }
                            }
                        }
                    } catch (_: SecurityException) {
                        pending--
                        if (pending == 0 && continuation.isActive) continuation.resume(null)
                    }
                }
            }
        }
    }

    suspend fun taskChangedAt(context: Context, placeId: Long) {
        if (hasBackgroundLocation(context) && locationEnabled(context) && hasNotifications(context)) {
            context.goCue.repository.reminderForActiveVisit(placeId)?.let { show(context, it) }
        }
    }

    fun show(context: Context, reminder: VisitReminder) = VisitNotifications.show(context, reminder)
}

private suspend fun GoogleTask<Void>.waitForResult() {
    val finished = withTimeoutOrNull(25_000L) {
        suspendCancellableCoroutine<Unit> { continuation ->
            addOnCompleteListener { task ->
                if (continuation.isActive) {
                    if (task.isSuccessful) continuation.resume(Unit)
                    else continuation.resumeWithException(task.exception ?: IllegalStateException("Geofence request cancelled"))
                }
            }
        }
    }
    checkNotNull(finished) { "Geofence request timed out" }
}
