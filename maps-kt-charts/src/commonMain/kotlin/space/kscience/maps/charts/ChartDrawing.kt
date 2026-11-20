package space.kscience.maps.charts

import androidx.compose.ui.graphics.Path

/** Drawing objects belong to one resolved frame, not to pointer events. */
internal class ChartDrawing(
    val geometry: PreparedChartGeometry,
    private val decimationEnabled: Boolean,
    private val decimationCache: LineDecimationCache,
) {
    private val lines = mutableMapOf<DatasetKey<XyData>, Path>()
    private val areas = mutableMapOf<String, Path>()

    fun line(layer: XYChartLayer): Path = lines.getOrPut(layer.data) {
        val indices = indices(layer)
        val data = geometry.chart.xy(layer)
        Path().apply {
            if (indices.size >= 2) {
                for (position in indices.indices) {
                    val point = indices[position]
                    val x = geometry.transform.toScreenX(data.xAt(point))
                    val y = geometry.transform.toScreenY(data.yAt(point))
                    if (position == 0) moveTo(x, y) else lineTo(x, y)
                }
            }
        }
    }

    fun area(layer: AreaChartLayer): Path = areas.getOrPut(layer.id) {
        val indices = indices(layer)
        val data = geometry.chart.xy(layer)
        Path().apply {
            if (indices.size >= 2) {
                val baseline = geometry.transform.toScreenY(layer.baseline)
                moveTo(geometry.transform.toScreenX(data.xAt(indices.first())), baseline)
                for (point in indices) {
                    lineTo(geometry.transform.toScreenX(data.xAt(point)), geometry.transform.toScreenY(data.yAt(point)))
                }
                lineTo(geometry.transform.toScreenX(data.xAt(indices.last())), baseline)
                close()
            }
        }
    }

    private fun indices(layer: XYChartLayer): List<Int> {
        val chart = geometry.chart
        val transform = geometry.transform
        return if (decimationEnabled && chart.xy(layer).size > transform.plot.width * 2) {
            decimationCache.get(chart, layer, transform.viewport.x, chart.spec.xAxis.scale, transform.plot.width.toInt().coerceAtLeast(1))
        } else indexRange(chart.xy(layer).size)
    }
}
