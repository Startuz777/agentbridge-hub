# HANDOFF.md — Handoff Briefing for Next Model / Agent

## Exact state reached

- **Working directory:** `/root/agentbridge-hub`, branch `main`
- **GitHub repo:** `https://github.com/Startuz777/agentbridge-hub`
- **Phase:** Commit 18 — восстановление `ui/composers/MainActivity` и `bridges/HubForegroundService` (в v1.0.18 оба класса отсутствовали в APK → приложение падало на старте с ClassNotFoundException)
- **Version model:** CI — единственный источник версии (auto-bump `versionCode`/`versionName` + commit-back с `[skip ci]`). Значения версии меняются на каждом push, поэтому в state-файлах они не фиксируются жёстко.
- **Local build:** НЕВОЗМОЖНА — `gradlew`/JVM в песочнице падают (PaX: «Failed to mark memory page as executable»). Все APK — только через GitHub Actions.

## Что изменено в Commit 17 и Commit 18

| Commit | Содержание |
|---|---|
| 17 (`8f93897`) | `ConnectionCard.sampleWsCurl` удалён (`ws://.../ws` не существует), `modeDescription` = `Long-Polling / SSE via port 8080`; `ExternalAgentServer` больше не передаёт ws-ссылку; комментарий в `HubKeyAuth` |
| 18 | `ui/theme/Color.kt` + `ui/theme/Theme.kt` (пакет `ui.theme`), `ui/composers/MainActivity.kt`, `bridges/HubForegroundService.kt`, `core/HubServerRuntime.kt`, переписанный `external/ExternalAgentServer.kt`, `AgentBridgeHubApplication.kt` без запуска сервера, Flow-запросы в `data/AppDatabase.kt` |

## Архитектура сервера (после Commit 18)

- `AgentBridgeHubApplication` — только `INSTANCE` и `database()` (Room).
- `HubForegroundService` — единственный владелец сервера: `onStartCommand` → `startForeground` (канал `agentbridge_hub_channel`, `IMPORTANCE_LOW`) → `ExternalAgentServer.startAsync(8080)` в `Dispatchers.IO`; `onDestroy` → `stop()` в отдельном потоке (Netty отпускает порт вне main thread).
- `ExternalAgentServer` — Ktor/Netty на 8080: `/health`, `/agent/{key}/card`, `/agent/{key}/poll`, `/agent/{key}/sse` (SSE, реальные данные из Room), `POST /agent/{key}/messages`. WebSocket-эндпоинта НЕТ.
- `HubServerRuntime` — `StateFlow<HubServerStatus>` для UI (running / port / lanIp / lastError).

## Проверка

- Локальные проверки: только статические (`rg`, чтение файлов, `grep` по манифесту).
- Сборка/подпись/наличие классов в `classes*.dex` проверяются по артефакту GitHub Actions, затем результаты фиксируются в state-файлах отдельным `[skip ci]` коммитом.

## Открытые вопросы

- `ui/composers/MainActivity.kt` ссылается на `BuildConfig.VERSION_NAME/VERSION_CODE/APPLICATION_ID` — `buildConfig = true` уже включён в `app/build.gradle.kts`.
- `res/layout/activity_main.xml` — мёртвый ConstraintLayout-макет времён Commit 1; приложением не используется (Compose), можно удалить отдельным коммитом.
- `HubKeyAuth.isValidHubKey()` по-прежнему проверяет только префикс `AGENTBRIDGE_`, а не запись в Room — известное ограничение, не входит в Commit 18.