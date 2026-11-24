package space.kscience.maps.charts

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class BarCullingTest {
    @Test
    fun cullingAccountsForFloatRoundingAtTheHitHalo() {
        for ((plot, x, screenX) in listOf(
            Triple(Rect(-20_000_000f, 0f, 20_000_000f, 100f), 1.000000055, 19_999_998f),
        )) {
            val store = ChartDataStore()
            val key = store.addXy("rounding", xyData(listOf(ChartPoint(x, 0.5))))
            val layer = BarChartLayer("rounding", key, width = 1e-10)
            val chart = resolveChart(ChartSpec(listOf(layer)), store.snapshot).requireResolved()
            val transform = ChartTransform(plot, ChartBounds(ChartRange(0.0, 1.0), ChartRange(0.0, 1.0)), ChartScale.Linear, ChartScale.Linear)
            val point = Offset(screenX, 75f)
            val oracle = fullBarOracle(chart, transform).single()
            assertTrue(oracle.rect.inflate(2f).contains(point), "Invalid rounding fixture: $oracle")
            assertEquals(ChartHit.Bar(layer.id, key, chart.xySnapshot(layer).generation, 0L), hitTest(PreparedChartGeometry(chart, transform), point, 0f))
        }
    }

    @Test
    fun sortedCullingPreservesMixedWidthsStacksAndNonlinearFallback() {
        val store = ChartDataStore()
        val keys = List(3) { layer ->
            store.addXy("layer-$layer", xyData(List(300) { index ->
                ChartPoint(100.0 + index / 2, if (index % 3 == 0) -2.0 - layer else 3.0 + layer)
            }))
        }
        val layers = keys.mapIndexed { index, key ->
            BarChartLayer("layer-$index", key, baseline = index - 1.0, width = listOf(0.1, 40.0, 3.0)[index])
        }
        for (scale in listOf(ChartScale.Linear, ChartScale.Time(), ChartScale.Log())) {
            for (mode in BarMode.entries) {
                val chart = resolveChart(
                    ChartSpec(layers, xAxis = ChartAxis(scale = scale, range = ChartRange(100.0, 300.0)), barMode = mode),
                    store.snapshot,
                ).requireResolved()
                val transform = ChartTransform(
                    Rect(80f, 40f, 880f, 640f),
                    ChartBounds(ChartRange(200.0, 210.0), ChartRange(-20.0, 20.0)),
                    scale,
                    ChartScale.Linear,
                )
                val expected = fullBarOracle(chart, transform).filter { it.intersects(transform.plot) }
                val actual = PreparedChartGeometry(chart, transform).bars
                    .filter { it.rect.intersectsIncludingBoundary(transform.plot) }.map { it.snapshot(chart) }
                assertEquals(expected, actual, "$scale / $mode")
            }
        }
    }

    @Test
    fun visiblePreparedBarsMatchIndependentFullGeometryForEachMode() {
        val store = ChartDataStore()
        val firstKey = store.addXy("first", xyData(firstLayerPoints()))
        val secondKey = store.addXy("second", xyData(secondLayerPoints()))
        val layers = listOf(
            BarChartLayer("first", firstKey, baseline = 1.0, width = 1.0),
            BarChartLayer("second", secondKey, baseline = -1.0, width = 1.0),
        )
        val transform = viewportTransform()

        for (mode in listOf(BarMode.Overlay, BarMode.Group, BarMode.Stack)) {
            val chart = resolveChart(
                ChartSpec(layers, xAxis = xAxis(), yAxis = yAxis(), barMode = mode),
                store.snapshot,
            ).requireResolved()
            val oracle = fullBarOracle(chart, transform)
            val expectedVisible = oracle.filter { it.intersects(transform.plot) }
            val actualVisible = PreparedChartGeometry(chart, transform).bars
                .filter { it.rect.intersectsIncludingBoundary(transform.plot) }
                .map { it.snapshot(chart) }

            assertEquals(expectedVisible, actualVisible, "bar geometry in $mode mode")
            val xMinLayer = if (mode == BarMode.Group) "second" else "first"
            assertTrue(expectedVisible.any { it.layerId == xMinLayer && it.pointIndex == 2 }, "x-min bar in $mode mode")
            assertTrue(expectedVisible.any { it.layerId == "first" && it.pointIndex == 5 }, "x-max bar in $mode mode")

            if (mode != BarMode.Group) {
                assertTrue(expectedVisible.any { it.layerId == "first" && it.pointIndex == 1 }, "left tangent bar in $mode mode")
                assertTrue(expectedVisible.any { it.layerId == "first" && it.pointIndex == 6 }, "right tangent bar in $mode mode")
            }
        }
    }

    @Test
    fun cullsFarOffscreenBars() {
        val store = ChartDataStore()
        val key = store.addXy(
            "bars",
            xyData(listOf(ChartPoint(5, 5), ChartPoint(-100, 5), ChartPoint(100, 5))),
        )
        val layer = BarChartLayer("bars", key, width = 1.0)
        val chart = resolveChart(
            ChartSpec(listOf(layer), xAxis = xAxis(), yAxis = yAxis(), barMode = BarMode.Overlay),
            store.snapshot,
        ).requireResolved()

        val prepared = PreparedChartGeometry(chart, viewportTransform())

        assertEquals(listOf(0L), prepared.bars.map { chart.xy(layer).sampleIdAt(it.pointIndex) })
    }

    @Test
    fun hitAndSelectionRetainBarsJustOutsideThePlot() {
        val store = ChartDataStore()
        val key = store.addXy("bars", xyData(listOf(ChartPoint(-0.05, 1.0))))
        val layer = BarChartLayer("bars", key, width = 0.02)
        val chart = resolveChart(
            ChartSpec(listOf(layer), xAxis = xAxis(), yAxis = ChartAxis(range = ChartRange(-1.0, 1.0)), barMode = BarMode.Overlay),
            store.snapshot,
        ).requireResolved()
        val transform = viewportTransform(y = ChartRange(-1.0, 1.0))
        val prepared = PreparedChartGeometry(chart, transform)
        val position = transform.toScreen(ChartPoint(-0.05, 0.5))
        val rectangle = Rect(position - Offset(1f, 1f), position + Offset(1f, 1f))
        val expected = ChartHit.Bar("bars", key, chart.xySnapshot(layer).generation, chart.xy(layer).sampleIdAt(0))

        assertFalse(transform.plot.contains(position))
        assertTrue(transform.plot.inflate(8f).contains(position))
        assertTrue(rectangle.right < transform.plot.left)
        assertEquals(expected, hitTest(chart, transform, position, 8f))
        assertEquals(expected, hitTest(prepared, position, 8f))
        assertEquals(expected, hitTest(prepared, Offset(transform.plot.left - 7f, position.y), 8f))
        assertEquals(setOf(expected), selectHits(chart, transform, rectangle))
        assertEquals(setOf(expected), selectHits(prepared, rectangle))
    }

    @Test
    fun duplicateXBarsKeepSampleIdentityAfterRollingAndStackBySign() {
        val store = ChartDataStore()
        val key = store.addXy(
            "bars",
            xyData(listOf(ChartPoint(5, 3), ChartPoint(5, -2), ChartPoint(5, 4))),
        )
        val layer = BarChartLayer("bars", key, baseline = 1.0, width = 2.0)
        val spec = ChartSpec(
            listOf(layer),
            xAxis = ChartAxis(range = ChartRange(0.0, 10.0)),
            yAxis = ChartAxis(range = ChartRange(-3.0, 8.0)),
            barMode = BarMode.Stack,
        )

        store.append(key, listOf(ChartPoint(5, 4)), maxPoints = 3)
        val chart = resolveChart(spec, store.snapshot).requireResolved()
        val transform = viewportTransform(y = ChartRange(-3.0, 8.0))
        val prepared = PreparedChartGeometry(chart, transform)
        val bars = prepared.bars
        val sampleIds = bars.map { chart.xy(layer).sampleIdAt(it.pointIndex) }
        val expectedHits = sampleIds.map { ChartHit.Bar("bars", key, chart.xySnapshot(layer).generation, it) }
        val yPositions = listOf(-0.5, 2.5, 5.5)

        assertEquals(listOf(1L, 2L, 3L), sampleIds)
        assertEquals(listOf(1.0, 1.0, 4.0), bars.map { it.baseline })
        bars.indices.forEach { index ->
            assertSame(bars[index], assertNotNull(prepared.bar("bars", sampleIds[index])))
        }

        val selected = yPositions.mapIndexed { index, y ->
            val position = transform.toScreen(ChartPoint(5, y))
            assertEquals(expectedHits[index], hitTest(prepared, position, 0f))
            selectHits(prepared, Rect(position - Offset(1f, 1f), position + Offset(1f, 1f)))
        }.flatten().toSet()

        assertEquals(expectedHits.toSet(), selected)
    }

    private data class BarSnapshot(
        val layerId: String,
        val pointIndex: Int,
        val sampleId: Long,
        val point: ChartPoint,
        val baseline: Double,
        val rect: Rect,
    ) {
        fun intersects(plot: Rect): Boolean =
            rect.right >= plot.left && rect.left <= plot.right && rect.bottom >= plot.top && rect.top <= plot.bottom
    }

    private fun fullBarOracle(chart: ResolvedChart, transform: ChartTransform): List<BarSnapshot> {
        val layers = chart.spec.layers.filterIsInstance<BarChartLayer>().filter { it.visible }
        val positive = mutableMapOf<Double, Double>()
        val negative = mutableMapOf<Double, Double>()
        return buildList {
            layers.forEachIndexed { layerIndex, layer ->
                val data = chart.xy(layer)
                val baseWidth = layer.width ?: data.suggestedBarWidth
                for (pointIndex in 0 until data.size) {
                    val point = data.points[pointIndex]
                    val center: Double
                    val width: Double
                    val baseline: Double
                    val value: Double
                    when (chart.spec.barMode) {
                        BarMode.Overlay -> {
                            center = point.x
                            width = baseWidth
                            baseline = layer.baseline
                            value = point.y
                        }
                        BarMode.Group -> {
                            width = baseWidth / layers.size * 0.9
                            center = point.x + (layerIndex - (layers.size - 1) / 2.0) * (baseWidth / layers.size)
                            baseline = layer.baseline
                            value = point.y
                        }
                        BarMode.Stack -> {
                            val stacks = if (point.y >= layer.baseline) positive else negative
                            baseline = stacks[point.x] ?: layer.baseline
                            value = baseline + (point.y - layer.baseline)
                            stacks[point.x] = value
                            center = point.x
                            width = baseWidth
                        }
                    }
                    val rect = Rect(
                        transform.toScreenX(center - width / 2.0),
                        transform.toScreenY(max(baseline, value)),
                        transform.toScreenX(center + width / 2.0),
                        transform.toScreenY(min(baseline, value)),
                    )
                    add(BarSnapshot(layer.id, pointIndex, data.sampleIdAt(pointIndex), point, baseline, rect))
                }
            }
        }
    }

    private fun BarGeometry.snapshot(chart: ResolvedChart): BarSnapshot = BarSnapshot(
        layer.id,
        pointIndex,
        chart.xy(layer).sampleIdAt(pointIndex),
        point,
        baseline,
        rect,
    )

    private fun Rect.intersectsIncludingBoundary(other: Rect): Boolean =
        right >= other.left && left <= other.right && bottom >= other.top && top <= other.bottom

    private fun firstLayerPoints(): List<ChartPoint> = listOf(
        ChartPoint(-100, 3),
        ChartPoint(-0.5, 2),
        ChartPoint(0, 4),
        ChartPoint(2, 3),
        ChartPoint(2, -1),
        ChartPoint(10, 5),
        ChartPoint(10.5, 2),
        ChartPoint(100, -4),
        ChartPoint(5, 40),
        ChartPoint(5, -40),
    )

    private fun secondLayerPoints(): List<ChartPoint> = listOf(
        ChartPoint(-100, -3),
        ChartPoint(-0.5, -2),
        ChartPoint(0, 2),
        ChartPoint(2, -2),
        ChartPoint(2, 3),
        ChartPoint(10, -1),
        ChartPoint(10.5, 3),
        ChartPoint(100, 4),
        ChartPoint(5, 45),
        ChartPoint(5, -35),
    )

    private fun viewportTransform(y: ChartRange = ChartRange(-5.0, 10.0)): ChartTransform = ChartTransform(
        Rect(0f, 0f, 1000f, 600f),
        ChartBounds(ChartRange(0.0, 10.0), y),
        ChartScale.Linear,
        ChartScale.Linear,
    )

    private fun xAxis(): ChartAxis = ChartAxis(range = ChartRange(0.0, 10.0))

    private fun yAxis(): ChartAxis = ChartAxis(range = ChartRange(-5.0, 10.0))
}
