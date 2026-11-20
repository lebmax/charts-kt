package space.kscience.maps.charts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ChartCompositionTest {
    @Test
    fun sameLocalLayerIdsAreStableAcrossPartOrderAndKeepDatasetIdentity() {
        val leftStore = ChartDataStore()
        val rightStore = ChartDataStore()
        val leftData = xyData(listOf(ChartPoint(1, 2), ChartPoint(2, 3)))
        val rightData = xyData(listOf(ChartPoint(1, 8), ChartPoint(2, 9)))
        val leftKey = leftStore.addXy("signal", leftData)
        val rightKey = rightStore.addXy("signal", rightData)
        val leftPart = ChartPart("left", chart { line("line", leftKey) }, leftStore)
        val rightPart = ChartPart("right", chart { line("line", rightKey) }, rightStore)
        val xAxis = ChartAxis(label = "time", range = ChartRange(1.0, 2.0))
        val yAxis = ChartAxis(label = "value", range = ChartRange(0.0, 10.0))

        val forward = composeCharts(listOf(leftPart, rightPart), xAxis, yAxis, BarMode.Group)
        val reversed = composeCharts(listOf(rightPart, leftPart), xAxis, yAxis, BarMode.Group)

        val leftId = forward.layerId("left", "line")
        val rightId = forward.layerId(listOf("right"), "line")
        assertNotEquals(leftId, rightId)
        assertEquals(setOf(leftId, rightId), forward.spec.layers.map { it.id }.toSet())
        assertEquals(setOf(leftId, rightId), reversed.spec.layers.map { it.id }.toSet())
        assertEquals(ChartLayerOrigin(listOf("left"), "line"), forward.origin(leftId))
        assertEquals(ChartLayerOrigin(listOf("right"), "line"), forward.origin(rightId))

        val resolved = forward.createController().resolve().requireResolved()
        val resolvedLeft = resolved.spec.requireLayer(leftId) as LineChartLayer
        val resolvedRight = resolved.spec.requireLayer(rightId) as LineChartLayer
        assertSame(leftKey, resolvedLeft.data)
        assertSame(rightKey, resolvedRight.data)
        assertSame(leftStore.snapshot.require(leftKey), resolved.xySnapshot(resolvedLeft))
        assertSame(rightStore.snapshot.require(rightKey), resolved.xySnapshot(resolvedRight))
        assertSame(leftData, resolved.xy(resolvedLeft))
        assertSame(rightData, resolved.xy(resolvedRight))
        assertEquals("line", resolvedLeft.name)
        assertEquals("line", resolvedRight.name)
    }

    @Test
    fun nestedCompositionPrefixesScopesAndCanRepeatAFragment() {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(listOf(ChartPoint(1, 2))))
        val localId = "line:\u03B1/\uD83C\uDFAF"
        val nested = composeCharts(
            listOf(ChartPart("inner/\u533A:|", chart { line(localId, key) }, store)),
            ChartAxis(),
            ChartAxis(),
            BarMode.Overlay,
        )

        val repeated = composeCharts(
            listOf(ChartPart("left:|", nested), ChartPart("right/\u96EA", nested)),
            ChartAxis(),
            ChartAxis(),
            BarMode.Stack,
        )

        val leftId = repeated.layerId(listOf("left:|", "inner/\u533A:|"), localId)
        val rightId = repeated.layerId(listOf("right/\u96EA", "inner/\u533A:|"), localId)
        assertNotEquals(leftId, rightId)
        assertEquals(ChartLayerOrigin(listOf("left:|", "inner/\u533A:|"), localId), repeated.origin(leftId))
        assertEquals(ChartLayerOrigin(listOf("right/\u96EA", "inner/\u533A:|"), localId), repeated.origin(rightId))
        assertNull(repeated.origin("unknown-layer"))
        assertEquals(BarMode.Stack, repeated.spec.barMode)
        assertSame(store.snapshot.require(key), repeated.dataSource.snapshot.require(key))
    }

    @Test
    fun duplicateSiblingScopesAreRejected() {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(listOf(ChartPoint(1, 2))))
        val part = ChartPart("duplicate", chart { line("line", key) }, store)

        assertFailsWith<IllegalArgumentException> {
            composeCharts(listOf(part, part), ChartAxis(), ChartAxis(), BarMode.Group)
        }
    }

    @Test
    fun compositionPreservesLayerPresentationAndFreezesMutableInputs() {
        val store = ChartDataStore()
        val xyKey = store.addXy("xy", xyData(listOf(ChartPoint(1, 2), ChartPoint(2, 3))))
        val gridKey = store.addGrid("grid", gridData(listOf(1.0), listOf(2.0), listOf(listOf(3.0))))
        val lineStyle = ChartLineStyle(ChartTheme.PLOTLY_RED, ChartLength(4f), 0.6f)
        val areaStyle = ChartAreaStyle(line = lineStyle, fillColor = ChartTheme.PLOTLY_GREEN, fillAlpha = 0.4f)
        val barStyle = ChartBarStyle(ChartTheme.PLOTLY_ORANGE, alpha = 0.7f)
        val colorStops = mutableListOf(
            ChartColorStop(0.0, ChartTheme.PLOTLY_BLUE),
            ChartColorStop(1.0, ChartTheme.PLOTLY_RED),
        )
        val original = ChartSpec(
            layers = listOf(
                LineChartLayer("line", xyKey, lineStyle, visible = false),
                AreaChartLayer("area", xyKey, baseline = 1.25, style = areaStyle, name = "Area"),
                BarChartLayer("bar", xyKey, baseline = -0.5, width = 0.25, style = barStyle, visible = false),
                HeatmapChartLayer("heatmap", gridKey, style = ChartHeatmapStyle(colorScale = colorStops)),
            ),
        )
        val rootXAxis = ChartAxis(label = "root x", range = ChartRange(0.0, 3.0))
        val rootYAxis = ChartAxis(label = "root y", range = ChartRange(-1.0, 4.0))
        val rootTheme = ChartTheme(background = ChartColor(0xFF102030u))
        val rootLegend = ChartLegend(visible = false, toggleVisibility = false)
        val mutableParts = mutableListOf(ChartPart("scope", original, store))

        val composition = composeCharts(
            mutableParts,
            rootXAxis,
            rootYAxis,
            BarMode.Stack,
            title = "Combined",
            theme = rootTheme,
            legend = rootLegend,
        )
        mutableParts.clear()
        colorStops[0] = ChartColorStop(0.0, ChartTheme.PLOTLY_GREEN)

        val line = composition.spec.requireLayer(composition.layerId("scope", "line")) as LineChartLayer
        val area = composition.spec.requireLayer(composition.layerId("scope", "area")) as AreaChartLayer
        val bar = composition.spec.requireLayer(composition.layerId("scope", "bar")) as BarChartLayer
        val heatmap = composition.spec.requireLayer(composition.layerId("scope", "heatmap")) as HeatmapChartLayer
        assertSame(lineStyle, line.style)
        assertFalse(line.visible)
        assertEquals("line", line.name)
        assertEquals(1.25, area.baseline)
        assertSame(areaStyle, area.style)
        assertEquals("Area", area.name)
        assertEquals(-0.5, bar.baseline)
        assertEquals(0.25, bar.width)
        assertSame(barStyle, bar.style)
        assertFalse(bar.visible)
        assertEquals("bar", bar.name)
        assertEquals(ChartTheme.PLOTLY_BLUE, heatmap.style.colorScale.first().color)
        assertEquals(4, composition.spec.layers.size)
        assertEquals(listOf("line", "area", "bar", "heatmap"), original.layers.map { it.id })
        assertSame(rootXAxis, composition.spec.xAxis)
        assertSame(rootYAxis, composition.spec.yAxis)
        assertEquals("Combined", composition.spec.title)
        assertSame(rootTheme, composition.spec.theme)
        assertSame(rootLegend, composition.spec.legend)
        assertEquals(BarMode.Stack, composition.spec.barMode)
    }

    @Test
    fun domainErrorsAreReportedByControllerAndVisibilityIsPerController() {
        val invalidStore = ChartDataStore()
        val invalidKey = invalidStore.addXy("negative", xyData(listOf(ChartPoint(1, -2), ChartPoint(2, -1))))
        val invalidComposition = composeCharts(
            listOf(ChartPart("negative", chart { line("line", invalidKey) }, invalidStore)),
            ChartAxis(),
            ChartAxis(scale = ChartScale.Log()),
            BarMode.Group,
        )
        val invalid = assertIs<ChartResolution.Invalid>(invalidComposition.createController().resolve())
        assertTrue(invalid.errors.any { it.layerId == invalidComposition.layerId("negative", "line") })
        assertTrue(invalid.errors.any { it.message.contains("outside the axis domain") })

        val validStore = ChartDataStore()
        val validKey = validStore.addXy("positive", xyData(listOf(ChartPoint(1, 2))))
        val original = chart { line("line", validKey) }
        val validComposition = composeCharts(
            listOf(ChartPart("valid", original, validStore)),
            ChartAxis(),
            ChartAxis(),
            BarMode.Group,
        )
        val layerId = validComposition.layerId("valid", "line")
        val first = validComposition.createController()
        val second = validComposition.createController()

        assertTrue(first.setLayerVisible(layerId, false))
        assertFalse(first.spec.value.requireLayer(layerId).visible)
        assertTrue(second.spec.value.requireLayer(layerId).visible)
        assertTrue(original.requireLayer("line").visible)
    }

    @Test
    fun layerOriginsDefensivelyCopyScopeLists() {
        val scopes = mutableListOf("outer")
        val origin = ChartLayerOrigin(scopes, "line")
        scopes[0] = "changed"

        assertEquals(listOf("outer"), origin.scopes)
        assertFalse(origin.scopes is MutableList<*>)
    }
}
