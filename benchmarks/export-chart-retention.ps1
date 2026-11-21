param(
    [Parameter(Mandatory = $true)][string]$InputLog,
    [Parameter(Mandatory = $true)][string]$OutputPrefix
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$rows = [System.Collections.Generic.List[object]]::new()
$current = $null
$released = 0
foreach ($line in Get-Content -LiteralPath $InputLog) {
    if ($line -match '^\s*CHART_VARIANT,(\d+),(\d+),(baseline|candidate),([^,]+),(.+)$') {
        $current = [pscustomobject]@{process=[int]$matches[1]; pair=[int]$matches[2]; variant=$matches[3]; revision=$matches[4]}
    } elseif ($line -match '^\s*CHART_STORAGE_HEAP,([^,]+),used_before_bytes=(\d+),used_after_bytes=(\d+),delta_bytes=(-?\d+)$') {
        if ($null -eq $current) { throw 'Missing variant context for heap record' }
        $rows.Add([pscustomobject]@{
            scenario=$matches[1]; process=$current.process; pair=$current.pair
            variant=$current.variant; revision=$current.revision
            usedBeforeBytes=[long]$matches[2]; usedAfterBytes=[long]$matches[3]; deltaBytes=[long]$matches[4]
        })
    } elseif ($line -match '^\s*CHART_STORAGE_RELEASE,[^,]+,true$') { $released++ }
}
if ($rows.Count -eq 0 -or $released -ne $rows.Count) { throw 'Heap records and successful release checks disagree' }

function Get-Stats($Values) {
    $sorted = @($Values | Sort-Object)
    if ($sorted.Count -ne 5) { throw "Expected five JVMs, got $($sorted.Count)" }
    [ordered]@{min=$sorted[0]; median=$sorted[2]; max=$sorted[4]}
}

$summary = @($rows | Group-Object scenario | ForEach-Object {
    $group = $_
    $before = @($group.Group | Where-Object variant -eq baseline)
    $after = @($group.Group | Where-Object variant -eq candidate)
    foreach ($variant in @($before, $after)) {
        if (@($variant.pair | Sort-Object -Unique).Count -ne 5) { throw "Missing or duplicated pairs for $($group.Name)" }
    }
    $beforeStats = Get-Stats $before.deltaBytes
    $afterStats = Get-Stats $after.deltaBytes
    [ordered]@{
        scenario=$group.Name; beforeDeltaBytes=$beforeStats; afterDeltaBytes=$afterStats
        deltaRatio=if ($beforeStats.median -gt 0) { $afterStats.median / $beforeStats.median } else { $null }
        note='Used-heap delta after requested GC; not an exact object-graph size or native-memory measurement.'
    }
})
$csv = "$OutputPrefix.csv"
$json = "$OutputPrefix-summary.json"
if ((Test-Path -LiteralPath $csv) -or (Test-Path -LiteralPath $json)) { throw 'Refusing to overwrite retention results' }
$rows | Export-Csv -LiteralPath $csv -NoTypeInformation -Encoding utf8
$summary | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath $json -Encoding utf8
Write-Output "$($rows.Count) heap records; $released release checks; $($summary.Count) scenarios"
