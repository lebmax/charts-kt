package research

import org.jetbrains.kotlinx.kandy.dsl.plot
import org.jetbrains.kotlinx.kandy.ir.Plot
import org.jetbrains.kotlinx.kandy.letsplot.export.save
import org.jetbrains.kotlinx.kandy.letsplot.layers.bars
import org.jetbrains.kotlinx.kandy.letsplot.layers.line
import org.jetbrains.kotlinx.kandy.letsplot.layers.points
import org.jetbrains.kotlinx.kandy.letsplot.layers.tiles
import org.jetbrains.kotlinx.kandy.letsplot.translator.toLetsPlot
import org.jetbrains.kotlinx.kandy.letsplot.x
import org.jetbrains.kotlinx.kandy.letsplot.y
import org.jetbrains.kotlinx.kandy.util.color.Color
import org.jetbrains.letsPlot.intern.toSpec
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class KandyProbeTest {
    @Test
    fun recordSelectorsAreProjectedToNamedNumericColumns() {
        val records = Fixtures.measurements()
        val timeMs = records.map(Measurement::timeMs)
        val values = records.map(Measurement::value)
        val dataset: Map<String, List<*>> = mapOf(
            "timeMs" to timeMs,
            "value" to values
        )

        val chart = plot(dataset) {
            line {
                x("timeMs")
                y("value")
            }
        }

        val specData = chart.specData()
        assertEquals(timeMs.map(Long::toDouble), specData["timeMs"])
        assertEquals(values, specData["value"])
        assertEquals(1024, (specData["timeMs"] as List<*>).size)
        val arrayChart = plot(mapOf(
            "timeMs" to DoubleArray(records.size) { records[it].timeMs.toDouble() }.toList(),
            "value" to DoubleArray(records.size) { records[it].value }.toList()
        )) {
            line { x("timeMs"); y("value") }
        }
        assertEquals(specData, arrayChart.specData())
        val layer = (chart.toLetsPlot().toSpec()["layers"] as List<*>).single() as Map<*, *>
        assertEquals(mapOf("x" to "timeMs", "y" to "value"), layer["mapping"])
    }

    @Test
    fun withDataKeepsSameNamedEqualSizedDatasetsSeparate() {
        val records = Fixtures.measurements()
        val timeMs = records.map(Measurement::timeMs)
        val valuesA = records.map(Measurement::value)
        val valuesB = records.map { it.value + 100.0 }
        val datasetA: Map<String, List<*>> = mapOf("samples" to timeMs, "signal" to valuesA)
        val datasetB: Map<String, List<*>> = mapOf("samples" to timeMs, "signal" to valuesB)

        val chart = plot(datasetA) {
            line {
                x("samples")
                y("signal")
            }
            withData(datasetB) {
                line {
                    x("samples")
                    y("signal")
                }
            }
        }

        assertEquals(2, chart.datasets.size)
        assertEquals(listOf(0, 1), chart.layers.map { it.datasetIndex })

        val spec = chart.toLetsPlot().toSpec()
        val mainData = spec["data"] as Map<*, *>
        val layerSpecs = spec["layers"] as List<*>
        assertEquals(mapOf("samples" to timeMs.map(Long::toDouble), "signal" to valuesA), mainData)
        assertEquals(mapOf("samples" to timeMs.map(Long::toDouble), "signal" to valuesB), (layerSpecs[1] as Map<*, *>)["data"])
    }

    @Test
    fun separateStaticPlotsKeepIndependentGeomAndStyleSettings() {
        val records = Fixtures.measurements()
        val dataset: Map<String, List<*>> = mapOf(
            "timeMs" to records.map(Measurement::timeMs),
            "value" to records.map(Measurement::value)
        )

        val linePlot = plot(dataset) {
            line {
                x("timeMs")
                y("value")
                color = Color.hex(0x336699)
                width = 1.5
            }
        }
        val pointsPlot = plot(dataset) {
            points {
                x("timeMs")
                y("value")
                color = Color.hex(0xCC3333)
                size = 3.0
            }
        }

        val expected = mapOf("timeMs" to records.map { it.timeMs.toDouble() }, "value" to records.map { it.value })
        assertEquals(expected, linePlot.specData())
        assertEquals(expected, pointsPlot.specData())
        assertNotEquals(linePlot.layers.single().geom, pointsPlot.layers.single().geom)
        assertNotEquals(linePlot.layers.single().settings, pointsPlot.layers.single().settings)
        assertTrue(linePlot.layers.single().settings.isNotEmpty())
        assertTrue(pointsPlot.layers.single().settings.isNotEmpty())
    }

    @Test
    fun mutableInputCanBeRolledAndRebuiltByCallerCode() {
        val records = Fixtures.measurements().toMutableList()
        val timeMs = records.mapTo(mutableListOf()) { it.timeMs }
        val values = records.mapTo(mutableListOf()) { it.value }
        val initialDataset: Map<String, List<*>> = mapOf("timeMs" to timeMs, "value" to values)
        val initialPlot = plot(initialDataset) {
            line {
                x("timeMs")
                y("value")
            }
        }
        assertEquals(timeMs.map(Long::toDouble), initialPlot.specData()["timeMs"])
        var rollingPlot = initialPlot
        for (batch in Fixtures.batches()) {
            records.addAll(batch)
            val rollingWindow = records.takeLast(2048)
            val rollingDataset: Map<String, List<*>> = mapOf(
                "timeMs" to rollingWindow.map(Measurement::timeMs),
                "value" to rollingWindow.map(Measurement::value)
            )
            rollingPlot = plot(rollingDataset) {
                line {
                    x("timeMs")
                    y("value")
                }
            }
            assertEquals(rollingWindow.map { it.timeMs.toDouble() }, rollingPlot.specData()["timeMs"])
            assertEquals(rollingWindow.map(Measurement::value), rollingPlot.specData()["value"])
        }
        val rollingTimes = rollingPlot.specData()["timeMs"] as List<*>
        assertEquals(2048, rollingTimes.size)
        assertEquals(2176.0, rollingTimes.first())
        assertEquals(4223.0, rollingTimes.last())

        val replacement = Fixtures.measurements(startId = 10000, count = 512)
        val replacementDataset: Map<String, List<*>> = mapOf(
            "timeMs" to replacement.map(Measurement::timeMs),
            "value" to replacement.map(Measurement::value)
        )
        val replacementPlot = plot(replacementDataset) {
            line {
                x("timeMs")
                y("value")
            }
        }
        assertEquals(replacement.map { it.timeMs.toDouble() }, replacementPlot.specData()["timeMs"])
        assertEquals(replacement.map(Measurement::value), replacementPlot.specData()["value"])
    }

    @Test
    fun externalDoubleColumnMutationIsObservedThroughThePublicSpec() {
        val records = Fixtures.measurements()
        val values = records.map(Measurement::value).toMutableList()
        val chart = plot(mapOf("timeMs" to records.map { it.timeMs.toDouble() }, "value" to values)) {
            line { x("timeMs"); y("value") }
        }
        assertEquals(-8.0, (chart.specData()["value"] as List<*>).first())
        values[0] = 999.0
        val after = chart.specData()["value"] as List<*>
        assertEquals(999.0, after.first())
        assertEquals(1024, after.size)
        assertEquals(records.drop(1).map(Measurement::value), after.drop(1))
    }

    @Test
    fun tilesAcceptFlattenedGridCoordinatesAndNullableValues() {
        val xCells = Fixtures.gridY.flatMap { Fixtures.gridX }
        val yCells = Fixtures.gridY.flatMap { y -> List(Fixtures.gridX.size) { y } }
        val zCells = Fixtures.gridZ.flatten()
        val dataset: Map<String, List<*>> = mapOf("x" to xCells, "y" to yCells, "z" to zCells)

        val chart = plot(dataset) {
            tiles {
                x("x")
                y("y")
                fillColor("z")
            }
        }

        val specData = chart.specData()
        assertEquals(xCells, specData["x"])
        assertEquals(yCells, specData["y"])
        assertEquals(zCells, specData["z"])
        assertEquals(6, (specData["z"] as List<*>).size)
        assertEquals(null, (specData["z"] as List<*>)[1])
        assertEquals(3, chart.layers.single().mappings.size)
    }

    @Test
    fun precomputedHistogramCountsMapToBarsWithBinWidths() {
        val bins = Fixtures.histogramEdges.zipWithNext()
        val centers = bins.map { (left, right) -> (left + right) / 2.0 }
        val widths = bins.map { (left, right) -> right - left }
        val counts = Fixtures.histogramCounts()
        val dataset: Map<String, List<*>> = mapOf(
            "center" to centers,
            "width" to widths,
            "count" to counts
        )

        val chart = plot(dataset) {
            bars {
                x("center")
                y("count")
                width("width")
            }
        }

        val specData = chart.specData()
        assertEquals(listOf(3.0, 4.0, 2.0), specData["count"])
        assertEquals(centers, specData["center"])
        assertEquals(widths, specData["width"])
        val layerSpec = (chart.toLetsPlot().toSpec()["layers"] as List<*>).single() as Map<*, *>
        assertEquals("bar", layerSpec["geom"])
    }

    @Test
    fun plotCanExportSvgAndHtmlUnderBuildResearch() {
        val records = Fixtures.measurements()
        val chart = plot(
            mapOf(
                "x" to records.map { it.timeMs.toDouble() },
                "y" to records.map(Measurement::value)
            )
        ) {
            line {
                x("x")
                y("y")
            }
        }
        val outputDirectory = Path.of("build", "research")
        Files.createDirectories(outputDirectory)

        val svgPath = chart.save("kandy-probe.svg", path = outputDirectory.toString())
        val htmlPath = chart.save("kandy-probe.html", path = outputDirectory.toString())
        val svg = Files.readString(Path.of(svgPath))
        val html = Files.readString(Path.of(htmlPath))

        assertTrue(svg.contains("<svg"))
        assertTrue(html.contains("<iframe"))
        assertTrue(html.contains("srcdoc="))
        assertTrue(html.contains("lets-plot@v4.7.3"))
    }
}

private fun Plot.specData(): Map<*, *> =
    toLetsPlot().toSpec()["data"] as Map<*, *>
