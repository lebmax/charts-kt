package space.kscience.maps.charts

private const val BLOCK_SHIFT = 9
private const val BLOCK_SIZE = 1 shl BLOCK_SHIFT
private const val BLOCK_MASK = BLOCK_SIZE - 1

internal class ChunkedXyStorage private constructor(
    private val blocks: Array<PointBlock>,
    private val headOffset: Int,
    val size: Int,
    val explicitIds: Boolean,
) {
    constructor(points: Array<ChartPoint>, ids: LongArray?) : this(
        Array((points.size.toLong() + BLOCK_MASK).div(BLOCK_SIZE).toInt()) { block ->
            val start = block * BLOCK_SIZE
            val end = minOf(points.size.toLong(), start.toLong() + BLOCK_SIZE).toInt()
            val values = arrayOfNulls<ChartPoint>(end - start)
            points.copyInto(values, endIndex = end, startIndex = start)
            val sampleIds = ids?.let { LongArray(end - start).apply { it.copyInto(this, endIndex = end, startIndex = start) } }
            PointBlock(values, sampleIds, 0, end - start)
        },
        0,
        points.size,
        ids != null,
    )

    private val summary: PointSummary? = if (size == 0) null else run {
        var minX = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        var firstX = 0.0
        var previousX = Double.NEGATIVE_INFINITY
        var sorted = true
        for (index in blocks.indices) {
            val block = blocks[index]
            val start = if (index == 0) headOffset else block.start
            val part = if (start == block.start) block.summary else summarize(block.points, start, block.end)
            if (index == 0) firstX = part.firstX
            minX = minOf(minX, part.minX)
            maxX = maxOf(maxX, part.maxX)
            minY = minOf(minY, part.minY)
            maxY = maxOf(maxY, part.maxY)
            sorted = sorted && part.sorted && previousX <= part.firstX
            previousX = part.lastX
        }
        PointSummary(minX, maxX, minY, maxY, firstX, previousX, sorted)
    }

    val bounds: ChartBounds? = summary?.let { ChartBounds(ChartRange(it.minX, it.maxX), ChartRange(it.minY, it.maxY)) }
    val sortedByX: Boolean = summary?.sorted ?: true

    val suggestedBarWidth: Double
        get() {
            var gap = 0.0
            var previousX = 0.0
            for (index in blocks.indices) {
                val block = blocks[index]
                val start = if (index == 0) headOffset else block.start
                if (index > 0) {
                    val firstX = if (start == block.start) block.summary.firstX else block.points[start]!!.x
                    val boundaryGap = firstX - previousX
                    if (boundaryGap > 0.0 && (gap == 0.0 || boundaryGap < gap)) gap = boundaryGap
                }
                // A partial head must ignore the minimum of evicted samples.
                val partGap = if (start == block.start) block.minimumPositiveXGap else minimumPositiveXGap(block.points, start, block.end)
                if (partGap > 0.0 && (gap == 0.0 || partGap < gap)) gap = partGap
                previousX = block.summary.lastX
            }
            return if (gap > 0.0) gap * 0.8 else 0.8
        }

    fun pointAt(index: Int): ChartPoint {
        checkIndex(index)
        val position = headOffset + index
        return blocks[position ushr BLOCK_SHIFT].points[position and BLOCK_MASK]!!
    }

    fun listIterator(index: Int): ListIterator<ChartPoint> {
        if (index < 0 || index > size) throw IndexOutOfBoundsException("Index $index, size $size")
        return object : ListIterator<ChartPoint> {
            private var cursor = index
            private var blockIndex = (headOffset + index) ushr BLOCK_SHIFT
            private var slot = (headOffset + index) and BLOCK_MASK
            private var values = blocks.getOrNull(blockIndex)?.points

            override fun hasNext(): Boolean = cursor < size
            override fun hasPrevious(): Boolean = cursor > 0
            override fun nextIndex(): Int = cursor
            override fun previousIndex(): Int = cursor - 1

            override fun next(): ChartPoint {
                if (!hasNext()) throw NoSuchElementException()
                if (slot == BLOCK_SIZE) {
                    blockIndex++
                    slot = 0
                    values = blocks[blockIndex].points
                }
                val point = values!![slot]!!
                slot++
                cursor++
                return point
            }

            override fun previous(): ChartPoint {
                if (!hasPrevious()) throw NoSuchElementException()
                if (slot == 0) {
                    blockIndex--
                    slot = BLOCK_SIZE
                    values = blocks[blockIndex].points
                }
                slot--
                cursor--
                return values!![slot]!!
            }
        }
    }

    fun idAt(index: Int): Long {
        checkIndex(index)
        val position = headOffset + index
        return blocks[position ushr BLOCK_SHIFT].ids!![position and BLOCK_MASK]
    }

    fun indexOfId(id: Long): Int {
        for (blockIndex in blocks.indices) {
            val block = blocks[blockIndex]
            val start = if (blockIndex == 0) headOffset else block.start
            val ids = block.ids!!
            for (index in start until block.end) {
                if (ids[index] == id) return (blockIndex shl BLOCK_SHIFT) + index - headOffset
            }
        }
        return -1
    }

    fun append(appends: List<AppendOperation>, retainedStart: Long, resultSize: Int, nextId: Long): ChunkedXyStorage {
        val newHead = ((headOffset.toLong() + retainedStart) and BLOCK_MASK.toLong()).toInt()
        val result = ArrayList<PointBlock>(((newHead.toLong() + resultSize + BLOCK_MASK) / BLOCK_SIZE).toInt())
        val oldStart = minOf(retainedStart, size.toLong()).toInt()
        if (oldStart < size) {
            val firstBlock = (headOffset + oldStart) ushr BLOCK_SHIFT
            for (index in firstBlock until blocks.size) result.add(blocks[index])
        }

        var tail: Array<ChartPoint?>? = null
        var tailIds: LongArray? = null
        var tailStart = 0
        var tailEnd = 0
        // Published blocks are never written. Only the incomplete tail is copied.
        if (result.isNotEmpty() && result.last().end < BLOCK_SIZE) {
            val previous = result.removeAt(result.lastIndex)
            tailStart = if (result.isEmpty()) newHead else previous.start
            tailEnd = previous.end
            tail = arrayOfNulls(BLOCK_SIZE)
            previous.points.copyInto(tail, tailStart, tailStart, tailEnd)
            tailIds = previous.ids?.let { ids ->
                LongArray(BLOCK_SIZE).apply { ids.copyInto(this, tailStart, tailStart, tailEnd) }
            }
        }

        var batchStart = size.toLong()
        for (append in appends) {
            val first = (retainedStart - batchStart).coerceIn(0L, append.points.size.toLong()).toInt()
            for (index in first until append.points.size) {
                if (tail == null) {
                    tail = arrayOfNulls(BLOCK_SIZE)
                    tailIds = if (explicitIds) LongArray(BLOCK_SIZE) else null
                    tailStart = ((headOffset.toLong() + batchStart + index) and BLOCK_MASK.toLong()).toInt()
                    tailEnd = tailStart
                }
                tail[tailEnd] = append.points[index]
                tailIds?.set(tailEnd, nextId + (batchStart + index - size))
                tailEnd++
                if (tailEnd == BLOCK_SIZE) {
                    result.add(PointBlock(tail, tailIds, tailStart, tailEnd))
                    tail = null
                    tailIds = null
                }
            }
            batchStart += append.points.size
        }
        if (tail != null) result.add(PointBlock(tail, tailIds, tailStart, tailEnd))
        return ChunkedXyStorage(result.toTypedArray(), newHead, resultSize, explicitIds)
    }

    private fun checkIndex(index: Int) {
        if (index < 0 || index >= size) throw IndexOutOfBoundsException("Index $index, size $size")
    }
}

private class PointBlock(
    val points: Array<ChartPoint?>,
    val ids: LongArray?,
    val start: Int,
    val end: Int,
) {
    val summary: PointSummary = summarize(points, start, end)
    val minimumPositiveXGap: Double by lazy(LazyThreadSafetyMode.PUBLICATION) {
        minimumPositiveXGap(points, start, end)
    }
}

private fun minimumPositiveXGap(points: Array<ChartPoint?>, start: Int, end: Int): Double {
    var previous = points[start]!!.x
    var gap = 0.0
    for (index in start + 1 until end) {
        val current = points[index]!!.x
        val difference = current - previous
        // Zero means no positive gap; Infinity remains a valid overflowed gap.
        if (difference > 0.0 && (gap == 0.0 || difference < gap)) gap = difference
        previous = current
    }
    return gap
}

private class PointSummary(
    val minX: Double,
    val maxX: Double,
    val minY: Double,
    val maxY: Double,
    val firstX: Double,
    val lastX: Double,
    val sorted: Boolean,
)

private fun summarize(points: Array<ChartPoint?>, start: Int, end: Int): PointSummary {
    val first = points[start]!!
    var minX = first.x
    var maxX = first.x
    var minY = first.y
    var maxY = first.y
    var previousX = first.x
    var sorted = true
    for (index in start + 1 until end) {
        val point = points[index]!!
        minX = minOf(minX, point.x)
        maxX = maxOf(maxX, point.x)
        minY = minOf(minY, point.y)
        maxY = maxOf(maxY, point.y)
        sorted = sorted && previousX <= point.x
        previousX = point.x
    }
    return PointSummary(minX, maxX, minY, maxY, first.x, previousX, sorted)
}
