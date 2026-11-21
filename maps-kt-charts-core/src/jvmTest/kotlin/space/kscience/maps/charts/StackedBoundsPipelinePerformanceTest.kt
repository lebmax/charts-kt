package space.kscience.maps.charts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import space.kscience.maps.charts.benchmarks.ChartBenchmark

class StackedBoundsPipelinePerformanceTest {
    @Test
    fun unsortedFallbackControl() {
        if (!ChartBenchmark.enabled) return
        for (size in listOf(600, 100_000)) {
            val a = ChartDataStore()
            val b = ChartDataStore()
            fun points(offset: Int) = List(size) { index ->
                val x = when (index) {
                    size / 2 -> index + 1
                    size / 2 + 1 -> index - 1
                    else -> index
                }
                ChartPoint(x, offset + index % 17)
            }
            val keyA = a.addXy("a", xyData(points(1)))
            val keyB = b.addXy("b", xyData(points(2)))
            val oldA = a.snapshot
            val oldB = b.snapshot
            val snapshot = composeChartDataSources(a, b).snapshot
            val spec = ChartSpec(
                listOf(BarChartLayer("a", keyA, width = 0.8), BarChartLayer("b", keyB, width = 0.8)),
                barMode = BarMode.Stack,
            )
            val expected = resolveChart(spec, snapshot).requireResolved().dataBounds
            ChartBenchmark.measure("bounds.stackedBounds.fallback.unsorted.layers2.n$size.control") {
                ChartBenchmark.consume(resolveChart(spec, snapshot).requireResolved().dataBounds)
            }
            assertEquals(expected, resolveChart(spec, snapshot).requireResolved().dataBounds)
            assertSame(oldA, a.snapshot)
            assertSame(oldB, b.snapshot)
            assertSame(oldA.require(keyA).data, snapshot.require(keyA).data)
            assertSame(oldB.require(keyB).data, snapshot.require(keyB).data)
        }
    }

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
