package space.kscience.maps.charts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class XyTraversalTest {
    @Test
    fun pointsListsSupportForwardBackwardSeekEndAndErrors() {
        for (size in listOf(0, 16, 600, 1025)) {
            val expected = traversalPoints(size)
            assertListTraversal(xyData(expected).points, expected)
        }
    }

    @Test
    fun rollingWindowRemainsTraversableAfterDroppingAPrefix() {
        val initial = traversalPoints(1025)
        val appended = List(43) { index ->
            ChartPoint((initial.size + index).toDouble(), (index - 21).toDouble())
        }
        val store = ChartDataStore()
        val key = store.addXy("rolling", xyData(initial))

        store.append(key, appended, maxPoints = initial.size)

        val expected = (initial + appended).takeLast(initial.size)
        assertListTraversal(store.snapshot.require(key).data.points, expected)
    }

    @Test
    fun iteratorFromOldSnapshotRemainsStableAfterAppend() {
        val initial = traversalPoints(600)
        val appended = traversalPoints(19).mapIndexed { index, point ->
            ChartPoint((initial.size + index).toDouble(), point.y)
        }
        val store = ChartDataStore()
        val key = store.addXy("snapshot", xyData(initial))
        val oldData = store.snapshot.require(key).data
        val oldIterator = oldData.points.listIterator()
        val consumedPrefix = 257

        repeat(consumedPrefix) { index ->
            assertEquals(initial[index], oldIterator.next())
        }
        store.append(key, appended)

        val oldRemainder = buildList {
            while (oldIterator.hasNext()) add(oldIterator.next())
        }
        assertEquals(initial.drop(consumedPrefix), oldRemainder)
        assertFalse(oldIterator.hasNext())
        assertFailsWith<NoSuchElementException> { oldIterator.next() }
        assertEquals(initial.last(), oldIterator.previous())
        assertEquals(initial + appended, store.snapshot.require(key).data.points)
        assertEquals(initial, oldData.points)
    }

    @Test
    fun customXyDataKeepsCheapCoordinateAccessAndComputedPointsUsable() {
        val expected = traversalPoints(16)
        val data = ComputedPointsXyData(expected)

        assertEquals(expected.map(ChartPoint::x), (0 until data.size).map(data::xAt))
        assertEquals(expected.map(ChartPoint::y), (0 until data.size).map(data::yAt))
        assertEquals(expected, data.points)
        assertListTraversal(data.points, expected)
    }
}

private fun assertListTraversal(points: List<ChartPoint>, expected: List<ChartPoint>) {
    assertEquals(expected, points)

    val iterator = points.iterator()
    val iteratedForward = buildList {
        while (iterator.hasNext()) add(iterator.next())
    }
    assertEquals(expected, iteratedForward)
    assertFailsWith<NoSuchElementException> { iterator.next() }

    val fromStart = points.listIterator()
    for (index in expected.indices) {
        assertEquals(index, fromStart.nextIndex())
        assertEquals(index - 1, fromStart.previousIndex())
        assertEquals(expected[index], fromStart.next())
    }
    assertFalse(fromStart.hasNext())
    assertEquals(expected.size, fromStart.nextIndex())
    assertFailsWith<NoSuchElementException> { fromStart.next() }
    for (index in expected.indices.reversed()) {
        assertEquals(index + 1, fromStart.nextIndex())
        assertEquals(index, fromStart.previousIndex())
        assertEquals(expected[index], fromStart.previous())
    }
    assertFalse(fromStart.hasPrevious())
    assertFailsWith<NoSuchElementException> { fromStart.previous() }

    for (start in listOf(0, expected.size / 2, expected.size).distinct()) {
        val cursor = points.listIterator(start)
        assertEquals(start, cursor.nextIndex())
        assertEquals(start - 1, cursor.previousIndex())
        assertEquals(start > 0, cursor.hasPrevious())
        assertEquals(start < expected.size, cursor.hasNext())

        for (index in start until expected.size) {
            assertEquals(index, cursor.nextIndex())
            assertEquals(expected[index], cursor.next())
        }
        assertFalse(cursor.hasNext())
        assertEquals(expected.size, cursor.nextIndex())
        assertFailsWith<NoSuchElementException> { cursor.next() }

        for (index in expected.lastIndex downTo start) {
            assertEquals(index, cursor.previousIndex())
            assertEquals(expected[index], cursor.previous())
        }
        assertEquals(start, cursor.nextIndex())
        assertEquals(start > 0, cursor.hasPrevious())
        for (index in start - 1 downTo 0) {
            assertEquals(index, cursor.previousIndex())
            assertEquals(expected[index], cursor.previous())
        }
        assertFalse(cursor.hasPrevious())
        assertEquals(-1, cursor.previousIndex())
        assertFailsWith<NoSuchElementException> { cursor.previous() }
    }

    assertFailsWith<IndexOutOfBoundsException> { points.listIterator(-1) }
    assertFailsWith<IndexOutOfBoundsException> { points.listIterator(expected.size + 1) }
    assertFailsWith<IndexOutOfBoundsException> { points[-1] }
    assertFailsWith<IndexOutOfBoundsException> { points[expected.size] }
}

private fun traversalPoints(size: Int): List<ChartPoint> =
    List(size) { index -> ChartPoint(index.toDouble(), (index % 37 - 18).toDouble()) }

private class ComputedPointsXyData(points: List<ChartPoint>) : XyData {
    private val xCoordinates = points.map(ChartPoint::x).toDoubleArray()
    private val yCoordinates = points.map(ChartPoint::y).toDoubleArray()

    override val size: Int get() = xCoordinates.size
    override val bounds: ChartBounds? get() = ChartBounds.from(this.points)
    override val sortedByX: Boolean get() = (1 until size).all { xAt(it - 1) <= xAt(it) }
    override val suggestedBarWidth: Double get() = automaticBarWidth(this.points)
    override val points: List<ChartPoint> = object : AbstractList<ChartPoint>() {
        override val size: Int get() = this@ComputedPointsXyData.size
        override fun get(index: Int): ChartPoint {
            if (index < 0 || index >= size) throw IndexOutOfBoundsException("Index $index, size $size")
            return ChartPoint(xAt(index), yAt(index))
        }
    }

    override fun xAt(index: Int): Double = xCoordinates[index]
    override fun yAt(index: Int): Double = yCoordinates[index]
    override fun sampleIdAt(index: Int): Long = 10_000L + index
    override fun indexOfSample(id: Long): Int =
        (id - 10_000L).takeIf { it in 0L until size.toLong() }?.toInt() ?: -1
}
