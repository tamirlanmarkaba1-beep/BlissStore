package com.tomatik.blissstore.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.NavController
import com.tomatik.blissstore.R
import com.tomatik.blissstore.data.*
import com.tomatik.blissstore.download.Downloads
import com.tomatik.blissstore.install.Installers

private val Scallop = StarShape(12, 0.14f, true)
private val Pentagon = StarShape(5, 0f, false)
private val Flower = StarShape(8, 0.1f, true)

@Composable
fun SettingsScreen(nav: NavController) {
    val context = LocalContext.current
    val session by Api.session.collectAsState()
    val info = rememberLoad(session?.userId) { Api.profile() to Api.permissions() }
    val action = rememberAction()
    var canInstall by remember { mutableStateOf(context.packageManager.canRequestPackageInstalls()) }
    var cache by remember { mutableLongStateOf(Downloads.cacheSize()) }
    LifecycleResumeEffect(Unit) {
        canInstall = context.packageManager.canRequestPackageInstalls()
        cache = Downloads.cacheSize()
        onPauseOrDispose {}
    }
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        Prefs.notifications = it
    }
    val name = info.data?.first?.displayName?.ifBlank { null } ?: if (session == null) "Гость" else "…"
    val perms = info.data?.second ?: Permissions()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 130.dp)) {
        Header {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(96.dp).clip(CircleShape).background(Color(0xFFFF5B00)), Alignment.Center) {
                    Text(name.take(1).uppercase(), style = MaterialTheme.typography.displayMedium, color = Color.White)
                }
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(name, style = MaterialTheme.typography.titleLarge)
                    Text(session?.email ?: "вход не выполнен", color = TextDim)
                }
            }
        }
        SectionTitle("аккаунты")
        SettingRow(0, 3, Icons.Filled.AccountCircle, if (session == null) "войти" else "поменять аккаунт", Scallop, BtnBlue) {
            if (session == null) nav.navigate("auth")
            else action.go { Api.signOut(); DevSelection.companyId = null; nav.navigate("auth") }
        }
        SettingRow(1, 3, Icons.Filled.ShoppingBag, "подать заявку на галочку", Pentagon, Color(0xFF5468B8)) {
            nav.navigate(if (session == null) "auth" else "requests")
        }
        SettingRow(2, 3, Icons.Filled.Inbox, "заявки", Flower, Color(0xFF7585FF), if (perms.isModerator) "есть очередь модерации" else null) {
            nav.navigate(if (session == null) "auth" else "requests")
        }
        if (perms.isOwner) {
            SectionTitle("tomatik Ltd.")
            SettingRow(0, 1, Icons.Filled.AdminPanelSettings, "панель владельца", Scallop, Accent) { nav.navigate("admin") }
        }

        SectionTitle("загрузки")
        SettingRow(0, 5, Icons.Filled.Wifi, "только по Wi-Fi", Flower, BtnBlue, "для новых загрузок",
            { Switch(Prefs.wifiOnly, { Prefs.wifiOnly = it }) }) { Prefs.wifiOnly = !Prefs.wifiOnly }
        SettingRow(1, 5, Icons.Filled.InstallMobile, "запускать установщик после загрузки", Flower, BtnBlue, "когда BlissStore открыт",
            { Switch(Prefs.autoInstall, { Prefs.autoInstall = it }) }) { Prefs.autoInstall = !Prefs.autoInstall }
        val toggleNotifications: () -> Unit = {
            val needs = Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            if (!Prefs.notifications && needs) {
                notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                Prefs.notifications = !Prefs.notifications
            }
        }
        SettingRow(2, 5, Icons.Filled.Notifications, "уведомления о загрузке", Flower, BtnBlue, "о завершении и установке",
            { Switch(Prefs.notifications, { toggleNotifications() }) }) { toggleNotifications() }
        SettingRow(3, 5, Icons.Filled.DeleteSweep, "очистить кэш APK", Flower, BtnBlue, formatSize(cache)) {
            Downloads.clearCache(); cache = 0
        }
        SettingRow(
            4, 5, Icons.Filled.Security, "установка из неизвестных источников", Flower,
            if (canInstall) Color(0xFF1E8E5A) else Color(0xFFB3403A),
            if (Installers.isPrivileged(context)) "привилегированный режим" else if (canInstall) "разрешена" else "не разрешена, нажмите",
        ) { openUnknownSources(context) }
        action.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
    }
}

@Composable
fun AuthScreen(done: () -> Unit) {
    var register by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    val action = rememberAction()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header { Text(if (register) "Регистрация" else "Вход", style = MaterialTheme.typography.headlineMedium) }
        Column(Modifier.padding(20.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (register) OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth(), label = { Text("имя") }, singleLine = true)
            OutlinedTextField(
                email, { email = it.trim() }, Modifier.fillMaxWidth(), label = { Text("email") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            )
            OutlinedTextField(
                password, { password = it }, Modifier.fillMaxWidth(), label = { Text("пароль (от 6 символов)") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            PillButton(
                if (register) "создать аккаунт" else "войти", Modifier.fillMaxWidth(),
                email.contains('@') && password.length >= 6 && !action.busy,
            ) {
                action.go {
                    message = null
                    if (register) {
                        if (Api.signUp(email, password, name)) done()
                        else message = "Подтвердите почту по ссылке из письма, затем войдите."
                    } else {
                        Api.signIn(email, password); done()
                    }
                }
            }
            TextButton({ register = !register }) { Text(if (register) "уже есть аккаунт" else "зарегистрироваться") }
            message?.let { Text(it) }
            action.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
fun OnboardingScreen(done: () -> Unit) {
    val context = LocalContext.current
    var canInstall by remember { mutableStateOf(context.packageManager.canRequestPackageInstalls()) }
    LifecycleResumeEffect(Unit) {
        canInstall = context.packageManager.canRequestPackageInstalls()
        onPauseOrDispose {}
    }
    val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { Prefs.notifications = it }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Image(painterResource(R.drawable.logo), null, Modifier.size(180.dp).clip(RoundedCornerShape(40.dp)).background(HeaderGray).padding(16.dp))
        Text("BlissStore", style = MaterialTheme.typography.headlineLarge)
        Text("Чтобы устанавливать приложения, разрешите BlissStore установку из этого источника. Android всё равно спросит подтверждение перед установкой.")
        PillButton(if (canInstall) "установка разрешена ✓" else "разрешить установку", Modifier.fillMaxWidth(), !canInstall) {
            openUnknownSources(context)
        }
        if (Build.VERSION.SDK_INT >= 33) PillButton("разрешить уведомления", Modifier.fillMaxWidth(), color = CardGray) {
            notif.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        TextButton(done) { Text(if (canInstall) "продолжить" else "настроить позже") }
    }
}
