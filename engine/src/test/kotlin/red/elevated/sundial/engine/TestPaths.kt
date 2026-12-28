package red.elevated.sundial.engine

import red.elevated.sundial.engine.cut.Bits
import red.elevated.sundial.engine.cut.Point

/** The lines of a path that the engine wrote (M, l, c and z with whole numbers), curves as twelve short ones. */
internal fun flattened(path: String): List<List<Point>> {
    val loops = ArrayList<ArrayList<Point>>()
    var x = 0.0
    var y = 0.0
    for (piece in Regex("([Mlcz])([^Mlcz]*)").findAll(path)) {
        val n = Regex("-?\\d+").findAll(piece.groupValues[2]).map { it.value.toDouble() }.toList()
        when (piece.groupValues[1]) {
            "M" -> {
                x = n[0]
                y = n[1]
                loops += arrayListOf(Point(x, y))
            }
            "l" -> n.chunked(2).forEach { (dx, dy) ->
                x += dx
                y += dy
                loops.last() += Point(x, y)
            }
            "c" -> n.chunked(6).forEach { v ->
                for (i in 1..12) {
                    val t = i / 12.0
                    val s = 1 - t
                    loops.last() += Point(
                        x + 3 * s * s * t * v[0] + 3 * s * t * t * v[2] + t * t * t * v[4],
                        y + 3 * s * s * t * v[1] + 3 * s * t * t * v[3] + t * t * t * v[5],
                    )
                }
                x += v[4]
                y += v[5]
            }
        }
    }
    return loops
}

/** Which points of a picture of [size] px have their middle in a path: by counting the lines to the left of them. */
internal fun filled(path: String, size: Int): Bits {
    val out = Bits(size, size)
    val scale = CANVAS / size.toDouble()
    for (loop in flattened(path)) for (i in loop.indices) {
        val a = loop[i]
        val b = loop[(i + 1) % loop.size]
        for (y in 0 until size) {
            val at = (y + 0.5) * scale
            if (a.y <= at == b.y <= at) continue
            val x = a.x + (at - a.y) / (b.y - a.y) * (b.x - a.x)
            for (column in 0 until size) if ((column + 0.5) * scale > x) out.on[y * size + column] = !out.on[y * size + column]
        }
    }
    return out
}
