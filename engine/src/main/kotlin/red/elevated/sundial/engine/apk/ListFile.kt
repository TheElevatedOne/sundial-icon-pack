package red.elevated.sundial.engine.apk

/** A list of tags without content, both as compiled XML and as text. */
internal class ListFile {

    private val xml = BinaryXml(emptyList()).open("resources")
    private val text = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")

    /** Without attributes there is nothing to say, and no tag. */
    fun tag(name: String, attributes: List<Pair<String, String>>) {
        if (attributes.isEmpty()) return
        xml.open(name)
        text.append("    <").append(name)
        for ((attribute, value) in attributes) {
            xml.set(attribute, value)
            text.append(' ').append(attribute).append("=\"")
            for (c in value) when (c) {
                '&' -> text.append("&amp;")
                '<' -> text.append("&lt;")
                '"' -> text.append("&quot;")
                else -> text.append(c)
            }
            text.append('"')
        }
        xml.close()
        text.append("/>\n")
    }

    fun compiled(): ByteArray = xml.close().build()

    fun text(): ByteArray = text.append("</resources>\n").toString().toByteArray()
}
