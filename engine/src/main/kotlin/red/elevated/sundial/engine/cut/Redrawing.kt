package red.elevated.sundial.engine.cut

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

// Every logo goes through the same hand: slightly round corners, no ragged edges, no hairlines, no
// tiny text. This is tools/redraw.py. The measures are points of the 208 canvas.

/** px of a finished logo for each point. */
private const val PX = MASTER / UNIT

/** Softness of the corners: a square corner gets a radius of about 1.9 times this. */
private const val ROUND = 1.7

/** The same for thin lines and narrow gaps, which would vanish otherwise. */
private const val FINE = 0.45

/** How wide a line should be. */
private const val LINE = 3.6

/** What stays free between two parts. */
private const val GAP = 2.6

/** Rows of letters lower than this are left out when there is something else to see. */
private const val SMALL_TEXT = 10.0

/** Leaves out rows of tiny letters and signs like (R). [scale]: points for each px. */
internal fun Bits.withoutSmallText(scale: Double): Bits {
    val parts = pieces(diagonal = true)
    if (parts.count < 4) return this
    val all = 1 until parts.count
    val total = parts.area.sum()
    val drop = BooleanArray(parts.count)
    fun high(i: Int) = parts.box[i].height
    val left = all.filter {
        high(it) * scale < SMALL_TEXT * 1.25 && parts.box[it].width * scale < SMALL_TEXT * 4 && parts.area[it] < 0.06 * total
    }.sortedBy { parts.box[it].left }.toMutableList()
    while (left.isNotEmpty()) {
        val row = Row(parts, left.removeAt(0))
        do {
            var grown = false
            val before = row.copy()
            for (i in left.toList()) {
                val box = parts.box[i]
                if (before.shared(box) > 0.45 * min(box.height, before.height) && before.distance(box) < 1.6 * before.highest && box.height < 2.4 * before.highest) {
                    row += i
                    left -= i
                    grown = true
                }
            }
        } while (grown)
        // Capitals and tall letters of the same word count too: a word stays or goes as a whole
        val beside = all.any {
            val box = parts.box[it]
            it !in row.members && it !in left && box.height < 2 * row.highest && row.shared(box) > 0.8 * row.height && row.distance(box) < 0.8 * row.highest
        }
        if (beside) continue
        val tall = row.highest * scale
        val letters = row.members.filter { high(it) * scale > 0.35 * tall }.map { high(it).toFloat() }
        val wide = (row.right - row.left) * scale
        if (letters.size >= 3 && tall < SMALL_TEXT * 1.25 && median(letters.toFloatArray()) * scale < SMALL_TEXT && wide > 1.8 * tall) {
            for (i in row.members) drop[i] = true
        } else if (row.members.size <= 2 && tall < 7.5 && wide < 9 && parts.count > 3) {
            // (R) and (TM): a tiny ring at the outside
            val i = row.members[0]
            val box = parts.box[i]
            val ring = Bits(box.width, box.height).map { parts.number[(box.top + it / box.width) * width + box.left + it % box.width] == i }
            if (ring.filled().count() > 1.25 * parts.area[i] && row.members.sumOf { parts.area[it] } < 0.03 * total) {
                for (k in row.members) drop[k] = true
            }
        }
    }
    if (drop.none { it } || all.sumOf { if (drop[it]) 0 else parts.area[it] } < 0.5 * total) return this
    return map { on[it] && !drop[parts.number[it]] }
}

/** Pieces beside each other, perhaps the letters of a word. */
private class Row(private val parts: Pieces, first: Int) {
    val members = arrayListOf(first)
    var left = parts.box[first].left
    var top = parts.box[first].top
    var right = parts.box[first].right
    var bottom = parts.box[first].bottom
    var highest = parts.box[first].height
    val height get() = bottom - top

    operator fun plusAssign(i: Int) {
        val box = parts.box[i]
        members += i
        left = min(left, box.left)
        top = min(top, box.top)
        right = max(right, box.right)
        bottom = max(bottom, box.bottom)
        highest = max(highest, box.height)
    }

    fun copy() = Row(parts, members[0]).also { for (i in members.drop(1)) it += i }

    /** How much of the height both have in common. */
    fun shared(box: Box) = min(bottom, box.bottom) - max(top, box.top)

    /** Room between the two to the left or to the right, below 0 if they lie over each other. */
    fun distance(box: Box) = max(box.left - right, left - box.right)
}

/** What is narrower than [width]. */
private fun Bits.thin(width: Double): Bits {
    val radius = (width / 2).toFloat()
    val inner = depth().bits { it > radius }.away()
    return map { on[it] && inner.data[it] > radius + 0.8f }
}

/** Hairlines become as wide as [LINE], where there is room for it. */
private fun Bits.stronger(): Bits {
    val radius = LINE * PX / 2
    val depth = depth()
    val inner = depth.bits { it > radius }.away()
    val thin = map { on[it] && inner.data[it] > radius + 0.8 }
    if (!thin.any()) return this
    // Gaps that would become too narrow stay free
    val least = ((GAP / 2 + LINE / 4) * PX).toFloat()
    val wide = away().bits { it > least }.away()
    val close = map { !on[it] && wide.data[it] > least }
    val out = map { on[it] }
    val parts = thin.pieces(diagonal = true)
    for (i in 1 until parts.count) {
        val box = parts.box[i]
        // The tip of a corner is no line
        if (parts.area[i] < (LINE * PX) * (LINE * PX) * 0.25 || box.longest < 1.6 * LINE * PX) continue
        val depths = FloatArray(parts.area[i])
        var n = 0
        for (y in box.top until box.bottom) for (x in box.left until box.right) {
            if (parts.number[y * width + x] == i) depths[n++] = depth.data[y * width + x]
        }
        val more = min(radius - percentile(depths, 88.0), 1.3 * PX)
        if (more < 0.6) continue
        val room = more.toInt() + 2
        val left = max(box.left - room, 0)
        val top = max(box.top - room, 0)
        val window = Bits(min(box.right + room, width) - left, min(box.bottom + room, height) - top)
        fun place(k: Int) = (top + k / window.width) * width + left + k % window.width
        val away = window.map { parts.number[place(it)] == i }.away()
        for (k in away.data.indices) if (away.data[k] <= more && !close.on[place(k)]) out.on[place(k)] = true
    }
    return out
}

/** The logo redrawn, and how much of it changed. [logo] has its final size. */
internal fun redrawn(logo: Plane): Pair<Plane, Double> {
    val box = logo.bits { it > 0.02f }.box() ?: return logo to 0.0
    val room = (4 * ROUND * PX).toInt()
    // The logo may run beyond the canvas: its edge there goes on
    val left = box.left - room
    val top = box.top - room
    val part = logo.part(left, top, box.width + 2 * room, box.height + 2 * room, edge = true)
    val before = part.bits { it > 0.5f }
    val stronger = before.stronger()
    // Without specks and pinholes
    val least = 2.2 * PX * PX
    val specks = stronger.pieces(diagonal = true)
    val clean = stronger.map { stronger.on[it] && specks.area[specks.number[it]] >= least }
    val holes = (!clean).pieces(diagonal = true)
    val solid = clean.map { clean.on[it] || holes.area[holes.number[it]] < least }

    val drawn = Plane(part.width, part.height, FloatArray(part.data.size) {
        if (solid.on[it] == before.on[it]) part.data[it] else if (solid.on[it]) 1f else 0f
    })
    val soft = drawn.blur(ROUND * PX)
    val fine = drawn.blur(FINE * PX)
    // Only lines and gaps, not the tips of corners: those are what gets round
    val narrow = solid.thin(2.6 * ROUND * PX) or (!solid).thin(2.3 * ROUND * PX)
    val parts = narrow.pieces(diagonal = true)
    val lines = BooleanArray(parts.count) {
        it > 0 && parts.box[it].longest > 3.4 * ROUND * PX && parts.area[it] > (1.5 * ROUND * PX) * (1.5 * ROUND * PX)
    }
    val share = narrow.map { lines[parts.number[it]] }.away().map { if (it < 0.8 * ROUND * PX) 1f else 0f }.blur(0.6 * ROUND * PX)
    val out = Plane(part.width, part.height, FloatArray(part.data.size) {
        val level = soft.data[it] * (1 - share.data[it]) + fine.data[it] * share.data[it]
        ((level - 0.5f) * 5 + 0.5f).coerceIn(0f, 1f)
    })
    val changed = out.data.indices.count { out.data[it] > 0.5f != before.on[it] }
    return out.part(-left, -top, logo.width, logo.height) to changed / max(before.count(), 1).toDouble()
}
