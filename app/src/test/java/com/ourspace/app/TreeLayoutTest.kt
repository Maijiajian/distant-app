package com.ourspace.app

import com.ourspace.app.data.TreeLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TreeLayoutTest {

    private fun boxOf(xPercent: Float, yPercent: Float, scale: Float): FloatArray {
        val cx = xPercent / 100f * TreeLayout.W
        val cy = yPercent / 100f * TreeLayout.H
        val w = TreeLayout.W * 0.135f * scale
        val h = w * 1.16f
        return floatArrayOf(cx - w / 2f, cy + h * 0.12f, cx + w / 2f, cy + h)
    }

    @Test
    fun spotsStayInsideTreeAndDoNotOverlapForSmallCounts() {
        for (count in intArrayOf(1, 3, 8, 14, 20)) {
            val r = TreeLayout.layout(count)
            assertEquals(count, r.spots.size)
            val boxes = r.spots.map { boxOf(it.xPercent, it.yPercent, r.scale) }
            boxes.forEach { b ->
                assertTrue("x0 out of tree: ${b[0]}", b[0] >= 0f)
                assertTrue("x1 out of tree: ${b[2]}", b[2] <= TreeLayout.W)
                assertTrue("below tree bottom: ${b[3]}", b[3] <= TreeLayout.H)
            }
            for (i in boxes.indices) for (j in i + 1 until boxes.size) {
                val a = boxes[i]
                val b = boxes[j]
                val ow = minOf(a[2], b[2]) - maxOf(a[0], b[0])
                val oh = minOf(a[3], b[3]) - maxOf(a[1], b[1])
                assertTrue("count=$count overlapping spots $i/$j", ow <= 1f || oh <= 1f)
            }
            // 越多的照片，挂饰只会越来越小
            assertTrue(r.scale in 0.3f..1f)
        }
    }

    @Test
    fun largeCountsShrinkInsteadOfFailing() {
        val r = TreeLayout.layout(40)
        assertEquals(40, r.spots.size)
        assertTrue("40 张应该缩小一些：${r.scale}", r.scale < 0.7f)
        assertTrue(r.spots.all { it.yPercent > 5f && it.yPercent < 95f })
    }

    @Test
    fun spotsAreDeterministic() {
        val a = TreeLayout.layout(10)
        val b = TreeLayout.layout(10)
        assertEquals(a.scale, b.scale, 0.0001f)
        a.spots.indices.forEach { i ->
            assertTrue(abs(a.spots[i].xPercent - b.spots[i].xPercent) < 0.001f)
            assertTrue(abs(a.spots[i].yPercent - b.spots[i].yPercent) < 0.001f)
        }
    }
}
