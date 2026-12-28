package red.elevated.sundial.engine.cut

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** A disc or a square with round corners in the middle of the picture. [least]: share of the picture that it covers. */
internal fun Bits.isPlate(least: Double): Boolean {
    val solid = filled()
    if (solid.count() < least * size) return false
    val box = solid.box() ?: return false
    val ratio = box.width / box.height.toDouble()
    if (ratio <= 0.86 || ratio >= 1.16) return false
    if (abs(box.middleX / width - 0.5) > 0.09 || abs(box.middleY / height - 0.5) > 0.09) return false
    val n = 128
    val shape = solid.part(box).plane().resized(n, n).data
    // |x|^p + |y|^p < 1 goes from the disc (p = 2) to the full square
    return doubleArrayOf(2.0, 2.5, 3.2, 4.2, 6.0, 10.0, 40.0).any { power ->
        val axis = DoubleArray(n) { abs((2.0 * it / (n - 1) - 1) * 127 / 128).pow(power) }
        var both = 0.0
        var either = 0.0
        for (i in shape.indices) {
            val ideal = if (axis[i % n] + axis[i / n] <= 1) 1f else 0f
            both += min(shape[i], ideal)
            either += max(shape[i], ideal)
        }
        both / either > 0.962
    }
}

/** Whether the inside repeats the outside in small. Then it is a ring or a frame, and no plate with a logo on it. */
internal fun isRing(outer: Bits, inner: Bits): Boolean {
    val out = outer.box() ?: return false
    val into = inner.box() ?: return false
    val a = outer.part(out).plane().resized(96, 96).data
    val b = inner.part(into).plane().resized(96, 96).data
    val alike = a.indices.sumOf { min(a[it], b[it]).toDouble() } / a.indices.sumOf { max(a[it], b[it]).toDouble() }
    val centred = abs(out.middleY - into.middleY) < 0.12 * out.height && abs(out.middleX - into.middleX) < 0.12 * out.width
    val form = ln(out.width / out.height.toDouble() * into.height / into.width)
    return alike > 0.86 && centred && abs(form) < 0.22
}

/**
 * Leaves out ribbons, badges ("2026", "PRO", "+") and flags that hang at the rim of the icon beside the logo.
 *
 * @param body the icon itself: the whole picture, or the plate in it
 */
internal fun Bits.withoutBadges(body: Bits): Bits {
    val groups = grown(5).pieces(diagonal = true)
    if (groups.count < 3) return this
    val frame = body.box() ?: return this
    val room = 0.022 * WORK
    val area = IntArray(groups.count)
    val beyond = IntArray(groups.count)
    val inner = body.shrunk(4, open = true)
    val left = IntArray(groups.count) { width }
    val top = IntArray(groups.count) { height }
    val right = IntArray(groups.count)
    val bottom = IntArray(groups.count)
    for (i in on.indices) {
        if (!on[i]) continue
        val group = groups.number[i]
        area[group]++
        if (!inner.on[i]) beyond[group]++
        left[group] = min(left[group], i % width)
        right[group] = max(right[group], i % width + 1)
        top[group] = min(top[group], i / width)
        bottom[group] = max(bottom[group], i / width + 1)
    }
    val sides = IntArray(groups.count) {
        listOf(left[it] < frame.left + room, top[it] < frame.top + room, right[it] > frame.right - 1 - room, bottom[it] > frame.bottom - 1 - room)
            .count { near -> near && area[it] > 0 }
    }
    val all = 1 until groups.count
    val main = all.filter { sides[it] < 2 && beyond[it] < 30 }.maxByOrNull { area[it] } ?: return this
    val hanging = all.filter { it != main && (sides[it] >= 2 || beyond[it] >= 30 && area[it] < 0.35 * area[main]) }
    if (hanging.isEmpty() || hanging.size > 2 || hanging.sumOf { area[it] } > 1.4 * area[main]) return this
    return map { on[it] && groups.number[it] !in hanging }
}
