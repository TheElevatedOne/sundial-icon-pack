package red.elevated.sundial.style

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.Build
import android.util.LruCache
import androidx.core.graphics.PathParser
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import red.elevated.sundial.R
import red.elevated.sundial.engine.CANVAS
import red.elevated.sundial.engine.DrawnIcon
import red.elevated.sundial.engine.Paint
import red.elevated.sundial.engine.PaintCache
import red.elevated.sundial.engine.Redrawn
import red.elevated.sundial.engine.Role
import red.elevated.sundial.engine.SourceIcon
import red.elevated.sundial.engine.Stop
import red.elevated.sundial.engine.Style
import red.elevated.sundial.engine.SystemColours
import red.elevated.sundial.engine.draw
import android.graphics.Paint as AndroidPaint

/** Reads the icons out of res/, and those that this phone has drawn, and draws them in any look. */
class IconPainter(private val context: Context, private val log: AppLog, private val drawings: Drawings) {

    private val resources: Resources get() = context.resources
    private val paints = PaintCache { ResourceXml(resources.getXml(it.drop(1).toInt())) }
    private val sources = LruCache<String, SourceIcon>(400)

    private data class Key(val name: String, val style: Style, val dark: Boolean, val size: Int, val system: Int)

    private val pictures = object : LruCache<Key, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: Key, value: Bitmap) = value.allocationByteCount
    }

    /** A few at a time, so that the page itself stays quick. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val workers = Dispatchers.Default.limitedParallelism(
        (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 4)
    )

    /** The colors that Android takes from the wallpaper. */
    val system: SystemColours =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) SystemColours { context.getColor(it) }
        else SystemColours.NONE

    /**
     * Id of a drawable, 0 if there is none. Android looks through the whole table for each name.
     * For thousands of names take [ids].
     */
    @SuppressLint("DiscouragedApi")
    fun id(name: String): Int = resources.getIdentifier(name, "drawable", context.packageName)

    /** The picture that stands on the circle instead of a logo, for some apps that the pack does not know. */
    fun whole(name: String): Bitmap? = if (Drawings.isDrawing(name)) drawings.drawing(name)?.whole else null

    /** The icon as it is in res/, or null if it is not there. */
    fun source(name: String, id: Int = 0): SourceIcon? {
        if (Drawings.isDrawing(name)) return drawings.drawing(name)?.icon
        sources[name]?.let { return it }
        val resource = if (id != 0) id else id(name)
        if (resource == 0) return null
        return try {
            resources.getXml(resource).use { SourceIcon.read(name, ResourceXml(it), paints) }.also { sources.put(name, it) }
        } catch (e: Exception) {
            log.add("The icon $name cannot be read", e)
            null
        }
    }

    /** A picture of the icon, [size] pixels wide and high. Null if there is no such icon. */
    suspend fun picture(name: String, style: Style, dark: Boolean, size: Int): Bitmap? {
        val key = key(name, style, dark, size)
        return pictures[key] ?: withContext(workers) {
            val source = source(name) ?: return@withContext null
            try {
                picture(draw(source, style, key.dark, system), size, whole(name)).also { pictures.put(key, it) }
            } catch (e: RuntimeException) {
                log.add("The icon $name cannot be drawn", e)
                null
            } catch (e: OutOfMemoryError) {
                pictures.evictAll()
                log.add("No memory for the icon $name", e)
                null
            }
        }
    }

    /** The same if it has been drawn before. */
    fun ready(name: String, style: Style, dark: Boolean, size: Int): Bitmap? = pictures[key(name, style, dark, size)]

    private fun key(name: String, style: Style, dark: Boolean, size: Int): Key {
        // The wallpaper can change while the app is open
        val colour = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && style.hasNight) {
            context.getColor(android.R.color.system_accent1_500)
        } else 0
        return Key(name, style, dark && style.hasNight, size, colour)
    }
}

/** Ids of all drawables of the app by name. Much quicker than asking for thousands of names. */
fun drawableIds(resources: Resources): Map<String, Int> {
    // All drawables have the same first half
    val first = R.drawable.ic_symbol_palette and 0xFFFF0000.toInt()
    val ids = HashMap<String, Int>(80_000)
    var missing = 0
    for (id in first..(first or 0xFFFF)) {
        try {
            ids[resources.getResourceEntryName(id)] = id
            missing = 0
        } catch (_: Resources.NotFoundException) {
            // What the build has left out makes gaps, but none as large as this
            if (++missing > 5_000) break
        }
    }
    return ids
}

private val eraser = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
    xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
}

/**
 * Draws the icon as the launcher will show it.
 *
 * @param whole the app's own icon, which takes the place of a logo
 */
fun picture(icon: DrawnIcon, size: Int, whole: Bitmap? = null): Bitmap {
    val bitmap = createBitmap(size, size)
    val canvas = Canvas(bitmap)
    canvas.scale(size / CANVAS.toFloat(), size / CANVAS.toFloat())
    // All that lies outside of the shape
    val outside = icon.clip?.let(PathParser::createPathFromPathData)?.apply { toggleInverseFillType() }
    val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.DITHER_FLAG)
    var i = 0
    while (i < icon.layers.size) {
        val clipped = icon.layers[i].clipped
        var end = i + 1
        while (end < icon.layers.size && icon.layers[end].clipped == clipped) end++
        // Canvas.clipPath may leave rough edges, so what is outside gets erased instead
        if (clipped) canvas.saveLayer(0f, 0f, CANVAS.toFloat(), CANVAS.toFloat(), null)
        while (i < end) {
            val layer = icon.layers[i++]
            val path = PathParser.createPathFromPathData(layer.path)
            if (layer.evenOdd) path.fillType = Path.FillType.EVEN_ODD
            paint.fill(layer.paint)
            canvas.withScale(layer.scale, layer.scale, CANVAS / 2f, CANVAS / 2f) { drawPath(path, paint) }
        }
        if (clipped) {
            outside?.let { canvas.drawPath(it, eraser) }
            canvas.restore()
        }
    }
    if (whole != null) {
        // As large as the shadow that it throws
        val scale = icon.layers.find { it.role == Role.SHADOW }?.scale ?: 1f
        val place = RectF(START, START, END, END)
        canvas.withScale(scale, scale, CANVAS / 2f, CANVAS / 2f) {
            saveLayer(place, null)
            drawBitmap(whole, null, place, AndroidPaint(AndroidPaint.FILTER_BITMAP_FLAG))
            drawPath(PathParser.createPathFromPathData(Redrawn.PICTURE_CLIP).apply { toggleInverseFillType() }, eraser)
            restore()
        }
    }
    return bitmap
}

private const val START = Redrawn.PICTURE_START.toFloat()
private const val END = Redrawn.PICTURE_END.toFloat()

private fun AndroidPaint.fill(paint: Paint) {
    shader = null
    color = -0x1000000
    when (paint) {
        is Paint.Flat -> color = paint.argb
        is Paint.Named -> color = paint.fallback
        is Paint.Linear -> gradient(paint.stops) { colours, places ->
            LinearGradient(paint.x0, paint.y0, paint.x1, paint.y1, colours, places, Shader.TileMode.CLAMP)
        }
        is Paint.Radial -> gradient(paint.stops) { colours, places ->
            RadialGradient(paint.cx, paint.cy, paint.r, colours, places, Shader.TileMode.CLAMP)
        }
        is Paint.Sweep -> gradient(paint.stops) { colours, places ->
            SweepGradient(paint.cx, paint.cy, colours, places)
        }
    }
}

private fun AndroidPaint.gradient(stops: List<Stop>, make: (IntArray, FloatArray) -> Shader) {
    // Android wants two colors at least
    if (stops.size < 2) color = stops.firstOrNull()?.colour ?: 0
    else shader = make(IntArray(stops.size) { stops[it].colour }, FloatArray(stops.size) { stops[it].offset })
}
