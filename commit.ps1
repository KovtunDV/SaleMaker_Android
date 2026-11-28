#Requires -Version 5.1
<#
.SYNOPSIS
    Фиксирует изменения проекта и отправляет их в GitHub (KovtunDV/SaleMaker_Android).

.DESCRIPTION
    Добавляет все изменения в индекс, создаёт коммит с указанным сообщением и
    отправляет ветку main в origin. Если изменений нет — ничего не делает.
    Уважает .gitignore: keystore/, local.properties, build/, *.apk в репозиторий
    не попадают.

.PARAMETER Message
    Заголовок коммита (одна строка, до 72 символов).

.PARAMETER Body
    Необязательное описание изменений (тело коммита).

.PARAMETER NoPush
    Создать коммит, но не отправлять его на GitHub.

.EXAMPLE
    .\commit.ps1 "Скрыта панель инструментов в сборке данных"

.EXAMPLE
    .\commit.ps1 -Message "Добавлен экспорт в Excel" -Body "Экспорт пишет лист, шапку и формат ячеек."
#>
param(
    [Parameter(Mandatory = $true, Position = 0)][string]$Message,
    [string]$Body = '',
    [switch]$NoPush
)

# stderr от git — не ошибка: код возврата проверяем отдельно.
$ErrorActionPreference = 'Continue'

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root

function Invoke-Git {
    param([Parameter(ValueFromRemainingArguments = $true)][string[]]$GitArgs)
    $out = & git @GitArgs 2>&1
    $code = $LASTEXITCODE
    if ($out) { $out | ForEach-Object { Write-Host $_ } }
    return $code
}

# gh нужен только для отладки API; для push достаточно Credential Manager.
$ghDir = 'C:\Program Files\GitHub CLI'
if ((Test-Path (Join-Path $ghDir 'gh.exe')) -and ($env:Path -notlike "*$ghDir*")) {
    $env:Path = "$ghDir;$env:Path"
}

Invoke-Git add -A | Out-Null

Invoke-Git diff --cached --quiet | Out-Null
if ($LASTEXITCODE -eq 0) {
    Write-Host 'Изменений нет — коммит не создавался.' -ForegroundColor DarkGray
    return
}

$changed = @(& git diff --cached --name-only).Count
$date = (Get-Date).ToString('yyyy-MM-dd HH:mm')

$commitArgs = @('commit', '-m', $Message)
if ([string]::IsNullOrWhiteSpace($Body)) {
    $commitArgs += @('-m', "Дата: $date")
} else {
    $commitArgs += @('-m', $Body, '-m', "Дата: $date")
}

$code = Invoke-Git @commitArgs
if ($code -ne 0) { throw "Не удалось создать коммит (код $code)." }

if (-not $NoPush) {
    $code = Invoke-Git push origin main
    if ($code -ne 0) { throw "Коммит создан, но push не удался (код $code)." }
    Write-Host "Отправлено в origin/main: файлов изменено — $changed." -ForegroundColor Green
} else {
    Write-Host "Коммит создан локально ($changed файлов), push пропущен (-NoPush)." -ForegroundColor Yellow
}

Invoke-Git --no-pager log --oneline -3 | Out-Null
