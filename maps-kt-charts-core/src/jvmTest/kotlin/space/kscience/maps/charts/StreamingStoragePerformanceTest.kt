package space.kscience.maps.charts

import java.lang.ref.Reference
import java.lang.ref.WeakReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import space.kscience.maps.charts.benchmarks.ChartBenchmark

class StreamingStoragePipelinePerformanceTest {
    private var primeWidths = false

    @Test
    fun primedWidthHeapRetentionDiagnostic() {
        if (!ChartBenchmark.enabled) return
        primeWidths = true
        try {
            heapRetentionDiagnostic()
        } finally {
            primeWidths = false
        }
    }

    @Test
    fun ingestionAndIndexedTraversal() {
        if (!ChartBenchmark.enabled) return

        for (window in listOf(600, 100_000)) {
            for (batchSize in listOf(1, 100, 2048)) {
                val store = ChartDataStore()
                val key = store.addXy("signal", xyData(initialPoints(window)))
                val batch = List(batchSize) { index ->
                    ChartPoint((window + index).toDouble(), -index.toDouble())
                }

                ChartBenchmark.measure("storage.append.one-source.no-resolve.steady.rolling.w$window.b$batchSize") {
                    store.append(key, batch, window)
                    ChartBenchmark.consume(store.snapshot)
                }
            }
        }

        for (size in listOf(600, 100_000)) {
            val data = xyData(initialPoints(size))
            ChartBenchmark.measure("storage.traverse.indexed.n$size") {
                var sum = 0.0
                var index = 0
                while (index < data.size) {
                    sum += data.xAt(index) + data.yAt(index)
                    index++
                }
                ChartBenchmark.consume(sum)
            }
        }
    }

    @Test
    fun heapRetentionDiagnostic() {
        if (!ChartBenchmark.enabled) return
        ChartBenchmark.consume(null)

        reportAndReleaseCurrentOnlyHeap()
        reportAndReleaseHistoricalHeap()
    }

    private fun reportAndReleaseCurrentOnlyHeap() {
        val measurement = measureCurrentOnlyHeap()
        reportHeap("current_only", measurement)
        replaceAndAssertReleased(measurement)
        println("CHART_STORAGE_RELEASE,current_only,true")
    }

    private fun reportAndReleaseHistoricalHeap() {
        val measurement = measureHistoricalHeap()
        reportHeap("retained_snapshots", measurement)
        replaceAndAssertReleased(measurement)
        println("CHART_STORAGE_RELEASE,retained_snapshots,true")
    }

    private fun measureCurrentOnlyHeap(): HeapMeasurement {
        ChartBenchmark.consume(null)
        val beforeBytes = usedHeapAfterGc()
        val (store, key) = newStore()
        val obsolete = weakReferencesForCurrent(store, key)
        repeat(HISTORICAL_SNAPSHOT_COUNT) { index -> appendOne(store, key, index) }
        val current = store.snapshot.require(key).data
        assertEquals(POINT_COUNT, current.size)
        assertEquals(HISTORICAL_SNAPSHOT_COUNT.toDouble(), current.xAt(0))

        val afterBytes = usedHeapAfterGc()
        val measurement = HeapMeasurement(
            beforeBytes,
            afterBytes,
            store,
            key,
            listOf(obsolete.snapshot),
            listOf(obsolete.data),
            obsolete.firstPoint,
        )
        Reference.reachabilityFence(current)
        Reference.reachabilityFence(store)
        return measurement
    }

    private fun measureHistoricalHeap(): HeapMeasurement {
        ChartBenchmark.consume(null)
        val beforeBytes = usedHeapAfterGc()
        val fixture = historicalFixture()
        val firstSnapshot = fixture.snapshots.first()
        val firstData = firstSnapshot.require(fixture.key).data
        val currentData = fixture.store.snapshot.require(fixture.key).data

        assertEquals(HISTORICAL_SNAPSHOT_COUNT, fixture.snapshots.size)
        assertEquals(POINT_COUNT, firstData.size)
        assertEquals(POINT_COUNT, currentData.size)
        assertEquals(0.0, firstData.xAt(0))
        assertEquals((POINT_COUNT - 1).toDouble(), firstData.xAt(POINT_COUNT - 1))
        assertEquals(HISTORICAL_SNAPSHOT_COUNT.toDouble(), currentData.xAt(0))
        fixture.snapshots.forEachIndexed { index, snapshot ->
            val data = snapshot.require(fixture.key).data
            assertEquals(POINT_COUNT, data.size)
            assertEquals(index.toDouble(), data.xAt(0))
            assertEquals((POINT_COUNT - 1 + index).toDouble(), data.xAt(POINT_COUNT - 1))
        }

        val afterBytes = usedHeapAfterGc()
        val measurement = HeapMeasurement(
            beforeBytes,
            afterBytes,
            fixture.store,
            fixture.key,
            fixture.snapshots.map { WeakReference(it) },
            fixture.snapshots.map { WeakReference(it.require(fixture.key).data) },
            WeakReference(firstData.points[0]),
        )
        Reference.reachabilityFence(fixture)
        return measurement
    }

    private fun historicalFixture(): HistoricalFixture {
        val (store, key) = newStore()
        val snapshots = ArrayList<ChartDataSnapshot>(HISTORICAL_SNAPSHOT_COUNT)
        repeat(HISTORICAL_SNAPSHOT_COUNT) { index ->
            snapshots += store.snapshot
            appendOne(store, key, index)
        }
        return HistoricalFixture(store, key, snapshots)
    }

    private fun newStore(): Pair<ChartDataStore, DatasetKey<XyData>> {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(initialPoints(POINT_COUNT)))
        if (primeWidths) store.snapshot.require(key).data.suggestedBarWidth
        return store to key
    }

    private fun weakReferencesForCurrent(
        store: ChartDataStore,
        key: DatasetKey<XyData>,
    ): OriginalReferences {
        val snapshot = store.snapshot
        val data = snapshot.require(key).data
        return OriginalReferences(
            WeakReference(snapshot),
            WeakReference(data),
            WeakReference(data.points[0]),
        )
    }

    private fun appendOne(store: ChartDataStore, key: DatasetKey<XyData>, index: Int) {
        val point = ChartPoint((POINT_COUNT + index).toDouble(), -index.toDouble())
        store.append(key, listOf(point), POINT_COUNT)
        if (primeWidths) store.snapshot.require(key).data.suggestedBarWidth
    }

    private fun replaceAndAssertReleased(measurement: HeapMeasurement) {
        measurement.store.replace(measurement.key, xyData(initialPoints(POINT_COUNT)))
        ChartBenchmark.consume(null)

        val references = buildList<WeakReference<*>> {
            addAll(measurement.obsoleteSnapshots)
            addAll(measurement.obsoleteData)
            add(measurement.obsoleteFirstPoint)
        }
        var attempts = 0
        while (attempts < 30 && references.any { it.get() != null }) {
            System.gc()
            System.runFinalization()
            Thread.sleep(20)
            attempts++
        }

        Reference.reachabilityFence(measurement.store)
        references.forEach { reference ->
            assertNull(reference.get(), "Replaced snapshot, data, and payload should be collectible")
        }
    }

    private fun reportHeap(name: String, measurement: HeapMeasurement) {
        println(
            "CHART_STORAGE_HEAP,${if (primeWidths) "primed_width." else ""}$name,used_before_bytes=${measurement.beforeBytes}," +
                "used_after_bytes=${measurement.afterBytes},delta_bytes=${measurement.afterBytes - measurement.beforeBytes}",
        )
    }

    private fun usedHeapAfterGc(): Long {
        System.gc()
        System.runFinalization()
        Thread.sleep(50)
        val runtime = Runtime.getRuntime()
        return runtime.totalMemory() - runtime.freeMemory()
    }

    private fun initialPoints(size: Int): List<ChartPoint> =
        List(size) { index -> ChartPoint(index.toDouble(), index.toDouble()) }

    private data class OriginalReferences(
        val snapshot: WeakReference<ChartDataSnapshot>,
        val data: WeakReference<XyData>,
        val firstPoint: WeakReference<ChartPoint>,
    )

    private data class HistoricalFixture(
        val store: ChartDataStore,
        val key: DatasetKey<XyData>,
        val snapshots: List<ChartDataSnapshot>,
    )

    private data class HeapMeasurement(
        val beforeBytes: Long,
        val afterBytes: Long,
        val store: ChartDataStore,
        val key: DatasetKey<XyData>,
        val obsoleteSnapshots: List<WeakReference<ChartDataSnapshot>>,
        val obsoleteData: List<WeakReference<XyData>>,
        val obsoleteFirstPoint: WeakReference<ChartPoint>,
    )

    private companion object {
        const val POINT_COUNT = 100_000
        const val HISTORICAL_SNAPSHOT_COUNT = 64
    }
}
