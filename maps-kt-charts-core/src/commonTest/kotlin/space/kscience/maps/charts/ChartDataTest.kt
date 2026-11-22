package space.kscience.maps.charts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ChartDataTest {
    @Test
    fun xyDataOwnsInputCoordinates() {
        val x = doubleArrayOf(1.0, 2.0)
        val y = doubleArrayOf(3.0, 4.0)
        val data = xyData(x, y)

        x[0] = 100.0
        y[1] = 200.0

        assertEquals(listOf(ChartPoint(1.0, 3.0), ChartPoint(2.0, 4.0)), data.points)
        assertEquals(ChartBounds(ChartRange(1.0, 2.0), ChartRange(3.0, 4.0)), data.bounds)
    }

    @Test
    fun xyDataOwnsIterablePointsAndMappedRecords() {
        val points = mutableListOf(ChartPoint(1, 2), ChartPoint(3, 4))
        val copiedPoints = xyData(points)
        points[0] = ChartPoint(10, 20)
        points.clear()

        assertEquals(listOf(ChartPoint(1, 2), ChartPoint(3, 4)), copiedPoints.points)
        assertReadOnly(copiedPoints.points, ChartPoint(5, 6))

        val records = mutableListOf(MutableRecord(5.0, 6.0), MutableRecord(7.0, 8.0))
        val selected = xyData(records, x = { it.x }, y = { it.y })
        records[0].x = 50.0
        records[1] = MutableRecord(70.0, 80.0)
        records.clear()

        assertEquals(listOf(ChartPoint(5, 6), ChartPoint(7, 8)), selected.points)
    }

    @Test
    fun xyDataMetadataCoversAllPointsAndAllowsDuplicateX() {
        val empty = xyData(emptyList<ChartPoint>())
        assertEquals(0, empty.size)
        assertNull(empty.bounds)
        assertTrue(empty.sortedByX)

        val unsorted = xyData(listOf(ChartPoint(3, 4), ChartPoint(1, 5), ChartPoint(2, 0)))
        assertEquals(ChartBounds(ChartRange(1.0, 3.0), ChartRange(0.0, 5.0)), unsorted.bounds)
        assertFalse(unsorted.sortedByX)

        val duplicateX = xyData(listOf(ChartPoint(1, 3), ChartPoint(1, 2), ChartPoint(2, 1)))
        assertTrue(duplicateX.sortedByX)
        assertEquals(listOf(0L, 1L, 2L), (0 until duplicateX.size).map(duplicateX::sampleIdAt))
        assertEquals(1, duplicateX.indexOfSample(1L))
        assertEquals(-1, duplicateX.indexOfSample(100L))
    }

    @Test
    fun xyDataRejectsMismatchedArraysAndNonFiniteCoordinates() {
        assertFailsWith<IllegalArgumentException> { xyData(doubleArrayOf(1.0), doubleArrayOf()) }
        assertFailsWith<IllegalArgumentException> { xyData(doubleArrayOf(Double.NaN), doubleArrayOf(1.0)) }
        assertFailsWith<IllegalArgumentException> {
            ownedCopy(ExternalXyData(listOf(Double.POSITIVE_INFINITY), listOf(1.0), longArrayOf(1L)))
        }
    }

    @Test
    fun ownedCopyFreezesExternalXyDataAndPreservesSampleIds() {
        val x = mutableListOf(1.0, 2.0)
        val y = mutableListOf(3.0, 4.0)
        val ids = longArrayOf(40L, 12L)
        val copy = ownedCopy(ExternalXyData(x, y, ids))

        x[0] = 100.0
        y[1] = 200.0
        ids[0] = 99L

        assertEquals(listOf(ChartPoint(1, 3), ChartPoint(2, 4)), copy.points)
        assertEquals(ChartBounds(ChartRange(1.0, 2.0), ChartRange(3.0, 4.0)), copy.bounds)
        assertTrue(copy.sortedByX)
        assertEquals(40L, copy.sampleIdAt(0))
        assertEquals(0, copy.indexOfSample(40L))
        assertReadOnly(copy.points, ChartPoint(8, 9))
    }

    @Test
    fun ownedCopyRejectsDuplicateExternalSampleIds() {
        val external = ExternalXyData(listOf(1.0, 2.0), listOf(3.0, 4.0), longArrayOf(7L, 7L))
        assertFailsWith<IllegalArgumentException> { ownedCopy(external) }
    }

    @Test
    fun xyDataIndexMethodsCheckBounds() {
        val data = xyData(listOf(ChartPoint(1, 2)))

        assertFailsWith<IndexOutOfBoundsException> { data.xAt(-1) }
        assertFailsWith<IndexOutOfBoundsException> { data.xAt(data.size) }
        assertFailsWith<IndexOutOfBoundsException> { data.yAt(data.size) }
        assertFailsWith<IndexOutOfBoundsException> { data.sampleIdAt(-1) }
        assertFailsWith<IndexOutOfBoundsException> { data.sampleIdAt(data.size) }
        assertFailsWith<IndexOutOfBoundsException> { data.points[data.size] }
    }

    @Test
    fun gridDataOwnsNestedInputsAndExposesReadOnlyViews() {
        val x = mutableListOf(0.0, 1.0)
        val y = mutableListOf(2.0)
        val row = mutableListOf<Double?>(1.0, null)
        val z = mutableListOf(row)
        val data = gridData(x, y, z)

        x[0] = -10.0
        y[0] = 20.0
        row[0] = 99.0
        z[0] = mutableListOf(8.0, 9.0)
        z.clear()

        assertEquals(listOf(0.0, 1.0), data.x)
        assertEquals(listOf(2.0), data.y)
        assertEquals(listOf(listOf(1.0, null)), data.z)
        assertEquals(2, data.width)
        assertEquals(1, data.height)
        assertEquals(0.0, data.xAt(0))
        assertEquals(2.0, data.yAt(0))
        assertEquals(null, data.valueAt(0, 1))
        assertEquals(ChartRange(1.0, 1.0), data.valueRange)
        assertReadOnly(data.x, 5.0)
        assertReadOnly(data.y, 5.0)
        assertReadOnly(data.z, emptyList())
        assertReadOnly(data.z[0], 5.0)
    }

    @Test
    fun gridDataAllowsEmptyAxesAndAllNullValues() {
        val empty = gridData(emptyList(), emptyList(), emptyList())
        assertEquals(0, empty.width)
        assertEquals(0, empty.height)
        assertNull(empty.valueRange)

        val allNull = gridData(listOf(1.0, 2.0), listOf(3.0), listOf(listOf(null, null)))
        assertNull(allNull.valueRange)
    }

    @Test
    fun gridDataRejectsInvalidAxesDimensionsAndValues() {
        assertFailsWith<IllegalArgumentException> {
            gridData(listOf(Double.NaN), listOf(0.0), listOf(listOf(1.0)))
        }
        assertFailsWith<IllegalArgumentException> {
            gridData(listOf(1.0, 1.0), listOf(0.0), listOf(listOf(1.0, 2.0)))
        }
        assertFailsWith<IllegalArgumentException> {
            gridData(listOf(0.0), listOf(2.0, 1.0), listOf(listOf(1.0), listOf(2.0)))
        }
        assertFailsWith<IllegalArgumentException> {
            gridData(listOf(0.0), listOf(0.0, 1.0), listOf(listOf(1.0)))
        }
        assertFailsWith<IllegalArgumentException> {
            gridData(listOf(0.0, 1.0), listOf(0.0), listOf(listOf(1.0)))
        }
        assertFailsWith<IllegalArgumentException> {
            gridData(listOf(0.0), listOf(0.0), listOf(listOf(Double.NEGATIVE_INFINITY)))
        }
    }

    @Test
    fun gridDataIndexMethodsCheckBounds() {
        val data = gridData(
            x = listOf(0.0, 1.0),
            y = listOf(2.0, 3.0),
            z = listOf(listOf(4.0, 5.0), listOf(6.0, 7.0)),
        )

        assertFailsWith<IndexOutOfBoundsException> { data.xAt(-1) }
        assertFailsWith<IndexOutOfBoundsException> { data.xAt(data.width) }
        assertFailsWith<IndexOutOfBoundsException> { data.yAt(-1) }
        assertFailsWith<IndexOutOfBoundsException> { data.yAt(data.height) }
        assertFailsWith<IndexOutOfBoundsException> { data.valueAt(-1, 0) }
        assertFailsWith<IndexOutOfBoundsException> { data.valueAt(data.height, 0) }
        assertFailsWith<IndexOutOfBoundsException> { data.valueAt(0, -1) }
        assertFailsWith<IndexOutOfBoundsException> { data.valueAt(0, data.width) }
        assertFailsWith<IndexOutOfBoundsException> { data.z[-1] }
        assertFailsWith<IndexOutOfBoundsException> { data.z[data.height] }
        assertFailsWith<IndexOutOfBoundsException> { data.z[0][-1] }
        assertFailsWith<IndexOutOfBoundsException> { data.z[0][data.width] }
    }

    @Test
    fun chartDataStoreFreezesExternalGridDataOnAddAndReplace() {
        val store = ChartDataStore()
        val x = mutableListOf(0.0, 1.0)
        val y = mutableListOf(2.0, 3.0)
        val firstRow = mutableListOf<Double?>(1.0, null)
        val secondRow = mutableListOf<Double?>(3.0, 4.0)
        val z = mutableListOf<List<Double?>>(firstRow, secondRow)
        val external = ExternalGridData(x, y, z)
        val key = store.addGrid("grid", external)
        val addedSnapshot = store.snapshot
        val added = addedSnapshot.require(key).data

        val replacementX = mutableListOf(10.0, 20.0)
        val replacementY = mutableListOf(30.0, 40.0)
        val replacementFirstRow = mutableListOf<Double?>(5.0, null)
        val replacementSecondRow = mutableListOf<Double?>(7.0, 8.0)
        val replacementZ = mutableListOf<List<Double?>>(replacementFirstRow, replacementSecondRow)
        val externalReplacement = ExternalGridData(replacementX, replacementY, replacementZ)
        store.replace(key, externalReplacement)
        val replacedSnapshot = store.snapshot
        val replaced = replacedSnapshot.require(key).data

        x[0] = 100.0
        y[0] = 200.0
        firstRow[0] = 99.0
        z[0] = listOf(8.0, 9.0)
        z.clear()
        replacementX[0] = 100.0
        replacementY[0] = 200.0
        replacementFirstRow[0] = 99.0
        replacementZ[0] = listOf(8.0, 9.0)
        replacementZ.clear()

        assertEquals(listOf(0.0, 1.0), added.x)
        assertEquals(listOf(2.0, 3.0), added.y)
        assertEquals(listOf(listOf(1.0, null), listOf(3.0, 4.0)), added.z)
        assertEquals(ChartRange(1.0, 4.0), added.valueRange)
        assertNull(external.valueRange)

        assertEquals(listOf(10.0, 20.0), replaced.x)
        assertEquals(listOf(30.0, 40.0), replaced.y)
        assertEquals(listOf(listOf(5.0, null), listOf(7.0, 8.0)), replaced.z)
        assertEquals(ChartRange(5.0, 8.0), replaced.valueRange)
        assertNull(externalReplacement.valueRange)
        assertSame(added, addedSnapshot.require(key).data)
        assertSame(replaced, replacedSnapshot.require(key).data)

        val beforeInvalidReplacement = store.snapshot
        val invalidReplacement = ExternalGridData(
            mutableListOf(0.0, Double.NaN),
            mutableListOf(0.0),
            mutableListOf<List<Double?>>(listOf(1.0, 2.0)),
        )
        assertFailsWith<IllegalArgumentException> { store.replace(key, invalidReplacement) }
        assertSame(beforeInvalidReplacement, store.snapshot)
    }

    @Test
    fun storeAppendRetainsIdsAndDoesNotReuseDroppedHighIds() {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(listOf(ChartPoint(0, 0), ChartPoint(1, 1))))
        val original = store.snapshot.require(key).data

        store.append(key, listOf(ChartPoint(2, 2), ChartPoint(3, 3)), maxPoints = 3)

        val retained = store.snapshot.require(key).data
        assertEquals(listOf(ChartPoint(1, 1), ChartPoint(2, 2), ChartPoint(3, 3)), retained.points)
        assertEquals(original.sampleIdAt(1), retained.sampleIdAt(0))
        assertEquals(listOf(2L, 3L), (1 until retained.size).map(retained::sampleIdAt))
        assertEquals(-1, retained.indexOfSample(original.sampleIdAt(0)))

        val highIdStore = ChartDataStore()
        val highIdKey = highIdStore.addXy(
            "explicit",
            ExternalXyData(listOf(0.0, 1.0), listOf(0.0, 1.0), longArrayOf(11L, 999L)),
        )
        highIdStore.append(highIdKey, listOf(ChartPoint(2, 2)), maxPoints = 1)
        assertEquals(1_000L, highIdStore.snapshot.require(highIdKey).data.sampleIdAt(0))
        highIdStore.append(highIdKey, listOf(ChartPoint(3, 3)), maxPoints = 1)
        assertEquals(1_001L, highIdStore.snapshot.require(highIdKey).data.sampleIdAt(0))
    }

    @Test
    fun appendRejectsSampleIdOverflowWithoutPublishing() {
        val store = ChartDataStore()
        val key = store.addXy(
            "terminal",
            ExternalXyData(listOf(0.0), listOf(0.0), longArrayOf(Long.MAX_VALUE)),
        )
        val before = store.snapshot

        assertFailsWith<IllegalArgumentException> {
            store.append(key, listOf(ChartPoint(1, 1)))
        }

        assertSame(before, store.snapshot)
    }

    private data class MutableRecord(var x: Double, var y: Double)

    private class ExternalXyData(
        private val xValues: List<Double>,
        private val yValues: List<Double>,
        private val ids: LongArray,
    ) : XyData {
        override val size: Int get() = xValues.size
        override val bounds: ChartBounds? get() = null
        override val sortedByX: Boolean get() = false
        override val points: List<ChartPoint> get() = xValues.indices.map { index -> ChartPoint(xAt(index), yAt(index)) }

        override fun xAt(index: Int): Double = xValues[index]
        override fun yAt(index: Int): Double = yValues[index]
        override fun sampleIdAt(index: Int): Long = ids[index]
        override fun indexOfSample(id: Long): Int = ids.indexOf(id)
    }

    private class ExternalGridData(
        private val xValues: MutableList<Double>,
        private val yValues: MutableList<Double>,
        private val zValues: MutableList<List<Double?>>,
    ) : GridData {
        override val x: List<Double> get() = xValues
        override val y: List<Double> get() = yValues
        override val z: List<List<Double?>> get() = zValues

        override val valueRange: ChartRange?
            get() = zValues.flatten().filterNotNull().let { values ->
                if (values.isEmpty()) null else ChartRange(values.min(), values.max())
            }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> assertReadOnly(list: List<T>, item: T) {
        assertFails { (list as MutableList<T>).add(item) }
    }
}
