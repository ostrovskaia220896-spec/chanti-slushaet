# Чанти слушает — 1.0.0-rc2

Android-приложение с двумя независимыми потоками:
- **Музыкальный дневник:** Android MediaSession, доступные события play/pause/skip и рейтинги/лайки, метаданные поддерживаемых видеоплееров.
- **Миры Магира:** фоновая запись AAC/M4A фрагментами по пять минут и локальная расшифровка Whisper Small.

## Стабильный идентификатор
- Permanent signed application ID: `ru.chanti.slushaet.release`.
- Existing debug builds keep `ru.chanti.slushaet`; release label: «Чанти слушает 1.0».
- Version code: `101`; version name: `1.0.0-rc2`.
- The new release installs beside the existing debug app. This deliberate one-time migration allows the user to verify all audio and timestamps without uninstalling the old app. All future signed releases must keep this same application ID and signing certificate.
- Earlier experimental packages .v06/.v07/.v08 remain separate. Export ZIP/TXT first.

## Сохранность сессий
- Каждая запись получает уникальную папку; совпадение временной метки не перезаписывает предыдущую.
- Текущий аудиофрагмент пишется в `.m4a.pending` и переименовывается в `.m4a` только после успешного завершения MediaRecorder.
- Незавершённый файл сохраняется для диагностики и ZIP-резерва, но не передаётся Whisper как готовое аудио.
- Выбранная сессия, активная запись и задача Whisper — независимые состояния.
- Whisper работает одним процессом за раз; другие задачи стоят в сохраняемой очереди. Готовые части являются checkpoint и не обрабатываются повторно.
- Сводный TXT заменяется через временный файл и резервную копию. При старте восстанавливаются backup-файлы.
- ZIP/TXT экспортируются из выбранной сессии. Импорт принимает только известные плоские имена файлов и ограничивает число/размер файлов.

## Сборка и подпись
GitHub Actions runs unit tests and builds debug APKs. Only the release branch builds the signed release, when repository secret `CHANTI_SIGNING_BUNDLE` is present. The secret is a private JSON bundle (PKCS12 keystore encoded in base64, storePassword, keyAlias, keyPassword). Never commit, print, upload, or share the bundle. Keep an offline backup. The signing script checks the public certificate fingerprint before building and verifies the APK signature afterwards. If the secret is absent, the workflow generates only a debug artifact.

## Перенос
1. В текущем приложении экспортировать ZIP **после завершения Whisper**, включая 48 M4A, 48 Whisper TXT, 48 Whisper JSON и общий TXT; проверить состав архива.
2. Установить подписанный `ru.chanti.slushaet.release` рядом со старым приложением.
3. Импортировать ZIP, проверить 48/48 и временные отметки. Не запускать Whisper повторно, если всё импортировано.
4. Проверить разделение голосов и музыку; сохранить исходное приложение и резервную копию до проверки.
5. Проверить следующее подписанное обновление с сохранением данных; только потом решать, можно ли удалять тестовое приложение.

## Честные ограничения
- Whisper Small работает локально. Отдельная экспериментальная диаризация Sherpa интегрирована; исправление вылета и качество ещё не подтверждены на телефоне.
- Во время распознавания показываются этап, номер части и прошедшее время; процент внутри нативного вызова не выдумывается.
- Яндекс SpeechKit рассматривается как будущая официальная облачная альтернатива с явным согласием и пользовательским ключом. Внутренние интерфейсы Алисы не извлекаются.
- Приложение не может самостоятельно дописать сообщение в произвольный уже открытый чат ChatGPT. Музыкальный дневник можно скопировать; Chanti Bridge — отдельный канал обмена.
- Название видео доступно только если плеер передаёт его через Android MediaSession/уведомление. Видеоряд и звук видео не считываются.
- Длительная запись, блокировка экрана и обновление поверх предыдущей подписанной сборки требуют проверки на целевом телефоне.

Сценарии приёмки описаны в `SESSION_DESIGN_v10.md` и issue #3. Не выпускать стабильную сборку до прохождения тестов записи, очереди, восстановления, экспорта/импорта и обновления поверх той же подписи.
