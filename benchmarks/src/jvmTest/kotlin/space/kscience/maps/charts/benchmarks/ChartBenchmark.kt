package space.kscience.maps.charts.benchmarks

import java.lang.management.ManagementFactory
import kotlin.math.abs
import jdk.jfr.Event
import jdk.jfr.Name

@Name("charts.Scenario")
internal class ChartScenarioEvent(@JvmField var scenario: String) : Event()

@Name("charts.Measurement")
internal class ChartMeasurementEvent(@JvmField var scenario: String) : Event()

internal object ChartBenchmark {
    val enabled: Boolean get() = java.lang.Boolean.getBoolean("charts.benchmark")
    private val scenarioFilter = System.getProperty("charts.benchmark.scenarios")?.toRegex()
    private val memory = (ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean)?.apply {
        if (isThreadAllocatedMemorySupported) isThreadAllocatedMemoryEnabled = true
    }
    private fun bytes(): Long = memory?.takeIf { it.isThreadAllocatedMemorySupported }
        ?.getThreadAllocatedBytes(Thread.currentThread().id) ?: -1L
    private fun gc(): Long = ManagementFactory.getGarbageCollectorMXBeans().sumOf { it.collectionCount.coerceAtLeast(0) }
    private var sink: Any? = null

    init {
        if (enabled) println(
            "CHART_PROCESS,${ProcessHandle.current().pid()},${System.getProperty("java.version")}," +
                Runtime.getRuntime().maxMemory(),
        )
    }

    fun consume(value: Any?) { sink = value }

    fun measure(name: String, action: () -> Unit) {
        if (scenarioFilter != null && !scenarioFilter.matches(name)) return
        val event = if (java.lang.Boolean.getBoolean("charts.profile")) ChartScenarioEvent(name).apply { begin() } else null
        val warmups = mutableListOf<Double>()
        var stable = false
        for (round in 0 until 10) {
            val start = System.nanoTime()
            var count = 0L
            do { action(); count++ } while (System.nanoTime() - start < 200_000_000L)
            warmups += (System.nanoTime() - start).toDouble() / count
            if (warmups.size >= 5) {
                val recent = warmups.takeLast(3)
                val mean = recent.average()
                if (recent.all { abs(it - mean) <= mean * 0.1 }) { stable = true; break }
            }
        }
        val samples = LongArray(100_000)
        val measurement = if (event != null) ChartMeasurementEvent(name).apply { begin() } else null
        val beforeBytes = bytes()
        val beforeGc = gc()
        val start = System.nanoTime()
        var count = 0L
        do {
            val tick = System.nanoTime()
            action()
            samples[(count % samples.size).toInt()] = System.nanoTime() - tick
            count++
        } while (System.nanoTime() - start < 1_000_000_000L)
        val elapsed = System.nanoTime() - start
        val allocated = bytes()
        val gcDelta = gc() - beforeGc
        measurement?.apply { end(); commit() }
        val sorted = samples.copyOf(minOf(count, samples.size.toLong()).toInt()).apply { sort() }
        val allocatedPerOperation = if (beforeBytes < 0L || allocated < 0L) -1L else (allocated - beforeBytes) / count
        println("CHART_PERF,$name,$count,${elapsed / count},${sorted[sorted.size / 2]},${sorted[sorted.size * 95 / 100]},$allocatedPerOperation,$gcDelta,$stable")
        event?.apply { end(); commit() }
    }
}
