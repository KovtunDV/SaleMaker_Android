# SaleMaker для Android

Офлайн-приложение для учёта оборудования и работы с реестрами: приём реестров из `.xlsx`,
карточки оборудования с состоянием и ценой, поиск по серийному номеру / номеру по п/п,
сканер штрихкодов и текста, фотофиксация, сбор данных в таблицу и экспорт в CSV/Excel.

## Стек

- Kotlin 2.0.21, Jetpack Compose (BOM 2024.10.01), AGP 8.7.2, Gradle 8.9
- `compileSdk` / `targetSdk` 35, `minSdk` 26, пакет `ru.kovtun.salemaker`
- SQLite (`salemaker.db`), CameraX 1.4.0 + ML Kit (barcode / text / objects), SnakeYAML
- Приложение полностью офлайн: в манифесте нет `INTERNET` / `ACCESS_NETWORK_STATE`

## Сборка

```powershell
# подписанный release-APK (+ x86_64 для эмулятора)
.\build_and_sign.ps1
.\build_and_sign.ps1 -Abis x86_64
.\build_and_sign.ps1 -DebugBuild
```

Скрипт использует `keystore/release.jks` (alias `webhook`). Каталог `keystore/` в репозиторий
**не попадает** — храните ключ отдельно, иначе сборку на новой машине запустить не получится.

Юнит-тесты:

```powershell
cd SaleMaker
.\gradlew.bat testDebugUnitTest
```

## Репозиторий

Закрытый репозиторий: <https://github.com/KovtunDV/SaleMaker_Android>, ветка `main`.
Учётные данные сохранены в Windows Credential Manager, поэтому push работает без запроса пароля.

Каждое изменение фиксируется отдельным коммитом:

```powershell
.\commit.ps1 "Краткое описание изменения"
.\commit.ps1 -Message "Добавлен экспорт в Excel" -Body "Что именно изменилось и зачем."
```

Скрипт выполняет `git add -A`, создаёт коммит и отправляет его в `origin/main`
(`-NoPush` — только локальный коммит). В репозиторий не попадают `keystore/`,
`local.properties`, `build/`, `.gradle/` и `*.apk` — см. `.gitignore`.

## Документация

| Файл | Содержание |
|------|------------|
| [README_RESUME.md](README_RESUME.md) | Состояние проекта, архитектура, журнал изменений, что сделано и что осталось |
| [SETUP_WINDOWS.md](SETUP_WINDOWS.md) | Развёртывание окружения на Windows, эмулятор, проверка переноса |
| [ENVIRONMENT.md](ENVIRONMENT.md) | Пути, версии JDK/SDK/Gradle, переменные окружения |
| [START_HERE.txt](START_HERE.txt) | Краткая памятка «с чего начать» |
| [SaleMaker/docs/guide.md](SaleMaker/docs/guide.md) | Руководство пользователя: экраны, реестры, сканер, шаблоны, экспорт |

## Структура

```
SaleMaker/                     проект Gradle
  app/src/main/java/ru/kovtun/salemaker/
    MainActivity.kt            навигация, главный экран, рабочий экран поиска
    CardScreen.kt              карточка оборудования, шаблоны, состояние и цена
    ScannerScreen.kt           сканер штрихкодов/текста, зона и режимы
    PhotoCaptureScreen.kt      фотофиксация
    DataCaptureScreen.kt       сбор данных в таблицу, шаблоны, экспорт
    DataDraft.kt               модель таблицы сбора данных
    SearchMode.kt              переключатель «мягкий / жёсткий» поиск
    data/                      SQLite, импорт реестров, XLSX, экспорт, настройки
  app/src/test/                юнит-тесты (данные таблицы, конфиг)
build_and_sign.ps1             сборка и подпись APK
commit.ps1                     коммит изменений и push в GitHub
emulator_start.ps1             запуск эмулятора SaleMaker_API35
```

## Лицензия

Внутренний проект, права принадлежат владельцу репозитория.
