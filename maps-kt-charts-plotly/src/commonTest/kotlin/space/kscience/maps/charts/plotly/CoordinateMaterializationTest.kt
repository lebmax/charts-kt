package space.kscience.maps.charts.plotly

import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import space.kscience.maps.charts.BarMode
import space.kscience.maps.charts.ChartAxis
import space.kscience.maps.charts.ChartController
import space.kscience.maps.charts.ChartDataStore
import space.kscience.maps.charts.ChartPoint
import space.kscience.maps.charts.ChartScale
import space.kscience.maps.charts.ChartStore
import space.kscience.maps.charts.chart
import space.kscience.maps.charts.composeChartDataSources
import space.kscience.maps.charts.xyData
import space.kscience.plotly.models.Bar
import space.kscience.plotly.models.Scatter
import space.kscience.plotly.models.Visible
import kotlin.time.Instant

class CoordinateMaterializationTest {
    @Test
    fun zeroBaselineAreaKeepsOpenNumericCoordinates() {
        val data = ChartDataStore()
        val key = data.addXy("zero", xyData(listOf(ChartPoint(0.0, -0.0), ChartPoint(1, -1), ChartPoint(2, 2))))
        for (baseline in listOf(0.0, -0.0)) {
            val trace = assertIs<Scatter>(chart { area("zero", key, baseline = baseline) }.toPlotly(data.snapshot).data.single())
            assertContentEquals(doubleArrayOf(0.0, 1.0, 2.0), trace.x.doubles)
            assertContentEquals(doubleArrayOf(-0.0, -1.0, 2.0), trace.y.doubles)
        }
    }

    @Test
    fun timeAreaPreservesClosureAndFormatsBothAxes() {
        val data = ChartDataStore()
        val key = data.addXy("time", xyData(listOf(ChartPoint(0, 2000), ChartPoint(1000, 3000))))
        val plot = chart {
            xAxis = ChartAxis(scale = ChartScale.Time())
            yAxis = ChartAxis(scale = ChartScale.Time())
            area("time", key, baseline = 500.0)
        }.toPlotly(data.snapshot)
        val trace = assertIs<Scatter>(plot.data.single())
        fun iso(value: Long): String = Instant.fromEpochMilliseconds(value).toString()
        assertEquals(listOf(iso(0), iso(1000), iso(1000), iso(0)), trace.x.strings.toList())
        assertEquals(listOf(iso(2000), iso(3000), iso(500), iso(500)), trace.y.strings.toList())
    }

    @Test
    fun materializesNumericLineScatterAreaAndStackedBarCoordinates() {
        val data = ChartDataStore()
        val shared = data.addXy(
            "shared",
            xyData(listOf(ChartPoint(1, 2), ChartPoint(2, 4), ChartPoint(3, 1))),
        )
        val firstBar = data.addXy(
            "first-bar",
            xyData(listOf(ChartPoint(1, 3), ChartPoint(2, -1))),
        )
        val secondBar = data.addXy(
            "second-bar",
            xyData(listOf(ChartPoint(1, 5), ChartPoint(2, -3))),
        )

        val plot = chart {
            barMode = BarMode.Stack
            line("line", shared)
            scatter("scatter", shared)
            area("area", shared, baseline = 1.0)
            bar("first-bar", firstBar, baseline = 1.0)
            bar("second-bar", secondBar, baseline = 0.0)
        }.toPlotly(data.snapshot)

        val line = assertIs<Scatter>(plot.data[0])
        assertContentEquals(doubleArrayOf(1.0, 2.0, 3.0), line.x.doubles)
        assertContentEquals(doubleArrayOf(2.0, 4.0, 1.0), line.y.doubles)

        val scatter = assertIs<Scatter>(plot.data[1])
        assertContentEquals(doubleArrayOf(1.0, 2.0, 3.0), scatter.x.doubles)
        assertContentEquals(doubleArrayOf(2.0, 4.0, 1.0), scatter.y.doubles)

        val area = assertIs<Scatter>(plot.data[2])
        assertContentEquals(doubleArrayOf(1.0, 2.0, 3.0, 3.0, 1.0), area.x.doubles)
        assertContentEquals(doubleArrayOf(2.0, 4.0, 1.0, 1.0, 1.0), area.y.doubles)

        val first = assertIs<Bar>(plot.data[3])
        assertContentEquals(doubleArrayOf(1.0, 2.0), first.x.doubles)
        assertContentEquals(doubleArrayOf(2.0, -2.0), first.y.doubles)
        assertEquals(listOf(1.0, 1.0), first.base.map { it.toDouble() })

        val second = assertIs<Bar>(plot.data[4])
        assertContentEquals(doubleArrayOf(1.0, 2.0), second.x.doubles)
        assertContentEquals(doubleArrayOf(5.0, -3.0), second.y.doubles)
        assertEquals(listOf(3.0, -1.0), second.base.map { it.toDouble() })
    }

    @Test
    fun updatesReplaceCoordinateArraysWithoutMutatingOldSnapshotsOrOtherSources() = runTest {
        val sourceA = ChartDataStore()
        val sourceB = ChartDataStore()
        val keyA = sourceA.addXy("a", xyData(listOf(ChartPoint(0, 1), ChartPoint(1, 2))))
        val keyB = sourceB.addXy("b", xyData(listOf(ChartPoint(10, 20), ChartPoint(11, 22))))
        val oldSnapshotA = sourceA.snapshot
        val unchangedSnapshotB = sourceB.snapshot
        val controller = ChartController(
            chart {
                line("a", keyA)
                line("b", keyB)
            },
            composeChartDataSources(sourceA, sourceB),
        )
        val binding = controller.bindPlotly(this)
        try {
            runCurrent()
            controller.setLayerVisible("a", false)
            runCurrent()
            val traceA = assertIs<Scatter>(binding.plot.data[0])
            val traceB = assertIs<Scatter>(binding.plot.data[1])
            val oldX = traceA.x.doubles
            val oldY = traceA.y.doubles
            val sourceBTraceX = doubleArrayOf(-10.0, -11.0)
            val sourceBTraceY = doubleArrayOf(-20.0, -22.0)
            traceB.x.doubles = sourceBTraceX
            traceB.y.doubles = sourceBTraceY

            sourceA.append(keyA, listOf(ChartPoint(2, 5)))
            runCurrent()

            assertContentEquals(doubleArrayOf(0.0, 1.0), oldX)
            assertContentEquals(doubleArrayOf(1.0, 2.0), oldY)
            assertSame(traceA, binding.plot.data[0])
            assertEquals(Visible.`false`, traceA.visible)
            assertContentEquals(doubleArrayOf(0.0, 1.0, 2.0), traceA.x.doubles)
            assertContentEquals(doubleArrayOf(1.0, 2.0, 5.0), traceA.y.doubles)
            assertContentEquals(listOf(ChartPoint(0, 1), ChartPoint(1, 2)), oldSnapshotA.require(keyA).data.points)
            assertSame(unchangedSnapshotB, sourceB.snapshot)
            assertSame(traceB, binding.plot.data[1])
            assertContentEquals(sourceBTraceX, traceB.x.doubles)
            assertContentEquals(sourceBTraceY, traceB.y.doubles)
        } finally {
            binding.close()
        }
    }

    @Test
    fun xTimeScaleConversionLeavesYArrayUntouched() = runTest {
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(listOf(ChartPoint(0, 1), ChartPoint(1, 2))))
        val store = ChartStore(chart { line("line", key) }, data)
        val binding = store.bindPlotly(this)
        try {
            runCurrent()
            val trace = assertIs<Scatter>(binding.plot.data.single())
            val originalY = doubleArrayOf(-1.0, -2.0)
            trace.y.doubles = originalY
            val start = Instant.fromEpochMilliseconds(0).toString()
            val end = Instant.fromEpochMilliseconds(1).toString()

            store.replaceSpec(
                chart {
                    xAxis = ChartAxis(scale = ChartScale.Time())
                    line("line", key)
                },
            )
            runCurrent()

            assertEquals(listOf(start, end), trace.x.strings.toList())
            assertContentEquals(originalY, trace.y.doubles)
        } finally {
            binding.close()
        }
    }
}
