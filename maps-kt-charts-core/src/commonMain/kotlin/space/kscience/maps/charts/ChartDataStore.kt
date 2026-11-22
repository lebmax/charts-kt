package space.kscience.maps.charts

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Owns immutable datasets and publishes atomic, versioned updates. */
public class ChartDataStore : ChartDataSource {
    private val sourceIdentity: Any = Any()
    private val mutableSnapshots = MutableStateFlow(ChartDataSnapshot(0L, sourceIdentity, emptyMap()))
    private val exposedSnapshots = mutableSnapshots.asStateFlow()

    override val snapshots: StateFlow<ChartDataSnapshot> get() = exposedSnapshots
    override val snapshot: ChartDataSnapshot get() = mutableSnapshots.value

    public fun addXy(name: String, data: XyData): DatasetKey<XyData> =
        DatasetKey<XyData>(sourceIdentity, name, DatasetKind.XY).also { key ->
            publish(listOf(DataOperation.Add(key, ownedCopy(data))))
        }

    public fun addGrid(name: String, data: GridData): DatasetKey<GridData> =
        DatasetKey<GridData>(sourceIdentity, name, DatasetKind.GRID).also { key ->
            publish(listOf(DataOperation.Add(key, ownedCopy(data))))
        }

    /**
     * Records [block] once, then commits all operations together.
     * If recording or validation fails, no snapshot is published.
     */
    public fun update(block: ChartDataTransaction.() -> Unit): Boolean {
        val transaction = ChartDataTransaction(sourceIdentity).apply(block)
        return publish(transaction.operations.toList())
    }

    public fun append(key: DatasetKey<XyData>, points: List<ChartPoint>, maxPoints: Int? = null): Boolean =
        update { append(key, points, maxPoints) }

    public fun <T : ChartData> replace(key: DatasetKey<T>, data: T): Boolean =
        update { replace(key, data) }

    public fun remove(key: DatasetKey<*>): Boolean = update { remove(key) }

    private fun publish(operations: List<DataOperation>): Boolean {
        if (operations.isEmpty()) return false
        while (true) {
            val current = mutableSnapshots.value
            check(current.revision < Long.MAX_VALUE) { "Snapshot revision exhausted" }
            val revision = current.revision + 1L
            val entries = current.entries().toMutableMap()
            for (operation in operations) {
                when (operation) {
                    is DataOperation.Add -> {
                        check(operation.key !in entries) { "Dataset is already registered" }
                        entries[operation.key] = datasetSnapshot(operation.key, revision, revision, operation.data)
                    }
                    is DataOperation.Append -> {
                        val previous = requireNotNull(entries[operation.key]) {
                            "Dataset '${operation.key.name}' is not present"
                        }
                        if (operation.points.isNotEmpty()) {
                            val data = appendXyData(previous.data as XyData, operation.points, operation.maxPoints)
                            entries[operation.key] = datasetSnapshot(operation.key, previous.generation, revision, data)
                        }
                    }
                    is DataOperation.Replace -> {
                        require(operation.key in entries) { "Dataset '${operation.key.name}' is not present" }
                        entries[operation.key] = datasetSnapshot(operation.key, revision, revision, operation.data)
                    }
                    is DataOperation.Remove -> entries.remove(operation.key)
                }
            }
            if (entries == current.entries()) return false
            val next = ChartDataSnapshot(revision, sourceIdentity, entries)
            if (mutableSnapshots.compareAndSet(current, next)) return true
        }
    }
}

/** A batch of commands recorded before publication. Captured inputs are owned copies. */
public class ChartDataTransaction internal constructor(private val sourceIdentity: Any) {
    internal val operations = mutableListOf<DataOperation>()

    public fun append(key: DatasetKey<XyData>, points: List<ChartPoint>, maxPoints: Int? = null) {
        checkKey(key)
        require(maxPoints == null || maxPoints > 0) { "Maximum point count must be positive" }
        operations += DataOperation.Append(key, points.toList(), maxPoints)
    }

    public fun <T : ChartData> replace(key: DatasetKey<T>, data: T) {
        checkKey(key)
        require(key.kind == data.kind()) { "Dataset kind does not match key '${key.name}'" }
        val owned = when (data) {
            is XyData -> ownedCopy(data)
            is GridData -> ownedCopy(data)
            else -> error("Unsupported chart data")
        }
        operations += DataOperation.Replace(key, owned)
    }

    public fun remove(key: DatasetKey<*>) {
        checkKey(key)
        operations += DataOperation.Remove(key)
    }

    private fun checkKey(key: DatasetKey<*>) {
        require(key.sourceIdentity === sourceIdentity) { "Dataset key belongs to another store" }
    }
}

internal sealed interface DataOperation {
    class Add(val key: DatasetKey<*>, val data: ChartData) : DataOperation
    class Append(val key: DatasetKey<XyData>, val points: List<ChartPoint>, val maxPoints: Int?) : DataOperation
    class Replace(val key: DatasetKey<*>, val data: ChartData) : DataOperation
    class Remove(val key: DatasetKey<*>) : DataOperation
}

private fun ChartData.kind(): DatasetKind = when (this) {
    is XyData -> DatasetKind.XY
    is GridData -> DatasetKind.GRID
    else -> error("Unsupported chart data")
}

@Suppress("UNCHECKED_CAST")
private fun datasetSnapshot(
    key: DatasetKey<*>,
    generation: Long,
    revision: Long,
    data: ChartData,
): DatasetSnapshot<*> = DatasetSnapshot(key as DatasetKey<ChartData>, generation, revision, data)
