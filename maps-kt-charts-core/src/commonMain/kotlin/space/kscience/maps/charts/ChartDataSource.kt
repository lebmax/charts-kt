package space.kscience.maps.charts

import kotlinx.coroutines.flow.Flow

/**
 * Read-only published data. Observation starts with the current snapshot.
 * Revisions increase within one [ChartDataSnapshot.sourceIdentity].
 * Slow collectors may skip intermediate publications.
 */
public interface ChartDataSource {
    public val snapshot: ChartDataSnapshot
    public val snapshots: Flow<ChartDataSnapshot>
}
