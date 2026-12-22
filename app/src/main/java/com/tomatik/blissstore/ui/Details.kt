package com.tomatik.blissstore.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.NavController
import com.tomatik.blissstore.data.*
import com.tomatik.blissstore.download.DlState
import com.tomatik.blissstore.download.Downloads

fun openUnknownSources(c: Context) = c.startActivity(
    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")),
)

private fun installedVersion(c: Context, pkg: String): Long? =
    runCatching { c.packageManager.getPackageInfo(pkg, 0).longVersionCode }.getOrNull()

@Composable
fun DetailsScreen(nav: NavController, id: String) {
    val load = rememberLoad(id) {
        Triple(Api.app(id) ?: error("Приложение не найдено"), Api.permissions(), Api.myCompanies())
    }
    val action = rememberAction()
    var reject by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        val data = load.data
        if (data == null) {
            Header {}
            LoaderStatus(load)
            return@Column
        }
        val (app, perms, companies) = data
        val mine = companies.any { it.id == app.companyId }
        Header {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(app.iconPath, 96.dp)
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(app.name, style = MaterialTheme.typography.headlineSmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(app.companyName)
                        if (app.companyVerified) { Spacer(Modifier.width(4.dp)); VerifiedMark() }
                    }
                    Spacer(Modifier.height(6.dp))
                    RatingBadge(app.rating)
                }
            }
        }
        Column(Modifier.padding(20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("${formatSize(app.apkSize)} · версия ${app.versionName} · ${app.category} · загрузок: ${app.downloads}", color = TextDim)
            if (app.status != "approved") {
                Text(
                    if (app.status == "pending") "На модерации" else "Отклонено: ${app.rejectReason}",
                    color = MaterialTheme.colorScheme.error,
                )
            }
            DownloadPanel(app)
            Text(app.shortDesc, style = MaterialTheme.typography.titleMedium)
            Text(app.description)

            if (app.status == "approved" && !mine) {
                Text("ваша оценка", color = TextDim)
                var stars by remember { mutableIntStateOf(0) }
                Row {
                    (1..5).forEach { n ->
                        IconButton({
                            if (Api.session.value == null) nav.navigate("auth")
                            else action.go { Api.rate(app.id, n); stars = n; load.reload() }
                        }) { Icon(if (n <= stars) Icons.Filled.Star else Icons.Filled.StarOutline, "$n", tint = BadgeBlue) }
                    }
                }
            }
            if (perms.isModerator && app.status == "pending" && (!mine || perms.isOwner)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillButton("одобрить", enabled = !action.busy) {
                        action.go { Api.moderate(app, true, ""); load.reload() }
                    }
                    PillButton("отклонить", color = CardGray, enabled = !action.busy) { reject = true }
                }
            }
            if (mine) PillButton("изменить / обновить") { nav.navigate("publish/${app.companyId}/${app.id}") }
            if (mine || perms.isOwner) TextButton({ delete = true }) {
                Text("удалить приложение", color = MaterialTheme.colorScheme.error)
            }
            action.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        if (reject) TextPrompt("Отклонить", "причина", true, { reject = false }) { reason ->
            reject = false
            action.go { Api.moderate(app, false, reason); load.reload() }
        }
        if (delete) TextPrompt("Удалить «${app.name}»?", "причина", !mine, { delete = false }) { reason ->
            delete = false
            action.go { Api.deleteApp(app.id, reason); Downloads.cancel(app.id); nav.popBackStack() }
        }
    }
}

@Composable
private fun DownloadPanel(app: StoreApp) {
    val context = LocalContext.current
    val states by Downloads.states.collectAsState()
    var canInstall by remember { mutableStateOf(context.packageManager.canRequestPackageInstalls()) }
    var installed by remember { mutableStateOf(installedVersion(context, app.packageName)) }
    var askPermission by remember { mutableStateOf(false) }
    val state = states[app.id]
    LifecycleResumeEffect(state) {
        canInstall = context.packageManager.canRequestPackageInstalls()
        installed = installedVersion(context, app.packageName)
        onPauseOrDispose {}
    }
    fun guard(block: () -> Unit) = if (canInstall) block() else askPermission = true

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (state) {
            null -> {
                val v = installed
                if (v != null && v >= app.versionCode) {
                    PillButton("открыть", Modifier.fillMaxWidth()) {
                        context.packageManager.getLaunchIntentForPackage(app.packageName)?.let { context.startActivity(it) }
                    }
                } else {
                    PillButton(if (v == null) "установить" else "обновить", Modifier.fillMaxWidth()) {
                        guard { Downloads.start(app) }
                    }
                }
            }
            is DlState.Queued -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(state.note, color = TextDim)
                Controls("пауза", { Downloads.pause(app.id) }, app.id)
            }
            is DlState.Running -> {
                LinearProgressIndicator(progress = { state.done.toFloat() / state.total }, modifier = Modifier.fillMaxWidth())
                Text("${state.done * 100 / state.total}% · ${formatSize(state.done)} из ${formatSize(state.total)} · ${formatSize(state.speed)}/с")
                Controls("пауза", { Downloads.pause(app.id) }, app.id)
            }
            is DlState.Paused -> {
                LinearProgressIndicator(progress = { state.done.toFloat() / state.total }, modifier = Modifier.fillMaxWidth())
                Text("пауза · ${state.done * 100 / state.total}%", color = TextDim)
                Controls("продолжить", { Downloads.resume(app.id) }, app.id)
            }
            DlState.Verifying -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("проверяем файл", color = TextDim)
            }
            DlState.Ready -> Controls("установить", { guard { Downloads.install(app.id) } }, app.id)
            DlState.Installing -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Controls("открыть установщик", { Downloads.install(app.id) }, app.id)
            }
            is DlState.Failed -> {
                Text(state.message, color = MaterialTheme.colorScheme.error)
                Controls("повторить", { guard { Downloads.start(app) } }, app.id)
            }
        }
    }
    if (askPermission) AlertDialog(
        onDismissRequest = { askPermission = false },
        title = { Text("Разрешите установку") },
        text = { Text("Чтобы BlissStore мог устанавливать приложения, включите «Разрешить из этого источника», вернитесь и нажмите кнопку ещё раз.") },
        confirmButton = { TextButton({ askPermission = false; openUnknownSources(context) }) { Text("открыть настройки") } },
        dismissButton = { TextButton({ askPermission = false }) { Text("позже") } },
    )
}

@Composable
private fun Controls(primary: String, onPrimary: () -> Unit, id: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton(primary, Modifier.weight(1f), onClick = onPrimary)
        PillButton("отмена", color = CardGray) { Downloads.cancel(id) }
    }
}
