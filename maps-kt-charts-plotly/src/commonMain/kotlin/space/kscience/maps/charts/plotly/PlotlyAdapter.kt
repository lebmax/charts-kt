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
import space.kscience.maps.charts.ChartController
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
import space.kscience.maps.charts.XYChartLayer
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
    val stackBases = if (spec.barMode == BarMode.Stack) stackBases(this) else emptyMap()
    val timeCoordinates = spec.timeCoordinateContext()
    spec.layers.forEach { layer -> plot.addTrace(createTrace(layer, this, stackBases, timeCoordinates)) }
}

/** A stable Plotly model bound to one per-view chart controller. */
public class PlotlyBinding internal constructor(
    private val controller: ChartController,
    scope: CoroutineScope,
) {
    internal constructor(store: ChartStore, scope: CoroutineScope) : this(store.controller, scope)

    private val mutableStatus = MutableStateFlow<ChartResolution>(controller.resolve())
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
        bindingJob = scope.launch { controller.resolutions.collect(::reconcile) }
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
            val stackBases = if (chart.spec.barMode == BarMode.Stack) stackBases(chart) else emptyMap()
            val timeCoordinates = chart.spec.timeCoordinateContext()
            chart.spec.layers.forEach { plot.addTrace(createTrace(it, chart, stackBases, timeCoordinates)) }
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
        var timeCoordinates: TimeCoordinateContext? = null
        val stackContextChanged = previous.spec.barMode != next.spec.barMode ||
            (next.spec.barMode == BarMode.Stack && stackInputsChanged(previous, next))
        val bases = if (next.spec.barMode == BarMode.Stack && stackContextChanged) stackBases(next) else emptyMap()
        if (hasStableTopology(previous, next)) {
            next.spec.layers.forEachIndexed { index, layer ->
                timeCoordinates = reconcileTrace(
                    plot.data[index],
                    previous.spec.layers[index],
                    layer,
                    previous,
                    next,
                    stackContextChanged,
                    bases,
                    timeCoordinates,
                )
            }
            return
        }
        val oldById = previous.spec.layers.mapIndexed { index, layer ->
            layer.id to (layer to plot.data.getOrNull(index))
        }.toMap()
        val nextTraces = next.spec.layers.map { layer ->
            val old = oldById[layer.id]
            val oldLayer = old?.first
            val oldTrace = old?.second
            val trace = if (oldLayer != null && oldTrace != null && oldTrace.type == layer.traceType()) {
                timeCoordinates = reconcileTrace(oldTrace, oldLayer, layer, previous, next, stackContextChanged, bases, timeCoordinates)
                oldTrace
            } else {
                if (timeCoordinates == null && next.spec.reusesTime(layer, true, true)) timeCoordinates = TimeCoordinateContext()
                createTrace(layer, next, bases, timeCoordinates)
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

/** Creates a live Plotly binding for this chart controller. */
public fun ChartController.bindPlotly(scope: CoroutineScope): PlotlyBinding = PlotlyBinding(this, scope)

private fun hasStableTopology(previous: ResolvedChart, next: ResolvedChart): Boolean =
    previous.spec.layers.size == next.spec.layers.size && previous.spec.layers.indices.all { index ->
        previous.spec.layers[index].id == next.spec.layers[index].id &&
            previous.spec.layers[index].traceType() == next.spec.layers[index].traceType()
    }

private fun reconcileTrace(
    trace: Trace,
    previousLayer: ChartLayer,
    nextLayer: ChartLayer,
    previous: ResolvedChart,
    next: ResolvedChart,
    stackContextChanged: Boolean,
    stackBases: Map<String, List<Double>>,
    timeCoordinates: TimeCoordinateContext?,
): TimeCoordinateContext? {
    var projections = timeCoordinates
    val dataChanged = dataToken(previous, previousLayer) !== dataToken(next, nextLayer)
    val layerKindChanged = previousLayer::class != nextLayer::class
    val xScaleChanged = previous.spec.xAxis.scale != next.spec.xAxis.scale
    val yScaleChanged = previous.spec.yAxis.scale != next.spec.yAxis.scale
    val areaBaselineChanged = previousLayer is AreaChartLayer && nextLayer is AreaChartLayer &&
        previousLayer.baseline != nextLayer.baseline
    val barBaselineChanged = previousLayer is BarChartLayer && nextLayer is BarChartLayer &&
        previousLayer.baseline != nextLayer.baseline
    val barWidthChanged = previousLayer is BarChartLayer && nextLayer is BarChartLayer &&
        previousLayer.width != nextLayer.width
    val presentationChanged = previousLayer != nextLayer ||
        previous.spec.legend.visible != next.spec.legend.visible ||
        previous.spec.theme.selection != next.spec.theme.selection
    if (presentationChanged) applyLayerPresentation(trace, nextLayer, next)
    val xCoordinatesChanged = dataChanged || layerKindChanged || xScaleChanged || areaBaselineChanged
    val yCoordinatesChanged = dataChanged || layerKindChanged || yScaleChanged || areaBaselineChanged || barBaselineChanged
    val baseChanged = nextLayer is BarChartLayer && (dataChanged || layerKindChanged || stackContextChanged || barBaselineChanged)
    val widthChanged = dataChanged || layerKindChanged || barWidthChanged
    if (xCoordinatesChanged || yCoordinatesChanged || baseChanged || widthChanged) {
        if (projections == null && next.spec.reusesTime(nextLayer, xCoordinatesChanged, yCoordinatesChanged)) {
            projections = TimeCoordinateContext()
        }
        applyLayerCoordinates(
            trace,
            nextLayer,
            next,
            dataChanged,
            xCoordinatesChanged,
            yCoordinatesChanged,
            baseChanged,
            widthChanged,
            stackBases,
            projections,
        )
    }
    return projections
}

private fun createTrace(layer: ChartLayer, chart: ResolvedChart, stackBases: Map<String, List<Double>>, timeCoordinates: TimeCoordinateContext?): Trace {
    val trace = when (layer) {
        is LineChartLayer, is ScatterChartLayer, is AreaChartLayer -> Scatter()
        is BarChartLayer -> Bar()
        is HeatmapChartLayer -> Heatmap()
    }
    applyLayerPresentation(trace, layer, chart)
    applyLayerCoordinates(
        trace,
        layer,
        chart,
        dataChanged = true,
        xCoordinatesChanged = true,
        yCoordinatesChanged = true,
        baseChanged = true,
        widthChanged = true,
        stackBases = stackBases,
        timeCoordinates = timeCoordinates,
    )
    return trace
}

private fun applyLayerPresentation(trace: Trace, layer: ChartLayer, chart: ResolvedChart) {
    trace.name = layer.name ?: layer.id
    trace.showlegend = chart.spec.legend.visible
    trace.visible = if (layer.visible) Visible.`true` else Visible.`false`
    when (layer) {
        is LineChartLayer -> {
            val target = trace as Scatter
            target.mode = ScatterMode.lines
            target.fill = FillType.none
            target.line.color.string = layer.style.color.toCss(layer.style.alpha)
            target.line.width = layer.style.strokeWidth.value.toDouble().coerceAtLeast(MIN_PLOTLY_WIDTH)
            target.selected.marker.color.string = chart.spec.theme.selection.toCss()
        }
        is ScatterChartLayer -> {
            val target = trace as Scatter
            target.mode = ScatterMode.markers
            target.fill = FillType.none
            target.marker.color.string = layer.style.color.toCss()
            target.marker.size = layer.style.radius.value.toDouble().times(2.0).coerceAtLeast(MIN_PLOTLY_WIDTH)
            target.marker.opacity = layer.style.alpha.toDouble()
            target.selected.marker.color.string = chart.spec.theme.selection.toCss()
        }
        is AreaChartLayer -> {
            val target = trace as Scatter
            target.mode = ScatterMode.lines
            target.fill = if (layer.baseline == 0.0) FillType.tozeroy else FillType.toself
            target.line.color.string = layer.style.line.color.toCss(layer.style.line.alpha)
            target.line.width = layer.style.line.strokeWidth.value.toDouble().coerceAtLeast(MIN_PLOTLY_WIDTH)
            target.fillcolor.string = layer.style.fillColor.toCss(layer.style.fillAlpha)
            target.selected.marker.color.string = chart.spec.theme.selection.toCss()
        }
        is BarChartLayer -> {
            val target = trace as Bar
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
            target.colorscale = layer.style.colorScale.map { stop ->
                listOf(stop.position.asValue(), stop.color.toCss().asValue()).asValue()
            }.asValue()
            target.connectgaps = false
            target.showscale = true
        }
    }
}

private fun applyLayerCoordinates(
    trace: Trace,
    layer: ChartLayer,
    chart: ResolvedChart,
    dataChanged: Boolean,
    xCoordinatesChanged: Boolean,
    yCoordinatesChanged: Boolean,
    baseChanged: Boolean,
    widthChanged: Boolean,
    stackBases: Map<String, List<Double>>,
    timeCoordinates: TimeCoordinateContext?,
) {
    when (layer) {
        is LineChartLayer, is ScatterChartLayer -> {
            val target = trace as Scatter
            val snapshot = chart.xySnapshot(layer)
            val data = snapshot.data
            if (canMaterializeNumericPair(chart, xCoordinatesChanged, yCoordinatesChanged)) {
                setNumericCoordinates(target.x, target.y, data)
            } else {
                if (xCoordinatesChanged) target.x.setCoordinates(snapshot, x = true, scale = chart.spec.xAxis.scale, context = timeCoordinates)
                if (yCoordinatesChanged) target.y.setCoordinates(snapshot, x = false, scale = chart.spec.yAxis.scale, context = timeCoordinates)
            }
        }
        is AreaChartLayer -> {
            val target = trace as Scatter
            val snapshot = chart.xySnapshot(layer)
            val data = snapshot.data
            if (canMaterializeNumericPair(chart, xCoordinatesChanged, yCoordinatesChanged)) {
                setNumericCoordinates(target.x, target.y, data, areaBaseline = layer.baseline)
            } else {
                if (xCoordinatesChanged) target.x.setCoordinates(snapshot, x = true, scale = chart.spec.xAxis.scale, context = timeCoordinates, areaBaseline = layer.baseline)
                if (yCoordinatesChanged) target.y.setCoordinates(snapshot, x = false, scale = chart.spec.yAxis.scale, context = timeCoordinates, areaBaseline = layer.baseline)
            }
        }
        is BarChartLayer -> {
            val target = trace as Bar
            val snapshot = chart.xySnapshot(layer)
            val data = snapshot.data
            if (canMaterializeNumericPair(chart, xCoordinatesChanged, yCoordinatesChanged)) {
                setNumericCoordinates(target.x, target.y, data, yOffset = layer.baseline)
            } else {
                if (xCoordinatesChanged) target.x.setCoordinates(snapshot, x = true, scale = chart.spec.xAxis.scale, context = timeCoordinates)
                if (yCoordinatesChanged) target.y.doubles = DoubleArray(data.size) { index -> data.yAt(index) - layer.baseline }
            }
            if (widthChanged) target.width = layer.width ?: data.suggestedBarWidth
            if (baseChanged) {
                target.base = if (chart.spec.barMode == BarMode.Stack) stackBases.getValue(layer.id) else List(data.size) { layer.baseline }
            }
        }
        is HeatmapChartLayer -> if (dataChanged) {
            val target = trace as Heatmap
            val data = chart.grid(layer)
            target.x.doubles = data.x.toDoubleArray()
            target.y.doubles = data.y.toDoubleArray()
            target.z.set(data.z)
        }
    }
}

private fun canMaterializeNumericPair(
    chart: ResolvedChart,
    xCoordinatesChanged: Boolean,
    yCoordinatesChanged: Boolean,
): Boolean = xCoordinatesChanged && yCoordinatesChanged &&
    chart.spec.xAxis.scale !is ChartScale.Time && chart.spec.yAxis.scale !is ChartScale.Time

private fun setNumericCoordinates(
    xValues: TraceValues,
    yValues: TraceValues,
    data: XyData,
    yOffset: Double = 0.0,
    areaBaseline: Double? = null,
) {
    val extraPoints = if (areaBaseline != null && areaBaseline != 0.0 && data.size > 0) 2 else 0
    val xCoordinates = DoubleArray(data.size + extraPoints)
    val yCoordinates = DoubleArray(data.size + extraPoints)
    var index = 0
    var firstX = 0.0
    var lastX = 0.0
    for (point in data.points) {
        if (index == 0) firstX = point.x
        lastX = point.x
        xCoordinates[index] = point.x
        yCoordinates[index] = point.y - yOffset
        index++
    }
    if (extraPoints != 0) {
        xCoordinates[data.size] = lastX
        xCoordinates[data.size + 1] = firstX
        yCoordinates[data.size] = requireNotNull(areaBaseline)
        yCoordinates[data.size + 1] = areaBaseline
    }
    xValues.doubles = xCoordinates
    yValues.doubles = yCoordinates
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
        val old = oldBars[index]
        val new = newBars[index]
        old.id != new.id || old.data != new.data || old.visible != new.visible || old.baseline != new.baseline ||
            previous.xySnapshot(old) !== next.xySnapshot(new)
    }
}

private fun stackBases(chart: ResolvedChart): Map<String, List<Double>> {
    if (chart.spec.barMode != BarMode.Stack) return emptyMap()
    val positive = mutableMapOf<Double, Double>()
    val negative = mutableMapOf<Double, Double>()
    val bases = mutableMapOf<String, List<Double>>()
    for (bar in chart.spec.layers.filterIsInstance<BarChartLayer>()) {
        val data = chart.xy(bar)
        bases[bar.id] = if (bar.visible) {
            List(data.size) { index ->
                val x = data.xAt(index)
                val y = data.yAt(index)
                if (y >= bar.baseline) positive[x] ?: bar.baseline else negative[x] ?: bar.baseline
            }
        } else {
            List(data.size) { bar.baseline }
        }
        if (bar.visible) {
            for (index in 0 until data.size) {
                val x = data.xAt(index)
                val y = data.yAt(index)
                val sums = if (y >= bar.baseline) positive else negative
                sums[x] = (sums[x] ?: bar.baseline) + (y - bar.baseline)
            }
        }
    }
    return bases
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

private fun TraceValues.setCoordinates(
    snapshot: DatasetSnapshot<XyData>,
    x: Boolean,
    scale: ChartScale,
    context: TimeCoordinateContext?,
    areaBaseline: Double? = null,
) {
    val data = snapshot.data
    if (scale is ChartScale.Time && context != null) {
        val values = context.values(snapshot, x, scale)
        strings = if (areaBaseline != null && areaBaseline != 0.0 && data.size > 0) {
            ArrayList<String>(values.size + 2).apply {
                addAll(values)
                if (x) {
                    add(values.last())
                    add(values.first())
                } else {
                    val baseline = areaBaseline.toIsoTimestamp()
                    add(baseline)
                    add(baseline)
                }
            }
        } else values
        return
    }
    val values = if (areaBaseline != null) areaCoordinates(data, areaBaseline, x)
    else DoubleArray(data.size) { index -> if (x) data.xAt(index) else data.yAt(index) }
    setCoordinates(values, scale)
}

private fun ChartSpec.projectsTime(layer: ChartLayer, xChanged: Boolean, yChanged: Boolean): Boolean =
    layer is XYChartLayer && (xChanged && xAxis.scale is ChartScale.Time ||
        yChanged && yAxis.scale is ChartScale.Time && layer !is BarChartLayer)

private fun ChartSpec.timeCoordinateContext(): TimeCoordinateContext? =
    if ((xAxis.scale is ChartScale.Time || yAxis.scale is ChartScale.Time) && layers.any { reusesTime(it, true, true) }) {
        TimeCoordinateContext()
    } else null

private fun ChartSpec.reusesTime(layer: ChartLayer, xChanged: Boolean, yChanged: Boolean): Boolean {
    if (layer !is XYChartLayer || !projectsTime(layer, xChanged, yChanged)) return false
    return layers.any { other ->
        other !== layer && other is XYChartLayer && other.data === layer.data && projectsTime(other, xChanged, yChanged)
    }
}

/** Owned only by one synchronous conversion; no snapshot history survives it. */
private class TimeCoordinateContext {
    private class Entry(val snapshot: DatasetSnapshot<XyData>, val x: Boolean, val scale: ChartScale.Time, val values: List<String>)
    private val entries = ArrayList<Entry>(1)

    fun values(snapshot: DatasetSnapshot<XyData>, x: Boolean, scale: ChartScale.Time): List<String> {
        entries.firstOrNull { it.snapshot === snapshot && it.x == x && it.scale == scale }?.let { return it.values }
        val data = snapshot.data
        val coordinates = DoubleArray(data.size) { index -> if (x) data.xAt(index) else data.yAt(index) }
        val values = coordinates.map(Double::toIsoTimestamp)
        entries.add(Entry(snapshot, x, scale, values))
        return values
    }
}

private fun areaCoordinates(data: XyData, baseline: Double, x: Boolean): DoubleArray {
    val extraPoints = if (baseline == 0.0 || data.size == 0) 0 else 2
    return DoubleArray(data.size + extraPoints) { index ->
        when {
            index < data.size -> if (x) data.xAt(index) else data.yAt(index)
            x && index == data.size -> data.xAt(data.size - 1)
            x -> data.xAt(0)
            else -> baseline
        }
    }
}

private fun Double.toIsoTimestamp(): String = Instant.fromEpochMilliseconds(toLong()).toString()

private fun ChartColor.toCss(alphaMultiplier: Float = 1f): String {
    val effectiveAlpha = (alpha.toDouble() / 255.0 * alphaMultiplier.toDouble()).coerceIn(0.0, 1.0)
    if (effectiveAlpha >= 1.0) return "#${red.hexComponent()}${green.hexComponent()}${blue.hexComponent()}"
    return "rgba($red,$green,$blue,$effectiveAlpha)"
}

private fun Int.hexComponent(): String = toString(16).padStart(2, '0')
private fun TraceValues.setCoordinates(values: DoubleArray, scale: ChartScale) {
    when (scale) {
        is ChartScale.Time -> strings = values.map(Double::toIsoTimestamp)
        else -> doubles = values
    }
}
