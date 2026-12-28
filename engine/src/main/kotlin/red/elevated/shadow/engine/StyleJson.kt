package red.elevated.shadow.engine

import kotlin.math.roundToInt

/** One line of JSON. Colours are written as "#RRGGBB", choices by their name. */
internal fun writeStyle(style: Style): String {
    val s = style.checked()
    val fields = listOf(
        "ground" to s.ground.name,
        "groundCount" to s.groundCount,
        "groundColours" to s.groundColours.map(::hex),
        "darkShade" to hex(s.darkShade),
        "lightShade" to hex(s.lightShade),
        "tint" to s.tint,
        "groundForm" to s.groundForm.name,
        "groundAngle" to s.groundAngle,
        "groundSwapped" to s.groundSwapped,
        "logo" to s.logo.name,
        "logoCount" to s.logoCount,
        "logoColours" to s.logoColours.map(::hex),
        "logoForm" to s.logoForm.name,
        "logoAngle" to s.logoAngle,
        "logoSwapped" to s.logoSwapped,
        "logoSize" to s.logoSize,
        "strength" to s.strength,
        "brightness" to s.brightness,
        "hue" to s.hue,
        "neutral" to hex(s.neutral),
        "systemLook" to s.systemLook.name,
        "shape" to s.shape.name,
        "corner" to s.corner,
        "size" to s.size,
        "ring" to s.ring.name,
        "ringColour" to s.ringColour.name,
        "ringOwn" to hex(s.ringOwn),
        "shadow" to s.shadow,
    )
    // Names and colours have no characters that would need an escape
    fun text(value: Any): String = when (value) {
        is String -> "\"$value\""
        is List<*> -> value.joinToString(",", "[", "]") { "\"$it\"" }
        else -> value.toString()
    }
    return fields.joinToString(",", "{", "}") { (name, value) -> "\"$name\":${text(value)}" }
}

internal fun readStyle(text: String): Style? {
    val json = try {
        JsonReader(text).read() as? Map<*, *> ?: return null
    } catch (_: IllegalArgumentException) {
        return null
    }
    val standard = Style()

    fun number(name: String, default: Int) = (json[name] as? Double)?.takeIf { it.isFinite() }?.roundToInt() ?: default
    fun flag(name: String, default: Boolean) = json[name] as? Boolean ?: default
    fun colour(name: String, default: Int) = unhex(json[name]) ?: default
    fun colours(name: String, default: List<Int>) =
        (json[name] as? List<*>)?.mapNotNull(::unhex)?.ifEmpty { null } ?: default

    return Style(
        ground = choice(json["ground"], standard.ground),
        groundCount = number("groundCount", standard.groundCount),
        groundColours = colours("groundColours", standard.groundColours),
        darkShade = colour("darkShade", standard.darkShade),
        lightShade = colour("lightShade", standard.lightShade),
        tint = number("tint", standard.tint),
        groundForm = choice(json["groundForm"], standard.groundForm),
        groundAngle = number("groundAngle", standard.groundAngle),
        groundSwapped = flag("groundSwapped", standard.groundSwapped),
        logo = choice(json["logo"], standard.logo),
        logoCount = number("logoCount", standard.logoCount),
        logoColours = colours("logoColours", standard.logoColours),
        logoForm = choice(json["logoForm"], standard.logoForm),
        logoAngle = number("logoAngle", standard.logoAngle),
        logoSwapped = flag("logoSwapped", standard.logoSwapped),
        logoSize = number("logoSize", standard.logoSize),
        strength = number("strength", standard.strength),
        brightness = number("brightness", standard.brightness),
        hue = number("hue", standard.hue),
        neutral = colour("neutral", standard.neutral),
        systemLook = choice(json["systemLook"], standard.systemLook),
        shape = choice(json["shape"], standard.shape),
        corner = number("corner", standard.corner),
        size = number("size", standard.size),
        ring = choice(json["ring"], standard.ring),
        ringColour = choice(json["ringColour"], standard.ringColour),
        ringOwn = colour("ringOwn", standard.ringOwn),
        shadow = number("shadow", standard.shadow),
    ).checked()
}

private inline fun <reified T : Enum<T>> choice(value: Any?, default: T): T =
    enumValues<T>().find { it.name == value } ?: default

private fun hex(argb: Int): String {
    val digits = (argb and 0xFFFFFF).toString(16).uppercase()
    return "#" + "0".repeat(6 - digits.length) + digits
}

private fun unhex(value: Any?): Int? =
    (value as? String)?.removePrefix("#")?.takeIf { it.length == 6 }?.toIntOrNull(16)?.let { it or BLACK }
