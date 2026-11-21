param(
    [Parameter(Mandatory = $true)][string]$Snapshot,
    [Parameter(Mandatory = $true)][ValidateSet('maps-kt-charts-core', 'maps-kt-charts', 'maps-kt-charts-plotly')][string]$Module,
    [Parameter(Mandatory = $true)][string]$FixtureClass,
    [Parameter(Mandatory = $true)][string[]]$Methods,
    [Parameter(Mandatory = $true)][string]$OutputLog,
    [Parameter(Mandatory = $true)][string]$Recording,
    [switch]$DeepStacks,
    [switch]$CompilationLog
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'chart-experiment-lease.ps1')
$lease = Enter-ChartExperiment
try {
    $manifest = Get-Content -LiteralPath (Join-Path $Snapshot "$Module/manifest.json") -Raw | ConvertFrom-Json
    $output = [IO.Path]::GetFullPath($OutputLog)
    $recordingPath = [IO.Path]::GetFullPath($Recording)
    $compilationPath = "$output.compilation.xml"
    if ((Test-Path -LiteralPath $output) -or (Test-Path -LiteralPath $recordingPath)) { throw 'Refusing to overwrite profile artifacts' }
    [void][IO.Directory]::CreateDirectory((Split-Path $output))
    [void][IO.Directory]::CreateDirectory((Split-Path $recordingPath))
    $metadata = [ordered]@{
        startedUtc=[DateTime]::UtcNow.ToString('o')
        module=$Module; revision=$manifest.revision; fixture=$FixtureClass; methods=$Methods
        javaExecutable=$manifest.javaExecutable; maxHeapBytes=1073741824; deepStacks=[bool]$DeepStacks; compilationLog=[bool]$CompilationLog
        note='Separate instrumented profile; never use its latency as paired timing evidence'
    }
    $classpath = $manifest.classpath -join [IO.Path]::PathSeparator
    $driver = Join-Path $PSScriptRoot 'ChartProfile.java'
    $diagnostics = if ($DeepStacks) {
        @('-XX:+UnlockDiagnosticVMOptions', '-XX:+DebugNonSafepoints', '-XX:FlightRecorderOptions=stackdepth=128')
    } else { @() }
    if ($CompilationLog) {
        if (Test-Path -LiteralPath $compilationPath) { throw 'Refusing to overwrite compilation log' }
        if (-not $DeepStacks) { $diagnostics += '-XX:+UnlockDiagnosticVMOptions' }
        $diagnostics += @('-XX:+LogCompilation', "-XX:LogFile=$compilationPath")
    }
    & $manifest.javaExecutable '-Xmx1g' '-Djava.awt.headless=true' '-Dcharts.benchmark=true' '-Dcharts.profile=true' `
        @diagnostics `
        "-XX:StartFlightRecording=filename=$recordingPath,settings=profile,dumponexit=true" `
        --class-path $classpath $driver $FixtureClass @Methods *> $output
    $code = $LASTEXITCODE
    $metadata['finishedUtc'] = [DateTime]::UtcNow.ToString('o')
    $metadata['exitCode'] = $code
    $metadata | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath "$output.metadata.json" -Encoding utf8
    Get-Content -LiteralPath $output -Tail 8
    if ($code -ne 0) { throw "Profile failed ($code): $output" }
} finally { $lease.Dispose() }
