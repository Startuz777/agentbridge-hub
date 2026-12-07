# HANDOFF.md — Handoff Briefing for Next Model / Agent

## Exact state reached

- **Working directory:** `/root/agentbridge-hub`, branch `main`
- **GitHub repo:** `https://github.com/Startuz777/agentbridge-hub`
- **Phase:** Commit 18 — восстановление `ui/composers/MainActivity` и `bridges/HubForegroundService` (в v1.0.18 оба класса отсутствовали в APK → приложение падало на старте с ClassNotFoundException). **Проверено:** CI Run #84 (`databaseId` 47926688419, headSha `d8c8809`) — success, релиз `v1.0.20`, оба класса есть в `classes3.dex`
- **Version model:** CI — единственный источник версии (auto-bump `versionCode`/`versionName` + commit-back с `[skip ci]`). Значения версии меняются на каждом push, поэтому в state-файлах они не фиксируются жёстко.
- **Local build:** НЕВОЗМОЖНА — `gradlew`/JVM в песочнице падают (PaX: «Failed to mark memory page as executable»). Все APK — только через GitHub Actions.

## Что изменено в Commit 17 и Commit 18

| Commit | Содержание |
|---|---|
| 17 (`8f93897`) | `ConnectionCard.sampleWsCurl` удалён (`ws://.../ws` не существует), `modeDescription` = `Long-Polling / SSE via port 8080`; `ExternalAgentServer` больше не передаёт ws-ссылку; комментарий в `HubKeyAuth` |
| 18 (`d8c8809`) | `ui/theme/Color.kt` + `ui/theme/Theme.kt` (пакет `ui.theme`), `ui/composers/MainActivity.kt`, `bridges/HubForegroundService.kt`, `core/HubServerRuntime.kt`, переписанный `external/ExternalAgentServer.kt`, `AgentBridgeHubApplication.kt` без запуска сервера, Flow-запросы в `data/AppDatabase.kt` |

### Артефакт релиза v1.0.20

- `app-release.apk` — 25 224 034 байт, SHA-256 `39e80a8e04cbaa61db9130bfd372b735a7d1206f2e2bc94a06b25fcd96764c14`
- Подпись: APK Signing Block v2 (`0x7109871a`), сертификат подписанта DER sha256 `409c09f52547ac277ef34ad181bfc44e8de6ebdaf502d8d8ad02c9868908d877` = сертификат `agentbridge-release.jks`
- Копия в чате: `/var/minis/attachments/AgentBridgeHub-1.0.20-d8c8809.apk`

## Архитектура сервера (после Commit 18)

- `AgentBridgeHubApplication` — только `INSTANCE` и `database()` (Room).
- `HubForegroundService` — единственный владелец сервера: `onStartCommand` → `startForeground` (канал `agentbridge_hub_channel`, `IMPORTANCE_LOW`) → `ExternalAgentServer.startAsync(8080)` в `Dispatchers.IO`; `onDestroy` → `stop()` в отдельном потоке (Netty отпускает порт вне main thread).
- `ExternalAgentServer` — Ktor/Netty на 8080: `/health`, `/agent/{key}/card`, `/agent/{key}/poll`, `/agent/{key}/sse` (SSE, реальные данные из Room), `POST /agent/{key}/messages`. WebSocket-эндпоинта НЕТ.
- `HubServerRuntime` — `StateFlow<HubServerStatus>` для UI (running / port / lanIp / lastError).

## Проверка (выполнена по артефакту)

- `class_def` в `classes3.dex`: `MainActivity` (superclass `androidx.activity.ComponentActivity`) и `HubForegroundService` (superclass `android.app.Service`).
- Бинарный `AndroidManifest.xml` из APK содержит `ui.composers.MainActivity` и `bridges.HubForegroundService` (UTF-16LE).
- Подпись APK сверена с `cert.pem` из keystore (совпадение sha256 DER-сертификата).
- **НЕ проверено:** реальный запуск на устройстве; локальная сборка (PaX) невозможна.

## Открытые вопросы

- `ui/composers/MainActivity.kt` ссылается на `BuildConfig.VERSION_NAME/VERSION_CODE/APPLICATION_ID` — `buildConfig = true` уже включён в `app/build.gradle.kts`.
- `res/layout/activity_main.xml` — мёртвый ConstraintLayout-макет времён Commit 1; приложением не используется (Compose), можно удалить отдельным коммитом.
- `HubKeyAuth.isValidHubKey()` по-прежнему проверяет только префикс `AGENTBRIDGE_`, а не запись в Room — известное ограничение, не входит в Commit 18.