package space.kscience.maps.charts

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Per-view presentation controller. Multiple controllers can share [dataStore]. */
public class ChartStore(initialSpec: ChartSpec, public val dataStore: ChartDataStore) {
    public val controller: ChartController = ChartController(initialSpec, dataStore)
    public val spec: StateFlow<ChartSpec> get() = controller.spec

    /** A cold flow; the collecting view or binding owns its lifetime. */
    public val resolutions: Flow<ChartResolution> get() = controller.resolutions

    public fun resolve(): ChartResolution = controller.resolve()

    public fun replaceSpec(spec: ChartSpec) {
        controller.replaceSpec(spec)
    }

    /** [transform] must be pure because a concurrent change can cause a retry. */
    public fun updateSpec(transform: (ChartSpec) -> ChartSpec) {
        controller.updateSpec(transform)
    }

    public fun setLayerVisible(layerId: String, visible: Boolean): Boolean = controller.setLayerVisible(layerId, visible)
}
