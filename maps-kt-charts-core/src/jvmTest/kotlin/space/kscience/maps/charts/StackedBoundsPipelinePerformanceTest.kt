package space.kscience.maps.charts

import kotlin.test.Test
import kotlin.test.assertEquals
import space.kscience.maps.charts.benchmarks.ChartBenchmark

class StackedBoundsPipelinePerformanceTest {
    @Test
    fun freshResolveStackVsOverlayScenarios() {
        if (!ChartBenchmark.enabled) return

        for (grid in StackedBoundsPerformanceGrid.values()) {
            for (layerCount in listOf(2, 8)) {
                for (size in listOf(600, 100_000)) {
                    val fixture = stackedBoundsPerformanceFixture(size, layerCount, grid)
                    val stackSpec = fixture.spec.copy(barMode = BarMode.Stack)
                    val overlaySpec = fixture.spec.copy(barMode = BarMode.Overlay)

                    ChartBenchmark.measure(
                        "bounds.stackedBounds.freshResolve." + grid.label +
                            ".layers" + layerCount + ".n" + size + ".stack",
                    ) {
                        val resolved = resolveChart(stackSpec, fixture.snapshot).requireResolved()
                        ChartBenchmark.consume(resolved.dataBounds)
                    }
                    ChartBenchmark.measure(
                        "bounds.stackedBounds.freshResolve." + grid.label +
                            ".layers" + layerCount + ".n" + size + ".overlay",
                    ) {
                        val resolved = resolveChart(overlaySpec, fixture.snapshot).requireResolved()
                        ChartBenchmark.consume(resolved.dataBounds)
                    }
                }
            }
        }
    }

    @Test
    fun cachedEffectiveBoundsControl() {
        if (!ChartBenchmark.enabled) return

        val fixture = stackedBoundsPerformanceFixture(
            size = 100_000,
            layerCount = 8,
            grid = StackedBoundsPerformanceGrid.ALIGNED,
        )
        val resolved = resolveChart(
            fixture.spec.copy(barMode = BarMode.Stack),
            fixture.snapshot,
        ).requireResolved()
        val expected = resolved.effectiveBounds()

        ChartBenchmark.measure(
            "bounds.stackedBounds.cachedEffectiveBounds.aligned.layers8.n100000.control",
        ) {
            ChartBenchmark.consume(resolved.effectiveBounds())
        }
        assertEquals(expected, resolved.effectiveBounds())
    }
}

private enum class StackedBoundsPerformanceGrid(val label: String) {
    ALIGNED("aligned"),
    DISJOINT("disjoint"),
    SPARSE("sparse"),
}

private data class StackedBoundsPerformanceFixture(
    val spec: ChartSpec,
    val snapshot: ChartDataSnapshot,
)

private fun stackedBoundsPerformanceFixture(
    size: Int,
    layerCount: Int,
    grid: StackedBoundsPerformanceGrid,
): StackedBoundsPerformanceFixture {
    val store = ChartDataStore()
    val layers = (0 until layerCount).map { layerIndex ->
        val points = List(size) { sampleIndex ->
            val x = when (grid) {
                StackedBoundsPerformanceGrid.ALIGNED -> sampleIndex.toDouble()
                StackedBoundsPerformanceGrid.DISJOINT ->
                    sampleIndex * (layerCount + 1.0) + layerIndex
                StackedBoundsPerformanceGrid.SPARSE -> {
                    val lane = sampleIndex * (layerCount + 1.0)
                    if (sampleIndex % 32 == 0) lane else lane + layerIndex
                }
            }
            val y = 0.25 + ((sampleIndex + layerIndex * 3) % 17) / 17.0
            ChartPoint(x, y)
        }
        val key = store.addXy("layer-$layerIndex", xyData(points))
        BarChartLayer(
            id = "bar-$layerIndex",
            data = key,
            width = 0.8,
        )
    }
    return StackedBoundsPerformanceFixture(
        spec = ChartSpec(layers, barMode = BarMode.Stack),
        snapshot = store.snapshot,
    )
}
