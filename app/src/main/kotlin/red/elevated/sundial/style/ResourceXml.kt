package red.elevated.sundial.style

import android.content.res.XmlResourceParser
import red.elevated.sundial.engine.XmlSource

/** Lets the engine read an XML file out of res/. */
class ResourceXml(private val parser: XmlResourceParser) : XmlSource {

    override fun next(): Int = parser.next()

    override val tag: String get() = parser.name

    override fun value(namespace: String?, attribute: String): String? =
        parser.getAttributeValue(namespace, attribute)
}
