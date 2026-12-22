package com.tomatik.blissstore.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.navigation.NavHostController
import androidx.navigation.compose.*
import com.tomatik.blissstore.data.Prefs

/** Компания, выбранная на вкладке DEV (кнопка «создать» добавляет приложение в неё) */
object DevSelection {
    var companyId by mutableStateOf<String?>(null)
    var canPublish by mutableStateOf(false)
}

private val TABS = listOf("home", "search", "dev", "settings")

@Composable
fun BlissRoot() {
    val nav = rememberNavController()
    val start = remember { if (Prefs.onboarded) "home" else "onboarding" }
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        NavHost(nav, startDestination = start) {
            composable("onboarding") {
                OnboardingScreen {
                    Prefs.onboarded = true
                    nav.navigate("home") { popUpTo("onboarding") { inclusive = true } }
                }
            }
            composable("home") { HomeScreen(nav) }
            composable("search") { SearchScreen(nav) }
            composable("dev") { DevScreen(nav) }
            composable("settings") { SettingsScreen(nav) }
            composable("auth") { AuthScreen { nav.popBackStack() } }
            composable("app/{id}") { DetailsScreen(nav, it.arguments!!.getString("id")!!) }
            composable("company/{id}") {
                CompanyEditor(nav, it.arguments!!.getString("id")!!.takeIf { v -> v != "new" })
            }
            composable("publish/{company}/{id}") {
                AppEditor(nav, it.arguments!!.getString("company")!!, it.arguments!!.getString("id")!!.takeIf { v -> v != "new" })
            }
            composable("requests") { RequestsScreen(nav) }
            composable("admin") { AdminScreen() }
        }
        if (route in TABS) NavCapsule(nav, route!!, Modifier.align(Alignment.BottomCenter))
    }
}

private fun NavHostController.tab(route: String) = navigate(route) {
    popUpTo("home") { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@Composable
private fun NavCapsule(nav: NavHostController, current: String, modifier: Modifier) {
    Row(
        modifier.navigationBarsPadding().padding(bottom = 16.dp)
            .clip(CircleShape).background(NavBg).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TABS.forEach { tab ->
            val selected = tab == current
            val label = when (tab) { "home" -> "главная"; "search" -> "искать"; "dev" -> "создать"; else -> "настройки" }
            Row(
                Modifier.clip(CircleShape)
                    .background(if (selected) NavSelected else Color.Transparent)
                    .clickable {
                        if (tab == "dev" && selected) {
                            val c = DevSelection.companyId
                            if (c == null) nav.navigate("company/new")
                            else if (DevSelection.canPublish) nav.navigate("publish/$c/new")
                        } else if (!selected) nav.tab(tab)
                    }
                    .padding(horizontal = if (selected) 24.dp else 12.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when (tab) {
                    "home" -> Icon(Icons.Filled.Home, label, tint = Color.White)
                    "search" -> Icon(Icons.Filled.Search, label, tint = Color.White)
                    "settings" -> Icon(Icons.Filled.Settings, label, tint = Color.White)
                    else -> Box(Modifier.clip(RoundedCornerShape(4.dp)).background(Color.White).padding(horizontal = 3.dp)) {
                        Text("DEV", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (selected) {
                    Spacer(Modifier.width(14.dp))
                    Text(label, color = Color.White, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}
