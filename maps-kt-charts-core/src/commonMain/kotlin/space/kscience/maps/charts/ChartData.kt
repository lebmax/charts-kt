package space.kscience.maps.charts

public interface ChartData

public interface XyData : ChartData {
    public val size: Int
    public val bounds: ChartBounds?
    public val sortedByX: Boolean
    public val suggestedBarWidth: Double

    public fun xAt(index: Int): Double
    public fun yAt(index: Int): Double
    public fun sampleIdAt(index: Int): Long
    public fun indexOfSample(id: Long): Int

    public val points: List<ChartPoint>
}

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

internal class OwnedXyData(
    private val pointArray: Array<ChartPoint>,
    private val firstSampleId: Long,
    private val explicitSampleIds: LongArray? = null,
    private val nextGeneratedSampleId: Long? = initialNextSampleId(firstSampleId, pointArray, explicitSampleIds),
) : XyData {
    private data class Metadata(val bounds: ChartBounds?, val sortedByX: Boolean)

    private val metadata: Metadata = run {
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
    override val suggestedBarWidth: Double by lazy { automaticBarWidth(points) }

    override fun xAt(index: Int): Double = pointArray[index].x
    override fun yAt(index: Int): Double = pointArray[index].y
    override fun sampleIdAt(index: Int): Long = explicitSampleIds?.get(index) ?: firstSampleId + index

    override fun indexOfSample(id: Long): Int {
        if (explicitSampleIds != null) return explicitSampleIds.indexOf(id)
        val index = id - firstSampleId
        return if (index >= 0L && index < size.toLong()) index.toInt() else -1
    }

    override val points: List<ChartPoint> = object : AbstractList<ChartPoint>() {
        override val size: Int get() = pointArray.size
        override fun get(index: Int): ChartPoint = pointArray[index]
    }

    fun append(appends: List<AppendOperation>): OwnedXyData {
        if (appends.isEmpty()) return this
        var logicalSize = pointArray.size.toLong()
        var retainedStart = 0L
        var retainedSize = logicalSize
        var appendedSize = 0L
        for (append in appends) {
            val batchSize = append.points.size.toLong()
            logicalSize = logicalSize.checkedAdd(batchSize) ?: error("Dataset size is too large")
            appendedSize = appendedSize.checkedAdd(batchSize) ?: error("Dataset size is too large")
            retainedSize += batchSize
            append.maxPoints?.let { limit ->
                val dropped = (retainedSize - limit.toLong()).coerceAtLeast(0L)
                retainedStart += dropped
                retainedSize -= dropped
            }
        }
        require(retainedSize <= Int.MAX_VALUE.toLong()) { "Dataset size is too large" }
        val resultSize = retainedSize.toInt()
        val resultPoints = arrayOfNulls<ChartPoint>(resultSize)
        val resultIds = explicitSampleIds?.let { LongArray(resultSize) }
        val nextId = requireNotNull(nextGeneratedSampleId) { "No sample IDs remain" }
        val lastAssignedSampleId = nextId.checkedAdd(appendedSize - 1L)
        require(lastAssignedSampleId != null) { "Sample ID range exhausted" }
        val followingSampleId = lastAssignedSampleId.checkedAdd(1L)

        val oldStart = retainedStart.coerceAtMost(pointArray.size.toLong()).toInt()
        val oldEnd = minOf(pointArray.size.toLong(), logicalSize).toInt()
        if (oldStart < oldEnd) {
            val oldCount = oldEnd - oldStart
            pointArray.copyInto(resultPoints, destinationOffset = oldStart - retainedStart.toInt(), startIndex = oldStart, endIndex = oldEnd)
            if (resultIds != null) {
                explicitSampleIds.copyInto(
                    resultIds,
                    destinationOffset = oldStart - retainedStart.toInt(),
                    startIndex = oldStart,
                    endIndex = oldEnd,
                )
            }
            check(oldCount <= resultSize)
        }
        var batchStart = pointArray.size.toLong()
        for (append in appends) {
            val batchEnd = batchStart + append.points.size
            val copyStart = maxOf(retainedStart, batchStart)
            val copyEnd = minOf(logicalSize, batchEnd)
            for (globalIndex in copyStart until copyEnd) {
                val destination = (globalIndex - retainedStart).toInt()
                val pointIndex = (globalIndex - batchStart).toInt()
                resultPoints[destination] = append.points[pointIndex]
                resultIds?.set(destination, nextId + (globalIndex - pointArray.size))
            }
            batchStart = batchEnd
        }
        val retainedFirstId = if (resultSize == 0) firstSampleId else {
            if (retainedStart < pointArray.size) sampleIdAt(retainedStart.toInt())
            else nextId + (retainedStart - pointArray.size)
        }
        @Suppress("UNCHECKED_CAST")
        val retainedPoints = resultPoints as Array<ChartPoint>
        return OwnedXyData(
            retainedPoints,
            retainedFirstId,
            resultIds,
            followingSampleId,
        )
    }
}

private fun initialNextSampleId(
    firstSampleId: Long,
    points: Array<ChartPoint>,
    explicitSampleIds: LongArray?,
): Long? = if (explicitSampleIds == null) {
    firstSampleId.checkedAdd(points.size.toLong())
} else if (explicitSampleIds.isEmpty()) {
    0L
} else {
    explicitSampleIds.maxOrNull()!!.checkedAdd(1L)
}

private fun Long.checkedAdd(value: Long): Long? =
    if ((value > 0L && this > Long.MAX_VALUE - value) || (value < 0L && this < Long.MIN_VALUE - value)) null else this + value

private class OwnedGridData(
    override val x: List<Double>,
    override val y: List<Double>,
    override val z: List<List<Double?>>,
) : GridData {
    override val valueRange: ChartRange? = z.asSequence().flatten().filterNotNull().asIterable().finiteRangeOrNull()
}

private fun <T> readOnlyList(values: List<T>): List<T> = object : AbstractList<T>() {
    override val size: Int get() = values.size
    override fun get(index: Int): T = values[index]
}

public fun xyData(points: Iterable<ChartPoint>): XyData {
    val ownedPoints = points.toList().toTypedArray()
    return OwnedXyData(ownedPoints, 0L)
}

public fun xyData(x: DoubleArray, y: DoubleArray): XyData {
    require(x.size == y.size) { "XY coordinate arrays must have the same size" }
    val points = Array(x.size) { index -> ChartPoint(x[index], y[index]) }
    return OwnedXyData(points, 0L)
}

public fun <T> xyData(items: Iterable<T>, x: (T) -> Double, y: (T) -> Double): XyData {
    val points = items.map { item -> ChartPoint(x(item), y(item)) }.toTypedArray()
    return OwnedXyData(points, 0L)
}

public fun gridData(x: List<Double>, y: List<Double>, z: List<List<Double?>>): GridData {
    val ownedX = x.toList()
    val ownedY = y.toList()
    val ownedZ = z.map { row -> row.toList() }
    require(ownedX.all(Double::isFinite) && ownedY.all(Double::isFinite)) {
        "Grid coordinates must be finite"
    }
    require((1 until ownedX.size).all { ownedX[it - 1] < ownedX[it] }) {
        "Grid x coordinates must increase"
    }
    require((1 until ownedY.size).all { ownedY[it - 1] < ownedY[it] }) {
        "Grid y coordinates must increase"
    }
    require(ownedZ.size == ownedY.size) { "Grid row count must match y coordinates" }
    require(ownedZ.all { it.size == ownedX.size }) { "Every grid row must match x coordinates" }
    require(ownedZ.all { row -> row.all { value -> value == null || value.isFinite() } }) {
        "Grid values must be finite or null"
    }
    return OwnedGridData(
        readOnlyList(ownedX),
        readOnlyList(ownedY),
        readOnlyList(ownedZ.map { row -> readOnlyList(row) }),
    )
}

internal fun ownedCopy(data: XyData): OwnedXyData {
    if (data is OwnedXyData) return data
    val points = Array(data.size) { index -> ChartPoint(data.xAt(index), data.yAt(index)) }
    val ids = LongArray(data.size) { index -> data.sampleIdAt(index) }
    require(ids.toSet().size == ids.size) { "XY sample IDs must be unique" }
    return OwnedXyData(points, if (ids.isEmpty()) 0L else ids[0], ids)
}

internal fun ownedCopy(data: GridData): GridData =
    if (data is OwnedGridData) data else gridData(data.x, data.y, data.z)

internal fun ownedGridData(data: GridData): GridData =
    if (data is OwnedGridData) data else ownedCopy(data)
