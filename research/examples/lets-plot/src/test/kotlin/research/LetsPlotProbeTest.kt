package research

import org.jetbrains.letsPlot.export.ggsave
import org.jetbrains.letsPlot.geom.geomLine
import org.jetbrains.letsPlot.geom.geomPoint
import org.jetbrains.letsPlot.geom.geomRect
import org.jetbrains.letsPlot.geom.geomTile
import org.jetbrains.letsPlot.ggplot
import org.jetbrains.letsPlot.intern.toSpec
import org.jetbrains.letsPlot.scale.scaleXContinuous
import org.jetbrains.letsPlot.scale.scaleYContinuous
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LetsPlotProbeTest {
    @Test
    fun s01PrimitiveArraysAndProjectedRecordsReachLineSpec() {
        val records = Fixtures.measurements(startId = 0, count = 1024)
        val expectedTime = records.map { it.timeMs.toDouble() }
        val expectedValue = records.map { it.value }

        val arrays = mapOf<String, Any>(
            "timeMs" to records.map { it.timeMs }.toLongArray(),
            "value" to expectedValue.toDoubleArray()
        )
        val projectedRecords = mapOf<String, Any>(
            "timeMs" to records.map { it.timeMs },
            "value" to records.map { it.value }
        )

        val arraySpec = linePlot(arrays).toSpec()
        val recordSpec = linePlot(projectedRecords).toSpec()

        assertEquals(expectedTime, column(arraySpec, "timeMs"))
        assertEquals(expectedValue, column(arraySpec, "value"))
        assertEquals(expectedTime, column(recordSpec, "timeMs"))
        assertEquals(expectedValue, column(recordSpec, "value"))
        assertEquals("line", layers(arraySpec).single()["geom"])
        assertEquals("line", layers(recordSpec).single()["geom"])
        assertEquals(mapOf("x" to "timeMs", "y" to "value"), layers(arraySpec).single()["mapping"])
    }

    @Test
    fun s02SeparatelyBuiltViewsKeepTheirOwnScalesAndStyles() {
        val records = Fixtures.measurements()
        val sharedColumns = mapOf<String, Any>(
            "timeMs" to records.map { it.timeMs },
            "value" to records.map { it.value }
        )

        val lineView = (
            ggplot(sharedColumns) +
                geomLine(color = "#CC3333") { x = "timeMs"; y = "value" } +
                scaleXContinuous(limits = 128L to 512L) +
                scaleYContinuous(limits = -10 to 10)
            ).toSpec()
        val pointView = (
            ggplot(sharedColumns) +
                geomPoint(color = "#336699") { x = "timeMs"; y = "value" } +
                scaleXContinuous(limits = 0L to 2047L) +
                scaleYContinuous(limits = -12 to 12)
            ).toSpec()

        assertEquals("#CC3333", layers(lineView).single()["color"])
        assertEquals("#336699", layers(pointView).single()["color"])
        assertEquals(listOf(128.0, 512.0), scaleLimits(lineView, "x"))
        assertEquals(listOf(-10.0, 10.0), scaleLimits(lineView, "y"))
        assertEquals(listOf(0.0, 2047.0), scaleLimits(pointView, "x"))
        assertEquals(listOf(-12.0, 12.0), scaleLimits(pointView, "y"))
        assertEquals(records.map { it.value }, column(lineView, "value"))
        assertEquals(records.map { it.value }, column(pointView, "value"))
    }

    @Test
    fun s03LayerOwnedDataComposeWithoutRewritingOriginalBindings() {
        val sourceA = Fixtures.measurements()
        val sourceB = sourceA.map { it.copy(value = it.value + 100.0) }
        val columnsA = measurementColumns(sourceA)
        val columnsB = measurementColumns(sourceB)

        val layerA = geomLine(data = columnsA) { x = "timeMs"; y = "value" }
        val layerB = geomPoint(data = columnsB) { x = "timeMs"; y = "value" }
        val plotA = ggplot() + layerA
        val plotB = ggplot() + layerB
        val combinedSpec = (plotA + layerB).toSpec()

        assertEquals(2, layers(combinedSpec).size)
        assertEquals(sourceA.map { it.value }, layerColumn(combinedSpec, 0, "value"))
        assertEquals(sourceB.map { it.value }, layerColumn(combinedSpec, 1, "value"))
        assertEquals(sourceA.map { it.id.toDouble() }, layerColumn(plotA.toSpec(), 0, "id"))
        assertEquals(sourceB.map { it.id.toDouble() }, layerColumn(plotB.toSpec(), 0, "id"))
        assertEquals(sourceA.map { it.value }, columnsA["value"])
        assertEquals(sourceB.map { it.value }, columnsB["value"])
    }

    @Test
    fun s04MutableInputUsesCallerRebuildAndRollingProjection() {
        val externalRows = Fixtures.measurements().toMutableList()
        val initialSpec = linePlot(measurementColumns(externalRows)).toSpec()
        assertEquals(1024, column(initialSpec, "id").size)

        externalRows[0] = externalRows[0].copy(value = 77.0)
        val changedInputSpec = linePlot(measurementColumns(externalRows)).toSpec()
        assertEquals(77.0, column(changedInputSpec, "value").first())

        var acceptedRows = externalRows.size
        var rollingSpec = changedInputSpec
        for (batch in Fixtures.batches()) {
            assertEquals(100, batch.size)
            externalRows.addAll(batch)
            acceptedRows += batch.size
            if (externalRows.size > 2048) {
                externalRows.subList(0, externalRows.size - 2048).clear()
            }
            rollingSpec = linePlot(measurementColumns(externalRows)).toSpec()
        }

        assertEquals(4224, acceptedRows)
        assertEquals(2048, column(rollingSpec, "id").size)
        assertEquals(2176.0, column(rollingSpec, "id").first())
        assertEquals(4223.0, column(rollingSpec, "id").last())

        externalRows.clear()
        externalRows.addAll(Fixtures.measurements(startId = 10000, count = 512))
        val replacementSpec = linePlot(measurementColumns(externalRows)).toSpec()

        assertEquals(512, column(replacementSpec, "id").size)
        assertEquals(10000.0, column(replacementSpec, "id").first())
        assertEquals(10511.0, column(replacementSpec, "id").last())
    }

    @Test
    fun s04DoubleColumnMutationIsVisibleThroughThePreviouslyCreatedSpec() {
        val values = Fixtures.measurements().map { it.value }.toMutableList()
        val data = mapOf("timeMs" to List(1024) { it.toDouble() }, "value" to values)
        val plot = linePlot(data)
        val before = plot.toSpec()
        assertEquals(-8.0, column(before, "value").first())
        values[0] = 999.0
        assertEquals(999.0, column(before, "value").first())
        assertEquals(999.0, column(plot.toSpec(), "value").first())
    }

    @Test
    fun s06GridTileSpecPreservesNullAndSamplePositions() {
        val xPositions = Fixtures.gridY.flatMap { Fixtures.gridX }
        val yPositions = Fixtures.gridY.flatMap { rowY -> List(Fixtures.gridX.size) { rowY } }
        val z = Fixtures.gridZ.flatten()
        val gridData = mapOf<String, Any>("x" to xPositions, "y" to yPositions, "z" to z)
        val spec = (ggplot(gridData) + geomTile { x = "x"; y = "y"; fill = "z" }).toSpec()

        assertEquals("tile", layers(spec).single()["geom"])
        assertEquals(mapOf("x" to "x", "y" to "y", "fill" to "z"), layers(spec).single()["mapping"])
        assertEquals(xPositions, column(spec, "x"))
        assertEquals(yPositions, column(spec, "y"))
        assertEquals(Fixtures.gridZ.flatten(), column(spec, "z"))
        assertEquals(null, column(spec, "z")[1])
    }

    @Test
    fun s06UserBinningTransformsCountsIntoRectBars() {
        val edges = Fixtures.histogramEdges
        val counts = Fixtures.histogramCounts()
        val bars = mapOf<String, Any>(
            "xmin" to edges.dropLast(1),
            "xmax" to edges.drop(1),
            "ymin" to List(counts.size) { 0 },
            "ymax" to counts
        )
        val spec = (
            ggplot(bars) +
                geomRect(fill = "#336699") {
                    xmin = "xmin"
                    xmax = "xmax"
                    ymin = "ymin"
                    ymax = "ymax"
                }
            ).toSpec()

        assertEquals(listOf(3, 4, 2), counts)
        assertEquals("rect", layers(spec).single()["geom"])
        assertEquals(edges.dropLast(1), column(spec, "xmin"))
        assertEquals(edges.drop(1), column(spec, "xmax"))
        assertEquals(listOf(3.0, 4.0, 2.0), column(spec, "ymax"))
    }

    @Test
    fun svgExportWritesHeadlessFileThroughPublicJvmApi() {
        val plot = linePlot(measurementColumns(Fixtures.measurements()))
        val outputDir = Path.of("build/research").toAbsolutePath()
        Files.createDirectories(outputDir)
        val outputFile = outputDir.resolve("probe.svg")

        val exportedPath = ggsave(
            plot = plot,
            filename = outputFile.fileName.toString(),
            path = outputDir.toString(),
            w = 640,
            h = 360,
            unit = "px"
        )
        val svg = Files.readString(outputFile)

        assertEquals(outputFile.toRealPath().toString(), exportedPath)
        assertTrue(svg.contains("<svg"))
        assertTrue(svg.contains("</svg>"))
        assertTrue(svg.length > 1024)
    }

    private fun linePlot(data: Map<*, *>) =
        ggplot(data) + geomLine { x = "timeMs"; y = "value" }

    private fun measurementColumns(rows: List<Measurement>): Map<String, Any> = mapOf(
        "id" to rows.map { it.id },
        "timeMs" to rows.map { it.timeMs },
        "value" to rows.map { it.value }
    )

    @Suppress("UNCHECKED_CAST")
    private fun column(spec: Map<String, Any>, name: String): List<Any?> =
        (spec.getValue("data") as Map<String, List<Any?>>).getValue(name)

    @Suppress("UNCHECKED_CAST")
    private fun layerColumn(spec: Map<String, Any>, index: Int, name: String): List<Any?> =
        (layers(spec)[index].getValue("data") as Map<String, List<Any?>>).getValue(name)

    @Suppress("UNCHECKED_CAST")
    private fun layers(spec: Map<String, Any>): List<Map<String, Any>> =
        spec.getValue("layers") as List<Map<String, Any>>

    @Suppress("UNCHECKED_CAST")
    private fun scaleLimits(spec: Map<String, Any>, aesthetic: String): List<Any> =
        (spec.getValue("scales") as List<Map<String, Any>>)
            .single { it["aesthetic"] == aesthetic }
            .getValue("limits") as List<Any>
}
