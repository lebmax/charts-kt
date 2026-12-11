package space.kscience.maps.charts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertSame

class ChartSpecColorScaleTest {
    @Test
    fun chartSpecFreezesHeatmapColorScaleAtBoundary() {
        val store = ChartDataStore()
        val gridKey = store.addGrid("grid", gridData(listOf(1.0), listOf(2.0), listOf(listOf(3.0))))
        val originalScale = mutableListOf(
            ChartColorStop(0.0, ChartTheme.PLOTLY_BLUE),
            ChartColorStop(1.0, ChartTheme.PLOTLY_RED),
        )
        val spec = ChartSpec(
            listOf(HeatmapChartLayer("heatmap", gridKey, style = ChartHeatmapStyle(colorScale = originalScale))),
        )
        val heatmap = spec.layers.single() as HeatmapChartLayer
        val publishedScale = heatmap.style.colorScale
        val expectedScale = listOf(
            ChartColorStop(0.0, ChartTheme.PLOTLY_BLUE),
            ChartColorStop(1.0, ChartTheme.PLOTLY_RED),
        )
        val copiedScale = ((spec.copy().layers.single()) as HeatmapChartLayer).style.colorScale
        val composition = composeCharts(
            listOf(ChartPart("part", spec, store)),
            ChartAxis(),
            ChartAxis(),
            BarMode.Group,
        )
        val composedHeatmap = composition.spec.requireLayer(composition.layerId("part", "heatmap")) as HeatmapChartLayer

        originalScale[0] = ChartColorStop(0.0, ChartTheme.PLOTLY_GREEN)

        assertEquals(expectedScale, publishedScale)
        assertSame(gridKey, heatmap.data)
        assertSame(publishedScale, copiedScale)
        assertSame(publishedScale, composedHeatmap.style.colorScale)
        assertFails {
            (publishedScale as MutableList<ChartColorStop>)[0] = ChartColorStop(0.0, ChartTheme.PLOTLY_GREEN)
        }
        assertEquals(expectedScale, publishedScale)
    }
}
