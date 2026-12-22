package com.tomatik.blissstore.data

import android.content.Context
import android.content.SharedPreferences
import com.tomatik.blissstore.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

class ApiException(val code: Int, message: String) : Exception(message)

/**
 * Тонкий клиент Supabase (Auth, PostgREST, Storage) поверх OkHttp.
 * Работает и с anon JWT, и с sb_publishable_ ключом: ключ идёт в заголовке apikey,
 * а Authorization несёт только токен пользователя (или anon JWT для гостя).
 */
object Api {
    private val base = BuildConfig.SUPABASE_URL.trimEnd('/')
    private const val KEY = BuildConfig.SUPABASE_KEY
    private val JSON_TYPE = "application/json".toMediaType()
    val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    private lateinit var store: SharedPreferences
    private val _session = MutableStateFlow<Session?>(null)
    val session: StateFlow<Session?> = _session
    private val refreshLock = Mutex()

    fun init(context: Context) {
        store = context.getSharedPreferences("session", Context.MODE_PRIVATE)
        _session.value = store.getString("s", null)?.let { runCatching { json.decodeFromString<Session>(it) }.getOrNull() }
    }

    private fun saveSession(s: Session?) {
        _session.value = s
        store.edit().apply { if (s == null) remove("s") else putString("s", json.encodeToString(s)) }.apply()
    }

    // ---------- низкий уровень ----------
    private fun request(url: String, token: String?): Request.Builder {
        val b = Request.Builder().url(url).header("apikey", KEY)
        val bearer = token ?: KEY.takeIf { it.startsWith("ey") }
        if (bearer != null) b.header("Authorization", "Bearer $bearer")
        return b
    }

    private fun execute(r: Request): String = http.newCall(r).execute().use { resp ->
        val body = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
            val msg = runCatching {
                val o = json.parseToJsonElement(body).jsonObject
                listOf("message", "msg", "error_description", "error")
                    .firstNotNullOfOrNull { (o[it] as? JsonPrimitive)?.contentOrNull }
            }.getOrNull()
            throw ApiException(resp.code, msg ?: "Ошибка сервера ${resp.code}")
        }
        body
    }

    private suspend fun token(): String? {
        val s = _session.value ?: return null
        if (s.expiresAt - 60 > System.currentTimeMillis() / 1000) return s.accessToken
        return refreshLock.withLock {
            val cur = _session.value ?: return@withLock null
            if (cur.expiresAt - 60 > System.currentTimeMillis() / 1000) return@withLock cur.accessToken
            try {
                val body = buildJsonObject { put("refresh_token", cur.refreshToken) }
                val fresh = parseSession(authPost("token?grant_type=refresh_token", body))
                saveSession(fresh)
                fresh?.accessToken
            } catch (e: ApiException) {
                if (e.code in 400..403) { saveSession(null); null } else throw e
            }
        }
    }

    private suspend fun call(build: (String?) -> Request): String = withContext(Dispatchers.IO) {
        execute(build(token()))
    }

    // ---------- Auth ----------
    private fun authPost(path: String, body: JsonObject): JsonObject {
        val r = request("$base/auth/v1/$path", null).post(body.toString().toRequestBody(JSON_TYPE)).build()
        return json.parseToJsonElement(execute(r)).jsonObject
    }

    private fun parseSession(o: JsonObject): Session? {
        val access = o["access_token"]?.jsonPrimitive?.contentOrNull ?: return null
        val user = o.getValue("user").jsonObject
        return Session(
            access,
            o.getValue("refresh_token").jsonPrimitive.content,
            System.currentTimeMillis() / 1000 + o.getValue("expires_in").jsonPrimitive.long,
            user.getValue("id").jsonPrimitive.content,
            user["email"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        )
    }

    suspend fun signIn(email: String, password: String) = withContext(Dispatchers.IO) {
        val body = buildJsonObject { put("email", email); put("password", password) }
        saveSession(parseSession(authPost("token?grant_type=password", body)))
    }

    /** false = нужно подтвердить почту по письму */
    suspend fun signUp(email: String, password: String, name: String): Boolean = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("email", email); put("password", password)
            putJsonObject("data") { put("display_name", name) }
        }
        val s = parseSession(authPost("signup", body))
        if (s != null) saveSession(s)
        s != null
    }

    suspend fun signOut() = withContext(Dispatchers.IO) {
        _session.value?.let { s ->
            runCatching { execute(request("$base/auth/v1/logout?scope=local", s.accessToken).post("".toRequestBody()).build()) }
        }
        saveSession(null)
    }

    // ---------- PostgREST ----------
    private suspend fun select(table: String, vararg query: Pair<String, String>): String {
        val url = "$base/rest/v1/$table".toHttpUrl().newBuilder()
        url.addQueryParameter("select", "*")
        query.forEach { url.addQueryParameter(it.first, it.second) }
        return call { request(url.build().toString(), it).get().build() }
    }

    private suspend inline fun <reified T> list(table: String, vararg query: Pair<String, String>): List<T> =
        json.decodeFromString(select(table, *query))

    private suspend fun rpc(fn: String, args: JsonObject = JsonObject(emptyMap())): String = call {
        request("$base/rest/v1/rpc/$fn", it).post(args.toString().toRequestBody(JSON_TYPE)).build()
    }

    suspend fun catalog(order: String = "created_at.desc"): List<StoreApp> =
        list("bs_apps_catalog", "status" to "eq.approved", "order" to order, "limit" to "100")

    suspend fun search(q: String): List<StoreApp> {
        val clean = q.replace(Regex("[*%_\\\\]"), "").trim()
        if (clean.isEmpty()) return emptyList()
        return list("bs_apps_catalog", "status" to "eq.approved", "name" to "ilike.*$clean*", "order" to "downloads.desc", "limit" to "30")
    }

    suspend fun app(id: String): StoreApp? = list<StoreApp>("bs_apps_catalog", "id" to "eq.$id").firstOrNull()
    suspend fun companyApps(companyId: String): List<StoreApp> =
        list("bs_apps_catalog", "company_id" to "eq.$companyId", "order" to "created_at.desc")
    suspend fun pendingApps(): List<StoreApp> = list("bs_apps_catalog", "status" to "eq.pending", "order" to "updated_at.asc")

    suspend fun myCompanies(): List<Company> {
        val uid = _session.value?.userId ?: return emptyList()
        return list("bs_companies", "owner_id" to "eq.$uid", "order" to "created_at.asc")
    }
    suspend fun allCompanies(): List<Company> = list("bs_companies", "order" to "name.asc")

    suspend fun saveCompany(id: String?, name: String, description: String, logoPath: String?): Company {
        val body = buildJsonObject {
            put("name", name.trim()); put("description", description.trim()); put("logo_path", logoPath)
        }.toString()
        val text = call {
            val url = "$base/rest/v1/bs_companies" + if (id != null) "?id=eq.$id" else ""
            val b = request(url, it).header("Prefer", "return=representation")
            val rb = body.toRequestBody(JSON_TYPE)
            (if (id == null) b.post(rb) else b.patch(rb)).build()
        }
        return json.decodeFromString<List<Company>>(text).first()
    }

    suspend fun profile(): Profile? {
        val uid = _session.value?.userId ?: return null
        return list<Profile>("bs_profiles", "id" to "eq.$uid").firstOrNull()
    }

    suspend fun permissions(): Permissions =
        if (_session.value == null) Permissions() else json.decodeFromString(rpc("bs_my_permissions"))

    suspend fun submitApp(
        id: String?, companyId: String, name: String, packageName: String, shortDesc: String, description: String,
        category: String, iconPath: String?, apkPath: String?, apkUrl: String?, apkSize: Long, versionName: String,
        versionCode: Long, sha256: String, certSha256: String,
    ) {
        rpc("bs_submit_app", buildJsonObject {
            put("p_id", id); put("p_company", companyId); put("p_name", name); put("p_package", packageName)
            put("p_short", shortDesc); put("p_description", description); put("p_category", category)
            put("p_icon_path", iconPath); put("p_apk_path", apkPath); put("p_apk_url", apkUrl)
            put("p_apk_size", apkSize); put("p_version_name", versionName)
            put("p_version_code", versionCode); put("p_sha256", sha256); put("p_cert_sha256", certSha256)
        })
    }

    suspend fun moderate(app: StoreApp, approve: Boolean, reason: String) {
        rpc("bs_moderate_app", buildJsonObject {
            put("p_app", app.id); put("p_approve", approve); put("p_reason", reason); put("p_apk_path", app.apkPath ?: app.apkUrl)
        })
    }

    suspend fun deleteApp(id: String, reason: String) {
        val res = json.parseToJsonElement(rpc("bs_delete_app", buildJsonObject { put("p_app", id); put("p_reason", reason) })).jsonObject
        res["apk_path"]?.jsonPrimitive?.contentOrNull?.let { runCatching { removeFile("bs-apk-files", it) } }
        res["icon_path"]?.jsonPrimitive?.contentOrNull?.let { runCatching { removeFile("bs-app-icons", it) } }
    }

    suspend fun rate(appId: String, stars: Int) { rpc("bs_rate_app", buildJsonObject { put("p_app", appId); put("p_stars", stars) }) }
    suspend fun registerDownload(appId: String) { rpc("bs_register_download", buildJsonObject { put("p_app", appId) }) }

    suspend fun verificationRequests(): List<VerificationRequest> = list("bs_verification_requests", "order" to "created_at.desc")
    suspend fun submitVerification(companyId: String, message: String) {
        rpc("bs_submit_verification", buildJsonObject { put("p_company", companyId); put("p_message", message) })
    }
    suspend fun reviewVerification(requestId: String, approve: Boolean, note: String) {
        rpc("bs_review_verification", buildJsonObject { put("p_request", requestId); put("p_approve", approve); put("p_note", note) })
    }
    suspend fun setVerified(companyId: String, value: Boolean) {
        rpc("bs_set_verified", buildJsonObject { put("p_company", companyId); put("p_verified", value) })
    }
    suspend fun setModerator(companyId: String, value: Boolean) {
        rpc("bs_set_moderator", buildJsonObject { put("p_company", companyId); put("p_enabled", value) })
    }
    suspend fun moderators(): Set<String> = list<ModeratorRow>("bs_company_moderators").map { it.companyId }.toSet()
    suspend fun logs(): List<LogEntry> = list("bs_moderation_logs", "order" to "id.desc", "limit" to "50")

    // ---------- Storage ----------
    fun iconUrl(path: String?): String? = path?.let { "$base/storage/v1/object/public/bs-app-icons/$it" }

    suspend fun upload(bucket: String, path: String, body: RequestBody) {
        call { request("$base/storage/v1/object/$bucket/$path", it).header("x-upsert", "false").post(body).build() }
    }

    suspend fun removeFile(bucket: String, path: String) {
        call { request("$base/storage/v1/object/$bucket/$path", it).delete().build() }
    }

    /** Проверяет, что внешняя ссылка публична и ведёт на файл нужного размера */
    suspend fun checkExternal(url: String, expectedSize: Long) = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("Range", "bytes=0-0").build()
        http.newCall(request).execute().use { resp ->
            if (resp.code != 200 && resp.code != 206) {
                throw ApiException(resp.code, "Ссылка недоступна (HTTP ${resp.code}). Файл должен быть публичным")
            }
            val total = resp.header("Content-Range")?.substringAfter('/')?.toLongOrNull()
                ?: resp.header("Content-Length")?.toLongOrNull()
            if (total != null && total != expectedSize) {
                throw ApiException(0, "Размер файла по ссылке ($total) не совпадает с выбранным APK ($expectedSize)")
            }
        }
    }

    suspend fun signedApkUrl(path: String): String {
        val text = call {
            request("$base/storage/v1/object/sign/bs-apk-files/$path", it)
                .post("""{"expiresIn":3600}""".toRequestBody(JSON_TYPE)).build()
        }
        val signed = json.parseToJsonElement(text).jsonObject["signedURL"]?.jsonPrimitive?.contentOrNull
            ?: throw IOException("Нет ссылки на файл")
        return "$base/storage/v1$signed"
    }
}
