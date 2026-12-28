package red.elevated.sundial.engine.apk

/** A value as Android stores it in compiled files: what kind it is, and 32 bits. */
internal data class Value(val type: Int, val data: Int) {

    companion object {
        const val STRING = 0x03

        fun reference(id: Int) = Value(0x01, id)
        fun string(number: Int) = Value(STRING, number)
        fun float(value: Float) = Value(0x04, java.lang.Float.floatToIntBits(value))

        /** Whole dp. */
        fun dp(value: Int) = Value(0x05, value shl 8 or 1)
        fun int(value: Int) = Value(0x10, value)
        fun boolean(value: Boolean) = Value(0x12, if (value) -1 else 0)
        fun colour(argb: Int) = Value(0x1C, argb)
    }
}

/** Attributes of Android with their fixed numbers, in ascending order. */
internal enum class Attribute(val id: Int) {
    LABEL(0x01010001),
    ICON(0x01010002),
    NAME(0x01010003),
    HAS_CODE(0x0101000C),
    EXPORTED(0x01010010),
    HEIGHT(0x01010155),
    WIDTH(0x01010159),
    TYPE(0x010101A1),
    CENTER_X(0x010101A2),
    CENTER_Y(0x010101A3),
    GRADIENT_RADIUS(0x010101A4),
    COLOR(0x010101A5),
    PIVOT_X(0x010101B5),
    PIVOT_Y(0x010101B6),
    MIN_SDK_VERSION(0x0101020C),
    VERSION_CODE(0x0101021B),
    VERSION_NAME(0x0101021C),
    TARGET_SDK_VERSION(0x01010270),
    ALLOW_BACKUP(0x01010280),
    SCALE_X(0x01010324),
    SCALE_Y(0x01010325),
    ROTATION(0x01010326),
    VIEWPORT_WIDTH(0x01010402),
    VIEWPORT_HEIGHT(0x01010403),
    FILL_COLOR(0x01010404),
    PATH_DATA(0x01010405),
    TRANSLATE_X(0x0101045A),
    TRANSLATE_Y(0x0101045B),
    START_X(0x01010510),
    START_Y(0x01010511),
    END_X(0x01010512),
    END_Y(0x01010513),
    OFFSET(0x01010514),
    FILL_TYPE(0x0101051E),
    ;

    /** As in an XML text: FILL_COLOR is fillColor. */
    val text: String = name.lowercase().split('_').let { words ->
        words[0] + words.drop(1).joinToString("") { it.replaceFirstChar(Char::uppercaseChar) }
    }
}
