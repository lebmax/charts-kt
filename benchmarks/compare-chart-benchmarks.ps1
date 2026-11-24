param(
    [Parameter(Mandatory = $true)][string]$BeforeCsv,
    [Parameter(Mandatory = $true)][string]$AfterCsv,
    [Parameter(Mandatory = $true)][string]$OutputJson
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Get-Statistics($Rows, [string]$Column) {
    $values = @($Rows | ForEach-Object { [long]$_.$Column } | Sort-Object)
    [pscustomobject]@{ min = $values[0]; median = $values[[int][math]::Floor($values.Count / 2)]; max = $values[-1] }
}

$before = @(Import-Csv -LiteralPath $BeforeCsv)
$after = @(Import-Csv -LiteralPath $AfterCsv)
$oldNames = @($before.scenario | Sort-Object -Unique)
$newNames = @($after.scenario | Sort-Object -Unique)
if (Compare-Object $oldNames $newNames) { throw 'Scenario sets differ' }
$results = foreach ($name in $oldNames) {
    $old = @($before | Where-Object scenario -eq $name)
    $new = @($after | Where-Object scenario -eq $name)
    if ($old.Count -ne 5 -or $new.Count -ne 5) { throw "Expected five processes for $name" }
    foreach ($rows in @($old, $new)) {
        $runs = @($rows.run | Sort-Object -Unique)
        if ($runs.Count -ne 5 -or (Compare-Object $runs @('1', '2', '3', '4', '5'))) { throw "Invalid forks for $name" }
    }
    $oldBytes = Get-Statistics $old 'bytesPerOperation'
    $newBytes = Get-Statistics $new 'bytesPerOperation'
    $oldP95 = Get-Statistics $old 'p95Ns'
    $newP95 = Get-Statistics $new 'p95Ns'
    $pairs = foreach ($run in 1..5) {
        $left = $old | Where-Object run -eq $run
        $right = $new | Where-Object run -eq $run
        [pscustomobject]@{
            run = $run
            p95Ratio = if ([long]$left.p95Ns -gt 0) { [long]$right.p95Ns / [double]$left.p95Ns } else { $null }
            allocationRatio = if ([long]$left.bytesPerOperation -gt 0) { [long]$right.bytesPerOperation / [double]$left.bytesPerOperation } else { $null }
        }
    }
    [pscustomobject]@{
        scenario = $name
        beforeBytes = $oldBytes
        afterBytes = $newBytes
        beforeP95Ns = $oldP95
        afterP95Ns = $newP95
        allocationRatio = if ($oldBytes.median -gt 0) { $newBytes.median / [double]$oldBytes.median } else { $null }
        p95Ratio = if ($oldP95.median -gt 0) { $newP95.median / [double]$oldP95.median } else { $null }
        beforeStableForks = @($old | Where-Object warmupStable -eq 'true').Count
        afterStableForks = @($new | Where-Object warmupStable -eq 'true').Count
        fasterPairs = @($pairs | Where-Object { $null -ne $_.p95Ratio -and $_.p95Ratio -lt 1 }).Count
        lowerAllocationPairs = @($pairs | Where-Object { $null -ne $_.allocationRatio -and $_.allocationRatio -lt 1 }).Count
        pairs = @($pairs)
    }
}
$results | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $OutputJson -Encoding utf8
Write-Output "$($results.Count) scenarios compared; p95 is a median of per-process p95 values, not a pooled p95"
