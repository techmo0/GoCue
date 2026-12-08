package ru.gocue.app

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofenceStatusCodes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// Acquire the mutex on the main thread in broadcast order before any database suspension.
private val receivers = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
private val eventLock = Mutex()

private fun BroadcastReceiver.handle(block: suspend () -> Unit) {
    val result = goAsync()
    receivers.launch {
        try {
            eventLock.withLock { block() }
        } catch (e: Exception) {
            Log.e("GoCue", "Could not process visit event", e)
        } finally {
            result.finish()
        }
    }
}

class VisitReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) {
            if (event.errorCode == GeofenceStatusCodes.GEOFENCE_NOT_AVAILABLE) {
                VisitMonitoring.invalidate(context)
            }
            return
        }
        if (!VisitMonitoring.hasBackgroundLocation(context) || !VisitMonitoring.locationEnabled(context)) return
        val ids = event.triggeringGeofences?.map { it.requestId }?.toSet().orEmpty()
        if (ids.isEmpty()) return
        handle {
            val repository = context.goCue.repository
            for (place in repository.allPlaces()) {
                // A callback already queued for a deleted or moved place must not start a visit.
                if (VisitMonitoring.requestId(place) !in ids) continue
                when (event.geofenceTransition) {
                    Geofence.GEOFENCE_TRANSITION_ENTER -> repository.enter(place.id)
                    Geofence.GEOFENCE_TRANSITION_DWELL -> repository.dwell(place.id)?.let {
                        VisitMonitoring.show(context, it)
                    }
                    Geofence.GEOFENCE_TRANSITION_EXIT -> repository.exit(place.id)
                }
            }
        }
    }
}

class VisitReminderAction : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val placeId = intent.getLongExtra(VisitMonitoring.EXTRA_PLACE_ID, -1)
        val visitId = intent.getLongExtra(VisitMonitoring.EXTRA_VISIT_ID, -1)
        if (placeId < 1 || visitId < 1) return
        handle {
            context.goCue.repository.deferVisit(visitId)
            VisitNotifications.dismiss(context, placeId, visitId)
        }
    }
}

class RestoreMonitoring : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            VisitMonitoring.invalidate(context)
        }
    }
}

class RestoreMonitoringJob : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running = CoroutineScope(Dispatchers.IO).launch {
            try {
                val status = VisitMonitoring.restore(applicationContext)
                val retry = status != null && VisitMonitoring.hasBackgroundLocation(applicationContext)
                    && VisitMonitoring.locationEnabled(applicationContext)
                    && com.google.android.gms.common.GoogleApiAvailability.getInstance()
                        .isGooglePlayServicesAvailable(applicationContext) == com.google.android.gms.common.ConnectionResult.SUCCESS
                jobFinished(params, retry)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("GoCue", "Monitoring restore failed", e)
                jobFinished(params, true)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return true
    }

    companion object {
        fun schedule(context: Context) {
            val info = JobInfo.Builder(8416, ComponentName(context, RestoreMonitoringJob::class.java))
                .setOverrideDeadline(10_000L)
                .setBackoffCriteria(60_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build()
            context.getSystemService(JobScheduler::class.java).schedule(info)
        }
    }
}
