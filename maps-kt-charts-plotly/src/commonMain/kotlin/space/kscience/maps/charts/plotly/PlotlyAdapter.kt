package space.kscience.maps.charts.plotly

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import space.kscience.dataforge.meta.*
import space.kscience.dataforge.names.NameToken
import space.kscience.maps.charts.AreaChartLayer
import space.kscience.maps.charts.BarChartLayer
import space.kscience.maps.charts.BarMode
import space.kscience.maps.charts.ChartAxis
import space.kscience.maps.charts.ChartColor
import space.kscience.maps.charts.ChartData
import space.kscience.maps.charts.ChartDataSnapshot
import space.kscience.maps.charts.DatasetSnapshot
import space.kscience.maps.charts.ChartLayer
import space.kscience.maps.charts.ChartResolution
import space.kscience.maps.charts.ChartScale
import space.kscience.maps.charts.ChartSpec
import space.kscience.maps.charts.ChartStore
import space.kscience.maps.charts.HeatmapChartLayer
import space.kscience.maps.charts.LineChartLayer
import space.kscience.maps.charts.ResolvedChart
import space.kscience.maps.charts.ScatterChartLayer
import space.kscience.maps.charts.XyData
import space.kscience.maps.charts.resolveChart
import space.kscience.maps.charts.requireResolved
import space.kscience.plotly.Plot
import space.kscience.plotly.models.Axis
import space.kscience.plotly.models.AxisType
import space.kscience.plotly.models.Bar
import space.kscience.plotly.models.FillType
import space.kscience.plotly.models.Heatmap
import space.kscience.plotly.models.Layout
import space.kscience.plotly.models.Scatter
import space.kscience.plotly.models.ScatterMode
import space.kscience.plotly.models.Trace
import space.kscience.plotly.models.TraceType
import space.kscience.plotly.models.TraceValues
import space.kscience.plotly.models.Visible
import kotlin.math.log10
import kotlin.time.Instant
import space.kscience.plotly.models.BarMode as PlotlyBarMode

/** Converts a specification and its data snapshot into a Plotly model. */
public fun ChartSpec.toPlotly(snapshot: ChartDataSnapshot): Plot =
    resolveChart(this, snapshot).requireResolved().toPlotly()

/** Converts a valid resolved chart into a Plotly model. */
public fun ResolvedChart.toPlotly(): Plot = Plot().also { plot ->
    applyLayout(plot.layout, spec)
    spec.layers.forEach { layer -> plot.addTrace(createTrace(layer, this)) }
}

/** A stable Plotly model bound to one per-view chart store. */
public class PlotlyBinding internal constructor(
    private val store: ChartStore,
    scope: CoroutineScope,
) {
    private val mutableStatus = MutableStateFlow<ChartResolution>(store.resolve())
    private val mutableAppliedDataRevision = MutableStateFlow<Long?>(null)
    private var lastSpec: ChartSpec? = null
    private var lastChart: ResolvedChart? = null
    private lateinit var bindingJob: Job

    /** The same Plot instance is retained for the lifetime of this binding. */
    public val plot: Plot = Plot()

    /** The latest valid or invalid resolution. */
    public val status: StateFlow<ChartResolution> = mutableStatus.asStateFlow()

    /** The data revision currently represented by [plot]. */
    public val appliedDataRevision: StateFlow<Long?> = mutableAppliedDataRevision.asStateFlow()

    /** The coroutine collecting resolved chart updates. */
    public val job: Job get() = bindingJob

    init {
        reconcile(mutableStatus.value)
        bindingJob = scope.launch { store.resolutions.collect(::reconcile) }
    }

    /** Stops collecting updates while leaving the Plot model usable. */
    public fun close() {
        job.cancel()
    }

    private fun reconcile(resolution: ChartResolution) {
        val valid = resolution as? ChartResolution.Valid
        if (valid == null) {
            mutableStatus.value = resolution
            return
        }
        val chart = valid.chart
        val previous = lastChart
        val oldSpec = lastSpec
        if (previous == null || oldSpec == null) {
            applyLayout(plot.layout, chart.spec)
            chart.spec.layers.forEach { plot.addTrace(createTrace(it, chart)) }
        } else {
            if (oldSpec.title != chart.spec.title || oldSpec.xAxis != chart.spec.xAxis ||
                oldSpec.yAxis != chart.spec.yAxis || oldSpec.theme != chart.spec.theme ||
                oldSpec.legend != chart.spec.legend || oldSpec.barMode != chart.spec.barMode
            ) {
                applyLayout(plot.layout, chart.spec)
            }
            reconcileTraces(previous, chart)
        }
        lastSpec = chart.spec
        lastChart = chart
        mutableAppliedDataRevision.value = chart.dataRevision
        mutableStatus.value = resolution
    }

    private fun reconcileTraces(previous: ResolvedChart, next: ResolvedChart) {
        val oldById = previous.spec.layers.mapIndexed { index, layer ->
            layer.id to (layer to plot.data.getOrNull(index))
        }.toMap()
        val traceContextChanged = previous.spec.xAxis.scale != next.spec.xAxis.scale ||
            previous.spec.yAxis.scale != next.spec.yAxis.scale ||
            previous.spec.legend.visible != next.spec.legend.visible ||
            previous.spec.theme.selection != next.spec.theme.selection ||
            previous.spec.barMode != next.spec.barMode
        val stackContextChanged = previous.spec.barMode != next.spec.barMode ||
            (next.spec.barMode == BarMode.Stack && stackInputsChanged(previous, next))
        val nextTraces = next.spec.layers.map { layer ->
            val old = oldById[layer.id]
            val oldLayer = old?.first
            val oldTrace = old?.second
            val trace = if (oldTrace != null && oldTrace.type == layer.traceType()) {
                if (oldLayer != layer || traceContextChanged || stackContextChanged ||
                    dataToken(previous, oldLayer) !== dataToken(next, layer)
                ) {
                    applyLayer(oldTrace, layer, next)
                }
                oldTrace
            } else {
                createTrace(layer, next)
            }
            layer.id to trace
        }
        nextTraces.forEachIndexed { index, (_, trace) ->
            if (index >= plot.data.size) {
                plot.addTrace(trace)
            } else if (plot.data[index] !== trace) {
                plot.setVision(NameToken("trace", index.toString()), trace)
            }
        }
        for (index in plot.data.lastIndex downTo nextTraces.size) {
            plot.setVision(NameToken("trace", index.toString()), null)
        }
    }
}

/** Creates a live Plotly binding for this chart store. */
public fun ChartStore.bindPlotly(scope: CoroutineScope): PlotlyBinding = PlotlyBinding(this, scope)

private fun createTrace(layer: ChartLayer, chart: ResolvedChart): Trace = when (layer) {
    is LineChartLayer -> applyLayer(Scatter(), layer, chart)
    is ScatterChartLayer -> applyLayer(Scatter(), layer, chart)
    is AreaChartLayer -> applyLayer(Scatter(), layer, chart)
    is BarChartLayer -> applyLayer(Bar(), layer, chart)
    is HeatmapChartLayer -> applyLayer(Heatmap(), layer, chart)
}

private fun applyLayer(trace: Trace, layer: ChartLayer, chart: ResolvedChart): Trace {
    trace.name = layer.name ?: layer.id
    trace.showlegend = chart.spec.legend.visible
    trace.visible = if (layer.visible) Visible.`true` else Visible.`false`
    val xScale = chart.spec.xAxis.scale
    val yScale = chart.spec.yAxis.scale
    when (layer) {
        is LineChartLayer -> {
            val target = trace as Scatter
            val data = chart.xy(layer)
            target.mode = ScatterMode.lines
            target.fill = FillType.none
            target.x.setCoordinates(data, true, xScale)
            target.y.setCoordinates(data, false, yScale)
            target.line.color.string = layer.style.color.toCss(layer.style.alpha)
            target.line.width = layer.style.strokeWidth.value.toDouble().coerceAtLeast(MIN_PLOTLY_WIDTH)
            target.selected.marker.color.string = chart.spec.theme.selection.toCss()
        }
        is ScatterChartLayer -> {
            val target = trace as Scatter
            val data = chart.xy(layer)
            target.mode = ScatterMode.markers
            target.fill = FillType.none
            target.x.setCoordinates(data, true, xScale)
            target.y.setCoordinates(data, false, yScale)
            target.marker.color.string = layer.style.color.toCss()
            target.marker.size = layer.style.radius.value.toDouble().times(2.0).coerceAtLeast(MIN_PLOTLY_WIDTH)
            target.marker.opacity = layer.style.alpha.toDouble()
            target.selected.marker.color.string = chart.spec.theme.selection.toCss()
        }
        is AreaChartLayer -> {
            val target = trace as Scatter
            val data = chart.xy(layer)
            val points = (0 until data.size).map { index ->
                space.kscience.maps.charts.ChartPoint(data.xAt(index), data.yAt(index))
            }
            val polygon = if (layer.baseline == 0.0 || points.isEmpty()) points else
                points + points.last().copy(y = layer.baseline) + points.first().copy(y = layer.baseline)
            target.mode = ScatterMode.lines
            target.fill = if (layer.baseline == 0.0) FillType.tozeroy else FillType.toself
            target.x.setCoordinates(polygon.map { it.x }, xScale)
            target.y.setCoordinates(polygon.map { it.y }, yScale)
            target.line.color.string = layer.style.line.color.toCss(layer.style.line.alpha)
            target.line.width = layer.style.line.strokeWidth.value.toDouble().coerceAtLeast(MIN_PLOTLY_WIDTH)
            target.fillcolor.string = layer.style.fillColor.toCss(layer.style.fillAlpha)
            target.selected.marker.color.string = chart.spec.theme.selection.toCss()
        }
        is BarChartLayer -> {
            val target = trace as Bar
            val data = chart.xy(layer)
            val points = (0 until data.size).map { index ->
                space.kscience.maps.charts.ChartPoint(data.xAt(index), data.yAt(index))
            }
            target.x.setCoordinates(data, true, xScale)
            target.y.doubles = DoubleArray(data.size) { index -> data.yAt(index) - layer.baseline }
            target.base = if (chart.spec.barMode == BarMode.Stack) {
                stackBases(chart, layer)
            } else {
                List(data.size) { layer.baseline }
            }
            target.width = layer.width ?: data.suggestedBarWidth
            target.marker.color.string = layer.style.color.toCss()
            target.marker.opacity = layer.style.alpha.toDouble()
            target.marker.line.color.string = layer.style.strokeColor.toCss(
                if (layer.style.strokeWidth.value > 0f) 1f else 0f,
            )
            target.marker.line.width = layer.style.strokeWidth.value.toDouble().coerceAtLeast(MIN_PLOTLY_WIDTH)
            target.selected.marker.color.string = chart.spec.theme.selection.toCss()
        }
        is HeatmapChartLayer -> {
            val target = trace as Heatmap
            val data = chart.grid(layer)
            target.x.doubles = data.x.toDoubleArray()
            target.y.doubles = data.y.toDoubleArray()
            target.z.set(data.z)
            target.colorscale = layer.style.colorScale.map { stop ->
                listOf(stop.position.asValue(), stop.color.toCss().asValue()).asValue()
            }.asValue()
            target.connectgaps = false
            target.showscale = true
        }
    }
    return trace
}

private fun ChartLayer.traceType(): TraceType = when (this) {
    is LineChartLayer, is ScatterChartLayer, is AreaChartLayer -> TraceType.scatter
    is BarChartLayer -> TraceType.bar
    is HeatmapChartLayer -> TraceType.heatmap
}

private fun dataToken(chart: ResolvedChart, layer: ChartLayer?): DatasetSnapshot<*>? = when (layer) {
    is LineChartLayer -> chart.xySnapshot(layer)
    is ScatterChartLayer -> chart.xySnapshot(layer)
    is AreaChartLayer -> chart.xySnapshot(layer)
    is BarChartLayer -> chart.xySnapshot(layer)
    is HeatmapChartLayer -> chart.gridSnapshot(layer)
    null -> null
}

private fun stackInputsChanged(previous: ResolvedChart, next: ResolvedChart): Boolean {
    val oldBars = previous.spec.layers.filterIsInstance<BarChartLayer>()
    val newBars = next.spec.layers.filterIsInstance<BarChartLayer>()
    if (oldBars.size != newBars.size) return true
    return oldBars.indices.any { index ->
        oldBars[index] != newBars[index] || previous.xySnapshot(oldBars[index]) !== next.xySnapshot(newBars[index])
    }
}

private fun stackBases(chart: ResolvedChart, target: BarChartLayer): List<Double> {
    val positive = mutableMapOf<Double, Double>()
    val negative = mutableMapOf<Double, Double>()
    for (bar in chart.spec.layers.filterIsInstance<BarChartLayer>().filter { it.visible }) {
        val data = chart.xy(bar)
        if (bar.id == target.id) {
            return List(data.size) { index ->
                val x = data.xAt(index)
                val y = data.yAt(index)
                if (y >= bar.baseline) positive[x] ?: bar.baseline else negative[x] ?: bar.baseline
            }
        }
        for (index in 0 until data.size) {
            val x = data.xAt(index)
            val y = data.yAt(index)
            val sums = if (y >= bar.baseline) positive else negative
            sums[x] = (sums[x] ?: bar.baseline) + (y - bar.baseline)
        }
    }
    return List(chart.xy(target).size) { target.baseline }
}

private fun applyLayout(layout: Layout, spec: ChartSpec) {
    layout.title = spec.title
    layout.showlegend = spec.legend.visible
    layout.barmode = when (spec.barMode) {
        BarMode.Group -> PlotlyBarMode.group
        BarMode.Stack -> PlotlyBarMode.stack
        BarMode.Overlay -> PlotlyBarMode.overlay
    }
    layout.paper_bgcolor.string = spec.theme.background.toCss()
    layout.plot_bgcolor.string = spec.theme.plotBackground.toCss()
    layout.legend.bgcolor.string = spec.theme.background.toCss()
    layout.legend.bordercolor.string = spec.theme.axis.toCss()
    layout.legend.font.color.string = spec.theme.text.toCss()
    layout.meta["legend.itemclick"] = if (spec.legend.toggleVisibility) null else false.asValue()
    layout.meta["legend.itemdoubleclick"] = if (spec.legend.toggleVisibility) null else false.asValue()
    applyAxis(layout.xaxis, spec.xAxis, spec.theme)
    applyAxis(layout.yaxis, spec.yAxis, spec.theme)
}

private fun applyAxis(target: Axis, source: ChartAxis, theme: space.kscience.maps.charts.ChartTheme) {
    val scale = source.scale
    target.title = source.label
    target.type = when (scale) {
        ChartScale.Linear -> AxisType.linear
        is ChartScale.Log -> AxisType.log
        is ChartScale.Time -> AxisType.date
    }
    target.autorange = source.range == null
    target.meta["range"] = null
    target.meta["dtick"] = null
    source.range?.let { range ->
        when (scale) {
            ChartScale.Linear -> target.range(range.min..range.max)
            is ChartScale.Log -> target.range(log10(range.min)..log10(range.max))
            is ChartScale.Time -> target.range(range.min.toIsoTimestamp()..range.max.toIsoTimestamp())
        }
    }
    if (scale is ChartScale.Log) target.dtick = log10(scale.base).asValue()
    target.meta["nticks"] = source.tickCount.asValue()
    target.color.string = theme.axis.toCss()
    target.linecolor.string = theme.axis.toCss()
    target.gridcolor.string = theme.grid.toCss()
    target.tickcolor.string = theme.axis.toCss()
    target.zerolinecolor.string = theme.grid.toCss()
    target.tickfont.color.string = theme.text.toCss()
    target.showline = true
    target.showgrid = true
    target.zeroline = true
}

private const val MIN_PLOTLY_WIDTH: Double = 0.000001

private fun TraceValues.setCoordinates(data: XyData, x: Boolean, scale: ChartScale) {
    val values = DoubleArray(data.size) { index -> if (x) data.xAt(index) else data.yAt(index) }
    when (scale) {
        is ChartScale.Time -> strings = values.map(Double::toIsoTimestamp)
        else -> doubles = values
    }
}

private fun TraceValues.setCoordinates(values: List<Double>, scale: ChartScale) {
    when (scale) {
        is ChartScale.Time -> strings = values.map(Double::toIsoTimestamp)
        else -> doubles = values.toDoubleArray()
    }
}

private fun Double.toIsoTimestamp(): String = Instant.fromEpochMilliseconds(toLong()).toString()

private fun ChartColor.toCss(alphaMultiplier: Float = 1f): String {
    val effectiveAlpha = (alpha.toDouble() / 255.0 * alphaMultiplier.toDouble()).coerceIn(0.0, 1.0)
    if (effectiveAlpha >= 1.0) return "#${red.hexComponent()}${green.hexComponent()}${blue.hexComponent()}"
    return "rgba($red,$green,$blue,$effectiveAlpha)"
}

private fun Int.hexComponent(): String = toString(16).padStart(2, '0')
