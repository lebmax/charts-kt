#requires -Version 7.0
<#
.SYNOPSIS
Publish committed HEAD locally and verify independent Kotlin consumers.
.EXAMPLE
pwsh ./verification/published-consumers/run.ps1
.NOTES
Requires Git, JDK 21 (JAVA_HOME), a JDK 17 toolchain, Python 3.9+ and Chrome.
Use -Jdk17 <path>, -Python py or CHROME_BIN for non-default installations.
-Offline requires cached third-party dependencies and an installed Gradle distribution.
#>
param([switch]$Offline, [string]$Jdk17, [string]$Python = 'python')
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
$root = (Resolve-Path "$PSScriptRoot/../..").Path
$revision = git -C $root rev-parse --verify HEAD
if ($LASTEXITCODE) { throw 'Expected a charts-kt Git checkout' }
$run = Join-Path ([IO.Path]::GetTempPath()) ("charts-consumers-" + [guid]::NewGuid().ToString('N'))
$producer = Join-Path $run 'producer'
$consumer = Join-Path $run 'consumer'
$repo = Join-Path $run 'maven'
$suite = Join-Path $producer 'verification/published-consumers'
New-Item $run -ItemType Directory | Out-Null
Write-Host "Checking $revision; outputs: $run"

# Export both builds and test sources from the same commit, never from untracked files.
$archive = Join-Path $run 'source.zip'
git -C $root archive --format=zip "--output=$archive" $revision
if ($LASTEXITCODE) { throw 'Cannot export committed sources' }
[IO.Compression.ZipFile]::ExtractToDirectory($archive, $producer)
Copy-Item -LiteralPath "$suite/fixture" -Destination $consumer -Recurse
Copy-Item -LiteralPath "$producer/maps-kt-charts-compose-facade/src/commonTest/kotlin/space" `
    -Destination "$consumer/facade/src/commonTest/kotlin/space" -Recurse

$flags = @('--console=plain', '--no-parallel', '--no-build-cache', '--max-workers=1', '-Dorg.gradle.jvmargs=-Xmx4096m')
if ($Offline) { $flags += '--offline' }
if ($Jdk17) { $flags += "-Porg.gradle.java.installations.paths=$Jdk17" }
function Invoke-Wrapper([string[]]$arguments) {
    if ($IsWindows) { & "$producer/gradlew.bat" @flags @arguments }
    else { & sh "$producer/gradlew" @flags @arguments }
}
function Invoke-Build([string[]]$arguments) {
    Invoke-Wrapper (@("-PchartRepo=$repo") + $arguments)
    if ($LASTEXITCODE) { throw "Gradle failed; outputs: $run" }
}

$modules = 'maps-kt-charts-core', 'maps-kt-charts', 'maps-kt-charts-compose-facade', 'maps-kt-charts-plotly'
$publish = foreach ($module in $modules) { ":${module}:publishAllPublicationsToQualificationRepository" }
Invoke-Build (@('-p', $producer, '-I', "$suite/local.init.gradle") + $publish)
$chartVersion = (ConvertFrom-StringData (Get-Content "$consumer/gradle.properties" -Raw)).chartVersion
$audit = Join-Path $run 'publications.json'
& $Python "$suite/verify_publication.py" $repo --version $chartVersion --expect-empty-resources > $audit
if ($LASTEXITCODE) { throw "Invalid Maven publication; see $audit" }
Write-Host "Verified Maven metadata and artifacts: $audit"
Invoke-Build @('-p', $consumer, '-PcoreOnly', ':qualifyCore')
Invoke-Build @('-p', $consumer, ':qualifyConsumers')

# With the same caches but no chart artifacts, dependency resolution must fail.
$empty = (New-Item (Join-Path $run 'empty-maven') -ItemType Directory).FullName
$failure = Join-Path $run 'empty-maven.log'
Invoke-Wrapper @('-p', $consumer, "-PchartRepo=$empty", '-PcoreOnly', ':core:compileKotlinJvm') *> $failure
if ($LASTEXITCODE -eq 0 -or !(Select-String -Quiet -LiteralPath $failure -SimpleMatch 'Could not find space.kscience:maps-kt-charts-core:')) {
    throw "Empty Maven repository did not produce the expected missing-module error: $failure"
}
Write-Host "Verified published consumers of $revision; reports: $run"
exit 0
