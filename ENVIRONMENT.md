# Требования к окружению и сборке

## 1. Минимальный набор

| Компонент | Версия | Примечание |
|---|---|---|
| JDK | **17** (Temurin/OpenJDK) | `sourceCompatibility = 17`, Kotlin jvmTarget 17 |
| Android SDK Platform | **35** | `compileSdk = 35`, `targetSdk = 35` |
| Android SDK Build-Tools | **34.0.0** | `zipalign`, `apksigner`, `aapt2` |
| Android SDK Platform-Tools | любая свежая | `adb` для установки |
| Gradle | **8.9** | AGP 8.7.2 требует Gradle ≥ 8.9 (на 8.7 сборка падает) |
| AGP | 8.7.2 | задан в `build.gradle.kts` |
| Kotlin | 2.0.21 + compose plugin | задан там же |

ОС: Linux / macOS / Windows 10–11. Интернет нужен **только** при первой сборке (скачивание зависимостей
и Gradle), приложение в работе сети не использует.

## 2. Переменные окружения

**Linux/macOS:**
```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_SDK_ROOT=$ANDROID_HOME
export PATH=$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH
```

**Windows (PowerShell):**
```powershell
$env:JAVA_HOME="C:\Java\jdk-17"
$env:ANDROID_HOME="C:\Android\sdk"
$env:ANDROID_SDK_ROOT=$env:ANDROID_HOME
$env:Path="$env:JAVA_HOME\bin;$env:ANDROID_HOME\platform-tools;$env:Path"
```

Проверка:
```bash
java -version          # 17.x
sdkmanager --list_installed | grep -E "platforms;android-35|build-tools;34.0.0"
```

## 3. Установка SDK (если его нет)

```bash
mkdir -p "$ANDROID_HOME/cmdline-tools" && cd "$ANDROID_HOME/cmdline-tools"
# скачать commandlinetools-linux-*.zip с developer.android.com, распаковать как "latest"
yes | sdkmanager --licenses
sdkmanager "platform-tools" "platforms;android-35" "build-tools;34.0.0"
```

## 4. Сборка

В каталоге `SaleMaker/`:

```bash
# отладочная проверка компиляции
gradle assembleDebug --no-daemon

# релизная сборка (unsigned)
gradle assembleRelease --no-daemon
# результат: app/build/outputs/apk/release/app-release-unsigned.apk
```

Если Gradle нет глобально — скачать дистрибутив и вызвать напрямую:
```bash
curl -L -o g89.zip https://services.gradle.org/distributions/gradle-8.9-bin.zip
unzip -q g89.zip && ./gradle-8.9/bin/gradle assembleRelease --no-daemon
```

## 5. Подпись (обязательно v2 + v3)

Ключ лежит в `keystore/release.jks` (PKCS12), алиас **webhook**, пароли keystore и ключа — `webhook123`.
Сертификат SHA-256: `34:95:CC:21:D9:C3:A3:B1:1B:FD:AD:6C:CD:36:1B:29:F1:E8:9D:6E:62:EC:DB:4C:E4:85:06:49:20:C3:70:82`.

```bash
BT="$ANDROID_HOME/build-tools/34.0.0"
"$BT/zipalign" -f 4 app/build/outputs/apk/release/app-release-unsigned.apk aligned.apk
"$BT/apksigner" sign \
  --ks keystore/release.jks --ks-pass pass:webhook123 --key-pass pass:webhook123 \
  --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
  --out SaleMakerAPK-<version>.apk aligned.apk
"$BT/apksigner" verify SaleMakerAPK-<version>.apk
sha256sum SaleMakerAPK-<version>.apk
```

> **Важно:** v1 выключен намеренно (Samsung выдаёт «ошибку кэша» при установке APK с v1-подписью).
> Ключ менять нельзя — иначе обновление не встанет поверх установленного приложения.

Готовый скрипт: `build_and_sign.sh <versionName>` (см. ниже) — собирает, подписывает, печатает SHA-256.

## 6. Две сборки (варианты ABI)

По умолчанию в `app/build.gradle.kts`:
```kotlin
ndk { abiFilters += abisOverride ?: listOf("arm64-v8a", "armeabi-v7a") }
```
Это универсальный APK (~56 МБ: ML Kit-модели + две ABI).

Список ABI переопределяется параметром Gradle `-Pabis` — править файл не нужно:
```bash
./gradlew assembleRelease -Pabis=arm64-v8a           # ~40 МБ, для мессенджеров (лимит 50 МБ)
./gradlew assembleRelease -Pabis=x86_64              # сборка под эмулятор x86_64
./gradlew assembleRelease -Pabis=arm64-v8a,x86_64    # произвольная комбинация
```
Без `-Pabis` собираются обе arm-ABI, как раньше.

Под Windows то же самое делает `build_and_sign.ps1 -Abis arm64-v8a` (см. `SETUP_WINDOWS.md`).

## 7. Установка на устройство

```bash
adb install -r SaleMakerAPK-<version>.apk
# либо скопировать APK на телефон и открыть (разрешить установку из неизвестных источников)
```

При первом запуске приложение запросит разрешение **камера** — без него не работают сканер и съёмка.

## 8. Типовые проблемы сборки

| Симптом | Причина / решение |
|---|---|
| `Minimum supported Gradle version is 8.9` | используется Gradle 8.7 — взять 8.9 |
| `SDK location not found` | не задан `ANDROID_HOME` или нет `platforms;android-35` |
| `Gradle build daemon disappeared unexpectedly` | не хватило памяти; закрыть другие сборки, оставить `org.gradle.jvmargs=-Xmx3072m`, повторить |
| Долгая первая сборка | скачиваются зависимости Compose/CameraX/ML Kit, нужен интернет |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | APK подписан другим ключом — использовать `keystore/release.jks` |
| Приложение «не видит сеть» | так и должно быть: `INTERNET` удалён из манифеста намеренно |

## 9. Проверка после сборки

1. `apksigner verify` — без ошибок.
2. Установить, импортировать комплект (ZIP) — должен пройти разбор справочника.
3. Проверить: поиск по серийнику, сканирование штрихкода и текста, фото с автокадром,
   сохранение записи, формирование пакета, «Повторно отправить» в архиве.

## 10. Windows-ПК (текущее окружение)

Развёрнутое окружение, точные пути, результаты тестовой сборки и скрипты
(`build_and_sign.ps1`, `emulator_start.ps1`) описаны в **`SETUP_WINDOWS.md`**.

Коротко:
* JDK 17, SDK 35, build-tools 34.0.0, Gradle 8.9 — в `C:\Android\…`;
  `JAVA_HOME`/`ANDROID_HOME`/`ANDROID_SDK_ROOT`/`GRADLE_HOME` заданы на уровне пользователя.
* Сборка: `.\build_and_sign.ps1` (универсальная), `-Abis arm64-v8a`, `-Abis x86_64`, `-DebugBuild`.
* Эмулятор Android установлен (AVD `SaleMaker_API35`), но **требует включённой в BIOS
  аппаратной виртуализации** (SVM/AMD-V или VT-x) — на этом ПК она выключена, поэтому эмулятор
  не запускается; инструкция по включению — в `SETUP_WINDOWS.md`, раздел 5.
