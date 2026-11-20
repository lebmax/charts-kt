package space.kscience.maps.charts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ChartControllerTest {
    @Test
    fun independentControllersReadOriginalBindingsAndDoNotSharePresentation() {
        val a = ChartDataStore()
        val b = ChartDataStore()
        val ka = a.addXy("signal", xyData(listOf(ChartPoint(1, 2))))
        val kb = b.addXy("signal", xyData(listOf(ChartPoint(1, 3))))
        val spec = chart { line("a", ka); scatter("b", kb) }
        val source = composeChartDataSources(a, b)
        val first = ChartController(spec, source)
        val second = ChartController(spec, source)
        first.setLayerVisible("a", false)
        assertFalse(first.spec.value.requireLayer("a").visible)
        assertTrue(second.spec.value.requireLayer("a").visible)
        assertTrue(spec.requireLayer("a").visible)
        a.append(ka, listOf(ChartPoint(2, 4)), maxPoints = 1)
        val resolved = first.resolve().requireResolved()
        assertSame(a.snapshot.require(ka), resolved.xySnapshot(spec.layers[0] as XYChartLayer))
        assertSame(b.snapshot.require(kb), resolved.xySnapshot(spec.layers[1] as XYChartLayer))
        assertEquals(1L, resolved.xy(spec.layers[0] as XYChartLayer).sampleIdAt(0))
        a.remove(ka)
        assertIs<ChartResolution.Invalid>(first.resolve())
        assertIs<ChartResolution.Invalid>(second.resolve())
        first.replaceSpec(chart { scatter("b", kb) })
        assertIs<ChartResolution.Valid>(first.resolve())
    }

    @Test
    fun legacyStoreDelegatesWithoutChangingItsConcreteDataStoreOrFlows() {
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(listOf(ChartPoint(1, 2))))
        val spec = chart { line("line", key) }
        val store = ChartStore(spec, data)
        val writable: ChartDataStore = store.dataStore
        assertSame(data, writable)
        assertSame(store.spec, store.controller.spec)
        assertSame(store.resolutions, store.controller.resolutions)
        assertSame(data, store.controller.dataSource)
        val before = store.spec.value
        assertFailsWith<IllegalArgumentException> {
            store.updateSpec { it.copy(xAxis = ChartAxis(scale = ChartScale.Log(), range = ChartRange(-1.0, 1.0))) }
        }
        assertSame(before, store.spec.value)
        store.controller.setLayerVisible("line", false)
        assertFalse(store.spec.value.requireLayer("line").visible)
    }
}
