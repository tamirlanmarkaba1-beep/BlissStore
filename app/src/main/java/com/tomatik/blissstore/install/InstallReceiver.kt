package com.tomatik.blissstore.install

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.tomatik.blissstore.BlissApp
import com.tomatik.blissstore.download.DlState
import com.tomatik.blissstore.download.Downloads
import com.tomatik.blissstore.download.Notifications

class InstallReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        val task = Downloads.task(id) ?: return
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                } ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (BlissApp.inForeground) {
                    context.startActivity(confirm)
                } else {
                    // из фона открыть диалог нельзя: ждём тапа по уведомлению
                    val tap = PendingIntent.getActivity(
                        context, id.hashCode(), confirm,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                    Notifications.event(context, id, task.name, "Нажмите, чтобы подтвердить установку", tap)
                }
                // если диалог закрыли без ответа, кнопка «установить» должна остаться доступной
                Downloads.set(id, DlState.Ready)
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Downloads.cancel(id) // удаляет APK и старое уведомление
                Notifications.installed(context, task)
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> Downloads.set(id, DlState.Ready)
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Ошибка установки"
                Downloads.set(id, DlState.Failed("Не установлено: $msg"))
            }
        }
    }
}
