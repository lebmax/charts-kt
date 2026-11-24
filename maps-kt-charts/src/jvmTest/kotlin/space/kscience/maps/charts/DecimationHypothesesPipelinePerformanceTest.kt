package space.kscience.maps.charts

import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import space.kscience.maps.charts.benchmarks.ChartBenchmark

class DecimationHypothesesPipelinePerformanceTest {
    @Test
    fun uncached100kFullWidth390() {
        measureUncached("renderer.decimation.uncached.full.w390", fullRange(LARGE_SAMPLE_COUNT), 390)
    }

    @Test
    fun uncached100kFullWidth1440() {
        measureUncached("renderer.decimation.uncached.full.w1440", fullRange(LARGE_SAMPLE_COUNT), 1440)
    }

    @Test
    fun uncached100kTenPercentWidth390() {
        measureUncached("renderer.decimation.uncached.view10.w390", tenPercentRange(), 390)
    }

    @Test
    fun uncached100kTenPercentWidth1440() {
        measureUncached("renderer.decimation.uncached.view10.w1440", tenPercentRange(), 1440)
    }

    @Test
    fun dataRevisionMiss() {
        if (!ChartBenchmark.enabled) return
        val fixtures = revisionFixtures()
        val cache = LineDecimationCache()
        var cursor = 0
        ChartBenchmark.measure("renderer.decimation.miss.dataRevision") {
            val fixture = fixtures[cursor]
            cursor = (cursor + 1) % fixtures.size
            ChartBenchmark.consume(cache.get(fixture.chart, fixture.layer, fullRange(LARGE_SAMPLE_COUNT), ChartScale.Linear, 390))
        }
    }

    @Test
    fun panMiss() {
        if (!ChartBenchmark.enabled) return
        val fixture = lineFixture(sortedSignal(LARGE_SAMPLE_COUNT))
        val viewports = List(CACHE_CAPACITY + 1) { index ->
            val minimum = index * 9_000.0
            ChartRange(minimum, minimum + 9_999.0)
        }
        val cache = LineDecimationCache()
        var cursor = 0
        ChartBenchmark.measure("renderer.decimation.miss.pan") {
            val viewport = viewports[cursor]
            cursor = (cursor + 1) % viewports.size
            ChartBenchmark.consume(cache.get(fixture.chart, fixture.layer, viewport, ChartScale.Linear, 390))
        }
    }

    @Test
    fun cached600Control() = cachedControl(32)

    @Test
    fun cached600LongBatchControl() = cachedControl(1024)

    private fun cachedControl(batch: Int) {
        if (!ChartBenchmark.enabled) return
        val fixture = lineFixture(sortedSignal(600))
        val viewport = fullRange(600)
        val cache = LineDecimationCache()
        cache.get(fixture.chart, fixture.layer, viewport, ChartScale.Linear, 390)
        ChartBenchmark.measure("renderer.decimation.cached.w600.batch$batch.p95_batch") {
            repeat(batch) { ChartBenchmark.consume(cache.get(fixture.chart, fixture.layer, viewport, ChartScale.Linear, 390)) }
        }
    }

    @Test
    fun unsorted100kControl() = unsortedControl(32)

    @Test
    fun unsorted100kLongBatchControl() = unsortedControl(1024)

    private fun unsortedControl(batch: Int) {
        if (!ChartBenchmark.enabled) return
        val points = sortedSignal(LARGE_SAMPLE_COUNT).toMutableList().apply {
            this[50_000] = ChartPoint(50_001.0, 50_000.0)
            this[50_001] = ChartPoint(50_000.0, 50_001.0)
        }
        val fixture = lineFixture(points)
        ChartBenchmark.measure("renderer.decimation.control.unsorted100k.batch$batch.p95_batch") {
            repeat(batch) { ChartBenchmark.consume(
                LineDecimationCache().get(
                    fixture.chart,
                    fixture.layer,
                    fullRange(LARGE_SAMPLE_COUNT),
                    ChartScale.Linear,
                    390,
                ),
            ) }
        }
    }

    @Test
    fun accessorCountsSeparateFromTiming() {
        if (!ChartBenchmark.enabled) return
        val data = CountingXyData(xyData(sortedSignal(LARGE_SAMPLE_COUNT)))
        val indices = decimateLineIndices(
            data,
            LineDecimationRequest(fullRange(LARGE_SAMPLE_COUNT), pixelWidth = 390),
        )

        assertEquals(0, indices.first())
        assertEquals(LARGE_SAMPLE_COUNT - 1, indices.last())
        ChartBenchmark.consume(indices)
        println("CHART_ACCESS,renderer.decimation.accessors,${data.xAtCalls},${data.yAtCalls}")
    }

    private fun measureUncached(name: String, viewport: ChartRange, pixelWidth: Int) {
        if (!ChartBenchmark.enabled) return
        val fixture = lineFixture(sortedSignal(LARGE_SAMPLE_COUNT))
        ChartBenchmark.measure(name) {
            ChartBenchmark.consume(
                LineDecimationCache().get(fixture.chart, fixture.layer, viewport, ChartScale.Linear, pixelWidth),
            )
        }
    }

    private fun revisionFixtures(): List<LineFixture> {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(sortedSignal(LARGE_SAMPLE_COUNT)))
        val layer = LineChartLayer("signal", key)
        val spec = ChartSpec(listOf(layer))
        val fixtures = mutableListOf<LineFixture>()
        repeat(CACHE_CAPACITY + 1) { revision ->
            val chart = resolveChart(spec, store.snapshot).requireResolved()
            fixtures += LineFixture(chart, layer)
            if (revision < CACHE_CAPACITY) {
                store.append(key, listOf(ChartPoint((LARGE_SAMPLE_COUNT + revision).toDouble(), sin(revision / 12.0))))
            }
        }
        return fixtures
    }

    private fun lineFixture(points: List<ChartPoint>): LineFixture {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(points))
        val layer = LineChartLayer("signal", key)
        val chart = resolveChart(ChartSpec(listOf(layer)), store.snapshot).requireResolved()
        return LineFixture(chart, layer)
    }

    private fun sortedSignal(size: Int): List<ChartPoint> = List(size) { index ->
        ChartPoint(index.toDouble(), sin(index / 12.0))
    }

    private fun fullRange(size: Int): ChartRange = ChartRange(0.0, (size - 1).toDouble())

    private fun tenPercentRange(): ChartRange = ChartRange(45_000.0, 54_999.0)

    private data class LineFixture(val chart: ResolvedChart, val layer: LineChartLayer)

    private class CountingXyData(private val delegate: XyData) : XyData by delegate {
        var xAtCalls: Int = 0
            private set
        var yAtCalls: Int = 0
            private set

        override fun xAt(index: Int): Double {
            xAtCalls++
            return delegate.xAt(index)
        }

        override fun yAt(index: Int): Double {
            yAtCalls++
            return delegate.yAt(index)
        }
    }

    private companion object {
        const val LARGE_SAMPLE_COUNT = 100_000
        const val CACHE_CAPACITY = 8
    }
}
