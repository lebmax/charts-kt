package consumer

import space.kscience.maps.charts.ChartDataStore
import space.kscience.maps.charts.ChartPoint
import space.kscience.maps.charts.chart
import space.kscience.maps.charts.resolveChart
import space.kscience.maps.charts.xyData

fun resolveSample() = ChartDataStore().let { store ->
    val samples = store.addXy("signal", xyData(listOf(ChartPoint(0, 1))))
    resolveChart(chart { line("line", samples) }, store.snapshot)
}
