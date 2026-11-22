package space.kscience.maps.charts

/** Marker interface for chart datasets. */
public interface ChartData

/** Indexed XY samples. Factory-created datasets are immutable. */
public interface XyData : ChartData {
    public val size: Int
    public val bounds: ChartBounds?
    public val sortedByX: Boolean
    public val points: List<ChartPoint>

    public fun xAt(index: Int): Double
    public fun yAt(index: Int): Double
    public fun sampleIdAt(index: Int): Long

    /** Returns the sample index, or -1 if the identifier is absent. */
    public fun indexOfSample(id: Long): Int
}

/** A rectangular grid of values on finite, increasing axes. */
public interface GridData : ChartData {
    public val x: List<Double>
    public val y: List<Double>
    public val z: List<List<Double?>>
    public val valueRange: ChartRange?

    public val width: Int get() = x.size
    public val height: Int get() = y.size
    public fun xAt(column: Int): Double = x[column]
    public fun yAt(row: Int): Double = y[row]
    public fun valueAt(row: Int, column: Int): Double? = z[row][column]
}

private class OwnedXyData(
    private val pointArray: Array<ChartPoint>,
    private val firstSampleId: Long,
    private val nextSampleId: Long?,
    private val explicitSampleIds: LongArray? = null,
) : XyData {
    private data class Metadata(val bounds: ChartBounds?, val sortedByX: Boolean)

    private val metadata: Metadata = run {
        require(explicitSampleIds == null || pointArray.size == explicitSampleIds.size) {
            "XY points and sample IDs must have the same size"
        }
        if (pointArray.isEmpty()) return@run Metadata(null, true)

        var minX = pointArray[0].x
        var maxX = pointArray[0].x
        var minY = pointArray[0].y
        var maxY = pointArray[0].y
        var sorted = true
        var previousX = pointArray[0].x
        for (index in 1 until pointArray.size) {
            val point = pointArray[index]
            minX = minOf(minX, point.x)
            maxX = maxOf(maxX, point.x)
            minY = minOf(minY, point.y)
            maxY = maxOf(maxY, point.y)
            if (point.x < previousX) sorted = false
            previousX = point.x
        }
        Metadata(ChartBounds(ChartRange(minX, maxX), ChartRange(minY, maxY)), sorted)
    }

    override val size: Int get() = pointArray.size
    override val bounds: ChartBounds? get() = metadata.bounds
    override val sortedByX: Boolean get() = metadata.sortedByX
    override val points: List<ChartPoint> = object : AbstractList<ChartPoint>() {
        override val size: Int get() = pointArray.size
        override fun get(index: Int): ChartPoint = pointAt(index)
    }

    override fun xAt(index: Int): Double = pointAt(index).x
    override fun yAt(index: Int): Double = pointAt(index).y
    override fun sampleIdAt(index: Int): Long {
        checkSampleIndex(index)
        return explicitSampleIds?.get(index) ?: firstSampleId + index
    }

    override fun indexOfSample(id: Long): Int {
        if (explicitSampleIds != null) return explicitSampleIds.indexOf(id)
        val index = id - firstSampleId
        return if (id >= firstSampleId && index >= 0L && index < size.toLong()) index.toInt() else -1
    }

    private fun pointAt(index: Int): ChartPoint {
        checkSampleIndex(index)
        return pointArray[index]
    }

    private fun checkSampleIndex(index: Int) {
        if (index < 0 || index >= size) {
            throw IndexOutOfBoundsException("Sample index $index is outside dataset size $size")
        }
    }

    fun append(points: List<ChartPoint>, maxPoints: Int?): OwnedXyData {
        val nextId = nextSampleIdAfter(points.size)
        val totalSize = size.toLong() + points.size.toLong()
        val resultSize = if (maxPoints == null) {
            require(totalSize <= Int.MAX_VALUE.toLong()) { "XY dataset size exceeds the supported limit" }
            totalSize.toInt()
        } else {
            minOf(totalSize, maxPoints.toLong()).toInt()
        }
        val newCount = minOf(points.size, resultSize)
        val oldCount = resultSize - newCount
        val oldStart = size - oldCount
        val newStart = points.size - newCount
        val resultPoints = Array(resultSize) { index ->
            if (index < oldCount) pointArray[oldStart + index] else points[newStart + index - oldCount]
        }
        val resultIds = explicitSampleIds?.let { ids ->
            LongArray(resultSize) { index ->
                if (index < oldCount) ids[oldStart + index]
                else requireNotNull(this.nextSampleId) + (newStart + index - oldCount).toLong()
            }
        }
        val retainedFirstId = when {
            oldCount > 0 -> sampleIdAt(oldStart)
            newCount > 0 -> requireNotNull(this.nextSampleId) + newStart.toLong()
            else -> firstSampleId
        }
        return OwnedXyData(resultPoints, retainedFirstId, nextId, resultIds)
    }

    private fun nextSampleIdAfter(count: Int): Long? {
        if (count == 0) return nextSampleId
        val first = requireNotNull(nextSampleId) { "XY sample IDs are exhausted" }
        val lastOffset = count.toLong() - 1L
        require(first <= Long.MAX_VALUE - lastOffset) { "XY sample IDs are exhausted" }
        val last = first + lastOffset
        return if (last == Long.MAX_VALUE) null else last + 1L
    }
}

private class OwnedGridData(
    override val x: List<Double>,
    override val y: List<Double>,
    override val z: List<List<Double?>>,
) : GridData {
    override val valueRange: ChartRange? = run {
        var min: Double? = null
        var max: Double? = null
        for (row in z) {
            for (value in row) {
                if (value != null) {
                    min = min?.let { minOf(it, value) } ?: value
                    max = max?.let { maxOf(it, value) } ?: value
                }
            }
        }
        if (min == null || max == null) null else ChartRange(min, max)
    }
}

private fun <T> readOnlyList(values: List<T>): List<T> = object : AbstractList<T>() {
    override val size: Int get() = values.size
    override fun get(index: Int): T = values[index]
}

/** Creates an owned XY dataset from [points]. */
public fun xyData(points: Iterable<ChartPoint>): XyData {
    val pointArray = points.toList().toTypedArray()
    return OwnedXyData(pointArray, 0L, pointArray.size.toLong())
}

/** Creates an owned XY dataset from matching coordinate arrays. */
public fun xyData(x: DoubleArray, y: DoubleArray): XyData {
    require(x.size == y.size) { "XY coordinate arrays must have the same size" }
    val pointArray = Array(x.size) { index -> ChartPoint(x[index], y[index]) }
    return OwnedXyData(pointArray, 0L, pointArray.size.toLong())
}

/** Creates an owned XY dataset by selecting coordinates from [items]. */
public fun <T> xyData(items: Iterable<T>, x: (T) -> Double, y: (T) -> Double): XyData {
    val pointArray = items.map { item -> ChartPoint(x(item), y(item)) }.toTypedArray()
    return OwnedXyData(pointArray, 0L, pointArray.size.toLong())
}

/** Creates an owned grid after validating its axes, dimensions, and values. */
public fun gridData(x: List<Double>, y: List<Double>, z: List<List<Double?>>): GridData {
    val ownedX = x.toList()
    val ownedY = y.toList()
    val ownedZ = z.map { row -> row.toList() }

    require(ownedX.all { it.isFinite() } && ownedY.all { it.isFinite() }) {
        "Grid coordinates must be finite"
    }
    require((1 until ownedX.size).all { ownedX[it - 1] < ownedX[it] }) {
        "Grid x coordinates must increase"
    }
    require((1 until ownedY.size).all { ownedY[it - 1] < ownedY[it] }) {
        "Grid y coordinates must increase"
    }
    require(ownedZ.size == ownedY.size) { "Grid row count must match y coordinates" }
    require(ownedZ.all { row -> row.size == ownedX.size }) { "Every grid row must match x coordinates" }
    require(ownedZ.all { row -> row.all { value -> value == null || value.isFinite() } }) {
        "Grid values must be finite or null"
    }

    return OwnedGridData(
        readOnlyList(ownedX),
        readOnlyList(ownedY),
        readOnlyList(ownedZ.map { row -> readOnlyList(row) }),
    )
}

internal fun ownedCopy(data: XyData): XyData {
    if (data is OwnedXyData) return data
    val size = data.size
    require(size >= 0) { "XY dataset size must not be negative" }
    val points = Array(size) { index -> ChartPoint(data.xAt(index), data.yAt(index)) }
    val ids = LongArray(size)
    val seen = mutableSetOf<Long>()
    var maximumId: Long? = null
    for (index in 0 until size) {
        val id = data.sampleIdAt(index)
        require(seen.add(id)) { "XY sample IDs must be unique" }
        ids[index] = id
        maximumId = maximumId?.let { maxOf(it, id) } ?: id
    }
    val nextId = when (maximumId) {
        null -> 0L
        Long.MAX_VALUE -> null
        else -> maximumId + 1L
    }
    return OwnedXyData(points, ids.firstOrNull() ?: 0L, nextId, ids)
}

internal fun ownedCopy(data: GridData): GridData =
    if (data is OwnedGridData) data else gridData(data.x, data.y, data.z)

internal fun appendXyData(data: XyData, points: List<ChartPoint>, maxPoints: Int?): XyData {
    require(maxPoints == null || maxPoints > 0) { "Maximum point count must be positive" }
    val owned = ownedCopy(data) as OwnedXyData
    return owned.append(points, maxPoints)
}
