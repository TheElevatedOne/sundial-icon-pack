package red.elevated.sundial.engine

/** Icon files in the format of tools/vector.py, with drawings made up for the tests. */
object TestIcons {

    private const val NS = "xmlns:android=\"http://schemas.android.com/apk/res/android\""
    private const val CIRCLE = "M1040,158a882,882 0 1 0 1,0z"

    private const val CROSS = "M940,640l200 0 0 300 300 0 0 200-300 0 0 300-200 0 0-300-300 0 0-200 300 0z"
    private const val CROSS_SHADOW = "M1140,640l738 738-500 500-738-738 0-200z"

    // Runs out of the icon at the bottom, like the f of Facebook
    private const val STEM = "M940,600l300 0 0 200-100 0 0 1116c-66 7-134 7-200 0z"

    private const val RING = "M1040,560a480,480 0 1 0 1,0zm0,200a280,280 0 1 1-1,0z"

    private fun gradient(text: String) = "<gradient $NS $text</gradient>"

    private fun item(offset: Double, colour: String) = "<item android:offset=\"$offset\" android:color=\"$colour\"/>"

    val gradients: Map<String, String> = mapOf(
        "icon_light" to gradient(
            "android:type=\"radial\" android:centerX=\"412\" android:centerY=\"412\" android:gradientRadius=\"897\">" +
                item(0.0, "#2BFFFFFF") + item(1.0, "#00FFFFFF")
        ),
        "icon_shadow" to gradient(
            "android:type=\"linear\" android:startX=\"1040\" android:startY=\"1040\" android:endX=\"1508\" android:endY=\"1508\">" +
                item(0.0, "#1F000000") + item(1.0, "#00000000")
        ),
        "spot_f80" to gradient(
            "android:type=\"radial\" android:centerX=\"0\" android:centerY=\"0\" android:gradientRadius=\"1000\">" +
                item(0.0, "#FF8800") + item(0.5, "#80FF8800") + item(1.0, "#00FF8800")
        ),
        "ramp_82f" to gradient(
            "android:type=\"linear\" android:startX=\"0\" android:startY=\"0\" android:endX=\"1000\" android:endY=\"0\">" +
                item(0.0, "#008822FF") + item(1.0, "#8822FF")
        ),
    )

    val paints = PaintCache { TextXml(gradients.getValue(it.removePrefix("@color/"))) }

    /** @param over the lines between the flat ground and the light */
    fun text(colours: String, ground: String, logo: String, shadow: String = CROSS_SHADOW, over: String = "") = """
        <vector $NS android:name="$colours" android:width="48dp" android:height="48dp"
            android:viewportWidth="2080" android:viewportHeight="2080">
        <path android:name="ground" android:pathData="$CIRCLE" android:fillColor="$ground"/>$over
        <path android:name="light" android:pathData="$CIRCLE" android:fillColor="@color/icon_light"/>
        <path android:name="shadow" android:pathData="$shadow" android:fillColor="@color/icon_shadow"/>
        <path android:name="logo" android:pathData="$logo" android:fillColor="#FFFFFF"/>
        </vector>
    """.trimIndent()

    private const val SPOT = "\n<group android:translateX=\"500\" android:translateY=\"400\" android:scaleX=\"0.9\" android:scaleY=\"0.9\">" +
        "<path android:name=\"ground\" android:pathData=\"M-380,711a980,980 0 1 0 1960,0a980,980 0 1 0-1960,0z\" android:fillColor=\"@color/spot_f80\"/></group>"
    private const val RAMP = "\n<group android:translateX=\"300\" android:translateY=\"1040\" android:scaleX=\"1.5\" android:scaleY=\"1.5\" android:rotation=\"30\">" +
        "<path android:name=\"ground\" android:pathData=\"M0,0a588,588 0 1 0 1176,0a588,588 0 1 0-1176,0z\" android:fillColor=\"@color/ramp_82f\"/></group>"

    val files: Map<String, String> = mapOf(
        "green_cross" to text("25D366", "#25D366", CROSS),
        "yellow_ring" to text("FFC001", "#FFC001", RING),
        "navy_cross" to text("001E50", "#0052C0", CROSS),
        "blue_stem" to text("0866FF", "#0866FF", STEM),
        "grey_cross" to text("-", "#666C74", CROSS),
        "two" to text("D83B01,2B88D8", "#D83B01", RING, over = SPOT),
        "four" to text("E84435,4285F4,FBBC04,34A853", "#E84435", CROSS, over = SPOT + RAMP),
    )

    val all: List<SourceIcon> = files.map { (name, text) -> read(name, text) }

    fun read(name: String, text: String) = SourceIcon.read(name, TextXml(text), paints)

    operator fun get(name: String): SourceIcon = all.first { it.name == name }
}
