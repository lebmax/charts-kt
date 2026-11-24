Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$root = Join-Path (Split-Path $PSScriptRoot) "build/chart-regression/noise-script-$([guid]::NewGuid().ToString('N'))"
[void][IO.Directory]::CreateDirectory($root)
$beforePath = Join-Path $root 'before.csv'
$afterPath = Join-Path $root 'after.csv'
$output = Join-Path $root 'noise.json'
$before = @(1..5 | ForEach-Object {
    [pscustomobject]@{scenario='fixture'; run=$_; p95Ns=100; bytesPerOperation=0}
})
$p95 = @(100, 101, 99, 105, 90)
$after = @(1..5 | ForEach-Object {
    [pscustomobject]@{scenario='fixture'; run=$_; p95Ns=$p95[$_ - 1]; bytesPerOperation=0}
})
$before | Export-Csv -LiteralPath $beforePath -NoTypeInformation
$after | Export-Csv -LiteralPath $afterPath -NoTypeInformation
& (Join-Path $PSScriptRoot 'measure-chart-noise.ps1') -BeforeCsv $beforePath -AfterCsv $afterPath -OutputJson $output
$noise = @(Get-Content -LiteralPath $output -Raw | ConvertFrom-Json)[0]
if ($noise.metrics.p95Ns.noiseAbs -ne 10 -or [math]::Abs($noise.metrics.p95Ns.noiseRel - 0.1) -gt 1e-12) {
    throw 'Incorrect observed p95 noise'
}
if ($noise.metrics.bytesPerOperation.undefinedRelativePairs -ne 5 -or
    $null -ne $noise.metrics.bytesPerOperation.noiseRel -or
    $noise.metrics.bytesPerOperation.pairs.Count -ne 5) {
    throw 'Zero denominators must remain explicit without losing pairs'
}

function Assert-Rejected([scriptblock]$Action, [string]$Message) {
    try { & $Action } catch {
        if ($_.Exception.Message -like "*$Message*") { return }
        throw
    }
    throw "Expected rejection: $Message"
}
Assert-Rejected {
    & (Join-Path $PSScriptRoot 'measure-chart-noise.ps1') -BeforeCsv $beforePath -AfterCsv $afterPath -OutputJson $output
} 'Refusing to overwrite'
$after[4].run = 4
$after | Export-Csv -LiteralPath $afterPath -NoTypeInformation
Assert-Rejected {
    & (Join-Path $PSScriptRoot 'measure-chart-noise.ps1') -BeforeCsv $beforePath -AfterCsv $afterPath -OutputJson (Join-Path $root 'duplicate.json')
} 'Expected five distinct pairs'
$after[4].run = 5
$after[4].bytesPerOperation = -1
$after | Export-Csv -LiteralPath $afterPath -NoTypeInformation
Assert-Rejected {
    & (Join-Path $PSScriptRoot 'measure-chart-noise.ps1') -BeforeCsv $beforePath -AfterCsv $afterPath -OutputJson (Join-Path $root 'unavailable.json')
} 'Missing bytesPerOperation counter'
Write-Output 'Noise formula, zero denominators, duplicate pairs, missing counters and overwrite guard pass'
