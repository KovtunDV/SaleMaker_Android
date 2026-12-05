# Перенос проекта на этот ПК — окружение, сборка, эмулятор

Дата настройки: 26.11.2026. Хост: Windows 11 Pro (build 26200), AMD Ryzen 5 2600X, 48 ГБ RAM,
MSI MS-7A38 (B450). Пользователь `DESKTOP-DFO6B5G\user` — **без прав администратора**.

Итог: **проект развёрнут, тестовая сборка проходит** (`BUILD SUCCESSFUL`), APK собран и подписан.
Эмулятор установлен и AVD создан, но **запустить его на этом ПК нельзя**: в прошивке выключена
аппаратная виртуализация (AMD-V/SVM). Подробности и решение — раздел 5.

---

## 1. Что установлено

| Компонент | Версия | Путь |
|---|---|---|
| JDK (Temurin) | 17.0.21.1+2 | `C:\Android\jdk-17.0.21.1+2` |
| Android SDK | — | `C:\Android\sdk` |
| ├─ cmdline-tools | 12.0 (`latest`) | `C:\Android\sdk\cmdline-tools\latest` |
| ├─ platform-tools (adb) | 37.0.3 | `C:\Android\sdk\platform-tools` |
| ├─ platforms;android-35 | rev 2 | `C:\Android\sdk\platforms\android-35` |
| ├─ build-tools | 34.0.0 | `C:\Android\sdk\build-tools\34.0.0` |
| ├─ emulator | 37.3.10 | `C:\Android\sdk\emulator` |
| ├─ system-images;android-35;google_apis;x86_64 | rev 9 | `C:\Android\sdk\system-images\android-35\google_apis\x86_64` |
| └─ extras;google;Android_Emulator_Hypervisor_Driver (AEHD) | — | `C:\Android\sdk\extras\google\Android_Emulator_Hypervisor_Driver` |
| Gradle | 8.9 | `C:\Android\gradle-8.9` (+ wrapper 8.9 в проекте) |
| Git | 2.55.0 (Credential Manager 2.9.1) | `C:\Program Files\Git` |
| GitHub CLI | 2.106.0 | `C:\Program Files\GitHub CLI` |
| AVD | `SaleMaker_API35` (Pixel 6, API 35, x86_64) | `%USERPROFILE%\.android\avd\SaleMaker_API35.avd` |

Все лицензии SDK приняты (`sdkmanager --licenses`).

## 2. Переменные окружения (уровень пользователя, постоянно)

```
JAVA_HOME        = C:\Android\jdk-17.0.21.1+2
ANDROID_HOME     = C:\Android\sdk
ANDROID_SDK_ROOT = C:\Android\sdk
GRADLE_HOME      = C:\Android\gradle-8.9
PATH += %JAVA_HOME%\bin; %ANDROID_HOME%\platform-tools; %ANDROID_HOME%\emulator;
        %ANDROID_HOME%\cmdline-tools\latest\bin; %ANDROID_HOME%\build-tools\34.0.0;
        %GRADLE_HOME%\bin
```

Уже открытые окна терминала не видят новые переменные — перезапустите их или выполните
`. $PROFILE` в новом окне PowerShell.

## 3. Сборка

```powershell
cd C:\Users\user\work\DSH\Android_SaleMaker

.\build_and_sign.ps1                         # универсальная сборка (arm64-v8a + armeabi-v7a) + подпись
.\build_and_sign.ps1 -Abis arm64-v8a         # только arm64 (~42 МБ, для мессенджеров)
.\build_and_sign.ps1 -Abis x86_64            # сборка под эмулятор x86_64
.\build_and_sign.ps1 -DebugBuild -Abis x86_64  # debug-вариант (подпись debug-ключом Gradle)
```

Скрипт сам находит JDK/SDK/Gradle (или берёт `gradlew.bat`), собирает, выравнивает `zipalign`,
подписывает ключом `keystore/release.jks` (v2+v3, **v1 выключен** — как в `ENVIRONMENT.md`),
проверяет `apksigner verify` и печатает SHA-256.

Прямой вызов Gradle (без подписи):

```powershell
cd SaleMaker
.\gradlew.bat assembleRelease            # app\build\outputs\apk\release\app-release-unsigned.apk
.\gradlew.bat assembleDebug -Pabis=x86_64
```

## 4. Результат тестовой сборки (проверка переноса)

| Проверка | Результат |
|---|---|
| `assembleRelease` с нуля (пустые кэши ~/.gradle, ~/.android) | **BUILD SUCCESSFUL in 5m 06s**, 49 задач |
| Повторная сборка после `clean` (кэши прогреты) | **BUILD SUCCESSFUL in 1m 59s**, 49 задач, SHA-256 APK совпал — сборка воспроизводима |
| Предупреждения компиляции | только 3 `deprecated` в `ScannerScreen.kt` / `PhotoCaptureScreen.kt` (не ошибки) |
| `apksigner verify` | OK; v1 = false, **v2 = true, v3 = true** |
| Сертификат | `CN=Webhook Buttons`, SHA-256 `34:95:CC:21:…:70:82` — совпадает с документом |
| `aapt2 dump badging` | `ru.kovtun.salemaker`, minSdk 26, targetSdk 35 — совпадает с `apk\SaleMakerAPK-1.21.0-arm64.apk`, собранным на старом ПК (проверялось на 1.21.0: versionCode 43, versionName 1.21.0) |
| Артефакт (актуальный) | `SaleMakerAPK-1.45.0.apk`, 56,73 МБ, versionCode 99, arm64-v8a + armeabi-v7a, SHA-256 `AE9C75E3122583FB610FE805BDA5C417897B4672AD3C37F8443F2A05671A1B17` |
| Сборка под эмулятор | `SaleMakerAPK-1.45.0-x86_64-emulator.apk`, 43,05 МБ, native-code `x86_64`, SHA-256 `DACC728980DC3842AE545FBD4A6401753F8F0EB6EDBA4F5F0B67BC8B0767B185` |
| JVM-тесты (таблица, конфиг, поиск, полнота, автостолбцы, приёмка пакета) | `gradlew testDebugUnitTest` — 176 тестов, 0 падений |

Вывод: перенос корректен, исходники компилируются, ключ подписи рабочий, артефакт эквивалентен
выпущенному ранее.

## 5. Эмулятор: работает (AEHD 2.2)

Изначально эмулятор не запускался (в BIOS был выключен SVM/AMD-V). Сейчас ускорение включено
и проверено:

```
emulator -accel-check -> accel: 0 · "AEHD (version 2.2) is installed and usable."
```

AVD `SaleMaker_API35` (Pixel 6, API 35, x86_64). Запуск и установка APK:

```powershell
cd C:\Users\user\work\DSH\Android_SaleMaker
.\emulator_start.ps1                    # поднимет AVD, поставит APK x86_64, запустит приложение
.\emulator_start.ps1 -NoWindow          # headless (для автоматических прогонов)
.\emulator_start.ps1 -Apk .\SaleMakerAPK-1.24.2-x86_64-emulator.apk
```

Ручной запуск headless:

```powershell
C:\Android\sdk\emulator\emulator.exe -avd SaleMaker_API35 -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect
adb wait-for-device
adb install -r .\SaleMakerAPK-1.24.2-x86_64-emulator.apk
adb shell am start -n ru.kovtun.salemaker/.MainActivity
```

> Для эмулятора нужен APK с ABI `x86_64` (arm-сборка установится, но упадёт на нативных
> библиотеках ML Kit). Такой APK собирается так: `.\build_and_sign.ps1 -Abis x86_64`.

### Что проверено на эмуляторе (сборка 1.24.3)

* установка и запуск, на главном экране отображается версия;
* «Сбор данных»: автоперенос строки по «Готово»/✓, нумерация снизу вверх, строка ввода = N+1;
* меню строки (тап по номеру): вставка пустой строки выше/ниже, изменение, удаление;
* настройки таблицы: смена числа столбцов применяется по «Готово», предупреждение о переносе,
  перенос значений без потерь (2 → 3 столбца);
* экспорт: CSV и Excel (.xlsx) сохраняются в рабочий каталог (проверено на `/sdcard/SaleMaker`),
  «Поделиться» открывает системный лист с файлом;
* сканер: выбранный режим (ТЕКСТ/ШТРИХКОД) сохраняется между открытиями, подсказки режима
  «по тапу» отображаются, цикл чтения не роняет приложение;
* **полный цикл на реальном комплекте** (`Spr/APK-kit_Мурманск.zip`, 4880 строк):
  импорт → новый реестр → поиск по серийнику `701790930950R` → карточка с данными справочника →
  вендор/модель/состояние/цена → шаблон чек-листа → **снимок тапом по кадру** → сохранение →
  пакет `Реестр_Мурманск_…zip` (XLSX + CSV + JSON + 4 фото) в рабочем каталоге.

Найдены и исправлены при прогоне:
1. не обновлялся заголовок таблицы после переименования;
2. `StackOverflowError` на вкладке «Настройки → Приложение» при любом переключении
   (рекурсивный вызов `put` внутри `apply`);
3. `checklist_start_column`, заданная буквой (`CA`), не разбиралась → срабатывал откат на 57,
   и данные чек-листа принтера писались в блок «ПК/Ноутбуки». Теперь `CA` → колонка 79,
   значения попадают в CB…CF, блок ПК остаётся пустым (проверено по собранному XLSX).

## 6. Что изменено в проекте

| Файл | Изменение |
|---|---|
| `SaleMaker/app/build.gradle.kts` | `abiFilters` можно переопределить из командной строки: `-Pabis=arm64-v8a` / `-Pabis=x86_64`. Без параметра поведение прежнее (обе arm-ABI). Правка `sed` из `ENVIRONMENT.md` больше не нужна. |
| `SaleMaker/gradlew`, `gradlew.bat`, `gradle/wrapper/*` | добавлен Gradle Wrapper 8.9 (сборка не зависит от установленного Gradle) |
| `SaleMaker/local.properties` | `sdk.dir=C:/Android/sdk` (файл локальный, в репозиторий не идёт) |
| `build_and_sign.ps1` | сборка + подпись + проверка под Windows (аналог `build_and_sign.sh`) |
| `emulator_start.ps1` | запуск эмулятора, ожидание загрузки, установка APK, старт приложения |
| `SETUP_WINDOWS.md` | этот файл |

Исходный код приложения (`app/src/…`) **не изменялся**.

## 7. Установка на реальное устройство

```powershell
adb devices
adb install -r .\SaleMakerAPK-1.21.0.apk
```

При первом запуске приложение попросит разрешение **камера** — без него не работают сканер и фото.
Проверка по чек-листу из `ENVIRONMENT.md` §9: импорт комплекта (ZIP) → поиск по серийнику →
сканер (штрихкод/текст) → фото с автокадром → сохранение записи → формирование пакета →
«Повторно отправить» в архиве.

## 8. Типовые проблемы на этом ПК

| Симптом | Решение |
|---|---|
| `JAVA_HOME is not set` в старом окне терминала | перезапустить терминал (переменные заданы на уровне пользователя) |
| `SDK location not found` | проверить `SaleMaker\local.properties` (`sdk.dir=C:/Android/sdk`) |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | APK подписан другим ключом — ставить с `adb install -r -d` или удалить старое приложение |
| Эмулятор не стартует | см. раздел 5 — включить SVM/VT-x в BIOS |
| Сборка «падает» по памяти | в `gradle.properties` уже `-Xmx3072m`; можно поднять до `-Xmx4096m` |

## 9. Git и GitHub

Проект версионируется в закрытом репозитории <https://github.com/KovtunDV/SaleMaker_Android>
(ветка `main`, владелец `KovtunDV`). Установлены Git 2.55.0 и GitHub CLI 2.106.0.

- Токен доступа лежит в **Windows Credential Manager** (`git config --global credential.helper manager`),
  поэтому `git push` работает без запроса пароля. Проверить/удалить: «Панель управления →
  Диспетчер учётных данных → Учётные данные Windows → `git:https://github.com`».
- Коммит после каждого изменения:

  ```powershell
  cd C:\Users\user\work\DSH\Android_SaleMaker
  .\commit.ps1 "Что изменено"
  ```

  Скрипт делает `git add -A`, коммит и `git push origin main`; при отсутствии изменений молчит.
  `-Body "подробности"` добавляет описание, `-NoPush` создаёт только локальный коммит.
  Если скрипт не запускается в новом окне — выполните его через
  `powershell -NoProfile -ExecutionPolicy Bypass -File .\commit.ps1 "…"`.
- В репозиторий **не попадают** `keystore/` (ключ подписи), `local.properties`, `build/`,
  `.gradle/` и `*.apk` — это задано в `.gitignore`.
- Клонирование на другой ПК: `git clone https://github.com/KovtunDV/SaleMaker_Android.git`,
  затем скопировать туда `keystore/release.jks` и `local.properties` вручную (их в репозитории нет,
  без них `build_and_sign.ps1` не подпишет APK, а Gradle не найдёт SDK).
- GitHub CLI уже авторизован (`gh auth status` → аккаунт `KovtunDV`): пригодится для работы с issues
  и просмотра состояния репозитория (`gh repo view KovtunDV/SaleMaker_Android`).
