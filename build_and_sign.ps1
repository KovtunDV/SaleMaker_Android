<#
.SYNOPSIS
    Сборка и подпись SaleMakerAPK под Windows (аналог build_and_sign.sh).

.DESCRIPTION
    Собирает APK, выравнивает zipalign, подписывает ключом keystore/release.jks
    (v2 + v3, v1 отключён намеренно), проверяет подпись apksigner verify
    и печатает SHA-256 готового файла.

.PARAMETER Version
    versionName для имени файла. По умолчанию берётся из app/build.gradle.kts.

.PARAMETER Abis
    Список ABI через запятую. По умолчанию — как в build.gradle.kts
    (arm64-v8a + armeabi-v7a, универсальная сборка).
    Примеры: "arm64-v8a" (для мессенджеров), "x86_64" (для эмулятора).

.PARAMETER DebugBuild
    Собрать debug-вариант (подписывается debug-ключом Gradle, не release-ключом).

.EXAMPLE
    .\build_and_sign.ps1
    .\build_and_sign.ps1 -Version 1.21.0 -Abis arm64-v8a
    .\build_and_sign.ps1 -DebugBuild -Abis x86_64
#>
[CmdletBinding()]
param(
    [string]$Version,
    [string]$Abis,
    [switch]$DebugBuild
)

$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
$ProjDir = Join-Path $Root 'SaleMaker'

# ---- окружение ----
function Resolve-Tool {
    param([string]$Explicit, [string]$EnvValue, [string[]]$Candidates, [string]$Name)
    if ($Explicit -and (Test-Path $Explicit)) { return $Explicit }
    foreach ($c in $Candidates) { if ($c -and (Test-Path $c)) { return $c } }
    throw "Не найден $Name. Задайте переменную окружения или параметр."
}

$Jdk = Resolve-Tool -EnvValue $env:JAVA_HOME -Candidates @($env:JAVA_HOME, 'C:\Android\jdk-17.0.21.1+2') -Name 'JDK 17'
$Sdk = Resolve-Tool -EnvValue $env:ANDROID_HOME -Candidates @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, 'C:\Android\sdk') -Name 'Android SDK'

$env:JAVA_HOME = $Jdk
$env:ANDROID_HOME = $Sdk
$env:ANDROID_SDK_ROOT = $Sdk
$env:Path = "$Jdk\bin;$Sdk\platform-tools;$Sdk\build-tools\34.0.0;$env:Path"

$GradleBat = @('C:\Android\gradle-8.9\bin\gradle.bat', (Join-Path $Root 'gradlew.bat')) |
    Where-Object { Test-Path $_ } | Select-Object -First 1
if (Test-Path (Join-Path $ProjDir 'gradlew.bat')) { $GradleBat = Join-Path $ProjDir 'gradlew.bat' }
if (-not $GradleBat) { throw 'Gradle не найден: нет gradlew.bat и C:\Android\gradle-8.9' }

$BT = Join-Path $Sdk 'build-tools\34.0.0'
foreach ($t in @('zipalign.exe', 'apksigner.bat')) {
    if (-not (Test-Path (Join-Path $BT $t))) { throw "Нет $t в $BT — установите build-tools;34.0.0" }
}

if (-not $Version) {
    $line = Select-String -Path (Join-Path $ProjDir 'app\build.gradle.kts') -Pattern 'versionName\s*=\s*"([^"]+)"' | Select-Object -First 1
    if ($line) { $Version = $line.Matches[0].Groups[1].Value } else { throw 'Не удалось определить versionName' }
}

$Task = if ($DebugBuild) { 'assembleDebug' } else { 'assembleRelease' }
$Variant = if ($DebugBuild) { 'debug' } else { 'release' }

# ---- сборка ----
Write-Host "== Сборка ($Task) ==" -ForegroundColor Cyan
$gradleArgs = @('-p', $ProjDir, $Task, '--console=plain')
if ($Abis) { $gradleArgs += "-Pabis=$Abis" }
& $GradleBat @gradleArgs
if ($LASTEXITCODE -ne 0) { throw "Сборка не удалась (exit $LASTEXITCODE)" }

$apkName = if ($DebugBuild) { 'app-debug.apk' } else { 'app-release-unsigned.apk' }
$built = Join-Path $ProjDir "app\build\outputs\apk\$Variant\$apkName"
if (-not (Test-Path $built)) { throw "Нет файла сборки: $built" }

$suffix = if ($DebugBuild) { '-debug' } elseif ($Abis) { "-$($Abis -replace ',', '-')" } else { '' }
$Out = Join-Path $Root "SaleMakerAPK-$Version$suffix.apk"

if ($DebugBuild) {
    # debug-сборка уже подписана debug-ключом Gradle
    Copy-Item $built $Out -Force
    & (Join-Path $BT 'apksigner.bat') verify $Out
    Write-Host "== Готово: $Out ==" -ForegroundColor Green
    Get-FileHash $Out -Algorithm SHA256 | Select-Object Hash
    return
}

# ---- подпись (v2 + v3, без v1: Samsung выдаёт «ошибку кэша») ----
Write-Host '== Подпись ==' -ForegroundColor Cyan
$aligned = Join-Path $env:TEMP "salemaker-aligned-$([guid]::NewGuid().ToString('N')).apk"
& (Join-Path $BT 'zipalign.exe') -f 4 $built $aligned
if ($LASTEXITCODE -ne 0) { throw 'zipalign не удался' }

$ks = Join-Path $Root 'keystore\release.jks'
& (Join-Path $BT 'apksigner.bat') sign `
    --ks $ks --ks-pass pass:webhook123 --key-pass pass:webhook123 `
    --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true `
    --out $Out $aligned
if ($LASTEXITCODE -ne 0) { Remove-Item $aligned -ErrorAction SilentlyContinue; throw 'apksigner sign не удался' }
Remove-Item $aligned -ErrorAction SilentlyContinue

& (Join-Path $BT 'apksigner.bat') verify --print-certs $Out
Write-Host "== Готово: $Out ==" -ForegroundColor Green
Write-Host ("Размер: {0:N2} МБ" -f ((Get-Item $Out).Length / 1MB))
Get-FileHash $Out -Algorithm SHA256 | Select-Object Hash
