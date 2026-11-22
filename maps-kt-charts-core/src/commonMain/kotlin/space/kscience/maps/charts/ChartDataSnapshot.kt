package space.kscience.maps.charts

internal enum class DatasetKind { XY, GRID }

/** A typed dataset identity. Names are descriptive and need not be unique. */
public class DatasetKey<T : ChartData> internal constructor(
    internal val sourceIdentity: Any,
    public val name: String,
    internal val kind: DatasetKind,
)

/** Immutable data at a revision; replacement starts a new [generation]. */
public class DatasetSnapshot<T : ChartData> internal constructor(
    public val key: DatasetKey<T>,
    public val generation: Long,
    public val revision: Long,
    public val data: T,
)

/** One atomic publication. Dataset payloads are shared, not copied when read. */
public class ChartDataSnapshot internal constructor(
    public val revision: Long,
    public val sourceIdentity: Any,
    private val entries: Map<DatasetKey<*>, DatasetSnapshot<*>>,
) {
    internal fun entries(): Map<DatasetKey<*>, DatasetSnapshot<*>> = entries

    @Suppress("UNCHECKED_CAST")
    public operator fun <T : ChartData> get(key: DatasetKey<T>): DatasetSnapshot<T>? {
        if (key.sourceIdentity !== sourceIdentity) return null
        return entries[key] as DatasetSnapshot<T>?
    }

    public fun <T : ChartData> require(key: DatasetKey<T>): DatasetSnapshot<T> =
        get(key) ?: throw NoSuchElementException("Dataset '${key.name}' is not present in this snapshot")
}
