param(
    [ValidateSet('common', 'charts-kt', 'plotly', 'kandy', 'lets-plot', 'makie')]
    [string[]]$Candidates = @('common', 'charts-kt', 'plotly', 'kandy', 'lets-plot', 'makie'),
    [string]$RunId = (Get-Date).ToUniversalTime().ToString('yyyyMMddTHHmmssZ'),
    [string]$Jdk17 = '',
    [string]$BuildJavaHome = $env:JAVA_HOME
)

$ErrorActionPreference = 'Stop'
$Candidates = @($Candidates | ForEach-Object { $_.ToLowerInvariant() })
if ($Candidates.Count -eq 0 -or @($Candidates | Sort-Object -Unique).Count -ne $Candidates.Count) {
    throw 'Select at least one candidate without duplicates'
}
if ($RunId -notmatch '^[A-Za-z0-9][A-Za-z0-9._-]{0,95}$') { throw 'Invalid run ID' }
$repository = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$destination = Join-Path $repository "research/results/$RunId"
if (Test-Path -LiteralPath $destination) { throw "Run already exists: $destination" }
$null = New-Item -ItemType Directory -Path $destination
$wrapper = Join-Path $repository 'gradlew.bat'
$init = Join-Path $PSScriptRoot 'provenance.init.gradle'
$oldJavaHome = $env:JAVA_HOME
$records = @()
$head = (git -C $repository rev-parse HEAD).Trim()

try {
    if ($BuildJavaHome) { $env:JAVA_HOME = $BuildJavaHome }
    foreach ($candidate in $Candidates) {
        if ($candidate -eq 'makie') {
            $julia = Get-Command julia -ErrorAction SilentlyContinue
            $records += [ordered]@{
                candidate = $candidate
                execution = $(if ($julia) { 'unknown' } else { 'blocked' })
                reason = $(if ($julia) { 'Julia found; executable Makie probe is not implemented.' } else { 'Julia executable is not discoverable through PATH.' })
                scenarios = @('S01', 'S02', 'S03', 'S04', 'S05', 'S06')
            }
            continue
        }
        $project = Join-Path $PSScriptRoot $candidate
        if (-not (Test-Path -LiteralPath (Join-Path $project 'build.gradle.kts'))) {
            $records += [ordered]@{ candidate = $candidate; execution = 'unknown'; reason = 'Probe project is missing.' }
            continue
        }
        $buildRoot = Join-Path $project "build/research-runs/$RunId"
        if (Test-Path -LiteralPath $buildRoot) { throw "Build output already exists: $buildRoot" }
        $arguments = @('-p', $project, '-I', $init, 'test', 'researchProvenance', "-PresearchRunId=$RunId", '--no-daemon', '--no-parallel', '--max-workers=1', '--console=plain')
        if ($Jdk17) { $arguments += "-Porg.gradle.java.installations.paths=$Jdk17" }
        $log = Join-Path $destination "$candidate.log"
        $ErrorActionPreference = 'Continue'
        & $wrapper @arguments 2>&1 | Tee-Object -FilePath $log
        $exitCode = $LASTEXITCODE
        $ErrorActionPreference = 'Stop'
        $tests = @()
        $xmlFiles = @(Get-ChildItem -LiteralPath (Join-Path $buildRoot 'test-results/test') -Filter 'TEST-*.xml' -ErrorAction SilentlyContinue)
        foreach ($file in $xmlFiles) {
            [xml]$xml = Get-Content -LiteralPath $file.FullName -Raw
            $tests += @($xml.testsuite.testcase | ForEach-Object {
                [ordered]@{ class = [string]$_.classname; name = [string]$_.name;
                    result = $(if ($null -ne $_.SelectSingleNode('failure|error')) { 'failed' } elseif ($null -ne $_.SelectSingleNode('skipped')) { 'skipped' } else { 'passed' }) }
            })
            Copy-Item -LiteralPath $file.FullName -Destination (Join-Path $destination "$candidate-$($file.Name)")
        }
        $artifacts = @()
        foreach ($output in @((Join-Path $buildRoot 'research'), (Join-Path $buildRoot 'workspace/build/research'))) {
            if (-not (Test-Path -LiteralPath $output)) { continue }
            foreach ($file in Get-ChildItem -LiteralPath $output -File) {
                $name = "$candidate-$($file.Name)"
                $copied = Join-Path $destination $name
                Copy-Item -LiteralPath $file.FullName -Destination $copied
                $artifacts += [ordered]@{ file = $name; sha256 = (Get-FileHash -LiteralPath $copied -Algorithm SHA256).Hash.ToLowerInvariant() }
            }
        }
        $sources = @()
        $paths = @(git -C $repository ls-files --cached --others --exclude-standard -- "research/examples/$candidate" 'research/examples/common')
        foreach ($path in $paths | Sort-Object -Unique | Where-Object { $_ -match '\.(kt|kts)$' }) {
            $sources += [ordered]@{ path = $path; sha256 = (Get-FileHash -LiteralPath (Join-Path $repository $path) -Algorithm SHA256).Hash.ToLowerInvariant() }
        }
        $passed = $exitCode -eq 0 -and $tests.Count -gt 0 -and @($tests | Where-Object result -NE 'passed').Count -eq 0
        $provenancePath = Join-Path $destination "$candidate-provenance.json"
        if (Test-Path -LiteralPath $provenancePath) {
            $provenance = Get-Content -LiteralPath $provenancePath -Raw | ConvertFrom-Json
            if ($Jdk17 -and $provenance.testJava -notmatch '^17([.+-]|$)') { $passed = $false }
        } else {
            $passed = $false
        }
        $records += [ordered]@{ candidate = $candidate; execution = $(if ($passed) { 'passed' } else { 'failed' });
            exitCode = $exitCode; command = @('gradlew.bat') + $arguments; tests = $tests; artifacts = $artifacts; sources = $sources }
    }
} finally {
    $env:JAVA_HOME = $oldJavaHome
}

$report = [ordered]@{
    runId = $RunId; sourceHead = $head; recordedAtUtc = [DateTime]::UtcNow.ToString('o');
    scope = 'JVM model characterization and headless export; passing tests do not mean full scenario or UI support.';
    results = $records
    harness = @('research/examples/run-probes.ps1', 'research/examples/provenance.init.gradle') | ForEach-Object {
        [ordered]@{ path = $_; sha256 = (Get-FileHash -LiteralPath (Join-Path $repository $_) -Algorithm SHA256).Hash.ToLowerInvariant() }
    }
}
$report | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath (Join-Path $destination 'run.json') -Encoding utf8NoBOM
Write-Output "Evidence: $destination"
if (@($records | Where-Object execution -EQ 'failed').Count) { exit 1 }
if (@($records | Where-Object execution -NE 'passed').Count) { exit 2 }
exit 0
