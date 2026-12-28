package red.elevated.sundial.engine

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToLong

/** Appends a number with at most [decimals] (0 to 4) places, as short as possible. */
internal fun StringBuilder.number(value: Double, decimals: Int): StringBuilder {
    var unit = 1L
    repeat(decimals) { unit *= 10 }
    val scaled = (value * unit).roundToLong()
    if (scaled < 0) append('-')
    append(abs(scaled) / unit)
    var rest = abs(scaled) % unit
    if (rest == 0L) return this
    append('.')
    while (rest > 0) {
        unit /= 10
        append(rest / unit)
        rest %= unit
    }
    return this
}

/** Writes a path string piece by piece. Places are absolute, the text is mostly relative and so shorter. */
internal class PathWriter(private val decimals: Int = 0) {

    private val out = StringBuilder()
    private val unit = generateSequence(1.0) { it * 10 }.elementAt(decimals)
    private var command = ' '

    // Where the pen is after rounding, so that rounding errors do not add up
    private var penX = 0.0
    private var penY = 0.0
    private var startX = 0.0
    private var startY = 0.0

    fun move(x: Double, y: Double): PathWriter = apply {
        penX = round(x)
        penY = round(y)
        startX = penX
        startY = penY
        out.append('M').number(penX, decimals).append(',').number(penY, decimals)
        command = 'M'
    }

    fun line(x: Double, y: Double): PathWriter = apply { points('l', doubleArrayOf(x, y)) }

    fun quad(x1: Double, y1: Double, x: Double, y: Double): PathWriter =
        apply { points('q', doubleArrayOf(x1, y1, x, y)) }

    fun cubic(x1: Double, y1: Double, x2: Double, y2: Double, x: Double, y: Double): PathWriter =
        apply { points('c', doubleArrayOf(x1, y1, x2, y2, x, y)) }

    fun arc(rx: Double, ry: Double, turn: Double, large: Boolean, clockwise: Boolean, x: Double, y: Double): PathWriter =
        apply {
            out.append('a').number(rx, decimals).append(',').number(ry, decimals)
            out.append(' ').number(turn, 2).append(if (large) " 1" else " 0").append(if (clockwise) " 1 " else " 0 ")
            out.number(round(x) - penX, decimals).append(',').number(round(y) - penY, decimals)
            penX = round(x)
            penY = round(y)
            command = 'a'
        }

    fun close(): PathWriter = apply {
        out.append('z')
        penX = startX
        penY = startY
        command = 'z'
    }

    override fun toString() = out.toString()

    private fun round(value: Double) = (value * unit).roundToLong() / unit

    private fun points(letter: Char, places: DoubleArray) {
        if (command != letter) out.append(letter)
        for (i in places.indices) {
            val value = round(places[i]) - if (i % 2 == 0) penX else penY
            // A minus sign separates two numbers too. Exact zero needs no sign
            if ((i > 0 || command == letter) && (value * unit).roundToLong() >= 0) out.append(' ')
            out.number(value, decimals)
        }
        penX = round(places[places.size - 2])
        penY = round(places[places.size - 1])
        command = letter
    }
}

/** Reads a path string: gives each command with its numbers, relative or absolute as they are. */
private fun commands(path: String, action: (Char, DoubleArray) -> Unit) {
    var at = 0

    fun skip() {
        while (at < path.length && (path[at] == ' ' || path[at] == ',' || path[at] == '\n' || path[at] == '\t')) at++
    }

    fun number(flag: Boolean): Double {
        skip()
        val start = at
        if (flag) return (path[at++] - '0').toDouble()
        if (at < path.length && (path[at] == '-' || path[at] == '+')) at++
        var dot = false
        while (at < path.length) {
            val c = path[at]
            if (c == '.' && !dot) dot = true
            else if ((c == 'e' || c == 'E') && at + 1 < path.length) at++
            else if (c !in '0'..'9') break
            at++
        }
        return requireNotNull(path.substring(start, at).toDoubleOrNull()) { "no number at $start in path $path" }
    }

    skip()
    while (at < path.length) {
        var letter = path[at++]
        val count = when (letter.lowercaseChar()) {
            'z' -> 0
            'h', 'v' -> 1
            'm', 'l', 't' -> 2
            's', 'q' -> 4
            'c' -> 6
            'a' -> 7
            else -> throw IllegalArgumentException("unknown command $letter in path $path")
        }
        do {
            action(letter, DoubleArray(count) { number(flag = count == 7 && (it == 3 || it == 4)) })
            // More pairs after a move are lines
            if (letter == 'm') letter = 'l' else if (letter == 'M') letter = 'L'
            skip()
        } while (count > 0 && at < path.length && !path[at].isLetter())
    }
}

/** Points of a logo that are farther from the middle than this lie on the rim of the circle. */
internal const val OPEN = RADIUS - 8

/** How far the points of a path are from the middle of the canvas at most. */
internal fun farthest(path: String): Double {
    var most = 0.0
    transform(path, object : Mapping {
        override fun x(x: Double, y: Double): Double {
            most = maxOf(most, hypot(x - MIDDLE, y - MIDDLE))
            return x
        }

        override fun y(x: Double, y: Double) = y
    })
    return most
}

/** The path with all its points and handles moved. Arcs only work with a [Matrix]. */
internal fun transform(path: String, to: Mapping, decimals: Int = 1): String {
    val out = PathWriter(decimals)
    val matrix = to as? Matrix ?: Matrix.SAME
    val scale = matrix.scale
    val turn = Math.toDegrees(atan2(matrix.b, matrix.a))
    val mirrored = matrix.a * matrix.d - matrix.b * matrix.c < 0
    var x = 0.0
    var y = 0.0
    var startX = 0.0
    var startY = 0.0
    // The last handle of the curve before, which s and t mirror
    var handleX = 0.0
    var handleY = 0.0
    var before = ' '

    commands(path) { letter, n ->
        val kind = letter.lowercaseChar()
        val dx = if (letter == kind) x else 0.0
        val dy = if (letter == kind) y else 0.0
        if (kind == 'z') {
            out.close()
            x = startX
            y = startY
        } else {
            val endX = when (kind) {
                'v' -> x
                'h' -> n[0] + dx
                else -> n[n.size - 2] + dx
            }
            val endY = if (kind == 'h') y else n[n.size - 1] + dy
            val toX = to.x(endX, endY)
            val toY = to.y(endX, endY)

            fun smooth(kinds: String) {
                if (before !in kinds) {
                    handleX = x
                    handleY = y
                }
                handleX = 2 * x - handleX
                handleY = 2 * y - handleY
            }

            fun cubic(x1: Double, y1: Double, x2: Double, y2: Double) {
                out.cubic(to.x(x1, y1), to.y(x1, y1), to.x(x2, y2), to.y(x2, y2), toX, toY)
                handleX = x2
                handleY = y2
            }

            when (kind) {
                'm' -> {
                    out.move(toX, toY)
                    startX = endX
                    startY = endY
                }
                'l', 'h', 'v' -> out.line(toX, toY)
                'c' -> cubic(n[0] + dx, n[1] + dy, n[2] + dx, n[3] + dy)
                's' -> {
                    smooth("cs")
                    cubic(handleX, handleY, n[0] + dx, n[1] + dy)
                }
                'q', 't' -> {
                    if (kind == 't') smooth("qt") else {
                        handleX = n[0] + dx
                        handleY = n[1] + dy
                    }
                    out.quad(to.x(handleX, handleY), to.y(handleX, handleY), toX, toY)
                }
                'a' -> out.arc(
                    abs(n[0]) * scale, abs(n[1]) * scale, if (mirrored) turn - n[2] else turn + n[2],
                    n[3] != 0.0, (n[4] != 0.0) != mirrored, toX, toY,
                )
            }
            x = endX
            y = endY
        }
        before = kind
    }
    return out.toString()
}
