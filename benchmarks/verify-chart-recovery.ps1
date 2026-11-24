param(
    [string]$Output = 'build/chart-regression',
    [ValidateSet('alltests-core', 'alltests-renderer', 'alltests-plotly', 'api', 'demo-compile', 'wasm-distribution', 'root-build')]
    [string]$From = 'alltests-core'
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'chart-experiment-lease.ps1')
$lease = Enter-ChartExperiment
try {
    $env:CHROME_BIN = 'C:/Program Files/Google/Chrome/Application/chrome.exe'
    $groups = [ordered]@{
        'alltests-core' = @(':maps-kt-charts-core:allTests')
        'alltests-renderer' = @(':maps-kt-charts:allTests')
        'alltests-plotly' = @(':maps-kt-charts-plotly:allTests')
        'api' = @('-I', 'benchmarks/chart-api-check.init.gradle', ':maps-kt-charts-core:apiCheck', ':maps-kt-charts:apiCheck', ':maps-kt-charts-plotly:apiCheck')
        'demo-compile' = @(':demo:charts:compileKotlinJvm', ':demo:charts:compileKotlinWasmJs')
        'wasm-distribution' = @(':demo:charts:wasmJsBrowserDistribution')
        'root-build' = @('build')
    }
    Push-Location (Split-Path $PSScriptRoot)
    try {
        $started = $false
        foreach ($group in $groups.GetEnumerator()) {
            if ($group.Key -eq $From) { $started = $true }
            if (-not $started) { continue }
            $log = Join-Path $Output "verify-$($group.Key).log"
            if (Test-Path -LiteralPath $log) { throw "Refusing to overwrite $log" }
            & ./gradlew.bat @($group.Value) '--no-daemon' '--no-parallel' '--max-workers=1' *> $log
            if ($LASTEXITCODE -ne 0) { throw "Verification failed: $log" }
            Write-Output "Verified $($group.Key): $log"
        }
    } finally { Pop-Location }
} finally { $lease.Dispose() }
