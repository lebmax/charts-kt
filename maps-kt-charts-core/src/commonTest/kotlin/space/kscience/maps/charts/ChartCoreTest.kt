package space.kscience.maps.charts

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Instant

class ChartCoreTest {
    @Test
    fun indexedInputIsImportedOnceAndPublishedPayloadIsSharedByThreeViews() {
        val input = xyData(listOf(ChartPoint(0, 1), ChartPoint(1, 2), ChartPoint(2, 3)))
        var xReads = 0
        var yReads = 0
        val counted = object : XyData by input {
            override fun xAt(index: Int): Double = input.xAt(index).also { xReads++ }
            override fun yAt(index: Int): Double = input.yAt(index).also { yReads++ }
        }
        val data = ChartDataStore()
        val signal = data.addXy("signal", counted)
        val spec = chart { line("line", signal); scatter("points", signal) }
        val views = List(3) { ChartStore(spec, data) }
        data.append(signal, listOf(ChartPoint(3, 4)))
        val published = data.snapshot.require(signal)
        for (view in views) {
            val resolved = view.resolve().requireResolved()
            assertTrue(resolved.effectiveBounds().x.max >= 3.0)
            for (layer in spec.layers.filterIsInstance<XYChartLayer>()) {
                assertSame(published, resolved.xySnapshot(layer))
                assertSame(published.data.bounds, resolved.xy(layer).bounds)
            }
        }
        assertEquals(input.size, xReads)
        assertEquals(input.size, yReads)
    }

    @Test
    fun boundsIncludeVisibleLayersAndStackedBars() {
        val data = ChartDataStore()
        val first = data.addXy("first", xyData(listOf(ChartPoint(0, 2), ChartPoint(1, -2))))
        val second = data.addXy("second", xyData(listOf(ChartPoint(0, 3), ChartPoint(1, -4))))
        val hidden = data.addXy("hidden", xyData(listOf(ChartPoint(100, 100))))
        val resolved = resolveChart(chart {
            barMode = BarMode.Stack
            bar("first", first)
            bar("second", second)
            line("hidden", hidden, visible = false)
        }, data.snapshot).requireResolved()
        assertEquals(-6.0, resolved.dataBounds?.y?.min)
        assertEquals(5.0, resolved.dataBounds?.y?.max)
        assertTrue(resolved.dataBounds!!.x.max < 2.0)
    }

    @Test
    fun sharedDataIsIndependentOfViewsAndVisibility() {
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(listOf(ChartPoint(1, 2))))
        val spec = chart { line("line", key); scatter("points", key) }
        val first = ChartStore(spec, data)
        val second = ChartStore(spec, data)
        data.append(key, listOf(ChartPoint(2, 3)))
        val a = first.resolve().requireResolved()
        val b = second.resolve().requireResolved()
        assertSame(a.xy(spec.layers[0] as XYChartLayer), a.xy(spec.layers[1] as XYChartLayer))
        assertSame(a.xy(spec.layers[0] as XYChartLayer), b.xy(spec.layers[0] as XYChartLayer))
        assertEquals(data.snapshot.revision, a.dataRevision)
        val before = data.snapshot
        first.setLayerVisible("points", false)
        assertSame(before, data.snapshot)
        assertTrue(second.spec.value.requireLayer("points").visible)
    }

    @Test
    fun invalidLogViewDoesNotRejectSharedDataAndRecovers() {
        val data = ChartDataStore()
        val signal = data.addXy("signal", xyData(listOf(ChartPoint(1, 2))))
        val linear = ChartStore(chart { line("signal", signal) }, data)
        val log = ChartStore(chart { yAxis = ChartAxis(scale = ChartScale.Log()); line("signal", signal) }, data)
        for (invalid in listOf(0.0, -1.0)) {
            data.append(signal, listOf(ChartPoint(2.0, invalid)))
            val error = assertIs<ChartResolution.Invalid>(log.resolve())
            assertEquals(data.snapshot.revision, error.dataRevision)
            assertEquals("signal", error.errors.single().layerId)
            assertIs<ChartResolution.Valid>(linear.resolve())
            data.replace(signal, xyData(listOf(ChartPoint(1, 3))))
            assertIs<ChartResolution.Valid>(log.resolve())
        }
    }

    @Test
    fun failedSpecUpdateKeepsPresentation() {
        val data = ChartDataStore()
        val signal = data.addXy("signal", xyData(listOf(ChartPoint(0, 0))))
        val store = ChartStore(chart { line("signal", signal) }, data)
        val before = store.spec.value
        assertFailsWith<IllegalArgumentException> {
            store.updateSpec { it.copy(yAxis = ChartAxis(scale = ChartScale.Log())) }
        }
        assertSame(before, store.spec.value)
    }

    @Test
    fun foreignAndMissingKeysProduceDiagnostics() {
        val first = ChartDataStore()
        val second = ChartDataStore()
        val key = first.addXy("signal", xyData(emptyList()))
        val spec = chart { line("signal", key) }
        assertIs<ChartResolution.Invalid>(resolveChart(spec, second.snapshot))
        first.remove(key)
        assertIs<ChartResolution.Invalid>(resolveChart(spec, first.snapshot))
    }

    @Test
    fun specOwnsLayerList() {
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(emptyList()))
        val layers = mutableListOf<ChartLayer>(LineChartLayer("signal", key))
        val spec = ChartSpec(layers)
        layers.clear()
        assertEquals(1, spec.layers.size)
        assertFailsWith<IllegalArgumentException> { chart { line("a", key); scatter("a", key) } }
    }

    @Test
    fun timeAndLogTicksUseTheirDomains() {
        val instant = Instant.parse("2026-08-03T12:00:00Z")
        val ticks = ChartScale.Time(TimeZone.UTC).ticks(ChartRange(instant.toChartValue(), instant.toChartValue() + 3 * 86_400_000.0), 4)
        assertTrue(ticks.isNotEmpty())
        assertTrue(ticks.all { '-' in it.label })
        assertEquals(listOf(1.0, 10.0, 100.0, 1_000.0), ChartScale.Log().ticks(ChartRange(1.0, 1_000.0), 4).map { it.value })
    }

    @Test
    fun numericTicksStayInsideVisibleRange() {
        val range = ChartRange(-0.9, 9.9)
        assertEquals(listOf(0.0, 5.0), range.niceTicks(6))
        assertTrue(range.niceTicks(6).all { it in range })
    }
}
