package com.tomatik.blissstore.install

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import com.tomatik.blissstore.BlissApp
import com.tomatik.blissstore.BuildConfig
import com.tomatik.blissstore.apk.ApkValidator
import com.tomatik.blissstore.download.DlState
import com.tomatik.blissstore.download.DownloadTask
import com.tomatik.blissstore.download.Downloads
import java.io.File

interface ApkInstaller {
    fun install(context: Context, file: File, task: DownloadTask)
}

/** Обычный режим: PackageInstaller Session API, систему подтверждает пользователь */
open class SessionInstaller : ApkInstaller {
    protected open fun configure(params: PackageInstaller.SessionParams) {}

    override fun install(context: Context, file: File, task: DownloadTask) {
        val installer = context.packageManager.packageInstaller
        var sessionId = -1
        try {
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(task.packageName)
            params.setSize(file.length())
            configure(params)
            sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                session.openWrite("base.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val intent = Intent(context, InstallReceiver::class.java).putExtra("id", task.appId)
                val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val callback = PendingIntent.getBroadcast(
                    context, sessionId, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable,
                )
                session.commit(callback.intentSender)
            }
        } catch (e: Exception) {
            if (sessionId >= 0) runCatching { installer.abandonSession(sessionId) }
            viewIntentFallback(context, file, task)
        }
    }

    private fun viewIntentFallback(context: Context, file: File, task: DownloadTask) {
        if (!BlissApp.inForeground) { Downloads.set(task.appId, DlState.Ready); return }
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            context.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, ApkValidator.MIME)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            Downloads.set(task.appId, DlState.Ready)
        }.onFailure { Downloads.set(task.appId, DlState.Failed("Не удалось открыть установщик")) }
    }
}

/** Только для прошивки: приложение в /system/priv-app с разрешением INSTALL_PACKAGES */
class PrivilegedInstaller : SessionInstaller() {
    override fun configure(params: PackageInstaller.SessionParams) {
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
    }
}

object Installers {
    fun isPrivileged(context: Context) = BuildConfig.PRIVILEGED_INSTALL &&
        context.checkSelfPermission(Manifest.permission.INSTALL_PACKAGES) == PackageManager.PERMISSION_GRANTED

    fun get(context: Context): ApkInstaller = if (isPrivileged(context)) PrivilegedInstaller() else SessionInstaller()
}
