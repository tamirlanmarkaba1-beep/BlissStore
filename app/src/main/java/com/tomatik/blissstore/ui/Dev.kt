package com.tomatik.blissstore.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import androidx.navigation.NavController
import com.tomatik.blissstore.apk.ApkInfo
import com.tomatik.blissstore.apk.ApkValidator
import com.tomatik.blissstore.apk.InvalidApkException
import com.tomatik.blissstore.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.UUID

private const val MAX_APK = 1024L * 1024 * 1024
private const val DIRECT_LIMIT = 45L * 1024 * 1024 // больше этого размера файл выкладывается по ссылке
private const val MAX_ICON = 2 * 1024 * 1024

@Composable
fun DevScreen(nav: NavController) {
    val session by Api.session.collectAsState()
    if (session == null) {
        Column(Modifier.fillMaxSize()) {
            Header { Text("Для разработчиков", style = MaterialTheme.typography.headlineSmall) }
            Column(Modifier.padding(24.dp)) {
                Text("Войдите, чтобы создать компанию. Это бесплатно.")
                PillButton("войти") { nav.navigate("auth") }
            }
        }
        return
    }
    val companies = rememberLoad(session?.userId) { Api.myCompanies() }
    val list = companies.data.orEmpty()
    val company = list.firstOrNull { it.id == DevSelection.companyId } ?: list.firstOrNull()
    LaunchedEffect(companies.data) {
        if (companies.data != null) { DevSelection.companyId = company?.id; DevSelection.canPublish = company?.isOwnerCompany == true }
    }
    val apps = rememberLoad(company?.id) { company?.let { Api.companyApps(it.id) } ?: emptyList() }

    Column(Modifier.fillMaxSize()) {
        Header {
            if (company == null) {
                Text("Компании пока нет", style = MaterialTheme.typography.headlineSmall)
            } else Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(company.logoPath, 100.dp, Color.Red)
                Spacer(Modifier.width(16.dp))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(company.name, style = MaterialTheme.typography.headlineSmall)
                        if (company.verified) { Spacer(Modifier.width(6.dp)); VerifiedMark() }
                    }
                    PillButton("изменить") { nav.navigate("company/${company.id}") }
                }
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 12.dp, bottom = 130.dp)) {
            item {
                if (company != null && !company.isOwnerCompany) Text(
                    "Публиковать приложения может только tomatik Ltd.", color = TextDim,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
                if (company != null && company.isOwnerCompany) PillButton(
                    "+ создать приложение",
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                ) { nav.navigate("publish/${company.id}/new") }
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (list.size > 1) list.forEach { c -> Chip(c.name, c.id == company?.id) { DevSelection.companyId = c.id } }
                    if (companies.data != null) Chip("+ компания", false) { nav.navigate("company/new") }
                }
                LoaderStatus(companies)
                LoaderStatus(apps)
            }
            val items = apps.data.orEmpty()
            if (company != null && company.isOwnerCompany && items.isEmpty() && !apps.loading) item {
                Text(
                    "Приложений пока нет. Нажмите «создать приложение», выберите APK, и после проверки модератором оно появится в магазине.",
                    color = TextDim, modifier = Modifier.padding(24.dp),
                )
            }
            itemsIndexed(items, key = { _, a -> a.id }) { i, a ->
                AppCard(a, i, items.size) { nav.navigate("app/${a.id}") }
                if (a.status != "approved") Text(
                    if (a.status == "pending") "на модерации" else "отклонено: ${a.rejectReason}",
                    color = TextDim, modifier = Modifier.padding(horizontal = 28.dp),
                )
            }
        }
    }
}

private fun displayName(c: Context, uri: Uri): String =
    c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } ?: uri.lastPathSegment.orEmpty()

/** Возвращает путь в бакете bs-app-icons */
private suspend fun uploadIcon(c: Context, companyId: String, uri: Uri): String {
    val mime = c.contentResolver.getType(uri)
    val ext = when (mime) {
        "image/png" -> "png"
        "image/jpeg" -> "jpg"
        "image/webp" -> "webp"
        else -> error("Иконка должна быть PNG, JPG или WEBP")
    }
    val bytes = withContext(Dispatchers.IO) { c.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }
    require(bytes.size <= MAX_ICON) { "Иконка больше 2 МБ" }
    val path = "$companyId/${UUID.randomUUID()}.$ext"
    Api.upload("bs-app-icons", path, bytes.toRequestBody(mime!!.toMediaType()))
    return path
}

@Composable
private fun rememberImagePicker(onPick: (Uri) -> Unit) =
    rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { if (it != null) onPick(it) }

@Composable
private fun Field(value: String, label: String, max: Int, lines: Int = 1, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, { onChange(it.take(max)) }, Modifier.fillMaxWidth(),
        label = { Text(label) }, singleLine = lines == 1, minLines = lines,
    )
}

@Composable
fun CompanyEditor(nav: NavController, id: String?) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("") }
    var about by remember { mutableStateOf("") }
    var logo by remember { mutableStateOf<String?>(null) }
    var newLogo by remember { mutableStateOf<Uri?>(null) }
    val old = rememberLoad(id) {
        id?.let { Api.myCompanies().first { c -> c.id == it } }?.also { name = it.name; about = it.description; logo = it.logoPath }
    }
    val action = rememberAction()
    val pick = rememberImagePicker { newLogo = it }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header { Text(if (id == null) "Новая компания" else "Изменить компанию", style = MaterialTheme.typography.headlineSmall) }
        Column(Modifier.padding(20.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LoaderStatus(old)
            Field(name, "название", 40) { name = it }
            Field(about, "описание", 500, 3) { about = it }
            if (id != null) {
                if (old.data?.verified == true) Text("Смена названия снимет галочку", color = TextDim)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(logo, 64.dp, Color.Red)
                    TextButton({ pick.launch("image/*") }) { Text(if (newLogo == null) "выбрать логотип" else "логотип выбран") }
                }
            } else Text("Создание бесплатное. Логотип можно добавить после создания.", color = TextDim)
            PillButton(if (action.busy) "сохраняем…" else "сохранить", Modifier.fillMaxWidth(), name.trim().length >= 2 && !action.busy) {
                action.go {
                    val path = newLogo?.let { uploadIcon(context, id!!, it) } ?: logo
                    val saved = Api.saveCompany(id, name, about, path)
                    DevSelection.companyId = saved.id
                    nav.popBackStack()
                }
            }
            action.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

/** Копирует выбранный файл во временный и проверяет, что это настоящий APK */
private suspend fun importApk(c: Context, uri: Uri): Pair<File, ApkInfo> = withContext(Dispatchers.IO) {
    ApkValidator.checkNameAndMime(displayName(c, uri), c.contentResolver.getType(uri))
    val file = File(c.cacheDir, "upload.apk")
    c.contentResolver.openInputStream(uri)!!.use { input ->
        file.outputStream().use { out ->
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > MAX_APK) throw InvalidApkException("APK больше 1 ГБ")
                out.write(buf, 0, n)
            }
        }
    }
    file to ApkValidator.validate(c, file)
}

@Composable
fun AppEditor(nav: NavController, companyId: String, id: String?) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("") }
    var short by remember { mutableStateOf("") }
    var about by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(CATEGORIES.last()) }
    var icon by remember { mutableStateOf<Uri?>(null) }
    var apk by remember { mutableStateOf<Pair<File, ApkInfo>?>(null) }
    var apkUrl by remember { mutableStateOf("") }
    val old = rememberLoad(id) {
        id?.let { Api.app(it) }?.also { name = it.name; short = it.shortDesc; about = it.description; category = it.category }
    }
    val importing = rememberAction()
    val action = rememberAction()
    val pickIcon = rememberImagePicker { icon = it }
    val pickApk = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importing.go {
            apk = null
            val result = importApk(context, uri)
            apk = result
            if (name.isBlank()) name = result.second.label.take(50)
        }
    }
    BackHandler(action.busy) {} // не даём уйти посреди отправки

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header { Text(if (id == null) "Новое приложение" else "Обновить приложение", style = MaterialTheme.typography.headlineSmall) }
        Column(Modifier.padding(20.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LoaderStatus(old)
            PillButton(if (importing.busy) "проверяем…" else "выбрать APK", enabled = !importing.busy && !action.busy) {
                pickApk.launch(arrayOf(ApkValidator.MIME, "application/octet-stream"))
            }
            apk?.let { (file, i) -> Text("${i.packageName} · ${i.versionName} (${i.versionCode}) · ${formatSize(file.length())}", color = TextDim) }
            importing.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Field(apkUrl, "ссылка на APK (обязательно, если файл больше 45 МБ)", 500) { apkUrl = it.trim() }
            Text(
                "Выложите APK в GitHub Releases и вставьте прямую ссылку на файл .apk. " +
                    "Подпись и контрольная сумма проверяются при скачивании.",
                color = TextDim, style = MaterialTheme.typography.bodySmall,
            )
            TextButton({ pickIcon.launch("image/*") }) { Text(if (icon == null) "выбрать иконку" else "иконка выбрана") }
            Field(name, "название", 50) { name = it }
            Field(short, "краткое описание", 80) { short = it }
            Field(about, "полное описание", 4000, 4) { about = it }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CATEGORIES.forEach { c -> Chip(c, c == category) { category = c } }
            }
            val ready = name.isNotBlank() && short.isNotBlank() && (apk != null || old.data != null) && !action.busy && !importing.busy
            PillButton(if (action.busy) "отправляем, не закрывайте…" else "отправить", Modifier.fillMaxWidth(), ready) {
                action.go {
                    val prev = old.data
                    val picked = apk
                    if (prev != null && picked != null) {
                        require(picked.second.packageName == prev.packageName) { "Пакет должен быть ${prev.packageName}" }
                        require(picked.second.versionCode > prev.versionCode) { "versionCode должен быть больше ${prev.versionCode}" }
                    }
                    val link = apkUrl.trim()
                    if (picked != null) {
                        if (link.isEmpty()) {
                            check(picked.first.length() <= DIRECT_LIMIT) { "Файл больше 45 МБ: вставьте ссылку на APK (GitHub Releases)" }
                        } else {
                            require(link.startsWith("https://")) { "Ссылка должна начинаться с https://" }
                            require(link.substringBefore('#').substringBefore('?').lowercase().endsWith(".apk")) {
                                "Ссылка должна вести на файл .apk"
                            }
                            Api.checkExternal(link, picked.first.length())
                        }
                    }
                    val uploaded = mutableListOf<Pair<String, String>>()
                    try {
                        val iconPath = icon?.let { uri -> uploadIcon(context, companyId, uri).also { uploaded += "bs-app-icons" to it } }
                            ?: prev?.iconPath
                        var apkPath = prev?.apkPath
                        var url = prev?.apkUrl
                        var size = prev?.apkSize ?: 0L
                        if (picked != null) {
                            size = picked.first.length()
                            if (link.isEmpty()) {
                                url = null
                                apkPath = "$companyId/${UUID.randomUUID()}.apk".also {
                                    Api.upload("bs-apk-files", it, picked.first.asRequestBody(ApkValidator.MIME.toMediaType()))
                                    uploaded += "bs-apk-files" to it
                                }
                            } else {
                                apkPath = null
                                url = link
                            }
                        }
                        val info = picked?.second
                        Api.submitApp(
                            id, companyId, name.trim(), info?.packageName ?: prev!!.packageName, short.trim(), about.trim(),
                            category, iconPath, apkPath, url, size, info?.versionName ?: prev!!.versionName,
                            info?.versionCode ?: prev!!.versionCode, info?.sha256 ?: prev!!.sha256,
                            info?.certSha256 ?: prev!!.certSha256,
                        )
                    } catch (e: Exception) {
                        uploaded.forEach { runCatching { Api.removeFile(it.first, it.second) } }
                        throw e
                    }
                    // старые файлы больше не нужны
                    if (prev != null) {
                        if (picked != null) prev.apkPath?.let { runCatching { Api.removeFile("bs-apk-files", it) } }
                        if (icon != null) prev.iconPath?.let { runCatching { Api.removeFile("bs-app-icons", it) } }
                    }
                    picked?.first?.delete()
                    nav.popBackStack()
                }
            }
            action.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}
