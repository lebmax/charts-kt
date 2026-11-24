package space.kscience.maps.charts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import space.kscience.maps.charts.benchmarks.ChartBenchmark

class BoundsImportHypothesesPipelinePerformanceTest {
    @Test
    fun freshAppendMetadataControl100k() {
        if (!ChartBenchmark.enabled) return
        val store = ChartDataStore()
        val key = store.addXy("metadata", xyData(fixturePoints(100_000)))
        val old = store.snapshot.require(key).data
        var next = 100_000
        val action = {
            store.append(key, listOf(fixturePoint(next++)), maxPoints = 100_000)
            ChartBenchmark.consume(store.snapshot)
        }
        action()
        assertEquals(100_000.0, store.snapshot.require(key).data.xAt(99_999))
        assertEquals(0.0, old.xAt(0))
        assertEquals(99_999.0, old.xAt(99_999))
        ChartBenchmark.measure("bounds.append-metadata.rolling.n100000.b1.control") { action() }
    }

    @Test
    fun importN0() = measureImport(0)

    @Test
    fun importN16() = measureImport(16)

    @Test
    fun importN600() = measureImport(600)

    @Test
    fun importN4096() = measureImport(4096)

    @Test
    fun importN100000() = measureImport(100_000)

    @Test
    fun smallWindowAppendControls() {
        if (!ChartBenchmark.enabled) return
        for (window in listOf(16, 600)) {
            for (batchSize in listOf(1, 100)) {
                val store = ChartDataStore()
                val key = store.addXy("signal", xyData(fixturePoints(window)))
                val old = store.snapshot.require(key).data
                var next = window
                val action = {
                    val batch = List(batchSize) { fixturePoint(next++) }
                    store.append(key, batch, maxPoints = window)
                    ChartBenchmark.consume(store.snapshot)
                }
                action()
                assertEquals(window, store.snapshot.require(key).data.size)
                assertEquals((next - 1).toDouble(), store.snapshot.require(key).data.xAt(window - 1))
                assertEquals(fixturePoints(window), old.points)
                ChartBenchmark.measure("storage.small-window.rolling.w$window.b$batchSize") { action() }
            }
        }
    }

    @Test
    fun freshAppendResolveBoundsScenarios() {
        if (!ChartBenchmark.enabled) return

        for (scenario in BoundsScenario.values()) {
            for (size in listOf(600, 100_000)) {
                val fixture = BoundsFixture(size, scenario)
                fixture.assertBounds(fixture.appendAndResolve())

                ChartBenchmark.measure("bounds.append-resolve.${scenario.label}.rolling.n$size") {
                    val resolved = fixture.appendAndResolve()
                    ChartBenchmark.consume(resolved.dataBounds)
                }
            }
        }
    }

    @Test
    fun cachedEffectiveBoundsControl() {
        if (!ChartBenchmark.enabled) return

        val fixture = BoundsFixture(100_000, BoundsScenario.IMPLICIT_WIDTH_BARS)
        val resolved = fixture.appendAndResolve()
        fixture.assertBounds(resolved)
        val expected = resolved.effectiveBounds()

        ChartBenchmark.measure("bounds.effectiveBounds.cachedDataBoundsAndWidth.control.implicitBars.n100000") {
            ChartBenchmark.consume(resolved.effectiveBounds())
        }
        assertEquals(expected, resolved.effectiveBounds())
    }
}

private fun measureImport(size: Int) {
    if (!ChartBenchmark.enabled) return

    val points = fixturePoints(size)
    val expectedBounds = ChartBounds.from(points)
    val source = xyData(points)
    assertEquals(size, source.size)
    assertEquals(expectedBounds, source.bounds)

    val validationStore = ChartDataStore()
    val validationKey = validationStore.addXy("import", source)
    val imported = validationStore.snapshot.require(validationKey).data
    assertEquals(size, imported.size)
    assertEquals(expectedBounds, imported.bounds)
    assertEquals(points, imported.points)

    ChartBenchmark.measure("bounds.import.n$size") {
        val data = xyData(points)
        val store = ChartDataStore()
        val key = store.addXy("import", data)
        ChartBenchmark.consume(store.snapshot.require(key).data)
    }
}

private enum class BoundsScenario(val label: String) {
    LINE("line"),
    EXPLICIT_WIDTH_BARS("explicit-width-bars"),
    IMPLICIT_WIDTH_BARS("implicit-width-bars"),
    STACK("stack"),
}

private class BoundsFixture(
    private val window: Int,
    private val scenario: BoundsScenario,
) {
    private val store = ChartDataStore()
    private val initialPoints = fixturePoints(window)
    private val primaryKey = store.addXy("primary", xyData(initialPoints))
    private val secondaryKey = if (scenario == BoundsScenario.STACK) {
        store.addXy("secondary", xyData(initialPoints))
    } else {
        null
    }
    private val spec = when (scenario) {
        BoundsScenario.LINE -> chart { line("primary", primaryKey) }
        BoundsScenario.EXPLICIT_WIDTH_BARS -> chart { bar("primary", primaryKey, width = EXPLICIT_BAR_WIDTH) }
        BoundsScenario.IMPLICIT_WIDTH_BARS -> chart { bar("primary", primaryKey) }
        BoundsScenario.STACK -> chart {
            bar("primary", primaryKey, width = EXPLICIT_BAR_WIDTH)
            bar("secondary", requireNotNull(secondaryKey), width = EXPLICIT_BAR_WIDTH)
            barMode = BarMode.Stack
        }
    }
    private var nextIndex = window

    fun appendAndResolve(): ResolvedChart {
        val point = fixturePoint(nextIndex++)
        store.update {
            append(primaryKey, listOf(point), maxPoints = window)
            secondaryKey?.let { append(it, listOf(point), maxPoints = window) }
        }
        return resolveChart(spec, store.snapshot).requireResolved()
    }

    fun assertBounds(resolved: ResolvedChart) {
        val primary = resolved.snapshot.require(primaryKey).data
        assertEquals(window, primary.size)
        assertEquals(ChartBounds.from(primary.points), primary.bounds)
        val raw = requireNotNull(primary.bounds)
        val expected = when (scenario) {
            BoundsScenario.LINE -> raw
            BoundsScenario.EXPLICIT_WIDTH_BARS, BoundsScenario.IMPLICIT_WIDTH_BARS -> {
                val layer = resolved.spec.layers.filterIsInstance<BarChartLayer>().single()
                barBounds(raw, resolved.barWidth(layer))
            }
            BoundsScenario.STACK -> {
                val secondary = resolved.snapshot.require(requireNotNull(secondaryKey)).data
                assertEquals(primary.points, secondary.points)
                val layer = resolved.spec.layers.filterIsInstance<BarChartLayer>().first()
                barBounds(raw, resolved.barWidth(layer)).copy(y = ChartRange(0.0, raw.y.max * 2.0))
            }
        }
        assertEquals(expected, resolved.dataBounds)

        val effective = resolved.effectiveBounds()
        assertTrue(effective.x.min <= expected.x.min && effective.x.max >= expected.x.max)
        assertTrue(effective.y.min <= expected.y.min && effective.y.max >= expected.y.max)
    }
}

private fun fixturePoints(size: Int): List<ChartPoint> = List(size, ::fixturePoint)

private fun fixturePoint(index: Int): ChartPoint =
    ChartPoint(index.toDouble(), 1.0 + (index % 17) / 17.0)

private fun barBounds(raw: ChartBounds, width: Double): ChartBounds {
    val halfWidth = width / 2.0
    return ChartBounds(
        ChartRange(raw.x.min - halfWidth, raw.x.max + halfWidth),
        ChartRange(0.0, raw.y.max),
    )
}

private const val EXPLICIT_BAR_WIDTH = 0.8
