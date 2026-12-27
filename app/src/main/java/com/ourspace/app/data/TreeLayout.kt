package com.ourspace.app.data

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 照片树的摆放算法（与网页版 app.js 中的实现保持一致）：
 * 六层手绘树 -> 27 个手工悬挂位 + 低差异序列生成位 + 每层密集网格，逐个找离名义位置最近、
 * 且不与已挂照片重叠的空位；放不下就整体缩小一档重排。
 */
object TreeLayout {
    const val W = 640f
    const val H = 800f
    private const val GOLDEN = 0.6180339887498949
    private const val MAX_BOTTOM = H * 0.88f
    private const val STRING_INSET = 0.12f
    private const val BOX_GAP = 3f
    private const val BOX_W = W * 0.135f
    private const val BOX_H = BOX_W * 1.16f
    private val TIER_SLOT_COUNTS = intArrayOf(1, 2, 3, 5, 7, 9)

    data class Spot(val xPercent: Float, val yPercent: Float)

    data class Result(val scale: Float, val spots: List<Spot>)

    private class Tier(val top: Float, val bottom: Float, val left: Float, val right: Float)

    private class Point(val x: Float, val y: Float)

    private class Box(val x0: Float, val y0: Float, val x1: Float, val y1: Float)

    private class Attempt(val scale: Float, val tolerance: Float)

    private val TIERS = arrayOf(
        Tier(121.6f, 160.2f, 286.9f, 368.3f),
        Tier(186.4f, 232.0f, 233.1f, 411.1f),
        Tier(258.2f, 303.7f, 193.0f, 445.6f),
        Tier(332.7f, 387.9f, 150.3f, 484.2f),
        Tier(429.3f, 492.8f, 97.8f, 538.0f),
        Tier(527.3f, 605.9f, 52.3f, 579.4f)
    )

    private val HAND_SLOTS: List<Point> = ArrayList<Point>().also { slots ->
        TIERS.forEachIndexed { ti, tier ->
            val count = TIER_SLOT_COUNTS[ti]
            for (i in 0 until count) {
                val f = when {
                    count == 1 -> 0.5f
                    count == 2 -> if (i == 0) 0.22f else 0.78f
                    count == 3 -> floatArrayOf(0.16f, 0.5f, 0.84f)[i]
                    else -> 0.06f + 0.88f * i / (count - 1)
                }
                val jx = (((i * 13 + ti * 7) % 5) - 2) * 0.9f
                val jy = (i * 11 + ti * 5) % 9
                slots.add(Point(tier.left + (tier.right - tier.left) * f + jx, tier.bottom + jy - 2f))
            }
        }
    }

    private val CANDIDATES: List<Point> = ArrayList<Point>().also { list ->
        val seen = HashSet<Long>()
        fun push(x: Float, y: Float) {
            val key = (x * 2).roundToInt().toLong() * 100_000L + (y * 2).roundToInt().toLong()
            if (seen.add(key)) list.add(Point(x, y))
        }
        HAND_SLOTS.forEach { push(it.x, it.y) }
        for (i in HAND_SLOTS.size until HAND_SLOTS.size + 110) extraSlot(i)?.let { push(it.x, it.y) }
        val step = 14f
        TIERS.forEach { tier ->
            val left = tier.left + 22f
            val right = tier.right - 22f
            val yLimit = min(tier.bottom + 120f, MAX_BOTTOM - BOX_H)
            var y = tier.top + 12f
            while (y <= yLimit) {
                var x = left
                while (x <= right + 0.01f) {
                    push(x, y)
                    x += step
                }
                y += step
            }
        }
    }

    private val ATTEMPTS: List<Attempt> = ArrayList<Attempt>().also { arr ->
        var s = 1f
        while (s >= 0.4f - 1e-6f) {
            arr.add(Attempt((s * 100).roundToInt() / 100f, 0f))
            s -= 0.06f
        }
        arr.add(Attempt(0.5f, 0.08f))
        arr.add(Attempt(0.42f, 0.14f))
        arr.add(Attempt(0.36f, 0.2f))
        arr.add(Attempt(0.32f, 0.35f))
    }

    private val orderCache = HashMap<Long, IntArray>()

    private fun extraSlot(index: Int): Point? {
        val extra = index - HAND_SLOTS.size
        if (extra < 0) return null
        val ti = extra % TIERS.size
        val wave = extra / TIERS.size
        if (wave > 40) return null
        val tier = TIERS[ti]
        val seed = 0.5 + (wave + 1) * GOLDEN + ti * 0.173
        val fx = (seed - Math.floor(seed)).toFloat()
        val margin = 0.045f
        val x = tier.left + (tier.right - tier.left) * (margin + (1f - margin * 2f) * fx)
        val row = wave % 8
        val sub = wave / 8
        val jitter = ((index * 37) % 5) - 2
        val y = tier.bottom + 9f + row * 5.6f + min(sub, 12) * 1.8f + (jitter + 2) * 0.35f
        return Point(x, y)
    }

    private fun slotOf(index: Int): Point = if (index < HAND_SLOTS.size) HAND_SLOTS[index] else extraSlot(index) ?: HAND_SLOTS[0]

    private fun candidateOrder(nx: Float, ny: Float): IntArray {
        val key = (nx * 2).roundToInt().toLong() * 100_000L + (ny * 2).roundToInt().toLong()
        orderCache[key]?.let { return it }
        val order = CANDIDATES.indices.sortedBy { idx ->
            val c = CANDIDATES[idx]
            abs(c.x - nx) + abs(c.y - ny) * 1.3f
        }.toIntArray()
        if (orderCache.size > 240) orderCache.clear()
        orderCache[key] = order
        return order
    }

    private fun overlapArea(a: Box, b: Box): Float {
        val w = min(a.x1, b.x1) - max(a.x0, b.x0)
        val h = min(a.y1, b.y1) - max(a.y0, b.y0)
        return if (w <= 0f || h <= 0f) 0f else w * h
    }

    private fun boxesOverlap(a: Box, b: Box): Boolean =
        !(a.x1 + BOX_GAP <= b.x0 || b.x1 + BOX_GAP <= a.x0 || a.y1 + BOX_GAP <= b.y0 || b.y1 + BOX_GAP <= a.y0)

    private fun findSpot(nominal: Point, scale: Float, tolerance: Float, placed: List<Box>): Pair<Point, Box>? {
        val w = BOX_W * scale
        val h = BOX_H * scale
        val region = max(1f, w * h * (1f - STRING_INSET))
        var fallback: Pair<Point, Box>? = null
        for (idx in candidateOrder(nominal.x, nominal.y)) {
            val c = CANDIDATES[idx]
            val box = Box(c.x - w / 2f, c.y + h * STRING_INSET, c.x + w / 2f, c.y + h)
            if (box.x0 < 2f || box.x1 > W - 2f || box.y1 > MAX_BOTTOM || box.y0 < 110f) continue
            var worst = 0f
            var bad = false
            for (p in placed) {
                if (!boxesOverlap(box, p)) continue
                if (tolerance <= 0f) { bad = true; break }
                worst = max(worst, overlapArea(box, p) / region)
                if (worst > tolerance) { bad = true; break }
            }
            if (bad) continue
            if (worst == 0f) return Point(c.x, c.y) to box
            if (fallback == null) fallback = Point(c.x, c.y) to box
        }
        return fallback
    }

    fun layout(count: Int): Result {
        if (count <= 0) return Result(1f, emptyList())
        for (attempt in ATTEMPTS) {
            val placed = ArrayList<Box>(count)
            val spots = ArrayList<Spot>(count)
            var ok = true
            for (i in 0 until count) {
                val found = findSpot(slotOf(i), attempt.scale, attempt.tolerance, placed)
                if (found == null) { ok = false; break }
                placed.add(found.second)
                spots.add(Spot(found.first.x / W * 100f, found.first.y / H * 100f))
            }
            if (ok) return Result(attempt.scale, spots)
        }
        val spots = (0 until count).map {
            val p = slotOf(it)
            Spot(p.x / W * 100f, p.y / H * 100f)
        }
        return Result(0.42f, spots)
    }
}
