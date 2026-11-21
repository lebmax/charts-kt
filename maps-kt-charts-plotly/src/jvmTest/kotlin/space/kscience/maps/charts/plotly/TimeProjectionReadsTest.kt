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
    fun sharedTimeCoordinateIsReadOncePerSampleDuringOneConversion() = verifyReads(xTime = true, yTime = false)

    @Test
    fun sharedTimeYCoordinateIsReadOncePerSampleDuringOneConversion() = verifyReads(xTime = false, yTime = true)

    @Test
    fun sharedTimeAxesAreReadOncePerSampleDuringOneConversion() = verifyReads(xTime = true, yTime = true)

    private fun verifyReads(xTime: Boolean, yTime: Boolean) {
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
            xAxis = ChartAxis(scale = if (xTime) ChartScale.Time() else ChartScale.Linear)
            yAxis = ChartAxis(scale = if (yTime) ChartScale.Time() else ChartScale.Linear)
            line("line", key)
            area("area", key, baseline = 1.0)
        }
        val plot = spec.toPlotly(context)
        val line = assertIs<Scatter>(plot.data[0])
        val area = assertIs<Scatter>(plot.data[1])
        if (xTime) {
            assertEquals(1000, line.x.strings.count())
            assertEquals(1002, area.x.strings.count())
            assertEquals(1000, counted.xReads)
        }
        if (yTime) {
            assertEquals(1000, line.y.strings.count())
            assertEquals(1002, area.y.strings.count())
            assertEquals(1000, counted.yReads)
        }
        assertEquals(1000, original.data.size)
        assertEquals(0.0, original.data.xAt(0))
    }

    private class CountingData(private val source: XyData) : XyData by source {
        var xReads = 0
        var yReads = 0
        override fun xAt(index: Int): Double {
            xReads++
            return source.xAt(index)
        }

        override fun yAt(index: Int): Double {
            yReads++
            return source.yAt(index)
        }
    }
}
