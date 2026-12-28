package red.elevated.sundial.style

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.flow.conflate
import red.elevated.sundial.R
import red.elevated.sundial.engine.Style

private data class Wanted(val style: Style, val dark: Boolean, val pixels: Int)

/**
 * An icon in the look of [style]. It is drawn in the background. Until then there is a pale circle,
 * or the last picture if only the look has changed.
 */
@Composable
fun IconPicture(
    name: String,
    style: Style,
    dark: Boolean,
    size: Dp,
    modifier: Modifier = Modifier,
    description: String? = null,
) {
    val painter = LocalContext.current.sundial.painter
    val wanted = Wanted(style, dark, with(LocalDensity.current) { size.roundToPx() })
    val latest by rememberUpdatedState(wanted)
    var bitmap by remember(name) {
        mutableStateOf(painter.ready(name, wanted.style, wanted.dark, wanted.pixels))
    }
    LaunchedEffect(name) {
        // While a slider moves, the looks in between are left out, but there is always a next one
        snapshotFlow { latest }.conflate().collect {
            bitmap = painter.picture(name, it.style, it.dark, it.pixels) ?: bitmap
        }
    }
    val empty = MaterialTheme.colorScheme.surfaceContainerHigh
    Box(
        modifier
            .size(size)
            .drawBehind { if (bitmap == null) drawCircle(empty, this.size.minDimension * 0.42f) }
    ) {
        bitmap?.let { picture ->
            Image(remember(picture) { picture.asImageBitmap() }, description, Modifier.fillMaxSize())
        }
    }
}

/** Opens the list of apps that can take a picture of the icon. */
suspend fun Context.shareIcon(entry: IconEntry, style: Style, dark: Boolean) {
    val bitmap = sundial.painter.picture(entry.name, style, dark, 1024) ?: return
    share("${entry.name}.png", "image/png", getString(R.string.share_icon)) { file ->
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
