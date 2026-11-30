package research

import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import space.kscience.maps.charts.*
import space.kscience.maps.charts.plotly.toPlotly
import space.kscience.plotly.toHTMLPage
import space.kscience.plotly.toJsonString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ChartsProbeTest {
    @Test
    fun s01_recordsAndArraysResolveToTheSameCoordinates() {
        val records = Fixtures.measurements()
        val recordData = xyData(records, { it.timeMs.toDouble() }, { it.value })
        val arrayData = xyData(
            DoubleArray(records.size) { records[it].timeMs.toDouble() },
            DoubleArray(records.size) { records[it].value },
        )
        val store = ChartDataStore()
        val recordKey = store.addXy("records", recordData)
        val arrayKey = store.addXy("arrays", arrayData)
        val resolved = resolveChart(chart {
            line("records", recordKey)
            line("arrays", arrayKey)
        }, store.snapshot).requireResolved()
        val first = resolved.xy(resolved.spec.layers[0] as XYChartLayer)
        val second = resolved.xy(resolved.spec.layers[1] as XYChartLayer)
        assertEquals(1024, first.size)
        assertEquals(-8.0, first.yAt(0))
        assertEquals(-5.0, first.yAt(1023))
        assertEquals(first.points, second.points)
        assertSame(recordData, store.snapshot.require(recordKey).data)
    }

    @Test
    fun s01_storeMaterializesAnExternalDataImplementation() {
        val records = Fixtures.measurements().toMutableList()
        val fixed = xyData(records, { it.timeMs.toDouble() }, { it.value })
        val external = object : XyData by fixed {
            override fun yAt(index: Int): Double = records[index].value
        }
        val store = ChartDataStore()
        val key = store.addXy("samples", external)
        val published = store.snapshot.require(key).data
        assertNotSame(external, published)
        records[0] = records[0].copy(value = 999.0)
        assertEquals(999.0, external.yAt(0))
        assertEquals(-8.0, published.yAt(0))
    }

    @Test
    fun s02_onePublicationUpdatesIndependentControllerDescriptions() = runTest {
        val store = ChartDataStore()
        val key = store.addXy("samples", xyData(Fixtures.measurements(), { it.timeMs.toDouble() }, { it.value }))
        val first = ChartController(chart {
            xAxis = ChartAxis(range = ChartRange(128.0, 512.0))
            yAxis = ChartAxis(range = ChartRange(-10.0, 10.0))
            line("signal", key, style = ChartLineStyle(color = ChartColor(0xFF336699u)))
        }, store)
        val second = ChartController(chart {
            xAxis = ChartAxis(range = ChartRange(0.0, 2047.0))
            yAxis = ChartAxis(range = ChartRange(-12.0, 12.0))
            scatter("signal", key)
        }, store)
        val secondSpec = second.spec.value
        val sizes = mutableListOf<Int>()
        val collection = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            second.resolutions.collect { resolution ->
                val chart = resolution.requireResolved()
                sizes += chart.xy(chart.spec.layers.single() as XYChartLayer).size
            }
        }
        first.updateSpec { spec -> spec.copy(layers = listOf(
            (spec.layers.single() as LineChartLayer).copy(
                style = ChartLineStyle(color = ChartColor(0xFFCC3333u)), visible = false,
            ),
        )) }
        val batch = Fixtures.measurements(1024, 100).map { ChartPoint(it.timeMs.toDouble(), it.value) }
        store.append(key, batch)
        runCurrent()
        assertEquals(1124, sizes.last())
        assertSame(secondSpec, second.spec.value)
        assertEquals(ChartRange(0.0, 2047.0), second.spec.value.xAxis.range)
        assertTrue(second.spec.value.layers.single().visible)
        assertFalse(first.spec.value.layers.single().visible)
        assertSame(key, (first.spec.value.layers.single() as XYChartLayer).data)
        assertSame(key, (second.spec.value.layers.single() as XYChartLayer).data)
        collection.cancelAndJoin()
    }

    @Test
    fun s03_compositionPreservesOwnersPayloadAndOriginalBindings() {
        val a = ChartDataStore()
        val b = ChartDataStore()
        val ka = a.addXy("samples", xyData(Fixtures.measurements(), { it.timeMs.toDouble() }, { it.value }))
        val kb = b.addXy("samples", xyData(Fixtures.measurements(valueOffset = 100.0), { it.timeMs.toDouble() }, { it.value }))
        val partA = ChartPart("A", chart { line("signal", ka) }, a)
        val partB = ChartPart("B", chart { line("signal", kb) }, b)
        val beforeA = a.snapshot.require(ka)
        val beforeB = b.snapshot.require(kb)
        val composition = composeCharts(listOf(partA, partB), ChartAxis(), ChartAxis(), BarMode.Overlay)
        val controller = composition.createController()
        val combined = controller.resolve().requireResolved()
        assertSame(beforeA, combined.snapshot.require(ka))
        assertSame(beforeB, combined.snapshot.require(kb))
        assertSame(beforeA.data, combined.snapshot.require(ka).data)
        assertSame(beforeB.data, combined.snapshot.require(kb).data)
        assertNotEquals(composition.layerId("A", "signal"), composition.layerId("B", "signal"))
        a.append(ka, Fixtures.measurements(1024, 100).map { ChartPoint(it.timeMs.toDouble(), it.value) })
        assertEquals(1124, controller.resolve().requireResolved().snapshot.require(ka).data.size)
        assertSame(beforeB, controller.resolve().requireResolved().snapshot.require(kb))
        val withoutA = composeCharts(listOf(partB), ChartAxis(), ChartAxis(), BarMode.Overlay)
        assertSame(kb, (withoutA.spec.layers.single() as XYChartLayer).data)
        assertSame(ka, (partA.spec.layers.single() as XYChartLayer).data)
        assertSame(kb, (partB.spec.layers.single() as XYChartLayer).data)
        assertEquals(92.0, beforeB.data.yAt(0))
        val restored = composeCharts(listOf(partA, partB), ChartAxis(), ChartAxis(), BarMode.Overlay)
        assertEquals(composition.layerId("A", "signal"), restored.layerId("A", "signal"))
        assertSame(a.snapshot.require(ka), restored.dataSource.snapshot.require(ka))
        assertSame(beforeB, restored.dataSource.snapshot.require(kb))
    }

    @Test
    fun s04_rollingAndReplacementKeepPublishedSnapshotsUnchanged() {
        val store = ChartDataStore()
        val key = store.addXy("samples", xyData(Fixtures.measurements(), { it.timeMs.toDouble() }, { it.value }))
        val initial = store.snapshot.require(key)
        val retainedSnapshots = mutableListOf<Pair<DatasetSnapshot<XyData>, List<ChartPoint>>>()
        for (batch in Fixtures.batches()) {
            val previous = store.snapshot.require(key)
            retainedSnapshots += previous to previous.data.points.toList()
            store.append(key, batch.map { ChartPoint(it.timeMs.toDouble(), it.value) }, maxPoints = 2048)
        }
        val window = store.snapshot.require(key)
        assertEquals(2048, window.data.size)
        assertEquals((2176L..4223L).toList(), (0 until window.data.size).map(window.data::sampleIdAt))
        assertEquals(2176.0, window.data.xAt(0))
        assertEquals(-1, window.data.indexOfSample(100L))
        store.replace(key, xyData(Fixtures.measurements(10000, 512), { it.timeMs.toDouble() }, { it.value }))
        val replaced = store.snapshot.require(key)
        assertEquals(512, replaced.data.size)
        assertEquals(10000.0, replaced.data.xAt(0))
        assertEquals(10511.0, replaced.data.xAt(511))
        assertNotEquals(window.generation, replaced.generation)
        assertEquals(1024, initial.data.size)
        assertEquals(0.0, initial.data.xAt(0))
        retainedSnapshots.forEach { (snapshot, expected) -> assertEquals(expected, snapshot.data.points) }
    }

    @Test
    fun s05_twentyControllerCollectionCyclesDoNotOwnAppIngestion() = runTest {
        val store = ChartDataStore()
        val key = store.addXy("samples", xyData(Fixtures.measurements(), { it.timeMs.toDouble() }, { it.value }))
        var collectors = 0
        val source = object : ChartDataSource {
            override val snapshot: ChartDataSnapshot get() = store.snapshot
            override val snapshots = store.snapshots.onStart { collectors++ }.onCompletion { collectors-- }
        }
        val incoming = MutableSharedFlow<List<ChartPoint>>()
        val ingestion = store.bindBatches(backgroundScope, key, incoming)
        runCurrent()
        repeat(20) { cycle ->
            val first = ChartController(chart { line("signal", key) }, source)
            val second = ChartController(chart { scatter("signal", key) }, source)
            val observed = mutableListOf<Int>()
            val firstJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                first.resolutions.collect { it.requireResolved() }
            }
            val secondJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                second.resolutions.collect { resolution ->
                    observed += resolution.requireResolved().snapshot.require(key).data.size
                }
            }
            runCurrent()
            assertEquals(2, collectors)
            firstJob.cancelAndJoin()
            assertEquals(1, collectors)
            incoming.emit(listOf(ChartPoint((1024 + cycle).toDouble(), 1.0)))
            runCurrent()
            assertEquals(store.snapshot.require(key).data.size, observed.last())
            secondJob.cancelAndJoin()
            assertEquals(0, collectors)
            val size = store.snapshot.require(key).data.size
            incoming.emit(listOf(ChartPoint((2000 + cycle).toDouble(), 2.0)))
            runCurrent()
            assertEquals(size + 1, store.snapshot.require(key).data.size)
            assertTrue(ingestion.isActive)
        }
        ingestion.cancelAndJoin()
        assertEquals(0, incoming.subscriptionCount.value)
    }

    @Test
    fun s06_gridAndExplicitHistogramBinsExportWithoutAWindow() {
        val store = ChartDataStore()
        val grid = store.addGrid("grid", gridData(Fixtures.gridX, Fixtures.gridY, Fixtures.gridZ))
        val gridPlot = chart { heatmap("grid", grid) }.toPlotly(store.snapshot)
        val matrix = Json.parseToJsonElement(gridPlot.toJsonString()).jsonObject.getValue("data")
            .jsonArray.single().jsonObject.getValue("z").jsonArray
        assertEquals(2, matrix.size)
        assertEquals(3, matrix[0].jsonArray.size)
        assertEquals(JsonNull, matrix[0].jsonArray[1])
        val binKeys = Fixtures.histogramCounts().mapIndexed { index, count ->
            val center = (Fixtures.histogramEdges[index] + Fixtures.histogramEdges[index + 1]) / 2.0
            store.addXy("bin$index", xyData(listOf(ChartPoint(center, count.toDouble()))))
        }
        val histogram = chart {
            barMode = BarMode.Overlay
            binKeys.forEachIndexed { index, key ->
                bar("bin$index", key, width = Fixtures.histogramEdges[index + 1] - Fixtures.histogramEdges[index])
            }
        }
        val histogramPlot = histogram.toPlotly(store.snapshot)
        assertEquals(listOf(3.0, 4.0, 2.0), histogramPlot.data.map { it.y.doubles.single() })
        assertEquals(listOf(2.0, 2.0, 1.0), histogram.layers.map { (it as BarChartLayer).width })
        mapOf("grid.html" to gridPlot, "histogram.html" to histogramPlot).forEach { (name, plot) ->
            val html = plot.toHTMLPage()
            assertTrue(html.contains("<html"))
            assertTrue(html.contains("Plotly"))
            File("build/research/$name").apply { parentFile.mkdirs(); writeText(html) }
        }
    }
}
