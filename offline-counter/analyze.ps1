param(
    [Parameter(Mandatory = $true)][string]$VideoPath,
    [ValidateSet('full','lite')][string]$Model = 'full',
    [ValidateRange(0,240)][double]$SampleFps = 0,
    [Nullable[int]]$ActualCount = $null,
    [ValidateSet('standard','sensitive','conservative')][string]$Sensitivity = 'standard',
    [string]$OutDir = ''
)
$ErrorActionPreference = 'Stop'
$taskVideo = (Resolve-Path -LiteralPath $VideoPath).Path
if (-not $OutDir) {
    $taskStem = [IO.Path]::GetFileNameWithoutExtension($taskVideo)
    $OutDir = Join-Path $PSScriptRoot "reports\$taskStem-$Model-$SampleFps-$(Get-Date -Format yyyyMMdd-HHmmssfff)"
}
$taskOutput = [IO.Path]::GetFullPath($OutDir)
$taskArgs = @((Join-Path $PSScriptRoot 'extract_video.py'), $taskVideo, '--out', $taskOutput, '--model', $Model,
    '--sample-fps', $SampleFps.ToString([Globalization.CultureInfo]::InvariantCulture), '--sensitivity', $Sensitivity)
if ($null -ne $ActualCount) { $taskArgs += @('--actual-count', $ActualCount) }
& (Join-Path $PSScriptRoot '.venv\Scripts\python.exe') @taskArgs
if ($LASTEXITCODE -ne 0) { throw "Video extraction failed: $LASTEXITCODE; partial output is not a completed run" }
& (Join-Path $PSScriptRoot '..\android-counter\tools\replay-csv.ps1') -CsvPath (Join-Path $taskOutput 'frames.csv') |
    Tee-Object -FilePath (Join-Path $taskOutput 'counting.txt')
if ($LASTEXITCODE -ne 0) { throw 'Counter replay failed' }
Write-Output "Report directory: $taskOutput"
