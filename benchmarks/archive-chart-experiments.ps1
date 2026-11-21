param(
    [string]$Results = 'demo/charts/benchmarks/hypotheses',
    [string]$Experiments = 'build/chart-experiments',
    [string]$BrowserCaptures = 'demo/charts/build/screenshots/hypotheses',
    [string]$ProductionBundle = 'demo/charts/build/dist/wasmJs/productionExecutable',
    [string]$ProfileRecording = 'maps-kt-charts-plotly/build/reports/chart-benchmarks/chartBenchmarkRun1.jfr',
    [string]$SelectedRevision,
    [string[]]$AdditionalProfiles = @(),
    [switch]$SkipSiblingLogs
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath $Experiments).Path
$destination = Join-Path (Resolve-Path -LiteralPath $Results).Path 'provenance'
if (Test-Path -LiteralPath $destination) { throw "Refusing to overwrite $destination" }
[void][System.IO.Directory]::CreateDirectory($destination)
$raw = Join-Path $destination 'raw'
[void][System.IO.Directory]::CreateDirectory($raw)
Get-ChildItem -LiteralPath $root -File | Where-Object {
    # Raw compilation XML includes VM arguments and system properties; archive method-only summaries separately.
    $_.Extension -ne '.jfr' -and $_.Name -notmatch '-events\.json$' -and $_.Name -notmatch '[.]compilation[.]xml$'
} | ForEach-Object {
    Copy-Item -LiteralPath $_.FullName -Destination $raw
}
Get-ChildItem -LiteralPath $root -Directory | Where-Object Name -like 'verification*' | ForEach-Object {
    $logs = Join-Path $raw $_.Name
    [void][IO.Directory]::CreateDirectory($logs)
    Get-ChildItem -LiteralPath $_.FullName -File | ForEach-Object { Copy-Item -LiteralPath $_.FullName -Destination $logs }
}
if (-not $SkipSiblingLogs) {
    Get-ChildItem -LiteralPath (Split-Path $root) -File | Where-Object {
        $_.Name -match '^(h[1-6]-|wave2-|control-|final-capture|hypotheses-)' -and
            $_.Name -notmatch '^hypotheses-profile-time(-scoped)?-events\.json$'
    } | ForEach-Object { Copy-Item -LiteralPath $_.FullName -Destination $raw }
}

$digests = @{}
function Get-ArtifactDigest([string]$Path) {
    if ($digests.ContainsKey($Path)) { return $digests[$Path] }
    if (Test-Path -LiteralPath $Path -PathType Leaf) {
        $hash = (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant()
        $digests[$Path] = $hash
        return $hash
    }
    $lines = Get-ChildItem -LiteralPath $Path -File -Recurse | Sort-Object FullName | ForEach-Object {
        $relative = $_.FullName.Substring($Path.Length).Replace([IO.Path]::DirectorySeparatorChar, [char]'/')
        $hash = (Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash
        "$relative`:$hash"
    }
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try {
        $bytes = [Text.Encoding]::UTF8.GetBytes(($lines -join "`n"))
        return [BitConverter]::ToString($sha.ComputeHash($bytes)).Replace('-', '').ToLowerInvariant()
    } finally { $sha.Dispose() }
}

$snapshots = Get-ChildItem -LiteralPath (Join-Path $root 'snapshots') -Filter manifest.json -File -Recurse | Sort-Object FullName | ForEach-Object {
    $manifestPath = $_.FullName
    $manifest = Get-Content -LiteralPath $manifestPath -Raw | ConvertFrom-Json
    $directory = Split-Path $manifestPath
    $artifacts = @($manifest.classpath | ForEach-Object {
        $entry = [string]$_
        if ($entry.StartsWith($root, [StringComparison]::OrdinalIgnoreCase)) {
            [ordered]@{entry=$entry.Substring($directory.Length).Replace([IO.Path]::DirectorySeparatorChar, [char]'/'); sha256=Get-ArtifactDigest $entry}
        } else {
            [ordered]@{external=$entry -replace '^.*[\\/]modules-2[\\/]files-2.1[\\/]', ''; sha256=Get-ArtifactDigest $entry}
        }
    })
    [ordered]@{
        snapshot = Split-Path (Split-Path $directory) -Leaf
        module = $manifest.module
        revisionLabel = $manifest.revision
        javaExecutable = $manifest.javaExecutable
        fixtureSourceSha256 = $manifest.sources
        runtimeArtifacts = $artifacts
    }
}
@($snapshots) | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath (Join-Path $destination 'runtime-snapshots.json') -Encoding utf8
foreach ($profile in @($ProfileRecording) + $AdditionalProfiles) {
    if (-not (Test-Path -LiteralPath $profile)) { continue }
    $manifest = Get-Content -LiteralPath (Join-Path $root 'snapshots/Selected/maps-kt-charts-plotly/manifest.json') -Raw | ConvertFrom-Json
    $decoder = Join-Path (Split-Path $manifest.javaExecutable) 'jfr.exe'
    $decoded = Join-Path $destination 'plotly-time-events.json'
    & $decoder print --json --stack-depth 128 --events 'jdk.ObjectAllocationSample,jdk.ExecutionSample,charts.Scenario,charts.Measurement' $profile |
        Set-Content -LiteralPath $decoded -Encoding utf8
    if ($LASTEXITCODE -ne 0) { throw 'JFR decoding failed' }
    $archive = if ($profile -eq $ProfileRecording) { 'plotly-time-events.zip' }
        else { [IO.Path]::GetFileNameWithoutExtension($profile) + '-events.zip' }
    Compress-Archive -LiteralPath $decoded -DestinationPath (Join-Path $destination $archive)
    Remove-Item -LiteralPath $decoded
}
if (Test-Path -LiteralPath $BrowserCaptures) {
    Compress-Archive -LiteralPath (Resolve-Path -LiteralPath $BrowserCaptures).Path -DestinationPath (Join-Path $destination 'browser-captures.zip')
}
$bundle = (Resolve-Path -LiteralPath $ProductionBundle).Path
$bundleFiles = @(Get-ChildItem -LiteralPath $bundle -Recurse -File | Sort-Object FullName | ForEach-Object {
    [ordered]@{
        path=$_.FullName.Substring($bundle.Length + 1).Replace([IO.Path]::DirectorySeparatorChar, [char]'/')
        bytes=$_.Length
        sha256=(Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    }
})
[ordered]@{
    capturedUtc=[DateTime]::UtcNow.ToString('o')
    sourceRevision=(git rev-parse HEAD)
    selectedRuntimeRevision=if ($SelectedRevision) { $SelectedRevision } else { '88f96d3' }
    os=Get-CimInstance Win32_OperatingSystem | Select-Object Caption,Version,BuildNumber
    cpu=Get-CimInstance Win32_Processor | Select-Object Name,NumberOfLogicalProcessors
    powerScheme=(powercfg /getactivescheme)
    note='Environment at archive time; power/frequency was not pinned throughout timing. Dirty fixture/source hashes are preserved in runtime manifests.'
    productionBundle=$bundleFiles
} | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $destination 'environment.json') -Encoding utf8
Write-Output "$($snapshots.Count) module runtimes archived; source hashes, binary digests and raw logs retained"
