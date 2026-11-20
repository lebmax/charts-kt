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

public class ChartDataSnapshot private constructor(
    public val revision: Long,
    /** Stable identity of this read context; a composite is not a dataset owner. */
    public val sourceIdentity: Any,
    private val ownedEntries: Map<DatasetKey<*>, DatasetSnapshot<*>>?,
    private val sources: Map<Any, ChartDataSnapshot>?,
) {
    internal constructor(revision: Long, sourceIdentity: Any, entries: Map<DatasetKey<*>, DatasetSnapshot<*>>) :
        this(revision, sourceIdentity, entries, null)

    internal constructor(revision: Long, sourceIdentity: Any, sources: List<ChartDataSnapshot>) :
        this(revision, sourceIdentity, null, sources.associateBy { it.sourceIdentity })

    internal fun entries(): Map<DatasetKey<*>, DatasetSnapshot<*>> =
        checkNotNull(ownedEntries) { "A composed snapshot is read-only" }

    internal fun forEachLeaf(action: (ChartDataSnapshot) -> Unit) {
        if (sources == null) action(this) else sources.values.forEach(action)
    }

    internal fun leaf(owner: Any): ChartDataSnapshot? =
        if (ownedEntries != null) takeIf { sourceIdentity === owner } else sources?.get(owner)

    public operator fun <T : ChartData> get(key: DatasetKey<T>): DatasetSnapshot<T>? {
        if (ownedEntries != null) {
            if (key.sourceIdentity !== sourceIdentity) return null
            return ownedEntries[key]?.let { checkedDataset(it, key) }
        }
        return sources?.get(key.sourceIdentity)?.get(key)
    }

    public fun <T : ChartData> require(key: DatasetKey<T>): DatasetSnapshot<T> =
        get(key) ?: throw NoSuchElementException("Dataset '${key.name}' is not present in this snapshot")
}

/** Combines immutable registries without importing datasets or changing their keys. */
public fun composeChartSnapshots(vararg snapshots: ChartDataSnapshot): ChartDataSnapshot =
    composeChartSnapshots(snapshots.asList())

public fun composeChartSnapshots(snapshots: List<ChartDataSnapshot>): ChartDataSnapshot {
    if (snapshots.size == 1) return snapshots.single()
    val leaves = flattenChartSnapshots(snapshots)
    if (leaves.size == 1) return leaves.single()
    return ChartDataSnapshot(0L, Any(), leaves)
}

internal fun flattenChartSnapshots(snapshots: List<ChartDataSnapshot>): List<ChartDataSnapshot> {
    val leaves = linkedMapOf<Any, ChartDataSnapshot>()
    snapshots.forEach { snapshot ->
        snapshot.forEachLeaf { leaf ->
            val previous = leaves[leaf.sourceIdentity]
            require(previous == null || previous === leaf) { "Conflicting snapshots for the same dataset owner" }
            leaves[leaf.sourceIdentity] = leaf
        }
    }
    return leaves.values.toList()
}

@Suppress("UNCHECKED_CAST")
private fun <T : ChartData> checkedDataset(
    entry: DatasetSnapshot<*>,
    key: DatasetKey<T>,
): DatasetSnapshot<T> {
    require(entry.key === key) { "Dataset key identity mismatch" }
    return entry as DatasetSnapshot<T>
}
