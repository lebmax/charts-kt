package research

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import space.kscience.dataforge.meta.Value
import space.kscience.plotly.Plot
import space.kscience.plotly.models.Bar
import space.kscience.plotly.models.Heatmap
import space.kscience.plotly.models.Scatter
import space.kscience.plotly.models.ScatterMode
import space.kscience.plotly.models.Visible
import space.kscience.plotly.toHTMLPage
import space.kscience.plotly.toJsonString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PlotlyProbeTest {
    @Test
    fun s01_recordsAndPrimitiveArraysProduceTheSameCoordinates() {
        val records = Fixtures.measurements()
        val projected = trace(records)
        val arrays = Scatter().apply {
            x.doubles = DoubleArray(records.size) { records[it].timeMs.toDouble() }
            y.doubles = DoubleArray(records.size) { records[it].value }
        }
        assertEquals(1024, projected.x.doubles.size)
        assertEquals(0.0, projected.x.doubles.first())
        assertEquals(-5.0, projected.y.doubles.last())
        assertEquals(projected.x.doubles.toList(), arrays.x.doubles.toList())
        assertEquals(projected.y.doubles.toList(), arrays.y.doubles.toList())
    }

    @Test
    fun s02_externalOwnerNeedsExplicitAssignmentsToBothViews() {
        val records = Fixtures.measurements().toMutableList()
        val first = trace(records)
        val second = trace(records).apply { mode = ScatterMode.markers }
        val firstPlot = Plot().apply { addTrace(first) }
        val secondPlot = Plot().apply { addTrace(second) }
        firstPlot.layout.xaxis.range(128.0..512.0)
        firstPlot.layout.yaxis.range(-10.0..10.0)
        secondPlot.layout.xaxis.range(0.0..2047.0)
        secondPlot.layout.yaxis.range(-12.0..12.0)
        first.line.color("#336699")
        second.marker.color("#336699")
        val secondBefore = secondPlot.toJsonString()
        first.line.color("#CC3333")
        first.visible = Visible.`false`
        records.addAll(Fixtures.measurements(1024, 100))
        assertEquals(secondBefore, secondPlot.toJsonString())
        assertEquals(1024, first.x.doubles.size)
        assertEquals(1024, second.x.doubles.size)
        assign(first, records)
        assertEquals(1124, first.x.doubles.size)
        assertEquals(1024, second.x.doubles.size)
        assign(second, records)
        assertEquals(1124, second.x.doubles.size)
        assertEquals(Visible.`true`, second.visible)
        assertEquals("#336699", second.marker.color.string)
        assertEquals(Visible.`false`, first.visible)
    }

    @Test
    fun s03_plotCompositionRetainsMutableTraceObjects() {
        val a = trace(Fixtures.measurements()).apply { name = "signal" }
        val b = trace(Fixtures.measurements(valueOffset = 100.0)).apply { name = "signal" }
        val originalA = Plot().apply { addTrace(a) }
        val originalB = Plot().apply { addTrace(b) }
        val combined = Plot().apply { traces(a, b) }
        val bBefore = originalB.toJsonString()
        assertSame(a, combined.data[0])
        assertSame(b, combined.data[1])
        assertSame(originalA.data.single().x.value, combined.data[0].x.value)
        assign(a, Fixtures.measurements(count = 1124))
        assertEquals(1124, combined.data[0].x.doubles.size)
        assertEquals(1124, originalA.data.single().x.doubles.size)
        assertEquals(bBefore, originalB.toJsonString())
        val withoutA = Plot().apply { addTrace(b) }
        assertSame(b, withoutA.data.single())
        assertEquals(listOf("signal", "signal"), combined.data.map { it.name })
    }

    @Test
    fun s03_reusingATraceAlsoSharesItsPresentation() {
        val original = trace(Fixtures.measurements())
        val first = Plot().apply { addTrace(original) }
        val second = Plot().apply { addTrace(original) }
        second.data.single().visible = Visible.`false`
        assertEquals(Visible.`false`, first.data.single().visible)
    }

    @Test
    fun s04_userRollingReplacesCoordinatesAndOnlySerializedSnapshotsAreRetained() {
        var records = Fixtures.measurements()
        val signal = trace(records)
        val plot = Plot().apply { addTrace(signal) }
        val serializedSnapshot = plot.toJsonString()
        for (batch in Fixtures.batches()) {
            records = (records + batch).takeLast(2048)
            assign(signal, records)
        }
        assertEquals(2048, signal.x.doubles.size)
        assertEquals((2176..4223).map(Int::toDouble), signal.x.doubles.toList())
        assign(signal, Fixtures.measurements(10000, 512))
        assertEquals(512, signal.x.doubles.size)
        assertEquals(10000.0, signal.x.doubles.first())
        assertEquals(10511.0, signal.x.doubles.last())
        val oldData = Json.parseToJsonElement(serializedSnapshot).jsonObject.getValue("data")
            .jsonArray.single().jsonObject.getValue("x").jsonArray
        assertEquals(1024, oldData.size)
        assertEquals(0.0, oldData.first().jsonPrimitive.content.toDouble())
    }

    @Test
    fun s04_numberInputsAreMaterializedAndArrayGettersReturnCopies() {
        val source = Fixtures.measurements().map { it.timeMs }.toMutableList()
        val signal = Scatter().apply { x.numbers = source }
        source[0] = 999L
        source.add(1024L)
        assertEquals(1024, signal.x.doubles.size)
        assertEquals(0.0, signal.x.doubles.first())
        val firstRead = signal.x.doubles
        val secondRead = signal.x.doubles
        assertNotSame(firstRead, secondRead)
        firstRead[0] = 123.0
        assertEquals(0.0, signal.x.doubles.first())
    }

    @Test
    fun s06_gridAndUserPreparedHistogramExportToHtml() {
        val grid = Heatmap().apply {
            x.numbers = Fixtures.gridX
            y.numbers = Fixtures.gridY
            z.value = Value.of(Fixtures.gridZ)
        }
        val heatmap = Plot().apply { addTrace(grid) }
        val matrix = Json.parseToJsonElement(heatmap.toJsonString()).jsonObject.getValue("data")
            .jsonArray.single().jsonObject.getValue("z").jsonArray
        assertEquals(2, matrix.size)
        assertEquals(3, matrix[0].jsonArray.size)
        assertEquals(JsonNull, matrix[0].jsonArray[1])
        val histogram = Plot().apply {
            addTrace(Bar().apply {
                x.numbers = Fixtures.histogramEdges.zipWithNext { left, right -> (left + right) / 2.0 }
                y.numbers = Fixtures.histogramCounts()
                widthList = Fixtures.histogramEdges.zipWithNext { left, right -> right - left }
            })
        }
        assertEquals(listOf(3.0, 4.0, 2.0), histogram.data.single().y.doubles.toList())
        assertEquals(listOf(2.0, 2.0, 1.0), (histogram.data.single() as Bar).widthList.map(Number::toDouble))
        mapOf("grid.html" to heatmap, "histogram.html" to histogram).forEach { (name, plot) ->
            val html = plot.toHTMLPage()
            assertTrue(html.contains("<html"))
            assertTrue(html.contains("Plotly"))
            File("build/research/$name").apply { parentFile.mkdirs(); writeText(html) }
        }
    }

    private fun trace(records: List<Measurement>): Scatter = Scatter().apply {
        mode = ScatterMode.lines
        assign(this, records)
    }

    private fun assign(trace: Scatter, records: List<Measurement>) {
        trace.x.numbers = records.map { it.timeMs }
        trace.y.numbers = records.map { it.value }
    }
}
