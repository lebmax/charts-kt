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

internal class PreparedChartGeometry(
    internal val chart: ResolvedChart,
    internal val transform: ChartTransform,
) {
    private data class BarKey(val layerId: String, val sampleId: Long)

    internal val bars: List<BarGeometry> by lazy { prepareBarGeometry(chart, transform) }
    private val barsByLayer: Map<String, List<BarGeometry>> by lazy { bars.groupBy { it.layer.id } }
    private val barsByKey: Map<BarKey, BarGeometry> by lazy {
        bars.associateBy { geometry -> BarKey(geometry.layer.id, chart.xy(geometry.layer).sampleIdAt(geometry.pointIndex)) }
    }
    private val heatmaps = mutableMapOf<HeatmapChartLayer, PreparedHeatmapGeometry>()

    internal fun bar(layerId: String, sampleId: Long): BarGeometry? = barsByKey[BarKey(layerId, sampleId)]

    internal fun bars(layerId: String): List<BarGeometry> = barsByLayer[layerId].orEmpty()

    internal fun heatmap(layer: HeatmapChartLayer): PreparedHeatmapGeometry = heatmaps.getOrPut(layer) {
        PreparedHeatmapGeometry(layer, chart.grid(layer), transform)
    }

    internal fun visibleHeatmapRows(layer: HeatmapChartLayer): IntRange = heatmap(layer).visibleRows

    internal fun visibleHeatmapColumns(layer: HeatmapChartLayer): IntRange = heatmap(layer).visibleColumns

    internal fun visiblePointIndices(layer: XYChartLayer, radius: Float): IntRange {
        val data = chart.xy(layer)
        if (!data.sortedByX) return 0 until data.size
        val left = transform.toData(Offset(transform.plot.left - radius, transform.plot.center.y)).x
        val right = transform.toData(Offset(transform.plot.right + radius, transform.plot.center.y)).x
        return data.indexRange(min(left, right), max(left, right))
    }
}

internal class PreparedHeatmapGeometry(
    internal val layer: HeatmapChartLayer,
    internal val data: GridData,
    transform: ChartTransform,
) {
    internal val xEdges: List<Double> = heatmapEdges(data.x)
    internal val yEdges: List<Double> = heatmapEdges(data.y)
    internal val xScreenEdges: FloatArray = FloatArray(xEdges.size) { index -> transform.toScreenX(xEdges[index]) }
    internal val yScreenEdges: FloatArray = FloatArray(yEdges.size) { index -> transform.toScreenY(yEdges[index]) }
    internal val visibleColumns: IntRange = xEdges.visibleCellRange(transform.viewport.x)
    internal val visibleRows: IntRange = yEdges.visibleCellRange(transform.viewport.y)

    internal fun cellAt(position: Offset): Pair<Int, Int>? {
        val column = xScreenEdges.cellIndexAscending(position.x)
        val row = yScreenEdges.cellIndexDescending(position.y)
        if (row !in data.y.indices || column !in data.x.indices) return null
        return row to column
    }

    internal fun rect(row: Int, column: Int): Rect = Rect(
        xScreenEdges[column],
        yScreenEdges[row + 1],
        xScreenEdges[column + 1],
        yScreenEdges[row],
    )
}

internal fun computeBarGeometry(chart: ResolvedChart, transform: ChartTransform): List<BarGeometry> = PreparedChartGeometry(chart, transform).bars

internal fun computeBarGeometry(geometry: PreparedChartGeometry): List<BarGeometry> = geometry.bars

private fun prepareBarGeometry(chart: ResolvedChart, transform: ChartTransform): List<BarGeometry> {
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
                        val offset = (layerIndex - (layers.size - 1) / 2.0) * (baseWidth / layers.size)
                        center = point.x + offset
                        baseline = layer.baseline
                        value = point.y
                    }
                    BarMode.Stack -> {
                        val sums = if (point.y >= layer.baseline) positiveStacks else negativeStacks
                        baseline = sums[point.x] ?: layer.baseline
                        value = baseline + (point.y - layer.baseline)
                        sums[point.x] = value
                        center = point.x
                        width = baseWidth
                    }
                }
                val left = transform.toScreenX(center - width / 2.0)
                val right = transform.toScreenX(center + width / 2.0)
                add(BarGeometry(layer, pointIndex, point, baseline, Rect(left, transform.toScreenY(max(baseline, value)), right, transform.toScreenY(min(baseline, value)))))
            }
        }
    }
}

internal fun heatmapEdges(values: List<Double>): List<Double> = when (values.size) {
    0 -> emptyList()
    1 -> listOf(values.first() - 0.5, values.first() + 0.5)
    else -> buildList {
        add(values.first() - (values[1] - values.first()) / 2.0)
        for (index in 1 until values.size) add((values[index - 1] + values[index]) / 2.0)
        add(values.last() + (values.last() - values[values.lastIndex - 1]) / 2.0)
    }
}

internal fun hitTest(chart: ResolvedChart, transform: ChartTransform, position: Offset, maximumDistance: Float): ChartHit? =
    hitTest(PreparedChartGeometry(chart, transform), position, maximumDistance)

internal fun hitTest(geometry: PreparedChartGeometry, position: Offset, maximumDistance: Float): ChartHit? {
    val chart = geometry.chart
    val transform = geometry.transform
    if (!transform.plot.inflate(maximumDistance).contains(position)) return null
    geometry.bars.firstOrNull { it.rect.inflate(2f).contains(position) }?.let { bar ->
        val snapshot = chart.xySnapshot(bar.layer)
        return ChartHit.Bar(bar.layer.id, bar.layer.data, snapshot.generation, snapshot.data.sampleIdAt(bar.pointIndex))
    }
    chart.spec.layers.filterIsInstance<HeatmapChartLayer>().filter { it.visible }.forEach { layer ->
        val heatmap = geometry.heatmap(layer)
        heatmap.cellAt(position)?.let { (row, column) ->
            if (heatmap.rect(row, column).contains(position)) {
                return ChartHit.Cell(layer.id, layer.data, chart.gridSnapshot(layer).generation, row, column)
            }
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

internal fun selectHits(chart: ResolvedChart, transform: ChartTransform, rectangle: Rect): Set<ChartHit> =
    selectHits(PreparedChartGeometry(chart, transform), rectangle)

internal fun selectHits(geometry: PreparedChartGeometry, rectangle: Rect): Set<ChartHit> = buildSet {
    val chart = geometry.chart
    val transform = geometry.transform
    chart.spec.layers.filterIsInstance<XYChartLayer>().filter { it.visible && it !is BarChartLayer }.forEach { layer ->
        val data = chart.xy(layer)
        val generation = chart.xySnapshot(layer).generation
        for (index in 0 until data.size) if (rectangle.contains(transform.toScreen(data.points[index]))) add(ChartHit.Point(layer.id, layer.data, generation, data.sampleIdAt(index)))
    }
    geometry.bars.forEach { bar ->
        if (rectangle.overlaps(bar.rect)) {
            val snapshot = chart.xySnapshot(bar.layer)
            add(ChartHit.Bar(bar.layer.id, bar.layer.data, snapshot.generation, snapshot.data.sampleIdAt(bar.pointIndex)))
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
    return data.indexRange(min(minX, maxX), max(minX, maxX))
}

private fun XyData.indexRange(minimum: Double, maximum: Double): IntRange {
    if (size == 0) return IntRange.EMPTY
    val first = lowerBound(minimum)
    val endExclusive = upperBound(maximum)
    return if (first >= endExclusive) IntRange.EMPTY else first until endExclusive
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
    return low
}

private fun List<Double>.visibleCellRange(viewport: ChartRange): IntRange {
    if (size < 2 || viewport.max <= first() || viewport.min >= last()) return IntRange.EMPTY
    val firstCell = upperBound(viewport.min).minus(1).coerceAtLeast(0)
    val lastCell = lowerBound(viewport.max).minus(1).coerceAtMost(lastIndex - 1)
    return if (firstCell > lastCell) IntRange.EMPTY else firstCell..lastCell
}

private fun List<Double>.lowerBound(value: Double): Int {
    var low = 0
    var high = size
    while (low < high) {
        val middle = (low + high) / 2
        if (this[middle] < value) low = middle + 1 else high = middle
    }
    return low
}

private fun List<Double>.upperBound(value: Double): Int {
    var low = 0
    var high = size
    while (low < high) {
        val middle = (low + high) / 2
        if (this[middle] <= value) low = middle + 1 else high = middle
    }
    return low
}

private fun FloatArray.cellIndexAscending(value: Float): Int {
    var low = 0
    var high = size
    while (low < high) {
        val middle = (low + high) / 2
        if (this[middle] <= value) low = middle + 1 else high = middle
    }
    return low - 1
}

private fun FloatArray.cellIndexDescending(value: Float): Int {
    var low = 0
    var high = size
    while (low < high) {
        val middle = (low + high) / 2
        if (this[middle] <= value) high = middle else low = middle + 1
    }
    return low - 1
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
