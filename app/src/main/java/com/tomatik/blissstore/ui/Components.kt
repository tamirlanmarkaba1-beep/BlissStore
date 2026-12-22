package com.tomatik.blissstore.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import com.tomatik.blissstore.data.Api
import com.tomatik.blissstore.data.StoreApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

fun formatSize(bytes: Long): String = when {
    bytes >= 10L * 1024 * 1024 -> "${bytes / (1024 * 1024)} mb"
    bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f mb", bytes / 1048576.0)
    else -> "${bytes / 1024} kb"
}

// ---------- загрузка данных ----------
class Loader<T>(val data: T?, val error: String?, val loading: Boolean, val reload: () -> Unit)

@Composable
fun <T> rememberLoad(vararg keys: Any?, block: suspend () -> T): Loader<T> {
    var tick by remember { mutableIntStateOf(0) }
    var data by remember(*keys) { mutableStateOf<T?>(null) }
    var error by remember(*keys) { mutableStateOf<String?>(null) }
    var loading by remember(*keys) { mutableStateOf(true) }
    LaunchedEffect(*keys, tick) {
        loading = true
        try {
            data = block(); error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Ошибка"
        }
        loading = false
    }
    return Loader(data, error, loading) { tick++ }
}

@Composable
fun <T> LoaderStatus(l: Loader<T>) {
    if (l.loading && l.data == null) {
        Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { CircularProgressIndicator() }
    }
    l.error?.let {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(it, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = l.reload) { Text("повторить") }
        }
    }
}

/** Выполняет действие один раз за раз и показывает ошибку */
class Action(val busy: Boolean, val error: String?, val go: (suspend () -> Unit) -> Unit)

@Composable
fun rememberAction(): Action {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    return Action(busy, error) { block ->
        if (!busy) {
            busy = true; error = null
            scope.launch {
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.message ?: "Ошибка"
                } finally {
                    busy = false
                }
            }
        }
    }
}

// ---------- элементы оформления ----------
@Composable
fun Header(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(bottomStart = 36.dp, bottomEnd = 36.dp))
            .background(HeaderGray)
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        content = content,
    )
}

@Composable
fun SectionTitle(text: String) =
    Text(text, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(start = 34.dp, top = 12.dp, bottom = 6.dp))

/** Плашки в группе: у крайних большие скругления, между ними маленькие */
fun groupShape(index: Int, count: Int): Shape {
    val top = if (index == 0) 34.dp else 6.dp
    val bottom = if (index == count - 1) 34.dp else 6.dp
    return RoundedCornerShape(top, top, bottom, bottom)
}

@Composable
fun AppIcon(path: String?, size: Dp, placeholder: Color = Color(0xFF5FDDD7)) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 5)).background(placeholder)) {
        if (path != null) {
            AsyncImage(Api.iconUrl(path), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
fun RatingBadge(rating: Double) {
    Row(
        Modifier.clip(CircleShape).background(BadgeBlue).padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Star, null, Modifier.size(18.dp), tint = TextMain)
        Spacer(Modifier.width(8.dp))
        Text(if (rating > 0) String.format(Locale.US, "%.1f", rating) else "—", color = Color.White)
    }
}

@Composable
fun VerifiedMark() = Icon(Icons.Filled.Verified, "проверенная компания", Modifier.size(20.dp), tint = Accent)

@Composable
fun AppCard(app: StoreApp, index: Int, count: Int, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(groupShape(index, count)).background(CardGray)
            .clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(app.iconPath, 96.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(app.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(app.shortDesc, color = TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(app.companyName, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                if (app.companyVerified) { Spacer(Modifier.width(4.dp)); VerifiedMark() }
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(formatSize(app.apkSize), color = TextDim)
                Spacer(Modifier.width(16.dp))
                RatingBadge(app.rating)
            }
        }
    }
}

/** Фигурная подложка значка в настройках: зубчатый круг или многоугольник */
class StarShape(private val points: Int, private val depth: Float, private val wavy: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = Path()
        val r = min(size.width, size.height) / 2
        val steps = if (wavy) 360 else points
        for (i in 0 until steps) {
            val a = 2 * Math.PI * i / steps - Math.PI / 2
            val k = if (wavy) 1 - depth * (1 - cos(points * (a + Math.PI / 2))).toFloat() / 2 else 1f
            val x = size.width / 2 + r * k * cos(a).toFloat()
            val y = size.height / 2 + r * k * sin(a).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return Outline.Generic(path)
    }
}

@Composable
fun SettingRow(
    index: Int, count: Int, icon: ImageVector, title: String, shape: Shape, color: Color,
    subtitle: String? = null, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)
            .clip(groupShape(index, count)).background(CardGray)
            .clickable(onClick = onClick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(58.dp).clip(shape).background(color), Alignment.Center) {
            Icon(icon, null, Modifier.size(30.dp), tint = TextMain)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (subtitle != null) Text(subtitle, color = TextDim, style = MaterialTheme.typography.bodySmall)
        }
        if (trailing != null) trailing() else Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
    }
}

@Composable
fun PillButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = BtnBlue, onClick: () -> Unit) {
    Button(
        onClick = onClick, modifier = modifier, enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White),
    ) { Text(text, style = MaterialTheme.typography.titleMedium) }
}

@Composable
fun TextPrompt(title: String, label: String, required: Boolean, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it.take(500) }, label = { Text(label) }) },
        confirmButton = { TextButton({ onConfirm(text.trim()) }, enabled = !required || text.isNotBlank()) { Text("ок") } },
        dismissButton = { TextButton(onDismiss) { Text("отмена") } },
    )
}
