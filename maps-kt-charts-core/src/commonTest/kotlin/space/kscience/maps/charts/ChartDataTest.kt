package space.kscience.maps.charts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ChartDataTest {
    @Test
    fun xyFactoriesOwnInputsAndExposeAnIndexedView() {
        val source = mutableListOf(ChartPoint(-2.0, -3.0), ChartPoint(1.0, 4.0))
        val data = xyData(source)
        source[0] = ChartPoint(100.0, 100.0)

        assertEquals(2, data.size)
        assertEquals(-2.0, data.xAt(0))
        assertEquals(-3.0, data.yAt(0))
        assertEquals(ChartBounds(ChartRange(-2.0, 1.0), ChartRange(-3.0, 4.0)), data.bounds)
        assertTrue(data.sortedByX)
        assertEquals(0, data.indexOfSample(data.sampleIdAt(0)))
        assertSame(data.points[0], data.points[0])
    }

    @Test
    fun xyArraysAndSelectorsPreserveOrderAndAllowDuplicates() {
        val arrayData = xyData(doubleArrayOf(2.0, 1.0, 1.0), doubleArrayOf(-1.0, 2.0, 3.0))
        val itemData = xyData(listOf("a", "b"), { if (it == "a") 2.0 else 1.0 }, { it.length.toDouble() })

        assertFalse(arrayData.sortedByX)
        assertEquals(listOf(2.0, 1.0, 1.0), arrayData.points.map { it.x })
        assertEquals(listOf(2.0, 1.0), itemData.points.map { it.x })
        assertEquals(ChartRange(-1.0, 3.0), arrayData.bounds!!.y)
        assertFailsWith<IllegalArgumentException> { xyData(doubleArrayOf(1.0), doubleArrayOf()) }
    }

    @Test
    fun gridFactoryCopiesStructureAndValues() {
        val x = mutableListOf(0.0, 1.0)
        val y = mutableListOf(10.0)
        val z = mutableListOf(mutableListOf<Double?>(-2.0, null))
        val data = gridData(x, y, z)
        x[0] = 99.0
        y[0] = 99.0
        z[0][0] = 99.0

        assertEquals(listOf(0.0, 1.0), data.x)
        assertEquals(listOf(10.0), data.y)
        assertEquals(listOf(listOf(-2.0, null)), data.z)
        assertEquals(2, data.width)
        assertEquals(1, data.height)
        assertEquals(1.0, data.xAt(1))
        assertEquals(10.0, data.yAt(0))
        assertEquals(null, data.valueAt(0, 1))
        assertEquals(ChartRange(-2.0, -2.0), data.valueRange)
        assertFailsWith<Exception> { (data.x as MutableList<Double>)[0] = 5.0 }
        assertFailsWith<IllegalArgumentException> { gridData(listOf(0.0), listOf(0.0, 1.0), listOf(emptyList())) }
        assertFailsWith<IllegalArgumentException> { gridData(listOf(Double.NaN), emptyList(), emptyList()) }
    }

    @Test
    fun emptyDataHasNoBoundsOrValues() {
        val xy = xyData(emptyList())
        val grid = gridData(emptyList(), emptyList(), emptyList())

        assertEquals(0, xy.size)
        assertEquals(null, xy.bounds)
        assertTrue(xy.sortedByX)
        assertEquals(null, grid.valueRange)
    }

    @Test
    fun snapshotKeysAreIdentityScopedAndUnchangedEntriesAreRetained() {
        val firstStore = ChartDataStore()
        val secondStore = ChartDataStore()
        val firstKey = firstStore.addXy("signal", xyData(listOf(ChartPoint(0.0, 1.0))))
        val secondKey = secondStore.addXy("signal", xyData(listOf(ChartPoint(0.0, 2.0))))
        val before = firstStore.snapshot

        firstStore.append(firstKey, listOf(ChartPoint(1.0, 3.0)))

        assertEquals(null, firstStore.snapshot[secondKey])
        assertFailsWith<NoSuchElementException> { firstStore.snapshot.require(secondKey) }
        assertSame(before[firstKey]!!.data, before.require(firstKey).data)
        assertNotSame(before[firstKey], firstStore.snapshot[firstKey])
        assertEquals(1, before.require(firstKey).data.let { it as XyData }.size)
    }
}
