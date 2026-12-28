package red.elevated.sundial.engine

import java.io.StringReader
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants

/** An XML text file, read the way Android gives out the compiled one. */
class TextXml(text: String) : XmlSource {

    private val reader = XMLInputFactory.newInstance().apply {
        setProperty(XMLInputFactory.SUPPORT_DTD, false)
    }.createXMLStreamReader(StringReader(text))

    override fun next(): Int = when (reader.next()) {
        XMLStreamConstants.START_ELEMENT -> XmlSource.START_TAG
        XMLStreamConstants.END_ELEMENT -> XmlSource.END_TAG
        XMLStreamConstants.END_DOCUMENT -> XmlSource.END_DOCUMENT
        else -> 4
    }

    override val tag: String get() = reader.localName

    override fun value(namespace: String?, attribute: String): String? {
        val value = (0 until reader.attributeCount).firstOrNull {
            reader.getAttributeLocalName(it) == attribute && reader.getAttributeNamespace(it).orEmpty() == namespace.orEmpty()
        }?.let(reader::getAttributeValue) ?: return null
        // A compiled color always has its alpha, and no zeros at the beginning
        if (!value.startsWith("#")) return value
        val digits = value.drop(1).let { if (it.length < 6) it.map { c -> "$c$c" }.joinToString("") else it }
        return "#" + (if (digits.length == 6) "ff$digits" else digits).toLong(16).toString(16)
    }
}
