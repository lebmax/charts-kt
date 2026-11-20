package space.kscience.maps.charts

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf

/** A fixed immutable snapshot exposed through the read-only source contract. */
public fun ChartDataSnapshot.asChartDataSource(): ChartDataSource = object : ChartDataSource {
    override val snapshot: ChartDataSnapshot = this@asChartDataSource
    override val snapshots: Flow<ChartDataSnapshot> = flowOf(snapshot)
}

/**
 * Observes independent sources without importing their datasets. Transactions
 * remain atomic within a source, not across sources. Duplicate source instances
 * are observed once; different providers for the same owner are ambiguous.
 */
public fun composeChartDataSources(vararg sources: ChartDataSource): ChartDataSource =
    composeChartDataSources(sources.asList())

public fun composeChartDataSources(sources: List<ChartDataSource>): ChartDataSource {
    if (sources.size == 1) return sources.single()
    val unique = linkedMapOf<Any, ChartDataSource>()
    val providers = mutableMapOf<Any, ChartDataSource>()
    fun add(source: ChartDataSource) {
        if (source is CompositeChartDataSource) {
            source.sources.forEach(::add)
        } else {
            val snapshot = source.snapshot
            val previous = unique[snapshot.sourceIdentity]
            require(previous == null || previous === source) { "Different sources provide the same context owner" }
            snapshot.forEachLeaf { leaf ->
                val provider = providers[leaf.sourceIdentity]
                require(provider == null || provider === source) { "Different sources provide the same dataset owner" }
                providers[leaf.sourceIdentity] = source
            }
            unique[snapshot.sourceIdentity] = source
        }
    }
    sources.forEach(::add)
    return when (unique.size) {
        0 -> composeChartSnapshots().asChartDataSource()
        1 -> unique.values.single()
        else -> CompositeChartDataSource(unique.values.toList())
    }
}

internal class CompositeChartDataSource(internal val sources: List<ChartDataSource>) : ChartDataSource {
    private class Capture(val inputs: List<ChartDataSnapshot>, val snapshot: ChartDataSnapshot)

    private val identity: Any = Any()
    private val current = MutableStateFlow(sources.map { it.snapshot }.let { inputs ->
        Capture(inputs, ChartDataSnapshot(0L, identity, flattenChartSnapshots(inputs)))
    })
    private val owners = current.value.inputs.map { it.sourceIdentity }
    private val leafOwners = buildSet { current.value.snapshot.forEachLeaf { add(it.sourceIdentity) } }

    override val snapshot: ChartDataSnapshot
        get() {
            while (true) {
                val previous = current.value
                var inputs: MutableList<ChartDataSnapshot>? = null
                for (index in sources.indices) {
                    val next = sources[index].snapshot
                    require(next.sourceIdentity === owners[index]) { "A chart source changed its context identity" }
                    if (inputs != null) {
                        inputs.add(next)
                    } else if (next !== previous.inputs[index]) {
                        inputs = ArrayList<ChartDataSnapshot>(sources.size).apply {
                            for (prefix in 0 until index) add(previous.inputs[prefix])
                            add(next)
                        }
                    }
                }
                val changedInputs = inputs ?: return previous.snapshot
                val leaves = flattenChartSnapshots(changedInputs)
                require(leaves.size == leafOwners.size && leaves.all { it.sourceIdentity in leafOwners }) {
                    "A chart source changed its dataset owners"
                }
                // A slower concurrent capture must not replace a newer source vector.
                if (leaves.any { it.revision < previous.snapshot.leaf(it.sourceIdentity)!!.revision }) continue
                if (leaves.all { it === previous.snapshot.leaf(it.sourceIdentity) }) return previous.snapshot
                check(previous.snapshot.revision < Long.MAX_VALUE) { "Composite revision range exhausted" }
                val next = Capture(changedInputs, ChartDataSnapshot(previous.snapshot.revision + 1L, identity, leaves))
                if (current.compareAndSet(previous, next)) return next.snapshot
            }
        }

    /** No ingestion job is owned here; each collector observes the live sources. */
    override val snapshots: Flow<ChartDataSnapshot> = combine(sources.map { it.snapshots }) { snapshot }
        .distinctUntilChanged()
}
