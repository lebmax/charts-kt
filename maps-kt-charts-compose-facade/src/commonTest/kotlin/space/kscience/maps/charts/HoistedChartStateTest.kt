package space.kscience.maps.charts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class HoistedChartStateTest {
    @Test
    fun invalidSnapshotReportsErrorsToReplacementState() = checkInvalid { spec, store, state ->
        ChartView(spec, store.snapshot, state = state)
    }

    @Test
    fun invalidSourceReportsErrorsToReplacementState() = checkInvalid { spec, store, state ->
        ChartView(spec, store, state = state)
    }

    private fun checkInvalid(view: @Composable (ChartSpec, ChartDataStore, ChartState) -> Unit) = runComposeUiTest {
        val store = ChartDataStore()
        val foreign = ChartDataStore().addXy("foreign", xyData(listOf(ChartPoint(1, 2))))
        val spec = chart { line("line", foreign) }
        val errors = (resolveChart(spec, store.snapshot) as ChartResolution.Invalid).errors
        var replace by mutableStateOf(false)
        lateinit var replacement: ChartState
        lateinit var original: ChartState
        setContent {
            original = rememberChartState()
            replacement = rememberChartState()
            view(spec, store, if (replace) replacement else original)
        }
        runOnIdle {
            assertEquals(errors, original.validationErrors)
            assertTrue(replacement.validationErrors.isEmpty())
            replace = true
        }
        runOnIdle { assertEquals(errors, replacement.validationErrors) }
    }

    @Test
    fun validSnapshotClearsReplacementErrorsAndFitsItsViewport() = checkValid { spec, store, state ->
        ChartView(spec, store.snapshot, state = state)
    }

    @Test
    fun validSourceClearsReplacementErrorsAndFitsItsViewport() = checkValid { spec, store, state ->
        ChartView(spec, store, state = state)
    }

    private fun checkValid(view: @Composable (ChartSpec, ChartDataStore, ChartState) -> Unit) = runComposeUiTest {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(listOf(ChartPoint(1, 2), ChartPoint(3, 4))))
        val valid = chart { line("line", key) }
        val foreign = ChartDataStore().addXy("foreign", xyData(listOf(ChartPoint(5, 6))))
        val invalid = chart { line("line", foreign) }
        val bounds = resolveChart(valid, store.snapshot).requireResolved().effectiveBounds()
        val custom = ChartBounds(ChartRange(0.0, 10.0), ChartRange(0.0, 20.0))
        var spec by mutableStateOf(invalid)
        var useReplacement by mutableStateOf(true)
        lateinit var original: ChartState
        lateinit var replacement: ChartState
        setContent {
            original = rememberChartState(initialViewport = custom)
            replacement = rememberChartState()
            view(spec, store, if (useReplacement) replacement else original)
        }
        runOnIdle {
            assertTrue(replacement.validationErrors.isNotEmpty())
            spec = valid
            useReplacement = false
        }
        runOnIdle {
            assertEquals(custom, original.viewport)
            assertTrue(replacement.validationErrors.isNotEmpty())
            assertNull(replacement.viewport)
            // Only the state changes now; the valid spec and the data stay in place.
            useReplacement = true
        }
        runOnIdle {
            assertTrue(replacement.validationErrors.isEmpty())
            assertEquals(bounds, replacement.viewport)
            assertEquals(custom, original.viewport)
        }
    }
}
