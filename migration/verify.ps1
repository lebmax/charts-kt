param(
    [Parameter(Mandatory)]
    [string]$SourceRepository,
    [string]$ReportPath
)

$ErrorActionPreference = 'Stop'
$repository = Split-Path -Parent $PSScriptRoot
$manifest = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'source.json') -Raw | ConvertFrom-Json
$checks = [System.Collections.Generic.List[object]]::new()

function Invoke-Git {
    param([string]$Directory, [string[]]$Arguments)
    $result = @(& git -C $Directory @Arguments)
    if ($LASTEXITCODE -ne 0) {
        throw "Git failed in ${Directory}: $($Arguments -join ' ')"
    }
    return $result
}

function Assert-Check {
    param([string]$Name, [bool]$Condition)
    $checks.Add([pscustomobject]@{ name = $Name; passed = $Condition })
    if (-not $Condition) {
        throw "Migration check failed: $Name"
    }
}

$commitMap = @{}
Get-Content -LiteralPath (Join-Path $PSScriptRoot 'commit-map.txt') |
    Select-Object -Skip 1 |
    ConvertFrom-Csv -Delimiter ' ' -Header Old, New |
    ForEach-Object { $commitMap[$_.Old] = $_.New }

$paths = @(
    'maps-kt-charts-core', 'maps-kt-charts', 'maps-kt-charts-plotly', 'demo/charts', 'benchmarks',
    'LICENSE', 'gradlew', 'gradlew.bat', 'gradle/wrapper', 'gradle.properties',
    'gradle/chart-benchmarks.gradle.kts', 'gradle/yarn.lock'
)
$baselineTree = Invoke-Git $SourceRepository (@('ls-tree', '-r', '--format=%(objectmode)%x09%(objectname)%x09%(path)', $manifest.fullBaseline, '--') + $paths)
$baselineFiles = @($baselineTree | ConvertFrom-Csv -Delimiter "`t" -Header Mode, Hash, Path |
    Where-Object { -not $_.Path.EndsWith('.md', [StringComparison]::OrdinalIgnoreCase) })
foreach ($file in $baselineFiles) {
    $actualHash = @(Invoke-Git $repository @('hash-object', '--', $file.Path))
    Assert-Check "Unchanged baseline file: $($file.Path)" ($actualHash[0] -eq $file.Hash)
    $actualMode = @(Invoke-Git $repository @('ls-files', '--format=%(objectmode)', '--', $file.Path))
    Assert-Check "Preserved Git file mode: $($file.Path)" ($actualMode[0] -eq $file.Mode)
}

foreach ($property in $manifest.selectedBranches.PSObject.Properties) {
    $old = $property.Value
    $mapped = $commitMap[$old]
    Assert-Check "Mapped branch: $($property.Name)" (-not [string]::IsNullOrEmpty($mapped))
    $actual = @(Invoke-Git $repository @('rev-parse', $property.Name))
    Assert-Check "Preserved branch: $($property.Name)" ($actual[0] -eq $mapped)
    $original = @(Invoke-Git $SourceRepository @('rev-parse', $property.Name))
    Assert-Check "Original branch unchanged: $($property.Name)" ($original[0] -eq $old)
}

$branchOrder = @('feature/multiplatform-charts', 'feature/chart-pipeline-optimization', 'feature/independent-chart-composition')
for ($index = 1; $index -lt $branchOrder.Count; $index++) {
    Invoke-Git $repository @('merge-base', '--is-ancestor', $branchOrder[$index - 1], $branchOrder[$index]) | Out-Null
    Assert-Check "Preserved ancestry: $($branchOrder[$index - 1]) -> $($branchOrder[$index])" $true
}

$reviewed = @(Invoke-Git $repository @('rev-parse', $manifest.reviewedChartFixes.extractedRef))
Assert-Check 'Reviewed chart history retained separately' ($reviewed[0] -eq $commitMap[$manifest.reviewedChartFixes.originalTip])

$metadataFormat = '--format=%an%x00%ae%x00%at%x00%ai%x00%cn%x00%ce%x00%ct%x00%ci%x00%B'
$mappedCommits = 0
foreach ($old in $commitMap.Keys) {
    $new = $commitMap[$old]
    if ($new -eq ('0' * 40)) { continue }
    $before = (Invoke-Git $SourceRepository @('show', '-s', $metadataFormat, $old)) -join "`n"
    $after = (Invoke-Git $repository @('show', '-s', $metadataFormat, $new)) -join "`n"
    Assert-Check "Preserved author, committer, dates and message: $old" ($before -ceq $after)
    $mappedCommits++
}

$files = @(Invoke-Git $repository @('ls-files'))
$markdown = @($files | Where-Object { $_.EndsWith('.md', [StringComparison]::OrdinalIgnoreCase) })
Assert-Check 'No tracked Markdown additions' ($markdown.Count -eq 0)
$mapsFiles = @($files | Where-Object {
    $_ -match '^(maps-kt-(core|features|compose|scheme|geojson|geotools)|trajectory-kt)/' -or
        $_ -match '^demo/(?!charts/)'
})
Assert-Check 'No cartography modules' ($mapsFiles.Count -eq 0)
Assert-Check 'Resource ZIP fix excluded from rewritten history' (-not $commitMap.ContainsKey($manifest.excludedResourceZipFix))
$reachable = @(Invoke-Git $repository @('rev-list', '--all'))
Assert-Check 'Original resource ZIP commit is not reachable' ($manifest.excludedResourceZipFix -notin $reachable)
$build = Get-Content -LiteralPath (Join-Path $repository 'build.gradle.kts') -Raw
Assert-Check 'Resource ZIP workaround not introduced' (-not $build.Contains('ResourceArchive'))
$remotes = @(Invoke-Git $repository @('remote'))
Assert-Check 'No Git remotes configured' ($remotes.Count -eq 0)
$sourceHead = @(Invoke-Git $SourceRepository @('rev-parse', 'HEAD'))
Assert-Check 'Original checkout unchanged' ($sourceHead[0] -eq $manifest.sourceHead)
$sourceStatus = @(Invoke-Git $SourceRepository @('status', '--porcelain=v1'))
Assert-Check 'Original worktree remains clean' ($sourceStatus.Count -eq 0)

$report = [pscustomobject]@{
    baseline = $manifest.fullBaseline
    extractedBaseline = $commitMap[$manifest.fullBaseline]
    preservedFiles = $baselineFiles.Count
    preservedCommits = $mappedCommits
    checks = $checks
    passed = $true
}
if ($ReportPath) {
    $report | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath $ReportPath -Encoding utf8
}
$report | Select-Object baseline, extractedBaseline, preservedFiles, preservedCommits, passed
