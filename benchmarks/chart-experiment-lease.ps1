function Enter-ChartExperiment {
    $directory = Join-Path (Split-Path $PSScriptRoot) 'build'
    [void][IO.Directory]::CreateDirectory($directory)
    try {
        return [IO.File]::Open(
            (Join-Path $directory 'chart-experiment.lock'),
            [IO.FileMode]::OpenOrCreate,
            [IO.FileAccess]::ReadWrite,
            [IO.FileShare]::None
        )
    } catch [IO.IOException] {
        throw 'Another chart experiment is active; do not overlap timings and profiles'
    }
}
