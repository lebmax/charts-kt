package consumer

import androidx.compose.runtime.Composable
import space.kscience.maps.charts.ChartDataSource
import space.kscience.maps.charts.ChartSpec
import space.kscience.maps.charts.ChartView

@Composable
fun LiveChart(spec: ChartSpec, source: ChartDataSource) = ChartView(spec, source)
