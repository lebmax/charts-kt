package research

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FixturesTest {
    @Test
    fun initialRecordsMatchTheFixedFormula() {
        val records = Fixtures.measurements()
        assertEquals(1024, records.size)
        assertEquals(Measurement(0L, 0L, -8.0), records.first())
        assertEquals(Measurement(16L, 16L, 8.0), records[16])
        assertEquals(Measurement(17L, 17L, -8.0), records[17])
        assertEquals(Measurement(1023L, 1023L, -5.0), records.last())
        assertEquals(Measurement(0L, 0L, 92.0), Fixtures.measurements(valueOffset = 100.0).first())
    }

    @Test
    fun rollingOracleRetainsTheExpectedIds() {
        val batches = Fixtures.batches()
        assertEquals(32, batches.size)
        assertTrue(batches.all { it.size == 100 })
        val appended = batches.flatten()
        assertEquals((1024L..4223L).toList(), appended.map { it.id })
        val retained = batches.fold(Fixtures.measurements()) { records, batch -> (records + batch).takeLast(2048) }
        assertEquals(2048, retained.size)
        assertEquals((2176L..4223L).toList(), retained.map { it.id })
    }

    @Test
    fun replacementRecordsUseADisjointRange() {
        val replacement = Fixtures.measurements(10000, 512)
        assertEquals((10000L..10511L).toList(), replacement.map { it.id })
        assertEquals(Measurement(10000L, 10000L, -4.0), replacement.first())
    }

    @Test
    fun gridIsRowMajorWithOneMissingValue() {
        assertEquals(3, Fixtures.gridX.size)
        assertEquals(2, Fixtures.gridY.size)
        assertEquals(2, Fixtures.gridZ.size)
        assertTrue(Fixtures.gridZ.all { it.size == 3 })
        assertEquals(null, Fixtures.gridZ[0][1])
        assertEquals(6.0, Fixtures.gridZ[1][2])
    }

    @Test
    fun histogramIncludesTheRightBoundaryOnlyInTheLastBin() {
        assertEquals(listOf(3, 4, 2), Fixtures.histogramCounts())
        assertEquals(9, Fixtures.histogramCounts().sum())
    }
}
