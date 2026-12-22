package com.tomatik.blissstore.apk

import android.content.Context
import android.content.pm.PackageManager
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

data class ApkInfo(
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val label: String,
    val certSha256: String,
    val sha256: String,
)

class InvalidApkException(message: String) : Exception(message)

object ApkValidator {
    const val MIME = "application/vnd.android.package-archive"
    private val allowedMime = setOf(MIME, "application/octet-stream", "binary/octet-stream")

    fun checkNameAndMime(fileName: String, mime: String?) {
        if (!fileName.lowercase().endsWith(".apk")) throw InvalidApkException("Принимаются только файлы .apk")
        checkMime(mime)
    }

    fun checkMime(mime: String?) {
        if (mime != null && mime.substringBefore(';').trim().lowercase() !in allowedMime) {
            throw InvalidApkException("Неверный тип файла: $mime")
        }
    }

    /** ZIP-сигнатура, AndroidManifest.xml, разбор пакета и наличие подписи */
    @Suppress("DEPRECATION")
    fun validate(context: Context, file: File): ApkInfo {
        val head = ByteArray(4)
        val read = file.inputStream().use { it.read(head) }
        if (read != 4 || !head.contentEquals(byteArrayOf(0x50, 0x4B, 0x03, 0x04))) {
            throw InvalidApkException("Это не APK: неверная сигнатура файла")
        }
        val hasManifest = runCatching { ZipFile(file).use { it.getEntry("AndroidManifest.xml") != null } }.getOrDefault(false)
        if (!hasManifest) throw InvalidApkException("Внутри нет AndroidManifest.xml")

        val pm = context.packageManager
        val info = pm.getPackageArchiveInfo(
            file.absolutePath,
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES,
        ) ?: throw InvalidApkException("Android не смог разобрать APK")

        val cert = info.signingInfo?.apkContentsSigners?.firstOrNull() ?: info.signatures?.firstOrNull()
            ?: throw InvalidApkException("APK не подписан")

        val appInfo = info.applicationInfo
        appInfo?.sourceDir = file.absolutePath
        appInfo?.publicSourceDir = file.absolutePath
        return ApkInfo(
            packageName = info.packageName,
            versionName = info.versionName ?: info.longVersionCode.toString(),
            versionCode = info.longVersionCode,
            label = appInfo?.let { pm.getApplicationLabel(it).toString() } ?: info.packageName,
            certSha256 = hex(MessageDigest.getInstance("SHA-256").digest(cert.toByteArray())),
            sha256 = sha256(file),
        )
    }

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return hex(md.digest())
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
}
