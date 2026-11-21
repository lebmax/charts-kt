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

internal class OwnedXyData private constructor(
    private val storage: ChunkedXyStorage,
    private val firstSampleId: Long,
    private val nextGeneratedSampleId: Long?,
) : XyData {
    constructor(
        points: Array<ChartPoint>,
        firstSampleId: Long,
        explicitSampleIds: LongArray? = null,
        nextGeneratedSampleId: Long? = initialNextSampleId(firstSampleId, points, explicitSampleIds),
    ) : this(ChunkedXyStorage(points, explicitSampleIds), firstSampleId, nextGeneratedSampleId)

    override val size: Int get() = storage.size
    override val bounds: ChartBounds? get() = storage.bounds
    override val sortedByX: Boolean get() = storage.sortedByX
    override val suggestedBarWidth: Double by lazy {
        if (storage.sortedByX) storage.suggestedBarWidth else automaticBarWidth(points)
    }

    override fun xAt(index: Int): Double = storage.pointAt(index).x
    override fun yAt(index: Int): Double = storage.pointAt(index).y
    override fun sampleIdAt(index: Int): Long = if (storage.explicitIds) storage.idAt(index) else firstSampleId + index

    override fun indexOfSample(id: Long): Int {
        if (storage.explicitIds) return storage.indexOfId(id)
        val index = id - firstSampleId
        return if (index >= 0L && index < size.toLong()) index.toInt() else -1
    }

    override val points: List<ChartPoint> = object : AbstractList<ChartPoint>() {
        override val size: Int get() = storage.size
        override fun get(index: Int): ChartPoint = storage.pointAt(index)
        override fun iterator(): Iterator<ChartPoint> = storage.listIterator(0)
        override fun listIterator(): ListIterator<ChartPoint> = storage.listIterator(0)
        override fun listIterator(index: Int): ListIterator<ChartPoint> = storage.listIterator(index)
    }

    fun append(appends: List<AppendOperation>): OwnedXyData {
        if (appends.isEmpty()) return this
        var logicalSize = size.toLong()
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
        val nextId = requireNotNull(nextGeneratedSampleId) { "No sample IDs remain" }
        val lastAssignedSampleId = nextId.checkedAdd(appendedSize - 1L)
        require(lastAssignedSampleId != null) { "Sample ID range exhausted" }
        val followingSampleId = lastAssignedSampleId.checkedAdd(1L)

        val retainedFirstId = if (resultSize == 0) firstSampleId else {
            if (retainedStart < size) sampleIdAt(retainedStart.toInt())
            else nextId + (retainedStart - size)
        }
        return OwnedXyData(
            storage.append(appends, retainedStart, resultSize, nextId),
            retainedFirstId,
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
