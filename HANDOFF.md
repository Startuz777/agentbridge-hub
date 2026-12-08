# HANDOFF.md — Handoff Briefing for Next Model / Agent

## Exact state reached

- **Working directory:** `/root/agentbridge-hub`, branch `main`
- **GitHub repo:** `https://github.com/Startuz777/agentbridge-hub`
- **Phase:** Commit 27 — Тетрадь агента (личная область): хаб хранит память агента по его ключу (`GET/POST /agent/{key}/memory`, Room v6, append-only, `SecretRedactor`, `DROP_OLDEST` при 500). Разбор — в разделе «Commit 27» в конце файла. **Предыдущая фаза (Commit 26):** Mode A доведён до живого ответа на устройстве (два бага приложения: не-nullable `content` и малый бюджет токенов у «Проверить»). Шаг 4 и более раннее остаются в силе. **Ранее (Commit 24):** Шаг 4: честный LAN-адрес, самодиагностика агента, журнал ключей, счётчик авто-ОФФЛАЙН. `HubServerStatus.lanIp` стал `String?` (+`lanAvailable`), `/card` отдаёт `lanAvailable`/`lanNote`, новый `core/ConnectionCheck.kt` (кнопка «Проверить подключение»), журнал `key_events` (Room **v5** + `MIGRATION_4_5`), `HubServerRuntime.autoOfflineCount`, уточнены тексты про `timeout`, добавлен `network_security_config.xml` (cleartext только для loopback). **Проверено:** CI Run #91 (`databaseId` 48034279260, headSha `a3f2b2a`) и Run #92 (`databaseId` 48035857290, headSha `28ed1f8`) — success; релизы `v1.0.26` (build 27) и `v1.0.27` (build 28); **живой прогон §4.2 выполнен** на устройстве.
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
