package space.kscience.maps.charts

public data class ChartLineStyle(
    public val color: ChartColor = ChartTheme.PLOTLY_BLUE,
    public val strokeWidth: ChartLength = ChartLength(2f),
    public val alpha: Float = 1f,
) {
    init {
        require(alpha in 0f..1f) { "Line alpha must be between 0 and 1" }
    }
}

public data class ChartPointStyle(
    public val color: ChartColor = ChartTheme.PLOTLY_BLUE,
    public val radius: ChartLength = ChartLength(3f),
    public val alpha: Float = 1f,
) {
    init {
        require(alpha in 0f..1f) { "Point alpha must be between 0 and 1" }
    }
}

public data class ChartAreaStyle(
    public val line: ChartLineStyle = ChartLineStyle(),
    public val fillColor: ChartColor = ChartTheme.PLOTLY_BLUE,
    public val fillAlpha: Float = 0.25f,
) {
    init {
        require(fillAlpha in 0f..1f) { "Area fill alpha must be between 0 and 1" }
    }
}

public data class ChartBarStyle(
    public val color: ChartColor = ChartTheme.PLOTLY_BLUE,
    public val strokeColor: ChartColor = ChartColor.Transparent,
    public val strokeWidth: ChartLength = ChartLength(0f),
    public val alpha: Float = 1f,
) {
    init {
        require(alpha in 0f..1f) { "Bar alpha must be between 0 and 1" }
    }
}

public data class ChartColorStop(public val position: Double, public val color: ChartColor) {
    init {
        require(position in 0.0..1.0) { "Color stop position must be between 0 and 1" }
    }
}

public data class ChartHeatmapStyle(
    public val colorScale: List<ChartColorStop> = listOf(
        ChartColorStop(0.0, ChartColor(0xFF0D0887u)),
        ChartColorStop(0.5, ChartColor(0xFFCC4778u)),
        ChartColorStop(1.0, ChartColor(0xFFF0F921u)),
    ),
    public val missingColor: ChartColor = ChartColor.Transparent,
) {
    init {
        require(colorScale.size >= 2) { "Heatmap color scale requires at least two stops" }
        require(colorScale.zipWithNext().all { (a, b) -> a.position < b.position }) {
            "Heatmap color stops must be strictly increasing"
        }
        require(colorScale.first().position == 0.0 && colorScale.last().position == 1.0) {
            "Heatmap color scale must cover the complete 0..1 range"
        }
    }
}

public sealed interface ChartLayer {
    public val id: String
    public val visible: Boolean
    public val name: String?
}

public sealed interface XYChartLayer : ChartLayer {
    public val data: DatasetKey<XyData>
}

public data class LineChartLayer(
    override val id: String,
    override val data: DatasetKey<XyData>,
    public val style: ChartLineStyle = ChartLineStyle(),
    override val visible: Boolean = true,
    override val name: String? = null,
) : XYChartLayer

public data class ScatterChartLayer(
    override val id: String,
    override val data: DatasetKey<XyData>,
    public val style: ChartPointStyle = ChartPointStyle(),
    override val visible: Boolean = true,
    override val name: String? = null,
) : XYChartLayer

public data class AreaChartLayer(
    override val id: String,
    override val data: DatasetKey<XyData>,
    public val baseline: Double = 0.0,
    public val style: ChartAreaStyle = ChartAreaStyle(),
    override val visible: Boolean = true,
    override val name: String? = null,
) : XYChartLayer {
    init {
        require(baseline.isFinite()) { "Area baseline must be finite" }
    }
}

public data class BarChartLayer(
    override val id: String,
    override val data: DatasetKey<XyData>,
    public val baseline: Double = 0.0,
    public val width: Double? = null,
    public val style: ChartBarStyle = ChartBarStyle(),
    override val visible: Boolean = true,
    override val name: String? = null,
) : XYChartLayer {
    init {
        require(baseline.isFinite()) { "Bar baseline must be finite" }
        require(width == null || width.isFinite() && width > 0.0) { "Bar width must be finite and positive" }
    }
}

public data class HeatmapChartLayer(
    override val id: String,
    public val data: DatasetKey<GridData>,
    override val name: String? = null,
    public val style: ChartHeatmapStyle = ChartHeatmapStyle(),
    override val visible: Boolean = true,
) : ChartLayer

public fun ChartLayer.withVisibility(visible: Boolean): ChartLayer = when (this) {
    is LineChartLayer -> copy(visible = visible)
    is ScatterChartLayer -> copy(visible = visible)
    is AreaChartLayer -> copy(visible = visible)
    is BarChartLayer -> copy(visible = visible)
    is HeatmapChartLayer -> copy(visible = visible)
}

public fun automaticBarWidth(points: List<ChartPoint>): Double {
    if (points.size < 2) return 0.8
    var sorted = true
    var previous = points.first().x
    var spacing = Double.POSITIVE_INFINITY
    var hasPositiveGap = false
    for (index in 1 until points.size) {
        val current = points[index].x
        if (current < previous) sorted = false
        val difference = current - previous
        if (difference > 0.0) {
            hasPositiveGap = true
            spacing = minOf(spacing, difference)
        }
        previous = current
    }
    if (sorted) return if (hasPositiveGap) spacing * 0.8 else 0.8

    val distinctSorted = points.map { it.x }.distinct().sorted()
    if (distinctSorted.size < 2) return 0.8
    val fallbackSpacing = distinctSorted.zipWithNext { a, b -> b - a }.minOrNull() ?: 1.0
    return fallbackSpacing * 0.8
}

public fun rangeAroundCenters(values: List<Double>): ChartRange {
    require(values.isNotEmpty()) { "At least one center is required" }
    if (values.size == 1) return ChartRange(values.first() - 0.5, values.first() + 0.5)
    val sorted = values.sorted()
    val left = sorted.first() - (sorted[1] - sorted.first()) / 2.0
    val right = sorted.last() + (sorted.last() - sorted[sorted.lastIndex - 1]) / 2.0
    return ChartRange(left, right)
}
