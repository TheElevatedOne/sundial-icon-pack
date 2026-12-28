package red.elevated.shadow.engine

/**
 * Gives the gradients that icons refer to, and reads each of them only once.
 *
 * @param open opens the file for a reference, see [SourceIcon.read]. On Android:
 * `{ ResourceXml(resources.getXml(it.drop(1).toInt())) }`
 */
class PaintCache(private val open: (String) -> XmlSource) : (String) -> Paint {

    private val known = HashMap<String, Paint>()

    @Synchronized
    override fun invoke(reference: String): Paint = known.getOrPut(reference) { readPaint(open(reference)) }
}

private fun XmlSource.android(attribute: String): String? = value(XmlSource.ANDROID, attribute)

private fun XmlSource.number(attribute: String, default: Double): Double =
    android(attribute)?.toDoubleOrNull() ?: default

/** Runs through the tags. [end] is for those that hold others. */
private inline fun XmlSource.tags(start: () -> Unit, end: () -> Unit = {}) {
    while (true) {
        when (next()) {
            XmlSource.END_DOCUMENT -> return
            XmlSource.START_TAG -> start()
            XmlSource.END_TAG -> end()
        }
    }
}

/** "#AARRGGBB". Android leaves out zeros at the beginning, so a shorter one is not opaque. */
private fun colour(text: String): Int =
    requireNotNull(text.removePrefix("#").toLongOrNull(16)) { "$text is no colour" }.toInt()

internal fun readIcon(name: String, xml: XmlSource, paint: (String) -> Paint): SourceIcon {
    var colours = IntArray(0)
    val layers = ArrayList<Layer>()
    val groups = arrayListOf(Matrix.SAME)
    var ground: String? = null
    xml.tags(
        start = {
            when (xml.tag) {
                "vector" -> {
                    colours = xml.android("name").orEmpty().split(',').mapNotNull { it.toIntOrNull(16) }
                        .map { it or BLACK }.toIntArray()
                    // The files are made for this size. Another one is scaled to it
                    val k = CANVAS / xml.number("viewportWidth", CANVAS.toDouble())
                    if (k != 1.0) groups[0] = Matrix.group(0.0, 0.0, k, k)
                }
                "group" -> {
                    val scale = xml.number("scaleX", 1.0)
                    groups += groups.last() * Matrix.group(
                        xml.number("translateX", 0.0), xml.number("translateY", 0.0),
                        scale, xml.number("scaleY", scale), xml.number("rotation", 0.0),
                        xml.number("pivotX", 0.0), xml.number("pivotY", 0.0),
                    )
                }
                "path" -> {
                    val role = when (xml.android("name")) {
                        "ground" -> Role.GROUND
                        "light" -> Role.LIGHT
                        "shadow" -> Role.SHADOW
                        else -> Role.LOGO
                    }
                    val matrix = groups.last()
                    val path = xml.android("pathData").orEmpty()
                    val fill = requireNotNull(xml.android("fillColor")) { "$name has a path without a colour" }
                    val place = when {
                        matrix == Matrix.SAME -> path
                        // Every ground is the same shape, only seen from inside another group
                        role == Role.GROUND && ground != null -> ground.orEmpty()
                        else -> transform(path, matrix)
                    }
                    if (role == Role.GROUND && ground == null) ground = place
                    layers += Layer(
                        role, place,
                        if (fill.startsWith("@")) paint(fill).moved(matrix) else Paint.Flat(colour(fill)),
                        // Android gives the number of the choice
                        evenOdd = xml.android("fillType").let { it == "evenOdd" || it == "1" },
                    )
                }
            }
        },
        end = { if (xml.tag == "group") groups.removeAt(groups.lastIndex) },
    )
    require(layers.isNotEmpty()) { "$name is no icon" }
    return SourceIcon(name, colours, layers)
}

/** A gradient at the place where [matrix] puts it. */
private fun Paint.moved(matrix: Matrix): Paint {
    if (matrix == Matrix.SAME) return this
    fun x(x: Float, y: Float) = matrix.x(x.toDouble(), y.toDouble()).toFloat()
    fun y(x: Float, y: Float) = matrix.y(x.toDouble(), y.toDouble()).toFloat()
    return when (this) {
        is Paint.Flat, is Paint.Named -> this
        is Paint.Linear -> Paint.Linear(x(x0, y0), y(x0, y0), x(x1, y1), y(x1, y1), stops)
        is Paint.Radial -> Paint.Radial(x(cx, cy), y(cx, cy), (r * matrix.scale).toFloat(), stops)
        is Paint.Sweep -> Paint.Sweep(x(cx, cy), y(cx, cy), stops)
    }
}

internal fun readPaint(xml: XmlSource): Paint {
    val stops = ArrayList<Stop>()
    var make: ((List<Stop>) -> Paint)? = null
    xml.tags(start = {
        fun place(attribute: String) = xml.number(attribute, 0.0).toFloat()
        when (xml.tag) {
            "gradient" -> make = when (val type = xml.android("type")) {
                null, "linear", "0" -> {
                    val from = place("startX") to place("startY")
                    val to = place("endX") to place("endY")
                    ({ Paint.Linear(from.first, from.second, to.first, to.second, it) })
                }
                "radial", "1" -> {
                    val centre = place("centerX") to place("centerY")
                    val r = place("gradientRadius")
                    ({ Paint.Radial(centre.first, centre.second, r, it) })
                }
                "sweep", "2" -> {
                    val centre = place("centerX") to place("centerY")
                    ({ Paint.Sweep(centre.first, centre.second, it) })
                }
                else -> throw IllegalArgumentException("unknown gradient $type")
            }
            "item" -> stops += Stop(place("offset"), colour(xml.android("color").orEmpty()))
        }
    })
    return requireNotNull(make) { "this file is no gradient" }(stops)
}

internal fun readAppFilter(xml: XmlSource): AppFilter {
    val icons = ArrayList<AppIcon>()
    val calendars = ArrayList<AppCalendar>()
    val back = ArrayList<String>()
    var mask: String? = null
    var upon: String? = null
    var scale: Float? = null
    xml.tags(start = {
        fun value(attribute: String) = xml.value(null, attribute)
        val component = value("component")
        when (xml.tag) {
            "item" -> {
                val drawable = value("drawable")
                if (component != null && drawable != null) icons += AppIcon(component, drawable)
            }
            "calendar" -> {
                val prefix = value("prefix")
                if (component != null && prefix != null) calendars += AppCalendar(component, prefix)
            }
            // img1, img2 and so on: the start screen takes any of them
            "iconback" -> generateSequence(1) { it + 1 }.map { value("img$it") }.takeWhile { it != null }
                .forEach { back += it.orEmpty() }
            "iconmask" -> mask = value("img1")
            "iconupon" -> upon = value("img1")
            "scale" -> scale = value("factor")?.toFloatOrNull()
        }
    })
    return AppFilter(icons, calendars, back, mask, upon, scale)
}
