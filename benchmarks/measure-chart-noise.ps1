param(
    [Parameter(Mandatory = $true)][string]$BeforeCsv,
    [Parameter(Mandatory = $true)][string]$AfterCsv,
    [Parameter(Mandatory = $true)][string]$OutputJson
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
if (Test-Path -LiteralPath $OutputJson) { throw "Refusing to overwrite $OutputJson" }
$before = @(Import-Csv -LiteralPath $BeforeCsv)
$after = @(Import-Csv -LiteralPath $AfterCsv)
$oldNames = @($before.scenario | Sort-Object -Unique)
$newNames = @($after.scenario | Sort-Object -Unique)
if (Compare-Object $oldNames $newNames) { throw 'Scenario sets differ' }
$results = @($oldNames | ForEach-Object {
    $name = $_
    $left = @($before | Where-Object scenario -eq $name)
    $right = @($after | Where-Object scenario -eq $name)
    foreach ($rows in @($left, $right)) {
        if ($rows.Count -ne 5 -or @($rows.run | Sort-Object -Unique).Count -ne 5 -or
            (Compare-Object @($rows.run | Sort-Object -Unique) @('1', '2', '3', '4', '5'))) {
            throw "Expected five distinct pairs for $name"
        }
    }
    $metrics = [ordered]@{}
    foreach ($metric in @('p95Ns', 'bytesPerOperation')) {
        $differences = @(foreach ($run in 1..5) {
            $a = [long]($left | Where-Object run -eq $run).$metric
            $b = [long]($right | Where-Object run -eq $run).$metric
            if ($a -lt 0 -or $b -lt 0) { throw "Missing $metric counter for $name" }
            [pscustomobject][ordered]@{
                pair=$run
                before=$a
                after=$b
                absolute=[math]::Abs($b - $a)
                relative=if ($a -gt 0) { [math]::Abs($b / [double]$a - 1.0) } else { $null }
            }
        })
        $relative = @($differences | Where-Object { $null -ne $_.relative } | ForEach-Object relative)
        $metrics[$metric] = [ordered]@{
            noiseAbs=($differences | Measure-Object -Property absolute -Maximum).Maximum
            noiseRel=if ($relative.Count -eq 5) { ($relative | Measure-Object -Maximum).Maximum } else { $null }
            undefinedRelativePairs=5 - $relative.Count
            pairs=$differences
        }
    }
    [ordered]@{scenario=$name; metrics=$metrics}
})
$results | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $OutputJson -Encoding utf8
Write-Output "$($results.Count) scenarios calibrated; maxima are observed noise, not confidence intervals"
