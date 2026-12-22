package com.tomatik.blissstore.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.tomatik.blissstore.R

val HeaderGray = Color(0xFF383838)
val CardGray = Color(0xFF232323)
val FieldBlack = Color(0xFF121212)
val Accent = Color(0xFF0055FF)
val ChipDark = Color(0xFF00146E)
val BadgeBlue = Color(0xFF5B8DFA)
val BtnBlue = Color(0xFF4458FB)
val NavBg = Color(0xF2060C18)
val NavSelected = Color(0xFF022B7A)
val TextMain = Color(0xFFDCE7E7)
val TextDim = Color(0xFF7F9090)

private val Nunito = FontFamily(
    Font(R.font.nunito_regular, FontWeight.Normal),
    Font(R.font.nunito_medium, FontWeight.Medium),
    Font(R.font.nunito_semibold, FontWeight.SemiBold),
    Font(R.font.nunito_bold, FontWeight.Bold),
)

private val base = Typography()
private val NunitoType = Typography(
    displayLarge = base.displayLarge.copy(fontFamily = Nunito),
    displayMedium = base.displayMedium.copy(fontFamily = Nunito),
    displaySmall = base.displaySmall.copy(fontFamily = Nunito),
    headlineLarge = base.headlineLarge.copy(fontFamily = Nunito),
    headlineMedium = base.headlineMedium.copy(fontFamily = Nunito),
    headlineSmall = base.headlineSmall.copy(fontFamily = Nunito),
    titleLarge = base.titleLarge.copy(fontFamily = Nunito),
    titleMedium = base.titleMedium.copy(fontFamily = Nunito),
    titleSmall = base.titleSmall.copy(fontFamily = Nunito),
    bodyLarge = base.bodyLarge.copy(fontFamily = Nunito),
    bodyMedium = base.bodyMedium.copy(fontFamily = Nunito),
    bodySmall = base.bodySmall.copy(fontFamily = Nunito),
    labelLarge = base.labelLarge.copy(fontFamily = Nunito),
    labelMedium = base.labelMedium.copy(fontFamily = Nunito),
    labelSmall = base.labelSmall.copy(fontFamily = Nunito),
)

@Composable
fun BlissTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = BadgeBlue, onPrimary = Color.White,
        primaryContainer = NavSelected, onPrimaryContainer = Color.White,
        secondaryContainer = ChipDark, onSecondaryContainer = TextMain,
        background = Color.Black, onBackground = TextMain,
        surface = Color.Black, onSurface = TextMain,
        surfaceVariant = CardGray, onSurfaceVariant = TextDim,
        surfaceContainerHigh = CardGray,
    ),
    typography = NunitoType,
) {
    // Surface задаёт цвет текста по умолчанию; без него текст рисовался чёрным
    Surface(color = Color.Black, contentColor = TextMain, content = content)
}
