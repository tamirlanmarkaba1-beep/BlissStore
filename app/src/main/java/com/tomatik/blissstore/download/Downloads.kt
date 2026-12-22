package com.tomatik.blissstore.download

import android.content.Context
import androidx.work.*
import com.tomatik.blissstore.data.Api
import com.tomatik.blissstore.data.Prefs
import com.tomatik.blissstore.data.StoreApp
import com.tomatik.blissstore.install.Installers
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

@Serializable
data class DownloadTask(
    val appId: String,
    val name: String,
    val packageName: String,
    val category: String,
    val apkPath: String,
    val sha256: String,
    val size: Long,
    val paused: Boolean = false,
    val apkUrl: String? = null,
)

sealed interface DlState {
    data class Queued(val note: String) : DlState
    data class Running(val done: Long, val total: Long, val speed: Long) : DlState
    data class Paused(val done: Long, val total: Long) : DlState
    data object Verifying : DlState
    data object Ready : DlState
    data object Installing : DlState
    data class Failed(val message: String) : DlState
}

object Downloads {
    private lateinit var app: Context
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _states = MutableStateFlow<Map<String, DlState>>(emptyMap())
    val states: StateFlow<Map<String, DlState>> = _states
    private val locks = ConcurrentHashMap<String, Mutex>()

    fun lock(id: String): Mutex = locks.getOrPut(id) { Mutex() }

    fun init(context: Context) {
        app = context.applicationContext
        dir().listFiles { f -> f.extension == "json" }?.forEach { f ->
            val t = task(f.nameWithoutExtension) ?: return@forEach
            set(
                t.appId,
                when {
                    apk(t.appId).exists() -> DlState.Ready
                    t.paused -> DlState.Paused(part(t.appId).length(), t.size)
                    else -> DlState.Queued("в очереди")
                },
            )
        }
    }

    fun dir() = File(app.filesDir, "downloads").apply { mkdirs() }
    fun apk(id: String) = File(dir(), "$id.apk")
    fun part(id: String) = File(dir(), "$id.part")
    private fun meta(id: String) = File(dir(), "$id.json")

    fun task(id: String): DownloadTask? =
        runCatching { Api.json.decodeFromString<DownloadTask>(meta(id).readText()) }.getOrNull()

    private fun save(t: DownloadTask) = meta(t.appId).writeText(Api.json.encodeToString(t))

    fun set(id: String, s: DlState?) = _states.update { if (s == null) it - id else it + (id to s) }

    fun start(a: StoreApp) {
        val old = task(a.id)
        if (old != null && old.sha256 != a.sha256) { apk(a.id).delete(); part(a.id).delete() }
        save(
            DownloadTask(
                appId = a.id, name = a.name, packageName = a.packageName, category = a.category,
                apkPath = a.apkPath.orEmpty(), sha256 = a.sha256, size = a.apkSize, apkUrl = a.apkUrl,
            ),
        )
        if (apk(a.id).exists()) { set(a.id, DlState.Ready); install(a.id) } else enqueue(a.id)
    }

    fun resume(id: String) {
        val t = task(id) ?: return
        save(t.copy(paused = false))
        if (apk(id).exists()) install(id) else enqueue(id)
    }

    private fun enqueue(id: String) {
        set(id, DlState.Queued(if (Prefs.wifiOnly) "ожидает Wi-Fi" else "в очереди"))
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(DownloadWorker.KEY_ID to id))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (Prefs.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork("dl-$id", ExistingWorkPolicy.REPLACE, request)
    }

    fun pause(id: String) {
        val t = task(id) ?: return
        save(t.copy(paused = true))
        WorkManager.getInstance(app).cancelUniqueWork("dl-$id")
        set(id, DlState.Paused(part(id).length(), t.size))
    }

    fun cancel(id: String) {
        WorkManager.getInstance(app).cancelUniqueWork("dl-$id")
        meta(id).delete()
        set(id, null)
        Notifications.dismiss(app, id)
        scope.launch {
            lock(id).withLock { if (task(id) == null) { part(id).delete(); apk(id).delete() } }
        }
    }

    fun install(id: String) {
        val t = task(id) ?: return
        val file = apk(id)
        if (!file.exists()) return
        set(id, DlState.Installing)
        scope.launch { Installers.get(app).install(app, file, t) }
    }

    fun cacheSize(): Long = dir().listFiles()?.sumOf { it.length() } ?: 0

    /** Удаляет все скачанные APK, включая незавершённые */
    fun clearCache() {
        _states.value.keys.toList().forEach { cancel(it) }
        dir().listFiles()?.forEach { it.delete() }
    }
}
