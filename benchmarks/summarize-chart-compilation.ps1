param(
    [Parameter(Mandatory = $true)][string]$InputLog,
    [Parameter(Mandatory = $true)][string]$OutputJson
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
if (Test-Path -LiteralPath $OutputJson) { throw 'Refusing to overwrite compilation summary' }
[xml]$xml = Get-Content -LiteralPath $InputLog -Raw
$compiled = @($xml.SelectNodes('//nmethod') | Where-Object {
    $_.GetAttribute('method').Contains('space.kscience.maps.charts')
} | ForEach-Object {
    [ordered]@{
        compileId=$_.GetAttribute('compile_id'); compiler=$_.GetAttribute('compiler')
        level=$_.GetAttribute('level'); method=$_.GetAttribute('method')
        machineCodeBytes=$_.GetAttribute('size'); stampSeconds=$_.GetAttribute('stamp')
    }
})
if (-not $compiled.Count) { throw 'No compiled chart methods found' }
$tasks = @($xml.SelectNodes('//task') | Where-Object {
    $_.GetAttribute('method').Contains('space.kscience.maps.charts')
} | ForEach-Object {
    [ordered]@{
        compileId=$_.GetAttribute('compile_id'); method=$_.GetAttribute('method')
        bytecodeBytes=$_.GetAttribute('bytes')
        inlineFailures=@($_.SelectNodes('.//inline_fail') | ForEach-Object { $_.GetAttribute('reason') })
    }
})
$runtimeTraps = @($xml.DocumentElement.SelectNodes('uncommon_trap') | ForEach-Object {
    [ordered]@{reason=$_.GetAttribute('reason'); action=$_.GetAttribute('action'); stampSeconds=$_.GetAttribute('stamp')}
})
[ordered]@{
    inputSha256=(Get-FileHash -LiteralPath $InputLog -Algorithm SHA256).Hash.ToLowerInvariant()
    note='Instrumented diagnostic only. Inline failures are compilation decisions, not execution counts. Only root-level uncommon traps are runtime events. VM arguments and system properties are omitted.'
    compiledMethods=$compiled; compilationTasks=$tasks; runtimeTraps=$runtimeTraps
} | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $OutputJson -Encoding utf8
Write-Output "$($compiled.Count) chart compilations, $($tasks.Count) tasks, $($runtimeTraps.Count) runtime traps"
