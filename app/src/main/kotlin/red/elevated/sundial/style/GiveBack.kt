package red.elevated.sundial.style

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import androidx.core.content.FileProvider
import dev.jahir.blueprint.extensions.ICONS_PICKER
import dev.jahir.blueprint.extensions.IMAGE_PICKER
import dev.jahir.blueprint.ui.activities.BlueprintActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import red.elevated.sundial.engine.Style
import java.io.File
import java.io.IOException

/**
 * Hands the icon to the launcher or the app that has opened this page to get one, the way Blueprint
 * does it, but in the look that is set.
 */
@Suppress("DEPRECATION")
suspend fun BlueprintActivity.giveBack(entry: IconEntry, style: Style, dark: Boolean) {
    val answer = Intent().putExtra("picker_key", pickerKey)
    val painter = sundial.painter
    when (pickerKey) {
        ICONS_PICKER -> {
            // The answer has to be smaller than 1 MB, so the picture cannot be larger
            painter.picture(entry.name, style, dark, 192)?.let { answer.putExtra("icon", it) }
            // The icons in this app have the standard look. Those that this phone has drawn are not in it
            val id = painter.id(entry.name)
            if (style == Style() && id != 0) {
                answer.putExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE, Intent.ShortcutIconResource.fromContext(this, id))
            }
        }
        IMAGE_PICKER -> try {
            val picture = painter.picture(entry.name, style, dark, 512) ?: return
            val address = withContext(Dispatchers.IO) {
                val file = File(File(cacheDir, "shared").apply { mkdirs() }, "${entry.name}.png")
                file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
                FileProvider.getUriForFile(this@giveBack, "$packageName.fileProvider", file)
            }
            answer.setData(address)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra(Intent.EXTRA_STREAM, address)
                .putExtra("return-data", false)
        } catch (e: IOException) {
            sundial.log.add("${entry.name} cannot be handed over", e)
            return
        }
    }
    setResult(Activity.RESULT_OK, answer)
    finish()
}
