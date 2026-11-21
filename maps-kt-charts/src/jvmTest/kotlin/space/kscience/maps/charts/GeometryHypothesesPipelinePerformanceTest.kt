package space.kscience.maps.charts

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.sin
import kotlin.test.Test
import space.kscience.maps.charts.benchmarks.ChartBenchmark

class GeometryHypothesesPipelinePerformanceTest {
    @Test
    fun sortedOverlayVisibleOnePercent() {
        if (!ChartBenchmark.enabled) return
        val fixture = barFixture(BarMode.Overlay, listOf(true), visibleFraction = 0.01)
        measureGeometry("geometry.sorted.overlay.visible1pct.100000", fixture)
    }

    @Test
    fun sortedGroupVisibleTenPercent() {
        if (!ChartBenchmark.enabled) return
        val fixture = barFixture(BarMode.Group, listOf(true, true), visibleFraction = 0.10)
        measureGeometry("geometry.sorted.group.visible10pct.100000", fixture)
    }

    @Test
    fun sortedStackVisibleTenPercent() {
        if (!ChartBenchmark.enabled) return
        val fixture = barFixture(BarMode.Stack, listOf(true, true), visibleFraction = 0.10)
        measureGeometry("geometry.sorted.stack.visible10pct.100000", fixture)
    }

    @Test
    fun sortedOverlayFullViewport() {
        if (!ChartBenchmark.enabled) return
        val fixture = barFixture(BarMode.Overlay, listOf(true), visibleFraction = 1.0)
        measureGeometry("geometry.sorted.overlay.full.100000", fixture)
    }

    @Test
    fun unsortedOverlayControl() {
        if (!ChartBenchmark.enabled) return
        val fixture = barFixture(BarMode.Overlay, listOf(false), visibleFraction = 0.10)
        measureGeometry("geometry.unsorted.overlay.control.100000", fixture)
    }

    @Test
    fun logFallbackControl() {
        if (!ChartBenchmark.enabled) return
        val fixture = barFixture(BarMode.Overlay, listOf(true), visibleFraction = 0.10, logX = true)
        measureGeometry("geometry.log.fallback.control.100000", fixture)
    }

    @Test
    fun cachedHitControl() {
        if (!ChartBenchmark.enabled) return
        val fixture = barFixture(BarMode.Overlay, listOf(true), visibleFraction = 0.01)
        val prepared = PreparedChartGeometry(fixture.chart, fixture.transform)
        ChartBenchmark.consume(prepared.bars.size)
        val query = Offset(
            fixture.transform.toScreenX(fixture.queryX),
            fixture.transform.toScreenY(4.0),
        )

        ChartBenchmark.measure("geometry.cachedhit.sorted.overlay.visible1pct.100000") {
            ChartBenchmark.consume(hitTest(prepared, query, 8f))
        }
    }

    @Test
    fun appendResolvePrepareAndDrawLineAreaAndBars600OneView() {
        if (!ChartBenchmark.enabled) return
        measureCompletePipeline(600, 1)
    }

    @Test
    fun appendResolvePrepareAndDrawLineAreaAndBars600ThreeViews() {
        if (!ChartBenchmark.enabled) return
        measureCompletePipeline(600, 3)
    }

    @Test
    fun appendResolvePrepareAndDrawLineAreaAndBars100000OneView() {
        if (!ChartBenchmark.enabled) return
        measureCompletePipeline(100_000, 1)
    }

    @Test
    fun appendResolvePrepareAndDrawLineAreaAndBars100000ThreeViews() {
        if (!ChartBenchmark.enabled) return
        measureCompletePipeline(100_000, 3)
    }

    @Test
    fun appendResolvePrepareImplicitBars100000() {
        if (!ChartBenchmark.enabled) return
        measureCompletePipeline(100_000, 1, implicitWidth = true)
    }

    private data class BarFixture(
        val chart: ResolvedChart,
        val transform: ChartTransform,
        val queryX: Double,
    )

    private fun barFixture(mode: BarMode, sortedLayers: List<Boolean>, visibleFraction: Double, logX: Boolean = false): BarFixture {
        val sampleCount = SAMPLE_COUNT
        val shift = if (logX) 1.0 else 0.0
        val xScale = if (logX) ChartScale.Log() else ChartScale.Linear
        val store = ChartDataStore()
        val keys = sortedLayers.mapIndexed { layerIndex, sorted ->
            val points = List(sampleCount) { index ->
                val x = if (sorted) index.toDouble() else if (index % 2 == 0) index.toDouble() else (sampleCount - index).toDouble()
                ChartPoint(x + shift, 1.0 + (index + layerIndex) % 7)
            }
            store.addXy("bars-$layerIndex", xyData(points))
        }
        val layers = keys.mapIndexed { index, key ->
            BarChartLayer("bar-$index", key, width = 1.0)
        }
        val spec = ChartSpec(
            layers,
            xAxis = ChartAxis(scale = xScale, range = ChartRange(shift, sampleCount - 1.0 + shift)),
            yAxis = ChartAxis(range = ChartRange(0.0, 10.0)),
            barMode = mode,
        )
        val chart = resolveChart(spec, store.snapshot).requireResolved()
        val viewportWidth = (sampleCount - 1) * visibleFraction
        val queryX = ((sampleCount - 1) - viewportWidth) / 2.0 + viewportWidth / 2.0 + shift
        val viewport = if (visibleFraction == 1.0) {
            ChartRange(shift, sampleCount - 1.0 + shift)
        } else {
            ChartRange(queryX - viewportWidth / 2.0, queryX + viewportWidth / 2.0)
        }
        val transform = ChartTransform(
            Rect(0f, 0f, 1000f, 700f),
            ChartBounds(viewport, ChartRange(0.0, 10.0)),
            xScale,
            ChartScale.Linear,
        )
        return BarFixture(chart, transform, queryX)
    }

    private fun measureGeometry(name: String, fixture: BarFixture) {
        ChartBenchmark.measure(name) {
            val bars = computeBarGeometry(fixture.chart, fixture.transform)
            var boundsChecksum = bars.size.toDouble()
            for (bar in bars) {
                boundsChecksum += bar.rect.left + bar.rect.top + bar.rect.right + bar.rect.bottom
            }
            ChartBenchmark.consume(boundsChecksum)
        }
    }

    private fun measureCompletePipeline(sampleCount: Int, viewCount: Int, implicitWidth: Boolean = false) {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(List(sampleCount) { index -> ChartPoint(index, sin(index / 12.0)) }))
        val line = LineChartLayer("line", key)
        val area = AreaChartLayer("area", key)
        val bar = BarChartLayer("bar", key, width = if (implicitWidth) null else 1.0)
        val spec = ChartSpec(
            listOf(line, area, bar),
            xAxis = ChartAxis(range = ChartRange(0.0, sampleCount.toDouble())),
            yAxis = ChartAxis(range = ChartRange(-2.0, 2.0)),
            barMode = BarMode.Overlay,
        )
        val decimationCaches = List(viewCount) { LineDecimationCache() }
        var nextX = sampleCount.toDouble()

        val widthLabel = if (implicitWidth) ".implicit-width" else ""
        ChartBenchmark.measure("pipeline.append.resolve.prepare.paths.n$sampleCount.v$viewCount$widthLabel") {
            val x = nextX++
            store.append(key, listOf(ChartPoint(x, sin(x / 12.0))), maxPoints = sampleCount)
            val transform = ChartTransform(
                Rect(0f, 0f, 600f, 400f),
                ChartBounds(ChartRange(x - sampleCount * 0.55, x - sampleCount * 0.45), ChartRange(-2.0, 2.0)),
                ChartScale.Linear,
                ChartScale.Linear,
            )
            repeat(viewCount) { viewIndex ->
                val chart = resolveChart(spec, store.snapshot).requireResolved()
                val geometry = PreparedChartGeometry(chart, transform)
                val drawing = ChartDrawing(geometry, true, decimationCaches[viewIndex])
                val lineBounds = drawing.line(line).getBounds()
                val areaBounds = drawing.area(area).getBounds()
                val bars = geometry.bars(bar.id)
                var checksum = bars.size.toDouble() + lineBounds.left + lineBounds.top + areaBounds.right + areaBounds.bottom
                for (preparedBar in bars) {
                    checksum += preparedBar.rect.left + preparedBar.rect.top + preparedBar.rect.right + preparedBar.rect.bottom
                }
                ChartBenchmark.consume(checksum)
            }
        }
    }

    private companion object {
        const val SAMPLE_COUNT = 100_000
    }
}
