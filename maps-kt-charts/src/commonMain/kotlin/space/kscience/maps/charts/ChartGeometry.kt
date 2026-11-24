package space.kscience.maps.charts

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.abs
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
    private val fullBars: List<BarGeometry> by lazy {
        val total = chart.spec.layers.filterIsInstance<BarChartLayer>().filter { it.visible }
            .sumOf { chart.xy(it).size.toLong() }
        if (bars.size.toLong() == total) bars else prepareBarGeometry(chart, transform, false)
    }
    private val barsByLayer: Map<String, List<BarGeometry>> by lazy { bars.groupBy { it.layer.id } }
    private val barsByKey: Map<BarKey, BarGeometry> by lazy {
        bars.associateBy { geometry -> BarKey(geometry.layer.id, chart.xy(geometry.layer).sampleIdAt(geometry.pointIndex)) }
    }
    private val fullBarsByKey: Map<BarKey, BarGeometry> by lazy {
        if (fullBars === bars) barsByKey else fullBars.associateBy { geometry ->
            BarKey(geometry.layer.id, chart.xy(geometry.layer).sampleIdAt(geometry.pointIndex))
        }
    }
    private val heatmaps = mutableMapOf<HeatmapChartLayer, PreparedHeatmapGeometry>()

    internal fun bar(layerId: String, sampleId: Long): BarGeometry? {
        val key = BarKey(layerId, sampleId)
        return barsByKey[key] ?: fullBarsByKey[key]
    }

    internal fun hitBars(position: Offset): List<BarGeometry> = if (transform.plot.contains(position)) bars else fullBars

    internal fun selectionBars(rectangle: Rect): List<BarGeometry> = if (
        rectangle.left < transform.plot.left || rectangle.right > transform.plot.right ||
        rectangle.top < transform.plot.top || rectangle.bottom > transform.plot.bottom
    ) fullBars else bars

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

private fun prepareBarGeometry(chart: ResolvedChart, transform: ChartTransform, cull: Boolean = true): List<BarGeometry> {
    val layers = chart.spec.layers.filterIsInstance<BarChartLayer>().filter { it.visible }
    if (layers.isEmpty()) return emptyList()
    val positiveStacks = mutableMapOf<Double, Double>()
    val negativeStacks = mutableMapOf<Double, Double>()
    val query = if (cull) barQueryRange(transform) else null
    val widths = DoubleArray(layers.size) { chart.barWidth(layers[it]) }
    val stackMargin = if (chart.spec.barMode == BarMode.Stack) widths.maxOrNull()!! / 2.0 else 0.0
    return buildList {
        layers.forEachIndexed { layerIndex, layer ->
            val data = chart.xy(layer)
            val baseWidth = widths[layerIndex]
            val offset = if (chart.spec.barMode == BarMode.Group) {
                (layerIndex - (layers.size - 1) / 2.0) * (baseWidth / layers.size)
            } else 0.0
            val margin = when (chart.spec.barMode) {
                BarMode.Group -> baseWidth / layers.size * 0.45
                BarMode.Stack -> stackMargin
                BarMode.Overlay -> baseWidth / 2.0
            }
            val minimum = query?.let { it.min - offset - margin }
            val maximum = query?.let { it.max - offset + margin }
            val indices = if (query != null && data.sortedByX) data.indexRange(minimum!!, maximum!!) else 0 until data.size
            for (pointIndex in indices) {
                val point = data.points[pointIndex]
                if (minimum != null && (point.x < minimum || point.x > maximum!!)) continue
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
                if (query != null && (right < transform.plot.left - 2f || left > transform.plot.right + 2f)) continue
                add(BarGeometry(layer, pointIndex, point, baseline, Rect(left, transform.toScreenY(max(baseline, value)), right, transform.toScreenY(min(baseline, value)))))
            }
        }
    }
}

private fun barQueryRange(transform: ChartTransform): ChartRange? {
    if (transform.xScale is ChartScale.Log || !transform.plot.width.isFinite() || transform.plot.width <= 0f) return null
    val span = transform.viewport.x.span
    if (!span.isFinite() || span <= 0.0) return null
    // Include rounding in the Float screen transform, not just the 2 px hit halo.
    val magnitude = maxOf(1.0, abs(transform.plot.left.toDouble()), abs(transform.plot.right.toDouble()), transform.plot.width.toDouble())
    val rounding = magnitude * 8.0 / (1 shl 23)
    val padding = span * (2.0 + rounding) / transform.plot.width
    val left = transform.viewport.x.min - padding
    val right = transform.viewport.x.max + padding
    return if (left.isFinite() && right.isFinite()) ChartRange(left, right) else null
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
    geometry.hitBars(position).firstOrNull { it.rect.inflate(2f).contains(position) }?.let { bar ->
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
    geometry.selectionBars(rectangle).forEach { bar ->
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
    private class Entry(
        val source: Any,
        val data: DatasetKey<XyData>,
        val generation: Long,
        val revision: Long,
        val viewport: ChartRange,
        val scale: ChartScale,
        val pixelWidth: Int,
        val indices: List<Int>,
    )
    private val entries = ArrayList<Entry>(1)

    fun get(chart: ResolvedChart, layer: XYChartLayer, viewport: ChartRange, scale: ChartScale, pixelWidth: Int): List<Int> {
        val snapshot = chart.xySnapshot(layer)
        val source = chart.snapshot.sourceIdentity
        val found = entries.indexOfFirst {
            it.source == source && it.data == layer.data && it.generation == snapshot.generation &&
                it.revision == snapshot.revision && it.viewport == viewport && it.scale == scale && it.pixelWidth == pixelWidth
        }
        if (found >= 0) {
            val entry = entries[found]
            if (found != 0) {
                entries.removeAt(found)
                entries.add(0, entry)
            }
            return entry.indices
        }
        return decimateLineIndices(snapshot.data, LineDecimationRequest(viewport, pixelWidth)).also { indices ->
            entries.add(0, Entry(source, layer.data, snapshot.generation, snapshot.revision, viewport, scale, pixelWidth, indices))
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
