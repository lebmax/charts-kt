package space.kscience.maps.charts.plotly

import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import space.kscience.dataforge.meta.Value
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import space.kscience.maps.charts.ChartAxis
import space.kscience.maps.charts.ChartController
import space.kscience.maps.charts.ChartDataStore
import space.kscience.maps.charts.ChartPoint
import space.kscience.maps.charts.ChartScale
import space.kscience.maps.charts.ChartResolution
import space.kscience.maps.charts.chart
import space.kscience.maps.charts.composeChartDataSources
import space.kscience.maps.charts.xyData
import space.kscience.plotly.models.FillType
import space.kscience.plotly.models.Scatter
import kotlin.time.Instant
import kotlinx.datetime.TimeZone

class TimeProjectionTest {
    @Test
    fun serializedTimeCoordinatesMatchTheOriginalStringSetter() {
        val points = listOf(ChartPoint(-1.8, -999.6), ChartPoint(1000.9, 2.3))
        val store = ChartDataStore()
        val key = store.addXy("time", xyData(points))
        val plot = chart {
            xAxis = ChartAxis(scale = ChartScale.Time())
            yAxis = ChartAxis(scale = ChartScale.Time())
            line("line", key)
            area("area", key, baseline = 1.0)
        }.toPlotly(store.snapshot)
        for (traceIndex in 0..1) for (x in listOf(true, false)) {
            val expected = points.map { isoTimestamp(if (x) it.x else it.y) }.toMutableList()
            if (traceIndex == 1) {
                expected += if (x) listOf(expected.last(), expected.first())
                else List(2) { isoTimestamp(1.0) }
            }
            val original = Scatter().x.apply { strings = expected }
            val actual = if (x) plot.data[traceIndex].x else plot.data[traceIndex].y
            assertEquals(
                Json.encodeToString(Value.serializer(), requireNotNull(original.value)),
                Json.encodeToString(Value.serializer(), requireNotNull(actual.value)),
            )
        }
    }

    @Test
    fun sharedTimeStringsStillHaveSeparatePublishedValueContainers() {
        val store = ChartDataStore()
        val key = store.addXy("time", xyData(listOf(ChartPoint(1000, 2), ChartPoint(2000, 3))))
        val plot = chart {
            xAxis = ChartAxis(scale = ChartScale.Time())
            line("first", key)
            scatter("second", key)
        }.toPlotly(store.snapshot)
        val first = plot.data[0].x
        val second = plot.data[1].x
        assertSame(first.value, first.value)
        assertNotSame(first.value, second.value)
        assertNotSame(requireNotNull(first.value).list, requireNotNull(second.value).list)
        val input = mutableListOf("external-first", "external-second")
        first.strings = input
        input[0] = "mutated-after-publishing"
        assertEquals(listOf("external-first", "external-second"), first.strings.toList())
        assertEquals(listOf(isoTimestamp(1000.0), isoTimestamp(2000.0)), second.strings.toList())
    }

    @Test
    fun changingTimeZoneKeepsUtcIsoCoordinatesAcrossTheYearBoundary() = runTest {
        val store = ChartDataStore()
        val epoch = Instant.parse("2024-12-31T23:59:59.999Z").toEpochMilliseconds()
        val key = store.addXy("time", xyData(listOf(ChartPoint(epoch.toDouble(), 2.0), ChartPoint((epoch + 1).toDouble(), 3.0))))
        val snapshot = store.snapshot
        val spec = chart {
            xAxis = ChartAxis(scale = ChartScale.Time())
            line("line", key)
            area("area", key, baseline = 1.0)
        }
        val controller = ChartController(spec, store)
        val binding = controller.bindPlotly(this)
        try {
            for (zone in listOf(TimeZone.of("UTC+03:00"), TimeZone.UTC)) {
                controller.replaceSpec(spec.copy(xAxis = ChartAxis(scale = ChartScale.Time(zone))))
                runCurrent()
                assertEquals(listOf("2024-12-31T23:59:59.999Z", "2025-01-01T00:00:00Z"), binding.plot.data[0].x.strings.toList())
                assertSame(snapshot, store.snapshot)
            }
        } finally {
            binding.close()
        }
    }

    @Test
    fun emptyAndSinglePointAreasPreserveTimeClosure() {
        for (points in listOf(emptyList(), listOf(ChartPoint(1000, 2000)))) {
            val store = ChartDataStore()
            val key = store.addXy("area", xyData(points))
            val plot = chart {
                xAxis = ChartAxis(scale = ChartScale.Time())
                yAxis = ChartAxis(scale = ChartScale.Time())
                line("line", key)
                area("area", key, baseline = 500.0)
            }.toPlotly(store.snapshot)
            val expectedX = if (points.isEmpty()) emptyList() else listOf(1000.0, 1000.0, 1000.0)
            val expectedY = if (points.isEmpty()) emptyList() else listOf(2000.0, 500.0, 500.0)
            assertProjectedCoordinates(assertIs<Scatter>(plot.data[1]), expectedX, expectedY, true, true)
        }
    }

    @Test
    fun invalidLogResolutionDoesNotPublishAndTimeRecoversWithLatestData() = runTest {
        val store = ChartDataStore()
        val key = store.addXy("time", xyData(listOf(ChartPoint(1, 2), ChartPoint(2, 3))))
        val timeSpec = chart {
            xAxis = ChartAxis(scale = ChartScale.Time())
            line("line", key)
            area("area", key, baseline = 1.0)
        }
        val controller = ChartController(timeSpec, store)
        val binding = controller.bindPlotly(this)
        try {
            runCurrent()
            val trace = assertIs<Scatter>(binding.plot.data[0])
            controller.replaceSpec(timeSpec.copy(xAxis = ChartAxis(scale = ChartScale.Log())))
            runCurrent()
            val oldX = trace.x.doubles
            store.append(key, listOf(ChartPoint(-0.5, 4)))
            runCurrent()
            assertIs<ChartResolution.Invalid>(binding.status.value)
            assertContentEquals(oldX, trace.x.doubles)
            controller.replaceSpec(timeSpec)
            runCurrent()
            assertIs<ChartResolution.Valid>(binding.status.value)
            assertSame(trace, binding.plot.data[0])
            assertEquals(listOf(1.0, 2.0, -0.5).map(::isoTimestamp), trace.x.strings.toList())
        } finally {
            binding.close()
        }
    }

    @Test
    fun lineAndAreaProjectTheSameDatasetForTimeAxesAndBaselines() {
        val data = ChartDataStore()
        val points = listOf(ChartPoint(1.0, 2.0), ChartPoint(3.0, -4.0))
        val key = data.addXy("shared", xyData(points))

        for ((xTime, yTime) in listOf(true to false, false to true, true to true)) {
            for (baseline in listOf(5.0, 0.0, -0.0)) {
                val plot = chart {
                    if (xTime) xAxis = ChartAxis(scale = ChartScale.Time())
                    if (yTime) yAxis = ChartAxis(scale = ChartScale.Time())
                    line("line", key)
                    area("area", key, baseline = baseline)
                }.toPlotly(data.snapshot)

                val line = assertIs<Scatter>(plot.data[0])
                val area = assertIs<Scatter>(plot.data[1])
                val areaX = points.map { it.x } +
                    if (baseline == 0.0) emptyList() else listOf(points.last().x, points.first().x)
                val areaY = points.map { it.y } +
                    if (baseline == 0.0) emptyList() else listOf(baseline, baseline)

                assertProjectedCoordinates(
                    line,
                    points.map { it.x },
                    points.map { it.y },
                    xTime,
                    yTime,
                )
                assertProjectedCoordinates(area, areaX, areaY, xTime, yTime)
                assertEquals(if (baseline == 0.0) FillType.tozeroy else FillType.toself, area.fill)
            }
        }
    }

    @Test
    fun fractionalNegativeMillisecondsUseTheInstantLongConversionOracle() {
        val data = ChartDataStore()
        val points = listOf(ChartPoint(-1.9, -2.9), ChartPoint(-1000.75, 1000.75))
        val key = data.addXy("fractional", xyData(points))
        val plot = chart {
            xAxis = ChartAxis(scale = ChartScale.Time())
            yAxis = ChartAxis(scale = ChartScale.Time())
            line("line", key)
        }.toPlotly(data.snapshot)

        val trace = assertIs<Scatter>(plot.data.single())
        assertEquals(points.map { Instant.fromEpochMilliseconds(it.x.toLong()).toString() }, trace.x.strings.toList())
        assertEquals(points.map { Instant.fromEpochMilliseconds(it.y.toLong()).toString() }, trace.y.strings.toList())
    }

    @Test
    fun independentSourcesUpdateOnlyTheirBoundTimeTraces() = runTest {
        val storeA = ChartDataStore()
        val storeB = ChartDataStore()
        val keyA = storeA.addXy("a", xyData(listOf(ChartPoint(0, 10))))
        val keyB = storeB.addXy("b", xyData(listOf(ChartPoint(100, 20))))
        val controller = ChartController(
            chart {
                xAxis = ChartAxis(scale = ChartScale.Time())
                yAxis = ChartAxis(scale = ChartScale.Time())
                line("a", keyA)
                line("b", keyB)
            },
            composeChartDataSources(storeA, storeB),
        )
        val binding = controller.bindPlotly(this)
        try {
            runCurrent()
            val retainedPlot = binding.plot
            val traceA = assertIs<Scatter>(retainedPlot.data[0])
            val traceB = assertIs<Scatter>(retainedPlot.data[1])

            storeA.append(keyA, listOf(ChartPoint(1, 11)))
            runCurrent()

            assertSame(retainedPlot, binding.plot)
            assertSame(traceA, binding.plot.data[0])
            assertSame(traceB, binding.plot.data[1])
            assertProjectedCoordinates(
                traceA,
                listOf(0.0, 1.0),
                listOf(10.0, 11.0),
                xTime = true,
                yTime = true,
            )
            assertProjectedCoordinates(
                traceB,
                listOf(100.0),
                listOf(20.0),
                xTime = true,
                yTime = true,
            )

            storeB.append(keyB, listOf(ChartPoint(101, 21)))
            runCurrent()

            assertSame(retainedPlot, binding.plot)
            assertProjectedCoordinates(
                traceA,
                listOf(0.0, 1.0),
                listOf(10.0, 11.0),
                xTime = true,
                yTime = true,
            )
            assertProjectedCoordinates(
                traceB,
                listOf(100.0, 101.0),
                listOf(20.0, 21.0),
                xTime = true,
                yTime = true,
            )
        } finally {
            binding.close()
        }
    }

    @Test
    fun changingOnlyXTimeScaleLeavesTheYSentinelUntouched() = runTest {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(listOf(ChartPoint(0, 1), ChartPoint(1, 2))))
        val controller = ChartController(chart { line("line", key) }, composeChartDataSources(store))
        val binding = controller.bindPlotly(this)
        try {
            runCurrent()
            val trace = assertIs<Scatter>(binding.plot.data.single())
            val ySentinel = doubleArrayOf(-10.0, -20.0)
            trace.y.doubles = ySentinel

            controller.replaceSpec(
                chart {
                    xAxis = ChartAxis(scale = ChartScale.Time())
                    line("line", key)
                },
            )
            runCurrent()

            assertEquals(
                listOf(isoTimestamp(0.0), isoTimestamp(1.0)),
                trace.x.strings.toList(),
            )
            assertContentEquals(ySentinel, trace.y.doubles)
        } finally {
            binding.close()
        }
    }

    @Test
    fun bindingReconcilesLayerAdditionReorderingAndRemoval() = runTest {
        val store = ChartDataStore()
        val keyA = store.addXy("a", xyData(listOf(ChartPoint(0, 1))))
        val keyB = store.addXy("b", xyData(listOf(ChartPoint(0, 2))))
        val keyC = store.addXy("c", xyData(listOf(ChartPoint(0, 3))))
        val controller = ChartController(
            chart {
                line("a", keyA)
                line("b", keyB)
            },
            composeChartDataSources(store),
        )
        val binding = controller.bindPlotly(this)
        try {
            runCurrent()
            val retainedPlot = binding.plot
            val traceA = retainedPlot.data[0]
            val traceB = retainedPlot.data[1]

            controller.replaceSpec(chart {
                line("a", keyA)
                line("b", keyB)
                line("c", keyC)
            })
            runCurrent()
            val traceC = retainedPlot.data[2]
            assertSame(traceA, retainedPlot.data[0])
            assertSame(traceB, retainedPlot.data[1])

            controller.replaceSpec(chart {
                line("c", keyC)
                line("a", keyA)
                line("b", keyB)
            })
            runCurrent()
            assertSame(retainedPlot, binding.plot)
            assertSame(traceC, retainedPlot.data[0])
            assertSame(traceA, retainedPlot.data[1])
            assertSame(traceB, retainedPlot.data[2])

            controller.replaceSpec(chart {
                line("c", keyC)
                line("a", keyA)
            })
            runCurrent()
            assertSame(retainedPlot, binding.plot)
            assertEquals(2, retainedPlot.data.size)
            assertSame(traceC, retainedPlot.data[0])
            assertSame(traceA, retainedPlot.data[1])
        } finally {
            binding.close()
        }
    }

    @Test
    fun settingOneTraceCoordinateDoesNotMutateSiblingTraceOrRetainedPlot() {
        val data = ChartDataStore()
        val points = listOf(ChartPoint(0, 1), ChartPoint(1000, 2))
        val key = data.addXy("shared", xyData(points))
        val spec = chart {
            xAxis = ChartAxis(scale = ChartScale.Time())
            yAxis = ChartAxis(scale = ChartScale.Time())
            line("line", key)
            area("area", key, baseline = 500.0)
        }
        val plot = spec.toPlotly(data.snapshot)
        val retainedPlot = spec.toPlotly(data.snapshot)
        val line = assertIs<Scatter>(plot.data[0])
        val area = assertIs<Scatter>(plot.data[1])
        val retainedLine = assertIs<Scatter>(retainedPlot.data[0])
        val originalLineX = points.map { isoTimestamp(it.x) }
        val originalAreaX = (points.map { it.x } + listOf(points.last().x, points.first().x)).map(::isoTimestamp)

        assertNotSame(plot, retainedPlot)
        assertNotSame(line, retainedLine)
        line.x.strings = listOf("mutated")

        assertEquals(listOf("mutated"), line.x.strings.toList())
        assertEquals(originalAreaX, area.x.strings.toList())
        assertEquals(originalLineX, retainedLine.x.strings.toList())
    }
}

private fun assertProjectedCoordinates(
    trace: Scatter,
    xValues: List<Double>,
    yValues: List<Double>,
    xTime: Boolean,
    yTime: Boolean,
) {
    if (xTime) {
        assertEquals(xValues.map(::isoTimestamp), trace.x.strings.toList())
    } else {
        assertContentEquals(xValues.toDoubleArray(), trace.x.doubles)
    }
    if (yTime) {
        assertEquals(yValues.map(::isoTimestamp), trace.y.strings.toList())
    } else {
        assertContentEquals(yValues.toDoubleArray(), trace.y.doubles)
    }
}

private fun isoTimestamp(value: Double): String = Instant.fromEpochMilliseconds(value.toLong()).toString()
