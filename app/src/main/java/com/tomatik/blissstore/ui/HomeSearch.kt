package com.tomatik.blissstore.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.*
import androidx.navigation.NavController
import com.tomatik.blissstore.R
import com.tomatik.blissstore.data.*
import kotlinx.coroutines.delay

private fun LazyListScope.appGroup(apps: List<StoreApp>, nav: NavController, prefix: String) {
    itemsIndexed(apps, key = { _, a -> prefix + a.id }) { i, app ->
        AppCard(app, i, apps.size) { nav.navigate("app/${app.id}") }
    }
}

@Composable
fun HomeScreen(nav: NavController) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var category by rememberSaveable { mutableStateOf(CATEGORIES.first()) }
    val load = rememberLoad { Api.catalog() }
    val apps = load.data.orEmpty()

    Column(Modifier.fillMaxSize()) {
        Header {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.logo), "BlissStore", Modifier.size(64.dp))
                Spacer(Modifier.width(14.dp))
                Text("BlissStore", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                IconButton(load.reload) { Icon(Icons.Filled.Refresh, "обновить") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("рекомендации", "лучшие", "категории").forEachIndexed { i, t ->
                    Chip(t, tab == i) { tab = i }
                }
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 130.dp)) {
            item { LoaderStatus(load) }
            if (!load.loading && load.error == null && apps.isEmpty()) {
                item { Text("Пока нет опубликованных приложений", color = TextDim, modifier = Modifier.padding(24.dp)) }
            }
            when (tab) {
                0 -> if (apps.isNotEmpty()) {
                    val liked = Prefs.likedCategories
                    val forYou = apps.sortedWith(
                        compareByDescending<StoreApp> { it.category in liked }.thenByDescending { it.downloads },
                    ).take(5)
                    item { SectionTitle("для вас") }
                    appGroup(forYou, nav, "you-")
                    item { SectionTitle("новинки") }
                    appGroup(apps.take(10), nav, "new-")
                }
                1 -> {
                    item { Spacer(Modifier.height(12.dp)) }
                    appGroup(apps.sortedWith(compareByDescending<StoreApp> { it.rating }.thenByDescending { it.ratingCount }), nav, "top-")
                }
                else -> {
                    item {
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()).padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) { CATEGORIES.forEach { c -> Chip(c, category == c) { category = c } } }
                    }
                    appGroup(apps.filter { it.category == category }, nav, "cat-")
                }
            }
        }
    }
}

@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text,
        color = Color.White,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.clip(CircleShape).background(if (selected) Accent else ChipDark)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
fun SearchScreen(nav: NavController) {
    var query by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf<String?>(null) }
    var debounced by remember { mutableStateOf(query) }
    LaunchedEffect(query) { delay(300); debounced = query }
    val load = rememberLoad(debounced) { Api.search(debounced) }
    val results = load.data.orEmpty()

    Column(Modifier.fillMaxSize()) {
        Header {
            Row(
                Modifier.fillMaxWidth().clip(CircleShape).background(FieldBlack).padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Search, null)
                Spacer(Modifier.width(14.dp))
                BasicTextField(
                    query, { query = it.take(50); submitted = null },
                    Modifier.weight(1f), singleLine = true,
                    textStyle = MaterialTheme.typography.titleLarge.copy(color = TextMain),
                    cursorBrush = SolidColor(BadgeBlue),
                )
                if (query.isNotEmpty()) {
                    Icon(Icons.Filled.Close, "очистить", Modifier.clickable { query = ""; submitted = null })
                }
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 130.dp)) {
            if (query.isNotBlank()) item { LoaderStatus(load) }
            if (submitted == null) {
                items(results.map { it.name }.distinct().take(8)) { name ->
                    Column(Modifier.clickable { query = name; submitted = name }.padding(horizontal = 16.dp)) {
                        Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(56.dp).clip(CircleShape).background(Color(0xFF272D7A)), Alignment.Center) {
                                Icon(Icons.Filled.Search, null)
                            }
                            Spacer(Modifier.width(20.dp))
                            Text(name, style = MaterialTheme.typography.titleLarge)
                        }
                        HorizontalDivider(thickness = 3.dp, color = CardGray)
                    }
                }
            }
            if (query.isNotBlank()) {
                appGroup(results, nav, "s-")
                if (results.isEmpty() && !load.loading && load.error == null) {
                    item { Text("Ничего не найдено", color = TextDim, modifier = Modifier.padding(24.dp)) }
                }
            }
        }
    }
}
