package space.kscience.maps.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

@Composable
public fun ChartView(
    store: ChartStore,
    modifier: Modifier = Modifier.fillMaxSize(),
    state: ChartState = rememberChartState(),
    config: ChartViewConfig = ChartViewConfig(),
) {
    val initialResolution = remember(store) { store.resolve() }
    val resolution: ChartResolution by store.resolutions.collectAsState(initialResolution)
    ChartView(
        resolution = resolution,
        modifier = modifier,
        state = state,
        config = config,
        onLayerVisibilityChange = { layerId, visible -> store.setLayerVisible(layerId, visible) },
    )
}

@Composable
public fun ChartView(
    spec: ChartSpec,
    snapshot: ChartDataSnapshot,
    modifier: Modifier = Modifier.fillMaxSize(),
    state: ChartState = rememberChartState(),
    config: ChartViewConfig = ChartViewConfig(),
    onLayerVisibilityChange: ((layerId: String, visible: Boolean) -> Unit)? = null,
) {
    val resolution = remember(spec, snapshot) { resolveChart(spec, snapshot) }
    ChartView(resolution, modifier, state, config, onLayerVisibilityChange)
}

@Composable
public fun ChartView(
    resolution: ChartResolution,
    modifier: Modifier = Modifier.fillMaxSize(),
    state: ChartState = rememberChartState(),
    config: ChartViewConfig = ChartViewConfig(),
    onLayerVisibilityChange: ((layerId: String, visible: Boolean) -> Unit)? = null,
) {
    LaunchedEffect(resolution) { state.update(resolution) }
    val chart = (resolution as? ChartResolution.Valid)?.chart ?: run {
        Box(modifier) { BasicText((resolution as ChartResolution.Invalid).errors.joinToString("\n") { it.message }) }
        return
    }
    ChartView(chart, modifier, state, config, onLayerVisibilityChange)
}

@Composable
public fun ChartView(
    chart: ResolvedChart,
    modifier: Modifier = Modifier.fillMaxSize(),
    state: ChartState = rememberChartState(),
    config: ChartViewConfig = ChartViewConfig(),
    onLayerVisibilityChange: ((layerId: String, visible: Boolean) -> Unit)? = null,
) {
    val spec = chart.spec
    LaunchedEffect(chart) { state.update(ChartResolution.Valid(chart)) }
    val effectiveBounds = chart.effectiveBounds()
    LaunchedEffect(chart.dataRevision, spec, config.autoRange) {
        state.applyAutoRange(spec, effectiveBounds, config.autoRange)
    }
    val viewport = state.viewport?.takeIf(chart::containsViewport) ?: effectiveBounds
    val textMeasurer = rememberTextMeasurer(cacheSize = 128)
    val density = LocalDensity.current
    val decimationCache = remember { LineDecimationCache() }
    val hovered = state.hovered?.takeIf(chart::containsHit)
    val selection = state.selection.filterTo(linkedSetOf(), chart::containsHit)
    val tooltipLayout = remember(chart, viewport, hovered, config.tooltip) {
        hovered?.let { hit ->
            textMeasurer.measure(
                config.tooltip(chart, viewport, hit),
                TextStyle(color = spec.theme.text.composeColor(), fontSize = 12.sp),
            )
        }
    }

    BoxWithConstraints(modifier) {
        val canvasSize = with(density) { Size(maxWidth.toPx(), maxHeight.toPx()) }
        if (canvasSize.width <= 1f || canvasSize.height <= 1f) return@BoxWithConstraints
        val layout = remember(spec, viewport, canvasSize, density) {
            calculateChartLayout(canvasSize, spec, viewport, textMeasurer, density.density)
        }
        val currentChart = rememberUpdatedState(chart)
        val currentLayout = rememberUpdatedState(layout)
        val currentViewport = rememberUpdatedState(viewport)
        val currentConfig = rememberUpdatedState(config)
        val currentVisibilityHandler = rememberUpdatedState(onLayerVisibilityChange)

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .chartPointerInput(
                    state = state,
                    chart = { currentChart.value },
                    layout = { currentLayout.value },
                    viewport = { currentViewport.value },
                    config = { currentConfig.value },
                    density = density.density,
                    onLayerVisibilityChange = { currentVisibilityHandler.value },
                )
        ) {
            drawChart(chart, state, selection, viewport, layout, config, textMeasurer, decimationCache, hovered, tooltipLayout)
        }
    }
}

private fun ChartState.applyAutoRange(spec: ChartSpec, bounds: ChartBounds, mode: ChartAutoRange) {
    when (mode) {
        ChartAutoRange.Initial -> if (!fittedInitially) {
            viewport = bounds
            fittedInitially = true
        }
        ChartAutoRange.Always -> {
            viewport = bounds
            fittedInitially = true
        }
        ChartAutoRange.None -> if (viewport == null) {
            viewport = bounds
            fittedInitially = true
        }
        is ChartAutoRange.FollowLatest -> {
            val maximum = bounds.x.max
            val minimum = maximum - mode.window
            viewport = if (spec.xAxis.scale.contains(minimum)) {
                ChartBounds(ChartRange(minimum, maximum), bounds.y)
            } else {
                bounds
            }
            fittedInitially = true
        }
    }
}

private fun Modifier.chartPointerInput(
    state: ChartState,
    chart: () -> ResolvedChart,
    layout: () -> ChartLayout,
    viewport: () -> ChartBounds,
    config: () -> ChartViewConfig,
    density: Float,
    onLayerVisibilityChange: () -> ((String, Boolean) -> Unit)?,
): Modifier = pointerInput(state) {
    var pressPosition: Offset? = null
    var selectionStart: Offset? = null
    var dragged = false
    var additiveSelection = false
    var lastClickTime = Long.MIN_VALUE
    var lastClickPosition = Offset.Unspecified

    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull() ?: continue
            val currentChart = chart()
            val currentSpec = currentChart.spec
            val currentLayout = layout()
            val currentViewport = viewport()
            val currentConfig = config()
            val transform = ChartTransform(currentLayout.plot, currentViewport, currentSpec.xAxis.scale, currentSpec.yAxis.scale)

            if (event.type == PointerEventType.Scroll && currentConfig.zoomEnabled && currentLayout.plot.contains(change.position)) {
                val factor = exp(-change.scrollDelta.y.toDouble() * 0.12).coerceIn(0.2, 5.0)
                state.viewport = transform.zoom(factor, change.position)
                change.consume()
                continue
            }

            val pressedChanges = event.changes.filter { it.pressed }
            if (pressedChanges.size >= 2 && currentConfig.zoomEnabled) {
                pressPosition = null
                selectionStart = null
                state.selectionRectangle = null
                val currentCentroid = pressedChanges.map { it.position }.averageOffset()
                val previousCentroid = pressedChanges.map { it.previousPosition }.averageOffset()
                val currentDistance = pressedChanges.map { (it.position - currentCentroid).getDistance() }.average()
                val previousDistance = pressedChanges.map { (it.previousPosition - previousCentroid).getDistance() }.average()
                if (previousDistance > 0.0) {
                    val zoom = (currentDistance / previousDistance).coerceIn(0.5, 2.0)
                    state.viewport = transform.zoom(zoom, currentCentroid)
                    if (currentConfig.panEnabled) {
                        val updated = ChartTransform(currentLayout.plot, state.viewport!!, currentSpec.xAxis.scale, currentSpec.yAxis.scale)
                        state.viewport = updated.pan(currentCentroid - previousCentroid)
                    }
                    pressedChanges.forEach { it.consume() }
                }
                continue
            }

            when (event.type) {
                PointerEventType.Press -> if (event.buttons.isPrimaryPressed || change.type == PointerType.Touch) {
                    pressPosition = change.position
                    dragged = false
                    additiveSelection = event.keyboardModifiers.isCtrlPressed || event.keyboardModifiers.isMetaPressed
                    selectionStart = if (event.keyboardModifiers.isShiftPressed && currentConfig.selectionEnabled && currentLayout.plot.contains(change.position)) {
                        change.position
                    } else {
                        null
                    }
                }

                PointerEventType.Move -> {
                    if (pressPosition != null && (event.buttons.isPrimaryPressed || change.type == PointerType.Touch && change.pressed)) {
                        val delta = change.position - change.previousPosition
                        if ((change.position - pressPosition!!).getDistance() > 3f) dragged = true
                        if (selectionStart != null) {
                            state.selectionRectangle = Rect(selectionStart!!, change.position).normalized()
                        } else if (currentConfig.panEnabled && currentLayout.plot.contains(change.position)) {
                            state.viewport = transform.pan(delta)
                        }
                        change.consume()
                    } else {
                        state.hovered = hitTest(
                            currentChart,
                            transform,
                            change.position,
                            currentConfig.hoverDistance.value * density,
                        )
                    }
                }

                PointerEventType.Release -> {
                    if (pressPosition == null) continue
                    val releasedAt = change.position
                    val legendItem = currentLayout.legendItems.firstOrNull { it.rect.contains(releasedAt) }
                    if (!dragged && legendItem != null && currentSpec.legend.toggleVisibility) {
                        onLayerVisibilityChange()?.invoke(legendItem.layerId, !legendItem.visible)
                    } else if (state.selectionRectangle != null) {
                        val selected = selectHits(currentChart, transform, state.selectionRectangle!!)
                        state.selection = if (additiveSelection) state.selection + selected else selected
                    } else if (!dragged && currentLayout.plot.contains(releasedAt)) {
                        val isDoubleClick = !additiveSelection && change.uptimeMillis - lastClickTime <= 400 &&
                            lastClickPosition != Offset.Unspecified &&
                            (releasedAt - lastClickPosition).getDistance() <= 6f
                        if (isDoubleClick) {
                            state.viewport = currentChart.effectiveBounds()
                            state.fittedInitially = true
                        } else if (currentConfig.selectionEnabled) {
                            val hit = hitTest(
                                currentChart,
                                transform,
                                releasedAt,
                                currentConfig.hoverDistance.value * density,
                            )
                            state.selection = when {
                                hit == null && !additiveSelection -> emptySet()
                                hit == null -> state.selection
                                additiveSelection && hit in state.selection -> state.selection - hit
                                additiveSelection -> state.selection + hit
                                else -> setOf(hit)
                            }
                        }
                        if (additiveSelection) {
                            lastClickPosition = Offset.Unspecified
                        } else {
                            lastClickTime = change.uptimeMillis
                            lastClickPosition = releasedAt
                        }
                    }
                    pressPosition = null
                    selectionStart = null
                    state.selectionRectangle = null
                    dragged = false
                }
            }
        }
    }
}

private fun List<Offset>.averageOffset(): Offset = Offset(
    map { it.x }.average().toFloat(),
    map { it.y }.average().toFloat(),
)

private fun Rect.normalized(): Rect = Rect(
    min(left, right),
    min(top, bottom),
    max(left, right),
    max(top, bottom),
)

private fun calculateChartLayout(
    size: Size,
    spec: ChartSpec,
    viewport: ChartBounds,
    textMeasurer: TextMeasurer,
    density: Float,
): ChartLayout {
    val labelStyle = TextStyle(fontSize = 12.sp)
    val titleStyle = TextStyle(fontSize = 16.sp)
    val xTicks = spec.xAxis.scale.ticks(viewport.x, spec.xAxis.tickCount)
    val yTicks = spec.yAxis.scale.ticks(viewport.y, spec.yAxis.tickCount)
    val yLabelWidth = yTicks.maxOfOrNull { textMeasurer.measure(it.label, labelStyle).size.width } ?: 0
    val firstXLabelWidth = xTicks.firstOrNull()?.let { textMeasurer.measure(it.label, labelStyle).size.width } ?: 0
    val lastXLabelWidth = xTicks.lastOrNull()?.let { textMeasurer.measure(it.label, labelStyle).size.width } ?: 0
    val xLabelHeight = xTicks.maxOfOrNull { textMeasurer.measure(it.label, labelStyle).size.height } ?: 0
    val titleHeight = spec.title?.let { textMeasurer.measure(it, titleStyle).size.height + 8f * density } ?: 8f * density

    val legendItems = mutableListOf<LegendItemLayout>()
    var legendY = titleHeight
    var legendX = 8f * density
    var legendRows = 0
    if (spec.legend.visible && spec.layers.isNotEmpty()) {
        legendRows = 1
        spec.layers.forEach { layer ->
            val label = layer.name ?: layer.id
            val width = textMeasurer.measure(label, labelStyle).size.width + 38f * density
            if (legendX + width > size.width - 8f * density && legendX > 8f * density) {
                legendX = 8f * density
                legendY += 24f * density
                legendRows += 1
            }
            legendItems += LegendItemLayout(
                layerId = layer.id,
                label = label,
                color = layer.legendColor(),
                visible = layer.visible,
                rect = Rect(legendX, legendY, min(size.width - 8f * density, legendX + width), legendY + 22f * density),
            )
            legendX += width
        }
    }

    val top = titleHeight + legendRows * 24f * density + 8f * density
    val left = max(
        yLabelWidth + 18f * density + if (spec.yAxis.label != null) 22f * density else 0f,
        firstXLabelWidth / 2f + 4f * density,
    )
    val bottomGutter = xLabelHeight + 16f * density + if (spec.xAxis.label != null) 22f * density else 0f
    val right = max(12f * density, lastXLabelWidth / 2f + 4f * density)
    val plot = boundedPlotRect(
        size = size,
        leftGutter = left,
        topGutter = top,
        rightGutter = right,
        bottomGutter = bottomGutter,
    )
    return ChartLayout(plot, xTicks, yTicks, legendItems)
}

internal fun boundedPlotRect(
    size: Size,
    leftGutter: Float,
    topGutter: Float,
    rightGutter: Float,
    bottomGutter: Float,
): Rect {
    val width = size.width.coerceAtLeast(1f)
    val height = size.height.coerceAtLeast(1f)
    val left = leftGutter.coerceIn(0f, width - 1f)
    val top = topGutter.coerceIn(0f, height - 1f)
    val right = (width - rightGutter).coerceIn(left + 1f, width)
    val bottom = (height - bottomGutter).coerceIn(top + 1f, height)
    return Rect(left, top, right, bottom)
}

private fun DrawScope.drawChart(
    chart: ResolvedChart,
    state: ChartState,
    selection: Set<ChartHit>,
    viewport: ChartBounds,
    layout: ChartLayout,
    config: ChartViewConfig,
    textMeasurer: TextMeasurer,
    decimationCache: LineDecimationCache,
    hovered: ChartHit?,
    tooltipLayout: TextLayoutResult?,
) {
    val spec = chart.spec
    val transform = ChartTransform(layout.plot, viewport, spec.xAxis.scale, spec.yAxis.scale)
    drawRect(spec.theme.background.composeColor())
    drawRect(spec.theme.plotBackground.composeColor(), layout.plot.topLeft, layout.plot.size)
    drawGridAndAxes(spec, layout, transform, textMeasurer)
    clipRect(layout.plot.left, layout.plot.top, layout.plot.right, layout.plot.bottom) {
        drawLayers(chart, transform, config, decimationCache)
        drawSelection(chart, selection, transform)
    }
    drawLabelsAndLegend(spec, layout, textMeasurer)
    state.selectionRectangle?.let { rectangle ->
        drawRect(spec.theme.selection.composeColor(), rectangle.topLeft, rectangle.size)
        drawRect(spec.theme.axis.composeColor(), rectangle.topLeft, rectangle.size, style = Stroke(1.dp.toPx()))
    }
    if (hovered != null && tooltipLayout != null) {
        drawTooltip(chart, hovered, transform, tooltipLayout)
    }
}

private fun DrawScope.drawGridAndAxes(
    spec: ChartSpec,
    layout: ChartLayout,
    transform: ChartTransform,
    textMeasurer: TextMeasurer,
) {
    val labelStyle = TextStyle(color = spec.theme.text.composeColor(), fontSize = 12.sp)
    layout.xTicks.forEach { tick ->
        val x = transform.toScreenX(tick.value)
        drawLine(spec.theme.grid.composeColor(), Offset(x, layout.plot.top), Offset(x, layout.plot.bottom), 1.dp.toPx())
        val measured = textMeasurer.measure(tick.label, labelStyle)
        drawText(textMeasurer, tick.label, Offset(x - measured.size.width / 2f, layout.plot.bottom + 5.dp.toPx()), labelStyle)
    }
    layout.yTicks.forEach { tick ->
        val y = transform.toScreenY(tick.value)
        drawLine(spec.theme.grid.composeColor(), Offset(layout.plot.left, y), Offset(layout.plot.right, y), 1.dp.toPx())
        val measured = textMeasurer.measure(tick.label, labelStyle)
        drawText(textMeasurer, tick.label, Offset(layout.plot.left - measured.size.width - 7.dp.toPx(), y - measured.size.height / 2f), labelStyle)
    }
    drawLine(spec.theme.axis.composeColor(), layout.plot.bottomLeft, layout.plot.bottomRight, 1.5.dp.toPx())
    drawLine(spec.theme.axis.composeColor(), layout.plot.topLeft, layout.plot.bottomLeft, 1.5.dp.toPx())
}

private fun DrawScope.drawLabelsAndLegend(spec: ChartSpec, layout: ChartLayout, textMeasurer: TextMeasurer) {
    val labelStyle = TextStyle(color = spec.theme.text.composeColor(), fontSize = 12.sp)
    val titleStyle = TextStyle(color = spec.theme.text.composeColor(), fontSize = 16.sp)
    spec.title?.let { title ->
        val measured = textMeasurer.measure(title, titleStyle)
        drawText(textMeasurer, title, Offset((size.width - measured.size.width) / 2f, 4.dp.toPx()), titleStyle)
    }
    spec.xAxis.label?.let { label ->
        val measured = textMeasurer.measure(label, labelStyle)
        drawText(textMeasurer, label, Offset(layout.plot.center.x - measured.size.width / 2f, size.height - measured.size.height - 3.dp.toPx()), labelStyle)
    }
    spec.yAxis.label?.let { label ->
        val measured = textMeasurer.measure(label, labelStyle)
        rotate(-90f, Offset(8.dp.toPx(), layout.plot.center.y)) {
            drawText(textMeasurer, label, Offset(8.dp.toPx() - measured.size.width / 2f, layout.plot.center.y - measured.size.height / 2f), labelStyle)
        }
    }
    layout.legendItems.forEach { item ->
        val alpha = if (item.visible) 1f else 0.35f
        drawLine(
            item.color.composeColor(),
            Offset(item.rect.left + 5.dp.toPx(), item.rect.center.y),
            Offset(item.rect.left + 20.dp.toPx(), item.rect.center.y),
            3.dp.toPx(),
            alpha = alpha,
        )
        drawText(
            textMeasurer,
            item.label,
            Offset(item.rect.left + 25.dp.toPx(), item.rect.top + 2.dp.toPx()),
            labelStyle.copy(color = spec.theme.text.composeColor().copy(alpha = alpha)),
        )
    }
}

private fun DrawScope.drawLayers(
    chart: ResolvedChart,
    transform: ChartTransform,
    config: ChartViewConfig,
    cache: LineDecimationCache,
) {
    val barGeometry = computeBarGeometry(chart, transform)
    val spec = chart.spec
    spec.layers.filter { it.visible }.forEach { layer ->
        when (layer) {
            is LineChartLayer -> drawLineLayer(chart, layer, transform, config, cache)
            is ScatterChartLayer -> drawScatterLayer(chart, layer, transform)
            is AreaChartLayer -> drawAreaLayer(chart, layer, transform, config, cache)
            is BarChartLayer -> barGeometry.filter { it.layer.id == layer.id }.forEach(::drawBar)
            is HeatmapChartLayer -> drawHeatmapLayer(chart, layer, transform)
        }
    }
}

private fun DrawScope.drawLineLayer(
    chart: ResolvedChart,
    layer: LineChartLayer,
    transform: ChartTransform,
    config: ChartViewConfig,
    cache: LineDecimationCache,
) {
    val points = renderPoints(chart, layer, transform, config, cache)
    if (points.size < 2) return
    val data = chart.xy(layer)
    val path = Path().apply {
        points.forEachIndexed { index, pointIndex ->
            val offset = transform.toScreen(data.points[pointIndex])
            if (index == 0) moveTo(offset.x, offset.y) else lineTo(offset.x, offset.y)
        }
    }
    drawPath(path, layer.style.color.composeColor(), layer.style.alpha, style = Stroke(layer.style.strokeWidth.value.dp.toPx()))
}

private fun DrawScope.drawScatterLayer(chart: ResolvedChart, layer: ScatterChartLayer, transform: ChartTransform) {
    val data = chart.xy(layer)
    for (index in 0 until data.size) {
        drawCircle(layer.style.color.composeColor(), layer.style.radius.value.dp.toPx(), transform.toScreen(data.points[index]), layer.style.alpha)
    }
}

private fun DrawScope.drawAreaLayer(
    chart: ResolvedChart,
    layer: AreaChartLayer,
    transform: ChartTransform,
    config: ChartViewConfig,
    cache: LineDecimationCache,
) {
    val points = renderPoints(chart, layer, transform, config, cache)
    if (points.size < 2) return
    val data = chart.xy(layer)
    val path = Path().apply {
        val first = transform.toScreen(data.points[points.first()])
        moveTo(first.x, transform.toScreenY(layer.baseline))
        lineTo(first.x, first.y)
        for (positionIndex in 1 until points.size) {
            val pointIndex = points[positionIndex]
            val offset = transform.toScreen(data.points[pointIndex])
            lineTo(offset.x, offset.y)
        }
        val last = transform.toScreen(data.points[points.last()])
        lineTo(last.x, transform.toScreenY(layer.baseline))
        close()
    }
    drawPath(path, layer.style.fillColor.composeColor(), alpha = layer.style.fillAlpha)
    val linePath = Path().apply {
        points.forEachIndexed { index, pointIndex ->
            val offset = transform.toScreen(data.points[pointIndex])
            if (index == 0) moveTo(offset.x, offset.y) else lineTo(offset.x, offset.y)
        }
    }
    drawPath(linePath, layer.style.line.color.composeColor(), layer.style.line.alpha, style = Stroke(layer.style.line.strokeWidth.value.dp.toPx()))
}

private fun DrawScope.renderPoints(
    chart: ResolvedChart,
    layer: XYChartLayer,
    transform: ChartTransform,
    config: ChartViewConfig,
    cache: LineDecimationCache,
): List<Int> = if (config.decimationEnabled && chart.xy(layer).size > transform.plot.width * 2) {
    cache.get(chart, layer, transform.viewport.x, chart.spec.xAxis.scale, transform.plot.width.toInt().coerceAtLeast(1))
} else {
    indexRange(chart.xy(layer).size)
}

private fun DrawScope.drawBar(geometry: BarGeometry) {
    drawRect(
        geometry.layer.style.color.composeColor(),
        geometry.rect.topLeft,
        geometry.rect.size,
        alpha = geometry.layer.style.alpha,
    )
    if (geometry.layer.style.strokeWidth.value > 0f) {
        drawRect(
            geometry.layer.style.strokeColor.composeColor(),
            geometry.rect.topLeft,
            geometry.rect.size,
            style = Stroke(geometry.layer.style.strokeWidth.value.dp.toPx()),
        )
    }
}

private fun DrawScope.drawHeatmapLayer(chart: ResolvedChart, layer: HeatmapChartLayer, transform: ChartTransform) {
    val data = chart.grid(layer)
    val xEdges = heatmapEdges(data.x)
    val yEdges = heatmapEdges(data.y)
    val range = data.valueRange
    data.y.indices.forEach { row ->
        data.x.indices.forEach { column ->
            val rect = dataRect(transform, xEdges[column], xEdges[column + 1], yEdges[row], yEdges[row + 1])
            val color = colorForValue(data.z[row][column], range, layer.style.colorScale, layer.style.missingColor)
            drawRect(color.composeColor(), rect.topLeft, rect.size)
        }
    }
}

private fun DrawScope.drawSelection(chart: ResolvedChart, selection: Set<ChartHit>, transform: ChartTransform) {
    val color = chart.spec.theme.axis.composeColor()
    selection.forEach { hit ->
        when (hit) {
            is ChartHit.Point -> {
                val layer = chart.spec.layers.filterIsInstance<XYChartLayer>().firstOrNull { it.id == hit.layerId } ?: return@forEach
                val data = chart.xy(layer)
                val index = data.indexOfSample(hit.sampleId)
                if (index >= 0) drawCircle(color, 7.dp.toPx(), transform.toScreen(data.points[index]), style = Stroke(2.dp.toPx()))
            }
            is ChartHit.Bar -> {
                val geometry = computeBarGeometry(chart, transform).firstOrNull {
                    it.layer.id == hit.layerId && chart.xy(it.layer).sampleIdAt(it.pointIndex) == hit.sampleId
                }
                geometry?.let { drawRect(color, it.rect.topLeft, it.rect.size, style = Stroke(2.dp.toPx())) }
            }
            is ChartHit.Cell -> {
                val layer = chart.spec.requireLayer(hit.layerId) as? HeatmapChartLayer ?: return@forEach
                val data = chart.grid(layer)
                val xEdges = heatmapEdges(data.x)
                val yEdges = heatmapEdges(data.y)
                val rect = dataRect(transform, xEdges[hit.column], xEdges[hit.column + 1], yEdges[hit.row], yEdges[hit.row + 1])
                drawRect(color, rect.topLeft, rect.size, style = Stroke(2.dp.toPx()))
            }
        }
    }
}

private fun DrawScope.drawTooltip(
    chart: ResolvedChart,
    hit: ChartHit,
    transform: ChartTransform,
    measured: TextLayoutResult,
) {
    val spec = chart.spec
    val anchor = when (hit) {
        is ChartHit.Point, is ChartHit.Bar -> {
            val layer = spec.layers.filterIsInstance<XYChartLayer>().first { it.id == hit.layerId }
            val data = chart.xy(layer)
            val id = if (hit is ChartHit.Point) hit.sampleId else (hit as ChartHit.Bar).sampleId
            val index = data.indexOfSample(id)
            transform.toScreen(data.points[index])
        }
        is ChartHit.Cell -> {
            val layer = spec.layers.filterIsInstance<HeatmapChartLayer>().first { it.id == hit.layerId }
            val data = chart.grid(layer)
            transform.toScreen(ChartPoint(data.x[hit.column], data.y[hit.row]))
        }
    }
    val width = measured.size.width + 16.dp.toPx()
    val height = measured.size.height + 10.dp.toPx()
    val left = (anchor.x + 12.dp.toPx()).coerceAtMost(size.width - width - 2.dp.toPx()).coerceAtLeast(2.dp.toPx())
    val top = (anchor.y - height - 8.dp.toPx()).coerceAtLeast(2.dp.toPx())
    drawRoundRect(Color(0xF5FFFFFF), Offset(left, top), Size(width, height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
    drawRoundRect(spec.theme.grid.composeColor(), Offset(left, top), Size(width, height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()), style = Stroke(1.dp.toPx()))
    drawText(measured, topLeft = Offset(left + 8.dp.toPx(), top + 5.dp.toPx()))
}

private fun ChartLayer.legendColor(): ChartColor = when (this) {
    is LineChartLayer -> style.color
    is ScatterChartLayer -> style.color
    is AreaChartLayer -> style.fillColor
    is BarChartLayer -> style.color
    is HeatmapChartLayer -> style.colorScale.last().color
}

internal fun ChartColor.composeColor(): Color = Color(argb.toLong())
