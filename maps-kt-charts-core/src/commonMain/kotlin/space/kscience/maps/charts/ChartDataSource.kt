package space.kscience.maps.charts

import kotlinx.coroutines.flow.Flow

/**
 * Read-only published data. Snapshot identities are stable until an update;
 * revisions never decrease within one context identity, and the set of dataset
 * owners is fixed. Observation starts with
 * current data and belongs to the collector, not to an ingestion scope.
 */
public interface ChartDataSource {
    public val snapshot: ChartDataSnapshot
    public val snapshots: Flow<ChartDataSnapshot>
}
