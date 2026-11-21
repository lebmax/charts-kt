package space.kscience.maps.charts.plotly

import java.lang.ref.Reference
import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import space.kscience.maps.charts.*
import space.kscience.maps.charts.benchmarks.ChartBenchmark
import kotlin.time.Instant

class LifecycleHypothesesPipelinePerformanceTest {
    @Test
    fun closedBindingsReleaseControllersAndSupersededPayloads() = verifyReleased(time = false)

    @Test
    fun closedTimeBindingsReleaseControllersAndSupersededPayloads() = verifyReleased(time = true)

    private fun verifyReleased(time: Boolean) {
        if (!ChartBenchmark.enabled) return

        val fixture = completedLifecycleFixture(time)
        val heapBefore = usedHeapBytes()
        for (attempt in 0 until MAX_GC_RETRIES) {
            if (fixture.weakReferences.all { it.get() == null }) break
            System.gc()
            System.runFinalization()
            Thread.sleep(GC_RETRY_DELAY_MILLIS)
        }
        val cleared = fixture.weakReferences.count { it.get() == null }
        // Heap usage is a diagnostic only, not a retained-size or timing measurement.
        val heapAfter = usedHeapBytes()
        println(
            "CHART_LIFECYCLE,cycles=$LIFECYCLE_CYCLES,cleared=$cleared," +
                "heapBefore=$heapBefore,heapAfter=$heapAfter,time=$time",
        )
        assertEquals(
            fixture.weakReferences.size,
            cleared,
            "Each closed controller, binding, and superseded payload should be collectible",
        )

        Reference.reachabilityFence(fixture.storeA)
        Reference.reachabilityFence(fixture.storeB)
        Reference.reachabilityFence(fixture.source)
        Reference.reachabilityFence(fixture.snapshotA)
        Reference.reachabilityFence(fixture.snapshotB)
        Reference.reachabilityFence(fixture.payloadA)
        Reference.reachabilityFence(fixture.payloadB)
        Reference.reachabilityFence(fixture)
    }

    private fun completedLifecycleFixture(time: Boolean): LifecycleFixture = runBlocking { runLifecycleCycles(time) }

    private suspend fun runLifecycleCycles(time: Boolean): LifecycleFixture {
        val storeA = ChartDataStore()
        val storeB = ChartDataStore()
        val keyA = storeA.addXy("a", xyData(listOf(INITIAL_SAMPLE_A)))
        val keyB = storeB.addXy("b", xyData(listOf(SAMPLE_B)))
        val source = composeChartDataSources(storeA, storeB)
        val spec = chart {
            if (time) xAxis = ChartAxis(scale = ChartScale.Time())
            line("a", keyA)
            line("b", keyB)
            if (time) area("area-a", keyA, baseline = 1.0)
        }
        val snapshotB = storeB.snapshot
        val payloadB = snapshotB.require(keyB).data
        val weakReferences = ArrayList<WeakReference<Any>>(LIFECYCLE_CYCLES * REFERENCES_PER_CYCLE)

        repeat(LIFECYCLE_CYCLES) { cycle ->
            weakReferences += runLifecycleCycle(
                storeA = storeA,
                storeB = storeB,
                source = source,
                spec = spec,
                keyA = keyA,
                keyB = keyB,
                snapshotB = snapshotB,
                payloadB = payloadB,
                cycle = cycle,
                time = time,
            )
        }

        val snapshotA = storeA.snapshot
        val payloadA = snapshotA.require(keyA).data
        assertEquals(LIFECYCLE_CYCLES + 1L, snapshotA.revision)
        assertEquals(LIFECYCLE_CYCLES.toLong(), payloadA.sampleIdAt(payloadA.size - 1))
        assertEquals(lifecycleSample(LIFECYCLE_CYCLES - 1), payloadA.points.last())
        assertSame(snapshotB, storeB.snapshot)
        assertSame(payloadB, storeB.snapshot.require(keyB).data)

        return LifecycleFixture(
            weakReferences = weakReferences,
            storeA = storeA,
            storeB = storeB,
            source = source,
            snapshotA = snapshotA,
            snapshotB = snapshotB,
            payloadA = payloadA,
            payloadB = payloadB,
        )
    }

    private suspend fun runLifecycleCycle(
        storeA: ChartDataStore,
        storeB: ChartDataStore,
        source: ChartDataSource,
        spec: ChartSpec,
        keyA: DatasetKey<XyData>,
        keyB: DatasetKey<XyData>,
        snapshotB: ChartDataSnapshot,
        payloadB: XyData,
        cycle: Int,
        time: Boolean,
    ): List<WeakReference<Any>> {
        val oldSnapshotA = storeA.snapshot
        val oldPayloadA = oldSnapshotA.require(keyA).data
        val oldLastSample = if (cycle == 0) INITIAL_SAMPLE_A else lifecycleSample(cycle - 1)
        val oldDataRevision = oldSnapshotA.revision
        val sourceRevision = source.snapshot.revision
        val nextSample = lifecycleSample(cycle)

        assertEquals(oldLastSample, oldPayloadA.points.last())
        assertEquals(cycle.toLong(), oldPayloadA.sampleIdAt(oldPayloadA.size - 1))
        assertSame(snapshotB, storeB.snapshot)

        val scopeJob = Job(currentCoroutineContext()[Job])
        val scope = CoroutineScope(currentCoroutineContext() + scopeJob)
        val controller = ChartController(spec, source)
        val binding = controller.bindPlotly(scope)
        val references = listOf(
            WeakReference<Any>(controller),
            WeakReference<Any>(binding),
            WeakReference<Any>(oldPayloadA),
        )

        try {
            storeA.append(keyA, listOf(nextSample))
            val currentSnapshotA = storeA.snapshot
            val currentPayloadA = currentSnapshotA.require(keyA).data
            val nextSourceRevision = source.snapshot.revision

            assertEquals(oldDataRevision + 1L, currentSnapshotA.revision)
            assertEquals(sourceRevision + 1L, nextSourceRevision)
            withTimeout(APPLY_TIMEOUT_MILLIS) {
                while (binding.appliedDataRevision.value != nextSourceRevision) yield()
            }

            assertEquals(nextSourceRevision, binding.appliedDataRevision.value)
            assertEquals(nextSample, currentPayloadA.points.last())
            assertEquals((cycle + 1).toLong(), currentPayloadA.sampleIdAt(currentPayloadA.size - 1))
            if (time) {
                assertEquals(Instant.fromEpochMilliseconds(nextSample.x.toLong()).toString(), binding.plot.data[0].x.strings.last())
            } else assertEquals(nextSample.x, binding.plot.data[0].x.doubles.last())
            assertEquals(nextSample.y, binding.plot.data[0].y.doubles.last())

            assertSame(snapshotB, storeB.snapshot)
            assertSame(payloadB, storeB.snapshot.require(keyB).data)
            assertSame(payloadB, source.snapshot.require(keyB).data)
            assertEquals(SAMPLE_B, payloadB.points.last())
            if (time) {
                assertEquals(Instant.fromEpochMilliseconds(SAMPLE_B.x.toLong()).toString(), binding.plot.data[1].x.strings.last())
            } else assertEquals(SAMPLE_B.x, binding.plot.data[1].x.doubles.last())
            assertEquals(SAMPLE_B.y, binding.plot.data[1].y.doubles.last())

            assertEquals(oldDataRevision, oldSnapshotA.revision)
            assertSame(oldPayloadA, oldSnapshotA.require(keyA).data)
            assertEquals(oldLastSample, oldPayloadA.points.last())
            assertEquals(cycle.toLong(), oldPayloadA.sampleIdAt(oldPayloadA.size - 1))
        } finally {
            binding.close()
            binding.job.join()
            scope.cancel()
            scopeJob.join()
        }

        assertFalse(binding.job.isActive)
        assertFalse(scopeJob.isActive)
        Reference.reachabilityFence(controller)
        Reference.reachabilityFence(binding)
        Reference.reachabilityFence(oldSnapshotA)
        Reference.reachabilityFence(oldPayloadA)
        Reference.reachabilityFence(scope)
        Reference.reachabilityFence(scopeJob)
        Reference.reachabilityFence(snapshotB)
        Reference.reachabilityFence(payloadB)
        return references
    }

    private fun lifecycleSample(index: Int): ChartPoint = ChartPoint(index + 1.0, (index + 1.0) * 10.0)

    private fun usedHeapBytes(): Long {
        val runtime = Runtime.getRuntime()
        return runtime.totalMemory() - runtime.freeMemory()
    }

    private data class LifecycleFixture(
        val weakReferences: List<WeakReference<Any>>,
        val storeA: ChartDataStore,
        val storeB: ChartDataStore,
        val source: ChartDataSource,
        val snapshotA: ChartDataSnapshot,
        val snapshotB: ChartDataSnapshot,
        val payloadA: XyData,
        val payloadB: XyData,
    )

    private companion object {
        const val LIFECYCLE_CYCLES: Int = 100
        const val REFERENCES_PER_CYCLE: Int = 3
        const val MAX_GC_RETRIES: Int = 20
        const val GC_RETRY_DELAY_MILLIS: Long = 25L
        const val APPLY_TIMEOUT_MILLIS: Long = 5_000L
        val INITIAL_SAMPLE_A: ChartPoint = ChartPoint(0.0, -1.0)
        val SAMPLE_B: ChartPoint = ChartPoint(0.0, -100.0)
    }
}
