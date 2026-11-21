package space.kscience.maps.charts.plotly

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import space.kscience.maps.charts.ChartAxis
import space.kscience.maps.charts.ChartColor
import space.kscience.maps.charts.ChartDataStore
import space.kscience.maps.charts.ChartLineStyle
import space.kscience.maps.charts.ChartPoint
import space.kscience.maps.charts.ChartScale
import space.kscience.maps.charts.ChartSpec
import space.kscience.maps.charts.ChartStore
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

    private companion object {
        const val STATIC_SIZE: Int = 100_000
        const val APPLY_TIMEOUT_MILLIS: Long = 10_000L
        const val TIME_ORIGIN_MILLIS: Long = 1_700_000_000_000L

        fun numericPoint(index: Int): ChartPoint = ChartPoint(index.toDouble(), index * 2.0 + 1.0)

        fun timePoint(index: Int): ChartPoint =
            ChartPoint((TIME_ORIGIN_MILLIS + index).toDouble(), index * 2.0 + 1.0)
    }
}
