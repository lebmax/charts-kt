package space.kscience.maps.charts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ReviewedDataReplacementTest {
    @Test
    fun replacementsUseTheKeysDataViewForMultiViewInputs() {
        val store = ChartDataStore()
        val first = MultiViewData(1.0)
        val xyKey = store.addXy("xy", first)
        val gridKey = store.addGrid("grid", first)
        val original = store.snapshot

        assertTrue(store.update {
            replace(xyKey, MultiViewData(2.0))
            replace(gridKey, MultiViewData(2.0))
        })

        assertEquals(listOf(ChartPoint(0, 0)), store.snapshot.require(xyKey).data.points)
        assertEquals(2.0, store.snapshot.require(gridKey).data.valueAt(0, 0))
        assertEquals(1.0, original.require(gridKey).data.valueAt(0, 0))
        assertEquals(store.snapshot.revision, store.snapshot.require(xyKey).generation)
        assertEquals(store.snapshot.revision, store.snapshot.require(gridKey).generation)
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun erasedKeysCannotChangeDatasetKind() {
        val store = ChartDataStore()
        val xy = xyData(listOf(ChartPoint(0, 0)))
        val grid = gridData(listOf(0.0), listOf(0.0), listOf(listOf(1.0)))
        val xyKey = store.addXy("xy", xy) as DatasetKey<ChartData>
        val gridKey = store.addGrid("grid", grid) as DatasetKey<ChartData>
        val original = store.snapshot

        assertFailsWith<IllegalArgumentException> { store.replace(xyKey, grid) }
        assertSame(original, store.snapshot)
        assertFailsWith<IllegalArgumentException> { store.replace(gridKey, xy) }
        assertSame(original, store.snapshot)
    }


    @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE")
    private class MultiViewData(value: Double) :
        XyData by xyData(listOf(ChartPoint(0, 0))),
        GridData by gridData(listOf(0.0), listOf(0.0), listOf(listOf(value))) {
        override fun xAt(index: Int): Double = 0.0
        override fun yAt(index: Int): Double = 0.0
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

}
