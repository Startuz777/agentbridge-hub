# HANDOFF.md — Handoff Briefing for Next Model / Agent

## Exact state reached

- **Commit:** `d051c5f` — chore: bump version to 1.0.13 (build 14) [skip ci]
- **Working directory:** `/root/agentbridge-hub` on branch `main`
- **GitHub repo:** `https://github.com/Startuz777/agentbridge-hub`
- **Latest CI run:** #75 — **success**
- **Latest tag:** `v1.0.13` (versionCode=14, versionName=1.0.13) — Release created with APK + SHA-256
- **Branch:** `main` (up to date with origin/main)
- **Version model:** CI is single source of version truth; commit-back with `[skip ci]` advances version monotonically
- **Current version:** versionCode=15, versionName="1.0.14"
- **Latest changes:** real streaming SSE at /agent/{key}/sse via `respondTextWriter(ContentType.Text.EventStream, writer: suspend Writer.() -> Unit)`; periodic emission of `bridge.pending(key)` events as `data: <json>\n\n`; IOException → disconnect handling; CancellationException rethrow; no WebSocket imports in ExternalAgentServer.kt

## Files created most recently (Commit 1)

| File | Purpose |
|------|---------|
| `app/build.gradle.kts` | App build config (AGP 9.5.3, Kotlin 2.5.0, Compose BOM 2024.12.01, Room 2.8.5, Ktor 3.6.2) |
| `build.gradle.kts` | Root build config |
| `settings.gradle.kts` | Project name = "Agent Bridge Hub" |
| `AndroidManifest.xml` | Permissions, FileProvider, package queries |
| `AgentBridgeHubApplication.kt` | Application class + coroutine scope |
| `ui/composers/MainActivity.kt` | MainActivity (Compose placeholder) |
| `ui/theme/Theme.kt`, `ui/theme/Color.kt` | Compose Material3 theme |
| `data/AppDatabase.kt` | Room DB v2 (`KeyEntity`) |
| `data/HubPreferences.kt` | DataStore preferences |
| `bridges/HubForegroundService.kt` | Foreground service placeholder |
| `res/layout/activity_main.xml` | Placeholder layout |
| `res/values/strings.xml`, `themes.xml`, `colors.xml` | Resources |
| `res/xml/file_paths.xml`, `res/xml/data_extraction_rules.xml` | FileProvider paths, backup rules |
| `gradle.properties`, `.gitignore` | Gradle & VCS config |
| `STATE.json`, `PROJECT_SPEC.md`, `PROGRESS.md`, `AUDIT_LOG.md`, `HANDOFF.md` | State & spec files |

## Open items / edge cases

- **CI workflow (`.github/workflows/android-ci.yml`) not yet created** — Commit 2 candidate. Must build Release APK via GitHub Actions (local gradle blocked by PaX).
- **mipmap icons** — placeholder adaptive icons needed (`@mipmap/ic_launcher` referenced in Manifest).
- **`R.drawable.ic_hub` referenced by HubForegroundService** — placeholder vector drawable needed.
- **Shizuku API V23 Maven artifact unavailable** from Google/MavenCentral/JitPack — detection logic must use package checks; privileged actions behind user toggles.
- **Version bump protocol:** every commit bumps `versionCode +1` / `versionName` in `build.gradle.kts` via CI (`android-ci.yml`); `MainActivity.kt` reference removed from workflow (file doesn't exist — app uses `AgentBridgeHubApplication` as entry point). Once UI screens are added in Commit 7, version text can be mirrored there.
- **No APK yet** — APK comes only after CI build in a later session with APK target.

## Exact starting file & function for next model

- **File:** `app/src/main/java/com/ridmark/agentbridgehub/core/TurnManager.kt`
- **Function:** `registerTurn(agentId: String)` — manages turn limit, auto-pause, STOP ALL.
- **Next step:** Commit 4 — TurnManager, DecisionManager, TaskLockManager completed. Next: Commit 5 — UI screens (Dashboard), Ktor server/client, LLM clients, bridges (Termux/Tasker/Shizuku), voice (STT/TTS), file attachments.

## Commit 4 additions (just done)
- TurnManager.kt: consecutive-turn limit (default 3), PAUSED_FOR_USER auto-transition, STOP ALL AGENTS → STOPPED, resume/reset.
- DecisionManager.kt: APPROVED / SUPERSEDED / REJECTED statuses, record to DECISIONS.md.
- TaskLockManager.kt + AppDatabase.TaskLockDao + TaskLock entity: acquire/release locks with owner+expiry checks.
- Compose BOM 2025.10.01 fixed metadata check; security-crypto dependency added.

## Working assumptions

## Commit 2 additions (just done)
- `.github/workflows/android-ci.yml` — GitHub Actions workflow: version auto-increment (versionCode+1, versionName patch bump), `gradle assembleRelease`, APK size verify, sha256, artifact upload, GitHub Release (tag v<versionName>).
- `app/src/main/java/com/ridmark/agentbridgehub/ui/theme/Color.kt` — palette: background #0E1116, surface #161B22, raised #1F2630, accent #10B981.
- `app/src/main/res/values/colors.xml` — updated palette entries.
- `PROJECT_SPEC.md` section 12 — updated with CI workflow details.

## Working assumptions

- GitHub PAT (`GITHUB_TOKEN`) is valid with `repo` scope — verified (user `Startuz777`).
- Maven Central + Google Maven reachable from this environment — verified (HTTP 200).
- Local `./gradlew` cannot run due to PaX on Alpine PRoot Android — CI must build APKs.
---

## Commit 5 summary
- Ktor HttpClientFactory (OkHttp engine, JSON content negotiation, logging, timeouts)
- ProviderClient interface + ProviderConfig
- LlmModels: ChatMessage, ChatRequest, ChatChoice, ChatResponse, Usage, ModelInfo, ModelListResponse
- OpenAiCompatibleClient (Bearer), AnthropicClient (x-api-key), GeminiClient (x-goog-api-key)
- ProviderType enum: OPENROUTER, GEMINI, GROQ, NVIDIA_NIM, OPENAI, ANTHROPIC, DEEPSEEK, MISTRAL, CUSTOM
- AppDatabase: ProviderConfigDao added
- CI fixes: force okhttp 4.12.0, disableCompileSdkChecks, Compose BOM 2025.10.01

## Commit 7 — Mode A Compile Fixes + Packaging META-INF Duplicates (completed)
- **Goal:** Fix Mode A (Ktor/LLM client) compilation errors; resolve CI failure `DuplicateRelativeFileException: 5 files found with path 'META-INF/license/LICENSE.webbit.txt'`; green CI achieved.
- **Fixes applied:**
  - Added `ktor-client-logging` dependency in `app/build.gradle.kts`.
  - `HttpClientFactory.kt`: removed `engine { config { connectTimeout = ... } }`, fixed internal field access.
  - `ProviderType.kt`: added `displayName` values to enum constants.
  - `LlmModels.kt`: added `@kotlinxSerializable` (aliased import) to all data classes for kotlinx.serialization.
  - `AnthropicClient.kt` / `GeminiClient.kt` / `OpenAiCompatibleClient.kt`: switched from non-resolving `body<T>()` to `.bodyAsText()` + `Json.decodeFromString<>()`, fixed `ChatResponse` constructor args (4 instead of 5).
  - `LanIpDetector.kt`: removed conflicting `asSequence` extension functions; used simple while loops; handled nullable `hostAddress`.
  - Removed unused ktor-server dependencies that bring duplicate META-INF license files (`netty-codec-native-quic`).
  - CI workflow: added `--max-workers=1` to gradle command and `workers.max=1` to gradle.properties.
  - Gradle properties updated: split `org.gradle.configureondemand=falseandroid.experimental.disableCompileSdkChecks=true` into separate lines, increased JVM heap `-Xmx4g`, added `enableIncrementalResourceMerging=false`.
- **Successful CI run:** #47777101108 (conclusion: success). Version auto-incremented to code=4 / name=1.0.2.
- **State files updated:** PROGRESS.md, HANDOFF.md, STATE.json, AUDIT_LOG.md.

## Commit 8 — Mode B ExternalAgentServer.kt (completed 2026-12-07)

- **Added:** `external/ExternalAgentServer.kt` — embedded Ktor Netty server on port 8080.
  - Endpoints: `GET /health`, `GET /agent/{key}/card`, `GET /agent/{key}/poll` (Long-Polling), `GET /agent/{key}/sse` (SSE placeholder), `POST /agent/{key}/messages`.
  - All `/agent/...` endpoints gated by `HubKeyAuth.isValidHubKey(hubKey query param)`.
  - Uses `LanIpDetector.getLanIp()` and `ConnectionCard` (JSON via kotlinx.serialization).
- **Dependencies:** re-added `ktor-server-core/netty/websockets/sse:3.6.2`.
- **Packaging:** comprehensive `excludes`/`pickFirsts` for netty META-INF duplicates (license/**, INDEX.LIST, LICENSE*, NOTICE, *.kotlin_module, versions/**, native-image/**, io.netty*).
- **Green CI:** Run #47791568241 (Mode B) + Run #47792423984 (state merge).
- **Version:** versionCode=6, versionName=1.0.5.
- **State files:** PROGRESS.md, HANDOFF.md, STATE.json, AUDIT_LOG.md all updated.

## Commit 9 — ExternalAgentServer.kt Integration (in-progress)

- **Attempted:** Connected `ExternalAgentServer.kt` endpoints (`/agent/{key}/messages`, `/poll`, `/sse`) to `TurnManager`, `DecisionManager`, `TaskLockManager`, Room DAOs.
- **Obstacle:** KSP `MissingType: KeyEntity references non-present type`. Root cause: duplicate entity definitions between `Project.kt` and `AppDatabase.kt` causing unresolved types during compilation.
- **Status:** Blocked by KSP/Meta-Inf duplicate errors; Mode B not yet green CI.
- **Next:** Report status; consider whether to continue or reset.


## Commit 11 — Mode B Integration Complete (completed 2026-12-07)

- **Goal:** Fix KSP/Room build failure (KSP PROCESSING_ERROR / no such column) and finish the ExternalAgentServer → OrchestratorBridge → Room wiring; green CI achieved.
- **Completed:**
  - **AppDatabase.kt DAO column fixes** (KSP `no such column` errors):
    - KeyDao.updateLabel: `updated_at = :now` → `last_refresh_at = :now`.
    - KeyDao.updateQuotaResult: removed invalid `updated_at = :now` (KeyEntity had no such column).
    - KeyEntity: added `updatedAt: Instant = Instant.now()` field (column `updated_at` now exists).
    - TaskDao.getByTaskId: `ORDER BY created_at DESC` → `ORDER BY createdAt DESC` (Task uses camelCase columns).
    - TaskDao.updateStatus: `updated_at = :now` → `updatedAt = :now`.
  - **ExternalAgentServer.kt** rewritten to compile with Ktor 3.6.2 imports:
    - Removed non-existent imports (`TaskLockEntity`, unused `Message`, `Task`, `TaskLock`, `AppDatabase`, `DecisionManager`, `TaskLockManager`, `java.time.Instant`).
    - Added proper Ktor imports (routing, Netty, HttpStatusCode, ContentType, Json).
    - Routes restructured under `route("/agent/{key}")`: `/card`, `/poll`, `/sse`, `/messages` (WebSocket endpoint removed per task constraints — not added).
    - `/poll` calls `bridge.pending(key)`; `/messages` calls `bridge.handleMessage(key, body)` (real wiring to TurnManager/DecisionManager/TaskLockManager/Room, no stubs).
    - `/health` unchanged.
  - **HubKeyAuth.kt**: added `maskedKey(key)` helper (used for ConnectionCard token).
  - **OrchestratorBridge.kt**: fixed `dec.seq` → `dec.seqNum` (Decision field is `seqNum`).
  - Removed WebSocket block (never compiled; out of scope).
- **Green CI:** Run #47822926099 (conclusion: success). Version auto-bumped to code=10 / name=1.0.9.
- **Version:** versionCode=10, versionName=1.0.9.
- **State files updated:** PROGRESS.md, HANDOFF.md, STATE.json, AUDIT_LOG.md.


## Commit 15 — SSE Real-Data Verification + Stub Removal (completed 2026-12-07)

- **Goal:** Проверить, какие реальные данные отдаёт `OrchestratorBridge.pending(key)` и подставляются ли они в SSE-события `/agent/{key}/sse`; убрать оставшиеся захардкоженные значения; зелёный CI.
- **Результат проверки:** `/sse` уже стримил реальные данные — в `respondTextWriter(ContentType.Text.EventStream)` каждые 2000 мс вызывается `bridge.pending(key)` и пишется `data: <json>\n\n` + `flush()`. `pending(key)` читает Room: `messageDao.getByTaskId("task-$key", 100)` + `taskDao.getByTaskId("task-$key", 100)` и возвращает `{"agent":...,"status":<status задачи или "NONE">,"messages":<кол-во>,"pending":<кол-во, где sender != agentKey>}`.
- **Изменение кода:** удалена единственная заглушка — ветка `bridge == null`, отдававшая выдуманные `{"status":"checking","messages":0,"pending":0}`; теперь в этом случае отдаётся один error-эвент `data: {"agent":"<key>","error":"bridge_unavailable"}\n\n` и хендлер завершается. Обработка обрыва сохранена: `IOException` → `break`, `CancellationException` → rethrow, прочие исключения → `delay(1000)`.
- **Файл:** `app/src/main/java/com/ridmark/agentbridgehub/external/ExternalAgentServer.kt` (дифф: +13/−2 в блоке `/sse`). `/ws` не добавлялся, UI-экраны не добавлялись, версия в `build.gradle.kts` вручную не менялась.
- **Commit:** `b295c60`; CI Run **#78** (`databaseId` 47909820153) — conclusion: success.
- **Docs-коммит:** `b37ed2d`; CI Run **#79** (`databaseId` 47910900259) — conclusion: success.
- **Version (HEAD):** versionCode=18, versionName="1.0.17" (авто-bump CI → `5564f35`, `[skip ci]`). Release `v1.0.17` содержит `app-release-unsigned.apk` (25 174 878 байт).
- **Next:** замечание на будущее — `pending()` отдаёт только счётчики (`messages`, `pending`), а не тела самих сообщений; расширение схемы ответа затронет и `/poll`, поэтому в этот шаг не входило.
- **Замечание по процессу:** любой пуш в `main` запускает CI, который авто-инкрементирует версию и коммитит bump обратно (`[skip ci]`). Поэтому docs-коммит, помеченный `[skip ci]`, оставляет state-файлы синхронными с деревом; без него state-файлы сразу отстают на один билд (как было на `0ba05e0`/`677b485`).

## Commit 16 — Release APK Signing with Project Keystore (completed 2026-12-07)

- **Goal:** подпись релизного APK проектным keystore в CI, keystore вне git, пароли в секретах репозитория.
- **Keystore (файл вне репозитория):** `agentbridge-release.jks` — PKCS12 (openssl 3.3.7; `keytool` недоступен, JVM в песочнице блокируется PaX), RSA 2048, validity 10000 дней (до 2054-04-24), alias `agentbridge`, 2762 байта, SHA-256 `8f01b2872fc5853d0af1c1ed40cb28cc15142cb67ee0d329b06d2d9204a79704`. Рабочая копия: `/var/minis/shared/agentbridge/keystore/`; копии для пользователя: `/var/minis/attachments/agentbridge-release.jks`, `agentbridge-release.jks.b64`, `agentbridge-release-credentials.txt`.
- **Секреты репозитория (записаны через `gh secret set`):** `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`. Проверено `gh secret list`.
- **Gradle:** `app/build.gradle.kts` — signing из env (`RELEASE_KEYSTORE_PATH`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`, опционально `RELEASE_STORE_TYPE`, default `PKCS12`) с безопасным fallback: если чего-то нет или файла нет — релиз собирается без подписи и не падает.
- **Workflow:** decode base64 → `${RUNNER_TEMP}/agentbridge-release.jks`; сборка получает секреты через `env`; cleanup-шаг `if: always()` удаляет временный keystore; `Locate APK` предпочитает `app-release.apk` и проверяет реальную подпись; SHA-256 и ассет релиза — по подписанному файлу.
- **CI:** Run #82 (`47916352392`, headSha `f4b4051`) — success, «APK signed: true». До него: Run #80 и Run #81 — failure на валидации workflow (`secrets` в step-level `if`; `runner` в job-level `env`) — исправлено.
- **Release:** `v1.0.18` — `app-release.apk` (25 191 266 байт) + `.sha256`; SHA-256 `5b93e64f4bc5dec97cb88eba200fa133c0e5505b70ba12f70295b6cffa330d3c`.
- **Проверка подписи:** публичный ключ подписанта из APK Signing Block совпадает с публичным ключом сертификата keystore (SHA-256 SPKI `eb4bd06e0dad49fe2a2bd3be568453a1146c921affdc975f70b4f72525ea21c9`).
- **Замечания на будущее:** формат PKCS12 ⇒ `storePassword` и `keyPassword` обязаны совпадать; если keystore будет заменён на настоящий JKS, нужно задать `RELEASE_STORE_TYPE=JKS`. Если `keyPassword` не задан, Gradle берёт значение `storePassword`.
