package space.kscience.maps.charts

/** Address of a layer before its scopes are encoded into a composed layer ID. */
public class ChartLayerOrigin(scopes: List<String>, public val localLayerId: String) {
    public val scopes: List<String> = compositionList(scopes)

    init {
        require(this.scopes.isNotEmpty() && this.scopes.all { it.isNotBlank() }) { "Layer scopes must not be blank" }
        require(localLayerId.isNotBlank()) { "Local layer ID must not be blank" }
    }

    override fun equals(other: Any?): Boolean =
        other is ChartLayerOrigin && scopes == other.scopes && localLayerId == other.localLayerId

    override fun hashCode(): Int = 31 * scopes.hashCode() + localLayerId.hashCode()
    override fun toString(): String = "ChartLayerOrigin(scopes=$scopes, localLayerId=$localLayerId)"
}

/** A reusable description and its independent source, under a stable local scope. */
public class ChartPart private constructor(
    public val scope: String,
    public val spec: ChartSpec,
    public val source: ChartDataSource,
    private val nested: ChartComposition?,
) {
    public constructor(scope: String, spec: ChartSpec, source: ChartDataSource) : this(scope, spec, source, null)

    public constructor(scope: String, composition: ChartComposition) :
        this(scope, composition.spec, composition.dataSource, composition)

    init {
        require(scope.isNotBlank()) { "Part scope must not be blank" }
    }

    internal fun nestedOrigin(layerId: String): ChartLayerOrigin? = nested?.origin(layerId)
}

/** Composed metadata; dataset bindings and their live owners remain unchanged. */
public class ChartComposition internal constructor(
    public val spec: ChartSpec,
    public val dataSource: ChartDataSource,
    origins: Map<String, ChartLayerOrigin>,
) {
    private val origins: Map<String, ChartLayerOrigin> = origins.toMap()

    public fun createController(): ChartController = ChartController(spec, dataSource)

    public fun origin(layerId: String): ChartLayerOrigin? = origins[layerId]

    public fun layerId(scope: String, localLayerId: String): String = layerId(listOf(scope), localLayerId)

    public fun layerId(scopes: List<String>, localLayerId: String): String {
        val id = composedLayerId(scopes, localLayerId)
        require(origins.containsKey(id)) { "Layer '$localLayerId' is not present in scopes $scopes" }
        return id
    }
}

/**
 * Overlays independent parts on explicitly selected destination axes and bar
 * mode. Only layer metadata is copied; keys, snapshots and payload are shared.
 * Later presentation changes belong to the created controller, not the parts.
 */
public fun composeCharts(
    parts: List<ChartPart>,
    xAxis: ChartAxis,
    yAxis: ChartAxis,
    barMode: BarMode,
    title: String? = null,
    theme: ChartTheme = ChartTheme.plotlyLight(),
    legend: ChartLegend = ChartLegend(),
): ChartComposition {
    val fixedParts = parts.toList()
    require(fixedParts.map { it.scope }.toSet().size == fixedParts.size) { "Sibling part scopes must be unique" }
    val origins = linkedMapOf<String, ChartLayerOrigin>()
    val layers = buildList {
        for (part in fixedParts) for (layer in part.spec.layers) {
            val nested = part.nestedOrigin(layer.id)
            val scopes = listOf(part.scope) + nested?.scopes.orEmpty()
            val localId = nested?.localLayerId ?: layer.id
            val origin = ChartLayerOrigin(scopes, localId)
            val id = composedLayerId(scopes, localId)
            origins[id] = origin
            add(layer.inComposition(id, layer.name ?: localId))
        }
    }
    return ChartComposition(
        ChartSpec(layers, xAxis, yAxis, title, theme, legend, barMode),
        composeChartDataSources(fixedParts.map { it.source }),
        origins,
    )
}

private fun ChartLayer.inComposition(id: String, name: String): ChartLayer = when (this) {
    is LineChartLayer -> copy(id = id, name = name)
    is ScatterChartLayer -> copy(id = id, name = name)
    is AreaChartLayer -> copy(id = id, name = name)
    is BarChartLayer -> copy(id = id, name = name)
    is HeatmapChartLayer -> copy(id = id, name = name, style = style.copy(colorScale = compositionList(style.colorScale)))
}

private fun composedLayerId(scopes: List<String>, localId: String): String = buildString {
    append("chart:")
    for (scope in scopes) {
        append(scope.length)
        append(':')
        append(scope)
    }
    append(localId.length)
    append(':')
    append(localId)
}

private fun <T> compositionList(values: List<T>): List<T> {
    val fixed = values.toList()
    return object : AbstractList<T>() {
        override val size: Int get() = fixed.size
        override fun get(index: Int): T = fixed[index]
    }
}
