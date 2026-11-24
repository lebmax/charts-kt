Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'chart-experiment-lease.ps1')
$first = Enter-ChartExperiment
try {
    $rejected = $false
    try { $unexpected = Enter-ChartExperiment; $unexpected.Dispose() } catch {
        if ($_.Exception.Message -notlike '*Another chart experiment is active*') { throw }
        $rejected = $true
    }
    if (-not $rejected) { throw 'Concurrent experiment was not rejected' }
} finally { $first.Dispose() }
$next = Enter-ChartExperiment
$next.Dispose()
Write-Output 'Concurrent experiment rejected; lease released and reacquired'
