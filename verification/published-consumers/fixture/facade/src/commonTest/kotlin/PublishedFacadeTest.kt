package consumer

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import space.kscience.maps.charts.ChartDataSource
import space.kscience.maps.charts.ChartDataStore
import space.kscience.maps.charts.ChartPoint
import space.kscience.maps.charts.chart
import space.kscience.maps.charts.xyData
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class PublishedFacadeTest {
    @Test
    fun replacingTheSourceRecoversTheRenderedChart() = runComposeUiTest {
        val valid = ChartDataStore()
        val key = valid.addXy("signal", xyData(listOf(ChartPoint(0, 1))))
        val spec = chart { line("line", key) }
        val current = mutableStateOf<ChartDataSource>(ChartDataStore())
        val error = "Layer 'line': Dataset 'signal' is not present in this snapshot"

        setContent { LiveChart(spec, current.value) }
        onNodeWithText(error).assertExists()
        runOnIdle { current.value = valid }
        onNodeWithText(error).assertDoesNotExist()
        runOnIdle { current.value = ChartDataStore() }
        onNodeWithText(error).assertExists()
    }
}
