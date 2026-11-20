package space.kscience.maps.charts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect

public sealed interface ChartAutoRange {
    public data object Initial : ChartAutoRange
    public data object Always : ChartAutoRange
    public data object None : ChartAutoRange

    public data class FollowLatest(public val window: Double) : ChartAutoRange {
        init { require(window.isFinite() && window > 0.0) { "Follow window must be finite and positive" } }
    }
}

/** A hit is anchored to its source sample, never to a transient point index. */
public sealed interface ChartHit {
    public val layerId: String

    public data class Point(override val layerId: String, public val data: DatasetKey<XyData>, public val generation: Long, public val sampleId: Long) : ChartHit
    public data class Bar(override val layerId: String, public val data: DatasetKey<XyData>, public val generation: Long, public val sampleId: Long) : ChartHit
    public data class Cell(override val layerId: String, public val data: DatasetKey<GridData>, public val generation: Long, public val row: Int, public val column: Int) : ChartHit
}

public data class ChartViewConfig(
    public val autoRange: ChartAutoRange = ChartAutoRange.Initial,
    public val panEnabled: Boolean = true,
    public val zoomEnabled: Boolean = true,
    public val selectionEnabled: Boolean = true,
    public val decimationEnabled: Boolean = true,
    public val hoverDistance: ChartLength = ChartLength(12f),
    public val tooltip: (ResolvedChart, ChartBounds, ChartHit) -> String = ::defaultChartTooltip,
)

@Stable
public class ChartState internal constructor(initialViewport: ChartBounds?) {
    public var viewport: ChartBounds? by mutableStateOf(initialViewport)
        internal set
    public var hovered: ChartHit? by mutableStateOf(null)
        internal set
    public var selection: Set<ChartHit> by mutableStateOf(emptySet())
        internal set
    public var validationErrors: List<ChartDiagnostic> by mutableStateOf(emptyList())
        internal set
    internal var selectionRectangle: Rect? by mutableStateOf(null)
    internal var fittedInitially: Boolean = initialViewport != null

    public fun resetView() {
        viewport = null
        fittedInitially = false
        hovered = null
        selectionRectangle = null
    }

    public fun clearSelection() { selection = emptySet() }

    internal fun update(resolution: ChartResolution) {
        validationErrors = (resolution as? ChartResolution.Invalid)?.errors.orEmpty()
        val resolved = (resolution as? ChartResolution.Valid)?.chart ?: run {
            hovered = null
            selection = emptySet()
            return
        }
        if (viewport?.let { !resolved.containsViewport(it) } == true) {
            viewport = null
            fittedInitially = false
        }
        hovered = hovered?.takeIf(resolved::containsHit)
        if (!selection.all(resolved::containsHit)) selection = selection.filterTo(linkedSetOf(), resolved::containsHit)
    }
}

internal fun ResolvedChart.containsViewport(viewport: ChartBounds): Boolean =
    spec.xAxis.scale.contains(viewport.x.min) && spec.xAxis.scale.contains(viewport.x.max) &&
        spec.yAxis.scale.contains(viewport.y.min) && spec.yAxis.scale.contains(viewport.y.max)

internal fun ResolvedChart.containsHit(hit: ChartHit): Boolean = when (hit) {
    is ChartHit.Point -> xyHitExists(hit.layerId, hit.data, hit.generation, hit.sampleId)
    is ChartHit.Bar -> xyHitExists(hit.layerId, hit.data, hit.generation, hit.sampleId)
    is ChartHit.Cell -> {
        val layer = spec.layers.firstOrNull { it is HeatmapChartLayer && it.id == hit.layerId && it.visible } as? HeatmapChartLayer
        layer != null && layer.data === hit.data && gridSnapshot(layer).generation == hit.generation && hit.row in grid(layer).y.indices && hit.column in grid(layer).x.indices
    }
}

private fun ResolvedChart.xyHitExists(layerId: String, key: DatasetKey<XyData>, generation: Long, sampleId: Long): Boolean {
    val layer = spec.layers.firstOrNull { it is XYChartLayer && it.id == layerId && it.visible } as? XYChartLayer ?: return false
    if (layer.data !== key) return false
    val snapshot = xySnapshot(layer)
    return snapshot.generation == generation && snapshot.data.indexOfSample(sampleId) >= 0
}

@Composable
public fun rememberChartState(initialViewport: ChartBounds? = null): ChartState = remember(initialViewport) { ChartState(initialViewport) }

public fun defaultChartTooltip(chart: ResolvedChart, viewport: ChartBounds, hit: ChartHit): String {
    fun x(value: Double): String = chart.spec.xAxis.scale.format(value, viewport.x)
    fun y(value: Double): String = chart.spec.yAxis.scale.format(value, viewport.y)
    return when (hit) {
        is ChartHit.Point, is ChartHit.Bar -> {
            val layer = chart.spec.layers.filterIsInstance<XYChartLayer>().first { it.id == hit.layerId }
            val data = chart.xy(layer)
            val sampleId = when (hit) { is ChartHit.Point -> hit.sampleId; is ChartHit.Bar -> hit.sampleId; else -> error("unreachable") }
            val index = data.indexOfSample(sampleId)
            "${hit.layerId}: ${x(data.xAt(index))}, ${y(data.yAt(index))}"
        }
        is ChartHit.Cell -> {
            val layer = chart.spec.layers.filterIsInstance<HeatmapChartLayer>().first { it.id == hit.layerId }
            val data = chart.grid(layer)
            "${hit.layerId}: ${x(data.x[hit.column])}, ${y(data.y[hit.row])} = ${data.z[hit.row][hit.column]?.formatChartNumber() ?: "N/A"}"
        }
    }
}
