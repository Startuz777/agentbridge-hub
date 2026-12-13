# HANDOFF.md — Handoff Briefing for Next Model / Agent

## Exact state reached

- **Working directory:** `/root/agentbridge-hub`, branch `main`
- **GitHub repo:** `https://github.com/Startuz777/agentbridge-hub`
- **Phase:** Commit 43 — v1.0.56 (build 57): статус чата объясняет реальную причину, по которой авто-ответ не сработал, и не называет built-in агента оффлайн; перед этим — движок агента (встроенная модель, БД v11), клавиатура и `@имена` с пробелами, роли = права (БД v10). **Проверено:** CI Run #124 (`abb4076`) — success, APK установлен, `/health` → `agents:3, tasks:3`; живая проверка подсказки авто-ответа пройдена. Сводка по Commit 37–43 — в разделе «Commit 37–43» в конце файла.
- **Предыдущая фаза:** Commit 23 — Шаг 3: управление ключом агента и фоновая гигиена. `OrchestratorBridge.rotateKey()` (новый ключ, перепривязка SHA-256, старый ключ → `401 hub_key_mismatch`), `deleteAgent()` (строка агента + зашифрованный ключ, история `tasks`/`messages` сохраняется), `decayOffline()` + `AgentKeyDao.markOfflineIfStale()` (авто-ОФФЛАЙН, вызывается из `HubForegroundService` каждые 30 с, порог 90 с), новый `core/AgentTaskBrief.kt` («Скопировать задачу для агента»). **Проверено:** CI Run #90 (`databaseId` 48011012523, headSha `06700e2`) — success; auto-bump `41edcd8` → релиз `v1.0.25` (build 26).
- **Version model:** CI — единственный источник версии (auto-bump `versionCode`/`versionName` + commit-back с `[skip ci]`). Значения версии меняются на каждом push, поэтому в state-файлах они не фиксируются жёстко.
- **Local build:** НЕВОЗМОЖНА — `gradlew`/JVM в песочнице падают (PaX: «Failed to mark page as executable»). Все APK — только через GitHub Actions.

## Что изменено в Commit 24 (Шаг 4)

| Область | Содержание |
|---|---|
| `core/HubServerRuntime.kt` | `HubServerStatus.lanIp: String?` (по умолчанию `null`, `127.0.0.1` как LAN больше не подставляется), `lanAvailable`, `lanUrl` с откатом на `localUrl`; `StateFlow<Int> autoOfflineCount` + `addAutoOffline()`; `markStarted(port, lanIp: String?)` |
| `external/LanIpDetector.kt` | `describe()` / `describeSummary()` — какие интерфейсы найдены и почему отброшены (политику фильтрации не меняли) |
| `external/ExternalAgentServer.kt` + `ConnectionCard.kt` | `lanIp` лениво и nullable; `/card` добавляет `"lanAvailable"` и `"lanNote"` (совместимое дополнение, старые поля не тронуты) |
| `core/ConnectionPackage.kt`, `core/AgentTaskBrief.kt` | `lanIp: String?`; при отсутствии LAN — явное предупреждение; «Отсутствующий или некорректный `timeout` трактуется как 25 секунд» |
| `core/ConnectionCheck.kt` (новый) | Самодиагностика: сервер → ключ в `HubKeyStore` → `/health` → `/card` → LAN; использует существующий `HttpClientFactory` |
| `res/xml/network_security_config.xml` (новый) + манифест | Cleartext только для `127.0.0.1`/`localhost` (нужен in-app HTTP-клиенту) |
| `data/AppDatabase.kt`, `data/Project.kt` | Сущность `KeyEvent` + `KeyEventDao`, схема Room **v5** + `MIGRATION_4_5` (без FK) |
| `core/OrchestratorBridge.kt` | Журнал: `CREATED`/`ROTATED`/`DELETED`/`BLOCKED`/`UNBLOCKED`; `keyEvents()`/`keyEventsFlow()` |
| `ui/screens/*` | Хаб: «LAN недоступен (нет Wi-Fi)» + «Авто-ОФФЛАЙН: отключено N»; Настройки: честные LAN-строки; Агенты: «Проверка подключения» и «Журнал ключа» |
| `ui/screens/AgentsScreen.kt` (fix `28ed1f8`) | Уникальные ключи LazyColumn `"agent-<id>"` / `"task-<id>"` — вкладка «Агенты» падала (`Key "2" was already used`) начиная с четырёхраздельного UI, в том числе в v1.0.25 |

### Артефакты релизов v1.0.26 / v1.0.27

- `app-release.apk` — 25 338 338 байт;
  SHA-256 `3a8e9d5c52bf02245c5c0a78becb39ee15fd5e6bde32e4d76b96e9828dd47642` (v1.0.26) и
  `de6c1819eb2545dae40a4cbae99b12daad6db29d5bc59bf63d2a6c75d19ca53f` (v1.0.27) — оба совпали с CI.
- Подпись: APK Signing Block v2; SPKI подписанта sha256 `eb4bd06e0dad49fe2a2bd3be568453a1146c921affdc975f70b4f72525ea21c9` = SPKI `cert.pem` → `RESULT: MATCH`.
- Копии в чате: `/var/minis/attachments/AgentBridgeHub-1.0.26-a3f2b2a.apk`, `/var/minis/attachments/AgentBridgeHub-1.0.27-28ed1f8.apk`, `/var/minis/attachments/AgentBridgeHub-1.0.28-6b7fa2e.apk`.

### Живой прогон (v1.0.27 на устройстве, curl из песочницы → `127.0.0.1:8080`)

Выполнены все 8 проверок §4.2 ТЗ Шага 4 + клэмп `timeout=999`; ключевое — `/card` реально отдал
`"online":true` и `"lanAvailable":false` с текстовым `lanNote`, а `timeout=abc` дал ответ ровно
через 25 с. На устройстве в UI подтверждены «Проверить подключение» (✔/✖ построчно) и «Журнал
ключа» («создан»), а после установки APK `/health` вернул `agents:1` — значит миграция Room
v4→v5 прошла без потери данных. Подробности — в `PROGRESS.md`.

### Commit 24.1 — v1.0.28 (build 29): живой LAN-вердикт

Найдено пользователем при живом тесте: при включённом Wi-Fi `/card` уже отдавал
`lanAvailable:true` (`http://192.168.100.x:8080`), а «Хаб»/«Настройки» и эндпоинты в карточке
агента продолжали показывать «LAN недоступен (нет Wi-Fi)» — `HubServerRuntime.markStarted()` снимал
адрес один раз при старте. Коммит `6b7fa2e` (fix): `HubServerRuntime.refreshLan(lanIp: String?)` +
петля `startLanRefreshLoop()` в `HubForegroundService` раз в 5 с. CI Run #93 (`databaseId`
48041015220) — success → **v1.0.28 (build 29)**, `app-release.apk` 25 338 338 байт, sha256
`fecdf1d07091216089d98382d5986b58c8b65250cb3fcff1bc7407abc1d2fd56` (совпал с CI), подпись v2 → MATCH.

Проверено на устройстве: «Хаб» → `LAN http://192.168.100.x:8080`; «Настройки» → `LAN URL`/`LAN IP`
= `192.168.100.x`; эндпоинты карточки — на LAN; «Проверить подключение» на агенте `minina` дало
**пять ✔** (сервер, ключ, `/health`, `/card online:true`, `LAN-адрес 192.168.100.x`);
`curl http://192.168.100.x:8080/health` из песочницы → `HTTP 200`; после установки `/health`
вернул `agents:1`, `messages:5` (данные целы).

## Что изменено в Commit 23

| Область | Содержание |
|---|---|
| `core/OrchestratorBridge.kt` | `rotateKey(agentId): CreatedAgent?` — новый `HubKeys.generate()`, обновление `keyId`/`hubKeyHash`/`hubKeyMasked` + `HubKeyStore.put()`; `agentId`/`projectId`/`taskId`/`registeredAt` не меняются. `deleteAgent(agentId): Boolean` — удаление агента и ключа, история сохраняется. `decayOffline(thresholdMs = OFFLINE_THRESHOLD_MS)`. `OFFLINE_THRESHOLD_MS = 90_000L`, `OFFLINE_DECAY_INTERVAL_MS = 30_000L` |
| `data/AppDatabase.kt` | `AgentKeyDao.markOfflineIfStale(thresholdMs, now)` — `UPDATE agents SET isOnline = 0 WHERE isOnline = 1 AND lastSeenAt < :now - :thresholdMs`; схема **v4** без изменений |
| `bridges/HubForegroundService.kt` | Поля `bridge`/`decayJob`; `startOfflineDecayLoop()` — раз в 30 с `decayOffline()`, отменяется вместе со `serviceScope`; `onDestroy()` переиспользует тот же `OrchestratorBridge` |
| `core/AgentTaskBrief.kt` (новый) | Текст задачи для агента: agentId/taskId/projectId/status/seq, LAN+локальный адрес, `/poll`/`/sse`, `POST /messages`, коды 400/401/403/404/503, «WebSocket не поддерживается»; ключ из `HubKeyStore` или плейсхолдер `<hubKey>` с предупреждением |
| `ui/screens/AgentsScreen.kt` | «Скопировать задачу для агента», «Ротировать ключ», «Удалить» + `ConfirmDialog`; после ротации — тот же одноразовый диалог нового ключа (`title = "Ключ ротирован"`) |

### Артефакт релиза v1.0.25

- `app-release.apk` — 25 321 518 байт, SHA-256 `91d026bfa5e5da4816636da360a5298f8ba267b2b1da045d81dfa37a10c6adee` (совпал с CI)
- Подпись: APK Signing Block v2; SPKI подписанта sha256 `eb4bd06e0dad49fe2a2bd3be568453a1146c921affdc975f70b4f72525ea21c9` = SPKI `cert.pem` → `RESULT: MATCH`
- Копия в чате: `/var/minis/attachments/AgentBridgeHub-1.0.25-06700e2.apk`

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

Hub-ключ: клиент придумывает `AGENTBRIDGE_<suffix>`, при первой регистрации к агенту привязывается его SHA-256; plaintext в Room не пишется и с Commit 22 хранится зашифрованно на устройстве (`HubKeyStore`). WebSocket-эндпоинта НЕТ и он нигде не рекламируется.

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

- `hubKeyHash` привязывается по схеме TOFU (первая регистрация): агент, отправивший карточку с ключом A, обязан и дальше слать ключ A, иначе 401 `hub_key_mismatch`. Ключ можно сменить ротацией в UI (Commit 23) — старый ключ после неё отклоняется.
- `isOnline` затухает по времени: `HubForegroundService` раз в 30 с вызывает `decayOffline()` (порог 90 с), плюс полный сброс при остановке сервиса (`markAllOffline`).
- Настройки показывают `hubKey=<your-key>` как плейсхолдер, а не реальный ключ.
- Управление агентами из UI есть (Commit 21–23): создание («＋ Добавить агента»), ротация ключа, удаление (строка агента + ключ; история `tasks`/`messages` сохраняется), блокировка, блок «Подключение», «Скопировать задачу для агента».
- **Плейнтекст hub-ключа хранится зашифрованно на устройстве** (`HubKeyStore` над `EncryptedSharedPreferences`, Android Keystore); в Room — только SHA-256 и маска.
- **Чат: отправка доступна только зарегистрированному агенту** (`sendFromHub` вернёт 404 для неизвестного ключа); при остановленном сервере событие остаётся в очереди `HubEventHub` и уйдёт агенту после следующего `/poll`/`/sse`.
- Ветки `network/*` (клиенты LLM) и `bridges` Termux/Tasker/Shizuku по-прежнему не задействованы в UI.

## Commit 26 — Mode A доведён до живого ответа (`f390db4`, `557adcf`)

**Жалоба:** «установил последнюю версию, но не могу установить модель».

**Найдено вживую (два дефекта приложения, а не проблема провайдера):**

| Дефект | Симптом | Правка |
|---|---|---|
| `network/LlmModels.kt`: `ChatMessage.content` — не-nullable `String` | Ответ reasoning-модели (`content: null`) ронял парсер сырым `Unexpected 'null' value instead of string literal at $.choices[0].message.content`; экран показывал это пользователю | `content: String?`, добавлено поле `reasoning`; пустой ответ из-за reasoning получает подсказку «выберите модель без reasoning» |
| `core/AutoResponder.kt`: тест-запрос «Проверить» просил 16 (затем 512) токенов | Reasoning-модель тратила бюджет до появления `content`, проверка падала там, где реальный ответ (800 токенов) проходил | «Проверить» использует `MAX_TOKENS` (тот же бюджет, что и ответ) |

**Важная поправка к прежнему выводу:** первым был прислан ключ **другого** аккаунта — с 0 кредитов
и лимитом 1 запрос/сутки. У текущего ключа **37 из 50** бесплатных запросов в сутки. То есть
прежний «блокер» был следствием неверного ключа, а не лимитов как таковых.

**Проверено на устройстве (v1.0.35, установлена через Shizuku, sha256 совпал при передаче):**

- «Проверить» → **«Провайдер ответил: работает»** на `recursive/flint-v1.1:free`.
- Сквозной авто-ответ в чате: `#27` (человек) → `#28` (агент); цикла нет, `/health` → `messages:7`.
- Список моделей (11 бесплатных), выбор модели, «Сохранить» — работают.

**Артефакты:** v1.0.34 — sha256 `15f7458034cd6e8d733a9e6b53a60c045b69a5c93ddab94274287b3d06d0dc02`;
v1.0.35 — sha256 `690fe360eb11e221c00bb9b3ff5588701e342f2d7109f38dc18caec7c9d03b60`. Оба: подпись v2,
SPKI подписанта = SPKI `cert.pem` → MATCH. Копии в чатах:
`/var/minis/attachments/AgentBridgeHub-1.0.34-f390db4.apk`, `…-1.0.35-557adcf.apk`.

**Известные ограничения бесплатного тарифа OpenRouter (не баги приложения):** `google/gemma-*` →
`Provider returned error` (лимит апстрима Google); `nvidia/nemotron-*` → reasoning-only
(`content: null`); `liquid/lfm-3-1.7b:free` → отвечает примерно 2 раза из 3.

## Commit 27 — Тетрадь агента, личная область (`e8ad113`, v1.0.36 / build 37)

**Замысел:** `briefs/memory_design_notes.md`. Ключевая мысль: хаб — **кладовая**. Он хранит тетрадь
и отдаёт её; непрерывность («единая нить») обеспечивает протокол агента — прочитать перед работой,
дописать сводку после. Навязать это чужому агенту хаб не может, и обещать этого не нужно.

| Область | Содержание |
|---|---|
| `data/Project.kt` | `MemoryNote` (agentId, scope, kind, content, createdAt), индекс `(agentId, scope)` объявлен на сущности |
| `data/AppDatabase.kt` | Room **v6** + `MIGRATION_5_6` (чистые `CREATE TABLE`/`CREATE INDEX`), `MemoryNoteDao` |
| `core/MemoryNotebook.kt` (новый) | Разбор тела записи, виды `note/summary/handoff`, потолок 4000 символов, `SecretRedactor`, лимиты `KEEP=500` / `DEFAULT_LIMIT=10` / `MAX_LIMIT=100`, текст протокола |
| `core/OrchestratorBridge.kt` | `readNotebook()`, `appendMemory()`, `trimNotebook()` — тетрадь **append-only**, метода обновления нет |
| `external/ExternalAgentServer.kt` | `GET/POST /agent/{key}/memory` + плоские алиасы `?key=`, за тем же `authorizeAgent` |
| `core/ConnectionPackage.kt`, `core/AgentTaskBrief.kt` | Эндпоинты памяти и порядок «прочитать → поработать → дописать сводку» |

**Формат ответа на чтение:** `{"agent","returned","limit","total","truncated","protocol","records":[…]}`;
записи **от старых к новым** (агент читает тетрадь как нить), у каждой `seq`/`scope`/`kind`/`content`/`createdAtMs`.
**На запись:** `202 {"accepted":true,"seq":N,"scope":"private","kind":"…","total":M}`.

**Проверено вживую (11 проверок)** — см. `PROGRESS.md` и `AUDIT_LOG.md`: пустая тетрадь, запись JSON и
текстом, маскирование секрета в тексте, `limit/total/truncated`, порядок, `400` на неизвестный `kind`
и пустой `content`, `401 hub_key_mismatch` на чужой ключ, плоский алиас, `401` без ключа; отдельно
**удержание**: 505 записей → `total:500`. Миграция v5→v6 сохранила данные (`agents:1, tasks:2, messages:20`).

### Что осталось по блоку памяти

**Статус после Commit 29: пункты 1–3 закрыты** — групповая область, UI (группы, тетрадь в карточке
агента, эндпоинты памяти) и фикс сирот сделаны; разбор и живой прогон — в разделе «Commit 28/29» в
конце файла. Ниже — исходная постановка (Commit 27), сохранена как история.

1. **Общая (групповая) область** — сущность группы + состав участников; чтение одним запросом должно
   отдавать личные записи агента **и** записи групп, в которых он состоит (поле `scope` уже есть в
   каждой записи, поэтому клиент не изменится).
2. **UI** — блок тетради в карточке агента, эндпоинты памяти в списке «Эндпоинты агента», управление
   группами.
3. **Утечка:** `deleteAgent()` удаляет строку агента и ключ, но не его `memory_notes` — записи
   остаются сиротами (FK намеренно нет). Починить вместе с (1).

### Открытый вопрос к пользователю

Автосводка тетради. Замысел писался, когда LLM в хабе не было («сводку пишет человек или агент»).
После Commit 26 Mode A работает — технически автосводка возможна, но это платные запросы провайдера.
Нужно решение: оставлять ручную сводку или разрешить автоматическую.

---

## Commit 28/29 — Группы и общая (групповая) тетрадь (`636d3ce`, `71c373b`; v1.0.38 / build 39)

**Замысел:** `/var/minis/shared/agentbridge/briefs/memory_design_notes.md`. Решение пользователя —
поддерживать **обе** области, личную и общую; право записи в общую тетрадь = право слова (одна
система прав с будущим общим чатом, отдельной ручки не заводить). Группа заводится один раз и
переиспользуется общим чатом (`group_chat_notes.md`).

**Коммиты:**

- `636d3ce` (feat, backend) — CI Run **#102** (`databaseId` 48128590261) success → авто-bump
  `cb22e38` → **v1.0.37 (build 38)**.
- `71c373b` (feat ui) — CI Run **#103** success → авто-bump `77b7fed` → **v1.0.38 (build 39)**.

### Схема и данные

| Область | Содержание |
|---|---|
| `data/Project.kt` | `AgentGroup` (`agent_groups`: `groupId` вида `grp-xxxxxxxx`, `name`, `createdBy` = человек, `createdAt`); `AgentGroupMember` (`agent_group_members`: `groupId`, `agentId`, `speakMode`, `joinedAt`; уникальный индекс `(groupId, agentId)`); `MemoryNote` получил колонку `groupId` (пусто для личной записи) и индекс `(groupId, scope)` |
| `data/AppDatabase.kt` | Room **v7** + `MIGRATION_6_7` — только добавления: две таблицы, колонка `groupId`, два индекса. `AgentGroupDao` (upsert, членство, `groupIdsOf`, представления для UI: `GroupOverview` / `GroupMemberView` / `AgentGroupView`); `MemoryNoteDao` — запросы по группе (`newestInGroups`, `countInGroups`, `idAtOffsetInGroup`, `deleteUpToInGroup`, `deleteByGroup`, `deleteByAgent`, `groupFlow`, `newestFlow`) |
| `core/AgentGroups.kt` (новый) | Режимы `ACTIVE` / `MENTION_ONLY` (по умолчанию) / `READ_ONLY`, `MODE_ORDER`, `normalizeMode`, `canWrite(mode) = mode != READ_ONLY`, `newGroupId()`, `GroupResult` (флаг + текст для UI) |
| `core/MemoryNotebook.kt` | `SCOPE_SHARED`; разбор `scope` и `group` (алиас `groupId`) в теле записи; отказ на противоречие «private + group» и на неизвестный scope |

### Поведение

- `GET /agent/{key}/memory` возвращает **одним запросом** личные записи агента и записи всех его
  групп (слияние по `id`, от старых к новым, `takeLast(limit)`), плюс новые поля `groups` (список id)
  и `groupId` у каждой записи. `total` = личные + все групповые.
- `POST /agent/{key}/memory` с `{"scope":"shared"}` пишет в общую тетрадь: группу можно не указывать,
  если агент состоит ровно в одной; иначе `400 missing_group`; не участник → `403 not_a_group_member`;
  режим `READ_ONLY` → `403 read_only_member`. Личная запись доступна всегда.
- Лимиты те же: запись ≤ 4000 символов, до 500 записей **на тетрадь** (у группы — своя граница),
  `DROP_OLDEST`, `SecretRedactor` до сохранения.
- `deleteAgent()` теперь удаляет **личную** тетрадь агента (после удаления ключа её прочитать некому —
  это и были сироты) и его членство в группах; общие записи, которые он написал, **остаются** — это
  история группы, а не тетрадь агента. Запись в журнале ключей сообщает числа удалённого.
- `deleteGroup()` удаляет группу вместе с её общей тетрадью и списком участников.

### UI (Commit 29)

- Раздел «Группы» на вкладке «Агенты»: создание группы, добавление зарегистрированных агентов,
  переключение режима участника (dropdown: активный / по обращению / только чтение), удаление группы
  с подтверждением.
- Карточка агента: «Группы агента» (имя, id, режим), «Тетрадь агента» (последние 5 записей, личные и
  общие, от новых к старым, с меткой области) и эндпоинты памяти в «Эндпоинты агента».
- Всё на Room-флоу: запись, добавленная агентом через `POST /memory`, появляется на карточке без
  обновления.
- Текст подтверждения удаления агента дополнен: личная тетрадь и членство в группах уходят вместе с
  агентом, общие записи остаются.

### Артефакты

- `v1.0.37` — `app-release.apk` 25 420 320 байт, sha256
  `c75eccd545ae532bf8080e3674000746ff6eed5b6aa08ca18eb21bec016105c1` (совпал с `app-release.apk.sha256`
  релиза и с хешем на устройстве после передачи).
- `v1.0.38` — 25 453 088 байт, sha256 `21360d0768a141eccc0a80d6cea614b22efdd732a088731cd809ea39c1e54946`
  (то же совпадение).
- Подпись обоих: APK Signing Block v2, SPKI подписанта
  `eb4bd06e0dad49fe2a2bd3be568453a1146c921affdc975f70b4f72525ea21c9` = SPKI `cert.pem` → MATCH.

### Живой прогон на устройстве (v1.0.37 и v1.0.38, curl из песочницы → `127.0.0.1:8080`)

19 проверок; ключевые:

| Проверка | Результат |
|---|---|
| Миграция v6→v7 (v1.0.37) | `/health` → `agents:1, tasks:2, messages:20` — данные целы |
| `GET /memory` (v1.0.37) | `returned:0, total:0, groups:[]` |
| `POST` личной записи | `202 {"seq":506,"scope":"private","groupId":""}` |
| `POST {"scope":"shared"}` без групп | `400 missing_group` |
| `POST {"scope":"private","group":"…"}` | `400 invalid_payload` (противоречие) |
| Группа создана в UI | «Бригада», `grp-c79e6aac`, участников 0 → 1 |
| `POST {"scope":"shared"}` (агент в одной группе) | `202 {"seq":507,"scope":"shared","groupId":"grp-c79e6aac"}` |
| `GET /memory` | `returned:2, total:2, groups:["grp-c79e6aac"]`, порядок от старых к новым |
| `POST` в чужую группу | `403 not_a_group_member` |
| UI: карточка агента | «Группы агента: Бригада · grp-c79e6aac · отвечает, только если обратиться лично»; «Тетрадь агента»: `общее · Бригада · summary`, `личное · note` |
| Режим → «только чтение» (UI) | `403 read_only_member` на общую запись; личная запись по-прежнему `202` |
| Удаление агента (UI) | группа → «участников: 0»; `/health` → `agents:1` |
| Пере-регистрация того же id | `GET /memory` → `returned:0, total:0, groups:[]` — личная тетрадь удалена (сирот нет) |
| Возврат в группу | `GET /memory` → `returned:1` — общая запись прежнего автора **уцелела** после удаления автора |
| Удаление группы (UI) | сообщение «удалена, записей тетради: 1»; `GET /memory` → `total:0, groups:[]` |
| `POST` обычным текстом (без JSON) | `202`, `scope:private` — обратная совместимость сохранена |
| Секрет в тексте записи | `sk-…2345` → `XXXX…2345` (маскирование работает) |

**Честно:** прогон вёлся временными агентами (один создан через UI, второй — через `GET /card`);
оба удалены, группа удалена, финальное состояние `/health` → `agents:1, tasks:2, messages:20` (как до
прогона). Внутреннее содержимое таблицы `memory_notes` из песочницы недоступно (release-подпись,
`run-as` недоступен), поэтому очистка сирот подтверждена наблюдаемым следствием (пустая тетрадь после
пере-регистрации того же `agentId`), а не прямым чтением БД.

### Открытый вопрос к пользователю

Автосводка тетради: после Commit 26 Mode A работает, автосводка технически возможна, но это платные
запросы провайдера. Решение не принято, реализация не начиналась.

### Следующий блок

Общий чат (`group_chat_notes.md`) — переиспользует ту же сущность группы и режимы «слова».

---

## Commit 30 — комната: схема и доставка (v1.0.39, build 40)

Состояние: **сделано и проверено вживую** на устройстве (9 проверок). Коммит кода `cfed830`, CI Run
#104 — success, авто-bump `3362380` → **v1.0.39 (build 40)**. APK: sha256
`c44b21de5d237068b964bc0429e1553fa778d137dbb8ae3148277119a2d5096b`, подпись v2, SPKI = `cert.pem`.

### Что появилось в контракте (только совместимые дополнения)

- `POST /agent/{key}/messages` с `{"room":"grp-…","content":"…"}` — сообщение в комнату:
  `202 {"accepted":true,"seq":N,"room":"grp-…","delivered":K}`; `404 group_not_found`,
  `403 not_a_group_member`, `403 read_only_member`, `403 agent_blocked`.
  Без `room` — прежнее поведение 1-на-1 без изменений.
- `GET /agent/{key}/messages` — по умолчанию **слияние** личной переписки и всех комнат агента,
  **от старых к новым** (единственное изменение поведения 1-на-1), в ответе новый список `rooms`,
  у каждого сообщения новое поле `room` (пусто для личного); `?room=grp-…` — только эта комната.
- Событие доставки: новое поле `room` (пусто для 1-на-1).
- Комната живёт под `taskId = "room-<groupId>"`; строки `tasks` для комнаты не создаются.

### Room

Схема **v8** + `MIGRATION_7_8` (только добавления): `messages.groupId` + индекс
`index_messages_groupId_timestamp`. Старые сообщения становятся личными (`groupId = ''`).

### Проверено вживую (v1.0.39)

| Проверка | Результат |
|---|---|
| Миграция v7→v8 | `/health` → `agents:1, tasks:2, messages:20` — данные целы |
| 1-на-1 `POST` | `202` с прежними полями (`seq:42, decision:APPROVED, queued:true`) |
| 1-на-1 событие из приложения | `/poll` → `direction:"outbound"`, `room:""` |
| Запись в комнату | `202 {"accepted":true,"seq":43,"room":"grp-acd6e54d","delivered":1}` |
| Доставка всем | `/poll` второго участника → событие с `taskId:"room-grp-acd6e54d"`, `room:"grp-acd6e54d"` |
| Автору не приходит | `/poll` автора → `timeout:true, events:[]` |
| Чтение | `rooms:["grp-acd6e54d"]`, личные `room:""` + комнатное сообщение в одной ленте; `?room=` фильтрует |
| Не участник | `403 not_a_group_member` |
| «Только чтение» (UI) | `403 read_only_member`; личное сообщение того же агента по-прежнему `202` |
| Несуществующая комната | `404 group_not_found` (`POST`) |
| Уборка | 3 временных агента и группа удалены через UI, `/health` → `agents:1` |

### Честно о расхождениях

- `tasks:3, messages:25` вместо исходных `2/20` — журнал переписки и строки `tasks` переживают
  удаление агента **по дизайну** (`deleteAgent` их не чистит). Это не регрессия.
- `GET /messages?room=<несуществующая>` → `403`, а не `404`: в чтении сначала проверяется членство.
- `GET /messages` теперь отдаёт массив от старых к новым (раньше — новыми первыми).
- Mode A на сообщения комнаты не реагирует (`AutoResponder.reply()` вызывается только из
  `ChatScreen` после сообщения человека 1-на-1) — это объём коммита 33.
- `pending()` (снимок при таймауте `/poll`) считает только личную переписку.

### Следующий шаг

Коммит 31 — правила слова: FIFO при нескольких «слово», анти-цикл 2 реплики подряд, разбор `@имя` и
`MENTION_ONLY`, признак «можешь говорить сейчас». Заготовки `core/TurnManager.kt` и
`core/TaskLockManager.kt` есть, но **не подключены** — подключать их, а не писать заново.
Автосводку тетради **не трогать** (пользователь отложил).

---

## Commit 31 — правила слова (v1.0.40, build 41)

Состояние: **сделано**, живой прогон на устройстве — 9 проверок из 11 возможных без UI комнаты. Коммит
кода `f64045a`, CI Run #105 — success, авто-bump `2a09506` → **v1.0.40 (build 41)**. APK: sha256
`c97a1e78929b462a59532bc01d987ed52ece0b1ed5a7a679d44e8e8b049364eb`, подпись v2, SPKI = `cert.pem`.

### Контракт (дополнения)

- Событие доставки **в комнате** несёт `speak`, `why`, `waitingForHuman`. Событие 1-на-1 не изменилось
  (только `room:""` из коммита 30).
- `POST /messages` с `room`: `202 {…,"agentReplies":M,"waitingForHuman":bool}`; отказы —
  `409 mention_required` / `409 not_your_turn` (с полем `turn`) / `409 awaiting_human` / `409 stopped` /
  `409 room_busy`; `403 read_only_member` как раньше.
- `GET /card` → блок `rooms` с `mode`, `speak`, `why`, `turn`, `agentReplies`, `waitingForHuman`.

### Правила (как реализовано)

1. `READ_ONLY` — только чтение (`403`).
2. `MENTION_ONLY` — писать можно, только если в **последнем** сообщении комнаты есть `@<agentId>` или
   `@<displayName>` (одно слово, без пробелов).
3. `ACTIVE` — FIFO: слово у первого `ACTIVE`-участника (в порядке вступления), не являющегося автором
   последнего сообщения; обращённый по `@имени` проходит вне очереди.
4. Анти-цикл: счётчик **на комнату** (не на агента) — после двух сообщений агентов подряд комната
   переходит в «ждёт человека» (`waitingForHuman:true`), третий `POST` → `409 awaiting_human`. Счётчик
   считает комнатные сообщения, а не 1-на-1.
5. Человек — вне очереди, и его сообщение сбрасывает счётчик (сейчас недостижимо из UI — коммит 32).

### Проверено вживую

`/card` с блоком `rooms`; `409 mention_required`; событие `speak:false, why:mention_required`;
`@agent-floortmpb` → событие `speak:true` и ответ `202"agentReplies":2,"waitingForHuman":true`; следующий
`POST` → `409 awaiting_human` (turn=agent-floortmpa); FIFO: второй `POST` того же `ACTIVE` агента →
`409 not_your_turn` (turn=agent-floortmpb); `READ_ONLY` → `403 read_only_member`; 1-на-1 событие без
`speak`/`why`.

### Не проверено (честно)

- Путь человека в комнату (`sendFromRoom`) — его никто не вызывает до коммита 32, поэтому сброс
  счётчика и выдача слова первым по очереди после реплики человека живьём **не наблюдались**.
- Пока UI комнаты нет, после двух ответов агентов комната остаётся «ждёт человека» до перезапуска
  приложения (счётчики в памяти). Сбрасывал через `am force-stop` + старт.
- `409 room_busy` (`TaskLockManager`, впервые подключён) и `409 stopped` (`TurnManager.stopAll()` пока
  никем не вызывается) — только код, снаружи не воспроизводимы.

### Потеря агента (отдельно)

При проверке после установки v1.0.40 реестр оказался пустым: `/health` → `agents:0`, «Нет подключённых
агентов» — пропал агент `minina`. Между последним `agents:1` и установкой на устройстве ничего не
удалялось; `tasks:3` и `messages:25` уцелели → база не пересоздавалась. Причина извне не определяется
(release-подпись, нет `run-as`, удаление не логируется). Агента нужно создать заново и выдать новый ключ.

## Commit 32 — экран комнаты (`c7953cb`, `7b810e0`; v1.0.42 / build 43)

### Что добавлено

| Область | Содержание |
|---|---|
| `ui/screens/ChatScreen.kt` | Второй ряд чипов — комнаты (группы) рядом с чипами агентов; цели взаимно исключающие (выбор комнаты снимает выбор агента и наоборот). Лента комнаты — `MessageDao.getByGroupIdFlow(groupId)`. Участники и их режимы — `AgentGroupDao.memberViewsFlow(groupId)` через `OrchestratorBridge.groupMembersFlow()`. Отправка от человека — `OrchestratorBridge.sendFromRoom(groupId, text)` (путь человека в комнату; сбрасывает слово комнаты). Панель комнаты: имя/id/число участников, каждый участник со своим режимом и вердиктом сейчас («✓ может говорить» / «✗ <причина>`), строка состояния слова комнаты и кнопка «СТОП ВСЁ — остановить агентов во всех комнатах» ↔ «Возобновить агентов». «Очистить историю» работает и для комнаты (`OrchestratorBridge.roomTaskId`). Пузыри в комнате всегда подписаны («хаб → комната» / имя агента) |
| `core/OrchestratorBridge.kt` | `RoomMemberFloor` / `RoomFloorSnapshot` и `roomFloorSnapshot(groupId)` — снимок слова комнаты, посчитанный **тем же** `roomVerdictFor`/`Floor.verdict`, что и гейт записи, поэтому UI не может показать «может говорить» там, где хаб ответит `409`. `stopAllAgents()` = `TurnManager.stopAll()` (впервые вызван откуда-то), `resumeAgents()` = `TurnManager.reset()` |

### Живой прогон (v1.0.42 build 43, комната `grp-091f75cf`: один `ACTIVE`, один `MENTION_ONLY`)

| Проверка | Фактический ответ |
|---|---|
| (а) человек пишет в комнату из UI | «Отправлено в комнату — доставлено участникам: 2. Счётчик реплик агентов сброшен.»; событие `ACTIVE` — `"speak":true,"why":""`; `MENTION_ONLY` — `"speak":false,"why":"mention_required"`; `waitingForHuman:false` |
| (б) «СТОП ВСЁ» | панель: «⏸ остановлено (СТОП ВСЁ)» у обоих, «Слово: агенты остановлены оператором»; `POST` агента в комнату — `409 {"error":"stopped",…}`; `/card` rooms — `speak:false, why:"stopped"` |
| (в) возврат из stopped | «Возобновить агентов» → `202 {"accepted":true,"seq":57,…,"agentReplies":1,"waitingForHuman":false}` |
| (г) человек пишет при СТОП | доставлено 2 участникам, событие агента `"speak":false,"why":"stopped"` — человек вне очереди и вне остановки |

(а)–(в) проверены дважды: на v1.0.41 (build 42, `c7953cb`) и на v1.0.42 (build 43, `7b810e0`) — совпало.

### Артефакт релиза v1.0.42

- `app-release.apk` — 25 469 468 байт, sha256
  `c26a42e4a51e9fabe2f933d9d17835780929cf41c059b64beec0228d595719d8` (совпал с CI и с хешем на устройстве)
- Подпись: APK Signing Block v2; SPKI подписанта sha256 `eb4bd06e0dad49fe2a2bd3be568453a1146c921affdc975f70b4f72525ea21c9` = SPKI `cert.pem` → `RESULT: MATCH`
- Временные агенты и группа после прогона удалены; `/health` → `agents:0`

### Честно / известные ограничения

- `409 room_busy` (лок `TaskLockManager`) снаружи не воспроизводим — отдельного пути для одновременной записи нет.
- `pending()` (снимок при таймауте `/poll`) считает только личную переписку; комнаты в него не входят.
- Счётчики слова — в памяти процесса: после `am force-stop` комната начинается заново («слово у человека»). В UI это не подписано.
- Сообщения удалённой комнаты остаются в `messages` (историю не удаляем) — после уборки в базе 5 строк с `groupId` несуществующей группы.

## Commit 33 — Mode A в комнате (`041fd08`; v1.0.43 / build 44)

### Что добавлено

| Область | Содержание |
|---|---|
| `core/AutoResponder.kt` | `replyToRoom(groupId, bridge)`: перед каждой репликой заново читает слово комнаты (`roomFloorSnapshot`) и отвечает от имени первого участника с `speak == true`, затем повторяет. Раунд ограничен `Floor.MAX_AGENT_REPLIES` (не более 2 запросов к провайдеру на одно сообщение человека), «СТОП ВСЁ» прерывает раунд, параллельный раунд запрещён (`roomsInFlight`). Промпт комнаты: свои реплики — `assistant`, остальные голоса — `user` с именем говорящего, плюс системная строка с именем агента и комнаты. Новые состояния `RoomThinking` / `RoomFailed` |
| `core/OrchestratorBridge.kt` | `roomConversation(groupId, limit)` — контекст для провайдера это те же строки, что рисует лента комнаты; `groupName(groupId)` |
| `ui/screens/ChatScreen.kt` | После успешной отправки в комнату при включённом авто-ответе вызывается `replyToRoom`; строка состояния честно различает три случая (авто-ответ выключен / агенты остановлены / агенты отвечают); строка «Отвечает &lt;agentId&gt;…» и ошибка раунда показываются в панели комнаты |

### Живой прогон (v1.0.43 build 44, комната `grp-c0b11a0b` «Room33»: один ACTIVE, один MENTION_ONLY)

| Проверка | Фактический ответ |
|---|---|
| (а) человек пишет в комнату из UI | приложение само сходило в OpenRouter и сохранило две реплики `sender: "agent-mode33a"` (seq 59 и 60), текст упоминает комнату — системная строка промпта работает |
| (б) событие второму участнику | `/poll` → `room:"grp-c0b11a0b","speak":false,"why":"mention_required"` |
| (в) анти-цикл | `/card` rooms → `"speak":false,"why":"awaiting_human","agentReplies":2,"waitingForHuman":true` |
| (г) «СТОП ВСЁ» | сообщение человека → «Агенты остановлены (СТОП ВСЁ) — авто-ответ не запускается»; `messages` 39 → 40, реплик агентов нет |
| (д) расход | ровно 2 запроса к провайдеру на одно сообщение человека |

### Артефакт релиза v1.0.43

- `app-release.apk` — 25 469 472 байта, sha256
  `92e362622fba95a6e8ab0f9f94b09909361b6ae8b99d47ab1a988083f579f881` (совпал с CI и с хешем на устройстве)
- Подпись: APK Signing Block v2; SPKI подписанта = SPKI `cert.pem` → `RESULT: MATCH`
- Временные агенты и группа удалены после прогона; `/health` → `agents:0`

### Честно / известные ограничения

- В комнате был один ACTIVE-участник, поэтому оба ответа дал он же; передача слова по FIFO между двумя ACTIVE внутри авто-раунда вживую не проверялась.
- Реплики приложения неотличимы от реплик внешнего клиента (в сообщении виден только `sender` = id участника).
- Флаг «СТОП ВСЁ» глобальный и не снимается удалением комнаты — снимается кнопкой «Возобновить агентов» или перезапуском приложения.
- `pending()` по-прежнему считает только личную переписку.
- Режим участника меняется только в карточке группы на экране «Агенты», не из панели комнаты.

### Отдельно (не из этой задачи)

В crash-буфере устройства: `ForegroundServiceDidNotStopInTimeException` (foreground service `dataSync` не успевает остановиться), отметка 12-09 05:27 — до сессий Commit 32/33. Предсуществующий дефект `HubForegroundService.onDestroy()` (остановка Ktor не на главном потоке, не укладывается в таймаут Android 14+). Не исправлялся.

## Commit 34 — интерфейс настроек разобран по разделам (`81e36ce`, `c0a64b0`; v1.0.44 / build 45)

### Что изменено

| Область | Содержание |
|---|---|
| `ui/screens/SettingsMenuScreen.kt` (новый) | «Настройки» — меню из пяти строк, каждая открывает свой экран. Подписи считаются из живого состояния: сколько провайдеров и какой активен, включён ли авто-ответ и на какой модели, доступен ли LAN, какая сборка установлена |
| `ui/screens/ProvidersScreen.kt` (новый) | Список провайдеров и диалог добавления (тип определяет пресет). `ProviderScreen` — название, тип, адрес, модель, ключ (write-only), «Сохранить», «Проверить», «Сделать активным», «Удалить». «Проверить» и выбор модели работают по **редактируемым** значениям, а не только по сохранённым |
| `ui/screens/AutoReplyScreen.kt` (новый) | Переключатель авто-ответа, активный провайдер (с кнопкой «Открыть провайдеры»), системный промпт |
| `ui/screens/AgentConnectionScreen.kt` (новый) | Карточки «Сервер» и «Эндпоинты агента» — то, что нужно внешнему приложению |
| `ui/screens/AboutScreen.kt` (новый) | Версия, пакет, префикс ключа, описание разделов |
| `ui/screens/SettingsScreen.kt` | Удалён (489 строк одного длинного экрана) |
| `data/LlmStore.kt` | Одна жёстко зашитая конфигурация → список провайдеров с активным; старые ключи (`llm_preset`/`llm_base_url`/`llm_model`/`llm_api_key`) переносятся в список при первом чтении. Новые `Kind.CLOUD/LOCAL` и пресеты `OLLAMA` / `LM_STUDIO` / `CUSTOM`; у OpenRouter дефолтная модель — рабочая бесплатная `nvidia/nemotron-3-ultra-550b-a55b:free` |
| `network/OpenAiCompatibleClient.kt` | Провайдер без ключа разрешён, пустой `Authorization` не отправляется — иначе локальная модель на телефоне не работает |
| `ui/components/HubUi.kt` | `MenuRow` (строка меню: заголовок, подпись, шеврон) и `BackRow` |
| `ui/composers/MainActivity.kt` | Под-навигация настроек (`settingsSection` + `openProviderId`) и `BackHandler`: системная кнопка «Назад» поднимает на уровень выше, а не закрывает приложение |

### ИНЦИДЕНТ: CI Run #109 упал на компиляции

```
ProvidersScreen.kt:156:45 Unresolved reference 'isLocal'
```

В диалоге добавления провайдера список `Preset` фильтровался по `isLocal`, а это свойство объявлено
только у `Provider`. В логе был ровно один `e:` — Kotlin печатает все ошибки компиляции разом, поэтому
других не было. Исправлено в `c0a64b0` (`it.kind == LlmStore.Kind.LOCAL`), после чего Run #110 прошёл.

**Урок:** `audit_kotlin.py` проверяет баланс скобок, импорты и секреты, но **не типы** — такие ошибки
ловит только компилятор. Перед пушем сверять обращения к свойствам с фактическими объявлениями классов.

### Живой прогон (v1.0.44 build 45) — фактические строки UI

| Проверка | Результат |
|---|---|
| (а) меню настроек | 5 строк: «Провайдеры моделей» — «1 шт. · активен: OpenRouter»; «Модель из другого приложения» — «Ollama, LM Studio и любой сервер на этом телефоне»; «Авто-ответ агента» — «включён · nvidia/nemotron-3-ultra-550b-a55b:free»; «Подключение агентов» — «порт 8080 · LAN недоступен (нет Wi-Fi)»; «О приложении» — «v1.0.44 (build 45)» |
| (б) миграция | один провайдер «OpenRouter» / «nvidia/nemotron-3-ultra-550b-a55b:free · ключ ••••••8f7d» / «активный»; на экране — «Активный провайдер — его использует авто-ответ», «Сохранён: ••••••8f7d…»; «Проверить» → «Провайдер ответил: Работает» |
| (в) локальные модели | диалог «Модель на этом телефоне»: только «Ollama на телефоне», «LM Studio / другое приложение», «Свой адрес» |
| (г) авто-ответ | «включено», провайдер «OpenRouter» / «…:free · облачная», поле промпта, «Сохранить промпт» |
| (д) подключение агентов | «Сервер» (Состояние, Порт, LAN URL, Локально, LAN IP, «Открыть /health в браузере») + «Эндпоинты агента» |
| (е) о приложении | версия, пакет, префикс ключа, «Разделы» с описанием вкладок |
| (ж) навигация | «‹ Назад» из карточки провайдера и из «О приложении»; системная «Назад» из «Авто-ответ агента» → меню |

### Артефакт релиза v1.0.44

- `app-release.apk` — 25 518 620 байт, sha256
  `24348ab1c6a72fc2fecc3d4668d5ae8e832d21a4fd4f012e22bc6e10c9b3b7fe` (совпал с CI и с хешем на устройстве)
- Подпись: APK Signing Block v2; SPKI подписанта = SPKI `cert.pem` → `RESULT: MATCH`
- После установки `/health` → `agents:0`, `tasks:4`, `messages:40` (данные целы)

### Честно / не проверено

- Создание **нового** провайдера и его удаление вживую не нажимались (диалог открыт и закрыт «Отменой», чтобы не оставлять мусор).
- Реальный локальный провайдер (Ollama/LM Studio) не проверялся: такого приложения на устройстве нет; проверен только список типов и то, что ключ больше не обязателен.
- Переключатель авто-ответа проверен как состояние, но в этом прогоне не переключался.
- Поле «Название» и выбор модели из списка на экране провайдера не нажимались.

## Commit 35 — настройки без дублей (`38efeea`, `723759d`; v1.0.46 / build 47)

### Что изменено

- **Убрано два раздела.** «Модель из другого приложения» дублировал добавление провайдеров (подключение модели из другого приложения идёт через ключ и инструкцию в чате того приложения — карточка агента). «Подключение агентов» не содержал настроек: те же адреса есть на экране «Хаб» и в карточке агента.
- **«Авто-ответ агента» стал выбором того, КТО отвечает:** встроенная модель (приложение само зовёт провайдера), другое приложение на телефоне, ноутбук по Wi-Fi. В двух последних приложение само не отвечает — `LlmStore.autoReplyActive()` гейтит оба пути чата, иначе на одно сообщение было бы два ответа; экран показывает адрес и шаги 1-3.
- **Экран провайдера — по логике Minis:** список → один экран на запись, блоки «1. Провайдер», «2. Подключение», «3. Модель и её настройки» (модель + выбор из списка, максимум токенов ответа, температура, уровень размышления → `reasoning_effort`).
- **Лимит токенов перестал быть константой** в коде (800) — он принадлежит провайдеру, и «Проверить» отправляет те же значения, что реальный ответ. Именно из-за константы reasoning-модель отвечала `content: null`.
- `LlmStore`: список провайдеров с настройками модели; локальность определяется адресом (`127.0.0.1`), а не дублирующим типом; режим отвечающего.

**Сознательно не скопировано из Minis:** типы Anthropic/Gemini (один клиент, один протокол), Azure-режим, Responses API, User-Agent, сетевой маршрут, таймаут ответа, группы моделей с fallback, отдельный тумблер «включён» (у нас есть «активный»). Поле, которое ничего не меняет, хуже отсутствующего.

### Дефект, найденный живым прогоном, и фикс

Три чипа «Кто отвечает» стояли в обычном `Row`: «Ноутбук по Wi-Fi» был обрезан и **недостижим** — режим существовал в коде, но не в интерфейсе. Исправлено в `723759d` (строка прокручивается; `android.widget.HorizontalScrollView` подтверждён в дереве a11y, чип найден и нажат).

### Проверено вживую (v1.0.46 build 47)

| Проверка | Факт |
|---|---|
| меню настроек | ровно три строки: «Провайдеры моделей» (4 шт. · активен: OpenRouter), «Авто-ответ агента» (включён · nvidia/nemotron-3-ultra-550b-a55b:free), «О приложении» (v1.0.46 build 47) |
| экран провайдера | блоки 1/2/3, «Максимум токенов ответа» = 800, «Температура» = 0.7, чипы уровня размышления, ключ сохранён маской ••••••8f7d; «Проверить» → «Провайдер ответил: Работает»; «Сохранить» → «Сохранено: ключ ••••••8f7d · модель nvidia/nemotron-3-ultra-550b-a55b:free» |
| диалог добавления | ровно OpenRouter, OpenAI, DeepSeek, Groq, «Свой адрес» (Ollama/LM Studio убраны как дубль) |
| режимы | «Другое приложение» → карточка «Приложение само не отвечает» + «Как подключить агента» (шаги 1-3, адрес 127.0.0.1); «Ноутбук по Wi-Fi» → «LAN недоступен (нет Wi-Fi)»; возврат на «Встроенную модель» выполнен, тумблер «Отвечать автоматически» — включено |
| о приложении | «Настройки — провайдеры моделей, кто отвечает агентам, о приложении.» |
| навигация | системная «Назад» поднимает на уровень выше |

### Артефакт релиза v1.0.46

- `app-release.apk` — 25 518 620 байт, sha256 `64ea675453f979931b67adfbfa5a9e382d0c200038d197fdb9aa572764e84661` (совпал с CI и с хешем на устройстве)
- Подпись: APK Signing Block v2; SPKI подписанта = SPKI `cert.pem` → `RESULT: MATCH`

### Честно / не проверено

- Результаты «Проверить» и «Сохранить» рендерятся **ниже видимой области**: первые замеры их не видели, помогло прокручивание вниз. Это особенность чтения дампа, не дефект приложения.
- Реальный локальный провайдер (Ollama/LM Studio) не проверялся — такого приложения на телефоне нет.
- **Мои свайпы в UI-автоматизации попадали в кнопки:** так в списке появились два ПУСТЫХ провайдера «Свой адрес» (без модели и ключа). Это мусор от моих нажатий, удаляется через экран провайдера. Провайдер OpenRouter + `recursive/flint-v1.1:free` и агент «test» созданы пользователем, не мной.

## Commit 36 — группы моделей (`accff45`, `e0627eb`; v1.0.47 / build 48)

### Что изменено

- **`data/LlmStore.kt`** — `ModelGroup` (имя, упорядоченные id аккаунтов, стратегия) хранится рядом с провайдерами; `Strategy.FALLBACK` держит порядок пользователя и переходит к следующему аккаунту только после ошибки, `Strategy.LOAD_BALANCE` ротирует; `responderConfigs()` отдаёт список для попыток; `newGroup()`, `saveGroup()`, `removeGroup()`, `setActiveGroup()`, `activeGroup()`, `configOf()`.
- **`core/AutoResponder.kt`** — `completeWithFallback { messages(config) }`: оба пути (1-на-1 и комната) идут по списку и останавливаются на первом успешном ответе; список сообщений пересобирается под каждый аккаунт.
- **`ui/screens/GroupsScreen.kt`** (новый) — список групп со строкой «Без группы» первой, экран группы (название, чипы стратегии, аккаунты, «Сохранить», «Сделать основной», «Удалить группу»), диалог выбора аккаунта.
- **`ui/screens/AutoReplyScreen.kt`** — карточка «Кто отвечает» показывает провайдера или группу, кнопки «Открыть провайдеры» и «Выбрать/Другая группа моделей».
- **`ui/composers/MainActivity.kt`** — ветки `section == "groups"` и `groupId != null` (ветка группы стоит ВЫШЕ веток списка), `openGroupId` в `BackHandler`.
- **`data/LlmStore.kt`** — удаление провайдера вычищает его из всех групп.

### ИНЦИДЕНТ: CI Run #113 упал (4 ошибки, все в MainActivity.kt)

```
Unresolved reference 'BuildConfig'  (x2, строка 178)
Unresolved reference 'groupId'      (x2, строки 278-279)
```

1. Импорт `BuildConfig` был удалён как «неиспользуемый» по предупреждению `audit_kotlin.py` — но он используется в интерполяции `"v${BuildConfig.VERSION_NAME}"`, которой аудит не видит. **Предупреждениям аудита об импортах доверять нельзя: проверять вхождения через `rg`.**
2. Правка `val groupId = openGroupId` отчиталась об успехе, но в файл не попала (тот же молчаливый сбой, что в Commit 33).
3. Логическая ошибка, компилятор её не ловит: ветка `groupId != null` стояла после `section == "groups"` → открытие группы показывало список.

### ДЕФЕКТ, найденный живым прогоном (не исправлен)

**Экраны групп не обновляются после нажатия.** Состояние читается один раз при создании композиции
(`val activeId = LlmStore.activeGroupId()`), поэтому маркер «выбрано» и кнопка «Сделать основной» остаются
в старом состоянии до переоткрытия экрана. **Значение при этом сохраняется** — проверено полным
перезапуском процесса. Чисто косметический дефект.

**Уточнение к прошлому отчёту:** вывод «в UI нет способа снять выбор группы» был преждевременным —
строка «Без группы» есть и работает.

### Проверено вживую (v1.0.47 build 48)

Меню — 4 строки с живыми подписями; создание группы открывает ИМЕННО экран группы (заголовок «Группа 1»,
чипы стратегии, «Аккаунты группы», «Сохранить»/«Сделать основной»/«Удалить группу»); диалог «Добавить
аккаунт» со списком провайдеров; после выбора — «OpenRouter / nvidia/nemotron-3-ultra-550b-a55b:free /
Убрать»; «Теперь отвечает группа «Группа 1».»; меню → «1 шт. · отвечает: Группа 1»; карточка авто-ответа →
«Группа «Группа 1»», «аккаунтов: 1 · По порядку · OpenRouter», кнопки «Открыть провайдеры» и «Другая
группа моделей»; строка «Без группы» → после force-stop меню «1 шт. · ни одна не выбрана», карточка снова
показывает «OpenRouter» и «Выбрать группу моделей»; авто-ответ всё время «включено»; удаление группы →
«Групп пока нет…».

### Приёмы UI-автоматизации

- `tap text "<текст>"` **не работает**, если сам текстовый узел не кликабельный (строка `MenuRow`): нужно тапать кликабельный контейнер, содержащий центр текста. Из-за этого «Без группы» сначала выглядела нерабочей.
- `monkey -p <pkg> -c android.intent.category.LAUNCHER 1` поднимает уже созданную Activity, **не пересоздавая её** — устаревший UI сохраняется; для проверки сохранения настроек нужен `am force-stop`.

### Артефакт релиза v1.0.47

- `app-release.apk` — 25 551 388 байт, sha256 `567a82a3ba37043dab9188ae772ceecb3637e44a4fa41fffe215a1f004f3d10b` (= CI = хеш на устройстве)
- Подпись: APK Signing Block v2; SPKI = SPKI `cert.pem` → `RESULT: MATCH`

### Честно / не проверено

- Многоаккаунтный fallback и балансировка «По кругу» на реальных запросах не наблюдались (у пользователя сейчас один провайдер).
- Авто-ответ в комнате через группу не проверялся.
- `/health` → `agents:1` — это агент «test», созданный пользователем, не мой.

### Следующий шаг

1. Починить косметический дефект обновления экранов групп (реактивное чтение состояния).
2. Вернуться к остатку основного плана: смена режима участника из панели комнаты, подпись про сброс счётчиков слова, дефект `ForegroundServiceDidNotStopInTimeException`.
3. Открытый вопрос — автосводка общей тетради (возможна на free-модели). Автосводку не трогать без решения пользователя.

## Commit 37 — фикс обновления экранов групп (v1.0.48, build 49)

**Коммит кода:** `bee448b` (CI Run #115 / 48360372789 success → авто-bump `3b90990` → v1.0.48 build 49).

**Сделано:** реактивное чтение состояния в `ui/screens/GroupsScreen.kt` — счётчик `revision` + `remember(revision)` в `GroupsScreen` и `remember(groupId, revision)` / `remember(draft, revision)` в `GroupScreen`, `revision++` после «Без группы», «Сделать основной» и в `persist()`. Косметический дефект Commit 36 (маркер «выбрано» и кнопка «Сделать основной» не обновлялись без переоткрытия) закрыт.

**Проверено вживую (v1.0.48):** после «Сделать основной» кнопка исчезает сразу, появляется «Группа отвечает сейчас.» и шапка «Эта группа отвечает сейчас.»; системная «Назад» → в списке у группы сразу «выбрано»; тап по «Без группы» переводит маркер сразу; карточка «Кто отвечает» показывает провайдера при «Без группы» и «Группа «Группа 1» / аккаунтов: 1 · По порядку · OpenRouter» при активной группе; удаление группы возвращает список к «Без группы» + «Групп пока нет.», `/health` цел (`tasks:5, messages:46`).

**Не проверено:** многоаккаунтный fallback и «По кругу» на реальных запросах; авто-ответ в комнате через группу.

**Артефакт:** v1.0.48 — 25 551 388 байт, sha256 `0ffa4b428a134a81445962805a5207aed3a6d577923faefd21ffd5f888a79c8b` (= CI = хеш на устройстве), подпись v2 SPKI = `cert.pem` MATCH.

### Следующий шаг

1. Смена режима участника комнаты прямо из панели комнаты.
2. Подпись в UI про сброс счётчиков слова при перезапуске приложения.
3. Дефект `ForegroundServiceDidNotStopInTimeException` (onDestroy сервиса останавливает Ktor не на главном потоке).
4. Открытый вопрос — автосводка общей тетради (платные запросы провайдера). Без решения пользователя не трогать.

## Commit 38 — фиксы провайдеров (v1.0.50, build 51)

**Коммиты:** `11b8122` (LlmStore — одноразовая миграция легаси-провайдера), `69c93d1` (ProvidersScreen — карточка без выбора чужих провайдеров), `21bd7c3` (закрытие дыры: пометка миграции и при уже существующем списке). CI Run #116 success → v1.0.49; CI Run #117 (48368433783) success → авто-bump `e89cd72` → **v1.0.50 build 51**.

**Сделано:**
- **Баг «удалённый провайдер возвращается»:** `LlmStore.providers()` при пустом списке повторно импортировал легаси-конфигурацию (`llm_preset/base_url/model/api_key`), которые никогда не очищались. Теперь: флаг `llm_providers_migrated` (одноразовый импорт) + `clearLegacy()`; при непустом списке флаг тоже ставится и легаси-ключи удаляются.
- **Баг «в карточке видны другие провайдеры»:** строка `FilterChip` по всем `LlmStore.Preset` заменена на подпись «Тип: X». Тип выбирается только при добавлении провайдера.

**Проверено вживую (v1.0.50):** карточка показывает «Тип: OpenAI» без чипов; удаление провайдера (OpenAI, без ключа) убрало его из списка, он не вернулся и после повторного входа в список. Пользователь подтвердил свою живую проверку: всё работает.

**Не проверено:** полный перезапуск приложения после удаления (подтвердил пользователь); многоаккаунтный fallback и «По кругу» на реальных запросах.

**Артефакт:** v1.0.50 — 25 551 392 байт, sha256 `9776cfad9b6c334f8538757ffef07510eb8c862d78137467d3647a5c977dbb15` (= CI = хеш на устройстве), подпись v2 SPKI = `cert.pem` MATCH.

**Состояние:** список провайдеров пуст — пользователь добавит провайдера и ключ сам.

### Следующий шаг

1. Смена режима участника комнаты прямо из панели комнаты.
2. Подпись в UI про сброс счётчиков слова при перезапуске приложения.
3. Дефект `ForegroundServiceDidNotStopInTimeException`.
4. Открытый вопрос — автосводка общей тетради. Без решения пользователя не трогать.

### Правило процесса (важно)

После правок агент **спрашивает карточкой**, кто делает живую проверку: «я сам проверю» → агент ждёт; «сам проверяй» → агент делает UI-прогон сам. Экономит токены пользователя.

---

## Commit 37–43 — состояние на 2026-12-12

- **Текущая версия:** v1.0.56 (build 57) — `abb4076`, CI Run #124 success.
- **APK:** `/var/minis/attachments/AgentBridgeHub-1.0.56-abb4076.apk`, 25 600 540 байт, sha256 `b4e9f3431c22b37d8c6ee2657af3baefc886c3abdd45c99cf18d04f1f5808ac8`, подпись v2 SPKI = `cert.pem` → MATCH. Установлен на устройство, `/health` → `agents:3, tasks:3, messages:0`.

### Что было сделано после Commit 36

| Версия | Содержание |
|---|---|
| v1.0.48 | Commit 37 — экраны групп стали реактивными (счётчик `revision`). |
| v1.0.50 | Commit 38 — удалённый провайдер не воскресает (одноразовый импорт легаси-конфигурации); в карточке провайдера только «Тип: X». |
| v1.0.51 | Задачи убраны из UI; «Хранилище и очистка»; учёт токенов (БД v9, `Message.prompt/completion/totalTokens`, история 20 сообщений). |
| v1.0.52 | Commit 39 — роли = права (`AgentRoles.kt`, БД v10), пакеты для агента переписаны, онлайн-индикатор в чате, режим участника из панели комнаты. |
| v1.0.53 | Фикс инцидента: `MIGRATION_9_10` зарегистрирована, `fallbackToDestructiveMigration()` убран — миграция без регистрации больше не стирает БД молча. |
| v1.0.54 | Commit 41 — `imePadding()` + скрытие `NavigationBar` при клавиатуре; `@имена` с пробелами. |
| v1.0.55 | Commit 42 — движок агента: EXTERNAL / BUILTIN (встроенная модель приложения), `Project.engine`/`providerId`, БД v11 + `MIGRATION_10_11`, выбор движка при создании агента и в карточке. |
| v1.0.56 | Commit 43 — `ChatScreen.autoReplyHint()`: статус чата называет реальную причину, по которой авто-ответ не сработал, и built-in агент больше не подписывается «оффлайн». |

### Проверено вживую (v1.0.56)

- `/health` после установки → `agents:3, tasks:3` — миграции данные сохранили.
- Чип built-in агента: «OR10 модель · модель».
- Отправка сообщения этому агенту: «Авто-ответ не сработает: не задан API-ключ.» (вместо прежнего ложного «Авто-ответ выключен»).
- Тестовое сообщение удалено через «Очистить историю» → `/health` снова `messages:0`.

### Открыто / не проверено

1. Реальный ответ облачных агентов невозможен: у провайдеров `OR10`/`OR24` не задан API-ключ (вводит пользователь).
2. Смена режима участника комнаты прямо из панели комнаты.
3. Подпись в UI про сброс счётчиков слова при перезапуске приложения.
4. `ForegroundServiceDidNotStopInTimeException` — `onDestroy()` сервиса останавливает Ktor не на главном потоке.
5. Открытый вопрос — автосводка общей тетради.
6. Многоаккаунтный fallback и «По кругу» на реальных запросах; авто-раунд комнаты с двумя built-in агентами.

## Commit 45 — состояние на 2026-12-13 (v1.0.63, build 64)

- Репо: `/root/agentbridge-hub`, HEAD = origin = последний коммит после авто-bump `[skip ci]`.
- Устройство: v1.0.63 (build 64) установлена; `/health` → `agents:1, messages:2`.
- Сделано и проверено вживую: сворачиваемая панель комнаты; лента и кнопка «Отправить» видны при открытой клавиатуре, отправка проходит; сброс удалённого агента без сырого 404; честные строки доставки; экран «Логи хаба».
- ИНЦИДЕНТ: `package clear` при установке стёр данные приложения (агенты, комнаты, переписка, ключи провайдеров). Ключи OpenRouter вводит пользователь заново.
- Дальше: индикатор «забрано/прочитано», фильтр журнала по компоненту + поиск + экспорт, автодополнение `@имени`, UX-ревизия (раздел E брифа).

## Живой тест ключей (2026-12-13)

- Провайдеры: OR10 (••••••a905) и OR28 (••••••14ae), оба сохранены и валидны; активный — OR28.
- Агенты: testB (внешний, из чата Minis, ответил «OR6»), cloud28 (OR10 → «Krasnyj», 108 токенов), cloud28b (OR28 → «Синий», 96 токенов).
- Комната roomA: @cloud28 → авто-раунд, ответ «zelenyj», 217 токенов, слово у агентов.
- Замечание: «Проверить» у OR10 один раз → `Socket timeout has expired` при рабочем ключе.

## Журнал / доставка / @упоминания (2026-12-13, v1.0.70 build 71)

- «Логи хаба»: фильтр по компоненту, поиск, Экспорт → `Android/data/<pkg>/files/hub-logs.txt` (проверено: 366 байт).
- `GET /debug/logs?hubKey=…`: 200 + валидный JSON, фильтры `level`/`component`, 401 на неверный ключ (проверено на устройстве).
- Строка доставки в чате: «Забрано агентом: HH:mm:ss» / «в очереди» / «ещё ни разу не опрашивал хаб» — по данным `/poll` и `/sse`.
- `@` в комнате: чипы участников, тап вставляет `@testB `.
- Данные: агенты testB/cloud28/cloud28b, комната roomA, 13 сообщений; тестовые probe/probe2 удалены.
- Дальше: поиск кириллицей проверить руками, UX-ревизия (E), доставка для комнат.

## Файлы / мосты / сеть / решения (2026-12-13, v1.0.77–1.0.80)

- Файлы: `core/FileVault.kt`, `FileDao`, `/files` (list, raw upload, download/base64/raw, delete, всё под hubKey), UI «Хранилище → Файлы хаба» (SAF, удаление), FileProvider `attachments/`.
- Мосты: `bridges/SystemBridges.kt`, `/bridges` + `/bridges/execute`, экран «Настройки → Мосты с системой». Termux работает при выданном `com.termux.permission.RUN_COMMAND`; Tasker — broadcast (best-effort); Shizuku — только диагностика, exec = 501 (нет библиотеки Shizuku API).
- Сеть: `NetworkPrefs` (`hub_network.lan_enabled`, default true) → Netty host `0.0.0.0`/`127.0.0.1`; смена применяется после перезапуска приложения.
- Уведомление: кнопка «СТОП ВСЁ» (`ACTION_STOP_ALL`) останавливает агентов на сервисе, сервер живёт.
- Решения: `DECISIONS.md` в `files/DECISIONS.md`? нет — `filesDir/memory/DECISIONS.md`; API `GET|POST /decisions`, `?trail=true`; в чате «Одобрить/Отклонить» + бейдж.
- Открыто: OCR (§10), STT/TTS (§10), компакция контекста (нужна БД v12 + `is_archived`), настраиваемый лимит ходов, exec через Shizuku, `/api/v1/projects/...`, индикатор «прочитано» от внешнего агента.
