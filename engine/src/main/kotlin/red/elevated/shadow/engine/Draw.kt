package red.elevated.shadow.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The icon in the chosen look.
 *
 * @param dark for the night. Only makes a difference if [Style.hasNight]
 * @param system the colours of the phone, see there
 */
fun draw(
    icon: SourceIcon,
    style: Style,
    dark: Boolean,
    system: SystemColours = SystemColours.NONE,
): DrawnIcon = Drawing(icon, style.checked(), dark, system).icon()

/** Logos reach about this far from the middle. */
private const val LOGO_REACH = 440.0

/** From the middle to where the shadow has faded out. The shadow paths end there. */
private const val SHADOW_REACH = 468.0

private const val DARK_LOGO = 0xFF1F2229.toInt()

private class Drawing(
    private val icon: SourceIcon,
    private val style: Style,
    private val dark: Boolean,
    private val system: SystemColours,
) {
    private val outline = Outline(style)
    private val size = outline.scale

    /** No logo runs over the rim, except for those that always do. */
    private val logoScale = (style.logoSize / 100.0).let {
        if (icon.open || icon.reach == 0.0) it else min(it, 0.98 * outline.inside / size / icon.reach)
    }
    private val colourless = icon.appColours.isEmpty()

    fun icon(): DrawnIcon {
        val ground = ground()
        val behind = Backdrop(ground)
        val shadow = shadow(behind)
        // The standard shadow has faded out before the rim of the circle, others may reach it
        val clipped = style.shape != Shape.CIRCLE || style.logoSize > 100 || style.hasNight || shadow.stops[0].colour ushr 24 > 40
        val scale = (size * logoScale).toFloat()
        val ring = ring(behind)
        // Under a ring the ground ends a little earlier, or its colour would shine through at the rim
        val shape = outline.path(if (ring == null) 1.0 else 0.985)
        val layers = ArrayList<Layer>()

        ground.mapTo(layers) { Layer(Role.GROUND, shape, it) }
        layers += Layer(Role.LIGHT, shape, light(behind))
        icon.layers.filter { it.role == Role.SHADOW }.mapTo(layers) {
            Layer(Role.SHADOW, it.path, shadow, it.evenOdd, scale, clipped && !outline.adaptive)
        }
        if (!icon.open) ring?.let(layers::add)
        val paints = logo(behind)
        icon.layers.filter { it.role == Role.LOGO }.forEach { logo ->
            val path = if (icon.open) toRim(logo.path) else logo.path
            paints.mapTo(layers) { Layer(Role.LOGO, path, it, logo.evenOdd, scale) }
        }
        // A logo that runs out of the icon goes below the ring
        if (icon.open) ring?.let(layers::add)
        // The launcher cuts an adaptive icon. The preview has to do it itself
        return if (outline.adaptive) DrawnIcon(outline.clip, layers.map { it.copy(clipped = true) }, adaptive = true)
        else DrawnIcon(outline.clip.takeIf { clipped }, layers)
    }

    // Background

    private fun ground(): List<Paint> = when (style.ground) {
        Ground.ICON -> iconGround()
        Ground.APP -> {
            val colours = complete(groundColours(icon, style), style.groundCount) { allowed(it).inGamut() }
            listOf(groundPaint(ordered(colours)))
        }
        Ground.OWN -> listOf(groundPaint(style.groundColours.map(::oklab)))
        Ground.DARK -> listOf(shade(style.darkShade))
        Ground.LIGHT -> listOf(shade(style.lightShade))
        Ground.DAY_NIGHT -> listOf(shade(if (dark) style.darkShade else style.lightShade))
        Ground.SYSTEM -> {
            val tone = when (style.systemLook) {
                SystemLook.STRONG -> if (dark) 700 else 600
                SystemLook.SOFT -> if (dark) 800 else 100
            }
            listOf(systemPaint(style.groundCount, tone, style.groundSwapped, groundPlace()))
        }
    }

    /** The colours of the file, which are the ones of the real icon. */
    private fun iconGround(): List<Paint> {
        if (colourless && style.neutral != NEUTRAL_GREY) return listOf(Paint.Flat(style.neutral))
        val own = icon.layers.filter { it.role == Role.GROUND }.map { it.paint }
        val changed = style.strength != 100 || style.brightness != 0 || style.hue != 0
        return own.map { paint ->
            val colours = if (changed && !colourless) paint.recoloured { argb(allowed(style.changed(oklab(it)))) } else paint
            colours.scaled(size)
        }
    }

    /** A dark or light background with a share of the app's colour. */
    private fun shade(argb: Int): Paint {
        if (style.tint == 0 || colourless) return Paint.Flat(argb)
        val base = oklab(argb)
        val app = groundColours(icon, style)[0]
        // More than this would be a coloured background, no dark or light one. Very dark colours
        // cannot be told apart, so a dark background gets a little lighter
        val full = if (base.l < 0.6) Lab(base.l + 0.07, app.a * 0.45, app.b * 0.45) else Lab(base.l, app.a * 0.4, app.b * 0.4)
        return Paint.Flat(argb(mix(base, full, style.tint / 100.0)))
    }

    private fun groundPlace() = Place(style.groundForm, style.groundAngle) { outline.reach(it) * 0.92 }

    private fun groundPaint(colours: List<Lab>): Paint = paint(colours, style.groundSwapped, groundPlace())

    // Light and shadow

    private fun light(behind: Backdrop): Paint {
        // White can hardly be seen on something light
        val alpha = mix(0.167, 0.8, ((behind.lightness - 0.87) / (0.94 - 0.87)).coerceIn(0.0, 1.0))
        val at = MIDDLE + (412 - MIDDLE) * size
        return Paint.Radial(at.toFloat(), at.toFloat(), (897 * size).toFloat(), fade(WHITE, alpha))
    }

    private fun shadow(behind: Backdrop): Paint.Linear {
        // Black can hardly be seen on something dark
        val standard = mix(0.34, 0.12, ((behind.lightness - 0.18) / (0.45 - 0.18)).coerceIn(0.0, 1.0))
        val alpha = min(standard * style.shadow / 100, 0.6)
        // A larger logo does not get a longer shadow, there would be no room for it
        val end = MIDDLE + SHADOW_REACH * min(1.0, 1 / logoScale)
        return Paint.Linear(MIDDLE.toFloat(), MIDDLE.toFloat(), end.toFloat(), end.toFloat(), fade(BLACK, alpha))
    }

    private fun fade(colour: Int, alpha: Double) =
        listOf(Stop(0f, withAlpha(colour, (alpha * 255 + 0.5).toInt())), Stop(1f, withAlpha(colour, 0)))

    // Logo

    private fun logo(behind: Backdrop): List<Paint> = when (style.logo) {
        Logo.WHITE -> listOf(Paint.Flat(if (behind.contrast(WHITE) < 1.32) DARK_LOGO else WHITE))
        Logo.DARK -> listOf(Paint.Flat(if (behind.contrast(DARK_LOGO) < 1.6) WHITE else DARK_LOGO))
        Logo.AUTO -> listOf(Paint.Flat(plain(behind)))
        Logo.APP -> listOf(appLogo(behind))
        Logo.ICON ->
            if (colourless) listOf(appLogo(behind))
            else iconLogo(behind)
        Logo.OWN -> listOf(paint(style.logoColours.map(::oklab), style.logoSwapped, logoPlace()))
        Logo.SYSTEM -> {
            val tone = if (behind.light) 700 else if (behind.lightness > 0.35) 100 else 200
            listOf(systemPaint(style.logoCount, tone, style.logoSwapped, logoPlace()))
        }
    }

    /** White or dark, whichever reads better. */
    private fun plain(behind: Backdrop) = if (behind.light) DARK_LOGO else WHITE

    private fun appLogo(behind: Backdrop): Paint {
        // An app without colours is black or white
        if (colourless && style.neutral == NEUTRAL_GREY) return Paint.Flat(plain(behind))
        val colours = complete(logoColours(icon, style), style.logoCount) { it }
        return paint(ordered(behind.readable(colours).map(::oklab)), style.logoSwapped, logoPlace())
    }

    /** The colours at their places in the real icon, drawn together to the size of a logo. */
    private fun iconLogo(behind: Backdrop): List<Paint> {
        val paints = iconGround()
        val colours = paints.flatMap { it.colours() }.map { it or BLACK }.distinct()
        val read = colours.zip(behind.readable(colours.map(::oklab))).toMap()
        return paints.map { paint -> paint.recoloured { read.getValue(it) }.scaled(LOGO_REACH / RADIUS) }
    }

    /** A logo that runs out of the icon does so in every shape and size. */
    private fun toRim(path: String): String {
        if (style.shape == Shape.CIRCLE && logoScale == 1.0) return path
        val k = size * logoScale
        return transform(path, object : Mapping {
            override fun x(x: Double, y: Double) = place(x, y).first
            override fun y(x: Double, y: Double) = place(x, y).second

            private fun place(x: Double, y: Double): Pair<Double, Double> {
                if (hypot(x - MIDDLE, y - MIDDLE) < OPEN) return x to y
                // Straight on in the direction of the rim. Mostly that is up, down, left or right
                val angle = atan2(y - MIDDLE, x - MIDDLE)
                val straight = (angle / (PI / 2)).roundToInt() * PI / 2
                val way = if (abs(angle - straight) < 0.45) straight else angle
                val (rimX, rimY) = outline.rim(MIDDLE + (x - MIDDLE) * k, MIDDLE + (y - MIDDLE) * k, cos(way), sin(way))
                return MIDDLE + (rimX - MIDDLE) / k to MIDDLE + (rimY - MIDDLE) / k
            }
        }, decimals = 0)
    }

    private fun logoPlace() = Place(style.logoForm, style.logoAngle) { LOGO_REACH }

    /** Colours that follow the wallpaper. The steps between them are left to the phone. */
    private fun systemPaint(count: Int, tone: Int, swapped: Boolean, place: Place): Paint {
        val families = when (count) {
            1 -> return system.accent(1, tone)
            2 -> listOf(1, 3)
            else -> listOf(2, 1, 3)
        }
        val paints = (if (swapped) families.reversed() else families).map { system.accent(it, tone) }
        val closed = if (place.form == Form.SWEEP) paints + paints.first() else paints
        return place.paint(
            closed.mapIndexed { i, paint ->
                val offset = i / closed.lastIndex.toFloat()
                if (paint is Paint.Named) Stop(offset, paint.fallback, paint.resource) else Stop(offset, paint.at(0.0, 0.0))
            }
        )
    }

    // Ring

    private fun ring(behind: Backdrop): Layer? {
        // Only the launcher knows where the edge is
        if (outline.adaptive) return null
        val width = when (style.ring) {
            Ring.NONE -> return null
            Ring.THIN -> 0.045
            Ring.THICK -> 0.095
        }
        val colour = when (style.ringColour) {
            RingColour.WHITE -> WHITE
            RingColour.DARK -> DARK_LOGO
            RingColour.APP -> behind.readable(logoColours(icon, style).take(1))[0]
            RingColour.OWN -> style.ringOwn
        }
        return Layer(Role.RING, outline.path() + outline.path(1 - width), Paint.Flat(colour), evenOdd = true)
    }
}

/** Where a gradient lies. [reach] tells how far it goes from the middle in a direction (radians). */
private class Place(val form: Form, val angle: Int, val reach: (Double) -> Double)

private fun paint(colours: List<Lab>, swapped: Boolean, place: Place): Paint {
    val list = if (swapped) colours.reversed() else colours
    if (list.distinct().size == 1) return Paint.Flat(argb(list[0]))
    val steps = gradient(list, closed = place.form == Form.SWEEP).map(::argb)
    return place.paint(steps.mapIndexed { i, colour -> Stop(i / steps.lastIndex.toFloat(), colour) })
}

private fun Place.paint(stops: List<Stop>): Paint {
    val turn = Math.toRadians(angle.toDouble())
    val middle = MIDDLE.toFloat()
    return when (form) {
        Form.LINE -> {
            val dx = (cos(turn) * reach(turn)).toFloat()
            val dy = (sin(turn) * reach(turn)).toFloat()
            Paint.Linear(middle - dx, middle - dy, middle + dx, middle + dy, stops)
        }
        Form.CIRCLE -> Paint.Radial(middle, middle, reach(Math.PI / 4).toFloat(), stops)
        Form.SWEEP -> Paint.Sweep(middle, middle, turned(stops, angle / 360.0))
    }
}

/** A sweep always begins at the right. To begin elsewhere, its colours are moved along. */
private fun turned(stops: List<Stop>, by: Double): List<Stop> {
    // Between two colours of the system there is no value for a new stop
    if (by == 0.0 || stops.any { it.resource != 0 }) return stops
    val n = stops.size - 1
    val whole = Paint.Sweep(0f, 0f, stops)
    // The first and the last stop are the same colour, one of them is enough
    val moved = stops.take(n).map { it.copy(offset = (it.offset + by).mod(1.0).toFloat()) }.sortedBy { it.offset }
    if (moved[0].offset == 0f) return moved + moved[0].copy(offset = 1f)
    val angle = -by * 2 * Math.PI
    val seam = whole.at(cos(angle), sin(angle))
    return listOf(Stop(0f, seam)) + moved + Stop(1f, seam)
}

/** The same gradient, larger or smaller around the middle of the canvas. */
private fun Paint.scaled(k: Double): Paint {
    if (k == 1.0) return this
    fun at(v: Float) = (MIDDLE + (v - MIDDLE) * k).toFloat()
    return when (this) {
        is Paint.Flat, is Paint.Named -> this
        is Paint.Linear -> Paint.Linear(at(x0), at(y0), at(x1), at(y1), stops)
        is Paint.Radial -> Paint.Radial(at(cx), at(cy), (r * k).toFloat(), stops)
        is Paint.Sweep -> Paint.Sweep(at(cx), at(cy), stops)
    }
}

private fun Paint.colours(): List<Int> = when (this) {
    is Paint.Flat -> listOf(argb)
    is Paint.Named -> listOf(fallback)
    is Paint.Linear -> stops.map { it.colour }
    is Paint.Radial -> stops.map { it.colour }
    is Paint.Sweep -> stops.map { it.colour }
}

/** The same with other colours. [change] gets opaque ones, the alpha stays as it is. */
private fun Paint.recoloured(change: (Int) -> Int): Paint {
    fun new(argb: Int) = withAlpha(change(argb or BLACK), argb ushr 24)
    fun new(stops: List<Stop>) = stops.map { it.copy(colour = new(it.colour)) }
    return when (this) {
        is Paint.Flat -> Paint.Flat(new(argb))
        is Paint.Named -> this
        is Paint.Linear -> copy(stops = new(stops))
        is Paint.Radial -> copy(stops = new(stops))
        is Paint.Sweep -> copy(stops = new(stops))
    }
}
