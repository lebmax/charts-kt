package space.kscience.maps.charts

public data class LineDecimationRequest(
    public val viewportX: ChartRange,
    public val pixelWidth: Int,
    public val maxOutputPoints: Int = maxOf(4, pixelWidth * 2),
) {
    init {
        require(pixelWidth > 0) { "Pixel width must be positive" }
        require(maxOutputPoints >= 4) { "At least four output points are required" }
    }
}

public fun decimateLine(points: List<ChartPoint>, request: LineDecimationRequest): List<ChartPoint> {
    if (points.size <= request.maxOutputPoints) return points
    for (index in 1 until points.size) {
        if (points[index - 1].x > points[index].x) return points
    }

    var firstVisible = points.indexOfFirst { it.x >= request.viewportX.min }
    if (firstVisible < 0) firstVisible = points.lastIndex
    var lastVisible = points.indexOfLast { it.x <= request.viewportX.max }
    if (lastVisible < 0) lastVisible = 0
    val start = (firstVisible - 1).coerceAtLeast(0)
    val end = (lastVisible + 1).coerceAtMost(points.lastIndex)
    if (start > end) return emptyList()

    val windowSize = end - start + 1
    if (windowSize <= request.maxOutputPoints) return points.subList(start, end + 1)

    val span = request.viewportX.span
    if (span == 0.0) {
        val indices = listOf(
            start,
            (start..end).minBy { points[it].y },
            (start..end).maxBy { points[it].y },
            end,
        ).distinct().sorted()
        return indices.map(points::get)
    }

    val bucketCount = ((request.maxOutputPoints - 2) / 2).coerceAtLeast(1)
    val minIndices = IntArray(bucketCount) { -1 }
    val maxIndices = IntArray(bucketCount) { -1 }
    for (index in start..end) {
        val normalized = ((points[index].x - request.viewportX.min) / span).coerceIn(0.0, 0.999999999)
        val bucket = (normalized * bucketCount).toInt().coerceIn(0, bucketCount - 1)
        if (minIndices[bucket] == -1 || points[index].y < points[minIndices[bucket]].y) minIndices[bucket] = index
        if (maxIndices[bucket] == -1 || points[index].y > points[maxIndices[bucket]].y) maxIndices[bucket] = index
    }

    val selected = mutableSetOf(start, end)
    minIndices.filter { it >= 0 }.forEach(selected::add)
    maxIndices.filter { it >= 0 }.forEach(selected::add)
    return selected.sorted().map(points::get)
}

/**
 * Produces source indices rather than copying points so a renderer can keep the
 * dataset sample identity while it decimates a frame.
 */
public fun decimateLineIndices(data: XyData, request: LineDecimationRequest): List<Int> {
    if (data.size <= request.maxOutputPoints || !data.sortedByX) return indexRange(data.size)

    var firstVisible = data.lowerBound(request.viewportX.min)
    if (firstVisible == data.size) firstVisible = data.size - 1
    var lastVisible = data.upperBound(request.viewportX.max)
    if (lastVisible < 0) lastVisible = 0
    val start = (firstVisible - 1).coerceAtLeast(0)
    val end = (lastVisible + 1).coerceAtMost(data.size - 1)
    if (start > end) return emptyList()

    val windowSize = end - start + 1
    if (windowSize <= request.maxOutputPoints) return indexRange(start, end + 1)

    val span = request.viewportX.span
    if (span == 0.0) {
        return listOf(
            start,
            (start..end).minBy(data::yAt),
            (start..end).maxBy(data::yAt),
            end,
        ).distinct().sorted()
    }

    val bucketCount = ((request.maxOutputPoints - 2) / 2).coerceAtLeast(1)
    val minIndices = IntArray(bucketCount) { -1 }
    val maxIndices = IntArray(bucketCount) { -1 }
    val minValues = DoubleArray(bucketCount)
    val maxValues = DoubleArray(bucketCount)
    for (index in start..end) {
        val x = data.xAt(index)
        val y = data.yAt(index)
        val normalized = ((x - request.viewportX.min) / span).coerceIn(0.0, 0.999999999)
        val bucket = (normalized * bucketCount).toInt().coerceIn(0, bucketCount - 1)
        if (minIndices[bucket] == -1 || y < minValues[bucket]) {
            minIndices[bucket] = index
            minValues[bucket] = y
        }
        if (maxIndices[bucket] == -1 || y > maxValues[bucket]) {
            maxIndices[bucket] = index
            maxValues[bucket] = y
        }
    }

    val selected = ArrayList<Int>(2 + bucketCount * 2)
    selected.add(start)
    for (bucket in 0 until bucketCount) {
        val minIndex = minIndices[bucket]
        val maxIndex = maxIndices[bucket]
        if (minIndex >= 0 && maxIndex >= 0) {
            val first = minOf(minIndex, maxIndex)
            val second = maxOf(minIndex, maxIndex)
            if (first > selected.last()) selected.add(first)
            if (second > selected.last()) selected.add(second)
        }
    }
    if (end > selected.last()) selected.add(end)
    return selected
}

private fun XyData.lowerBound(value: Double): Int {
    var low = 0
    var high = size
    while (low < high) {
        val middle = (low + high) / 2
        if (xAt(middle) < value) low = middle + 1 else high = middle
    }
    return low
}

private fun XyData.upperBound(value: Double): Int {
    var low = 0
    var high = size
    while (low < high) {
        val middle = (low + high) / 2
        if (xAt(middle) <= value) low = middle + 1 else high = middle
    }
    return low - 1
}

private fun indexRange(start: Int, endExclusive: Int): List<Int> = object : AbstractList<Int>() {
    override val size: Int = endExclusive - start
    override fun get(index: Int): Int {
        require(index in 0 until size) { "Index $index is outside 0 until $size" }
        return start + index
    }
}

private fun indexRange(size: Int): List<Int> = indexRange(0, size)
