package space.kscience.maps.charts

import kotlin.test.Test
import kotlin.test.assertEquals

class CompactImportTest {
    @Test
    fun partialImportedBlocksKeepIdsAndOldIteratorsAfterAppendAndRolling() {
        for (size in listOf(1, 16, 511, 512, 513, 600, 1025)) {
            val original = List(size) { ChartPoint(it, -it) }
            val owned = xyData(original)
            val explicit = object : XyData by owned {
                override fun sampleIdAt(index: Int): Long = 10L + index * 2L
            }
            val store = ChartDataStore()
            val key = store.addXy("imported", explicit)
            val old = store.snapshot.require(key).data
            val cursor = old.points.listIterator(size)
            val appended = List(513) { ChartPoint(size + it, it) }
            store.append(key, appended, maxPoints = size + 2)
            val next = store.snapshot.require(key).data
            assertEquals((original + appended).takeLast(size + 2), next.points, "size=$size")
            assertEquals(original, old.points)
            assertEquals(original.reversed(), buildList { while (cursor.hasPrevious()) add(cursor.previous()) })
            assertEquals(List(size) { 10L + it * 2L }, (0 until size).map(old::sampleIdAt))
            val lastImportedId = 10L + (size - 1) * 2L
            assertEquals(lastImportedId + 513, next.sampleIdAt(next.size - 1))
            assertEquals(next.size - 1, next.indexOfSample(lastImportedId + 513))
        }
    }
}
