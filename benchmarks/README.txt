# Chart Pipeline Benchmarks

See the [chunked streaming storage prototype](../demo/charts/benchmarks/STREAMING-BUFFER.md)
for the five-process array comparison, retention diagnostics and read-side trade-off.

Run the opt-in JVM suite from the repository root:

```powershell
.\gradlew.bat :maps-kt-charts-core:chartBenchmark :maps-kt-charts:chartBenchmark :maps-kt-charts-plotly:chartBenchmark --no-parallel --max-workers=1 --no-daemon
```

Each module starts five separate test JVMs. Use `-PchartBenchmarkForks=1` only for a smoke run.
Pass `-PchartProfile` to record a separate JFR diagnostic run under each module's `build/reports/chart-benchmarks/`.
Profile recordings include `charts.Scenario` intervals to separate workloads; do not mix their timings into the unprofiled comparison.
Use `jfr print --json --events jdk.ObjectAllocationSample,jdk.ExecutionSample,charts.Scenario <recording.jfr>`
and `node benchmarks/summarize-chart-jfr.cjs <decoded.json> <new-summary.json>`
for scenario-thread allocation samples and execution top frames. Sample weights
are estimates, not exact bytes or object counts; the interval includes warm-up.
Ordinary `allTests` does not execute timing loops.
The shared harness is compiled only into `jvmTest`; it adds nothing to published libraries.

## Frozen Paired Runs

The [hypothesis experiments](../demo/charts/benchmarks/hypotheses/RESULTS.md)
use immutable runtime captures so later edits cannot change an earlier variant.
Build before timing, and choose a new destination for every capture:

```powershell
.\gradlew.bat :maps-kt-charts-core:chartBenchmarkSnapshot -PchartSnapshotDir=C:/tmp/charts/B -PchartSnapshotRevision=<revision>
benchmarks/run-chart-pairs.ps1 -Module maps-kt-charts-core -Baseline C:/tmp/charts/B -Candidate C:/tmp/charts/C -Methods '*TraversalHypothesesPipelinePerformanceTest.traversalScenarios' -OutputLog build/chart-pair.log
benchmarks/export-chart-pairs.ps1 -InputLog build/chart-pair.log -OutputPrefix build/chart-pair
benchmarks/compare-chart-benchmarks.ps1 -BeforeCsv build/chart-pair-baseline.csv -AfterCsv build/chart-pair-candidate.csv -OutputJson build/chart-pair-comparison.json
```

The runner alternates B/C and C/B across five independent JVM pairs. `-Pairs 1`
is for smoke/diagnostic runs only. `-Harness <capture>` runs the same frozen test
classes on both runtimes, allowing new public-API fixtures to exercise old jars.
Project runtime files are copied; external artifacts remain in their immutable
Gradle-cache locations. Manifests retain revision labels, executable paths and
fixture hashes. Keep those captures until every comparison is finished.
`-Cases '<full-match regex>'` selects named scenarios without altering fixtures.
Do not run builds, profiling or browser workloads concurrently with timings.
Raw CSV retains every process, including unstable warm-up; do not discard slow
forks by their result. Batch p95 is not individual-operation p95.

For instrumented production-Wasm draw diagnostics, open the charts demo with
`?benchmark=pipeline&size=100000&batch=1&views=1&scale=time`, or run
`node demo/charts/benchmarks/measure-pipeline.cjs <new-stage-name>` against
`CHART_DEMO_URL` (default `http://127.0.0.1:4173/`). Reports preserve source/revision
matches, ingestion counters and first-draw samples; they do not measure GPU
completion, physical presentation or Wasm/native allocations.

Export paired GC diagnostics with `benchmarks/export-chart-retention.ps1
-InputLog <log> -OutputPrefix <new-prefix>`. After all runs and browser checks,
`benchmarks/archive-chart-experiments.ps1` preserves raw logs, runtime/source
digests, production-bundle hashes and compressed browser captures beside the
results. Both commands refuse to overwrite prior artifacts. The H1-H6 report
is [hypotheses/RESULTS.md](../demo/charts/benchmarks/hypotheses/RESULTS.md);
failed controls and invalid instrument captures remain visible there.

## Method

Each scenario warms up in 200 ms windows, with at least five windows and a maximum of ten.
The last three window means must be within 10% of their mean to mark warm-up stable.
Measurement then runs for at least 1 s.
The harness retains at most the last 100000 operation samples.
Consequently median/p95 describe that steady-state tail, not the complete application's latency distribution or a production SLA.
Mean duration, allocated bytes and GC counts cover the entire measurement window.
Clock and harness overhead is included; do not infer precise improvements from near-clock-resolution samples.

`CHART_PERF` columns are scenario, operations, mean ns, median ns, p95 ns, allocated bytes/operation, process-wide GC delta, warm-up stability.
Allocation counts use the calling thread's JVM allocated-byte counter.
Core update scenarios include input-point creation, publication and synchronous resolution of one or three views.
Plotly scenarios wait for the binding to apply the requested specification on the same thread.
Dataset construction happens before warm-up.

The reproducible before/after records are in `demo/charts/benchmarks/optimization-before.csv` and `optimization-after.csv`.
The before library artifacts were compiled from commit `c3c5f11`, using harness `74554b4`.
All production artifacts and characterization tests were compiled before the first baseline fork; edits during measurement did not rebuild those artifacts.
Both runs use Windows 11, Intel Core Ultra 7 255H, JDK 17.0.18 and a 1073741824 B maximum test heap, without parallel Gradle projects or test workers.

## Renderer Scenarios

Repeated heatmap/bar hit queries represent pointer events on one unchanged frame.
The optimized renderer uses that frame's `PreparedChartGeometry`, as `ChartView` does.
Before optimization each event rebuilt its geometry.
Additional `coldHeatmapHit` records measure fresh geometry construction separately and have no paired old scenario.
Bar geometry construction is measured independently of cached hits.
The cached-decimation case is a control; tiny timing differences there are not an optimization result.

The browser JSON files record main-thread `FireAnimationFrame` callback duration during streaming and interaction on desktop/mobile viewports.
They are single-browser diagnostic runs, include first-use/runtime variance, and do not measure GPU completion or physical input-to-display latency.
Wasm allocated bytes are unknown.

No ring buffer, persistent collection, implicit batching delay or dropped input sample is introduced by these optimizations.

## Independent-Source Composition

See [composition results and raw records](../demo/charts/benchmarks/COMPOSITION.md).

`CompositionPipelinePerformanceTest` covers 1/2/8 sources, 600/100000 samples and 1/3 views.
`composition.capture` reads an unchanged live context; `composition.static` combines fixed snapshots.
`composition.publish` replaces one dataset with its existing owned payload and captures the context, isolating registry work from point copying.
`composition.resolve` adds bounds resolution for the selected view count. The normal core-update workloads still include real append and rolling-array copying.
These scenarios share the existing five-process warm-up/allocation method, not a production latency SLA.

`CompositionRendererPipelinePerformanceTest` measures publication, resolution, decimation and native Path preparation for the same source/window/view matrix. It does not execute GPU drawing, and JVM allocated-byte counters do not include Skia native memory.
`CompositionPlotlyPipelinePerformanceTest` separates live reconciliation after replacing only source A from full model export of every source. Waiting for the bindings is included in live-update costs; no external Plotly JS renderer is measured.

Use `benchmarks/export-chart-benchmarks.ps1 -InputLog <Gradle-log> -OutputCsv <CSV>` to retain the raw per-fork records. The parser rejects duplicate scenario/fork pairs.

The opt-in retention checks release the original payload after 100 replacements and create/close 100 controller/Plotly-binding pairs. They explicitly request JVM GC and keep the live source reachable with `Reference.reachabilityFence`. They check bounded JVM retention, not every browser/native rendering cache.

After regenerating the chart API dumps, run `node benchmarks/verify-chart-api.cjs 538fd27`.
It checks that all baseline JVM classes and member descriptors remain present, allowing additive entries and relaxation of `final`.
It supplements scoped Gradle `apiCheck`; it does not verify behavioral compatibility or Klib ABI.
