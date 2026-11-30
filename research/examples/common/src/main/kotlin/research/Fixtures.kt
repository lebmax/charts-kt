package research

data class Measurement(val id: Long, val timeMs: Long, val value: Double)

object Fixtures {
    fun measurements(startId: Int = 0, count: Int = 1024, valueOffset: Double = 0.0): List<Measurement> =
        List(count) { index ->
            val id = startId.toLong() + index
            Measurement(id, id, (id % 17L - 8L).toDouble() + valueOffset)
        }

    fun batches(): List<List<Measurement>> = List(32) { measurements(1024 + it * 100, 100) }

    val gridX: List<Double> = listOf(0.0, 1.0, 3.0)
    val gridY: List<Double> = listOf(0.0, 2.0)
    val gridZ: List<List<Double?>> = listOf(listOf(1.0, null, 3.0), listOf(4.0, 5.0, 6.0))
    val histogramValues: List<Double> = listOf(-1.0, 0.0, 0.0, 1.0, 2.0, 2.0, 2.0, 3.0, 4.0)
    val histogramEdges: List<Double> = listOf(-1.0, 1.0, 3.0, 4.0)

    fun histogramCounts(): List<Int> = histogramEdges.zipWithNext().mapIndexed { index, (left, right) ->
        histogramValues.count { value ->
            value >= left && (value < right || index == histogramEdges.size - 2 && value == right)
        }
    }
}
