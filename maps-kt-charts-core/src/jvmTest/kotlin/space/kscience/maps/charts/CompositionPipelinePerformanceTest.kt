package space.kscience.maps.charts

import java.lang.ref.WeakReference
import java.lang.ref.Reference
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import space.kscience.maps.charts.benchmarks.ChartBenchmark

class CompositionPipelinePerformanceTest {
    @Test
    fun workloads() {
        if (!ChartBenchmark.enabled) return
        for (window in listOf(600, 100_000)) for (sourceCount in listOf(1, 2, 8)) {
            val stores = List(sourceCount) { ChartDataStore() }
            val keys = stores.mapIndexed { index, store ->
                store.addXy("signal", xyData(List(window) { ChartPoint(it, index + sin(it / 12.0)) }))
            }
            val source = composeChartDataSources(stores + stores.first())
            val fixed = stores.map { it.snapshot }
            val payload = stores.first().snapshot.require(keys.first()).data
            ChartBenchmark.measure("composition.capture.s$sourceCount.w$window") {
                ChartBenchmark.consume(source.snapshot)
            }
            ChartBenchmark.measure("composition.static.s$sourceCount.w$window") {
                ChartBenchmark.consume(composeChartSnapshots(fixed))
            }
            // Replacing with an owned payload isolates registry/context work from sample copying.
            ChartBenchmark.measure("composition.publish.s$sourceCount.w$window") {
                stores.first().replace(keys.first(), payload)
                ChartBenchmark.consume(source.snapshot)
            }
            val spec = chart { keys.forEachIndexed { index, key -> line("series-$index", key) } }
            for (views in listOf(1, 3)) {
                val controllers = List(views) { ChartController(spec, source) }
                ChartBenchmark.measure("composition.resolve.s$sourceCount.w$window.v$views") {
                    stores.first().replace(keys.first(), payload)
                    controllers.forEach { ChartBenchmark.consume(it.resolve().requireResolved().effectiveBounds()) }
                }
            }
        }
    }

    @Test
    fun replacedPayloadIsNotRetainedByTheLiveContext() {
        if (!ChartBenchmark.enabled) return
        val (source, previous) = retentionFixture()
        repeat(20) {
            if (previous.get() != null) {
                System.gc()
                Thread.sleep(20)
            }
        }
        Reference.reachabilityFence(source)
        assertNull(previous.get(), "The current live context must not retain its initial payload")
        assertNotNull(source.snapshot)
        println("CHART_RETENTION,initial-payload-collected,true")
    }

    private fun retentionFixture(): Pair<ChartDataSource, WeakReference<XyData>> {
        val a = ChartDataStore()
        val b = ChartDataStore()
        val key = a.addXy("signal", xyData(List(100_000) { ChartPoint(it, it) }))
        val source = composeChartDataSources(a, b)
        val previous = WeakReference(source.snapshot.require(key).data)
        repeat(100) {
            a.replace(key, xyData(List(600) { ChartPoint(it, it) }))
            source.snapshot
        }
        return source to previous
    }
}
