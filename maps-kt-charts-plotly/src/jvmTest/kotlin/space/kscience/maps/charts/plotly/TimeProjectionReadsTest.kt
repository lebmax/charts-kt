package space.kscience.maps.charts.plotly

import space.kscience.maps.charts.ChartAxis
import space.kscience.maps.charts.ChartDataSnapshot
import space.kscience.maps.charts.ChartDataStore
import space.kscience.maps.charts.ChartPoint
import space.kscience.maps.charts.ChartScale
import space.kscience.maps.charts.DatasetSnapshot
import space.kscience.maps.charts.XyData
import space.kscience.maps.charts.chart
import space.kscience.maps.charts.xyData
import space.kscience.plotly.models.Scatter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TimeProjectionReadsTest {
    @Test
    fun sharedTimeCoordinateIsReadOncePerSampleDuringOneConversion() {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(List(1000) { ChartPoint(it, it + 2) }))
        val original = store.snapshot.require(key)
        val counted = CountingData(original.data)
        // The store imports custom XyData. A detached test context keeps this
        // read probe behind the real conversion without mutating store snapshots.
        val entryConstructor = DatasetSnapshot::class.java.declaredConstructors.single { it.parameterCount == 4 }
        val entry = entryConstructor.newInstance(key, original.generation, original.revision, counted)
        val contextConstructor = ChartDataSnapshot::class.java.declaredConstructors.single {
            it.parameterCount == 3 && Map::class.java.isAssignableFrom(it.parameterTypes[2])
        }
        val context = contextConstructor.newInstance(
            store.snapshot.revision,
            store.snapshot.sourceIdentity,
            mapOf(key to entry),
        ) as ChartDataSnapshot
        val spec = chart {
            xAxis = ChartAxis(scale = ChartScale.Time())
            line("line", key)
            area("area", key, baseline = 1.0)
        }
        val plot = spec.toPlotly(context)
        assertEquals(1000, assertIs<Scatter>(plot.data[0]).x.strings.count())
        assertEquals(1002, assertIs<Scatter>(plot.data[1]).x.strings.count())
        assertEquals(1000, counted.xReads)
        assertEquals(1000, original.data.size)
        assertEquals(0.0, original.data.xAt(0))
    }

    private class CountingData(private val source: XyData) : XyData by source {
        var xReads = 0
        override fun xAt(index: Int): Double {
            xReads++
            return source.xAt(index)
        }
    }
}
