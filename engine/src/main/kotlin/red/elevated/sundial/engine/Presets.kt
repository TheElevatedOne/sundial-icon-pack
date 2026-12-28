package red.elevated.sundial.engine

/** A ready-made look. The app shows a name of its own for each [id]. */
class Preset(val id: String, val style: Style)

object Presets {
    val all: List<Preset> = listOf(
        Preset("standard", Style()),
        Preset("one_colour", Style(ground = Ground.APP, groundCount = 1)),
        Preset("two_colours", Style(ground = Ground.APP, groundCount = 2)),
        Preset("three_colours", Style(ground = Ground.APP, groundCount = 3)),
        Preset("dark", Style(ground = Ground.DARK, logo = Logo.ICON)),
        Preset("light", Style(ground = Ground.LIGHT, logo = Logo.ICON)),
        Preset("day_night", Style(ground = Ground.DAY_NIGHT, logo = Logo.ICON)),
        Preset("system", Style(ground = Ground.SYSTEM, logo = Logo.SYSTEM, systemLook = SystemLook.SOFT)),
        Preset("black_white", Style(ground = Ground.DARK, logo = Logo.WHITE)),
        Preset("deep", Style(ground = Ground.DARK, tint = 100, logo = Logo.APP)),
        Preset("pastel", Style(ground = Ground.LIGHT, tint = 100, logo = Logo.APP)),
        Preset("tone_on_tone", Style(ground = Ground.APP, groundCount = 1, logo = Logo.APP)),
    )
}
