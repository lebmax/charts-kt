package space.kscience.maps.charts

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.onStart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SourceSelectionTest {
    @Test
    fun sameSampleInAnotherSourceRequiresANewSelection() = runComposeUiTest {
        val first = ChartDataStore()
        val second = ChartDataStore()
        val point = listOf(ChartPoint(1.0, 1.0))
        val firstKey = first.addXy("samples", xyData(point))
        val secondKey = second.addXy("samples", xyData(point))
        val firstEmission = CompletableDeferred<Unit>()
        val delayedSource = object : ChartDataSource by second {
            override val snapshots = second.snapshots.onStart { firstEmission.await() }
        }
        var useSecond by mutableStateOf(false)
        var color by mutableStateOf(ChartTheme.PLOTLY_BLUE)
        lateinit var state: ChartState
        setContent {
            state = rememberChartState()
            val spec = chart {
                xAxis = ChartAxis(range = ChartRange(0.0, 2.0))
                yAxis = xAxis
                scatter("signal", if (useSecond) secondKey else firstKey, ChartPointStyle(color))
            }
            ChartView(
                spec, if (useSecond) delayedSource else first, Modifier.size(320.dp).testTag("chart"), state,
                ChartViewConfig(hoverDistance = ChartLength(50f)),
            )
        }
        val a = first.snapshot.require(firstKey)
        val b = second.snapshot.require(secondKey)
        assertEquals(a.generation, b.generation)
        assertEquals(a.data.sampleIdAt(0), b.data.sampleIdAt(0))
        val selected = ChartHit.Point("signal", firstKey, a.generation, a.data.sampleIdAt(0))
        onNodeWithTag("chart").performMouseInput { click(center) }
        runOnIdle {
            assertEquals(setOf<ChartHit>(selected), state.selection)
            color = ChartTheme.PLOTLY_GREEN
        }
        runOnIdle {
            assertEquals(setOf<ChartHit>(selected), state.selection)
            useSecond = true
        }
        runOnIdle {
            assertTrue(state.validationErrors.isEmpty(), "New spec resolved against the wrong source")
            assertTrue(state.selection.isEmpty())
        }
        // A nearby, distinct position avoids the renderer's double-click reset gesture.
        onNodeWithTag("chart").performMouseInput { click(center + Offset(12f, 0f)) }
        runOnIdle {
            assertEquals(setOf<ChartHit>(selected.copy(data = secondKey)), state.selection)
            firstEmission.complete(Unit)
        }
    }
}
