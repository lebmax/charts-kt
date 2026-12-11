package space.kscience.maps.charts

public data class ChartAxis(
    public val label: String? = null,
    public val range: ChartRange? = null,
    public val tickCount: Int = 6,
    public val scale: ChartScale = ChartScale.Linear,
) {
    init {
        require(tickCount >= 2) { "Axis tick count must be at least two" }
        require(range == null || scale.contains(range.min) && scale.contains(range.max)) {
            "Axis range is outside the scale domain"
        }
    }
}

public enum class BarMode { Group, Stack, Overlay }

public data class ChartLegend(public val visible: Boolean = true, public val toggleVisibility: Boolean = true)

public data class ChartTheme(
    public val background: ChartColor = ChartColor.White,
    public val plotBackground: ChartColor = ChartColor.White,
    public val grid: ChartColor = ChartColor(0xFFE5ECF6u),
    public val axis: ChartColor = ChartColor(0xFF2A3F5Fu),
    public val text: ChartColor = ChartColor(0xFF2A3F5Fu),
    public val selection: ChartColor = ChartColor(0x33636EFAu),
) {
    public companion object {
        public val PLOTLY_BLUE: ChartColor = ChartColor(0xFF636EFAu)
        public val PLOTLY_RED: ChartColor = ChartColor(0xFFEF553Bu)
        public val PLOTLY_GREEN: ChartColor = ChartColor(0xFF00CC96u)
        public val PLOTLY_PURPLE: ChartColor = ChartColor(0xFFAB63FAu)
        public val PLOTLY_ORANGE: ChartColor = ChartColor(0xFFFFA15Au)
        public fun plotlyLight(): ChartTheme = ChartTheme()
    }
}

private class FrozenColorScale(colorScale: List<ChartColorStop>) : AbstractList<ChartColorStop>() {
    private val stops: Array<ChartColorStop> = colorScale.toTypedArray()

    override val size: Int get() = stops.size
    override fun get(index: Int): ChartColorStop {
        if (index < 0 || index >= size) throw IndexOutOfBoundsException("Index $index, size $size")
        return stops[index]
    }
}

private fun freezeLayer(layer: ChartLayer): ChartLayer = when (layer) {
    is HeatmapChartLayer -> if (layer.style.colorScale is FrozenColorScale) {
        layer
    } else {
        layer.copy(style = layer.style.copy(colorScale = FrozenColorScale(layer.style.colorScale)))
    }

    else -> layer
}

/** Presentation only. A specification resolves against an independent data snapshot. */
public class ChartSpec(
    layers: List<ChartLayer>,
    public val xAxis: ChartAxis = ChartAxis(),
    public val yAxis: ChartAxis = ChartAxis(),
    public val title: String? = null,
    public val theme: ChartTheme = ChartTheme.plotlyLight(),
    public val legend: ChartLegend = ChartLegend(),
    public val barMode: BarMode = BarMode.Group,
) {
    private val layerArray: Array<ChartLayer> = layers.toTypedArray().also { layerSnapshot ->
        for (index in layerSnapshot.indices) {
            layerSnapshot[index] = freezeLayer(layerSnapshot[index])
        }
    }
    public val layers: List<ChartLayer> = object : AbstractList<ChartLayer>() {
        override val size: Int get() = layerArray.size
        override fun get(index: Int): ChartLayer = layerArray[index]
    }

    init {
        require(this.layers.all { it.id.isNotBlank() }) { "Chart layer ids must not be blank" }
        require(this.layers.map { it.id }.distinct().size == this.layers.size) { "Chart layer ids must be unique" }
    }

    public fun copy(
        layers: List<ChartLayer> = this.layers,
        xAxis: ChartAxis = this.xAxis,
        yAxis: ChartAxis = this.yAxis,
        title: String? = this.title,
        theme: ChartTheme = this.theme,
        legend: ChartLegend = this.legend,
        barMode: BarMode = this.barMode,
    ): ChartSpec = ChartSpec(layers, xAxis, yAxis, title, theme, legend, barMode)
}

public class ChartSpecBuilder {
    private val layers = mutableListOf<ChartLayer>()
    public var title: String? = null
    public var xAxis: ChartAxis = ChartAxis()
    public var yAxis: ChartAxis = ChartAxis()
    public var theme: ChartTheme = ChartTheme.plotlyLight()
    public var legend: ChartLegend = ChartLegend()
    public var barMode: BarMode = BarMode.Group

    public fun line(id: String, data: DatasetKey<XyData>, style: ChartLineStyle = ChartLineStyle(), visible: Boolean = true, name: String? = null) {
        layers += LineChartLayer(id, data, style, visible, name)
    }

    public fun scatter(id: String, data: DatasetKey<XyData>, style: ChartPointStyle = ChartPointStyle(), visible: Boolean = true, name: String? = null) {
        layers += ScatterChartLayer(id, data, style, visible, name)
    }

    public fun area(id: String, data: DatasetKey<XyData>, baseline: Double = 0.0, style: ChartAreaStyle = ChartAreaStyle(), visible: Boolean = true, name: String? = null) {
        layers += AreaChartLayer(id, data, baseline, style, visible, name)
    }

    public fun bar(id: String, data: DatasetKey<XyData>, baseline: Double = 0.0, width: Double? = null, style: ChartBarStyle = ChartBarStyle(), visible: Boolean = true, name: String? = null) {
        layers += BarChartLayer(id, data, baseline, width, style, visible, name)
    }

    public fun heatmap(id: String, data: DatasetKey<GridData>, name: String? = null, style: ChartHeatmapStyle = ChartHeatmapStyle(), visible: Boolean = true) {
        layers += HeatmapChartLayer(id, data, name, style, visible)
    }

    public fun build(): ChartSpec = ChartSpec(layers, xAxis, yAxis, title, theme, legend, barMode)
}

public fun chart(block: ChartSpecBuilder.() -> Unit): ChartSpec = ChartSpecBuilder().apply(block).build()

public fun ChartSpec.withLayer(layerId: String, transform: (ChartLayer) -> ChartLayer): ChartSpec {
    require(hasLayer(layerId)) { "Chart layer '$layerId' not found" }
    return copy(layers = layers.map { if (it.id == layerId) transform(it) else it })
}

public fun ChartSpec.hasLayer(layerId: String): Boolean = layers.any { it.id == layerId }
public fun ChartSpec.requireLayer(layerId: String): ChartLayer =
    layers.firstOrNull { it.id == layerId } ?: error("Chart layer '$layerId' not found")
