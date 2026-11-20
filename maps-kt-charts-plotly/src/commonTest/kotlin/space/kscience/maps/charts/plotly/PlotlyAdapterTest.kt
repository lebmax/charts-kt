package space.kscience.maps.charts.plotly

import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import space.kscience.maps.charts.BarMode
import space.kscience.maps.charts.ChartAxis
import space.kscience.maps.charts.ChartBarStyle
import space.kscience.maps.charts.ChartColor
import space.kscience.maps.charts.ChartDataStore
import space.kscience.maps.charts.ChartLegend
import space.kscience.maps.charts.ChartLineStyle
import space.kscience.maps.charts.ChartRange
import space.kscience.maps.charts.ChartResolution
import space.kscience.maps.charts.ChartScale
import space.kscience.maps.charts.ChartStore
import space.kscience.maps.charts.chart
import space.kscience.maps.charts.gridData
import space.kscience.maps.charts.xyData
import space.kscience.plotly.models.AxisType
import space.kscience.plotly.models.Bar
import space.kscience.plotly.models.FillType
import space.kscience.plotly.models.Heatmap
import space.kscience.plotly.models.Scatter
import space.kscience.plotly.models.ScatterMode
import space.kscience.plotly.models.TraceType
import space.kscience.plotly.models.Visible
import space.kscience.plotly.models.BarMode as PlotlyBarMode
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class PlotlyAdapterTest {
    @Test
    fun mapsTraceTypesDataAndHeatmap() {
        val data = ChartDataStore()
        val xy = data.addXy("signal", xyData(listOf(1 to 2, 2 to 4).map { (x, y) -> space.kscience.maps.charts.ChartPoint(x, y) }))
        val grid = data.addGrid(
            "matrix",
            gridData(listOf(1.0, 2.0), listOf(10.0, 20.0), listOf(listOf(1.0, null), listOf(3.0, 4.0))),
        )
        val spec = chart {
            line("line", xy, name = "Line")
            scatter("scatter", xy, name = "Scatter")
            area("area", xy, baseline = 1.0)
            bar("bar", xy, baseline = 1.0, width = 0.5)
            heatmap("heatmap", grid)
        }
        val plot = spec.toPlotly(data.snapshot)

        assertEquals(5, plot.data.size)
        assertEquals(ScatterMode.lines, assertIs<Scatter>(plot.data[0]).mode)
        assertEquals(listOf(1.0, 2.0), assertIs<Scatter>(plot.data[0]).x.doubles.toList())
        assertEquals(ScatterMode.markers, assertIs<Scatter>(plot.data[1]).mode)
        assertEquals(FillType.toself, assertIs<Scatter>(plot.data[2]).fill)
        assertEquals(listOf(1.0, 2.0), assertIs<Bar>(plot.data[3]).x.doubles.toList())
        assertEquals(TraceType.heatmap, plot.data[4].type)
    }

    @Test
    fun preservesTimeLogAxesAndBarMode() {
        val start = Instant.parse("2026-08-03T12:00:00Z")
        val end = Instant.parse("2026-08-03T13:00:00Z")
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(listOf(
            space.kscience.maps.charts.ChartPoint(start.toEpochMilliseconds().toDouble(), 1.0),
            space.kscience.maps.charts.ChartPoint(end.toEpochMilliseconds().toDouble(), 10.0),
        )))
        val plot = chart {
            xAxis = ChartAxis("Time", ChartRange(start.toEpochMilliseconds().toDouble(), end.toEpochMilliseconds().toDouble()), 4, ChartScale.Time())
            yAxis = ChartAxis("Log", ChartRange(1.0, 100.0), 5, ChartScale.Log())
            legend = ChartLegend(visible = false, toggleVisibility = false)
            barMode = BarMode.Stack
            line("line", key)
        }.toPlotly(data.snapshot)

        assertEquals(AxisType.date, plot.layout.xaxis.type)
        assertEquals(listOf(start.toString(), end.toString()), plot.data.single().x.strings.toList())
        assertEquals(AxisType.log, plot.layout.yaxis.type)
        assertEquals(PlotlyBarMode.stack, plot.layout.barmode)
        assertEquals(false, plot.layout.showlegend)
    }

    @Test
    fun sharedDatasetUpdatesBothTracesAndKeepsIdentity() = runTest {
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(listOf(space.kscience.maps.charts.ChartPoint(0.0, 0.0))))
        val store = ChartStore(chart {
            line("line", key)
            scatter("scatter", key)
        }, data)
        val binding = store.bindPlotly(this)
        runCurrent()
        val plot = binding.plot
        val line = plot.data[0]
        val scatter = plot.data[1]

        data.append(key, listOf(space.kscience.maps.charts.ChartPoint(1.0, 2.0)))
        runCurrent()

        assertSame(plot, binding.plot)
        assertSame(line, plot.data[0])
        assertSame(scatter, plot.data[1])
        assertEquals(listOf(0.0, 1.0), plot.data[0].x.doubles.toList())
        assertEquals(binding.status.value.dataRevision, binding.appliedDataRevision.value)
        binding.close()
    }

    @Test
    fun unrelatedDatasetDoesNotRewriteTrace() = runTest {
        val data = ChartDataStore()
        val signal = data.addXy("signal", xyData(listOf(space.kscience.maps.charts.ChartPoint(0.0, 1.0))))
        val unrelated = data.addXy("unrelated", xyData(listOf(space.kscience.maps.charts.ChartPoint(0.0, 2.0))))
        val store = ChartStore(chart { line("line", signal) }, data)
        val binding = store.bindPlotly(this)
        runCurrent()
        val trace = binding.plot.data.single()
        data.append(unrelated, listOf(space.kscience.maps.charts.ChartPoint(1.0, 3.0)))
        runCurrent()
        assertSame(trace, binding.plot.data.single())
        assertEquals(listOf(0.0), binding.plot.data.single().x.doubles.toList())
        binding.close()
    }

    @Test
    fun skippedRevisionsResynchronizeFromLatestSnapshot() = runTest {
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(listOf(space.kscience.maps.charts.ChartPoint(0.0, 0.0))))
        val binding = ChartStore(chart { line("line", key) }, data).bindPlotly(this)
        runCurrent()
        data.append(key, listOf(space.kscience.maps.charts.ChartPoint(1.0, 1.0)))
        data.append(key, listOf(space.kscience.maps.charts.ChartPoint(2.0, 4.0)))
        runCurrent()
        assertEquals(listOf(0.0, 1.0, 2.0), binding.plot.data.single().x.doubles.toList())
        assertEquals(listOf(0.0, 1.0, 4.0), binding.plot.data.single().y.doubles.toList())
        assertEquals(data.snapshot.revision, binding.appliedDataRevision.value)
        binding.close()
    }

    @Test
    fun visibilityIsPerView() = runTest {
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(listOf(space.kscience.maps.charts.ChartPoint(0.0, 1.0))))
        val first = ChartStore(chart { line("line", key) }, data)
        val second = ChartStore(chart { line("line", key) }, data)
        val firstBinding = first.bindPlotly(this)
        val secondBinding = second.bindPlotly(this)
        runCurrent()
        first.setLayerVisible("line", false)
        runCurrent()
        assertEquals(Visible.`false`, firstBinding.plot.data.single().visible)
        assertTrue(secondBinding.plot.data.single().visible == Visible.`true`)
        firstBinding.close()
        secondBinding.close()
    }

    @Test
    fun invalidInitialAndLaterStateIsVisibleAndRecovers() = runTest {
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(listOf(space.kscience.maps.charts.ChartPoint(0.0, 0.0))))
        val spec = chart { yAxis = ChartAxis(scale = ChartScale.Log()); line("line", key) }
        val binding = ChartStore(spec, data).bindPlotly(this)
        assertIs<ChartResolution.Invalid>(binding.status.value)
        assertEquals(0, binding.plot.data.size)

        data.replace(key, xyData(listOf(space.kscience.maps.charts.ChartPoint(1.0, 2.0))))
        runCurrent()
        assertIs<ChartResolution.Valid>(binding.status.value)
        assertEquals(1, binding.plot.data.size)
        val goodPlot = binding.plot

        data.replace(key, xyData(listOf(space.kscience.maps.charts.ChartPoint(1.0, -2.0))))
        runCurrent()
        assertIs<ChartResolution.Invalid>(binding.status.value)
        assertSame(goodPlot, binding.plot)
        assertEquals(1, binding.plot.data.size)
        binding.close()
    }

    @Test
    fun changingTraceKindReplacesOnlyTraceObject() = runTest {
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(listOf(space.kscience.maps.charts.ChartPoint(0.0, 1.0))))
        val store = ChartStore(chart { line("signal", key) }, data)
        val binding = store.bindPlotly(this)
        runCurrent()
        val old = binding.plot.data.single()
        store.replaceSpec(chart { bar("signal", key) })
        runCurrent()
        assertIs<Bar>(binding.plot.data.single())
        assertFalse(old === binding.plot.data.single())
        binding.close()
        assertFalse(binding.job.isActive)
    }

    @Test
    fun addingRemovingAndReorderingLayersKeepsMatchingTraceIdentityAndOrder() = runTest {
        val data = ChartDataStore()
        val first = data.addXy("first", xyData(listOf(space.kscience.maps.charts.ChartPoint(1.0, 1.0))))
        val second = data.addXy("second", xyData(listOf(space.kscience.maps.charts.ChartPoint(2.0, 2.0))))
        val third = data.addXy("third", xyData(listOf(space.kscience.maps.charts.ChartPoint(3.0, 3.0))))
        val added = data.addXy("added", xyData(listOf(space.kscience.maps.charts.ChartPoint(4.0, 4.0))))
        val store = ChartStore(
            chart {
                line("first", first)
                line("second", second)
                line("third", third)
            },
            data,
        )
        val binding = store.bindPlotly(this)
        runCurrent()
        val firstTrace = binding.plot.data[0]
        val secondTrace = binding.plot.data[1]
        val thirdTrace = binding.plot.data[2]

        store.replaceSpec(
            chart {
                line("third", third)
                line("first", first)
                line("added", added)
            },
        )
        runCurrent()

        assertEquals(3, binding.plot.data.size)
        assertSame(thirdTrace, binding.plot.data[0])
        assertSame(firstTrace, binding.plot.data[1])
        assertFalse(secondTrace === binding.plot.data[0])
        assertFalse(secondTrace === binding.plot.data[1])
        assertEquals(listOf(3.0), binding.plot.data[0].x.doubles.toList())
        assertEquals(listOf(1.0), binding.plot.data[1].x.doubles.toList())
        assertEquals(listOf(4.0), binding.plot.data[2].x.doubles.toList())

        store.replaceSpec(chart {
            line("first", first)
            line("third", third)
        })
        runCurrent()

        assertEquals(2, binding.plot.data.size)
        assertSame(firstTrace, binding.plot.data[0])
        assertSame(thirdTrace, binding.plot.data[1])
        binding.close()
    }

    @Test
    fun changingAxisScaleRewritesCoordinatesAndLegendVisibility() = runTest {
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(listOf(
            space.kscience.maps.charts.ChartPoint(0.0, 1.0),
            space.kscience.maps.charts.ChartPoint(1.0, 2.0),
        )))
        val store = ChartStore(chart { line("line", key) }, data)
        val binding = store.bindPlotly(this)
        runCurrent()
        val trace = binding.plot.data.single()
        trace.y.doubles = doubleArrayOf(42.0)

        store.replaceSpec(
            chart {
                xAxis = ChartAxis(scale = ChartScale.Time())
                legend = space.kscience.maps.charts.ChartLegend(visible = false)
                line("line", key)
            },
        )
        runCurrent()

        assertSame(trace, binding.plot.data.single())
        assertEquals(listOf("1970-01-01T00:00:00Z", "1970-01-01T00:00:00.001Z"), trace.x.strings.toList())
        assertEquals(listOf(42.0), trace.y.doubles.toList())
        assertEquals(false, trace.showlegend)
        binding.close()
    }

    @Test
    fun styleOnlyUpdatePreservesCoordinatesAndTraceIdentity() = runTest {
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(listOf(
            space.kscience.maps.charts.ChartPoint(0.0, 1.0),
            space.kscience.maps.charts.ChartPoint(1.0, 2.0),
        )))
        val store = ChartStore(chart { line("line", key) }, data)
        val binding = store.bindPlotly(this)
        runCurrent()
        val trace = assertIs<Scatter>(binding.plot.data.single())
        trace.x.doubles = doubleArrayOf(42.0)
        trace.y.doubles = doubleArrayOf(43.0)

        store.replaceSpec(chart {
            line("line", key, style = ChartLineStyle(color = ChartColor(0xFFFF0000u)))
        })
        runCurrent()

        assertSame(trace, binding.plot.data.single())
        assertEquals(listOf(42.0), trace.x.doubles.toList())
        assertEquals(listOf(43.0), trace.y.doubles.toList())
        binding.close()
    }

    @Test
    fun areaCoordinatesPreserveBaselinePolygon() {
        val data = ChartDataStore()
        val key = data.addXy("area", xyData(listOf(
            space.kscience.maps.charts.ChartPoint(1.0, 2.0),
            space.kscience.maps.charts.ChartPoint(2.0, 3.0),
        )))

        val trace = assertIs<Scatter>(chart { area("area", key, baseline = 1.0) }.toPlotly(data.snapshot).data.single())

        assertEquals(listOf(1.0, 2.0, 2.0, 1.0), trace.x.doubles.toList())
        assertEquals(listOf(2.0, 3.0, 1.0, 1.0), trace.y.doubles.toList())
    }

    @Test
    fun barWidthOnlyUpdatePreservesCoordinatesAndUpdatesWidth() = runTest {
        val data = ChartDataStore()
        val key = data.addXy("bars", xyData(listOf(space.kscience.maps.charts.ChartPoint(1.0, 2.0))))
        val store = ChartStore(chart { bar("bars", key, width = 0.5) }, data)
        val binding = store.bindPlotly(this)
        runCurrent()
        val trace = assertIs<Bar>(binding.plot.data.single())
        trace.x.doubles = doubleArrayOf(42.0)
        trace.y.doubles = doubleArrayOf(43.0)

        store.replaceSpec(chart { bar("bars", key, width = 0.75) })
        runCurrent()

        assertSame(trace, binding.plot.data.single())
        assertEquals(0.75, trace.width.toDouble())
        assertEquals(listOf(42.0), trace.x.doubles.toList())
        assertEquals(listOf(43.0), trace.y.doubles.toList())
        binding.close()
    }

    @Test
    fun heatmapAxisOnlyUpdatePreservesGridValues() = runTest {
        val data = ChartDataStore()
        val key = data.addGrid("grid", gridData(listOf(0.0), listOf(1.0), listOf(listOf(2.0))))
        val store = ChartStore(chart { heatmap("grid", key) }, data)
        val binding = store.bindPlotly(this)
        runCurrent()
        val trace = assertIs<Heatmap>(binding.plot.data.single())
        trace.x.doubles = doubleArrayOf(42.0)
        trace.y.doubles = doubleArrayOf(43.0)

        store.replaceSpec(chart {
            xAxis = ChartAxis(scale = ChartScale.Time())
            heatmap("grid", key)
        })
        runCurrent()

        assertSame(trace, binding.plot.data.single())
        assertEquals(listOf(42.0), trace.x.doubles.toList())
        assertEquals(listOf(43.0), trace.y.doubles.toList())
        binding.close()
    }

    @Test
    fun stackBarsUseComputedBases() = runTest {
        val data = ChartDataStore()
        val first = data.addXy("first", xyData(listOf(space.kscience.maps.charts.ChartPoint(1.0, 2.0))))
        val second = data.addXy("second", xyData(listOf(space.kscience.maps.charts.ChartPoint(1.0, 3.0))))
        val plot = chart {
            barMode = BarMode.Stack
            bar("first", first)
            bar("second", second)
        }.toPlotly(data.snapshot)

        assertEquals(listOf(0.0), assertIs<Bar>(plot.data[0]).base.map { it.toDouble() })
        assertEquals(listOf(2.0), assertIs<Bar>(plot.data[1]).base.map { it.toDouble() })
    }

    @Test
    fun stackBasesUsePreviousLayersOnlyForDuplicateXAndDifferentBaselines() {
        val data = ChartDataStore()
        val first = data.addXy("first", xyData(listOf(
            space.kscience.maps.charts.ChartPoint(1.0, 3.0),
            space.kscience.maps.charts.ChartPoint(1.0, 4.0),
            space.kscience.maps.charts.ChartPoint(2.0, -1.0),
        )))
        val second = data.addXy("second", xyData(listOf(
            space.kscience.maps.charts.ChartPoint(1.0, 12.0),
            space.kscience.maps.charts.ChartPoint(1.0, -2.0),
            space.kscience.maps.charts.ChartPoint(2.0, -3.0),
        )))

        val plot = chart {
            barMode = BarMode.Stack
            bar("first", first, baseline = 1.0)
            bar("second", second, baseline = 10.0)
        }.toPlotly(data.snapshot)

        assertEquals(listOf(1.0, 1.0, 1.0), assertIs<Bar>(plot.data[0]).base.map { it.toDouble() })
        assertEquals(listOf(6.0, 10.0, -1.0), assertIs<Bar>(plot.data[1]).base.map { it.toDouble() })
    }

    @Test
    fun hiddenStackBarUsesOwnBaselineAndDoesNotContribute() {
        val data = ChartDataStore()
        val first = data.addXy("first", xyData(listOf(space.kscience.maps.charts.ChartPoint(1.0, 2.0))))
        val hidden = data.addXy("hidden", xyData(listOf(space.kscience.maps.charts.ChartPoint(1.0, 5.0))))
        val third = data.addXy("third", xyData(listOf(space.kscience.maps.charts.ChartPoint(1.0, 3.0))))

        val plot = chart {
            barMode = BarMode.Stack
            bar("first", first)
            bar("hidden", hidden, baseline = 7.0, visible = false)
            bar("third", third)
        }.toPlotly(data.snapshot)

        assertEquals(listOf(7.0), assertIs<Bar>(plot.data[1]).base.map { it.toDouble() })
        assertEquals(listOf(2.0), assertIs<Bar>(plot.data[2]).base.map { it.toDouble() })
    }

    @Test
    fun hidingStackLayerRecalculatesDependentBasesWithoutRewritingCoordinates() = runTest {
        val data = ChartDataStore()
        val first = data.addXy("first", xyData(listOf(space.kscience.maps.charts.ChartPoint(1.0, 2.0))))
        val second = data.addXy("second", xyData(listOf(space.kscience.maps.charts.ChartPoint(1.0, 3.0))))
        val store = ChartStore(chart {
            barMode = BarMode.Stack
            bar("first", first)
            bar("second", second)
            line("line", second)
        }, data)
        val binding = store.bindPlotly(this)
        runCurrent()
        val secondBar = assertIs<Bar>(binding.plot.data[1])
        val line = assertIs<Scatter>(binding.plot.data[2])
        secondBar.x.doubles = doubleArrayOf(42.0)
        secondBar.y.doubles = doubleArrayOf(43.0)
        line.x.doubles = doubleArrayOf(44.0)
        line.y.doubles = doubleArrayOf(45.0)

        store.setLayerVisible("first", false)
        runCurrent()

        assertSame(secondBar, binding.plot.data[1])
        assertSame(line, binding.plot.data[2])
        assertEquals(listOf(42.0), secondBar.x.doubles.toList())
        assertEquals(listOf(43.0), secondBar.y.doubles.toList())
        assertEquals(listOf(0.0), secondBar.base.map { it.toDouble() })
        assertEquals(listOf(44.0), line.x.doubles.toList())
        assertEquals(listOf(45.0), line.y.doubles.toList())

        store.setLayerVisible("first", true)
        runCurrent()

        assertEquals(listOf(2.0), secondBar.base.map { it.toDouble() })
        assertEquals(listOf(42.0), secondBar.x.doubles.toList())
        assertEquals(listOf(43.0), secondBar.y.doubles.toList())
        binding.close()
    }

    @Test
    fun stackStyleOnlyUpdateDoesNotRewriteBases() = runTest {
        val data = ChartDataStore()
        val first = data.addXy("first", xyData(listOf(space.kscience.maps.charts.ChartPoint(1.0, 2.0))))
        val second = data.addXy("second", xyData(listOf(space.kscience.maps.charts.ChartPoint(1.0, 3.0))))
        val store = ChartStore(chart {
            barMode = BarMode.Stack
            bar("first", first)
            bar("second", second)
        }, data)
        val binding = store.bindPlotly(this)
        runCurrent()
        val secondTrace = assertIs<Bar>(binding.plot.data[1])
        secondTrace.base = listOf(42.0)

        store.replaceSpec(chart {
            barMode = BarMode.Stack
            bar("first", first)
            bar("second", second, style = ChartBarStyle(color = ChartColor(0xFFFF0000u)))
        })
        runCurrent()

        assertSame(secondTrace, binding.plot.data[1])
        assertEquals(listOf(42.0), secondTrace.base.map { it.toDouble() })
        binding.close()
    }
}
