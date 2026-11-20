package space.kscience.maps.charts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ChartControllerIntegrationTest {
    @Test
    fun initialFitRemainsOwnedByTheViewWhenItRebindsToAnotherContext() {
        val a = ChartDataStore()
        val b = ChartDataStore()
        val ka = a.addXy("signal", xyData(listOf(ChartPoint(1, 2))))
        val kb = b.addXy("signal", xyData(listOf(ChartPoint(100, 200))))
        val first = ChartController(chart { line("line", ka) }, a).resolve().requireResolved()
        val second = ChartController(chart { line("line", kb) }, b).resolve().requireResolved()
        val state = ChartState(null)
        state.update(ChartResolution.Valid(first))
        val initialViewport = first.effectiveBounds()
        state.viewport = initialViewport
        state.fittedInitially = true

        state.update(ChartResolution.Valid(second))

        assertSame(initialViewport, state.viewport)
        assertTrue(state.fittedInitially)
    }

    @Test
    fun composedControllerKeepsOriginalKeysAndPrunesOnlyChangedLayerHits() {
        val storeA = ChartDataStore()
        val storeB = ChartDataStore()
        val keyA = storeA.addXy("signal", xyData(listOf(ChartPoint(0, 1))))
        val keyB = storeB.addXy("signal", xyData(listOf(ChartPoint(0, 2))))
        val layerA = LineChartLayer("a", keyA)
        val layerB = LineChartLayer("b", keyB)
        val spec = ChartSpec(listOf(layerA, layerB))
        val source = composeChartDataSources(storeA, storeB)
        val controller = ChartController(spec, source)
        val observer = ChartController(spec, source)

        val initial = controller.resolve().requireResolved()
        assertSame(storeA.snapshot.require(keyA), initial.xySnapshot(layerA))
        assertSame(storeB.snapshot.require(keyB), initial.xySnapshot(layerB))
        assertEquals(keyA.name, keyB.name)
        assertFalse(keyA === keyB)

        val snapshotA = initial.xySnapshot(layerA)
        val snapshotB = initial.xySnapshot(layerB)
        assertEquals(snapshotA.generation, snapshotB.generation)
        assertEquals(initial.xy(layerA).sampleIdAt(0), initial.xy(layerB).sampleIdAt(0))

        val hitA = ChartHit.Point("a", keyA, snapshotA.generation, initial.xy(layerA).sampleIdAt(0))
        val hitB = ChartHit.Point("b", keyB, snapshotB.generation, initial.xy(layerB).sampleIdAt(0))
        assertTrue(initial.containsHit(hitA))
        assertTrue(initial.containsHit(hitB))
        assertFalse(initial.containsHit(ChartHit.Point("b", keyA, snapshotB.generation, hitB.sampleId)))

        val state = ChartState(null)
        state.selection = setOf(hitA, hitB)
        state.update(ChartResolution.Valid(initial))
        assertEquals(setOf(hitA, hitB), state.selection)

        storeA.replace(keyA, xyData(listOf(ChartPoint(0, 10))))
        val replacedA = controller.resolve().requireResolved()
        assertFalse(snapshotA.generation == replacedA.xySnapshot(layerA).generation)
        state.update(ChartResolution.Valid(replacedA))
        assertEquals(setOf(hitB), state.selection)

        controller.setLayerVisible("a", false)
        assertFalse(controller.spec.value.requireLayer("a").visible)
        assertTrue(observer.spec.value.requireLayer("a").visible)
        controller.setLayerVisible("a", true)

        val currentHitA = ChartHit.Point(
            "a",
            keyA,
            replacedA.xySnapshot(layerA).generation,
            replacedA.xy(layerA).sampleIdAt(0),
        )
        state.selection = setOf(currentHitA, hitB)
        storeA.remove(keyA)
        controller.replaceSpec(ChartSpec(listOf(layerB)))
        state.update(ChartResolution.Valid(controller.resolve().requireResolved()))
        assertEquals(setOf(hitB), state.selection)
        assertEquals(listOf("a", "b"), observer.spec.value.layers.map { it.id })
    }
}
