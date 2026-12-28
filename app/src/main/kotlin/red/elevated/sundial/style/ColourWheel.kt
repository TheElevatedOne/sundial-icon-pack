package red.elevated.sundial.style

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import red.elevated.sundial.R

/**
 * Picks one colour: the hue around the wheel, stronger colours further out, the lightness on the
 * slider, or the number of the colour as text.
 *
 * @param pick gets ARGB, always opaque
 */
@Composable
fun ColourWheelDialog(title: String, first: Int, dismiss: () -> Unit, pick: (Int) -> Unit) {
    val start = remember { hsl(first) }
    var hue by rememberSaveable { mutableFloatStateOf(start[0]) }
    var saturation by rememberSaveable { mutableFloatStateOf(start[1]) }
    var lightness by rememberSaveable { mutableFloatStateOf(start[2]) }
    val colour = Color.hsl(hue.mod(360f), saturation.coerceIn(0f, 1f), lightness.coerceIn(0f, 1f))
    // What the user is typing, as long as the wheel has not been touched since
    var typed by rememberSaveable { mutableStateOf<String?>(null) }
    // On a phone on its side there has to be room beside the wheel, or nobody could scroll past it
    val size = (LocalWindowInfo.current.containerDpSize.height * 0.45f).coerceIn(120.dp, 260.dp)

    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                Arrangement.spacedBy(12.dp),
                Alignment.CenterHorizontally,
            ) {
                Wheel(hue, saturation, Modifier.widthIn(max = size).fillMaxWidth().aspectRatio(1f)) { h, s ->
                    hue = h
                    saturation = s
                    typed = null
                }
                LightnessSlider(hue, saturation, lightness, colour) {
                    lightness = it
                    typed = null
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).background(colour)
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                    )
                    OutlinedTextField(
                        value = typed ?: hex(colour.toArgb()),
                        onValueChange = { text ->
                            typed = text.take(7)
                            parseHex(text)?.let {
                                val (h, s, l) = hsl(it)
                                hue = h
                                saturation = s
                                lightness = l
                            }
                        },
                        modifier = Modifier.width(140.dp),
                        label = { Text(stringResource(R.string.colour_number)) },
                        isError = typed?.let { parseHex(it) == null } ?: false,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
                    )
                }
            }
        },
        confirmButton = {
            TextButton({ pick(colour.toArgb() or 0xFF000000.toInt()) }) { Text(stringResource(R.string.colour_use)) }
        },
        dismissButton = { TextButton(dismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LightnessSlider(hue: Float, saturation: Float, lightness: Float, colour: Color, change: (Float) -> Unit) {
    val name = stringResource(R.string.colour_lightness)
    // Dark is on the left in every language, as the bar shows it
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(Modifier.fillMaxWidth().height(48.dp), Alignment.Center) {
            val middle = Color.hsl(hue.mod(360f), saturation.coerceIn(0f, 1f), 0.5f)
            Box(
                Modifier.fillMaxWidth().height(12.dp).clip(CircleShape)
                    .background(Brush.horizontalGradient(listOf(Color.Black, middle, Color.White)))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
            )
            Slider(
                value = lightness,
                onValueChange = change,
                modifier = Modifier.semantics { contentDescription = name },
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.onSurface,
                    activeTrackColor = Color.Transparent,
                    inactiveTrackColor = Color.Transparent,
                ),
                // The bar behind it is the track. This one only says how far the slider goes
                track = { Spacer(Modifier.fillMaxWidth()) },
            )
        }
    }
}

@Composable
private fun Wheel(hue: Float, saturation: Float, modifier: Modifier, change: (Float, Float) -> Unit) {
    val hues = remember { (0..12).map { Color.hsl((it * 30f).mod(360f), 1f, 0.5f) } }
    val name = stringResource(R.string.colour_wheel)
    val latest by rememberUpdatedState(change)
    Canvas(
        modifier.semantics { contentDescription = name }.pointerInput(Unit) {
            fun pick(at: Offset) {
                val x = at.x - size.width / 2f
                val y = at.y - size.height / 2f
                val angle = Math.toDegrees(atan2(y, x).toDouble()).toFloat().mod(360f)
                latest(angle, (hypot(x, y) / (min(size.width, size.height) / 2f)).coerceIn(0f, 1f))
            }
            awaitEachGesture {
                val down = awaitFirstDown()
                // Otherwise the dialog scrolls instead
                down.consume()
                pick(down.position)
                drag(down.id) {
                    it.consume()
                    pick(it.position)
                }
            }
        }
    ) {
        val radius = size.minDimension / 2f
        drawCircle(Brush.sweepGradient(hues, center), radius, center)
        drawCircle(Brush.radialGradient(listOf(Color(0xFF808080), Color(0x00808080)), center, radius), radius, center)
        val angle = Math.toRadians(hue.toDouble())
        val at = center + Offset((cos(angle) * saturation * radius).toFloat(), (sin(angle) * saturation * radius).toFloat())
        drawCircle(Color.Black, 11.dp.toPx(), at, style = Stroke(4.dp.toPx()))
        drawCircle(Color.White, 11.dp.toPx(), at, style = Stroke(2.dp.toPx()))
    }
}

/** Hue (0 to 360), saturation and lightness (0 to 1). */
private fun hsl(argb: Int): FloatArray {
    val r = (argb shr 16 and 0xFF) / 255f
    val g = (argb shr 8 and 0xFF) / 255f
    val b = (argb and 0xFF) / 255f
    val most = max(r, max(g, b))
    val least = min(r, min(g, b))
    val lightness = (most + least) / 2f
    val span = most - least
    if (span == 0f) return floatArrayOf(0f, 0f, lightness)
    val saturation = if (lightness > 0.5f) span / (2f - most - least) else span / (most + least)
    val hue = 60f * when (most) {
        r -> (g - b) / span + if (g < b) 6f else 0f
        g -> (b - r) / span + 2f
        else -> (r - g) / span + 4f
    }
    return floatArrayOf(hue, saturation, lightness)
}

/** "#FF5722". */
fun hex(argb: Int): String = String.format(Locale.ROOT, "#%06X", argb and 0xFFFFFF)

private fun parseHex(text: String): Int? {
    val digits = text.trim().removePrefix("#")
    if (digits.length != 6) return null
    return digits.toIntOrNull(16)?.let { it or 0xFF000000.toInt() }
}
