param(
    [Parameter(Mandatory = $true)][ValidateSet('maps-kt-charts-core', 'maps-kt-charts', 'maps-kt-charts-plotly')][string]$Module,
    [Parameter(Mandatory = $true)][string]$Baseline,
    [Parameter(Mandatory = $true)][string]$Candidate,
    [string]$Harness,
    [Parameter(Mandatory = $true)][string[]]$Methods,
    [string]$Cases,
    [Parameter(Mandatory = $true)][string]$OutputLog,
    [ValidateSet(1, 5)][int]$Pairs = 5
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot
. (Join-Path $PSScriptRoot 'chart-experiment-lease.ps1')
$experimentLease = Enter-ChartExperiment
try {
if (-not $Harness) { $Harness = $Candidate }
$definition = [ordered]@{
    baseline = (Resolve-Path -LiteralPath $Baseline).Path
    candidate = (Resolve-Path -LiteralPath $Candidate).Path
    harness = (Resolve-Path -LiteralPath $Harness).Path
}
$baseManifest = Get-Content -LiteralPath (Join-Path $definition.baseline "$Module/manifest.json") -Raw | ConvertFrom-Json
$candidateManifest = Get-Content -LiteralPath (Join-Path $definition.candidate "$Module/manifest.json") -Raw | ConvertFrom-Json
if ($baseManifest.javaExecutable -ne $candidateManifest.javaExecutable) { throw 'JVM executables differ' }
$output = [System.IO.Path]::GetFullPath($OutputLog)
if (Test-Path -LiteralPath $output) { throw "Refusing to overwrite $output" }
[void][System.IO.Directory]::CreateDirectory((Split-Path $output))
$pairFile = "$output.pair.json"
$definition | ConvertTo-Json | Set-Content -LiteralPath $pairFile -Encoding utf8
$arguments = @()
foreach ($run in 1..($Pairs * 2)) {
    $arguments += ":${Module}:chartBenchmarkRun$run"
    foreach ($method in $Methods) { $arguments += @('--tests', $method) }
}
$arguments += @("-PchartBenchmarkPair=$pairFile", "-PchartBenchmarkPairModule=$Module", "-PchartBenchmarkForks=$($Pairs * 2)", '--no-parallel', '--max-workers=1', '--no-daemon')
if ($Cases) { $arguments += "-PchartBenchmarkCases=$Cases" }
$metadata = [ordered]@{
    startedUtc = [DateTime]::UtcNow.ToString('o')
    module = $Module; pairs = $Pairs; methods = $Methods; cases = $Cases
    baselineRevision = $baseManifest.revision; candidateRevision = $candidateManifest.revision
    javaExecutable = $baseManifest.javaExecutable
    harness = $definition.harness
}
$metadata | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath "$output.metadata.json" -Encoding utf8
Push-Location $repo
try {
    $launcher = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/java.exe' } else { (Get-Command java.exe).Source }
    $wrapper = Join-Path $repo 'gradle/wrapper/gradle-wrapper.jar'
    & $launcher '-Xmx64m' '-Xms64m' '-Dorg.gradle.appname=gradlew' '-classpath' $wrapper 'org.gradle.wrapper.GradleWrapperMain' @arguments *> $output
    $code = $LASTEXITCODE
} finally { Pop-Location }
if ($code -eq 0 -and $Cases -and -not (Select-String -LiteralPath $output -Pattern '^\s*CHART_PERF,' -Quiet)) {
    $metadata['instrumentFailure'] = 'No timing observations matched the full-match scenario filter'
    $code = 1
}
$metadata['finishedUtc'] = [DateTime]::UtcNow.ToString('o')
$metadata['exitCode'] = $code
$metadata | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath "$output.metadata.json" -Encoding utf8
Get-Content -LiteralPath $output -Tail 16
if ($code -ne 0) { throw "Paired run failed ($code): $output" }
} finally { $experimentLease.Dispose() }
