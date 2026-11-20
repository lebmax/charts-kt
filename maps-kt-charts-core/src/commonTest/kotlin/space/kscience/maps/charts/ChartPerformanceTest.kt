package space.kscience.maps.charts

import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.Ignore
import kotlin.time.TimeSource

internal expect fun benchmarkAllocatedBytes(): Long
internal expect fun benchmarkGcCount(): Long
internal expect fun benchmarkRuntime(): String

@Ignore
class ChartPerformanceTest {
    @Test
    fun streamingWorkloads() {
        println("CHART_RUNTIME ${benchmarkRuntime()}")
        for (window in listOf(600, 100_000)) {
            for (batchSize in listOf(1, 100)) {
                for (views in listOf(1, 3)) {
                    val data = ChartDataStore()
                    val signal = data.addXy("signal", xyData(List(window) { ChartPoint(it.toDouble(), 2.0 + sin(it / 12.0)) }))
                    val stores = List(views) { ChartStore(chart { line("signal", signal) }, data) }
                    var next = window
                    fun update() {
                        val batch = List(batchSize) { offset ->
                            val x = next + offset
                            ChartPoint(x.toDouble(), 2.0 + sin(x / 12.0))
                        }
                        next += batchSize
                        data.append(signal, batch, maxPoints = window)
                        stores.forEach { store -> check(store.resolve().requireResolved().effectiveBounds().x.max.isFinite()) }
                    }
                    repeat(20) { update() }
                    val repeats = if (window > 600) 50 else 300
                    val samples = LongArray(repeats)
                    val allocatedBefore = benchmarkAllocatedBytes()
                    val gcBefore = benchmarkGcCount()
                    repeat(repeats) { index ->
                        val mark = TimeSource.Monotonic.markNow()
                        update()
                        samples[index] = mark.elapsedNow().inWholeNanoseconds
                    }
                    val allocatedAfter = benchmarkAllocatedBytes()
                    val gcAfter = benchmarkGcCount()
                    samples.sort()
                    val bytes = if (allocatedBefore < 0) -1 else (allocatedAfter - allocatedBefore) / repeats
                    println(
                        "CHART_BENCHMARK stage=shared window=$window batch=$batchSize views=$views repeats=$repeats " +
                            "medianNs=${samples[repeats / 2]} p95Ns=${samples[(repeats * 95 / 100).coerceAtMost(repeats - 1)]} " +
                            "bytesPerBatch=$bytes gcDelta=${if (gcBefore < 0) -1 else gcAfter - gcBefore}"
                    )
                }
            }
        }
    }
}
