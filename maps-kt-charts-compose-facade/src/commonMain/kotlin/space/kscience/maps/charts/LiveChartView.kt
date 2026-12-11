package space.kscience.maps.charts

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier

/**
 * Displays [spec] using the current snapshot of [source] and observes it while mounted.
 * Switching sources or removing the view ends its subscription, not the producer.
 * The caller owns the description; legend actions are reported to [onLayerVisibilityChange].
 */
@Composable
public fun ChartView(
    spec: ChartSpec,
    source: ChartDataSource,
    modifier: Modifier = Modifier.fillMaxSize(),
    state: ChartState = rememberChartState(),
    config: ChartViewConfig = ChartViewConfig(),
    onLayerVisibilityChange: ((layerId: String, visible: Boolean) -> Unit)? = null,
) {
    // Replace the state cell as well as its collector before rendering a different source.
    val snapshot by key(SourceInstance(source)) {
        produceState(remember { source.snapshot }) {
            source.snapshots.collect { value = it }
        }
    }
    ChartView(spec, snapshot, modifier, state, config, onLayerVisibilityChange)
}

private class SourceInstance(private val source: ChartDataSource) {
    override fun equals(other: Any?): Boolean = other is SourceInstance && other.source === source

    // This key only distinguishes successive subscriptions at one call site.
    override fun hashCode(): Int = 0
}
