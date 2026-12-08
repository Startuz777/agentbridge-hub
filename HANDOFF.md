# HANDOFF.md — Handoff Briefing for Next Model / Agent

## Exact state reached

- **Working directory:** `/root/agentbridge-hub`, branch `main`
- **GitHub repo:** `https://github.com/Startuz777/agentbridge-hub`
- **Phase:** Commit 19 — хаб доведён до сквозного рабочего состояния (реестр агентов в Room, валидация hub-ключа и статусов, long-polling/SSE с очередями доставки, конвейер сообщений, живые счётчики в UI). **Проверено:** CI Run #85 (`databaseId` 47977286380, headSha `292d8f3`) — success; auto-bump `69506b8` → релиз `v1.0.21` (build 22).
- **Version model:** CI — единственный источник версии (auto-bump `versionCode`/`versionName` + commit-back с `[skip ci]`). Значения версии меняются на каждом push, поэтому в state-файлах они не фиксируются жёстко.
- **Local build:** НЕВОЗМОЖНА — `gradlew`/JVM в песочнице падают (PaX: «Failed to mark page as executable»). Все APK — только через GitHub Actions.

## Что изменено в Commit 19

| Область | Содержание |
|---|---|
| `data/Project.kt` | `AgentKey` расширен: `displayName`, `hubKeyHash`, `hubKeyMasked`, `lastIp`, `registeredAt`, `lastSeenAt`, `isOnline` |
| `data/AppDatabase.kt` | схема v4 + `MIGRATION_3_4` (7 × `ALTER TABLE agents ADD COLUMN`), `.addMigrations(...)`; новые запросы `touch`/`markAllOffline`/`count`/`countFlow` |
| `core/HubKeys.kt` | формат hub-ключа (`AGENTBRIDGE_`, суффикс 4..124, `[A-Za-z0-9_-]`), маскирование, SHA-256-привязка |
| `core/HubJson.kt` / `HubResult.kt` / `HubPayload.kt` | экранирование JSON, результат (код + JSON) без Ktor, валидация тела POST |
| `core/HubEventHub.kt` | очереди доставки на агента для `/poll` и `/sse` (capacity 64, DROP_OLDEST), закрываются в `stop()` |
| `core/OrchestratorBridge.kt` | регистрация/авторизация агента (400/401/403/404/503), `handleMessage`, `counts`, `listMessages`, одна строка задачи на агента |
| `external/ExternalAgentServer.kt` | 6 маршрутов + плоские алиасы `?key=`, long-polling с `timeout`, SSE с keep-alive, чистый останов |
| `external/ConnectionCard.kt` | карточка из живой записи Room + `toJson()` |
| `ui/composers/MainActivity.kt` | счётчики через Flow, статус агента, маскированный ключ, кнопка блокировки |
| `bridges/HubForegroundService.kt` | при `onDestroy` помечает агентов офлайн перед остановкой сервера |
| удалено | `external/HubKeyAuth.kt`, `res/layout/activity_main.xml` |

### Артефакт релиза v1.0.21

- `app-release.apk` — 25 255 986 байт, SHA-256 `61afe1c816486066ab9ed17abf284711b083deabb14576507fcae6e4eb1177c5`
- Подпись: APK Signing Block v2 (`0x7109871a`), сертификат подписанта DER sha256 `409c09f52547ac277ef34ad181bfc44e8de6ebdaf502d8d8ad02c9868908d877` = сертификат `agentbridge-release.jks`
- Копия в чате: `/var/minis/attachments/AgentBridgeHub-1.0.21-69506b8.apk`

## API хаба (после Commit 19)

Порт 8080, Ktor/Netty внутри `HubForegroundService`. Есть два равнозначных вида маршрутов: `/agent/{key}/...` и плоский `?...&key=<agent>`.

| Метод | Путь | Ответы |
|---|---|---|
| GET | `/health` | 200 — `status/running/port/uptimeSec/agents/tasks/messages/mode` |
| GET | `/agent/{key}/card` | 200 — карточка, **регистрирует** агента при первом обращении; 400/401/403 |
| POST | `/agent/{key}/register` | 200 — явная регистрация; 400/401/403 |
| GET | `/agent/{key}/poll?timeout=25` | 200 — `{timeout:false,events:[...]}` или `{timeout:true,snapshot:{...}}`; 400/401/403/404/503 |
| GET | `/agent/{key}/sse` | 200 `text/event-stream`, keep-alive каждые 15 c, чистый выход при остановке хаба |
| GET | `/agent/{key}/messages?limit=20` | 200 — история сообщений из Room |
| POST | `/agent/{key}/messages` | 202 — `{accepted,seq,queued}`; 400 (payload) / 401 / 403 / 404 |

Коды: **400** — нет `key`/битый `timeout`/невалидный payload; **401** — отсутствующий/битый `hubKey` или ключ, не совпавший с привязанным при регистрации; **403** — агент заблокирован; **404** — агент не зарегистрирован (сначала `GET /card`); **503** — БД ещё не подключена / хаб останавливается.

Hub-ключ: клиент придумывает `AGENTBRIDGE_<suffix>`, при первой регистрации к агенту привязывается его SHA-256; plaintext нигде не хранится. WebSocket-эндпоинта НЕТ и он нигде не рекламируется.

## Проверка (выполнена по артефакту CI)

- `class_def` в `classes3.dex`: `MainActivity` (superclass `androidx.activity.ComponentActivity`), `HubForegroundService` (`android.app.Service`), `AgentBridgeHubApplication` (`android.app.Application`), `AppDatabase_Impl` (`AppDatabase`), а также `HubKeys`, `HubJson`, `HubPayload`, `HubResult`, `HubEventHub`, `OrchestratorBridge`, `ExternalAgentServer`, `ConnectionCard`. `HubKeyAuth` в dex отсутствует.
- Бинарный `AndroidManifest.xml` из APK содержит `ui.composers.MainActivity` и `bridges.HubForegroundService` (UTF-16LE) и `FOREGROUND_SERVICE_DATA_SYNC`.
- Подпись APK сверена с `cert.pem` из keystore (совпадение sha256 DER-сертификата).
- **НЕ проверено:** реальный запуск на устройстве; локальная сборка (PaX) невозможна; миграция БД 3→4 в рантайме не прогонялась (Room-совместимость проверена только компиляцией KSP).

## Открытые вопросы / известные ограничения

- `hubKeyHash` привязывается по схеме TOFU (первая регистрация): агент, отправивший карточку с ключом A, обязан и дальше слать ключ A, иначе 401 `hub_key_mismatch`. Смена ключа возможна только после удаления записи агента из Room.
- `isOnline` не «затухает» по времени: сбрасывается только при остановке сервиса (`markAllOffline`).
- Настройки показывают `hubKey=<your-key>` как плейсхолдер, а не реальный ключ.
- Ветки `network/*` (клиенты LLM) и `bridges` Termux/Tasker/Shizuku в Commit 19 не затрагивались.
