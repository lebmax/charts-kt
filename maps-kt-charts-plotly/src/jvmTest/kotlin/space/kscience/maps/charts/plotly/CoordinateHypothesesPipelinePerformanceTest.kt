package space.kscience.maps.charts.plotly

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.math.sin
import space.kscience.maps.charts.ChartAxis
import space.kscience.maps.charts.ChartColor
import space.kscience.maps.charts.ChartController
import space.kscience.maps.charts.ChartDataStore
import space.kscience.maps.charts.ChartLineStyle
import space.kscience.maps.charts.ChartPoint
import space.kscience.maps.charts.ChartScale
import space.kscience.maps.charts.ChartSpec
import space.kscience.maps.charts.ChartStore
import space.kscience.maps.charts.composeChartDataSources
import space.kscience.maps.charts.benchmarks.ChartBenchmark
import space.kscience.maps.charts.chart
import space.kscience.maps.charts.xyData
import space.kscience.plotly.models.Bar
import space.kscience.plotly.models.Scatter
import kotlin.time.Instant

class CoordinateHypothesesPipelinePerformanceTest {
    @Test
    fun staticNumericLine100k() = staticNumericBenchmark("line")

    @Test
    fun staticNumericArea100k() = staticNumericBenchmark("area")

    @Test
    fun staticNumericBar100k() = staticNumericBenchmark("bar")

    @Test
    fun staticTime100k() = staticTimeBenchmark(100_000)

    @Test
    fun staticTime600Control() = staticTimeBenchmark(600)

    @Test
    fun liveNumericAppend100k() = liveNumericBenchmark(rolling = false)

    @Test
    fun liveNumericRolling100k() = liveNumericBenchmark(rolling = true)

    @Test
    fun styleOnlyNegativeControl() = styleOnlyBenchmark()

    @Test
    fun oneAxisConversionNegativeControl() = oneAxisBenchmark()

    @Test
    fun independentNumeric600OneView() = independentAppendPipeline(
        window = 600,
        batchSize = 1,
        viewCount = 1,
        kind = IndependentPipelineKind.NUMERIC_AREA,
    )

    @Test
    fun independentNumeric100kThreeViews() = independentAppendPipeline(
        window = STATIC_SIZE,
        batchSize = 100,
        viewCount = 3,
        kind = IndependentPipelineKind.NUMERIC_AREA,
    )

    @Test
    fun independentTime100kOneView() = independentAppendPipeline(
        window = STATIC_SIZE,
        batchSize = 1,
        viewCount = 1,
        kind = IndependentPipelineKind.TIME_AREA,
    )

    @Test
    fun independentImplicitBars100kOneView() = independentAppendPipeline(
        window = STATIC_SIZE,
        batchSize = 1,
        viewCount = 1,
        kind = IndependentPipelineKind.BAR,
    )

    private fun staticNumericBenchmark(kind: String) {
        if (!ChartBenchmark.enabled) return
        val scenario = numericScenario(kind, STATIC_SIZE)
        val verified = scenario.spec.toPlotly(scenario.data.snapshot)
        verifyNumericPlot(verified, kind, STATIC_SIZE)

        ChartBenchmark.measure("plotly.coordinates.static.numeric.$kind.100k") {
            ChartBenchmark.consume(scenario.spec.toPlotly(scenario.data.snapshot))
        }
    }

    private fun staticTimeBenchmark(size: Int) {
        if (!ChartBenchmark.enabled) return
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(List(size) { index -> timePoint(index) }))
        val spec = chart {
            xAxis = ChartAxis(scale = ChartScale.Time())
            line("signal", key)
        }
        val verified = assertIs<Scatter>(spec.toPlotly(data.snapshot).data.single())
        assertEquals(size, verified.x.strings.count())
        assertEquals(
            Instant.fromEpochMilliseconds(timePoint(0).x.toLong()).toString(),
            verified.x.strings.first(),
        )
        assertEquals(
            Instant.fromEpochMilliseconds(timePoint(size - 1).x.toLong()).toString(),
            verified.x.strings.last(),
        )
        assertEquals(size, verified.y.doubles.size)
        assertEquals(1.0, verified.y.doubles.first())
        assertEquals(size * 2.0 - 1.0, verified.y.doubles.last())

        ChartBenchmark.measure("plotly.coordinates.static.time.$size") {
            ChartBenchmark.consume(spec.toPlotly(data.snapshot))
        }
    }

    private fun liveNumericBenchmark(rolling: Boolean) = runBlocking {
        if (!ChartBenchmark.enabled) return@runBlocking
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(List(STATIC_SIZE) { index -> numericPoint(index) }))
        val store = ChartStore(chart { line("signal", key) }, data)
        val binding = store.bindPlotly(this)
        try {
            awaitAppliedRevision(binding, data.snapshot.revision)
            val initialData = data.snapshot.require(key).data
            var nextX = STATIC_SIZE.toDouble()
            val action = {
                if (!rolling) data.replace(key, initialData)
                val expectedRevision = data.snapshot.revision + 1L
                val point = numericPoint(nextX.toInt())
                data.append(key, listOf(point), maxPoints = if (rolling) STATIC_SIZE else null)
                nextX += 1.0
                runBlocking { awaitAppliedRevision(binding, expectedRevision) }
                ChartBenchmark.consume(binding.plot)
            }

            action()
            val trace = assertIs<Scatter>(binding.plot.data.single())
            assertEquals(if (rolling) STATIC_SIZE else STATIC_SIZE + 1, trace.x.doubles.size)
            assertEquals(STATIC_SIZE.toDouble(), trace.x.doubles.last())
            assertEquals(STATIC_SIZE * 2.0 + 1.0, trace.y.doubles.last())

            val scenario = if (rolling) "rolling" else "fixed-base-append"
            ChartBenchmark.measure("plotly.coordinates.live.numeric.$scenario.100k") { action() }
        } finally {
            binding.close()
        }
    }

    private fun styleOnlyBenchmark() = runBlocking {
        if (!ChartBenchmark.enabled) return@runBlocking
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(List(STATIC_SIZE) { index -> numericPoint(index) }))
        val store = ChartStore(chart { line("signal", key) }, data)
        val binding = store.bindPlotly(this)
        try {
            awaitAppliedRevision(binding, data.snapshot.revision)
            val trace = assertIs<Scatter>(binding.plot.data.single())
            val originalX = DoubleArray(STATIC_SIZE) { -it.toDouble() - 1.0 }
            val originalY = DoubleArray(STATIC_SIZE) { -it.toDouble() - 2.0 }
            trace.x.doubles = originalX
            trace.y.doubles = originalY
            var red = false
            val action = {
                red = !red
                val spec = chart {
                    line(
                        "signal",
                        key,
                        style = ChartLineStyle(
                            color = if (red) ChartColor(0xFFFF0000u) else ChartColor(0xFF0000FFu),
                        ),
                    )
                }
                store.replaceSpec(spec)
                runBlocking { awaitSpec(binding, spec) }
                ChartBenchmark.consume(binding.plot)
            }

            action()
            assertContentEquals(originalX, trace.x.doubles)
            assertContentEquals(originalY, trace.y.doubles)
            ChartBenchmark.measure("plotly.coordinates.control.style-only.100k") { action() }
            assertContentEquals(originalX, trace.x.doubles)
            assertContentEquals(originalY, trace.y.doubles)
        } finally {
            binding.close()
        }
    }

    private fun oneAxisBenchmark() = runBlocking {
        if (!ChartBenchmark.enabled) return@runBlocking
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(List(STATIC_SIZE) { index -> numericPoint(index) }))
        val store = ChartStore(chart { line("signal", key) }, data)
        val binding = store.bindPlotly(this)
        try {
            awaitAppliedRevision(binding, data.snapshot.revision)
            val trace = assertIs<Scatter>(binding.plot.data.single())
            val originalY = DoubleArray(STATIC_SIZE) { -it.toDouble() - 2.0 }
            trace.y.doubles = originalY
            var timeScale = false
            val action = {
                timeScale = !timeScale
                val spec = chart {
                    xAxis = ChartAxis(scale = if (timeScale) ChartScale.Time() else ChartScale.Linear)
                    line("signal", key)
                }
                store.replaceSpec(spec)
                runBlocking { awaitSpec(binding, spec) }
                ChartBenchmark.consume(binding.plot)
            }

            action()
            assertEquals(STATIC_SIZE, trace.x.strings.count())
            assertContentEquals(originalY, trace.y.doubles)
            ChartBenchmark.measure("plotly.coordinates.control.one-axis.100k") { action() }
            assertContentEquals(originalY, trace.y.doubles)
        } finally {
            binding.close()
        }
    }

    private fun independentAppendPipeline(
        window: Int,
        batchSize: Int,
        viewCount: Int,
        kind: IndependentPipelineKind,
    ) = runBlocking {
        if (!ChartBenchmark.enabled) return@runBlocking

        fun point(index: Long): ChartPoint = ChartPoint(
            x = if (kind == IndependentPipelineKind.TIME_AREA) {
                (TIME_ORIGIN_MILLIS + index).toDouble()
            } else {
                index.toDouble() + 1.0
            },
            y = 2.0 + sin(index.toDouble() / 12.0),
        )

        val storeA = ChartDataStore()
        val storeB = ChartDataStore()
        val keyA = storeA.addXy("a", xyData(List(window) { index -> point(index.toLong()) }))
        val keyB = storeB.addXy("b", xyData(List(window) { index -> point(index.toLong()) }))
        val source = composeChartDataSources(storeA, storeB)
        val spec = chart {
            if (kind == IndependentPipelineKind.TIME_AREA) {
                xAxis = ChartAxis(scale = ChartScale.Time())
            }
            when (kind) {
                IndependentPipelineKind.NUMERIC_AREA, IndependentPipelineKind.TIME_AREA -> {
                    line("line-a", keyA)
                    area("area-a", keyA, baseline = 1.0)
                    line("line-b", keyB)
                }

                IndependentPipelineKind.BAR -> {
                    bar("bar-a", keyA, width = null)
                    line("line-b", keyB)
                }
            }
        }
        val bindings = List(viewCount) { ChartController(spec, source).bindPlotly(this) }
        val bTraceIndex = if (kind == IndependentPipelineKind.BAR) 1 else 2
        val traceCount = if (kind == IndependentPipelineKind.BAR) 2 else 3

        try {
            val initialCompositeRevision = source.snapshot.revision
            bindings.forEach { awaitAppliedRevision(it, initialCompositeRevision) }

            val oldSnapshotA = storeA.snapshot
            val oldPayloadA = oldSnapshotA.require(keyA).data
            val oldPointsA = oldPayloadA.points.toList()
            val snapshotB = storeB.snapshot
            val payloadB = snapshotB.require(keyB).data
            val pointsB = payloadB.points.toList()
            val originalTraces = bindings.map { it.plot.data.toList() }
            originalTraces.forEach { traces -> assertEquals(traceCount, traces.size) }

            var nextIndex = window.toLong()
            val action: () -> Unit = {
                val batchStart = nextIndex
                val points = List(batchSize) { offset -> point(batchStart + offset) }
                nextIndex += batchSize
                storeA.append(keyA, points, maxPoints = window)
                val targetRevision = source.snapshot.revision
                runBlocking {
                    bindings.forEach { awaitAppliedRevision(it, targetRevision) }
                }
                bindings.forEach { ChartBenchmark.consume(it.plot) }
            }

            action()

            val currentSnapshotA = storeA.snapshot
            val currentPayloadA = currentSnapshotA.require(keyA).data
            val firstRetainedIndex = batchSize.toLong()
            val lastRetainedIndex = firstRetainedIndex + window - 1L
            val expectedX = DoubleArray(window) { offset -> point(firstRetainedIndex + offset).x }
            val expectedY = DoubleArray(window) { offset -> point(firstRetainedIndex + offset).y }
            val expectedBX = DoubleArray(window) { index -> point(index.toLong()).x }
            val expectedBY = DoubleArray(window) { index -> point(index.toLong()).y }
            val expectedTimeX = List(window) { offset ->
                Instant.fromEpochMilliseconds(TIME_ORIGIN_MILLIS + firstRetainedIndex + offset).toString()
            }
            val expectedBTimeX = List(window) { index ->
                Instant.fromEpochMilliseconds(TIME_ORIGIN_MILLIS + index).toString()
            }

            assertEquals(oldSnapshotA.revision + 1L, currentSnapshotA.revision)
            assertEquals(window, currentPayloadA.size)
            assertEquals(point(firstRetainedIndex), currentPayloadA.points.first())
            assertEquals(point(lastRetainedIndex), currentPayloadA.points.last())
            assertEquals(firstRetainedIndex, currentPayloadA.sampleIdAt(0))
            assertEquals(lastRetainedIndex, currentPayloadA.sampleIdAt(currentPayloadA.size - 1))
            assertSame(oldPayloadA, oldSnapshotA.require(keyA).data)
            assertEquals(oldPointsA, oldPayloadA.points)
            assertEquals(window, oldPayloadA.size)
            assertEquals((window - 1).toLong(), oldPayloadA.sampleIdAt(window - 1))

            assertSame(snapshotB, storeB.snapshot)
            assertSame(payloadB, storeB.snapshot.require(keyB).data)
            assertSame(payloadB, source.snapshot.require(keyB).data)
            assertEquals(pointsB, payloadB.points)

            bindings.forEachIndexed { viewIndex, binding ->
                assertEquals(traceCount, binding.plot.data.size)
                originalTraces[viewIndex].forEachIndexed { traceIndex, trace ->
                    assertSame(trace, binding.plot.data[traceIndex])
                }

                if (kind == IndependentPipelineKind.BAR) {
                    val bar = assertIs<Bar>(binding.plot.data[0])
                    assertContentEquals(expectedX, bar.x.doubles)
                    assertContentEquals(expectedY, bar.y.doubles)
                    assertEquals(currentPayloadA.suggestedBarWidth, bar.width.toDouble())
                    assertEquals(window, bar.base.size)
                    assertEquals(0.0, bar.base.first().toDouble())
                    assertEquals(0.0, bar.base.last().toDouble())
                } else {
                    val lineA = assertIs<Scatter>(binding.plot.data[0])
                    val areaA = assertIs<Scatter>(binding.plot.data[1])
                    assertContentEquals(expectedY, lineA.y.doubles)
                    assertContentEquals(expectedY + doubleArrayOf(1.0, 1.0), areaA.y.doubles)
                    if (kind == IndependentPipelineKind.TIME_AREA) {
                        val expectedAreaTimeX = expectedTimeX + listOf(expectedTimeX.last(), expectedTimeX.first())
                        assertEquals(expectedTimeX, lineA.x.strings.toList())
                        assertEquals(expectedAreaTimeX, areaA.x.strings.toList())
                    } else {
                        assertContentEquals(expectedX, lineA.x.doubles)
                        assertContentEquals(
                            expectedX + doubleArrayOf(expectedX.last(), expectedX.first()),
                            areaA.x.doubles,
                        )
                    }
                }

                val lineB = assertIs<Scatter>(binding.plot.data[bTraceIndex])
                if (kind == IndependentPipelineKind.TIME_AREA) {
                    assertEquals(expectedBTimeX, lineB.x.strings.toList())
                } else {
                    assertContentEquals(expectedBX, lineB.x.doubles)
                }
                assertContentEquals(expectedBY, lineB.y.doubles)
            }

            val bSentinels = bindings.mapIndexed { viewIndex, binding ->
                val lineB = assertIs<Scatter>(binding.plot.data[bTraceIndex])
                val sentinelX = if (kind == IndependentPipelineKind.TIME_AREA) {
                    null
                } else {
                    DoubleArray(window) { index -> -1.0 - viewIndex * window - index }
                }
                val sentinelY = DoubleArray(window) { index -> -10_000.0 - viewIndex * window - index }
                sentinelX?.let { lineB.x.doubles = it }
                lineB.y.doubles = sentinelY
                Triple(lineB, sentinelX, sentinelY)
            }

            ChartBenchmark.measure(
                "pipeline.plotly.append.${kind.metricName}.w$window.b$batchSize.v$viewCount",
            ) {
                action()
            }

            bSentinels.forEach { (lineB, sentinelX, sentinelY) ->
                sentinelX?.let { assertContentEquals(it, lineB.x.doubles) }
                assertContentEquals(sentinelY, lineB.y.doubles)
            }
        } finally {
            bindings.forEach(PlotlyBinding::close)
            bindings.forEach { it.job.join() }
        }
    }

    private fun numericScenario(kind: String, size: Int): NumericScenario {
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(List(size) { index -> numericPoint(index) }))
        val spec = chart {
            when (kind) {
                "line" -> line("signal", key)
                "area" -> area("signal", key, baseline = 2.0)
                "bar" -> bar("signal", key, baseline = 1.0)
                else -> error("Unknown coordinate scenario: $kind")
            }
        }
        return NumericScenario(data, spec)
    }

    private fun verifyNumericPlot(plot: space.kscience.plotly.Plot, kind: String, size: Int) {
        val trace = plot.data.single()
        val extra = if (kind == "area") 2 else 0
        val xs = trace.x.doubles
        val ys = trace.y.doubles
        assertEquals(size + extra, xs.size)
        assertEquals(size + extra, ys.size)
        for (index in 0 until size) {
            assertEquals(index.toDouble(), xs[index])
            val expectedY = when (kind) {
                "bar" -> index * 2.0
                else -> index * 2.0 + 1.0
            }
            assertEquals(expectedY, ys[index])
        }
        if (kind == "area") {
            assertEquals((size - 1).toDouble(), xs[size])
            assertEquals(0.0, xs[size + 1])
            assertEquals(2.0, ys[size])
            assertEquals(2.0, ys[size + 1])
        }
        if (kind == "bar") {
            val bar = assertIs<Bar>(trace)
            assertEquals(size, bar.base.size)
            assertEquals(1.0, bar.base.first().toDouble())
            assertEquals(1.0, bar.base.last().toDouble())
        }
    }

    private suspend fun awaitAppliedRevision(binding: PlotlyBinding, expectedRevision: Long) {
        withTimeout(APPLY_TIMEOUT_MILLIS) {
            binding.appliedDataRevision.first { revision -> revision != null && revision >= expectedRevision }
        }
    }

    private suspend fun awaitSpec(binding: PlotlyBinding, expected: ChartSpec) {
        withTimeout(APPLY_TIMEOUT_MILLIS) {
            binding.status.first { resolution -> resolution.spec === expected }
        }
    }

    private data class NumericScenario(val data: ChartDataStore, val spec: ChartSpec)

    private enum class IndependentPipelineKind(val metricName: String) {
        NUMERIC_AREA("numericArea"),
        TIME_AREA("timeArea"),
        BAR("bar"),
    }

    private companion object {
        const val STATIC_SIZE: Int = 100_000
        const val APPLY_TIMEOUT_MILLIS: Long = 10_000L
        const val TIME_ORIGIN_MILLIS: Long = 1_700_000_000_000L

        fun numericPoint(index: Int): ChartPoint = ChartPoint(index.toDouble(), index * 2.0 + 1.0)

        fun timePoint(index: Int): ChartPoint =
            ChartPoint((TIME_ORIGIN_MILLIS + index).toDouble(), index * 2.0 + 1.0)
    }
}
