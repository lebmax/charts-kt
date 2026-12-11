package space.kscience.maps.charts

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SourceChartPresentationTest {
    @Test
    fun sourceViewTransitionsFromInvalidThroughRecovery() = runComposeUiTest {
        val source = ChartDataStore()
        val firstKey = source.addXy(
            "signal",
            xyData(listOf(ChartPoint(0, 1), ChartPoint(1, 2))),
        )
        val spec = chart {
            yAxis = ChartAxis(scale = ChartScale.Log())
            line("signal-layer", firstKey)
        }
        val activeSource = mutableStateOf<ChartDataSource>(ChartDataStore())
        var observedState: ChartState? = null
        val invalidMessage = "Layer 'signal-layer': Dataset 'signal' is not present in this snapshot"

        setContent {
            val state = rememberChartState()
            SideEffect { observedState = state }
            ChartView(
                spec = spec,
                source = activeSource.value,
                modifier = Modifier.testTag("source-chart"),
                state = state,
            )
        }

        waitForIdle()
        onNodeWithTag("source-chart").assertExists()
        onNodeWithText(invalidMessage).assertExists()
        assertTrue(checkNotNull(observedState).validationErrors.isNotEmpty())

        runOnIdle { activeSource.value = source }
        waitForIdle()
        onNodeWithText(invalidMessage).assertDoesNotExist()
        assertTrue(checkNotNull(observedState).validationErrors.isEmpty())

        runOnIdle { source.replace(firstKey, xyData(listOf(ChartPoint(0, -1)))) }
        waitForIdle()
        assertTrue(checkNotNull(observedState).validationErrors.isNotEmpty())

        runOnIdle { source.replace(firstKey, xyData(listOf(ChartPoint(0, 2), ChartPoint(1, 3)))) }
        waitForIdle()
        onNodeWithText(invalidMessage).assertDoesNotExist()
        assertTrue(checkNotNull(observedState).validationErrors.isEmpty())
    }

    @Test
    fun emptySpecIsValidWithAnEmptySource() = runComposeUiTest {
        val source = ChartDataStore()
        var observedState: ChartState? = null

        setContent {
            val state = rememberChartState()
            SideEffect { observedState = state }
            ChartView(
                spec = ChartSpec(emptyList()),
                source = source,
                modifier = Modifier.testTag("empty-chart"),
                state = state,
            )
        }

        waitForIdle()

        onNodeWithTag("empty-chart").assertExists()
        assertTrue(checkNotNull(observedState).validationErrors.isEmpty())
    }

    @Test
    fun sourceViewMatchesSnapshotViewAcrossAnUpdate() = runComposeUiTest {
        val source = ChartDataStore()
        val key = source.addXy(
            "signal",
            xyData(listOf(ChartPoint(0, 1), ChartPoint(1, 2))),
        )
        val spec = chart {
            line("hidden-first", key, visible = false)
            scatter("visible-second", key)
        }
        val snapshot = mutableStateOf(source.snapshot)
        val config = ChartViewConfig(autoRange = ChartAutoRange.Always)
        var sourceState: ChartState? = null
        var snapshotState: ChartState? = null
        val liveEvents = mutableListOf<Pair<String, Boolean>>()
        val directEvents = mutableListOf<Pair<String, Boolean>>()

        setContent {
            val liveState = rememberChartState()
            val directState = rememberChartState()
            SideEffect {
                sourceState = liveState
                snapshotState = directState
            }
            Row {
                ChartView(
                    spec = spec,
                    source = source,
                    modifier = Modifier.size(220.dp).testTag("source-view"),
                    state = liveState,
                    config = config,
                    onLayerVisibilityChange = { id, visible -> liveEvents.add(id to visible) },
                )
                ChartView(
                    spec = spec,
                    snapshot = snapshot.value,
                    modifier = Modifier.size(220.dp).testTag("snapshot-view"),
                    state = directState,
                    config = config,
                    onLayerVisibilityChange = { id, visible -> directEvents.add(id to visible) },
                )
            }
        }

        waitForIdle()
        onNodeWithTag("source-view").assertExists()
        onNodeWithTag("snapshot-view").assertExists()
        val live = checkNotNull(sourceState)
        val direct = checkNotNull(snapshotState)
        assertTrue(live.validationErrors.isEmpty())
        assertEquals(live.viewport, direct.viewport)
        val initialViewport = live.viewport

        val firstLegendItem = with(density) { Offset(18.dp.toPx(), 19.dp.toPx()) }
        for (tag in listOf("source-view", "snapshot-view")) {
            onNodeWithTag(tag).performTouchInput { click(firstLegendItem) }
        }
        assertEquals(listOf("hidden-first" to true), directEvents)
        assertEquals(directEvents, liveEvents)
        runOnIdle {
            assertTrue(source.append(key, listOf(ChartPoint(2, 4))))
            snapshot.value = source.snapshot
        }
        waitForIdle()

        assertEquals(live.validationErrors, direct.validationErrors)
        assertEquals(live.viewport, direct.viewport)
        assertTrue(live.viewport != initialViewport)
    }

    @Test
    fun legendTapReportsVisibilityAndLeavesTheHoistedSpecInControl() = runComposeUiTest {
        val source = ChartDataStore()
        val key = source.addXy(
            "signal",
            xyData(listOf(ChartPoint(0, 1), ChartPoint(1, 2))),
        )
        val layerId = "signal-layer"
        val initialSpec = chart { line(layerId, key, name = "Signal") }
        val spec = mutableStateOf(initialSpec)
        val visibilityChanges = mutableListOf<Pair<String, Boolean>>()
        val chartTag = "legend-chart"
        val legendTap = with(density) { Offset(18.dp.toPx(), 19.dp.toPx()) }

        setContent {
            ChartView(
                spec = spec.value,
                source = source,
                modifier = Modifier.fillMaxSize().testTag(chartTag),
                onLayerVisibilityChange = { changedLayerId, visible ->
                    visibilityChanges += changedLayerId to visible
                    spec.value = spec.value.withLayer(changedLayerId) { it.withVisibility(visible) }
                },
            )
        }

        waitForIdle()
        // The first legend sample is inside the top-left legend rectangle.
        onNodeWithTag(chartTag).performTouchInput { click(legendTap) }
        runOnIdle {
            assertFalse(spec.value.requireLayer(layerId).visible)
            spec.value = spec.value.withLayer(layerId) {
                val line = it as LineChartLayer
                line.copy(style = line.style.copy(color = ChartTheme.PLOTLY_RED))
            }
        }
        onNodeWithTag(chartTag).performTouchInput { click(legendTap) }
        runOnIdle { assertEquals(listOf(layerId to false, layerId to true), visibilityChanges) }
    }
}
