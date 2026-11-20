param(
    [Parameter(Mandatory = $true)][string]$InputLog,
    [Parameter(Mandatory = $true)][string]$OutputCsv
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$fork = 0
$seen = @{}
$columns = @('scenario', 'operations', 'meanNs', 'medianNs', 'p95Ns', 'bytesPerOperation', 'gcDelta', 'warmupStable')
$records = foreach ($line in Get-Content -LiteralPath $InputLog) {
    if ($line -match '^> Task :maps-kt-charts(?:-core|-plotly)?:chartBenchmarkRun(\d+)') {
        $fork = [int]$Matches[1]
    }
    $trimmed = $line.Trim()
    if ($trimmed.StartsWith('CHART_PERF,')) {
        if ($fork -eq 0) { throw 'Measurement appeared before its fork task' }
        $row = $trimmed.Substring(11) | ConvertFrom-Csv -Header $columns
        $key = "$($row.scenario):$fork"
        if ($seen.ContainsKey($key)) { throw "Duplicate measurement: $key" }
        $seen[$key] = $true
        [pscustomobject]@{
            scenario = $row.scenario
            run = $fork
            operations = $row.operations
            meanNs = $row.meanNs
            medianNs = $row.medianNs
            p95Ns = $row.p95Ns
            bytesPerOperation = $row.bytesPerOperation
            gcDelta = $row.gcDelta
            warmupStable = $row.warmupStable
        }
    }
}
if (-not $records) { throw 'No chart measurements found' }
$records | Export-Csv -LiteralPath $OutputCsv -NoTypeInformation -Encoding utf8
Write-Output "$($records.Count) measurements exported to $OutputCsv"
