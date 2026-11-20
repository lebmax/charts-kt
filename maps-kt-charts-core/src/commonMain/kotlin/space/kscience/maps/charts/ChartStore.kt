package space.kscience.maps.charts

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine

/** Per-view presentation controller. Multiple controllers can share [dataStore]. */
public class ChartStore(initialSpec: ChartSpec, public val dataStore: ChartDataStore) {
    private val mutableSpec = MutableStateFlow(initialSpec)
    public val spec: StateFlow<ChartSpec> = mutableSpec.asStateFlow()

    /** A cold flow; the collecting view or binding owns its lifetime. */
    public val resolutions: Flow<ChartResolution> = combine(spec, dataStore.snapshots, ::resolveChart)

    public fun resolve(): ChartResolution = resolveChart(spec.value, dataStore.snapshot)

    public fun replaceSpec(spec: ChartSpec) {
        updateSpec { spec }
    }

    /** [transform] must be pure because a concurrent change can cause a retry. */
    public fun updateSpec(transform: (ChartSpec) -> ChartSpec) {
        while (true) {
            val current = mutableSpec.value
            val updated = transform(current)
            resolveChart(updated, dataStore.snapshot).requireResolved()
            if (mutableSpec.compareAndSet(current, updated)) return
        }
    }

    public fun setLayerVisible(layerId: String, visible: Boolean): Boolean {
        if (!spec.value.hasLayer(layerId)) return false
        updateSpec { current -> current.withLayer(layerId) { it.withVisibility(visible) } }
        return true
    }
}
