param(
    [Parameter(Mandatory = $true)][ValidateSet('wave1', 'wave2', 'anchors', 'retention', 'retention-noise')][string]$Stage,
    [string]$Snapshots = 'build/chart-regression/snapshots',
    [string]$Historical = 'build/chart-experiments/snapshots',
    [string]$Output = 'build/chart-regression',
    [string]$Results = 'demo/charts/benchmarks/regression-recovery'
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$selected = Join-Path $Snapshots 'Selected'
$c0 = Join-Path $Snapshots 'C0'

function Invoke-Pairs([string]$Name, [string]$Module, [string]$Before, [string[]]$Methods, [string]$Cases, [int]$Expected, [switch]$Heap) {
    $log = Join-Path $Output "$Name.log"
    & "$PSScriptRoot/run-chart-pairs.ps1" -Module $Module -Baseline $Before -Candidate $selected -Harness $selected -Methods $Methods -Cases $Cases -OutputLog $log
    $prefix = Join-Path $Results $Name
    if ($Heap) {
        & "$PSScriptRoot/export-chart-retention.ps1" -InputLog $log -OutputPrefix $prefix
    } else {
        & "$PSScriptRoot/export-chart-pairs.ps1" -InputLog $log -OutputPrefix $prefix
        foreach ($variant in @('baseline', 'candidate')) {
            $rows = @(Import-Csv -LiteralPath "$prefix-$variant.csv")
            if ($rows.Count -ne $Expected * 5) { throw "Expected $Expected scenarios in five forks: $Name/$variant" }
            if (@($rows.processId | Sort-Object -Unique).Count -ne 5) { throw "Expected independent JVMs: $Name/$variant" }
        }
        & "$PSScriptRoot/compare-chart-benchmarks.ps1" -BeforeCsv "$prefix-baseline.csv" -AfterCsv "$prefix-candidate.csv" -OutputJson "$prefix-comparison.json"
    }
}

$rendererMethods = @('*DecimationHypothesesPipelinePerformanceTest*', '*GeometryHypothesesPipelinePerformanceTest*', '*StackedRendererPipelinePerformanceTest*')
$rendererCases = '(renderer[.]decimation[.](cached[.]w600|control[.]unsorted100k)[.]batch1024[.]p95_batch|pipeline[.]append[.]resolve[.]prepare[.]paths[.]n(600|100000)[.]v3|pipeline[.]stacked[.]append[.]resolve[.]prepare[.]n100000[.]v1[.](stack|overlay))'
$plotlyCases = '(pipeline[.]plotly[.]append[.](timeArea[.]w100000[.]b1[.]v1|numericArea[.]w100000[.]b100[.]v3|numericArea[.]w600[.]b1[.]v1|bar[.]w100000[.]b1[.]v1)|plotly[.]coordinates[.](static[.]time[.](600|100000)|control[.](style-only|one-axis)[.]100k))'
$coreCases = '(bounds[.]append-metadata[.]rolling[.]n100000[.]b1[.]control|bounds[.]effectiveBounds[.]cachedDataBoundsAndWidth[.]control[.]implicitBars[.]n100000|bounds[.]append-resolve[.](line|explicit-width-bars|implicit-width-bars)[.]rolling[.]n100000|storage[.]small-window[.]rolling[.]w600[.]b100)'

switch ($Stage) {
    { $_ -in 'wave1', 'wave2' } {
        Invoke-Pairs "$Stage-renderer" 'maps-kt-charts' $c0 $rendererMethods $rendererCases 6
        Invoke-Pairs "$Stage-plotly" 'maps-kt-charts-plotly' $c0 @('*CoordinateHypothesesPipelinePerformanceTest*') $plotlyCases 8
        Invoke-Pairs "$Stage-core" 'maps-kt-charts-core' $c0 @('*BoundsImportHypothesesPipelinePerformanceTest*') $coreCases 6
    }
    'anchors' {
        foreach ($anchor in @('A', 'B')) {
            $before = Join-Path $Historical $anchor
            $cases = '(renderer[.]decimation[.](cached[.]w600|control[.]unsorted100k)[.]batch1024[.]p95_batch|pipeline[.]append[.]resolve[.]prepare[.]paths[.]n(600|100000)[.]v3)'
            Invoke-Pairs "anchor-$anchor-renderer" 'maps-kt-charts' $before $rendererMethods $cases 4
            Invoke-Pairs "anchor-$anchor-plotly" 'maps-kt-charts-plotly' $before @('*CoordinateHypothesesPipelinePerformanceTest*') 'pipeline[.]plotly[.]append[.](timeArea[.]w100000[.]b1[.]v1|numericArea[.]w100000[.]b100[.]v3)' 2
        }
        Invoke-Pairs 'anchor-without-h6' 'maps-kt-charts-core' (Join-Path $Historical 'AblationNoH6') @('*BoundsImportHypothesesPipelinePerformanceTest*') 'bounds[.]append-metadata[.]rolling[.]n100000[.]b1[.]control' 1
    }
    { $_ -in 'retention', 'retention-noise' } {
        if ($Stage -eq 'retention-noise') { $selected = $c0 }
        foreach ($method in @('heapRetentionDiagnostic', 'primedWidthHeapRetentionDiagnostic')) {
            Invoke-Pairs "$Stage-$method" 'maps-kt-charts-core' $c0 @("*StreamingStoragePipelinePerformanceTest.$method") '' 0 -Heap
        }
        if ($Stage -eq 'retention') {
            & "$PSScriptRoot/run-chart-pairs.ps1" -Module maps-kt-charts-plotly -Baseline $c0 -Candidate $selected -Harness $selected -Methods '*LifecycleHypothesesPipelinePerformanceTest*' -Pairs 1 -OutputLog (Join-Path $Output 'lifecycle-final.log')
        }
    }
}
