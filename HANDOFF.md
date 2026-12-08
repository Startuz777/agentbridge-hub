# HANDOFF.md — Handoff Briefing for Next Model / Agent

## Exact state reached

- **Working directory:** `/root/agentbridge-hub`, branch `main`
- **GitHub repo:** `https://github.com/Startuz777/agentbridge-hub`
- **Phase:** Commit 22 — «Plug & Copy», часть B: ключ теперь хранится зашифрованно на устройстве (`data/HubKeyStore` над `EncryptedSharedPreferences`), поэтому «Скопировать ключ» и «Скопировать пакет подключения» доступны и после создания агента (раскрытая карточка + диалог создания). **Проверено:** CI Run #89 (`databaseId` 48006683738, headSha `c865274`) — success; auto-bump `42d717d` → релиз `v1.0.24` (build 25).
- **Version model:** CI — единственный источник версии (auto-bump `versionCode`/`versionName` + commit-back с `[skip ci]`). Значения версии меняются на каждом push, поэтому в state-файлах они не фиксируются жёстко.
- **Local build:** НЕВОЗМОЖНА — `gradlew`/JVM в песочнице падают (PaX: «Failed to mark page as executable»). Все APK — только через GitHub Actions.

## Что изменено в Commit 22

| Область | Содержание |
|---|---|
| `data/HubKeyStore.kt` (новый) | `put/get/has/remove` над `SecretsManager`, префикс `hubkey_<agentId>`; plaintext — только в шифрованном хранилище (Android Keystore) |
| `data/SecretsManager.kt` | nullable `prefs`, `isInitialized`, идемпотентный `init()` без падения при сбое Keystore |
| `AgentBridgeHubApplication.kt` | вызов `SecretsManager.init(this)` в `onCreate()` (раньше не вызывался нигде) |
| `core/OrchestratorBridge.kt` | `createAgent()` кладёт ключ в `HubKeyStore` (в Room — только SHA-256/маска) |
| `core/ConnectionPackage.kt` (новый) | человекочитаемый пакет подключения строго по контракту §1 (LAN/локальный адрес, эндпоинты, порядок, коды 400/401/403/404/503, «WebSocket не поддерживается») |
| `ui/screens/AgentsScreen.kt` | блок «Подключение» в раскрытой карточке (пакет + ключ, только если ключ есть в `HubKeyStore`) и кнопка «Скопировать пакет» в диалоге создания |

### Артефакт релиза v1.0.24

- `app-release.apk` — 25 305 138 байт, SHA-256 `2338d21f9e632f8c219678d92d42ee2ec84da6df48d116d41591fe11edb5b392` (совпал с CI)
- Подпись: APK Signing Block v2; SPKI подписанта sha256 `eb4bd06e0dad49fe2a2bd3be568453a1146c921affdc975f70b4f72525ea21c9` = SPKI `cert.pem` → `RESULT: MATCH`
- Копия в чате: `/var/minis/attachments/AgentBridgeHub-1.0.24-c865274.apk`

## Что изменено в Commit 21

| Область | Содержание |
|---|---|
| `core/HubKeys.kt` | `generate()` — ключ `AGENTBRIDGE_<32 символа>` из `SecureRandom`; алфавит суффикса = charset, который принимает `validate()` |
| `core/OrchestratorBridge.kt` | `createAgent(displayName): CreatedAgent` — генерация ключа + `agentId` (`agent-<12 hex>`), запись офлайн-агента только с SHA-256/маской; `uniqueAgentId()`/`newAgentId()`; `CreatedAgent(record, hubKey)`; `MAX_ID_ATTEMPTS`, `ID_SUFFIX_LENGTH` |
| `ui/screens/AgentsScreen.kt` | кнопка «＋ Добавить агента», диалог имени, одноразовый диалог с ключом и «Скопировать ключ» (`ClipboardManager`), хелпер `copyToClipboard` |

### Артефакт релиза v1.0.23

- `app-release.apk` — 25 305 134 байт, SHA-256 `7ec1cfb22d89ee2c170af628fde0648f9f2023fe7260b4f3c17fd47503b2dbe7` (совпал с CI)
- Подпись: APK Signing Block v2 (`0x7109871a`), сертификат подписанта DER sha256 `409c09f52547ac277ef34ad181bfc44e8de6ebdaf502d8d8ad02c9868908d877` = `cert.pem`; проверка `/var/minis/workspace/verify_apk_signature.py` → `RESULT: MATCH`
- Копия в чате: `/var/minis/attachments/AgentBridgeHub-1.0.23-3459955.apk`
- В dex найдены `AgentsScreenKt`, `HubKeys`, `OrchestratorBridge`, `CreatedAgent`, `MainActivity`, `HubForegroundService`; манифест объявляет `ui.composers.MainActivity` и `bridges.HubForegroundService`

## Что изменено в Commit 20

| Область | Содержание |
|---|---|
| `ui/navigation/HubTab.kt` | новый enum из четырёх разделов (label / icon / route / title) + `fromRoute()` |
| `ui/composers/MainActivity.kt` | переписан в host приложения: верхняя панель, `NavigationBar`, поднятые Room-Flow (агенты, задачи, сообщения, три счётчика) и общее состояние «выбранный агент для чата». Класс `MainActivity` и старт `HubForegroundService` не менялись |
| `ui/components/HubUi.kt` | общие компоненты: `InfoCard`, `SectionTitle`, `KeyValueRow`, `EmptyRow`, `StatusDot`, `StatusChip`, `CounterTile`, `VSpace`, форматтеры времени |
| `ui/screens/HubOverviewScreen.kt` | карточка сервера со старт/стоп, три счётчика, превью последних агентов/сообщений/задач |
| `ui/screens/ChatScreen.kt` | чипы фильтра по агенту («Все агенты» — только чтение), лента из Room-Flow, форма отправки, строка результата |
| `ui/screens/AgentsScreen.kt` | реестр агентов с раскрытием в детали (id/статус/проект/задача/регистрация/IP/эндпоинты), блокировка/разблокировка, «Открыть чат», список задач |
| `ui/screens/SettingsScreen.kt` | адреса, порт 8080, список эндпоинтов, режим long-polling/SSE, версия/пакет/префикс |
| `core/OrchestratorBridge.kt` | `sendFromHub()` (400/403/404 + запись в Room + `upsertTask` + публикация в `HubEventHub`); `messageEvent()` получил `"direction"`; константы `HUB_SENDER`, `DIRECTION_INBOUND`, `DIRECTION_OUTBOUND` |
| `data/AppDatabase.kt` | `MessageDao.getByTaskIdFlow()` / `getAllMessagesFlow()`; `AgentKeyDao.getByAgentIdFlow()` / `deleteAgent()` |

### Артефакт релиза v1.0.22

- `app-release.apk` — 25 288 754 байт, SHA-256 `f161dc35713ef019573cf7f8baf1557ccfe4140475760aeebcb5307ebaabbe66` (совпал с `sha256` из CI)
- Подпись: APK Signing Block v2 (`0x7109871a`), сертификат подписанта DER sha256 `409c09f52547ac277ef34ad181bfc44e8de6ebdaf502d8d8ad02c9868908d877` = `cert.pem` keystore; проверка скриптом `/var/minis/workspace/verify_apk_signature.py`
- Копия в чате: `/var/minis/attachments/AgentBridgeHub-1.0.22-030d70e.apk`
- В `classes3.dex` присутствуют `ChatScreenKt`, `HubOverviewScreenKt`, `AgentsScreenKt`, `SettingsScreenKt`, `ui/navigation/HubTab`, плюс `MainActivity`, `HubForegroundService`, `OrchestratorBridge`, `HubEventHub`, `AppDatabase_Impl`, `MessageDao`, `HubKeys`

### Что НЕ получилось с первого раза

- Run #86 (`databaseId` 47980408237, headSha `958d243`) — failure на `:app:compileReleaseKotlin`:
  `ChatScreen.kt:175:22 Argument type mismatch: actual type is 'Unit', but 'Function0<Unit>' was expected`
  Причина: `onSend = send` — локальную функцию нельзя использовать в value-позиции. Исправлено коммитом `030d70e` (`onSend = { send() }`), после чего Run #87 — success.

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

### Проверка Commit 20 (по артефакту CI)

- SHA-256 скачанного APK совпал с checksum, опубликованным CI (`f161dc35…bbe66`).
- Подпись сверена с `cert.pem` keystore — `RESULT: MATCH`.
- В `classes3.dex` найдены классы новых экранов и навигации (`ChatScreenKt`, `HubOverviewScreenKt`, `AgentsScreenKt`, `SettingsScreenKt`, `ui/navigation/HubTab`), а также `MainActivity`, `HubForegroundService`, `OrchestratorBridge`, `HubEventHub`, `AppDatabase_Impl`, `MessageDao`, `HubKeys`.
- **НЕ проверено:** живой запуск на устройстве — навигация, отправка сообщения агенту, доставка через `/poll` и `/sse`, foreground-сервис, миграция Room 3→4. Автотестов в проекте нет.

## Открытые вопросы / известные ограничения

- `hubKeyHash` привязывается по схеме TOFU (первая регистрация): агент, отправивший карточку с ключом A, обязан и дальше слать ключ A, иначе 401 `hub_key_mismatch`. Смена ключа возможна только после удаления записи агента из Room.
- `isOnline` не «затухает» по времени: сбрасывается только при остановке сервиса (`markAllOffline`).
- Настройки показывают `hubKey=<your-key>` как плейсхолдер, а не реальный ключ.
- **В UI нет создания/ротации hub-ключа агента** — запись агента создаётся только его собственным запросом к `/agent/{key}/card` или `/register`. `AgentKeyDao.deleteAgent()` существует, но кнопки удаления агента в интерфейсе пока нет.
- **Чат: отправка доступна только зарегистрированному агенту** (`sendFromHub` вернёт 404 для неизвестного ключа); при остановленном сервере событие остаётся в очереди `HubEventHub` и уйдёт агенту после следующего `/poll`/`/sse`.
- Ветки `network/*` (клиенты LLM) и `bridges` Termux/Tasker/Shizuku по-прежнему не задействованы в UI.
- Ветки `network/*` (клиенты LLM) и `bridges` Termux/Tasker/Shizuku в Commit 19 не затрагивались.
