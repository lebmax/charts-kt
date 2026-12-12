package consumer

import space.kscience.maps.charts.ChartSpec
import space.kscience.maps.charts.ChartDataSnapshot
import space.kscience.maps.charts.plotly.toPlotly

fun export(spec: ChartSpec, snapshot: ChartDataSnapshot) = spec.toPlotly(snapshot)
