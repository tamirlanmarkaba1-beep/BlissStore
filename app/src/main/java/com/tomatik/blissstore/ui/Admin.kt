package com.tomatik.blissstore.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.*
import androidx.navigation.NavController
import com.tomatik.blissstore.data.*

private class RequestsData(
    val perms: Permissions,
    val mine: List<Company>,
    val names: Map<String, String>,
    val requests: List<VerificationRequest>,
    val pending: List<StoreApp>,
)

private fun statusText(s: String) = when (s) { "pending" -> "на рассмотрении"; "approved" -> "одобрена"; else -> "отклонена" }

@Composable
private fun Plate(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp)
            .clip(groupShape(0, 1)).background(CardGray).padding(18.dp),
        content = content,
    )
}

@Composable
fun RequestsScreen(nav: NavController) {
    val load = rememberLoad {
        val perms = Api.permissions()
        RequestsData(
            perms, Api.myCompanies(), Api.allCompanies().associate { it.id to it.name },
            Api.verificationRequests(), if (perms.isModerator) Api.pendingApps() else emptyList(),
        )
    }
    val action = rememberAction()
    var message by remember { mutableStateOf<String?>(null) } // id компании, для которой пишем заявку

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp)) {
        item {
            Header { Text("Заявки", style = MaterialTheme.typography.headlineSmall) }
            LoaderStatus(load)
            action.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
        }
        val d = load.data ?: return@LazyColumn
        val mineIds = d.mine.map { it.id }.toSet()

        item {
            SectionTitle("мои компании")
            if (d.mine.isEmpty()) Plate {
                Text("Сначала создайте компанию")
                PillButton("создать") { nav.navigate("company/new") }
            }
        }
        items(d.mine) { c ->
            val last = d.requests.firstOrNull { it.companyId == c.id }
            Plate {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(c.name, style = MaterialTheme.typography.titleMedium)
                    if (c.verified) { Spacer(Modifier.width(6.dp)); VerifiedMark() }
                }
                if (last != null) {
                    Text("заявка ${statusText(last.status)}", color = TextDim)
                    last.reviewNote?.takeIf { it.isNotBlank() }?.let { Text(it, color = TextDim) }
                }
                if (!c.verified && last?.status != "pending") PillButton("подать заявку на галочку") { message = c.id }
            }
        }

        if (d.perms.isModerator) {
            val queue = d.requests.filter { it.status == "pending" }
            item { SectionTitle("на галочку: ${queue.size}") }
            items(queue) { r ->
                Plate {
                    Text(d.names[r.companyId] ?: r.companyId, style = MaterialTheme.typography.titleMedium)
                    Text(r.message.ifBlank { "без комментария" }, color = TextDim)
                    if (d.perms.isOwner) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PillButton("выдать", enabled = !action.busy) {
                            action.go { Api.reviewVerification(r.id, true, ""); load.reload() }
                        }
                        PillButton("отклонить", enabled = !action.busy, color = HeaderGray) {
                            action.go { Api.reviewVerification(r.id, false, ""); load.reload() }
                        }
                    } else Text("Решение принимает tomatik Ltd.", color = TextDim)
                }
            }
            val queueApps = d.pending.filter { d.perms.isOwner || it.companyId !in mineIds }
            item { SectionTitle("приложения: ${queueApps.size}") }
            itemsIndexed(queueApps) { i, a -> AppCard(a, i, queueApps.size) { nav.navigate("app/${a.id}") } }
        }
    }
    message?.let { companyId ->
        TextPrompt("Заявка на галочку", "расскажите о компании", true, { message = null }) { text ->
            message = null
            action.go { Api.submitVerification(companyId, text); load.reload() }
        }
    }
}

/** Только для tomatik Ltd.; сервер проверяет роль в каждом вызове */
@Composable
fun AdminScreen() {
    val load = rememberLoad { Triple(Api.allCompanies(), Api.moderators(), Api.logs()) }
    val action = rememberAction()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp)) {
        item {
            Header { Text("Панель tomatik Ltd.", style = MaterialTheme.typography.headlineSmall) }
            LoaderStatus(load)
            action.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
        }
        val (companies, mods, logs) = load.data ?: return@LazyColumn
        item { SectionTitle("компании") }
        items(companies.filter { !it.isOwnerCompany }, key = { it.id }) { c ->
            Plate {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(c.name, style = MaterialTheme.typography.titleMedium)
                    if (c.verified) { Spacer(Modifier.width(6.dp)); VerifiedMark() }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("модератор", Modifier.weight(1f))
                    Switch(c.id in mods, { on -> action.go { Api.setModerator(c.id, on); load.reload() } }, enabled = !action.busy)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("галочка", Modifier.weight(1f))
                    Switch(c.verified, { on -> action.go { Api.setVerified(c.id, on); load.reload() } }, enabled = !action.busy)
                }
            }
        }
        item { SectionTitle("журнал модерации") }
        items(logs, key = { it.id }) { l ->
            Text(
                "${l.createdAt.take(16).replace('T', ' ')} UTC · ${l.action} · ${l.targetType}",
                color = TextDim, modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
            )
        }
    }
}
