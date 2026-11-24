param(
    [Parameter(Mandatory)]
    [string]$SourceRepository,
    [string]$ReportPath
)

Set-StrictMode -Version Latest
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

$sourceHeadBefore = @(Invoke-Git $SourceRepository @('rev-parse', 'HEAD'))[0]
$sourceStatusBefore = (Invoke-Git $SourceRepository @('status', '--porcelain=v1', '--untracked-files=all')) -join "`n"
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
function Get-Tree([string]$Directory, [string]$Revision) {
    $tree = Invoke-Git $Directory (@('ls-tree', '-r', '--format=%(objectmode)%x09%(objectname)%x09%(path)', $Revision, '--') + $paths)
    $entries = @{}
    foreach ($entry in @($tree | ConvertFrom-Csv -Delimiter "`t" -Header Mode, Hash, Path)) {
        if (-not $entry.Path.EndsWith('.md', [StringComparison]::OrdinalIgnoreCase)) {
            $entries[$entry.Path] = $entry
        }
    }
    return $entries
}

$baselineTree = Invoke-Git $SourceRepository (@('ls-tree', '-r', '--format=%(objectmode)%x09%(objectname)%x09%(path)', $manifest.fullBaseline, '--') + $paths)
$baselineFiles = @($baselineTree | ConvertFrom-Csv -Delimiter "`t" -Header Mode, Hash, Path |
    Where-Object { -not $_.Path.EndsWith('.md', [StringComparison]::OrdinalIgnoreCase) })
# Compare immutable historical refs separately from the evolving working tree.
$preservedBaseline = Get-Tree $repository $commitMap[$manifest.fullBaseline]
foreach ($file in $baselineFiles) {
    Assert-Check "Unchanged baseline file and mode: $($file.Path)" (
        $preservedBaseline.ContainsKey($file.Path) -and
        $preservedBaseline[$file.Path].Hash -eq $file.Hash -and $preservedBaseline[$file.Path].Mode -eq $file.Mode
    )
}

foreach ($property in $manifest.selectedBranches.PSObject.Properties) {
    $old = $property.Value
    $mapped = $commitMap[$old]
    Assert-Check "Mapped branch: $($property.Name)" (-not [string]::IsNullOrEmpty($mapped))
    $actual = @(Invoke-Git $repository @('rev-parse', $property.Name))
    Assert-Check "Preserved branch: $($property.Name)" ($actual[0] -eq $mapped)
    $original = @(Invoke-Git $SourceRepository @('rev-parse', $property.Name))
    Assert-Check "Original branch unchanged: $($property.Name)" ($original[0] -eq $old)
    $expectedTree = Get-Tree $SourceRepository $old
    $preservedTree = Get-Tree $repository $mapped
    Assert-Check "Preserved file count: $($property.Name)" ($expectedTree.Count -eq $preservedTree.Count)
    foreach ($file in $expectedTree.Values) {
        Assert-Check "Preserved branch file and mode: $($property.Name)/$($file.Path)" (
            $preservedTree.ContainsKey($file.Path) -and
            $preservedTree[$file.Path].Hash -eq $file.Hash -and $preservedTree[$file.Path].Mode -eq $file.Mode
        )
    }
}

$branchOrder = @(
    'feature/multiplatform-charts', 'feature/chart-pipeline-optimization', 'feature/independent-chart-composition',
    'feature/chunked-streaming-buffer', 'feature/chart-pipeline-experiments', 'feature/chart-regression-recovery'
)
for ($index = 1; $index -lt $branchOrder.Count; $index++) {
    Invoke-Git $repository @('merge-base', '--is-ancestor', $branchOrder[$index - 1], $branchOrder[$index]) | Out-Null
    Assert-Check "Preserved ancestry: $($branchOrder[$index - 1]) -> $($branchOrder[$index])" $true
}

$reviewed = @(Invoke-Git $repository @('rev-parse', $manifest.reviewedChartFixes.extractedRef))
Assert-Check 'Reviewed chart history retained separately' ($reviewed[0] -eq $commitMap[$manifest.reviewedChartFixes.originalTip])
Assert-Check 'Reviewed chart fixes marked integrated' $manifest.reviewedChartFixes.integratedIntoMigration
Invoke-Git $repository @('merge-base', '--is-ancestor', $commitMap[$manifest.integratedBaseline], 'HEAD') | Out-Null
Assert-Check 'Late runtime history integrated into HEAD' $true
$reviewCommit = $manifest.reviewedChartFixes.integrationCommit
Invoke-Git $repository @('merge-base', '--is-ancestor', $reviewCommit, 'HEAD') | Out-Null
Assert-Check 'Reviewed fixes integrated into HEAD' $true
$reviewedFiles = @(Invoke-Git $repository @('diff-tree', '--no-commit-id', '--name-only', '-r', $reviewCommit, '--', 'maps-kt-charts-core/src'))
Assert-Check 'Reviewed integration contains source and tests' ($reviewedFiles.Count -gt 0)
$latest = Get-Tree $SourceRepository $manifest.integratedBaseline
$reviewTree = Get-Tree $repository $reviewCommit
foreach ($file in $reviewedFiles) { $latest[$file] = $reviewTree[$file] }
foreach ($file in $latest.Values) {
    if ($file.Path -in $manifest.adaptedFiles) { continue }
    $actualHash = @(Invoke-Git $repository @('hash-object', '--', $file.Path))
    $actualMode = @(Invoke-Git $repository @('ls-files', '--format=%(objectmode)', '--', $file.Path))
    Assert-Check "Integrated runtime file: $($file.Path)" (
        $actualHash[0] -eq $file.Hash -and $actualMode[0] -eq $file.Mode
    )
}

$reportPaths = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'report-paths.json') -Raw | ConvertFrom-Json
$sourceReports = @(Invoke-Git $SourceRepository @(
    'ls-tree', '-r', '--name-only', $manifest.integratedBaseline, '--', 'benchmarks', 'demo/charts/benchmarks'
) | Where-Object { $_.EndsWith('.md', [StringComparison]::OrdinalIgnoreCase) })
Assert-Check 'All original reports have explicit text mappings' (
    $reportPaths.reports.Count -eq $sourceReports.Count -and
    @($reportPaths.reports.original | Sort-Object -Unique).Count -eq $sourceReports.Count
)
foreach ($entry in $reportPaths.reports) {
    Assert-Check "Known original report: $($entry.original)" ($entry.original -in $sourceReports)
    Assert-Check "Report suffix only changed: $($entry.original)" (
        $entry.destination -ceq ($entry.original.Substring(0, $entry.original.Length - 3) + '.txt')
    )
    $originalBlob = @(Invoke-Git $SourceRepository @('rev-parse', "$($manifest.integratedBaseline):$($entry.original)"))
    $actualBlob = @(Invoke-Git $repository @('hash-object', '--', $entry.destination))
    $reportHash = (Get-FileHash -LiteralPath (Join-Path $repository $entry.destination) -Algorithm SHA256).Hash
    Assert-Check "Original report bytes preserved: $($entry.destination)" (
        $originalBlob[0] -eq $entry.gitBlob -and $actualBlob[0] -eq $entry.gitBlob -and $reportHash -eq $entry.sha256
    )
}
Assert-Check 'Historical p95 qualification remains open' ($manifest.performanceQualification.status -eq 'open')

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
$historicalMarkdown = @(Invoke-Git $repository @('log', '--all', '--format=', '--name-only', '--', ':(icase,glob)**/*.md'))
Assert-Check 'No Markdown files in imported history' ($historicalMarkdown.Count -eq 0)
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
Assert-Check 'Source checkout unchanged during verification' ($sourceHead[0] -eq $sourceHeadBefore)
$sourceStatus = (Invoke-Git $SourceRepository @('status', '--porcelain=v1', '--untracked-files=all')) -join "`n"
Assert-Check 'Source worktree unchanged during verification' ($sourceStatus -ceq $sourceStatusBefore)

$report = [pscustomobject]@{
    baseline = $manifest.integratedBaseline
    extractedBaseline = $commitMap[$manifest.integratedBaseline]
    preservedFiles = $baselineFiles.Count
    integratedRuntimeFiles = $latest.Count
    preservedCommits = $mappedCommits
    checks = $checks
    passed = $true
}
if ($ReportPath) {
    $report | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath $ReportPath -Encoding utf8
}
$report | Select-Object baseline, extractedBaseline, preservedFiles, integratedRuntimeFiles, preservedCommits, passed
