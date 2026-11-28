<#
.SYNOPSIS
    Запуск эмулятора Android (AVD SaleMaker_API35) и установка APK SaleMaker.

.DESCRIPTION
    Проверяет аппаратное ускорение CPU, поднимает эмулятор, ждёт полной загрузки
    Android, при необходимости ставит APK и запускает приложение.

    ВАЖНО: эмулятор x86_64 требует аппаратного ускорения (AMD-V/SVM или VT-x,
    включённых в BIOS, + драйвер AEHD или Windows Hypervisor Platform).
    Без него Android-эмулятор не запускается ни в каком режиме.

.PARAMETER Avd
    Имя AVD. По умолчанию SaleMaker_API35.

.PARAMETER Apk
    Путь к APK для установки. Если не указан — берётся самый свежий
    SaleMakerAPK-*.apk в корне проекта (или app\build\outputs\apk\debug).

.PARAMETER NoWindow
    Запустить эмулятор без окна (headless, для автоматических прогонов).

.PARAMETER NoInstall
    Только запустить эмулятор, ничего не устанавливать.

.EXAMPLE
    .\emulator_start.ps1
    .\emulator_start.ps1 -Apk .\SaleMakerAPK-1.21.0-debug-x86_64.apk
#>
[CmdletBinding()]
param(
    [string]$Avd = 'SaleMaker_API35',
    [string]$Apk,
    [switch]$NoWindow,
    [switch]$NoInstall
)

$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
$Sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { 'C:\Android\sdk' }
$env:ANDROID_HOME = $Sdk
$env:ANDROID_SDK_ROOT = $Sdk
$env:Path = "$Sdk\platform-tools;$Sdk\emulator;$env:Path"

$Emulator = Join-Path $Sdk 'emulator\emulator.exe'
$Adb = Join-Path $Sdk 'platform-tools\adb.exe'
if (-not (Test-Path $Emulator)) { throw "Эмулятор не найден: $Emulator" }

# ---- 1. проверка ускорения ----
Write-Host '== Проверка аппаратного ускорения ==' -ForegroundColor Cyan
$accel = & $Emulator -accel-check 2>&1
$accelText = ($accel -join "`n")
Write-Host $accelText
$accelOk = ($LASTEXITCODE -eq 0) -or ($accelText -match 'is installed and usable')
if (-not $accelOk) {
    Write-Host @'

Эмулятор не может стартовать: нет аппаратного ускорения CPU.

Что нужно сделать (один раз, требуется администратор + перезагрузка):
  1) В BIOS/UEFI включить AMD-V (у MSI: Advanced -> CPU Features -> SVM Mode = Enabled)
     либо Intel VT-x на платах Intel. Сохранить и выйти.
  2) Установить драйвер AEHD от имени администратора:
       C:\Android\sdk\extras\google\Android_Emulator_Hypervisor_Driver\silent_install.bat
     (или включить компонент Windows "Платформа гипервизора Windows" и перезагрузиться)
  3) Проверить:  emulator -accel-check   -> должно быть "accel: 0"
  4) Повторить запуск:  .\emulator_start.ps1

Проверка состояния виртуализации:  systeminfo | findstr /I "Virtualization"
'@ -ForegroundColor Yellow
    exit 2
}
Write-Host 'OK: ускорение доступно' -ForegroundColor Green

# ---- 2. запуск эмулятора ----
Write-Host "== Запуск AVD '$Avd' ==" -ForegroundColor Cyan
$emuArgs = @('-avd', $Avd, '-no-snapshot-save', '-no-boot-anim')
if ($NoWindow) { $emuArgs += @('-no-window', '-gpu', 'swiftshader_indirect') }
$emuProc = Start-Process -FilePath $Emulator -ArgumentList $emuArgs -PassThru

# ---- 3. ожидание загрузки ----
Write-Host '== Ожидание загрузки Android (до 10 минут) ==' -ForegroundColor Cyan
& $Adb wait-for-device | Out-Null
$deadline = (Get-Date).AddMinutes(10)
$booted = $false
while ((Get-Date) -lt $deadline) {
    $done = (& $Adb shell getprop sys.boot_completed 2>$null) -join ''
    if ($done.Trim() -eq '1') { $booted = $true; break }
    Start-Sleep -Seconds 5
    if ($emuProc.HasExited) { throw "Эмулятор завершился с кодом $($emuProc.ExitCode). Лог: $env:USERPROFILE\.android\avd\$Avd.avd\*.log" }
}
if (-not $booted) { throw 'Android не загрузился за 10 минут' }
Write-Host 'OK: Android загружен' -ForegroundColor Green

if ($NoInstall) { return }

# ---- 4. выбор APK ----
if (-not $Apk) {
    $candidates = @()
    # 1) специальная сборка под эмулятор (x86_64), 2) свежий debug, 3) любой свежий релиз
    $emuSpecific = Get-ChildItem $Root -Filter 'SaleMakerAPK-*emulator*.apk' -ErrorAction SilentlyContinue
    if ($emuSpecific) {
        $Apk = ($emuSpecific | Sort-Object LastWriteTime -Descending | Select-Object -First 1).FullName
    } else {
        $dbg = Join-Path $Root 'SaleMaker\app\build\outputs\apk\debug\app-debug.apk'
        if (Test-Path $dbg) { $candidates += Get-Item $dbg }
        $candidates += Get-ChildItem $Root -Filter 'SaleMakerAPK-*.apk' -ErrorAction SilentlyContinue
        if (-not $candidates) { throw 'Не найден APK. Соберите: .\build_and_sign.ps1 -DebugBuild -Abis x86_64' }
        $Apk = ($candidates | Sort-Object LastWriteTime -Descending | Select-Object -First 1).FullName
    }
}
Write-Host "== Установка $Apk ==" -ForegroundColor Cyan
& $Adb install -r -g $Apk
if ($LASTEXITCODE -ne 0) { throw "adb install не удался (проверьте ABI APK: для эмулятора нужен x86_64)" }

Write-Host '== Запуск приложения ==' -ForegroundColor Cyan
& $Adb shell am start -n ru.kovtun.salemaker/.MainActivity
& $Adb shell pm list packages | Select-String 'salemaker'
Write-Host 'Готово. Полезное: adb logcat -s AndroidRuntime; adb exec-out screencap -p > screen.png' -ForegroundColor Green
