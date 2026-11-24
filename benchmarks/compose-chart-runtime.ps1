param(
    [Parameter(Mandatory = $true)][string]$Base,
    [Parameter(Mandatory = $true)][string]$Adapter,
    [Parameter(Mandatory = $true)][string]$Core,
    [Parameter(Mandatory = $true)][string]$Output,
    [Parameter(Mandatory = $true)][string]$Revision
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$module = 'maps-kt-charts-plotly'
function Read-Manifest([string]$Root) {
    Get-Content -LiteralPath (Join-Path $Root "$module/manifest.json") -Raw | ConvertFrom-Json
}
function Find-Artifact($Manifest, [string]$Class) {
    $matches = @($Manifest.classpath | Where-Object {
        if (Test-Path -LiteralPath $_ -PathType Container) {
            Test-Path -LiteralPath (Join-Path $_ $Class)
        } elseif ([IO.Path]::GetExtension($_) -eq '.jar') {
            $zip = [IO.Compression.ZipFile]::OpenRead($_)
            try { $null -ne $zip.GetEntry($Class) } finally { $zip.Dispose() }
        } else { $false }
    })
    if ($matches.Count -ne 1) { throw "Expected exactly one artifact owning $Class" }
    $matches[0]
}
$baseManifest = Read-Manifest $Base
$adapterManifest = Read-Manifest $Adapter
$coreManifest = Read-Manifest $Core
if ($baseManifest.javaExecutable -ne $adapterManifest.javaExecutable -or $baseManifest.javaExecutable -ne $coreManifest.javaExecutable) {
    throw 'Runtime JVM executables differ'
}
$adapterClass = 'space/kscience/maps/charts/plotly/PlotlyAdapterKt.class'
$coreClass = 'space/kscience/maps/charts/ResolvedChart.class'
$oldAdapter = Find-Artifact $baseManifest $adapterClass
$oldCore = Find-Artifact $baseManifest $coreClass
$newAdapter = Find-Artifact $adapterManifest $adapterClass
$newCore = Find-Artifact $coreManifest $coreClass
$path = Join-Path $Output "$module/manifest.json"
if (Test-Path -LiteralPath $path) { throw 'Refusing to overwrite composed runtime' }
$baseManifest.classpath = @($baseManifest.classpath | ForEach-Object {
    if ($_ -eq $oldAdapter) { $newAdapter } elseif ($_ -eq $oldCore) { $newCore } else { $_ }
})
$baseManifest.revision = $Revision
$baseManifest | Add-Member -NotePropertyName componentRevisions -NotePropertyValue @{
    base=(Read-Manifest $Base).revision; adapter=$adapterManifest.revision; core=$coreManifest.revision
}
[void][IO.Directory]::CreateDirectory((Split-Path $path))
$baseManifest | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $path -Encoding utf8
Write-Output "Composed $Revision without rebuilding or substituting the harness"
