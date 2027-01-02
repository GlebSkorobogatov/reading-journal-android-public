# F-15 · Минимальная версия Android для «Читательского дневника»

Локальный кандидат на проверку. Ветка `codex/f-15-android-14` от подтверждённого `15d9e23d4676a4f2f7001392f8f094e3307c4d71` (`codex/f-15-full-regression`). Изменение ограничено этим приложением и следует [SCOPE-07](../../PRD.md) и [ADR-02](../decisions/adr/ADR-02-platform-stack.md).

В приложении установлен `minSdk = 34` при `compileSdk = 37.1` и `targetSdk = 37`. Верхняя граница SDK установки не задана. Будущая полная матрица CI — API 34/35/36, с минимумами 91 JVM и 153 Compose на каждом API. Валидатор разрешает замену API 26 при сравнении с прежним base и требует сохранения остальных API и порогов. Правила подтверждены тестами CI-скриптов. Действующие проектные документы и их контрольные суммы синхронизированы.

Первый локальный lint выявил три ошибки `ObsoleteSdkInt` в `CoverFiles.kt` после повышения минимальной версии Android. Из декодера удалены недостижимый запасной путь API 26–27 и его прямая зависимость ExifInterface. Поддерживаемые устройства используют прежний ImageDecoder для предпросмотра, проверки и показа обложек. Проверки lint остались включены.

## Устройство и регрессия

Локально `adb devices -l` вернул пустой список. В окружении не было готового эмулятора, образа API 34 или `/dev/kvm`. Запуск через пользовательский Launcher и три сценария — **NOT RUN**.

| Сценарий | Известный результат на API 26 | API 34 |
|---|---|---|
| Поворот книги, полный текст вкладок и видимость прогресса | FAIL. Скрыта подпись прогресса после перехода в альбомную ориентацию | NOT RUN |
| Сохранение диапазона 5–12 после исправления даты на 15.11.2025 и возврат в библиотеку | FAIL. После сохранения поиск библиотеки не виден | NOT RUN |
| Добавление и правка диапазона с обновлением карты, включая валидацию и удаление | FAIL. На этапе валидации перевёрнутого диапазона не найден ожидаемый текст ошибки | NOT RUN |

Базовый запуск выполнил 267 тестов на API 26 и зафиксировал 7 failures, включая три выше. На базовом SHA job API 36 прошёл, job API 35 был отменён. Все эти результаты относятся к старому APK. Данные об устранении трёх указанных сбоев отсутствуют. [Журнал job API 26](https://github.com/GlebSkorobogatov/reading-journal-android-public/actions/runs/50220420598/job/154888256193) · [Прежний Full CI](https://github.com/GlebSkorobogatov/reading-journal-android-public/actions/runs/50220420598).

Новых обращений к устройствам, push, изменений PR/main/Ready/merge/release и запусков GitHub Actions в рамках этой работы не было. Схема Room, миграции и формат резервной копии сохранены. Full acceptance и приёмка владельцем открыты.

## Локальные проверки

APK и JVM-результаты получены из `e8a6be24dc64902df7686f493747e923257ee352`. Среда — Linux x86_64, JDK 17.0.21+9, Gradle Wrapper 9.9.2, Android SDK Platform 37.1 и Build Tools 36.0.0.

```sh
./gradlew :app:assembleDebug :app:lintDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest \
  --continue --max-workers=4 --console=plain
python3 .github/scripts/verify_test_results.py app/build/test-results/testDebugUnitTest --minimum 91
python3 -m unittest discover -s .github/scripts -p 'test_*.py' -v
python3 .github/scripts/verify_docs.py
git diff --check 15d9e23d4676a4f2f7001392f8f094e3307c4d71 HEAD
```

- Debug APK и AndroidTest APK собраны. Lint — **PASS**, отчёт `No issues found`. JVM — **186 PASS**, 0 failures/errors/skips по 28 XML-файлам. Тесты CI-скриптов — **20 PASS**. Локальный CI-план на сравнении с исходным SHA вернул API 34/35/36 и пороги 91/153 для обоих режимов.
- При компиляции AndroidTest остались предупреждения об устаревших тестовых API Compose и неиспользованных значениях. Build Tools упаковали `libandroidx.graphics.path.so` без удаления отладочных символов.
- Debug APK `ru.gleb.readingjournal`, версия `0.6.0-functional-integration` (16). `apkanalyzer manifest print` подтвердил `minSdkVersion=34`, `targetSdkVersion=37` и отсутствие `maxSdkVersion` у `uses-sdk`. `aapt2 dump badging` подтвердил Launcher Activity `ru.gleb.readingjournal.app.MainActivity`.
- SHA-256 debug APK — `18f1b84a3e429449ca6e38a9a55721f32ecac4e350d00d1d1f8b53146968db00`. SHA-256 debug-сертификата — `ca1a1ee0d129526bb585f56381faecefbbf028b72641746af99c80692dc209e8`. Приложение собрано локально для проверки. Установка и обновление на устройстве — NOT RUN.

## План отдельного запуска на GitHub Actions

После отдельного согласия опубликовать только временную ветку `codex/f-15-api34-probe` с одноразовым workflow в дочернем коммите кандидата. Событие `push` ограничить этой веткой и текущим владельцем публичного репозитория. Workflow выдать `contents: read`, отключить сохранение credentials в checkout и задать отдельную concurrency group. Checkout исходников закрепить по проверяемому SHA кандидата и сверить `git rev-parse HEAD`. Workflow не входит в ветку кандидата. [Правила триггеров GitHub Actions](https://docs.github.com/en/actions/concepts/workflows-and-actions/workflows).

В одном job `ubuntu-24.04` создать свежий KVM-эмулятор `default;x86_64` API 34 с профилем `pixel_2`. Взять закреплённые версии JDK 17.0.21+9, Android command-line tools и emulator build из действующего Full workflow. Оставить штатные анимации. Использовать только синтетические данные. Перед тестами подтвердить `adb shell getprop ro.build.version.sdk` = `34`, записать fingerprint и SHA кандидата. Собрать APK, проверить его SHA-256 и манифест, установить приложение и открыть его штатную Launcher Activity.

```sh
set -eu
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 34
adb shell getprop ro.build.fingerprint
./gradlew :app:assembleDebug
apk=app/build/outputs/apk/debug/app-debug.apk
sha256sum "$apk"
"$ANDROID_HOME/build-tools/36.0.0/aapt2" dump badging "$apk"
"$ANDROID_HOME/build-tools/36.0.0/aapt2" dump xmltree "$apk" --file AndroidManifest.xml
adb install "$apk"
adb shell am start -W -a android.intent.action.MAIN \
  -c android.intent.category.LAUNCHER \
  -n ru.gleb.readingjournal/.app.MainActivity
adb shell pidof ru.gleb.readingjournal

prefix=ru.gleb.readingjournal
rotation="$prefix.BookScreenTest#rotationAndFontScalesKeepTheBookAndTheFullTabLabels"
range="$prefix.PreviousPagesIntegrationTest#previousRangeRequiresExplicitSaveOnTheOfferedEditionAndAnExactDay"
map="$prefix.ReadingRecordFlowTest#mapAddEditAndDeleteUpdateTheSameHistoryWithConfirmation"
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class="$rotation,$range,$map"
python3 .github/scripts/verify_test_results.py \
  app/build/outputs/androidTest-results/connected/debug --minimum 3
```

Для старта через Launcher зафиксировать `Status: ok` и скриншот пустого экрана «Читаю сейчас». Для инструментальных тестов сверить три точные пары `classname/name` в XML, каждую ровно один раз, с нулём failed/errors/skipped. Фильтр применяется только к этому диагностическому запуску. [Передача аргументов Android test runner через Gradle](https://developer.android.com/reference/tools/gradle-api/9.5/com/android/build/api/dsl/BaseFlavor).

Сохранить JUnit XML, вывод проверок SDK/APK и минимальные диагностические артефакты, в том числе при FAIL. Отдельно указать результат каждого сценария и SHA проверенного commit. При неполном наборе кейсов или сбое среды зафиксировать BLOCKED/FAIL по факту. Диагностический запуск не создаёт Full acceptance, не затрагивает PR и оставляет полную матрицу на отдельно согласованный этап.

Android 17 и Galaxy A55 проверить отдельно позже, после согласия, на синтетической библиотеке. Сверить установку и запуск, затем повторить те же три действия через UI. Перед проверкой обновления сверить подпись и versionCode пары APK. Статус совместимости Android 17 / Galaxy A55 — NOT RUN.
