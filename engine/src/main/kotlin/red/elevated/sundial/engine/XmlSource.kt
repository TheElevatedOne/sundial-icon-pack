package red.elevated.sundial.engine

/**
 * The calls of XmlPullParser that are needed to read icons. On Android it is only a wrapper:
 *
 *     class ResourceXml(private val parser: XmlResourceParser) : XmlSource {
 *         override fun next() = parser.next()
 *         override val tag: String get() = parser.name
 *         override fun value(namespace: String?, attribute: String): String? =
 *             parser.getAttributeValue(namespace, attribute)
 *     }
 */
interface XmlSource {

    /** Goes to the next event, one of the numbers below, as in XmlPullParser. Others are ignored. */
    fun next(): Int

    /** Name of the tag that has just started or ended. */
    val tag: String

    /** Value of an attribute of the tag that has just started. */
    fun value(namespace: String?, attribute: String): String?

    companion object {
        const val END_DOCUMENT = 1
        const val START_TAG = 2
        const val END_TAG = 3
        const val ANDROID = "http://schemas.android.com/apk/res/android"
    }
}
