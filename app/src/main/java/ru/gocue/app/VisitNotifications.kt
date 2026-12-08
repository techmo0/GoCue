package ru.gocue.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle

internal object VisitNotifications {
    private const val NOTIFICATION_ID = 24
    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    @SuppressLint("MissingPermission")
    fun show(context: Context, reminder: VisitReminder) {
        if (reminder.tasks.isEmpty() || !VisitMonitoring.hasNotifications(context)) return
        val visit = Uri.Builder().scheme("gocue").authority("visit")
            .appendPath(reminder.visitId.toString()).build()
        val open = Intent(context, MainActivity::class.java).apply {
            data = visit
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(VisitMonitoring.EXTRA_PLACE_ID, reminder.place.id)
            putExtra(VisitMonitoring.EXTRA_VISIT_ID, reminder.visitId)
        }
        val defer = Intent(context, VisitReminderAction::class.java).apply {
            data = visit
            putExtra(VisitMonitoring.EXTRA_PLACE_ID, reminder.place.id)
            putExtra(VisitMonitoring.EXTRA_VISIT_ID, reminder.visitId)
        }
        val content = PendingIntent.getActivity(context, 0, open, FLAGS)
        val later = PendingIntent.getBroadcast(context, 0, defer, FLAGS)
        val titles = reminder.tasks.take(6).map { it.title.take(100) }
        val text = titles.joinToString(" · ")
        val inbox = Notification.InboxStyle()
        titles.forEach { inbox.addLine(it) }
        val extras = Bundle().apply { putLong(VisitMonitoring.EXTRA_VISIT_ID, reminder.visitId) }
        val notification = Notification.Builder(context, VisitMonitoring.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_visit_reminder)
            .setColor(0xFF176957.toInt())
            .setContentTitle(reminder.place.name)
            .setContentText(text)
            .setSubText("Дела рядом · ${reminder.tasks.size}")
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setContentIntent(content)
            .setStyle(inbox)
            .addExtras(extras)
            .addAction(Notification.Action.Builder(null, "В следующий визит", later).build())
            .build()
        context.getSystemService(NotificationManager::class.java)
            .notify("place-${reminder.place.id}", NOTIFICATION_ID, notification)
    }

    fun dismiss(context: Context, placeId: Long, visitId: Long) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val tag = "place-$placeId"
        if (manager.activeNotifications.any {
                it.tag == tag && it.notification.extras.getLong(VisitMonitoring.EXTRA_VISIT_ID) == visitId
            }) {
            manager.cancel(tag, NOTIFICATION_ID)
        }
    }
}
