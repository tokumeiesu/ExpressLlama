package io.github.tokumeiesu.expressllama.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tokumeiesu.expressllama.data.AppColorTheme

private fun palettePair(theme: AppColorTheme): Pair<Color, Color> = when (theme) {
    AppColorTheme.EMERALD -> Color(0xFF047857) to Color(0xFF0369A1)
    AppColorTheme.SUNSET -> Color(0xFFC2410C) to Color(0xFFB45309)
    AppColorTheme.ROSE -> Color(0xFFBE185D) to Color(0xFF7E22CE)
    AppColorTheme.SLATE -> Color(0xFF334155) to Color(0xFF0F766E)
    AppColorTheme.INDIGO, AppColorTheme.DYNAMIC -> Color(0xFF4F46E5) to Color(0xFF0F766E)
}

private fun buildLightColors(theme: AppColorTheme) = palettePair(theme).let { (p, s) ->
    lightColorScheme(
        primary = p,
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = p.copy(alpha = 0.14f),
        onPrimaryContainer = Color(0xFF141222),
        secondary = s,
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = s.copy(alpha = 0.14f),
        onSecondaryContainer = Color(0xFF0D1E1D),
        tertiary = Color(0xFFC2410C),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFFFDBCC),
        onTertiaryContainer = Color(0xFF390C00),
        background = Color(0xFFF7F7FC),
        onBackground = Color(0xFF181822),
        surface = Color(0xFFF7F7FC),
        onSurface = Color(0xFF181822),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF1F1F8),
        surfaceContainer = Color(0xFFEBECF5),
        surfaceContainerHigh = Color(0xFFE5E6F0),
        surfaceContainerHighest = Color(0xFFDDE0EC),
    )
}

private fun buildDarkColors(theme: AppColorTheme) = when (theme) {
    AppColorTheme.EMERALD -> Color(0xFF6EE7B7) to Color(0xFF7DD3FC)
    AppColorTheme.SUNSET -> Color(0xFFFDBA74) to Color(0xFFFDE68A)
    AppColorTheme.ROSE -> Color(0xFFF9A8D4) to Color(0xFFD8B4FE)
    AppColorTheme.SLATE -> Color(0xFFCBD5E1) to Color(0xFF5EEAD4)
    AppColorTheme.INDIGO, AppColorTheme.DYNAMIC -> Color(0xFFC5C0FF) to Color(0xFF6ED9CE)
}.let { (p, s) ->
    darkColorScheme(
        primary = p,
        onPrimary = Color(0xFF10131F),
        primaryContainer = p.copy(alpha = 0.24f),
        onPrimaryContainer = Color(0xFFF0F0FF),
        secondary = s,
        onSecondary = Color(0xFF0B1F1E),
        secondaryContainer = s.copy(alpha = 0.22f),
        onSecondaryContainer = Color(0xFFE0FBF8),
        tertiary = Color(0xFFFFB595),
        onTertiary = Color(0xFF5D1900),
        tertiaryContainer = Color(0xFF8C2A00),
        onTertiaryContainer = Color(0xFFFFDBCC),
        background = Color(0xFF111118),
        onBackground = Color(0xFFE6E6F2),
        surface = Color(0xFF111118),
        onSurface = Color(0xFFE6E6F2),
        surfaceContainerLowest = Color(0xFF0C0C12),
        surfaceContainerLow = Color(0xFF171720),
        surfaceContainer = Color(0xFF1D1D28),
        surfaceContainerHigh = Color(0xFF262634),
        surfaceContainerHighest = Color(0xFF303040),
    )
}

private val ExpressShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(34.dp),
)

private val ExpressTypography = Typography(
    headlineSmall = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 23.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold),
)

@Composable
fun ExpressLlamaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    colorTheme: AppColorTheme = AppColorTheme.DYNAMIC,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val useDynamic = (colorTheme == AppColorTheme.DYNAMIC) && dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val colorScheme = when {
        useDynamic -> if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> buildDarkColors(colorTheme)
        else -> buildLightColors(colorTheme)
    }

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        shapes = ExpressShapes,
        typography = ExpressTypography,
        content = content,
    )
}
