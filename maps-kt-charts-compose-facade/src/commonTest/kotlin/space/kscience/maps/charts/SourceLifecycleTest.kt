package space.kscience.maps.charts

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SourceLifecycleTest {
    // Distinct but equal source wrappers, with a fresh flow object on each access.
    private class ObservedSource(
        val store: ChartDataStore,
        val beforeDelivery: suspend (ChartDataSnapshot) -> Unit = {},
    ) : ChartDataSource by store {
        var starts = 0
        var cancellations = 0
        var deliveries = 0
        override val snapshots: Flow<ChartDataSnapshot>
            get() = store.snapshots.onStart { starts++ }
                .onEach { beforeDelivery(it); deliveries++ }
                .onCompletion { if (it is CancellationException) cancellations++ }

        override fun equals(other: Any?): Boolean = other is ObservedSource
        override fun hashCode(): Int = 0
    }

    @Test
    fun switchingEqualSourcesDropsAPendingOldEmission() = runComposeUiTest {
        val a = ChartDataStore()
        val b = ChartDataStore()
        val ka = a.addXy("signal", xyData(listOf(ChartPoint(1, 2), ChartPoint(3, 4))))
        val kb = b.addXy("signal", xyData(listOf(ChartPoint(100, 20), ChartPoint(300, 40))))
        val queued = CompletableDeferred<Unit>()
        val releaseOld = CompletableDeferred<Unit>()
        val releaseNew = CompletableDeferred<Unit>()
        val initialRevision = a.snapshot.revision
        val old = ObservedSource(a) {
            if (it.revision != initialRevision) {
                queued.complete(Unit)
                releaseOld.await()
            }
        }
        val new = ObservedSource(b) { releaseNew.await() }
        assertEquals(old, new)
        assertEquals(initialRevision, b.snapshot.revision)
        val config = ChartViewConfig(autoRange = ChartAutoRange.Always)
        val specA = chart { line("line", ka) }
        val specB = chart { line("line", kb) }
        val boundsB = resolveChart(specB, b.snapshot).requireResolved().effectiveBounds()
        var switched by mutableStateOf(false)
        lateinit var state: ChartState
        setContent {
            state = rememberChartState()
            ChartView(if (switched) specB else specA, if (switched) new else old, state = state, config = config)
        }
        runOnIdle {
            assertEquals(1, old.deliveries)
            a.append(ka, listOf(ChartPoint(5, 6)))
        }
        runOnIdle {
            assertTrue(queued.isCompleted)
            switched = true
        }
        runOnIdle {
            assertEquals(1, old.cancellations)
            assertEquals(1, new.starts)
            assertEquals(0, new.deliveries)
            assertTrue(state.validationErrors.isEmpty())
            assertEquals(boundsB, state.viewport)
            releaseOld.complete(Unit)
            releaseNew.complete(Unit)
        }
        runOnIdle {
            assertEquals(1, old.deliveries)
            assertEquals(1, new.deliveries)
            assertEquals(boundsB, state.viewport)
        }
    }

    @Test
    fun switchingOnlyTheSourceInstanceReplacesTheSubscription() = runComposeUiTest {
        val store = ChartDataStore()
        val data = store.addXy("signal", xyData(listOf(ChartPoint(1, 2))))
        val spec = chart { line("signal", data) }
        val first = ObservedSource(store)
        val second = ObservedSource(store)
        var source by mutableStateOf(first, referentialEqualityPolicy())
        setContent { ChartView(spec, source) }
        runOnIdle {
            assertEquals(1, first.starts)
            source = second
        }
        runOnIdle {
            assertEquals(1, first.cancellations)
            assertEquals(1, second.starts)
        }
    }

    @Test
    fun editingAndUnmountingTwoViewsDoesNotStopTheirProducer() = runComposeUiTest {
        val store = ChartDataStore()
        val data = store.addXy("signal", xyData(listOf(ChartPoint(1, 2), ChartPoint(3, 4))))
        val source = ObservedSource(store)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val feed = MutableSharedFlow<ChartPoint>(extraBufferCapacity = 1)
        val ingestion = store.bindPoints(scope, data, feed)
        val config = ChartViewConfig(autoRange = ChartAutoRange.Always)
        var spec by mutableStateOf(chart { line("line", data) })
        var showFirst by mutableStateOf(true)
        var showSecond by mutableStateOf(true)
        lateinit var secondState: ChartState
        try {
            setContent {
                Column {
                    if (showFirst) ChartView(spec, source, Modifier.size(180.dp))
                    if (showSecond) {
                        secondState = rememberChartState()
                        ChartView(spec, source, Modifier.size(180.dp), secondState, config)
                    }
                }
            }
            runOnIdle {
                assertEquals(2, source.starts)
                spec = spec.copy(title = "Signal")
            }
            runOnIdle {
                assertEquals(2, source.starts)
                assertEquals(0, source.cancellations)
                showFirst = false
            }
            runOnIdle {
                assertEquals(1, source.cancellations)
                assertTrue(feed.tryEmit(ChartPoint(40, 50)))
            }
            runOnIdle {
                assertEquals(resolveChart(spec, store.snapshot).requireResolved().effectiveBounds(), secondState.viewport)
                showSecond = false
            }
            runOnIdle {
                assertEquals(2, source.starts)
                assertEquals(2, source.cancellations)
                assertTrue(ingestion.isActive)
                assertTrue(feed.tryEmit(ChartPoint(60, 70)))
            }
            runOnIdle { assertEquals(4, store.snapshot.require(data).data.size) }
        } finally {
            scope.cancel()
        }
    }
}
