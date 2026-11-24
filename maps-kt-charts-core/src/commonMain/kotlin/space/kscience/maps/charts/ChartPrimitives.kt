package space.kscience.maps.charts

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.round
import kotlin.jvm.JvmInline
import kotlin.time.Instant

@JvmInline
public value class ChartColor(public val argb: UInt) {
    public val alpha: Int get() = ((argb shr 24) and 0xFFu).toInt()
    public val red: Int get() = ((argb shr 16) and 0xFFu).toInt()
    public val green: Int get() = ((argb shr 8) and 0xFFu).toInt()
    public val blue: Int get() = (argb and 0xFFu).toInt()

    public fun withAlpha(alpha: Float): ChartColor {
        require(alpha in 0f..1f) { "Alpha must be between 0 and 1" }
        val alphaByte = (alpha * 255f).toInt().coerceIn(0, 255).toUInt()
        return ChartColor((argb and 0x00FFFFFFu) or (alphaByte shl 24))
    }

    public companion object {
        public val Transparent: ChartColor = ChartColor(0x00000000u)
        public val Black: ChartColor = ChartColor(0xFF000000u)
        public val White: ChartColor = ChartColor(0xFFFFFFFFu)

        public fun rgb(red: Int, green: Int, blue: Int): ChartColor = argb(255, red, green, blue)

        public fun argb(alpha: Int, red: Int, green: Int, blue: Int): ChartColor {
            require(alpha in 0..255 && red in 0..255 && green in 0..255 && blue in 0..255) {
                "ARGB components must be between 0 and 255"
            }
            return ChartColor(
                (alpha.toUInt() shl 24) or
                    (red.toUInt() shl 16) or
                    (green.toUInt() shl 8) or
                    blue.toUInt()
            )
        }
    }
}

@JvmInline
public value class ChartLength(public val value: Float) {
    init {
        require(value.isFinite() && value >= 0f) { "Chart length must be finite and non-negative" }
    }
}

public data class ChartPoint(
    public val x: Double,
    public val y: Double,
) {
    init {
        require(x.isFinite()) { "Chart point x must be finite" }
        require(y.isFinite()) { "Chart point y must be finite" }
    }
}

public fun ChartPoint(x: Number, y: Number): ChartPoint = ChartPoint(x.toDouble(), y.toDouble())

public fun chartPoint(x: Number, y: Number): ChartPoint = ChartPoint(x, y)

public fun chartPoint(x: Instant, y: Number): ChartPoint = ChartPoint(x.toEpochMilliseconds(), y)

public fun chartPoint(x: Number, y: Instant): ChartPoint = ChartPoint(x, y.toEpochMilliseconds())

public fun Instant.toChartValue(): Double = toEpochMilliseconds().toDouble()

public data class ChartRange(
    public val min: Double,
    public val max: Double,
) {
    init {
        require(min.isFinite()) { "Chart range min must be finite" }
        require(max.isFinite()) { "Chart range max must be finite" }
        require(min <= max) { "Chart range min must not exceed max" }
    }

    public val span: Double get() = max - min

    public operator fun contains(value: Double): Boolean = value in min..max

    public fun expand(relativePadding: Double = 0.05, absolutePadding: Double = 1.0): ChartRange {
        require(relativePadding.isFinite() && relativePadding >= 0.0) { "Relative padding must be finite and non-negative" }
        require(absolutePadding.isFinite() && absolutePadding > 0.0) { "Absolute padding must be finite and positive" }
        if (relativePadding == 0.0 && span != 0.0) return this
        val padding = if (span == 0.0) absolutePadding else span * relativePadding
        return ChartRange(min - padding, max + padding)
    }

    public fun niceTicks(maxTickCount: Int = 6): List<Double> {
        require(maxTickCount >= 2) { "At least two ticks are required" }
        if (span == 0.0) return listOf(min)

        val divisions = (maxTickCount - 1).toDouble()
        val rawStep = if (span.isFinite()) span / divisions else max / divisions - min / divisions
        if (!rawStep.isFinite() || rawStep <= 0.0) return listOf(min, max)
        val step = niceStep(rawStep)
        val tolerance = step * 1e-9
        val start = (floor(min / step) * step).takeIf { it.isFinite() } ?: (ceil(min / step) * step)
        val ticks = mutableListOf<Double>()
        var value = start
        while (value.isFinite() && value <= max + tolerance && ticks.size.toLong() <= maxTickCount.toLong() + 1) {
            val tick = normalizeTick(value, step)
            if (tick >= min - tolerance && tick <= max + tolerance) {
                val bounded = tick.coerceIn(min, max)
                if (ticks.isEmpty() || bounded > ticks.last()) ticks += bounded
            }
            val next = value + step
            if (next <= value) return listOf(min, max)
            value = next
        }
        return ticks.ifEmpty { listOf(min, max) }
    }

    public companion object {
        private fun niceStep(rawStep: Double): Double {
            val exponent = floor(log10(rawStep))
            val base = 10.0.pow(exponent)
            if (base == 0.0) return rawStep
            val fraction = rawStep / base
            val niceFraction = when {
                fraction <= 1.0 -> 1.0
                fraction <= 2.0 -> 2.0
                fraction <= 5.0 -> 5.0
                else -> 10.0
            }
            return (niceFraction * base).takeIf { it.isFinite() } ?: rawStep
        }

        private fun normalizeTick(value: Double, step: Double): Double =
            if (abs(value) < step * 1e-9) 0.0 else value
    }
}

public data class ChartBounds(
    public val x: ChartRange,
    public val y: ChartRange,
) {
    public companion object {
        public val DEFAULT: ChartBounds = ChartBounds(ChartRange(0.0, 1.0), ChartRange(0.0, 1.0))

        public fun from(points: Iterable<ChartPoint>): ChartBounds? {
            val iterator = points.iterator()
            if (!iterator.hasNext()) return null
            val first = iterator.next()
            var minX = first.x
            var maxX = first.x
            var minY = first.y
            var maxY = first.y
            while (iterator.hasNext()) {
                val point = iterator.next()
                minX = kotlin.math.min(minX, point.x)
                maxX = kotlin.math.max(maxX, point.x)
                minY = kotlin.math.min(minY, point.y)
                maxY = kotlin.math.max(maxY, point.y)
            }
            return ChartBounds(ChartRange(minX, maxX), ChartRange(minY, maxY))
        }

        public fun wrap(bounds: Iterable<ChartBounds>): ChartBounds? {
            val iterator = bounds.iterator()
            if (!iterator.hasNext()) return null
            val first = iterator.next()
            var minX = first.x.min
            var maxX = first.x.max
            var minY = first.y.min
            var maxY = first.y.max
            while (iterator.hasNext()) {
                val next = iterator.next()
                minX = kotlin.math.min(minX, next.x.min)
                maxX = kotlin.math.max(maxX, next.x.max)
                minY = kotlin.math.min(minY, next.y.min)
                maxY = kotlin.math.max(maxY, next.y.max)
            }
            return ChartBounds(ChartRange(minX, maxX), ChartRange(minY, maxY))
        }
    }
}

public fun Double.formatChartNumber(): String {
    if (this == 0.0) return "0"
    val absolute = abs(this)
    if (absolute >= 1_000_000.0 || absolute < 0.001) return toString()
    val decimals = when {
        absolute >= 100.0 -> 0
        absolute >= 10.0 -> 1
        absolute >= 1.0 -> 2
        else -> 3
    }
    val factor = 10.0.pow(decimals)
    return (round(this * factor) / factor).toString().removeSuffix(".0")
}

internal fun Iterable<Double>.finiteRangeOrNull(): ChartRange? {
    var minimum = Double.POSITIVE_INFINITY
    var maximum = Double.NEGATIVE_INFINITY
    for (value in this) {
        if (value.isFinite()) {
            minimum = kotlin.math.min(minimum, value)
            maximum = max(maximum, value)
        }
    }
    return if (minimum.isFinite()) ChartRange(minimum, maximum) else null
}
