package space.kscience.maps.charts.plotly

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame
import space.kscience.maps.charts.ChartAxis
import space.kscience.maps.charts.ChartColor
import space.kscience.maps.charts.ChartDataStore
import space.kscience.maps.charts.ChartLength
import space.kscience.maps.charts.ChartLegend
import space.kscience.maps.charts.ChartLineStyle
import space.kscience.maps.charts.ChartPoint
import space.kscience.maps.charts.ChartResolution
import space.kscience.maps.charts.ChartScale
import space.kscience.maps.charts.ChartStore
import space.kscience.maps.charts.ChartTheme
import space.kscience.maps.charts.chart
import space.kscience.maps.charts.xyData
import space.kscience.plotly.models.FillType
import space.kscience.plotly.models.Scatter
import space.kscience.plotly.models.ScatterMode
import space.kscience.plotly.models.Visible

@OptIn(ExperimentalCoroutinesApi::class)
class PlotlyPresentationDiffTest {
    @Test
    fun colorOnlyUpdatePreservesCoordinateValuesSentinelsAndSourceSnapshot() = runTest {
        val data = ChartDataStore()
        val key = data.addXy(
            "signal",
            xyData(listOf(ChartPoint(0.0, 1.0), ChartPoint(1.0, 2.0))),
        )
        val initialSpec = chart { line("series", key) }
        val sourceSnapshot = data.snapshot
        val store = ChartStore(initialSpec, data)
        val binding = store.bindPlotly(this)
        try {
            runCurrent()
            val trace = assertIs<Scatter>(binding.plot.data.single())
            val xSentinel = doubleArrayOf(42.0)
            val ySentinel = doubleArrayOf(43.0)
            trace.x.doubles = xSentinel
            trace.y.doubles = ySentinel
            val xValue = trace.x.value
            val yValue = trace.y.value

            store.replaceSpec(
                chart {
                    line("series", key, style = ChartLineStyle(color = ChartColor(0xFFEF553Bu)))
                },
            )
            runCurrent()

            assertSame(trace, binding.plot.data.single())
            assertSame(xValue, trace.x.value)
            assertSame(yValue, trace.y.value)
            assertEquals("#ef553b", trace.line.color.string)
            assertContentEquals(xSentinel, trace.x.doubles)
            assertContentEquals(ySentinel, trace.y.doubles)
            assertSame(sourceSnapshot, assertIs<ChartResolution.Valid>(binding.status.value).chart.snapshot)
        } finally {
            binding.close()
        }
    }

    @Test
    fun equivalentSpecIsAcknowledgedWithoutResettingExternalPresentation() = runTest {
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(listOf(ChartPoint(0, 1))))
        val spec = chart { line("line", key) }
        val store = ChartStore(spec, data)
        val binding = store.bindPlotly(this)
        try {
            runCurrent()
            val trace = binding.plot.data.single()
            trace.name = "external"
            val next = chart { line("line", key) }
            store.replaceSpec(next)
            runCurrent()
            assertSame(next, binding.status.value.spec)
            assertSame(trace, binding.plot.data.single())
            assertEquals("external", trace.name)
        } finally {
            binding.close()
        }
    }

    @Test
    fun alphaAndStrokeChangesUpdateLinePresentation() = runTest {
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(listOf(ChartPoint(0.0, 1.0))))
        val store = ChartStore(chart { line("series", key) }, data)
        val binding = store.bindPlotly(this)
        try {
            runCurrent()
            val trace = assertIs<Scatter>(binding.plot.data.single())
            store.replaceSpec(
                chart {
                    line(
                        "series",
                        key,
                        style = ChartLineStyle(
                            color = ChartColor(0xFF123456u),
                            strokeWidth = ChartLength(4f),
                            alpha = 0.5f,
                        ),
                    )
                },
            )
            runCurrent()

            assertSame(trace, binding.plot.data.single())
            assertEquals("rgba(18,52,86,0.5)", trace.line.color.string)
            assertEquals(4.0, trace.line.width.toDouble())
        } finally {
            binding.close()
        }
    }

    @Test
    fun nameVisibilityLegendAndSelectionThemeChangesUpdateTraceFields() = runTest {
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(listOf(ChartPoint(0.0, 1.0))))
        val store = ChartStore(chart { line("series", key) }, data)
        val binding = store.bindPlotly(this)
        try {
            runCurrent()
            val trace = assertIs<Scatter>(binding.plot.data.single())
            store.replaceSpec(
                chart {
                    legend = ChartLegend(visible = false)
                    theme = ChartTheme(selection = ChartColor(0xFF00CC96u))
                    line("series", key, visible = false, name = "renamed series")
                },
            )
            runCurrent()

            assertSame(trace, binding.plot.data.single())
            assertEquals("renamed series", trace.name)
            assertEquals(Visible.`false`, trace.visible)
            assertEquals(false, trace.showlegend)
            assertEquals("#00cc96", trace.selected.marker.color.string)
        } finally {
            binding.close()
        }
    }

    @Test
    fun colorToggleRestoresCanonicalNameAndVisibilityAfterExternalMutation() = runTest {
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(listOf(ChartPoint(0.0, 1.0))))
        val store = ChartStore(
            chart {
                line("series", key, visible = false, name = "canonical name")
            },
            data,
        )
        val binding = store.bindPlotly(this)
        try {
            runCurrent()
            val trace = assertIs<Scatter>(binding.plot.data.single())
            trace.name = "external name"
            trace.visible = Visible.`true`

            store.replaceSpec(
                chart {
                    line(
                        "series",
                        key,
                        style = ChartLineStyle(color = ChartColor(0xFF00CC96u)),
                        visible = false,
                        name = "canonical name",
                    )
                },
            )
            runCurrent()

            assertSame(trace, binding.plot.data.single())
            assertEquals("canonical name", trace.name)
            assertEquals(Visible.`false`, trace.visible)
        } finally {
            binding.close()
        }
    }

    @Test
    fun invalidSpecReplacementIsRejectedSynchronouslyWithoutChangingState() = runTest {
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(listOf(ChartPoint(0.0, 0.0))))
        val initialSpec = chart { line("series", key) }
        val store = ChartStore(initialSpec, data)
        val binding = store.bindPlotly(this)
        try {
            runCurrent()
            val trace = binding.plot.data.single()
            val status = binding.status.value
            val invalidSpec = chart {
                yAxis = ChartAxis(scale = ChartScale.Log())
                line("series", key)
            }

            assertFailsWith<IllegalArgumentException> { store.replaceSpec(invalidSpec) }

            assertSame(initialSpec, store.spec.value)
            assertSame(trace, binding.plot.data.single())
            assertSame(status, binding.status.value)
        } finally {
            binding.close()
        }
    }

    @Test
    fun simultaneousDataAndStyleUpdateReconcilesLatestCoordinates() = runTest {
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(listOf(ChartPoint(0.0, 1.0))))
        val store = ChartStore(
            chart {
                line("line", key)
                scatter("stable", key)
            },
            data,
        )
        val binding = store.bindPlotly(this)
        try {
            runCurrent()
            val line = assertIs<Scatter>(binding.plot.data[0])
            val stableScatter = binding.plot.data[1]
            data.append(key, listOf(ChartPoint(1.0, 2.0)))
            store.replaceSpec(
                chart {
                    line(
                        "line",
                        key,
                        style = ChartLineStyle(
                            color = ChartColor(0xFFEF553Bu),
                            strokeWidth = ChartLength(3f),
                            alpha = 0.25f,
                        ),
                    )
                    scatter("stable", key)
                },
            )
            runCurrent()

            assertSame(line, binding.plot.data[0])
            assertSame(stableScatter, binding.plot.data[1])
            assertContentEquals(doubleArrayOf(0.0, 1.0), line.x.doubles)
            assertContentEquals(doubleArrayOf(1.0, 2.0), line.y.doubles)
            assertEquals("rgba(239,85,59,0.25)", line.line.color.string)
            assertEquals(3.0, line.line.width.toDouble())
            assertSame(data.snapshot, assertIs<ChartResolution.Valid>(binding.status.value).chart.snapshot)
        } finally {
            binding.close()
        }
    }

    @Test
    fun lineToAreaUpdateKeepsStableScatterAndRewritesAreaCoordinatesAndFill() = runTest {
        val data = ChartDataStore()
        val key = data.addXy(
            "signal",
            xyData(listOf(ChartPoint(1.0, 2.0), ChartPoint(2.0, 3.0))),
        )
        val store = ChartStore(
            chart {
                line("changing", key)
                scatter("stable", key)
            },
            data,
        )
        val binding = store.bindPlotly(this)
        try {
            runCurrent()
            val changingTrace = assertIs<Scatter>(binding.plot.data[0])
            val stableScatter = assertIs<Scatter>(binding.plot.data[1])
            val stableX = doubleArrayOf(42.0)
            val stableY = doubleArrayOf(43.0)
            stableScatter.x.doubles = stableX
            stableScatter.y.doubles = stableY

            store.replaceSpec(
                chart {
                    area("changing", key, baseline = 1.0)
                    scatter("stable", key)
                },
            )
            runCurrent()

            assertSame(changingTrace, binding.plot.data[0])
            assertSame(stableScatter, binding.plot.data[1])
            assertEquals(ScatterMode.lines, changingTrace.mode)
            assertEquals(FillType.toself, changingTrace.fill)
            assertContentEquals(doubleArrayOf(1.0, 2.0, 2.0, 1.0), changingTrace.x.doubles)
            assertContentEquals(doubleArrayOf(2.0, 3.0, 1.0, 1.0), changingTrace.y.doubles)
            assertContentEquals(stableX, stableScatter.x.doubles)
            assertContentEquals(stableY, stableScatter.y.doubles)
        } finally {
            binding.close()
        }
    }
}
