package com.tomatik.blissstore.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.tomatik.blissstore.MainActivity
import com.tomatik.blissstore.data.Prefs
import com.tomatik.blissstore.ui.formatSize

object Notifications {
    private const val PROGRESS = "downloads"
    const val EVENTS = "events"
    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    private fun manager(c: Context) = c.getSystemService(NotificationManager::class.java)
    private fun eventId(appId: String) = appId.hashCode() + 1

    fun createChannels(c: Context) {
        manager(c).createNotificationChannel(NotificationChannel(PROGRESS, "Загрузки", NotificationManager.IMPORTANCE_LOW))
        manager(c).createNotificationChannel(NotificationChannel(EVENTS, "Установка", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun open(c: Context, appId: String?) = PendingIntent.getActivity(
        c, appId?.hashCode() ?: 0,
        Intent(c, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_INSTALL, appId),
        FLAGS,
    )

    private fun action(c: Context, what: String, appId: String) = PendingIntent.getBroadcast(
        c, (what + appId).hashCode(),
        Intent(c, DownloadActionReceiver::class.java).setAction(what).putExtra("id", appId), FLAGS,
    )

    fun progress(c: Context, t: DownloadTask, done: Long, speed: Long): Notification {
        val percent = (done * 100 / t.size).toInt()
        return NotificationCompat.Builder(c, PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(t.name)
            .setContentText("$percent% · ${formatSize(speed)}/с")
            .setProgress(100, percent, done == 0L)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open(c, null))
            .addAction(0, "пауза", action(c, "pause", t.appId))
            .addAction(0, "отмена", action(c, "cancel", t.appId))
            .build()
    }

    fun event(c: Context, appId: String, title: String, text: String, intent: PendingIntent) {
        val note = NotificationCompat.Builder(c, EVENTS)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(intent)
            .setAutoCancel(true)
            .build()
        runCatching { manager(c).notify(eventId(appId), note) }
    }

    fun completed(c: Context, t: DownloadTask) {
        if (Prefs.notifications) event(c, t.appId, t.name, "Загружено. Нажмите, чтобы установить", open(c, t.appId))
    }

    fun failed(c: Context, t: DownloadTask, message: String) {
        if (Prefs.notifications) event(c, t.appId, t.name, message, open(c, null))
    }

    fun installed(c: Context, t: DownloadTask) {
        if (Prefs.notifications) event(c, t.appId, t.name, "Приложение установлено", open(c, null))
    }

    fun dismiss(c: Context, appId: String) = manager(c).cancel(eventId(appId))
}

class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        when (intent.action) {
            "pause" -> Downloads.pause(id)
            "cancel" -> Downloads.cancel(id)
        }
    }
}
