package space.kscience.maps.charts

import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class StackedBoundsTest {
    @Test
    fun emptyAndHiddenBarsHaveNoDataBounds() {
        val empty = resolveBars(listOf(StackedBoundsInput(emptyList())))
        assertMatchesMapOracle(empty)
        assertNull(empty.dataBounds)
        assertEquals(ChartBounds.DEFAULT, empty.effectiveBounds())

        val hidden = resolveBars(
            listOf(
                StackedBoundsInput(
                    points = listOf(ChartPoint(100.0, 200.0)),
                    visible = false,
                ),
            ),
        )
        assertMatchesMapOracle(hidden)
        assertNull(hidden.dataBounds)
        assertEquals(ChartBounds.DEFAULT, hidden.effectiveBounds())
    }

    @Test
    fun differentBaselinesWidthsAndDuplicateXMatchMapOracleInBothModes() {
        val inputs = listOf(
            StackedBoundsInput(
                points = listOf(ChartPoint(1.0, 15.0), ChartPoint(1.0, 5.0), ChartPoint(2.0, 12.0)),
                baseline = 10.0,
                width = 0.25,
            ),
            StackedBoundsInput(
                points = listOf(ChartPoint(1.0, -2.0), ChartPoint(2.0, -10.0), ChartPoint(2.0, 1.0)),
                baseline = -4.0,
                width = 1.5,
            ),
        )
        val stacked = resolveBars(inputs, BarMode.Stack)
        val overlay = resolveBars(inputs, BarMode.Overlay)

        assertMatchesMapOracle(stacked)
        assertMatchesMapOracle(overlay)
        assertTrue(requireNotNull(stacked.dataBounds).y.max > requireNotNull(overlay.dataBounds).y.max)
    }

    @Test
    fun mapOraclePreservesLayerThenSampleFloatingPointOrder() {
        val largeFirst = resolveBars(
            listOf(
                StackedBoundsInput(
                    listOf(ChartPoint(0.0, 1.0e16), ChartPoint(0.0, 1.0)),
                ),
                StackedBoundsInput(listOf(ChartPoint(0.0, 1.0))),
            ),
        )
        val smallFirst = resolveBars(
            listOf(
                StackedBoundsInput(listOf(ChartPoint(0.0, 1.0))),
                StackedBoundsInput(
                    listOf(ChartPoint(0.0, 1.0), ChartPoint(0.0, 1.0e16)),
                ),
            ),
        )

        assertMatchesMapOracle(largeFirst)
        assertMatchesMapOracle(smallFirst)
        assertEquals(1.0e16.toBits(), requireNotNull(largeFirst.dataBounds).y.max.toBits())
        assertEquals(1.0000000000000002e16.toBits(), requireNotNull(smallFirst.dataBounds).y.max.toBits())
        assertNotEquals(largeFirst.dataBounds, smallFirst.dataBounds)
    }

    @Test
    fun alignedDisjointAndSparseSortedGridsMatchMapOracleForTwoAndEightLayers() {
        for (layerCount in listOf(2, 8)) {
            for (grid in StackedBoundsGrid.values()) {
                val inputs = (0 until layerCount).map { layerIndex ->
                    val baseline = (layerIndex % 5 - 2) * 0.5
                    val points = (0 until 24).map { sampleIndex ->
                        val x = when (grid) {
                            StackedBoundsGrid.ALIGNED -> sampleIndex.toDouble()
                            StackedBoundsGrid.DISJOINT ->
                                sampleIndex * (layerCount + 1.0) + layerIndex
                            StackedBoundsGrid.SPARSE -> {
                                val lane = sampleIndex * (layerCount + 1.0)
                                if (sampleIndex % 8 == 0) lane else lane + layerIndex
                            }
                        }
                        val delta = when ((sampleIndex + layerIndex) % 5) {
                            0 -> -2.5
                            1 -> -0.25
                            2 -> 0.0
                            3 -> 0.5
                            else -> 3.0
                        }
                        ChartPoint(x, baseline + delta)
                    }
                    StackedBoundsInput(
                        points = points,
                        baseline = baseline,
                        width = 0.125 + layerIndex * 0.0625,
                    )
                }

                for (mode in listOf(BarMode.Stack, BarMode.Overlay)) {
                    val resolved = resolveBars(inputs, mode)
                    assertTrue(resolved.spec.layers.filterIsInstance<BarChartLayer>().all {
                        resolved.xy(it).sortedByX
                    })
                    assertMatchesMapOracle(resolved)
                }
            }
        }
    }

    @Test
    fun unsortedAndFixedSeedDuplicateInputsMatchMapOracle() {
        val unsorted = resolveBars(
            listOf(
                StackedBoundsInput(
                    points = listOf(
                        ChartPoint(3.0, 4.0),
                        ChartPoint(1.0, -2.0),
                        ChartPoint(3.0, 5.0),
                        ChartPoint(0.0, -1.0),
                    ),
                    baseline = 1.5,
                    width = null,
                ),
                StackedBoundsInput(
                    points = listOf(
                        ChartPoint(2.0, -3.0),
                        ChartPoint(0.0, 2.0),
                        ChartPoint(2.0, 1.0),
                    ),
                    baseline = -0.5,
                    width = 0.6,
                ),
            ),
        )
        assertTrue(unsorted.spec.layers.filterIsInstance<BarChartLayer>().any {
            !unsorted.xy(it).sortedByX
        })
        assertMatchesMapOracle(unsorted)

        for (seed in listOf(0x51A7, 0x7A11, 0xC0FFEE)) {
            val random = Random(seed)
            val inputs = (0 until 8).map { layerIndex ->
                val baseline = listOf(-1.5, 0.0, 1.25, -2.0)[layerIndex % 4]
                val points = List(40) {
                    val x = when (random.nextInt(16)) {
                        0 -> -0.0
                        1 -> 0.0
                        else -> random.nextInt(-5, 6).toDouble()
                    }
                    val delta = random.nextInt(-16, 17) / 4.0
                    ChartPoint(x, baseline + delta)
                }
                StackedBoundsInput(
                    points = points,
                    baseline = baseline,
                    width = if (layerIndex % 3 == 0) null else 0.25 + layerIndex * 0.125,
                )
            }
            assertMatchesMapOracle(resolveBars(inputs))
        }
    }

    @Test
    fun signedZeroXKeysMatchTheOriginalMapBehavior() {
        val resolved = resolveBars(
            listOf(
                StackedBoundsInput(listOf(ChartPoint(-0.0, 2.0))),
                StackedBoundsInput(listOf(ChartPoint(0.0, 3.0))),
            ),
        )
        val bars = resolved.spec.layers.filterIsInstance<BarChartLayer>()

        assertEquals((-0.0).toBits(), resolved.xy(bars[0]).xAt(0).toBits())
        assertEquals(0.0.toBits(), resolved.xy(bars[1]).xAt(0).toBits())
        assertMatchesMapOracle(resolved)
    }

    @Test
    fun signedZeroYAndBaselinesMatchAcrossDuplicateSamplesAndLayerPermutations() {
        val positiveBaseline = StackedBoundsInput(
            points = listOf(ChartPoint(0.0, -0.0), ChartPoint(0.0, 0.0), ChartPoint(1.0, -0.0)),
            baseline = 0.0,
        )
        val positiveBaselineReversedDuplicates = positiveBaseline.copy(
            points = listOf(ChartPoint(0.0, 0.0), ChartPoint(0.0, -0.0), ChartPoint(1.0, -0.0)),
        )
        val negativeBaseline = StackedBoundsInput(
            points = listOf(ChartPoint(0.0, 0.0), ChartPoint(0.0, -0.0), ChartPoint(1.0, 0.0)),
            baseline = -0.0,
        )
        val negativeBaselineReversedDuplicates = negativeBaseline.copy(
            points = listOf(ChartPoint(0.0, -0.0), ChartPoint(0.0, 0.0), ChartPoint(1.0, 0.0)),
        )
        val permutations = listOf(
            listOf(positiveBaseline, negativeBaseline),
            listOf(negativeBaseline, positiveBaseline),
            listOf(positiveBaselineReversedDuplicates, negativeBaseline),
            listOf(negativeBaselineReversedDuplicates, positiveBaseline),
        )

        for (inputs in permutations) {
            val resolved = resolveBars(inputs)
            assertTrue(resolved.spec.layers.filterIsInstance<BarChartLayer>().all { resolved.xy(it).sortedByX })
            assertMatchesMapOracle(resolved)
        }
    }

    @Test
    fun rollingSnapshotsFromIndependentSourcesKeepOldBoundsAndRecomputeCurrentBounds() {
        val firstStore = ChartDataStore()
        val secondStore = ChartDataStore()
        val firstKey = firstStore.addXy(
            "first",
            xyData(listOf(ChartPoint(0.0, 9.0), ChartPoint(1.0, 3.0))),
        )
        val secondKey = secondStore.addXy(
            "second",
            xyData(listOf(ChartPoint(0.0, -5.0), ChartPoint(1.0, -2.0))),
        )
        assertTrue(firstStore.snapshot.sourceIdentity !== secondStore.snapshot.sourceIdentity)

        val firstLayer = BarChartLayer("first", firstKey, width = 0.5)
        val secondLayer = BarChartLayer("second", secondKey, width = 0.5)
        val spec = ChartSpec(listOf(firstLayer, secondLayer), barMode = BarMode.Stack)
        val originalSnapshot = composeChartSnapshots(firstStore.snapshot, secondStore.snapshot)
        val original = resolveChart(spec, originalSnapshot).requireResolved()
        val originalBounds = original.dataBounds
        assertMatchesMapOracle(original)

        assertTrue(firstStore.append(firstKey, listOf(ChartPoint(2.0, 1.0)), maxPoints = 2))
        val afterFirstRoll = composeChartSnapshots(firstStore.snapshot, secondStore.snapshot)
        assertSame(originalSnapshot.require(secondKey), afterFirstRoll.require(secondKey))
        val firstOnly = resolveChart(spec, afterFirstRoll).requireResolved()
        assertMatchesMapOracle(firstOnly)

        assertTrue(secondStore.append(secondKey, listOf(ChartPoint(2.0, -1.0)), maxPoints = 2))
        val current = resolveChart(
            spec,
            composeChartSnapshots(firstStore.snapshot, secondStore.snapshot),
        ).requireResolved()
        assertMatchesMapOracle(current)

        assertEquals(2, original.xy(firstLayer).size)
        assertEquals(listOf(ChartPoint(0.0, 9.0), ChartPoint(1.0, 3.0)), original.xy(firstLayer).points)
        assertBoundsBitwise(originalBounds, original.dataBounds, "old snapshot after rolling appends")
        assertNotEquals(original.dataBounds, current.dataBounds)
    }

    @Test
    fun largeFiniteStackResolvesWhileOverflowAndBaselineValidationRemainInvalid() {
        val largeFinite = resolveBars(
            listOf(
                StackedBoundsInput(listOf(ChartPoint(0.0, Double.MAX_VALUE / 4.0))),
                StackedBoundsInput(listOf(ChartPoint(0.0, Double.MAX_VALUE / 4.0))),
            ),
        )
        assertMatchesMapOracle(largeFinite)

        val overflowFixture = stackedBoundsFixture(
            listOf(
                StackedBoundsInput(listOf(ChartPoint(0.0, Double.MAX_VALUE))),
                StackedBoundsInput(listOf(ChartPoint(0.0, Double.MAX_VALUE))),
            ),
        )
        val overflow = assertIs<ChartResolution.Invalid>(
            resolveChart(overflowFixture.spec, overflowFixture.snapshot),
        )
        assertTrue(overflow.errors.any { it.message.contains("finite") })

        val baselineFixture = stackedBoundsFixture(
            listOf(StackedBoundsInput(listOf(ChartPoint(0.0, 1.0)), baseline = 0.0)),
            yAxis = ChartAxis(scale = ChartScale.Log()),
        )
        val baselineInvalid = assertIs<ChartResolution.Invalid>(
            resolveChart(baselineFixture.spec, baselineFixture.snapshot),
        )
        assertTrue(baselineInvalid.errors.any { it.message.contains("baseline is outside y domain") })
    }
}

private enum class StackedBoundsGrid {
    ALIGNED,
    DISJOINT,
    SPARSE,
}

private data class StackedBoundsInput(
    val points: List<ChartPoint>,
    val baseline: Double = 0.0,
    val width: Double? = 0.8,
    val visible: Boolean = true,
)

private data class StackedBoundsChartFixture(
    val spec: ChartSpec,
    val snapshot: ChartDataSnapshot,
)

private fun stackedBoundsFixture(
    inputs: List<StackedBoundsInput>,
    barMode: BarMode = BarMode.Stack,
    xAxis: ChartAxis = ChartAxis(),
    yAxis: ChartAxis = ChartAxis(),
): StackedBoundsChartFixture {
    val store = ChartDataStore()
    val layers = inputs.mapIndexed { index, input ->
        val key = store.addXy("data-$index", xyData(input.points))
        BarChartLayer(
            id = "bar-$index",
            data = key,
            baseline = input.baseline,
            width = input.width,
            visible = input.visible,
        )
    }
    return StackedBoundsChartFixture(
        spec = ChartSpec(layers, xAxis = xAxis, yAxis = yAxis, barMode = barMode),
        snapshot = store.snapshot,
    )
}

private fun resolveBars(
    inputs: List<StackedBoundsInput>,
    barMode: BarMode = BarMode.Stack,
): ResolvedChart {
    val fixture = stackedBoundsFixture(inputs, barMode)
    return resolveChart(fixture.spec, fixture.snapshot).requireResolved()
}

private fun assertMatchesMapOracle(resolved: ResolvedChart) {
    val expectedDataBounds = originalMapBounds(resolved)
    assertBoundsBitwise(expectedDataBounds, resolved.dataBounds, "dataBounds")
    assertBoundsBitwise(
        originalMapEffectiveBounds(resolved, expectedDataBounds),
        resolved.effectiveBounds(),
        "effectiveBounds",
    )
}

private fun originalMapBounds(resolved: ResolvedChart): ChartBounds? {
    val bounds = mutableListOf<ChartBounds>()
    for (layer in resolved.spec.layers) {
        if (!layer.visible) continue
        val layerBounds = when (layer) {
            is LineChartLayer -> originalPointBounds(resolved.xy(layer))
            is ScatterChartLayer -> originalPointBounds(resolved.xy(layer))
            is AreaChartLayer -> originalPointBounds(resolved.xy(layer))?.let { raw ->
                raw.copy(y = ChartRange(min(raw.y.min, layer.baseline), max(raw.y.max, layer.baseline)))
            }
            is BarChartLayer -> originalBarBounds(resolved, layer)
            is HeatmapChartLayer -> {
                val grid = resolved.grid(layer)
                if (grid.x.isEmpty() || grid.y.isEmpty()) {
                    null
                } else {
                    ChartBounds(originalCenterRange(grid.x), originalCenterRange(grid.y))
                }
            }
        }
        if (layerBounds != null) bounds += layerBounds
    }
    if (resolved.spec.barMode == BarMode.Stack) {
        originalMapStackedBounds(resolved)?.let { bounds += it }
    }
    return originalWrap(bounds)
}

private fun originalBarBounds(resolved: ResolvedChart, layer: BarChartLayer): ChartBounds? {
    val raw = originalPointBounds(resolved.xy(layer)) ?: return null
    val halfWidth = resolved.barWidth(layer) / 2.0
    return ChartBounds(
        ChartRange(raw.x.min - halfWidth, raw.x.max + halfWidth),
        ChartRange(min(raw.y.min, layer.baseline), max(raw.y.max, layer.baseline)),
    )
}

private fun originalMapStackedBounds(resolved: ResolvedChart): ChartBounds? {
    val positive = mutableMapOf<Double, Double>()
    val negative = mutableMapOf<Double, Double>()
    var left = Double.POSITIVE_INFINITY
    var right = Double.NEGATIVE_INFINITY
    var bottom = Double.POSITIVE_INFINITY
    var top = Double.NEGATIVE_INFINITY

    // Preserve the original layer -> sample floating-point addition order.
    for (layer in resolved.spec.layers.filterIsInstance<BarChartLayer>().filter { it.visible }) {
        val data = resolved.xy(layer)
        val halfWidth = resolved.barWidth(layer) / 2.0
        for (index in 0 until data.size) {
            val x = data.xAt(index)
            val y = data.yAt(index)
            val sums = if (y >= layer.baseline) positive else negative
            val base = sums[x] ?: layer.baseline
            val end = base + (y - layer.baseline)
            sums[x] = end
            left = min(left, x - halfWidth)
            right = max(right, x + halfWidth)
            bottom = min(bottom, min(base, end))
            top = max(top, max(base, end))
        }
    }
    return if (left.isFinite()) {
        ChartBounds(ChartRange(left, right), ChartRange(bottom, top))
    } else {
        null
    }
}

private fun originalPointBounds(data: XyData): ChartBounds? {
    if (data.size == 0) return null
    var minX = data.xAt(0)
    var maxX = minX
    var minY = data.yAt(0)
    var maxY = minY
    for (index in 1 until data.size) {
        val x = data.xAt(index)
        val y = data.yAt(index)
        minX = min(minX, x)
        maxX = max(maxX, x)
        minY = min(minY, y)
        maxY = max(maxY, y)
    }
    return ChartBounds(ChartRange(minX, maxX), ChartRange(minY, maxY))
}

private fun originalCenterRange(centers: List<Double>): ChartRange {
    if (centers.size == 1) return ChartRange(centers[0] - 0.5, centers[0] + 0.5)
    return ChartRange(
        centers.first() - (centers[1] - centers.first()) / 2.0,
        centers.last() + (centers.last() - centers[centers.lastIndex - 1]) / 2.0,
    )
}

private fun originalWrap(bounds: List<ChartBounds>): ChartBounds? {
    if (bounds.isEmpty()) return null
    var minX = bounds[0].x.min
    var maxX = bounds[0].x.max
    var minY = bounds[0].y.min
    var maxY = bounds[0].y.max
    for (index in 1 until bounds.size) {
        val next = bounds[index]
        minX = min(minX, next.x.min)
        maxX = max(maxX, next.x.max)
        minY = min(minY, next.y.min)
        maxY = max(maxY, next.y.max)
    }
    return ChartBounds(ChartRange(minX, maxX), ChartRange(minY, maxY))
}

private fun originalMapEffectiveBounds(
    resolved: ResolvedChart,
    dataBounds: ChartBounds?,
): ChartBounds {
    val spec = resolved.spec
    return ChartBounds(
        spec.xAxis.range
            ?: dataBounds?.x?.let { spec.xAxis.scale.expand(it, 0.05) }
            ?: originalDefaultRange(spec.xAxis.scale),
        spec.yAxis.range
            ?: dataBounds?.y?.let { spec.yAxis.scale.expand(it, 0.1) }
            ?: originalDefaultRange(spec.yAxis.scale),
    )
}

private fun originalDefaultRange(scale: ChartScale): ChartRange = when (scale) {
    is ChartScale.Log -> ChartRange(1.0, scale.base)
    else -> ChartRange(0.0, 1.0)
}

private fun assertBoundsBitwise(expected: ChartBounds?, actual: ChartBounds?, label: String) {
    assertEquals(expected == null, actual == null, "$label nullability")
    if (expected == null || actual == null) return
    assertEquals(expected.x.min.toBits(), actual.x.min.toBits(), "$label x.min")
    assertEquals(expected.x.max.toBits(), actual.x.max.toBits(), "$label x.max")
    assertEquals(expected.y.min.toBits(), actual.y.min.toBits(), "$label y.min")
    assertEquals(expected.y.max.toBits(), actual.y.max.toBits(), "$label y.max")
}
