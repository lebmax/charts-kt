package space.kscience.maps.charts

internal enum class DatasetKind { XY, GRID }

public class DatasetKey<T : ChartData> internal constructor(
    internal val sourceIdentity: Any,
    public val name: String,
    internal val kind: DatasetKind = DatasetKind.XY,
)

public class DatasetSnapshot<T : ChartData> internal constructor(
    public val key: DatasetKey<T>,
    public val generation: Long,
    public val revision: Long,
    public val data: T,
)

public class ChartDataSnapshot internal constructor(
    public val revision: Long,
    public val sourceIdentity: Any,
    private val entries: Map<DatasetKey<*>, DatasetSnapshot<*>>,
) {
    internal fun entries(): Map<DatasetKey<*>, DatasetSnapshot<*>> = entries

    public operator fun <T : ChartData> get(key: DatasetKey<T>): DatasetSnapshot<T>? {
        if (key.sourceIdentity !== sourceIdentity) return null
        return entries[key]?.let { checkedDataset(it, key) }
    }

    public fun <T : ChartData> require(key: DatasetKey<T>): DatasetSnapshot<T> =
        get(key) ?: throw NoSuchElementException("Dataset '${key.name}' is not present in this snapshot")
}

@Suppress("UNCHECKED_CAST")
private fun <T : ChartData> checkedDataset(
    entry: DatasetSnapshot<*>,
    key: DatasetKey<T>,
): DatasetSnapshot<T> {
    require(entry.key === key) { "Dataset key identity mismatch" }
    return entry as DatasetSnapshot<T>
}
