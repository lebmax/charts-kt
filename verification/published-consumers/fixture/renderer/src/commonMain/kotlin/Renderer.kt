package consumer

import androidx.compose.runtime.Composable
import space.kscience.maps.charts.ChartDataSnapshot
import space.kscience.maps.charts.ChartSpec
import space.kscience.maps.charts.ChartView

@Composable
fun SnapshotChart(spec: ChartSpec, snapshot: ChartDataSnapshot) = ChartView(spec, snapshot)
