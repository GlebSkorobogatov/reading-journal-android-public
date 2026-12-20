# Читательский дневник

Личное офлайн Android-приложение Kotlin/Jetpack Compose, дневник, не встроенная читалка. Принцип REV-01: **Читай в своём темпе. Записывай прочитанное, а не измеряй процесс чтения.** Таймер/продолжительность/скорость запрещены, точные календарные даты сохраняются.

Рабочий публичный репозиторий: [reading-journal-android-public](https://github.com/GlebSkorobogatov/reading-journal-android-public).

**Release 1.0.0 для личной установки.** Обычный запуск открывает дневник на устройстве. В новой базе нет примеров. Тестовые сценарии запускаются отдельно. Восстановление Markdown полностью заменяет библиотеку и не возвращает обложки. Экспорт проверяет пределы импорта до выбора места сохранения. Файл прежних версий сверх этих пределов может не открыться. [Проверки, ограничения и чек-лист Galaxy A55](docs/acceptance/F-15.md). Ручная приёмка отложена. FUNCTIONAL-READY не подтверждён.

## История этапов

**Проверенное состояние 23 ноября 2026 г.:** UI-01 принят и объединён, [исторический отчёт](docs/acceptance/UI-01.md)/A55 сохранены. REV-01 принят 14 ноября, PR №3 объединён; его merge-коммит `1073e501cd6b2e835404ce6bd89f5bbd6685d547` сохранён в истории. FIX-01 принят владельцем и объединён через PR №6. Принятый main после FIX-01 — `5ea3f797f42ee1576655871756b7adf33c62c734`.

[PR №2](https://github.com/GlebSkorobogatov/reading-journal-android-public/pull/2), codex/ui-02-home-screen, e7be6c1a6ffeeb777715624a6e758d9f2387fed0, открыт/не принят/не объединён. [PR №4](https://github.com/GlebSkorobogatov/reading-journal-android-public/pull/4), codex/ui-02-home-page-based, 8a5b2e0f36fcaf8f5fddd966fe76afb9834179d4, открыт/Ready/не принят/не объединён, Quick 43672349727 и Full 43672521857 PASS; READY FOR MANUAL ACCEPTANCE, A55 NOT RUN. Это источник компонентов прежней структуры, не окончательный эталон. Оба PR/ветки/история/описания/статусы сохраняются без изменения.

**REV-02 — ACCEPTED / MERGED.** Принятая база UI-02 — `52bf62914dcdddd95cc60aaf3a2369efaff9d3fd`. [Реестр решений](docs/decisions/REV-02-ui-navigation.md) и [история приёмки](docs/acceptance/REV-02.md).

**UI-02 — ACCEPTED / MERGED.** Владелец окончательно принял «Читаю сейчас» и компактный обзор «Статистика» 27 ноября 2026 г.: Samsung Galaxy A55, 14/14 PASS, замечаний нет. Принятая сборка `0.2.0-rev02`, Head `63fea51ff8f5f8e32ba3b1dfc1fca0165ccca57e`, SHA-256 APK `c2d2732c4eb81f6d47f63d595a95ddfb90a4333920b50dcb2d5d7f921572abb6`. [Отчёт](docs/acceptance/UI-02.md). [PR №7](https://github.com/GlebSkorobogatov/reading-journal-android-public/pull/7) объединён, main `56341fbcb97f932b7c53e7e6982b9934453fb19a`.

**UI-02.1 — ACCEPTED / MERGED.** Galaxy A55 — 4/4 PASS, Full CI — 207/207 PASS, Quick после принятого merge `5812d6897ed828a2f484b5068111c9669ed856a9` — PASS. [Приёмка PR №8](docs/acceptance/UI-02.1.md).

**UI-03 — ACCEPTED / MERGED.** Galaxy A55 9/9 и Full CI 295/295 PASS, main `fc2c5c94894234d4dd02f1dedcb08e0c4870e058`. Демонстрационная библиотека. Использует локальные синтетические книги. В debug-сборке набор можно сменить через «Настройки → Наборы демонстрации». Сортировка, представление и порядок синтетических книг запоминаются локально. [Решения](docs/decisions/UI-03-library.md) · [Отчёт и сценарий Galaxy A55](docs/acceptance/UI-03.md).

**UI-04 и REV-03 — ACCEPTED / MERGED** через [PR №10](https://github.com/GlebSkorobogatov/reading-journal-android-public/pull/10). База UI-05 `921a7e5dbee38cb5257202f46496ca73e5f91d2f`. [Quick CI на main](https://github.com/GlebSkorobogatov/reading-journal-android-public/actions/runs/49104730012) — PASS. Открывается из «Читаю сейчас» и библиотеки. Вкладки «Чтение», «Статистика», «Записи» используют демонстрационные данные. Рубеж в шапке, подтверждённые страницы и техническая опора имеют разные назначения. [Решения UI-04](docs/decisions/UI-04-book-details.md) · [REV-03](docs/decisions/REV-03-book-progress.md) · [Чек-лист Galaxy A55](docs/acceptance/UI-04.md)

**UI-05 — формы и информация о книге, ожидает приёмки.** В библиотеке откройте «Добавить книгу» либо перейдите из карточки через информацию к карандашу. Для мастера уменьшите объём «Атласа» Миры Севриной с 500 до 400. Данные и изменения синтетические и существуют в памяти. [UI05-D01–D25](docs/decisions/UI-05-book-forms.md) · [ADR-17](docs/decisions/adr/ADR-17-book-forms.md) · [Проверки и чек-лист Galaxy A55](docs/acceptance/UI-05.md)

## Документация и границы

[AGENTS](AGENTS.md), [PRD2.1](PRD.md), [ARCHITECTURE2.1](ARCHITECTURE.md), [UI_DESIGN_SPEC2.1](UI_DESIGN_SPEC.md), [IMPLEMENTATION_PLAN2.1](IMPLEMENTATION_PLAN.md), [TEST_PLAN2.1](TEST_PLAN.md), [полный индекс](docs/README.md), [спецификация v3.1](docs/decisions/Читательский_дневник_спецификация_v3.1.md). Принятая v3.0 сохранена как историческая редакция до решения владельца; REV-01/У1–У8/А2/А3/А4/TZ-01 сохраняются вне явно изменённого UI. Внутри книги прежние Чтение / Статистика / Записи. Все функции страниц/XP/истории/аналитики/библиотеки/копии сохраняются.

Нет аккаунтов/сервера/синхронизации/телеметрии/интернет-каталога. Не коммитить личную библиотеку, реальные заметки/обложки/копии/БД/ключи. Тёплая светлая/графитовая тёмная/системная темы, офлайн Lora/Manrope и точные токены UI-01 сохраняются, кроме прямо названных REV-02 элементов представления.

## Сборка

Для установки «Читательского дневника» требуется Android 14 (API 34) или новее. Верхний SDK установки не задан. [Решение о совместимости](docs/decisions/adr/ADR-02-platform-stack.md).

Один модуль `:app`, JDK 17.0.21+9, Gradle Wrapper 9.9.2, AGP 9.5.3, Kotlin/compiler 2.5.0, Compose BOM 2026.12.00, Lifecycle 2.11.1. SDK platform 37.1, Build Tools 36.0.0, platform-tools. minSdk 34, compileSdk 37.1, targetSdk 37. Обновление AGP до 9.5.3 для UI-02 описано в [отчёте UI-02](docs/acceptance/UI-02.md). Четыре версии и необходимое, отдельно разрешённое владельцем повышение compileSdk — технический [FIX-01](docs/acceptance/FIX-01.md), без изменения интерфейсного кода; исходный стек UI-01 и его ограничения — [ADR-10](docs/decisions/adr/ADR-10-ui01-toolchain-and-shell.md). Установить SDK штатными инструментами Android, указать его локально через `ANDROID_HOME` или некоммитимый `local.properties`.

```sh
./gradlew :app:assembleDebug :app:lintDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest
python3 .github/scripts/verify_test_results.py app/build/test-results/testDebugUnitTest --minimum 91
python3 .github/scripts/verify_docs.py
python3 -m unittest discover -s .github/scripts -p 'test_*.py' -v
git diff --check
```

Локально instrumentation suite запускается на изолированном эмуляторе с синтетическими данными.

```sh
./gradlew :app:connectedDebugAndroidTest -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true
python3 .github/scripts/verify_test_results.py app/build/outputs/androidTest-results/connected/debug --minimum 268
```

Файл debug APK — `app/build/outputs/apk/debug/app-debug.apk`. applicationId `ru.gleb.readingjournal`, versionName **1.0.0**, versionCode **17**. История принятых сборок хранится в отчётах этапов. Для Windows использовать `gradlew.bat` и Python 3.12+. Debug и release открывают локальную библиотеку. Инструментальные тесты используют отдельный APK и требуют изолированного профиля без данных.

`./gradlew :app:assembleRelease` создаёт `app/build/outputs/apk/release/app-release-unsigned.apk`. Владелец подписывает APK локально. Для обновления сначала сверить сертификат подписи и версию установленного приложения. При несовпадении сертификатов сохранить установленное приложение и его данные.

## CI и приёмка

[Правила CI](docs/CI.md) описывают Quick, Full Android, API 34/35/36, XML validator и Full acceptance. Действующие минимумы F-15 — 91 JVM и 268 инструментальных тестов на каждом API. API 34 выполняет весь набор. API 35 и API 36 выполняют его двумя непересекающимися группами на каждом API по эталонному JUnit API 34 из той же попытки Full. [SHA256SUMS.txt](docs/SHA256SUMS.txt) соответствует этой редакции документов.

Ручная приёмка UI-05 выполняется владельцем на Samsung Galaxy A55. Исторические результаты сохранены в отчётах [UI-01](docs/acceptance/UI-01.md), [A55](docs/acceptance/UI-01-GALAXY-A55.md) и [REV-01](docs/acceptance/REV-01.md).
