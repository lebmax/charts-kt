package space.kscience.maps.charts

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.max
import kotlin.math.min

internal data class LegendItemLayout(val layerId: String, val label: String, val color: ChartColor, val visible: Boolean, val rect: Rect)
internal data class ChartLayout(val plot: Rect, val xTicks: List<ChartTick>, val yTicks: List<ChartTick>, val legendItems: List<LegendItemLayout>)

internal class ChartTransform(val plot: Rect, val viewport: ChartBounds, val xScale: ChartScale, val yScale: ChartScale) {
    private val transformedX = ChartRange(xScale.transform(viewport.x.min), xScale.transform(viewport.x.max))
    private val transformedY = ChartRange(yScale.transform(viewport.y.min), yScale.transform(viewport.y.max))
    fun toScreen(point: ChartPoint): Offset = Offset(toScreenX(point.x), toScreenY(point.y))
    fun toScreenX(value: Double): Float = plot.left + plot.width * normalized(xScale.transform(value), transformedX).toFloat()
    fun toScreenY(value: Double): Float = plot.bottom - plot.height * normalized(yScale.transform(value), transformedY).toFloat()
    fun toData(offset: Offset): ChartPoint = ChartPoint(
        xScale.inverse(transformedX.min + transformedX.span * ((offset.x - plot.left) / plot.width)),
        yScale.inverse(transformedY.min + transformedY.span * ((plot.bottom - offset.y) / plot.height)),
    )
    fun pan(delta: Offset): ChartBounds = ChartBounds(
        ChartRange(xScale.inverse(transformedX.min - delta.x / plot.width * transformedX.span), xScale.inverse(transformedX.max - delta.x / plot.width * transformedX.span)),
        ChartRange(yScale.inverse(transformedY.min + delta.y / plot.height * transformedY.span), yScale.inverse(transformedY.max + delta.y / plot.height * transformedY.span)),
    )
    fun zoom(factor: Double, anchor: Offset): ChartBounds {
        require(factor.isFinite() && factor > 0.0) { "Zoom factor must be finite and positive" }
        val point = toData(anchor)
        return ChartBounds(transformedX.zoomAround(xScale.transform(point.x), factor).inverse(xScale), transformedY.zoomAround(yScale.transform(point.y), factor).inverse(yScale))
    }
    private fun normalized(value: Double, range: ChartRange): Double = if (range.span == 0.0) 0.5 else (value - range.min) / range.span
}

private fun ChartRange.zoomAround(anchor: Double, factor: Double): ChartRange = ChartRange(anchor + (min - anchor) / factor, anchor + (max - anchor) / factor)
private fun ChartRange.inverse(scale: ChartScale): ChartRange = ChartRange(scale.inverse(min), scale.inverse(max))

internal data class BarGeometry(val layer: BarChartLayer, val pointIndex: Int, val point: ChartPoint, val baseline: Double, val rect: Rect)

internal fun computeBarGeometry(chart: ResolvedChart, transform: ChartTransform): List<BarGeometry> {
    val layers = chart.spec.layers.filterIsInstance<BarChartLayer>().filter { it.visible }
    if (layers.isEmpty()) return emptyList()
    val positiveStacks = mutableMapOf<Double, Double>()
    val negativeStacks = mutableMapOf<Double, Double>()
    return buildList {
        layers.forEachIndexed { layerIndex, layer ->
            val data = chart.xy(layer)
            val baseWidth = chart.barWidth(layer)
            for (pointIndex in 0 until data.size) {
                val point = data.points[pointIndex]
                val values = when (chart.spec.barMode) {
                    BarMode.Overlay -> listOf(point.x, baseWidth, layer.baseline, point.y)
                    BarMode.Group -> {
                        val width = baseWidth / layers.size * 0.9
                        val offset = (layerIndex - (layers.size - 1) / 2.0) * (baseWidth / layers.size)
                        listOf(point.x + offset, width, layer.baseline, point.y)
                    }
                    BarMode.Stack -> {
                        val sums = if (point.y >= layer.baseline) positiveStacks else negativeStacks
                        val baseline = sums[point.x] ?: layer.baseline
                        val value = baseline + (point.y - layer.baseline)
                        sums[point.x] = value
                        listOf(point.x, baseWidth, baseline, value)
                    }
                }
                val left = transform.toScreenX(values[0] - values[1] / 2.0)
                val right = transform.toScreenX(values[0] + values[1] / 2.0)
                add(BarGeometry(layer, pointIndex, point, values[2], Rect(left, transform.toScreenY(max(values[2], values[3])), right, transform.toScreenY(min(values[2], values[3])))))
            }
        }
    }
}

internal fun heatmapEdges(values: List<Double>): List<Double> = when (values.size) {
    0 -> emptyList()
    1 -> listOf(values.first() - 0.5, values.first() + 0.5)
    else -> buildList { add(values.first() - (values[1] - values.first()) / 2.0); values.zipWithNext { a, b -> add((a + b) / 2.0) }; add(values.last() + (values.last() - values[values.lastIndex - 1]) / 2.0) }
}

internal fun hitTest(chart: ResolvedChart, transform: ChartTransform, position: Offset, maximumDistance: Float): ChartHit? {
    if (!transform.plot.inflate(maximumDistance).contains(position)) return null
    computeBarGeometry(chart, transform).firstOrNull { it.rect.inflate(2f).contains(position) }?.let { geometry ->
        val snapshot = chart.xySnapshot(geometry.layer)
        return ChartHit.Bar(geometry.layer.id, geometry.layer.data, snapshot.generation, snapshot.data.sampleIdAt(geometry.pointIndex))
    }
    chart.spec.layers.filterIsInstance<HeatmapChartLayer>().filter { it.visible }.forEach { layer ->
        val data = chart.grid(layer)
        val xEdges = heatmapEdges(data.x)
        val yEdges = heatmapEdges(data.y)
        for (row in data.y.indices) for (column in data.x.indices) if (dataRect(transform, xEdges[column], xEdges[column + 1], yEdges[row], yEdges[row + 1]).contains(position)) {
            return ChartHit.Cell(layer.id, layer.data, chart.gridSnapshot(layer).generation, row, column)
        }
    }
    var best: ChartHit.Point? = null
    var bestDistance = maximumDistance
    chart.spec.layers.filterIsInstance<XYChartLayer>().filter { it.visible && it !is BarChartLayer }.forEach { layer ->
        val data = chart.xy(layer)
        candidateIndices(data, transform, position.x, maximumDistance).forEach { index ->
            val point = data.points[index]
            val distance = (transform.toScreen(point) - position).getDistance()
            if (distance <= bestDistance) {
                bestDistance = distance
                best = ChartHit.Point(layer.id, layer.data, chart.xySnapshot(layer).generation, data.sampleIdAt(index))
            }
        }
    }
    return best
}

internal fun selectHits(chart: ResolvedChart, transform: ChartTransform, rectangle: Rect): Set<ChartHit> = buildSet {
    chart.spec.layers.filterIsInstance<XYChartLayer>().filter { it.visible && it !is BarChartLayer }.forEach { layer ->
        val data = chart.xy(layer)
        val generation = chart.xySnapshot(layer).generation
        for (index in 0 until data.size) if (rectangle.contains(transform.toScreen(data.points[index]))) add(ChartHit.Point(layer.id, layer.data, generation, data.sampleIdAt(index)))
    }
    computeBarGeometry(chart, transform).forEach { geometry ->
        if (rectangle.overlaps(geometry.rect)) {
            val snapshot = chart.xySnapshot(geometry.layer)
            add(ChartHit.Bar(geometry.layer.id, geometry.layer.data, snapshot.generation, snapshot.data.sampleIdAt(geometry.pointIndex)))
        }
    }
    chart.spec.layers.filterIsInstance<HeatmapChartLayer>().filter { it.visible }.forEach { layer ->
        val data = chart.grid(layer)
        val generation = chart.gridSnapshot(layer).generation
        for (row in data.y.indices) for (column in data.x.indices) if (rectangle.contains(transform.toScreen(ChartPoint(data.x[column], data.y[row])))) add(ChartHit.Cell(layer.id, layer.data, generation, row, column))
    }
}

private fun candidateIndices(data: XyData, transform: ChartTransform, screenX: Float, maximumDistance: Float): IntRange {
    if (data.size == 0) return IntRange.EMPTY
    if (!data.sortedByX) return 0 until data.size
    val minX = transform.toData(Offset(screenX - maximumDistance, transform.plot.center.y)).x
    val maxX = transform.toData(Offset(screenX + maximumDistance, transform.plot.center.y)).x
    return data.lowerBound(min(minX, maxX)).coerceAtMost(data.size - 1)..data.upperBound(max(minX, maxX)).coerceAtMost(data.size - 1)
}

private fun XyData.lowerBound(value: Double): Int {
    var low = 0
    var high = size
    while (low < high) {
        val middle = (low + high) / 2
        if (xAt(middle) < value) low = middle + 1 else high = middle
    }
    return low
}

private fun XyData.upperBound(value: Double): Int {
    var low = 0
    var high = size
    while (low < high) {
        val middle = (low + high) / 2
        if (xAt(middle) <= value) low = middle + 1 else high = middle
    }
    return (low - 1).coerceAtLeast(0)
}

internal fun indexRange(size: Int): List<Int> = object : AbstractList<Int>() {
    override val size: Int = size
    override fun get(index: Int): Int {
        require(index in 0 until size) { "Index $index is outside 0 until $size" }
        return index
    }
}

internal fun dataRect(transform: ChartTransform, x1: Double, x2: Double, y1: Double, y2: Double): Rect = Rect(transform.toScreenX(min(x1, x2)), transform.toScreenY(max(y1, y2)), transform.toScreenX(max(x1, x2)), transform.toScreenY(min(y1, y2)))
internal fun Rect.inflate(amount: Float): Rect = Rect(left - amount, top - amount, right + amount, bottom + amount)

internal class LineDecimationCache(private val capacity: Int = 8) {
    private data class Key(val source: Any, val data: DatasetKey<XyData>, val generation: Long, val revision: Long, val viewport: ChartRange, val scale: ChartScale, val pixelWidth: Int)
    private data class Entry(val key: Key, val indices: List<Int>)
    private val entries = mutableListOf<Entry>()

    fun get(chart: ResolvedChart, layer: XYChartLayer, viewport: ChartRange, scale: ChartScale, pixelWidth: Int): List<Int> {
        val snapshot = chart.xySnapshot(layer)
        val key = Key(chart.snapshot.sourceIdentity, layer.data, snapshot.generation, snapshot.revision, viewport, scale, pixelWidth)
        val found = entries.indexOfFirst { it.key == key }
        if (found >= 0) return entries.removeAt(found).also { entries.add(0, it) }.indices
        return decimateLineIndices(snapshot.data, LineDecimationRequest(viewport, pixelWidth)).also { indices ->
            entries.add(0, Entry(key, indices))
            if (entries.size > capacity) entries.removeAt(entries.lastIndex)
        }
    }
}

internal fun colorForValue(value: Double?, range: ChartRange?, stops: List<ChartColorStop>, missing: ChartColor): ChartColor {
    if (value == null || range == null) return missing
    val position = if (range.span == 0.0) 0.5 else ((value - range.min) / range.span).coerceIn(0.0, 1.0)
    val rightIndex = stops.indexOfFirst { it.position >= position }.coerceAtLeast(1)
    val left = stops[rightIndex - 1]
    val right = stops[rightIndex]
    val ratio = ((position - left.position) / (right.position - left.position)).toFloat()
    return ChartColor.argb(interpolate(left.color.alpha, right.color.alpha, ratio), interpolate(left.color.red, right.color.red, ratio), interpolate(left.color.green, right.color.green, ratio), interpolate(left.color.blue, right.color.blue, ratio))
}

private fun interpolate(left: Int, right: Int, ratio: Float): Int = (left + (right - left) * ratio).toInt().coerceIn(0, 255)
