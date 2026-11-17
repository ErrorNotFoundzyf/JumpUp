param([Parameter(Mandatory = $true)][string]$CsvPath)
$ErrorActionPreference = 'Stop'
$taskRoot = Split-Path -Parent $PSScriptRoot
$taskCsv = (Resolve-Path -LiteralPath $CsvPath).Path
$taskClass = Get-ChildItem -LiteralPath (Join-Path $taskRoot 'app\build\intermediates\built_in_kotlinc\debug') -Recurse -Filter JumpCounter.class | Select-Object -First 1
if (-not $taskClass) { throw 'Build the app first so replay uses the actual compiled counter.' }
$taskClasses = $taskClass.Directory.Parent.Parent.Parent.FullName
$taskJavaClass = Get-ChildItem -LiteralPath (Join-Path $taskRoot 'app\build\intermediates\javac\debug') -Recurse -Filter AlternatingJumpCounterV3.class | Select-Object -First 1
if (-not $taskJavaClass) { throw 'New counter not found; build version 0.2.0 or later first.' }
$taskJavaClasses = $taskJavaClass.Directory.Parent.Parent.Parent.Parent.FullName
$taskStdlib = Get-ChildItem -LiteralPath (Join-Path $taskRoot '.gradle-user-home\caches\modules-2\files-2.1\org.jetbrains.kotlin\kotlin-stdlib') -Recurse -Filter 'kotlin-stdlib-*.jar' | Select-Object -First 1 -ExpandProperty FullName
if (-not $taskStdlib) { throw 'Kotlin runtime not found; build using build-local.ps1 first.' }
$taskJava = 'E:\Java\jdk-17\jdk-17.0.21.21-hotspot\bin\java.exe'
if (-not (Test-Path -LiteralPath $taskJava)) { $taskJava = (Get-Command java).Source }
& $taskJava '-Dfile.encoding=UTF-8' --class-path "$taskClasses;$taskJavaClasses;$taskStdlib" (Join-Path $PSScriptRoot 'ReplayCsv.java') $taskCsv
if ($LASTEXITCODE -ne 0) { throw "CSV replay failed: $LASTEXITCODE" }
