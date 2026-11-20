package space.kscience.maps.charts

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ChartGeometryTest {
    @Test
    fun hitTestFindsPointBarAndHeatmapCell() {
        val store = ChartDataStore()
        val points = store.addXy("points", xyData(listOf(ChartPoint(1, 2))))
        val bars = store.addXy("bars", xyData(listOf(ChartPoint(3, 4))))
        val matrix = store.addGrid("matrix", gridData(listOf(5.0), listOf(6.0), listOf(listOf(7.0))))
        val chart = resolveChart(chart { scatter("points", points); bar("bars", bars); heatmap("matrix", matrix) }, store.snapshot).requireResolved()
        val transform = ChartTransform(Rect(0f, 0f, 600f, 600f), ChartBounds(ChartRange(0.0, 6.0), ChartRange(0.0, 7.0)), ChartScale.Linear, ChartScale.Linear)

        assertIs<ChartHit.Point>(hitTest(chart, transform, transform.toScreen(ChartPoint(1, 2)), 8f))
        assertIs<ChartHit.Bar>(hitTest(chart, transform, transform.toScreen(ChartPoint(3, 2)), 8f))
        assertIs<ChartHit.Cell>(hitTest(chart, transform, transform.toScreen(ChartPoint(5, 6)), 8f))
    }

    @Test
    fun hitTestPrefersBarsThenHeatmapThenPoints() {
        val store = ChartDataStore()
        val barData = store.addXy("bar", xyData(listOf(ChartPoint(5, 5))))
        val pointData = store.addXy("point", xyData(listOf(ChartPoint(5, 5))))
        val gridData = store.addGrid("grid", gridData(listOf(5.0), listOf(5.0), listOf(listOf(1.0))))
        val allLayers = resolveChart(
            chart { bar("bar", barData, width = 2.0); heatmap("grid", gridData); scatter("point", pointData) },
            store.snapshot,
        ).requireResolved()
        val withoutBar = resolveChart(
            chart { heatmap("grid", gridData); scatter("point", pointData) },
            store.snapshot,
        ).requireResolved()
        val transform = transform()
        val position = transform.toScreen(ChartPoint(5, 5))

        assertIs<ChartHit.Bar>(hitTest(allLayers, transform, position, 8f))
        assertIs<ChartHit.Cell>(hitTest(withoutBar, transform, position, 8f))
    }

    @Test
    fun hitTestKeepsLastEqualDistancePointForDuplicateX() {
        val store = ChartDataStore()
        val data = store.addXy("points", xyData(listOf(ChartPoint(5, 5), ChartPoint(5, 5))))
        val chart = resolveChart(chart { scatter("points", data) }, store.snapshot).requireResolved()
        val transform = transform()

        val hit = assertIs<ChartHit.Point>(hitTest(chart, transform, transform.toScreen(ChartPoint(5, 5)), 8f))

        assertEquals(1L, hit.sampleId)
    }

    @Test
    fun heatmapHitKeepsNullCellsAndScreenYBoundaryOwnership() {
        val store = ChartDataStore()
        val data = store.addGrid("grid", gridData(listOf(0.0, 2.0), listOf(0.0, 2.0), listOf(listOf(null, 2.0), listOf(3.0, 4.0))))
        val chart = resolveChart(chart { heatmap("grid", data) }, store.snapshot).requireResolved()
        val transform = transform()

        val nullCell = assertIs<ChartHit.Cell>(hitTest(chart, transform, transform.toScreen(ChartPoint(0, 0)), 8f))
        val horizontalBoundary = assertIs<ChartHit.Cell>(hitTest(chart, transform, transform.toScreen(ChartPoint(1, 0)), 8f))
        val verticalBoundary = assertIs<ChartHit.Cell>(hitTest(chart, transform, transform.toScreen(ChartPoint(0, 1)), 8f))

        assertEquals(0, nullCell.row)
        assertEquals(0, nullCell.column)
        assertEquals(0, horizontalBoundary.row)
        assertEquals(1, horizontalBoundary.column)
        assertEquals(0, verticalBoundary.row)
        assertEquals(0, verticalBoundary.column)
    }

    @Test
    fun selectionUsesHeatmapCentersIncludingNullCells() {
        val store = ChartDataStore()
        val data = store.addGrid("grid", gridData(listOf(0.0, 2.0), listOf(0.0, 2.0), listOf(listOf(null, 2.0), listOf(3.0, 4.0))))
        val chart = resolveChart(chart { heatmap("grid", data) }, store.snapshot).requireResolved()
        val transform = transform()
        val center = transform.toScreen(ChartPoint(0, 0))

        val selected = selectHits(chart, transform, Rect(center - Offset(1f, 1f), center + Offset(1f, 1f)))

        assertEquals(setOf(ChartHit.Cell("grid", data, chart.gridSnapshot(chart.spec.layers.single() as HeatmapChartLayer).generation, 0, 0)), selected)
    }

    @Test
    fun selectionIsNotClippedToPlotAndHitTestAllowsMarginOutsidePlot() {
        val store = ChartDataStore()
        val data = store.addXy("points", xyData(listOf(ChartPoint(-0.1, 5))))
        val chart = resolveChart(chart { scatter("points", data) }, store.snapshot).requireResolved()
        val transform = transform()
        val point = transform.toScreen(ChartPoint(-0.1, 5))

        assertIs<ChartHit.Point>(hitTest(chart, transform, point, 8f))
        assertTrue(selectHits(chart, transform, Rect(point - Offset(1f, 1f), point + Offset(1f, 1f))).isNotEmpty())
        assertNull(hitTest(chart, transform, Offset(-20f, transform.plot.center.y), 8f))
    }

    @Test
    fun preparedGeometryCachesBarAndHeatmapGeometryAndKeepsColdWrapperResults() {
        val store = ChartDataStore()
        val bars = store.addXy("bars", xyData(listOf(ChartPoint(5, 5))))
        val points = store.addXy("points", xyData(listOf(ChartPoint(1, 1), ChartPoint(5, 5), ChartPoint(9, 9))))
        val grid = store.addGrid("grid", gridData(listOf(0.0, 2.0), listOf(0.0, 2.0), listOf(listOf(1.0, 2.0), listOf(3.0, 4.0))))
        val chart = resolveChart(
            chart { bar("bars", bars, width = 1.0); scatter("points", points); heatmap("grid", grid) },
            store.snapshot,
        ).requireResolved()
        val transform = transform()
        val prepared = PreparedChartGeometry(chart, transform)
        val heatmapLayer = chart.spec.layers.filterIsInstance<HeatmapChartLayer>().single()
        val scatterLayer = chart.spec.layers.filterIsInstance<ScatterChartLayer>().single()
        val position = transform.toScreen(ChartPoint(5, 5))
        val rectangle = Rect(position - Offset(1f, 1f), position + Offset(1f, 1f))

        val bar = prepared.bars.single()
        val layerBars = prepared.bars("bars")
        val heatmap = prepared.heatmap(heatmapLayer)

        assertSame(bar, prepared.bar("bars", 0L))
        assertSame(layerBars, prepared.bars("bars"))
        assertEquals(listOf(bar), layerBars)
        assertSame(heatmap, prepared.heatmap(heatmapLayer))
        assertEquals(listOf(-1.0, 1.0, 3.0), heatmap.xEdges)
        assertEquals(listOf(-1.0, 1.0, 3.0), heatmap.yEdges)
        assertEquals(0..1, prepared.visibleHeatmapRows(heatmapLayer))
        assertEquals(0..1, prepared.visibleHeatmapColumns(heatmapLayer))
        assertEquals(0..2, prepared.visiblePointIndices(scatterLayer, 0f))
        assertEquals(hitTest(chart, transform, position, 8f), hitTest(prepared, position, 8f))
        assertEquals(selectHits(chart, transform, rectangle), selectHits(prepared, rectangle))
    }

    @Test
    fun preparedGeometryKeepsUnsortedPointsOutsideTheVisibleInterval() {
        val store = ChartDataStore()
        val data = store.addXy("points", xyData(listOf(ChartPoint(9, 1), ChartPoint(1, 1), ChartPoint(5, 1))))
        val layer = ScatterChartLayer("points", data)
        val chart = resolveChart(ChartSpec(listOf(layer)), store.snapshot).requireResolved()
        val transform = ChartTransform(
            Rect(0f, 0f, 600f, 600f),
            ChartBounds(ChartRange(4.0, 6.0), ChartRange(0.0, 10.0)),
            ChartScale.Linear,
            ChartScale.Linear,
        )

        assertEquals(0..2, PreparedChartGeometry(chart, transform).visiblePointIndices(layer, 0f))
    }

    @Test
    fun preparedGeometryExpandsSortedVisiblePointIntervalByRadius() {
        val store = ChartDataStore()
        val data = store.addXy("points", xyData(listOf(ChartPoint(1, 1), ChartPoint(3, 1), ChartPoint(4, 1), ChartPoint(6, 1), ChartPoint(7, 1), ChartPoint(9, 1))))
        val layer = ScatterChartLayer("points", data)
        val chart = resolveChart(ChartSpec(listOf(layer)), store.snapshot).requireResolved()
        val transform = ChartTransform(
            Rect(0f, 0f, 600f, 600f),
            ChartBounds(ChartRange(4.0, 6.0), ChartRange(0.0, 10.0)),
            ChartScale.Linear,
            ChartScale.Linear,
        )

        assertEquals(1..4, PreparedChartGeometry(chart, transform).visiblePointIndices(layer, 300f))
    }

    @Test
    fun preparedHeatmapHitMatchesBruteForceOnNonuniformLinearAndLogScales() {
        val store = ChartDataStore()
        val data = store.addGrid(
            "grid",
            gridData(
                listOf(10.0, 20.0, 100.0),
                listOf(100.0, 200.0, 1_000.0),
                listOf(listOf(1.0, null, 3.0), listOf(4.0, 5.0, 6.0), listOf(7.0, 8.0, 9.0)),
            ),
        )
        val layer = HeatmapChartLayer("grid", data)
        val chart = resolveChart(ChartSpec(listOf(layer)), store.snapshot).requireResolved()
        val grid = chart.grid(layer)
        val viewport = ChartBounds(ChartRange(5.0, 200.0), ChartRange(50.0, 2_000.0))
        val scales = listOf(ChartScale.Linear, ChartScale.Log(), ChartScale.Time())

        scales.forEach { scale ->
            val transform = ChartTransform(Rect(0f, 0f, 600f, 600f), viewport, scale, scale)
            val prepared = PreparedChartGeometry(chart, transform)
            val heatmap = prepared.heatmap(layer)
            val positions = buildList {
                grid.y.forEach { y -> grid.x.forEach { x -> add(transform.toScreen(ChartPoint(x, y))) } }
                add(Offset(heatmap.xScreenEdges[1], transform.toScreenY(grid.y[1])))
                add(Offset(transform.toScreenX(grid.x[1]), heatmap.yScreenEdges[1]))
            }

            positions.forEach { position ->
                val expected = bruteForceHeatmapCell(grid, transform, position)
                val actual = (hitTest(prepared, position, 0f) as? ChartHit.Cell)?.let { it.row to it.column }
                assertEquals(expected, actual)
            }
        }
    }

    @Test
    fun cacheUsesDatasetIdentityAndRevision() {
        val firstStore = ChartDataStore()
        val secondStore = ChartDataStore()
        val first = firstStore.addXy("signal", xyData((0..20).map { ChartPoint(it, it) }))
        val second = secondStore.addXy("signal", xyData((0..20).map { ChartPoint(it, -it) }))
        val firstLayer = LineChartLayer("line", first)
        val secondLayer = LineChartLayer("line", second)
        val firstChart = resolveChart(ChartSpec(listOf(firstLayer)), firstStore.snapshot).requireResolved()
        val secondChart = resolveChart(ChartSpec(listOf(secondLayer)), secondStore.snapshot).requireResolved()
        val cache = LineDecimationCache()

        val cached = cache.get(firstChart, firstLayer, ChartRange(0.0, 20.0), ChartScale.Linear, 2)
        assertSame(cached, cache.get(firstChart, firstLayer, ChartRange(0.0, 20.0), ChartScale.Linear, 2))
        assertTrue(cached !== cache.get(secondChart, secondLayer, ChartRange(0.0, 20.0), ChartScale.Linear, 2))
        firstStore.append(first, listOf(ChartPoint(21, 21)))
        val updated = resolveChart(ChartSpec(listOf(firstLayer)), firstStore.snapshot).requireResolved()
        assertTrue(cached !== cache.get(updated, firstLayer, ChartRange(0.0, 21.0), ChartScale.Linear, 2))
    }

    @Test
    fun rollingWindowKeepsRetainedSelectionAndEvictsRemovedSample() {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(listOf(ChartPoint(0, 0), ChartPoint(1, 1))))
        val layer = LineChartLayer("line", key)
        val first = resolveChart(ChartSpec(listOf(layer)), store.snapshot).requireResolved()
        val retained = ChartHit.Point("line", key, first.xySnapshot(layer).generation, first.xy(layer).sampleIdAt(1))
        val removed = ChartHit.Point("line", key, first.xySnapshot(layer).generation, first.xy(layer).sampleIdAt(0))

        store.append(key, listOf(ChartPoint(2, 2)), maxPoints = 2)
        val rolling = resolveChart(ChartSpec(listOf(layer)), store.snapshot).requireResolved()
        assertTrue(rolling.containsHit(retained))
        assertFalse(rolling.containsHit(removed))
        val state = ChartState(null)
        state.selection = setOf(retained, removed)
        state.hovered = removed
        state.update(ChartResolution.Valid(rolling))
        assertEquals(setOf(retained), state.selection)
        assertEquals(null, state.hovered)
    }

    private fun transform(): ChartTransform = ChartTransform(
        Rect(0f, 0f, 600f, 600f),
        ChartBounds(ChartRange(0.0, 10.0), ChartRange(0.0, 10.0)),
        ChartScale.Linear,
        ChartScale.Linear,
    )

    private fun bruteForceHeatmapCell(data: GridData, transform: ChartTransform, position: Offset): Pair<Int, Int>? {
        if (!transform.plot.contains(position)) return null
        val xEdges = heatmapEdges(data.x)
        val yEdges = heatmapEdges(data.y)
        for (row in data.y.indices) for (column in data.x.indices) {
            if (dataRect(transform, xEdges[column], xEdges[column + 1], yEdges[row], yEdges[row + 1]).contains(position)) {
                return row to column
            }
        }
        return null
    }
}
