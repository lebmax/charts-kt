@file:OptIn(kotlin.time.ExperimentalTime::class)

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Tab
import androidx.compose.material.TabRow
import androidx.compose.material.Switch
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import space.kscience.maps.charts.*
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.time.Instant

private enum class DemoPage(val label: String) {
    Streaming("Streaming"), TimeLog("Time + Log"), Bars("Bars"), Heatmap("Heatmap")
}

@Composable
fun ChartsDemoApp() {
    var page by remember { mutableStateOf(DemoPage.Streaming) }
    MaterialTheme {
        Column(Modifier.fillMaxSize().background(Color.White)) {
            TabRow(
                selectedTabIndex = page.ordinal,
                modifier = Modifier.fillMaxWidth(),
                backgroundColor = Color(0xFFF4F6F8),
                contentColor = Color(0xFF2A3F5F),
            ) {
                DemoPage.entries.forEach { candidate ->
                    Tab(
                        selected = candidate == page,
                        onClick = { page = candidate },
                        text = { Text(candidate.label, fontSize = 12.sp, letterSpacing = 0.sp, maxLines = 1, softWrap = false) },
                    )
                }
            }
            Box(Modifier.fillMaxSize().padding(8.dp)) {
                when (page) {
                    DemoPage.Streaming -> StreamingChart()
                    DemoPage.TimeLog -> TimeLogChart()
                    DemoPage.Bars -> BarsChart()
                    DemoPage.Heatmap -> HeatmapChart()
                }
            }
        }
    }
}

@Composable
private fun StreamingChart() {
    var independent by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = if (independent) 1 else 0, backgroundColor = Color.White) {
            Tab(selected = !independent, onClick = { independent = false }, text = { Text("Shared", letterSpacing = 0.sp) })
            Tab(selected = independent, onClick = { independent = true }, text = { Text("Independent", letterSpacing = 0.sp) })
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            if (independent) IndependentCharts() else SharedStreamingChart()
        }
    }
}

@Composable
private fun IndependentCharts() {
    var overlay by remember { mutableStateOf(true) }
    val paused = remember { mutableStateOf(false) }
    val a = remember { ChartDataStore() }
    val b = remember { ChartDataStore() }
    val ka = remember(a) { a.addXy("signal", xyData((0..160).map { ChartPoint(it, 2.0 + sin(it / 12.0)) })) }
    val kb = remember(b) { b.addXy("signal", xyData((0..160).map { ChartPoint(it, 3.0 + cos(it / 15.0)) })) }
    val left = remember(a, ka) {
        ChartStore(chart {
            title = "Source A"
            xAxis = ChartAxis(label = "sample")
            yAxis = ChartAxis(label = "value")
            line("line", ka, name = "Source A", style = ChartLineStyle(ChartTheme.PLOTLY_BLUE))
        }, a)
    }
    val right = remember(b, kb) {
        ChartStore(chart {
            title = "Source B"
            xAxis = ChartAxis(label = "sample")
            yAxis = ChartAxis(label = "value")
            line("line", kb, name = "Source B", style = ChartLineStyle(ChartTheme.PLOTLY_RED))
        }, b)
    }
    val combined = remember(left, right) {
        composeCharts(
            parts = listOf(ChartPart("a", left.spec.value, a), ChartPart("b", right.spec.value, b)),
            xAxis = ChartAxis(label = "sample"),
            yAxis = ChartAxis(label = "value"),
            barMode = BarMode.Overlay,
            title = "Independent signals",
        ).createController()
    }
    LaunchedEffect(a, ka) {
        a.bindPoints(this, ka, flow {
            var sample = 161
            while (true) {
                delay(75)
                if (!paused.value) {
                    emit(ChartPoint(sample, 2.0 + sin(sample / 12.0)))
                    sample++
                }
            }
        }, maxPoints = 600).join()
    }
    LaunchedEffect(b, kb) {
        b.bindPoints(this, kb, flow {
            var sample = 161
            while (true) {
                delay(110)
                if (!paused.value) {
                    emit(ChartPoint(sample, 3.0 + cos(sample / 15.0)))
                    sample++
                }
            }
        }, maxPoints = 600).join()
    }
    val config = ChartViewConfig(autoRange = ChartAutoRange.FollowLatest(180.0))
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(48.dp)) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text("Overlay", Modifier.padding(horizontal = 8.dp), letterSpacing = 0.sp)
                Switch(checked = overlay, onCheckedChange = { overlay = it })
            }
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text("Pause", Modifier.padding(horizontal = 8.dp), letterSpacing = 0.sp)
                Switch(checked = paused.value, onCheckedChange = { paused.value = it })
            }
        }
        if (overlay) {
            ChartView(combined, Modifier.fillMaxWidth().weight(1f), config = config)
        } else {
            ChartView(left, Modifier.fillMaxWidth().weight(1f), config = config)
            ChartView(right, Modifier.fillMaxWidth().weight(1f), config = config)
        }
    }
}

@Composable
private fun SharedStreamingChart() {
    val data = remember { ChartDataStore() }
    val signal = remember(data) {
        data.addXy("signal", xyData((0..160).map { ChartPoint(it.toDouble(), 2.0 + sin(it / 12.0)) }))
    }
    val linear = remember(data, signal) {
        ChartStore(chart {
            title = "Signal"
            xAxis = ChartAxis(label = "sample")
            yAxis = ChartAxis(label = "value")
            area("envelope", signal, name = "Envelope", style = ChartAreaStyle(fillAlpha = 0.12f))
            line("signal", signal, name = "Signal")
            scatter("samples", signal, name = "Samples", style = ChartPointStyle(ChartTheme.PLOTLY_RED, ChartLength(2f)))
        }, data)
    }
    val logarithmic = remember(data, signal) {
        ChartStore(chart {
            title = "Signal (log)"
            xAxis = ChartAxis(label = "sample")
            yAxis = ChartAxis(label = "value", scale = ChartScale.Log())
            line("signal", signal, name = "Signal", style = ChartLineStyle(ChartTheme.PLOTLY_GREEN))
        }, data)
    }
    LaunchedEffect(data, signal) {
        data.bindPoints(this, signal, flow {
            var sample = 161
            while (true) {
                delay(75)
                emit(ChartPoint(sample.toDouble(), 2.0 + sin(sample / 12.0)))
                sample++
            }
        }, maxPoints = 600).join()
    }
    val config = ChartViewConfig(autoRange = ChartAutoRange.FollowLatest(180.0))
    Column(Modifier.fillMaxSize()) {
        ChartView(linear, modifier = Modifier.fillMaxWidth().weight(1f), config = config)
        ChartView(logarithmic, modifier = Modifier.fillMaxWidth().weight(1f), config = config)
    }
}

@Composable
private fun TimeLogChart() {
    val store = remember {
        val start = Instant.parse("2026-08-03T06:00:00Z")
        val data = ChartDataStore()
        fun point(index: Int, factor: Double = 1.0): ChartPoint = chartPoint(
            Instant.fromEpochMilliseconds(start.toEpochMilliseconds() + index * 10 * 60_000L),
            exp(index / 7.0) * factor,
        )
        val response = data.addXy("response", xyData((0..36).map { point(it) }))
        val observations = data.addXy("observations", xyData((0..36 step 4).map { point(it, 1.0 + 0.08 * sin(it.toDouble())) }))
        ChartStore(chart {
            title = "Exponential response over time"
            xAxis = ChartAxis(label = "UTC time", scale = ChartScale.Time())
            yAxis = ChartAxis(label = "response", scale = ChartScale.Log())
            line("response", response, name = "Response", style = ChartLineStyle(ChartTheme.PLOTLY_PURPLE))
            scatter("observations", observations, name = "Observations", style = ChartPointStyle(ChartTheme.PLOTLY_ORANGE))
        }, data)
    }
    ChartView(store, modifier = Modifier.fillMaxSize())
}

@Composable
private fun BarsChart() {
    var mode by remember { mutableStateOf(BarMode.Group) }
    val data = remember { ChartDataStore() }
    val north = remember(data) { data.addXy("north", xyData(listOf(ChartPoint(1, 6), ChartPoint(2, 8), ChartPoint(3, 5), ChartPoint(4, 9)))) }
    val south = remember(data) { data.addXy("south", xyData(listOf(ChartPoint(1, 4), ChartPoint(2, 3), ChartPoint(3, 7), ChartPoint(4, 6)))) }
    val spec = remember(mode, north, south) {
        chart {
            title = "Quarterly comparison"
            barMode = mode
            xAxis = ChartAxis(label = "quarter")
            yAxis = ChartAxis(label = "value")
            bar("north", north, name = "North", style = ChartBarStyle(ChartTheme.PLOTLY_BLUE))
            bar("south", south, name = "South", style = ChartBarStyle(ChartTheme.PLOTLY_RED))
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(44.dp)) {
            BarMode.entries.forEach { candidate ->
                Box(
                    Modifier.weight(1f).fillMaxHeight()
                        .background(if (candidate == mode) Color(0xFF2A3F5F) else Color(0xFFE5ECF6))
                        .clickable { mode = candidate },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(candidate.name, color = if (candidate == mode) Color.White else Color(0xFF2A3F5F))
                }
            }
        }
        ChartView(
            spec = spec,
            snapshot = data.snapshot,
            modifier = Modifier.fillMaxWidth().weight(1f),
            config = ChartViewConfig(autoRange = ChartAutoRange.Always),
        )
    }
}

@Composable
private fun HeatmapChart() {
    val store = remember {
        val data = ChartDataStore()
        val x = (0..20).map(Int::toDouble)
        val y = (0..14).map(Int::toDouble)
        val field = data.addGrid("field", gridData(x, y, y.map { row -> x.map { column -> sin(column / 3.0) * cos(row / 2.5) } }))
        ChartStore(chart {
            title = "Scalar field"
            xAxis = ChartAxis(label = "x")
            yAxis = ChartAxis(label = "y")
            heatmap("field", field, name = "Intensity")
        }, data)
    }
    ChartView(store, modifier = Modifier.fillMaxSize())
}
