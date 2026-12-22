package com.tomatik.blissstore.download

import android.content.Context
import android.content.pm.ServiceInfo
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.tomatik.blissstore.BlissApp
import com.tomatik.blissstore.apk.ApkValidator
import com.tomatik.blissstore.apk.InvalidApkException
import com.tomatik.blissstore.data.Api
import com.tomatik.blissstore.data.ApiException
import com.tomatik.blissstore.data.Prefs
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import okhttp3.Request
import java.io.FileOutputStream
import java.io.IOException

@OptIn(InternalCoroutinesApi::class)
class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val id = inputData.getString(KEY_ID) ?: return@withContext Result.failure()
        Downloads.lock(id).withLock {
            val task = Downloads.task(id)
            if (task == null || task.paused) return@withLock Result.success()
            try {
                foreground(task, 0, 0)
                download(task)
                verify(task)
                Downloads.set(id, DlState.Ready)
                runCatching { Api.registerDownload(id) }
                Prefs.likedCategories = Prefs.likedCategories + task.category
                Notifications.completed(applicationContext, task)
                if (Prefs.autoInstall && BlissApp.inForeground) Downloads.install(id)
                Result.success()
            } catch (e: CancellationException) {
                // пауза и отмена выставляют своё состояние сами; иначе система остановила задачу (нет сети)
                if (Downloads.task(id)?.paused == false) Downloads.set(id, DlState.Queued("ожидает сеть"))
                throw e
            } catch (e: InvalidApkException) {
                Downloads.part(id).delete()
                fail(task, e.message ?: "Файл отклонён")
            } catch (e: ApiException) {
                fail(task, e.message ?: "Ошибка сервера")
            } catch (e: IOException) {
                ensureActive()
                if (runAttemptCount < 5) {
                    Downloads.set(id, DlState.Queued("ждём сеть, повторим"))
                    Result.retry()
                } else fail(task, "Нет соединения")
            } catch (e: Exception) {
                fail(task, e.message ?: "Ошибка загрузки")
            }
        }
    }

    private fun fail(task: DownloadTask, message: String): Result {
        Downloads.set(task.appId, DlState.Failed(message))
        Notifications.failed(applicationContext, task, message)
        return Result.failure()
    }

    private suspend fun download(task: DownloadTask) = coroutineScope {
        val part = Downloads.part(task.appId)
        if (part.length() > task.size) part.delete()
        if (part.length() == task.size) return@coroutineScope

        val from = part.length()
        val request = Request.Builder().url(task.apkUrl ?: Api.signedApkUrl(task.apkPath))
        if (from > 0) request.header("Range", "bytes=$from-")
        val call = Api.http.newCall(request.build())
        // отмена корутины (пауза, отмена) прерывает блокирующее чтение
        val handle = coroutineContext[Job]!!.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
            if (cause != null) call.cancel()
        }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                // имя файла внешней ссылки проверено при публикации, а содержимое проверяется ниже
                if (task.apkUrl == null) ApkValidator.checkNameAndMime(task.apkPath, response.header("Content-Type"))
                else ApkValidator.checkMime(response.header("Content-Type"))
                val append = response.code == 206
                var done = if (append) from else 0L
                var mark = done
                var time = System.currentTimeMillis()
                val input = response.body!!.byteStream()
                FileOutputStream(part, append).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        ensureActive()
                        out.write(buf, 0, n)
                        done += n
                        if (done > task.size) throw InvalidApkException("Размер файла не совпадает")
                        val now = System.currentTimeMillis()
                        if (now - time >= 700) {
                            val speed = (done - mark) * 1000 / (now - time)
                            mark = done
                            time = now
                            Downloads.set(task.appId, DlState.Running(done, task.size, speed))
                            foreground(task, done, speed)
                        }
                    }
                }
                if (done < task.size) throw IOException("Соединение прервано")
            }
        } finally {
            handle.dispose()
        }
    }

    private fun verify(task: DownloadTask) {
        Downloads.set(task.appId, DlState.Verifying)
        val part = Downloads.part(task.appId)
        if (part.length() != task.size) throw InvalidApkException("Размер файла не совпадает")
        val info = ApkValidator.validate(applicationContext, part)
        if (info.sha256 != task.sha256) throw InvalidApkException("Контрольная сумма не совпала")
        if (info.packageName != task.packageName) throw InvalidApkException("Пакет не совпадает с описанием")
        if (!part.renameTo(Downloads.apk(task.appId))) throw IOException("Не удалось сохранить файл")
    }

    private suspend fun foreground(task: DownloadTask, done: Long, speed: Long) {
        val note = Notifications.progress(applicationContext, task, done, speed)
        // на Android 12+ система может запретить запуск из фона: загрузка всё равно идёт
        runCatching {
            setForeground(ForegroundInfo(task.appId.hashCode(), note, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC))
        }
    }

    companion object { const val KEY_ID = "appId" }
}
