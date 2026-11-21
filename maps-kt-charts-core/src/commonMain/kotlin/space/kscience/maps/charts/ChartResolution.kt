package space.kscience.maps.charts

import kotlin.math.max
import kotlin.math.min

public data class ChartDiagnostic(public val layerId: String?, public val message: String)

public sealed interface ChartResolution {
    public val spec: ChartSpec
    public val dataRevision: Long

    public class Valid(public val chart: ResolvedChart) : ChartResolution {
        override val spec: ChartSpec get() = chart.spec
        override val dataRevision: Long get() = chart.dataRevision
    }

    public class Invalid(
        override val spec: ChartSpec,
        override val dataRevision: Long,
        public val errors: List<ChartDiagnostic>,
    ) : ChartResolution
}

public fun ChartResolution.requireResolved(): ResolvedChart = when (this) {
    is ChartResolution.Valid -> chart
    is ChartResolution.Invalid -> throw IllegalArgumentException(errors.joinToString { it.message })
}

/** All layers read one fixed context, containing one immutable snapshot per dataset owner. */
public class ResolvedChart internal constructor(
    public val spec: ChartSpec,
    public val snapshot: ChartDataSnapshot,
) {
    public val dataRevision: Long get() = snapshot.revision
    public fun xySnapshot(layer: XYChartLayer): DatasetSnapshot<XyData> = snapshot.require(layer.data)
    public fun gridSnapshot(layer: HeatmapChartLayer): DatasetSnapshot<GridData> = snapshot.require(layer.data)
    public fun xy(layer: XYChartLayer): XyData = xySnapshot(layer).data
    public fun grid(layer: HeatmapChartLayer): GridData = gridSnapshot(layer).data
    public fun barWidth(layer: BarChartLayer): Double = layer.width ?: xy(layer).suggestedBarWidth

    public val dataBounds: ChartBounds? by lazy {
        val bounds = spec.layers.filter { it.visible }.mapNotNull(::layerBounds).toMutableList()
        if (spec.barMode == BarMode.Stack) stackedBounds()?.let(bounds::add)
        ChartBounds.wrap(bounds)
    }

    public fun effectiveBounds(): ChartBounds {
        val bounds = dataBounds
        return ChartBounds(
            spec.xAxis.range ?: bounds?.x?.let { spec.xAxis.scale.expand(it, 0.05) } ?: defaultRange(spec.xAxis.scale),
            spec.yAxis.range ?: bounds?.y?.let { spec.yAxis.scale.expand(it, 0.1) } ?: defaultRange(spec.yAxis.scale),
        )
    }

    internal fun layerBounds(layer: ChartLayer): ChartBounds? = when (layer) {
        is LineChartLayer -> xy(layer).bounds
        is ScatterChartLayer -> xy(layer).bounds
        is AreaChartLayer -> xy(layer).bounds?.let { bounds ->
            bounds.copy(y = ChartRange(min(bounds.y.min, layer.baseline), max(bounds.y.max, layer.baseline)))
        }
        is BarChartLayer -> xy(layer).bounds?.let { bounds ->
            val halfWidth = barWidth(layer) / 2
            ChartBounds(
                ChartRange(bounds.x.min - halfWidth, bounds.x.max + halfWidth),
                ChartRange(min(bounds.y.min, layer.baseline), max(bounds.y.max, layer.baseline)),
            )
        }
        is HeatmapChartLayer -> grid(layer).let { data ->
            if (data.x.isEmpty() || data.y.isEmpty()) null
            else ChartBounds(rangeAroundSortedCenters(data.x), rangeAroundSortedCenters(data.y))
        }
    }

    private fun stackedBounds(): ChartBounds? {
        val bars = spec.layers.filterIsInstance<BarChartLayer>().filter { it.visible }
        if (bars.isEmpty()) return null
        val data = Array(bars.size) { xy(bars[it]) }
        if (data.all { it.sortedByX }) sortedStackedBounds(bars, data)?.let { return it }
        return mappedStackedBounds(bars)
    }

    private fun sortedStackedBounds(bars: List<BarChartLayer>, data: Array<XyData>): ChartBounds? {
        val positions = IntArray(bars.size)
        val heads = DoubleArray(bars.size) { index ->
            if (data[index].size == 0) Double.POSITIVE_INFINITY else data[index].xAt(0)
        }
        val halfWidths = DoubleArray(bars.size) { barWidth(bars[it]) / 2.0 }
        var left = Double.POSITIVE_INFINITY
        var right = Double.NEGATIVE_INFINITY
        var bottom = Double.POSITIVE_INFINITY
        var top = Double.NEGATIVE_INFINITY
        while (true) {
            var x = Double.POSITIVE_INFINITY
            for (head in heads) if (head < x) x = head
            if (x == Double.POSITIVE_INFINITY) break
            var positive = 0.0
            var negative = 0.0
            var hasPositive = false
            var hasNegative = false
            // Merge only across independent X keys; preserve layer/sample order
            // within each key so floating-point accumulation stays unchanged.
            for (layerIndex in bars.indices) {
                val layer = bars[layerIndex]
                val points = data[layerIndex]
                while (positions[layerIndex] < points.size && heads[layerIndex] == x) {
                    // Numeric sorting equates signed zero, but boxed map keys do not.
                    if (heads[layerIndex].toBits() == Long.MIN_VALUE) return null
                    val y = points.yAt(positions[layerIndex])
                    val base: Double
                    val end: Double
                    if (y >= layer.baseline) {
                        base = if (hasPositive) positive else layer.baseline
                        end = base + (y - layer.baseline)
                        positive = end
                        hasPositive = true
                    } else {
                        base = if (hasNegative) negative else layer.baseline
                        end = base + (y - layer.baseline)
                        negative = end
                        hasNegative = true
                    }
                    left = min(left, x - halfWidths[layerIndex])
                    right = max(right, x + halfWidths[layerIndex])
                    bottom = min(bottom, min(base, end))
                    top = max(top, max(base, end))
                    val next = ++positions[layerIndex]
                    heads[layerIndex] = if (next < points.size) points.xAt(next) else Double.POSITIVE_INFINITY
                }
            }
        }
        return if (left.isFinite()) ChartBounds(ChartRange(left, right), ChartRange(bottom, top)) else null
    }

    private fun mappedStackedBounds(bars: List<BarChartLayer>): ChartBounds? {
        val positive = mutableMapOf<Double, Double>()
        val negative = mutableMapOf<Double, Double>()
        var left = Double.POSITIVE_INFINITY
        var right = Double.NEGATIVE_INFINITY
        var bottom = Double.POSITIVE_INFINITY
        var top = Double.NEGATIVE_INFINITY
        for (bar in bars) {
            val data = xy(bar)
            val halfWidth = barWidth(bar) / 2
            for (index in 0 until data.size) {
                val x = data.xAt(index)
                val y = data.yAt(index)
                val sums = if (y >= bar.baseline) positive else negative
                val base = sums[x] ?: bar.baseline
                val end = base + (y - bar.baseline)
                sums[x] = end
                left = min(left, x - halfWidth)
                right = max(right, x + halfWidth)
                bottom = min(bottom, min(base, end))
                top = max(top, max(base, end))
            }
        }
        return if (left.isFinite()) ChartBounds(ChartRange(left, right), ChartRange(bottom, top)) else null
    }
}

private fun rangeAroundSortedCenters(values: List<Double>): ChartRange {
    require(values.isNotEmpty()) { "At least one center is required" }
    if (values.size == 1) return ChartRange(values.first() - 0.5, values.first() + 0.5)
    return ChartRange(
        values.first() - (values[1] - values.first()) / 2.0,
        values.last() + (values.last() - values[values.lastIndex - 1]) / 2.0,
    )
}

public fun resolveChart(spec: ChartSpec, snapshot: ChartDataSnapshot): ChartResolution {
    val chart = ResolvedChart(spec, snapshot)
    val errors = mutableListOf<ChartDiagnostic>()
    for (layer in spec.layers) {
        try {
            // Validate even hidden bindings so a missing or foreign key is explicit.
            val raw = when (layer) {
                is XYChartLayer -> chart.xy(layer).bounds
                is HeatmapChartLayer -> chart.grid(layer).let { grid ->
                    if (grid.x.isEmpty() || grid.y.isEmpty()) null
                    else ChartBounds(ChartRange(grid.x.first(), grid.x.last()), ChartRange(grid.y.first(), grid.y.last()))
                }
            }
            if (raw != null) {
                requireDomain(raw, spec)
            }
            when (layer) {
                is AreaChartLayer -> require(spec.yAxis.scale.contains(layer.baseline)) { "Area baseline is outside y domain" }
                is BarChartLayer -> require(spec.yAxis.scale.contains(layer.baseline)) { "Bar baseline is outside y domain" }
                else -> Unit
            }
            if (layer.visible) chart.layerBounds(layer)?.let { requireDomain(it, spec) }
        } catch (error: IllegalArgumentException) {
            errors += ChartDiagnostic(layer.id, "Layer '${layer.id}': ${error.message}")
        } catch (error: NoSuchElementException) {
            errors += ChartDiagnostic(layer.id, "Layer '${layer.id}': ${error.message}")
        }
    }
    if (errors.isEmpty()) {
        try {
            requireDomain(chart.effectiveBounds(), spec)
        } catch (error: IllegalArgumentException) {
            errors += ChartDiagnostic(null, error.message ?: "Invalid chart bounds")
        }
    }
    return if (errors.isEmpty()) ChartResolution.Valid(chart) else ChartResolution.Invalid(spec, snapshot.revision, errors.toList())
}

private fun requireDomain(bounds: ChartBounds, spec: ChartSpec) {
    require(spec.xAxis.scale.contains(bounds.x.min) && spec.xAxis.scale.contains(bounds.x.max)) { "x is outside the axis domain" }
    require(spec.yAxis.scale.contains(bounds.y.min) && spec.yAxis.scale.contains(bounds.y.max)) { "y is outside the axis domain" }
}

private fun defaultRange(scale: ChartScale): ChartRange = when (scale) {
    is ChartScale.Log -> ChartRange(1.0, scale.base)
    else -> ChartRange(0.0, 1.0)
}
