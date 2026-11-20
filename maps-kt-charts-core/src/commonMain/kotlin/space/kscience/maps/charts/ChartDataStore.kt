package space.kscience.maps.charts

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

public class ChartDataStore {
    private val sourceIdentity: Any = Any()
    private val mutableSnapshots = MutableStateFlow(
        ChartDataSnapshot(0L, sourceIdentity, emptyMap()),
    )
    private val exposedSnapshots: StateFlow<ChartDataSnapshot> = mutableSnapshots.asStateFlow()

    public val snapshots: StateFlow<ChartDataSnapshot> get() = exposedSnapshots
    public val snapshot: ChartDataSnapshot get() = mutableSnapshots.value

    public fun addXy(name: String, data: XyData): DatasetKey<XyData> =
        DatasetKey<XyData>(sourceIdentity, name, DatasetKind.XY).also { key ->
            update { putOwned(key, ownedCopy(data)) }
        }

    public fun addGrid(name: String, data: GridData): DatasetKey<GridData> =
        DatasetKey<GridData>(sourceIdentity, name, DatasetKind.GRID).also { key ->
            update { putOwned(key, ownedGridData(data)) }
        }

    public fun update(block: ChartDataTransaction.() -> Unit): Boolean {
        val transaction = ChartDataTransaction(sourceIdentity).apply(block)
        if (transaction.operations.isEmpty()) return false
        while (true) {
            val current = mutableSnapshots.value
            val nextRevision = current.revision + 1L
            val nextEntries = transaction.applyTo(current, nextRevision)
            if (nextEntries == current.entriesForComparison()) return false
            val next = ChartDataSnapshot(nextRevision, sourceIdentity, nextEntries)
            if (mutableSnapshots.compareAndSet(current, next)) return true
        }
    }

    public fun append(key: DatasetKey<XyData>, points: List<ChartPoint>, maxPoints: Int? = null): Boolean =
        update { append(key, points, maxPoints) }

    public fun <T : ChartData> replace(key: DatasetKey<T>, data: T): Boolean =
        update { replace(key, data) }

    public fun remove(key: DatasetKey<*>): Boolean = update { remove(key) }

    public fun bindPoints(
        scope: CoroutineScope,
        key: DatasetKey<XyData>,
        points: Flow<ChartPoint>,
        maxPoints: Int? = null,
    ): Job = scope.launch {
        points.collect { point -> append(key, listOf(point), maxPoints) }
    }

    public fun bindBatches(
        scope: CoroutineScope,
        key: DatasetKey<XyData>,
        points: Flow<List<ChartPoint>>,
        maxPoints: Int? = null,
    ): Job = scope.launch {
        points.collect { batch -> append(key, batch, maxPoints) }
    }
}

public class ChartDataTransaction internal constructor(
    private val sourceIdentity: Any,
) {
    internal val operations = mutableListOf<Operation>()

    public fun append(key: DatasetKey<XyData>, points: List<ChartPoint>, maxPoints: Int? = null) {
        checkKey(key)
        require(maxPoints == null || maxPoints > 0) { "Maximum point count must be positive" }
        operations += AppendOperation(key, points.toList(), maxPoints)
    }

    public fun <T : ChartData> replace(key: DatasetKey<T>, data: T) {
        checkKey(key)
        require(key.kind == data.datasetKind()) { "Dataset kind does not match key '${key.name}'" }
        operations += ReplaceOperation(key, freeze(data))
    }

    public fun remove(key: DatasetKey<*>) {
        checkKey(key)
        operations += RemoveOperation(key)
    }

    internal fun put(key: DatasetKey<*>, data: ChartData) {
        checkKey(key)
        operations += PutOperation(key, freeze(data))
    }

    internal fun putOwned(key: DatasetKey<*>, data: ChartData) {
        checkKey(key)
        operations += PutOperation(key, data)
    }

    private fun checkKey(key: DatasetKey<*>) {
        require(key.sourceIdentity === sourceIdentity) { "Dataset key belongs to another store" }
    }
}

internal sealed interface Operation
internal class AppendOperation(
    val key: DatasetKey<XyData>,
    val points: List<ChartPoint>,
    val maxPoints: Int?,
) : Operation
internal class ReplaceOperation(val key: DatasetKey<*>, val data: ChartData) : Operation
internal class PutOperation(val key: DatasetKey<*>, val data: ChartData) : Operation
internal class RemoveOperation(val key: DatasetKey<*>) : Operation

private fun freeze(data: ChartData): ChartData = when (data) {
    is XyData -> ownedCopy(data)
    is GridData -> ownedCopy(data)
    else -> error("Unsupported ChartData implementation: ${data::class}")
}

private fun ChartData.datasetKind(): DatasetKind = when (this) {
    is XyData -> DatasetKind.XY
    is GridData -> DatasetKind.GRID
    else -> error("Unsupported ChartData implementation")
}

@Suppress("UNCHECKED_CAST")
private fun datasetSnapshot(
    key: DatasetKey<*>,
    generation: Long,
    revision: Long,
    data: ChartData,
): DatasetSnapshot<*> {
    require(key.kind == data.datasetKind()) { "Dataset kind does not match key '${key.name}'" }
    return DatasetSnapshot(key as DatasetKey<ChartData>, generation, revision, data)
}

private fun ChartDataTransaction.applyTo(
    current: ChartDataSnapshot,
    revision: Long,
): Map<DatasetKey<*>, DatasetSnapshot<*>> {
    val entries = current.entriesForComparison().toMutableMap()
    val pending = mutableMapOf<DatasetKey<XyData>, MutableList<AppendOperation>>()

    // Merge a dataset's append commands before allocating its retained window.
    fun flush(key: DatasetKey<*>) {
        val appends = pending.remove(key) ?: return
        val old = requireNotNull(entries[key]) { "Dataset '${key.name}' is not present" }
        val oldData = old.data as? XyData ?: error("Dataset '${key.name}' is not XY data")
        var limit: Long? = null
        for (append in appends) {
            limit = limit?.plus(append.points.size)
            if (append.maxPoints != null) limit = minOf(limit ?: Long.MAX_VALUE, append.maxPoints.toLong())
        }
        val points = if (appends.size == 1) appends.single().points else appends.flatMap { it.points }
        val retained = ownedCopy(oldData).append(points, limit?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt())
        entries[key] = datasetSnapshot(key, old.generation, revision, retained)
    }

    for (operation in operations) {
        when (operation) {
            is AppendOperation -> {
                require(entries.containsKey(operation.key)) { "Dataset '${operation.key.name}' is not present" }
                if (operation.points.isNotEmpty()) {
                    pending.getOrPut(operation.key) { mutableListOf() }.add(operation)
                }
            }
            is ReplaceOperation -> {
                flush(operation.key)
                require(entries.containsKey(operation.key)) { "Dataset '${operation.key.name}' is not present" }
                entries[operation.key] = datasetSnapshot(operation.key, revision, revision, operation.data)
            }
            is PutOperation -> {
                flush(operation.key)
                require(!entries.containsKey(operation.key)) { "Dataset '${operation.key.name}' already exists" }
                entries[operation.key] = datasetSnapshot(operation.key, revision, revision, operation.data)
            }
            is RemoveOperation -> {
                flush(operation.key)
                entries.remove(operation.key)
            }
        }
    }
    pending.keys.toList().forEach(::flush)
    return entries
}

internal fun ChartDataSnapshot.entriesForComparison(): Map<DatasetKey<*>, DatasetSnapshot<*>> =
    entries()
