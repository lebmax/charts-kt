param(
    [Parameter(Mandatory = $true)][string]$InputLog,
    [Parameter(Mandatory = $true)][string]$OutputPrefix
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$current = $null
$seen = @{}
$metadata = [System.Collections.Generic.List[object]]::new()
$columns = @('scenario', 'operations', 'meanNs', 'medianNs', 'p95Ns', 'bytesPerOperation', 'gcDelta', 'warmupStable')
$records = foreach ($line in Get-Content -LiteralPath $InputLog) {
    $trimmed = $line.Trim()
    if ($trimmed.StartsWith('CHART_VARIANT,')) {
        $current = $trimmed.Substring(14) | ConvertFrom-Csv -Header taskRun,pair,variant,revision,module
        $current | Add-Member -NotePropertyName processId -NotePropertyValue $null
        if ($current.variant -notin @('baseline', 'candidate')) { throw 'Unknown variant' }
        $metadata.Add($current)
    }
    if ($trimmed.StartsWith('CHART_PROCESS,')) {
        if (-not $current) { throw 'Process without variant metadata' }
        $process = $trimmed.Substring(14) | ConvertFrom-Csv -Header processId,javaVersion,maxHeapBytes
        $current.processId = [int]$process.processId
        $current | Add-Member -NotePropertyName javaVersion -NotePropertyValue $process.javaVersion -Force
        $current | Add-Member -NotePropertyName maxHeapBytes -NotePropertyValue ([long]$process.maxHeapBytes) -Force
    }
    if ($trimmed.StartsWith('CHART_PERF,')) {
        if (-not $current) { throw 'Measurement without variant metadata' }
        $row = $trimmed.Substring(11) | ConvertFrom-Csv -Header $columns
        $key = "$($current.variant)/$($current.pair)/$($row.scenario)"
        if ($seen.ContainsKey($key)) { throw "Duplicate measurement: $key" }
        $seen[$key] = $true
        [pscustomobject]@{
            variant=$current.variant; scenario=$row.scenario; run=[int]$current.pair; processId=$current.processId
            operations=$row.operations; meanNs=$row.meanNs; medianNs=$row.medianNs; p95Ns=$row.p95Ns
            bytesPerOperation=$row.bytesPerOperation; gcDelta=$row.gcDelta; warmupStable=$row.warmupStable
        }
    }
}
if (-not $records) { throw 'No paired measurements' }
foreach ($variant in @('baseline', 'candidate')) {
    $rows = @($records | Where-Object variant -eq $variant)
    if (-not $rows.Count) { throw "Missing $variant" }
    $rows | Select-Object -ExcludeProperty variant | Export-Csv -LiteralPath "$OutputPrefix-$variant.csv" -NoTypeInformation -Encoding utf8
}
$metadata | ConvertTo-Json -Depth 3 | Set-Content -LiteralPath "$OutputPrefix-order.json" -Encoding utf8
Write-Output "$($records.Count) measurements; pair order retained"
