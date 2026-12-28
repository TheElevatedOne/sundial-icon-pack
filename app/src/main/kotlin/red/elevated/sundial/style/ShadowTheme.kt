package red.elevated.sundial.style

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.util.TypedValue
import androidx.annotation.AttrRes
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.google.android.material.color.MaterialColors
import dev.jahir.frames.data.Preferences
import dev.jahir.frames.R as FramesR
import com.google.android.material.R as MaterialR

/** The colors and the font that Blueprint's own pages have: Material You, light, dark or AMOLED. */
@Composable
fun ShadowTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = LocalConfiguration.current.isDark
    val colours = remember(context, dark) { colourScheme(context, dark) }
    MaterialTheme(colorScheme = colours, typography = remember { typography() }, content = content)
}

val Configuration.isDark: Boolean
    get() = uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

/** @param context the activity, with the theme that Blueprint has given to it */
private fun colourScheme(context: Context, dark: Boolean): ColorScheme {
    fun colour(@AttrRes attribute: Int, default: Color) =
        Color(MaterialColors.getColor(context, attribute, android.graphics.Color.MAGENTA))
            .takeIf { it != Color.Magenta } ?: default

    val base = when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !Preferences(context).useMaterialYou ->
            if (dark) darkColorScheme() else lightColorScheme()
        dark -> dynamicDarkColorScheme(context)
        else -> dynamicLightColorScheme(context)
    }
    val back = windowBackground(context) ?: base.background
    val text = colour(MaterialR.attr.colorOnSurface, base.onSurface).compositeOver(back)
    val accent = colour(MaterialR.attr.colorSecondary, base.primary)
    val onAccent = colour(MaterialR.attr.colorOnSecondary, base.onPrimary)
    fun raised(share: Float) = text.copy(alpha = share).compositeOver(back)
    fun tinted(share: Float) = accent.copy(alpha = share).compositeOver(back)
    val chosen = tinted(if (dark) 0.35f else 0.2f)
    return base.copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = chosen,
        onPrimaryContainer = text,
        secondaryContainer = chosen,
        onSecondaryContainer = text,
        background = back,
        onBackground = text,
        surface = back,
        onSurface = text,
        onSurfaceVariant = text.copy(alpha = 0.7f).compositeOver(back),
        surfaceVariant = raised(0.1f),
        surfaceContainerLowest = back,
        surfaceContainerLow = raised(0.03f),
        surfaceContainer = raised(0.05f),
        surfaceContainerHigh = raised(0.08f),
        surfaceContainerHighest = raised(0.11f),
        outline = text.copy(alpha = 0.45f).compositeOver(back),
        outlineVariant = text.copy(alpha = 0.18f).compositeOver(back),
    )
}

private fun windowBackground(context: Context): Color? {
    val value = TypedValue()
    val found = context.theme.resolveAttribute(android.R.attr.windowBackground, value, true)
    val isColour = value.type in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT
    return if (found && isColour) Color(value.data) else null
}

private fun typography(): Typography {
    val family = FontFamily(
        Font(FramesR.font.manrope_medium, FontWeight.Normal),
        Font(FramesR.font.manrope_medium, FontWeight.Medium),
        Font(FramesR.font.manrope_bold, FontWeight.Bold),
    )
    fun TextStyle.here() = copy(fontFamily = family)
    return with(Typography()) {
        copy(
            displayLarge.here(), displayMedium.here(), displaySmall.here(),
            headlineLarge.here(), headlineMedium.here(), headlineSmall.here(),
            titleLarge.here(), titleMedium.here(), titleSmall.here(),
            bodyLarge.here(), bodyMedium.here(), bodySmall.here(),
            labelLarge.here(), labelMedium.here(), labelSmall.here(),
        )
    }
}
