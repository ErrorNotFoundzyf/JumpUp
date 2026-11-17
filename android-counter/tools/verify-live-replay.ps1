$ErrorActionPreference = 'Stop'
$taskRoot = Split-Path -Parent $PSScriptRoot
$taskKt = Get-ChildItem -LiteralPath (Join-Path $taskRoot 'app\build\intermediates\built_in_kotlinc\debug') -Recurse -Filter LiveJumpCounter.class | Select-Object -First 1
$taskJv = Get-ChildItem -LiteralPath (Join-Path $taskRoot 'app\build\intermediates\javac\debug') -Recurse -Filter AlternatingJumpCounterV3.class | Select-Object -First 1
$taskStdlib = Get-ChildItem -LiteralPath (Join-Path $taskRoot '.gradle-user-home\caches\modules-2\files-2.1\org.jetbrains.kotlin\kotlin-stdlib') -Recurse -Filter 'kotlin-stdlib-*.jar' | Select-Object -First 1 -ExpandProperty FullName
if (-not $taskKt -or -not $taskJv -or -not $taskStdlib) { throw 'Run build-local.ps1 first.' }
$taskCp = "$($taskKt.Directory.Parent.Parent.Parent.FullName);$($taskJv.Directory.Parent.Parent.Parent.Parent.FullName);$taskStdlib"
$taskJdk = 'E:\Java\jdk-17\jdk-17.0.21.21-hotspot\bin'
$taskOutput = Join-Path $taskRoot 'build\csv-verification'
New-Item -ItemType Directory -Path $taskOutput -Force | Out-Null
& "$taskJdk\javac.exe" -encoding UTF-8 -cp $taskCp -d $taskOutput (Join-Path $PSScriptRoot 'ReplayCsv.java') (Join-Path $PSScriptRoot 'VerifyLiveReplay.java')
if ($LASTEXITCODE -ne 0) { throw 'Replay verifier compilation failed.' }
$taskFrozen = Join-Path (Split-Path -Parent $taskRoot) 'offline-counter\reports\2026-11-16-alternating-counter-v3'
& "$taskJdk\java.exe" '-Dfile.encoding=UTF-8' -cp "$taskCp;$taskOutput" VerifyLiveReplay $taskOutput $taskFrozen | Tee-Object -FilePath (Join-Path $taskOutput 'verification.txt')
if ($LASTEXITCODE -ne 0) { throw 'Replay verification failed.' }
