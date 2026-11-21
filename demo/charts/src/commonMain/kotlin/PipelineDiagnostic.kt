@file:OptIn(kotlin.time.ExperimentalTime::class)

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import kotlinx.coroutines.delay
import space.kscience.maps.charts.BarMode
import space.kscience.maps.charts.ChartAreaStyle
import space.kscience.maps.charts.ChartAutoRange
import space.kscience.maps.charts.ChartAxis
import space.kscience.maps.charts.ChartBarStyle
import space.kscience.maps.charts.ChartColor
import space.kscience.maps.charts.ChartController
import space.kscience.maps.charts.ChartLength
import space.kscience.maps.charts.ChartDataSnapshot
import space.kscience.maps.charts.ChartDataSource
import space.kscience.maps.charts.ChartDataStore
import space.kscience.maps.charts.ChartLineStyle
import space.kscience.maps.charts.ChartScale
import space.kscience.maps.charts.ChartView
import space.kscience.maps.charts.ChartViewConfig
import space.kscience.maps.charts.ChartPoint
import space.kscience.maps.charts.DatasetKey
import space.kscience.maps.charts.ResolvedChart
import space.kscience.maps.charts.XyData
import space.kscience.maps.charts.chart
import space.kscience.maps.charts.composeChartDataSources
import space.kscience.maps.charts.requireResolved
import space.kscience.maps.charts.xyData
import kotlin.math.cos
import kotlin.math.sin
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private const val UPDATE_COUNT = 100
private const val INITIAL_DELAY_MILLIS = 1_000L
private const val UPDATE_DELAY_MILLIS = 50L
private const val FINAL_DELAY_MILLIS = 500L
private const val WARMUP_REVISION_COUNT = 20
private const val TIME_ORIGIN_MILLIS = 1_800_000_000_000.0
private const val TIME_STEP_MILLIS = 1_000L
// FollowLatest includes the full composite bounds' 5% right padding.
private fun diagnosticWindowSamples(size: Int): Double = if (size == 100_000) 10_000.0 else 600.0

@Composable
internal fun PipelineDiagnostic(
    size: Int,
    batch: Int,
    views: Int,
    scale: String,
    onRecord: (String) -> Unit,
) {
    require(size == 600 || size == 100_000)
    require(batch == 1 || batch == 100)
    require(views == 1 || views == 3)
    require(scale == "numeric" || scale == "time")

    val model = remember(size, scale) { createPipelineDiagnosticModel(size, scale) }
    val recorder = remember(model, onRecord) {
        PipelineDiagnosticRecorder(onRecord).also { it.publish(model.initialComposedSnapshot) }
    }
    val resolution by model.controller.resolutions.collectAsState(model.controller.resolve())
    val resolved = resolution.requireResolved()
    val config = remember(size, scale) {
        ChartViewConfig(
            autoRange = ChartAutoRange.FollowLatest(
                diagnosticWindowSamples(size) * if (scale == "time") TIME_STEP_MILLIS.toDouble() else 1.0,
            ),
        )
    }

    Column(Modifier.fillMaxSize()) {
        repeat(views) { viewId ->
            PipelineDiagnosticView(
                resolved = resolved,
                viewId = viewId,
                recorder = recorder,
                config = config,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
    }

    LaunchedEffect(model, recorder, batch, scale) {
        delay(INITIAL_DELAY_MILLIS)
        var receivedPoints = 0L
        repeat(UPDATE_COUNT) {
            delay(UPDATE_DELAY_MILLIS)
            val points = List(batch) { batchIndex ->
                val sampleIndex = size.toLong() + receivedPoints + batchIndex
                ChartPoint(
                    diagnosticX(sampleIndex, scale == "time"),
                    diagnosticValue(sampleIndex, 0.0),
                )
            }
            check(model.storeA.append(model.keyA, points, maxPoints = size))
            receivedPoints += batch.toLong()
            recorder.publish(model.dataSource.snapshot)
        }
        delay(FINAL_DELAY_MILLIS)
        recorder.complete(model, size, batch, views, scale, receivedPoints)
    }
}

@Composable
private fun PipelineDiagnosticView(
    resolved: ResolvedChart,
    viewId: Int,
    recorder: PipelineDiagnosticRecorder,
    config: ChartViewConfig,
    modifier: Modifier,
) {
    SideEffect { recorder.applied(viewId, resolved) }
    ChartView(
        chart = resolved,
        modifier = modifier.drawWithContent {
            val drawStarted = TimeSource.Monotonic.markNow()
            drawContent()
            recorder.draw(viewId, resolved, drawStarted.elapsedNow().inWholeNanoseconds)
        },
        config = config,
    )
}

private class PipelineDiagnosticModel(
    val storeA: ChartDataStore,
    val keyA: DatasetKey<XyData>,
    val initialASnapshot: ChartDataSnapshot,
    val storeB: ChartDataStore,
    val keyB: DatasetKey<XyData>,
    val initialBSnapshot: ChartDataSnapshot,
    val dataSource: ChartDataSource,
    val initialComposedSnapshot: ChartDataSnapshot,
    val controller: ChartController,
)

private fun createPipelineDiagnosticModel(size: Int, scale: String): PipelineDiagnosticModel {
    val timeScale = scale == "time"
    val storeA = ChartDataStore()
    val keyA = storeA.addXy(
        "pipeline-a",
        xyData((0 until size).map { index ->
            val sampleIndex = index.toLong()
            ChartPoint(diagnosticX(sampleIndex, timeScale), diagnosticValue(sampleIndex, 0.0))
        }),
    )
    val initialASnapshot = storeA.snapshot

    val storeB = ChartDataStore()
    val keyB = storeB.addXy(
        "pipeline-b",
        xyData((0 until size).map { index ->
            val sampleIndex = index.toLong()
            ChartPoint(diagnosticX(sampleIndex, timeScale), diagnosticValue(sampleIndex, 0.8))
        }),
    )
    val initialBSnapshot = storeB.snapshot

    val dataSource = composeChartDataSources(storeA, storeB)
    val initialComposedSnapshot = dataSource.snapshot
    val spec = chart {
        title = "Wasm chart pipeline diagnostic"
        xAxis = ChartAxis(
            label = if (timeScale) "time" else "sample",
            scale = if (timeScale) ChartScale.Time() else ChartScale.Linear,
        )
        yAxis = ChartAxis(label = "value")
        barMode = BarMode.Overlay
        area(
            "area-a",
            keyA,
            style = ChartAreaStyle(
                line = ChartLineStyle(color = ChartColor(0xFF2A9D8Fu), strokeWidth = ChartLength(1f)),
                fillColor = ChartColor(0xFF2A9D8Fu),
                fillAlpha = 0.12f,
            ),
        )
        bar(
            "bars-a",
            keyA,
            width = if (timeScale) 700.0 else 0.7,
            style = ChartBarStyle(color = ChartColor(0xFFE76F51u), alpha = 0.2f),
        )
        line("line-a", keyA, style = ChartLineStyle(color = ChartColor(0xFF264653u)))
        line("line-b", keyB, style = ChartLineStyle(color = ChartColor(0xFFE76F51u)))
    }

    return PipelineDiagnosticModel(
        storeA = storeA,
        keyA = keyA,
        initialASnapshot = initialASnapshot,
        storeB = storeB,
        keyB = keyB,
        initialBSnapshot = initialBSnapshot,
        dataSource = dataSource,
        initialComposedSnapshot = initialComposedSnapshot,
        controller = ChartController(spec, dataSource),
    )
}

private fun diagnosticX(sampleIndex: Long, timeScale: Boolean): Double =
    if (timeScale) TIME_ORIGIN_MILLIS + sampleIndex * TIME_STEP_MILLIS.toDouble() else sampleIndex.toDouble()

private fun diagnosticValue(sampleIndex: Long, phase: Double): Double =
    sin(sampleIndex / 23.0 + phase) + cos(sampleIndex / 71.0 + phase) * 0.25

private class RevisionKey(val sourceIdentity: Any, val revision: Long) {
    override fun equals(other: Any?): Boolean =
        other is RevisionKey && sourceIdentity === other.sourceIdentity && revision == other.revision

    override fun hashCode(): Int = 31 * sourceIdentity.hashCode() + revision.hashCode()
}

private class ViewRevisionKey(val viewId: Int, val revisionKey: RevisionKey) {
    override fun equals(other: Any?): Boolean =
        other is ViewRevisionKey && viewId == other.viewId && revisionKey == other.revisionKey

    override fun hashCode(): Int = 31 * viewId + revisionKey.hashCode()
}

private data class IdentityToken(val sourceIdentity: Any, val token: Int)

private data class PublishMark(
    val identityToken: Int,
    val revision: Long,
    val ordinal: Int,
    val elapsedNs: Long,
    val mark: TimeMark,
)

private data class DrawSample(
    val viewId: Int,
    val identityToken: Int,
    val revision: Long,
    val publishOrdinal: Int,
    val warmup: Boolean,
    val publishElapsedNs: Long,
    val drawElapsedNs: Long,
    val publishToDrawNs: Long,
) {
    fun toJson(): String = buildString {
        append("{\"type\":\"drawSample\",\"view\":")
        append(viewId)
        append(",\"sourceIdentity\":")
        append(identityToken)
        append(",\"revision\":")
        append(revision)
        append(",\"publishOrdinal\":")
        append(publishOrdinal)
        append(",\"warmup\":")
        append(warmup)
        append(",\"publishElapsedNs\":")
        append(publishElapsedNs)
        append(",\"drawElapsedNs\":")
        append(drawElapsedNs)
        append(",\"publishToDrawNs\":")
        append(publishToDrawNs)
        append('}')
    }
}

private class PipelineDiagnosticRecorder(private val onRecord: (String) -> Unit) {
    private val started = TimeSource.Monotonic.markNow()
    private val identityTokens = mutableListOf<IdentityToken>()
    private val publishMarks = linkedMapOf<RevisionKey, PublishMark>()
    private val appliedRevisions = mutableSetOf<ViewRevisionKey>()
    private val renderedRevisions = mutableSetOf<ViewRevisionKey>()
    private val firstDrawByRevisionAndView = linkedMapOf<ViewRevisionKey, DrawSample>()
    private val drawSamples = mutableListOf<DrawSample>()
    private var unmatchedDrawCallbacks = 0
    private var completed = false

    val publishedRevisionCount: Int get() = publishMarks.size

    fun publish(snapshot: ChartDataSnapshot) {
        check(!completed)
        val key = RevisionKey(snapshot.sourceIdentity, snapshot.revision)
        check(!publishMarks.containsKey(key)) { "Duplicate pipeline publication mark" }
        val ordinal = publishMarks.size + 1
        publishMarks[key] = PublishMark(
            identityToken = identityToken(snapshot.sourceIdentity),
            revision = snapshot.revision,
            ordinal = ordinal,
            elapsedNs = started.elapsedNow().inWholeNanoseconds,
            mark = TimeSource.Monotonic.markNow(),
        )
    }

    fun applied(viewId: Int, resolved: ResolvedChart) {
        if (completed) return
        appliedRevisions += ViewRevisionKey(
            viewId,
            RevisionKey(resolved.snapshot.sourceIdentity, resolved.dataRevision),
        )
    }

    fun draw(viewId: Int, resolved: ResolvedChart, drawElapsedNs: Long) {
        if (completed) return
        val key = RevisionKey(resolved.snapshot.sourceIdentity, resolved.dataRevision)
        val published = publishMarks[key]
        if (published == null) {
            unmatchedDrawCallbacks++
            return
        }
        val sample = DrawSample(
            viewId = viewId,
            identityToken = published.identityToken,
            revision = published.revision,
            publishOrdinal = published.ordinal,
            warmup = published.ordinal <= WARMUP_REVISION_COUNT,
            publishElapsedNs = published.elapsedNs,
            drawElapsedNs = drawElapsedNs,
            publishToDrawNs = published.mark.elapsedNow().inWholeNanoseconds,
        )
        drawSamples += sample
        val viewRevision = ViewRevisionKey(viewId, key)
        if (renderedRevisions.add(viewRevision)) {
            firstDrawByRevisionAndView[viewRevision] = sample
        }
    }

    fun complete(
        model: PipelineDiagnosticModel,
        size: Int,
        batch: Int,
        views: Int,
        scale: String,
        receivedPoints: Long,
    ) {
        check(!completed)
        val expectedReceivedPoints = UPDATE_COUNT.toLong() * batch
        check(receivedPoints == expectedReceivedPoints)

        val finalASnapshot = model.storeA.snapshot
        val finalA = finalASnapshot.require(model.keyA).data
        val expectedLastSampleId = size.toLong() + receivedPoints - 1L
        val expectedFirstSampleId = receivedPoints
        check(finalA.size == size)
        check(finalA.sampleIdAt(0) == expectedFirstSampleId)
        check(finalA.sampleIdAt(finalA.size - 1) == expectedLastSampleId)
        check(finalA.indexOfSample(expectedLastSampleId) == finalA.size - 1)
        check(finalA.xAt(finalA.size - 1) == diagnosticX(size.toLong() + receivedPoints - 1L, scale == "time"))
        check(finalASnapshot.revision == model.initialASnapshot.revision + UPDATE_COUNT)
        val initialA = model.initialASnapshot.require(model.keyA).data
        for (index in 0 until size) {
            val currentId = expectedFirstSampleId + index
            check(finalA.sampleIdAt(index) == currentId)
            check(finalA.xAt(index) == diagnosticX(currentId, scale == "time"))
            check(finalA.yAt(index) == diagnosticValue(currentId, 0.0))
            check(initialA.sampleIdAt(index) == index.toLong())
            check(initialA.xAt(index) == diagnosticX(index.toLong(), scale == "time"))
            check(initialA.yAt(index) == diagnosticValue(index.toLong(), 0.0))
        }

        val finalBSnapshot = model.storeB.snapshot
        check(finalBSnapshot === model.initialBSnapshot)
        check(finalBSnapshot.sourceIdentity === model.initialBSnapshot.sourceIdentity)
        val finalB = finalBSnapshot.require(model.keyB).data
        check(finalB.size == size)
        check(finalB.sampleIdAt(0) == 0L)
        check(finalB.sampleIdAt(finalB.size - 1) == size - 1L)
        for (index in 0 until size) {
            check(finalB.xAt(index) == diagnosticX(index.toLong(), scale == "time"))
            check(finalB.yAt(index) == diagnosticValue(index.toLong(), 0.8))
        }

        val finalComposedSnapshot = model.dataSource.snapshot
        check(finalComposedSnapshot.sourceIdentity === model.initialComposedSnapshot.sourceIdentity)
        check(finalComposedSnapshot.require(model.keyA).data === finalA)
        check(finalComposedSnapshot.require(model.keyB).data === finalB)
        check(publishedRevisionCount == UPDATE_COUNT + 1)

        val summarySamples = firstDrawByRevisionAndView.values.filterNot { it.warmup }
        val matchedAppliedCount = appliedRevisions.count { publishMarks.containsKey(it.revisionKey) }
        val samplesJson = drawSamples.joinToString(prefix = "[", postfix = "]") { it.toJson() }
        val marksJson = publishMarks.values.joinToString(prefix = "[", postfix = "]") { mark ->
            "{\"sourceIdentity\":${mark.identityToken},\"revision\":${mark.revision}," +
                "\"ordinal\":${mark.ordinal},\"publishElapsedNs\":${mark.elapsedNs}}"
        }
        val latencySummary = summaryJson(summarySamples.map { it.publishToDrawNs })
        val drawSummary = summaryJson(summarySamples.map { it.drawElapsedNs })
        val bIdentityToken = identityToken(finalBSnapshot.sourceIdentity)
        val composedIdentityToken = identityToken(finalComposedSnapshot.sourceIdentity)

        val json = buildString {
            append("{\"type\":\"complete\",\"parameters\":{")
            append("\"size\":$size,\"batch\":$batch,\"views\":$views,\"scale\":\"$scale\",")
            append("\"viewWindowSamples\":${diagnosticWindowSamples(size)}},")
            append("\"updates\":{\"completed\":$UPDATE_COUNT,\"initialDelayMs\":$INITIAL_DELAY_MILLIS,")
            append("\"intervalMs\":$UPDATE_DELAY_MILLIS,\"finalDelayMs\":$FINAL_DELAY_MILLIS},")
            append("\"counters\":{\"receivedPoints\":$receivedPoints,")
            append("\"publishedRevisions\":$publishedRevisionCount,")
            append("\"appliedUniqueMatchedRevisionsPerView\":$matchedAppliedCount,")
            append("\"renderedUniqueMatchedRevisionsPerView\":${renderedRevisions.size},")
            append("\"unmatchedDrawCallbacks\":$unmatchedDrawCallbacks},")
            append("\"ingestion\":{\"A\":{\"size\":${finalA.size},\"expectedSize\":$size,")
            append("\"firstSampleId\":${finalA.sampleIdAt(0)},\"expectedFirstSampleId\":$expectedFirstSampleId,")
            append("\"lastSampleId\":${finalA.sampleIdAt(finalA.size - 1)},\"expectedLastSampleId\":$expectedLastSampleId,")
            append("\"revision\":${finalASnapshot.revision},\"initialSnapshotPreserved\":true,\"dataObjectSharedWithComposite\":true},")
            append("\"B\":{\"size\":${finalB.size},\"revision\":${finalBSnapshot.revision},")
            append("\"sourceIdentity\":$bIdentityToken,\"snapshotObjectUnchanged\":true,\"sourceIdentityStable\":true,\"dataObjectSharedWithComposite\":true}},")
            append("\"composition\":{\"sourceIdentity\":$composedIdentityToken,")
            append("\"sourceIdentityStable\":true,\"revision\":${finalComposedSnapshot.revision}},")
            append("\"publicationMarks\":$marksJson,\"matchedDrawSamples\":$samplesJson,")
            append("\"latencySummary\":{\"sampleUnit\":\"first_draw_per_revision_view\",")
            append("\"warmupRevisionsExcluded\":$WARMUP_REVISION_COUNT,")
            append("\"publishToDrawNs\":$latencySummary,\"drawElapsedNs\":$drawSummary},")
            append("\"measurementLimits\":{\"gpuCompletionMeasured\":false,")
            append("\"nativeAllocationsMeasured\":false,\"cadenceUsedAsLatency\":false}}")
        }
        completed = true
        onRecord(json)
    }

    private fun identityToken(sourceIdentity: Any): Int {
        identityTokens.firstOrNull { it.sourceIdentity === sourceIdentity }?.let { return it.token }
        val token = identityTokens.size + 1
        identityTokens += IdentityToken(sourceIdentity, token)
        return token
    }
}

private fun summaryJson(values: List<Long>): String {
    if (values.isEmpty()) return "{\"count\":0,\"meanNs\":null,\"medianNs\":null,\"p95Ns\":null}"
    val sorted = values.sorted()
    val middle = sorted.size / 2
    val median = if (sorted.size % 2 == 0) {
        (sorted[middle - 1].toDouble() + sorted[middle].toDouble()) / 2.0
    } else {
        sorted[middle].toDouble()
    }
    val p95Index = (sorted.size * 95 + 99) / 100 - 1
    val mean = values.sumOf { it.toDouble() } / values.size
    return "{\"count\":${values.size},\"meanNs\":$mean,\"medianNs\":$median,\"p95Ns\":${sorted[p95Index]}}"
}
