param([int]$ProxyPort = 0)
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    $taskJdk = 'E:\Java\jdk-17\jdk-17.0.21.21-hotspot'
    if (Test-Path -LiteralPath "$taskJdk\bin\java.exe") { $env:JAVA_HOME = $taskJdk }
    $taskGradle = Get-ChildItem -LiteralPath 'E:\AndroidGradleCache\wrapper\dists\gradle-9.4.1-bin' -Recurse -Filter gradle.bat -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty FullName
    if (-not $taskGradle) { $taskGradle = Join-Path $PSScriptRoot 'gradlew.bat' }
    if (Test-Path -LiteralPath 'E:\AndroidGradleCache\caches\modules-2') { $env:GRADLE_RO_DEP_CACHE = 'E:\AndroidGradleCache\caches' }
    $taskArgs = @('-g', (Join-Path $PSScriptRoot '.gradle-user-home'), '--console=plain')
    if ($ProxyPort -gt 0) {
        $taskArgs += @('-Dhttps.proxyHost=127.0.0.1', "-Dhttps.proxyPort=$ProxyPort", '-Dhttp.proxyHost=127.0.0.1', "-Dhttp.proxyPort=$ProxyPort")
    }
    & $taskGradle @taskArgs :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
    if ($LASTEXITCODE -ne 0) { throw "Gradle failed: $LASTEXITCODE" }
    Write-Output 'APK: app\build\outputs\apk\debug\app-debug.apk'
} finally { Pop-Location }
