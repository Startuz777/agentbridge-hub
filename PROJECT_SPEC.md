# PROJECT_SPEC.md — AgentBridge Hub Architectural Specification

> **Status:** Commit 1 (skeleton). This document is the source of truth for architecture, contracts, and standards. Update it whenever architecture/API changes.

## 1. Overview

**AgentBridge Hub** is a native Android application (Kotlin + Jetpack Compose + Room + Ktor) that acts as a **mobile command center, API hub, and multi-provider orchestrator**. It enables a human stakeholder (the User) and multiple AI agents to collaborate on projects inside a unified chat, with system bridges for Termux, Tasker, and Shizuku.

### 1.1 Design Goals

- **Single hub for many agents.** Local agents (OpenMinis, Lyra-Code on the phone), laptop agents over the network, and cloud LLM providers all participate in shared task threads.
- **Local-first.** Core data stays on-device (Room + app-private files). Secrets never enter the repository or cloud payloads (auto-redaction).
- **Explicit human control.** Turn caps, approval gates, and an emergency **STOP ALL AGENTS** button keep the User in charge.
- **Observable.** Every task has a monotonic `seq_num`, long-polling + SSE for live updates, and an audit log.

## 2. Tech Stack (latest stable, verified)

| Component | Version | Notes |
|-----------|---------|-------|
| Kotlin | 2.5.0 | |
| AGP | 9.5.3 | Requires Kotlin ≥ 2.2 |
| Gradle | 8.10.2 | wrapper |
| Compose BOM | 2024.12.01 | |
| Material3 | 1.3.0 | |
| Room | 2.8.5 | KSP |
| KSP | 2.0.10-1.0.27 | |
| Ktor | 3.6.2 | okhttp engine |
| DataStore | 1.1.1 | preferences |
| WorkManager | 2.10.1 | |
| compileSdk / targetSdk | 36 | |
| minSdk | 26 | Android 8.0+ |

Shizuku API V23 is declared but the Maven artifact is **not available** from Google Maven / Maven Central / JitPack at Commit 1 — detection and permission requests will use direct package checks; privileged actions are gated behind user toggles and fall back cleanly (Section 3.3).

## 3. Module Layout

```
com.ridmark.agentbridgehub
├── AgentBridgeHubApplication.kt      # DI container + coroutine scope
├── ui/
│   ├── theme/                        # Compose theme (dark, custom)
│   ├── composers/                    # MainActivity + screens (Dashboard, Settings, …)
│   └── components/                   # Reusable composables (dialogs, cards)
├── data/
│   ├── AppDatabase.kt                # Room DB (entities + DAOs)
│   ├── HubPreferences.kt             # DataStore preferences
│   └── repository/                   # Repositories
├── domain/
│   ├── model/                        # Domain models (Project, Task, Message, Lock)
│   └── provider/                     # LLM provider abstraction
├── net/
│   ├── KtorServer.kt                 # Embedded HTTP server
│   ├── routes/                       # API route handlers
│   └── provider/                     # Direct cloud LLM clients (Mode A)
├── bridges/
│   ├── TermuxBridge.kt
│   ├── TaskerBridge.kt
│   ├── ShizukuBridge.kt
│   └── HubForegroundService.kt
└── util/                             # Redaction, OCR, TTS/STT helpers
```

## 4. Room Database Schema

### 4.1 `keys` table (`KeyEntity`)

| Column | Type | Notes |
|--------|------|-------|
| id | Long PK | autoGenerate |
| project_id | String | e.g. `keypulse` |
| task_id | String | e.g. `quota-check` |
| seq_num | Long | monotonic per task |
| status | String | `PENDING`/`IN_PROGRESS`/`COMPLETED`/`FAILED` |
| http_code | Int | last HTTP status (-1 = none) |
| balance_usd | Double | |
| free_daily_requests | Int | default 20 |
| free_monthly_credits | Int | default 50 |
| used_daily_requests | Int | |
| used_monthly_credits | Int | |
| last_refresh_at | Instant | |
| created_at | Instant | |
| updated_at | Instant | |
| metadata | String? | JSON blob |

Migration 1 → 2 adds `http_code` and `balance_usd` (planned).

### 4.2 Future tables (Commit 2+)
- `projects(id, name, spec, created_at)`
- `tasks(id, project_id, spec, status, seq_counter, created_at)`
- `messages(id, project_id, task_id, seq_num, sender_type, sender_id, sender_name, sender_role, sender_device, target_mentions, summary, content, message_type, decision_status, created_at, is_archived)`
- `locks(id, scope, target_id, owner, created_at, released_at)`
- `files(id, project_id, name, mime_type, size, sha256, width, height, extracted_text, created_at)`
- `memory_docs(doc_key, content, updated_at)`
- `provider_configs(id, provider, base_url, model, role, system_prompt, has_key)`

## 5. Hub HTTP API Contract (Ktor, default port 8080)

Auth: `Authorization: Bearer <agent_api_key>` or `X-Agent-Key: <agent_api_key>`.

| Method | Path | Purpose |
|--------|------|---------|
| GET | `/api/v1/health` | server health, session state, LAN IP, bridge status, agent role |
| GET | `/api/v1/projects/{pid}/tasks/{tid}/poll?after_seq=&timeout=15` | coroutine long-poll (`withTimeoutOrNull`, clean cancel) |
| GET | `/api/v1/projects/{pid}/tasks/{tid}/context?after_seq=` | role-sliced context + messages |
| POST | `/api/v1/projects/{pid}/tasks/{tid}/messages` | post chat/question/proposal/report |
| GET | `/api/v1/projects/{pid}/files` | list files |
| GET | `/api/v1/projects/{pid}/files/{fid}` | read file (range / base64 for images) |
| POST | `/api/v1/projects/{pid}/files` | upload artifact |
| GET | `/api/v1/memory` | read memory docs |
| PUT | `/api/v1/memory/{docKey}` | update memory doc |
| POST | `/api/v1/locks` | acquire lock |
| DELETE | `/api/v1/locks/{lockId}` | release lock |
| POST | `/api/v1/bridges/execute` | Termux/Tasker/Shizuku — **501 BRIDGE_NOT_READY** before Commit 7 |

Session states: `RUNNING`, `PAUSED_FOR_USER`, `STOPPED`.

## 6. Direct Cloud LLM Providers (Mode A)

In-app HTTP clients (no third-party proxy) with per-provider config (base URL, API key, "Fetch Models" via `GET /models` with search + free/vision filters, model ID, role, system prompt):

1. OpenRouter — `https://openrouter.ai/api/v1`
2. Google Gemini — `https://generativelanguage.googleapis.com/v1beta`
3. Groq — `https://api.groq.com/openai/v1`
4. NVIDIA NIM — `https://integrate.api.nvidia.com/v1`
5. OpenAI — `https://api.openai.com/v1`
6. Anthropic Claude — `https://api.anthropic.com/v1`
7. DeepSeek — `https://api.deepseek.com/v1`
8. Mistral — `https://api.mistral.ai/v1`
9. Custom OpenAI-compatible (any Base URL + key, e.g. local Ollama/LM Studio)

When the User posts or an agent hands off, the hub dispatches to the target provider with **role-sliced context** (images for vision models) and posts the response into the thread.

## 7. External Autonomous Agents (Mode B)

- Embedded Ktor server on configurable port (default `8080`).
- Bind modes: `Local Only (127.0.0.1)` or `LAN / Multi-Device (0.0.0.0)` with auto-detected LAN IP shown in UI + agent cards.
- Connection Card per agent key: local URL, LAN URL, token, sample requests, ready-to-paste system instruction, watcher script (Python/Shell/cURL).
- Agent key lifecycle: a key is minted in the UI (`OrchestratorBridge.createAgent`), stored in Room only as a SHA-256 digest plus a mask, and its plaintext lives solely in the Keystore-backed `HubKeyStore`. `rotateKey()` replaces digest, mask and stored plaintext without touching `agentId`/`projectId`/`taskId`/`registeredAt`, so the previous key is refused from then on with `401 hub_key_mismatch`. `deleteAgent()` drops the agent row and its stored key but keeps the `tasks`/`messages` journal; a later `/card` call registers the id again as a brand-new agent.
- Liveness: `isOnline` is set by every authorised request and decays on its own — `AgentKeyDao.markOfflineIfStale` is driven by `OrchestratorBridge.decayOffline()` from `HubForegroundService` every `OFFLINE_DECAY_INTERVAL_MS` (30 s), with `OFFLINE_THRESHOLD_MS` (90 s) as the staleness cutoff, in addition to the full `markAllOffline()` reset when the hub stops.
- Two ready-to-paste texts are generated on the device, both mirroring the real contract in §5: `ConnectionPackage` (how to connect) and `AgentTaskBrief` (what to do — identity, status/seq, poll/SSE receive path, POST answer path, error codes, no WebSocket). `AgentTaskBrief` includes the hub key when `HubKeyStore` has it and otherwise emits a `<hubKey>` placeholder plus an explicit warning.

## 8. Message Schema & Turn Moderation

Message fields: `id`, `project_id`, `task_id`, `seq_num`, `sender_type` (`USER`/`AGENT`/`SYSTEM`/`SUMMARY`), `sender_id`, `sender_name`, `sender_role`, `sender_device` (`Phone`/`Laptop`/`Cloud`/`Termux`/`Tasker`), `target_mentions` (`@lyra`, `@minis`, `@laptop`, `@gemini`, `@groq`, `@user`, `@all`), `summary`, `content`, `message_type` (`CHAT`/`QUESTION`/`PROPOSAL`/`REPORT`/`DECISION`/`SYSTEM_ALERT`), `decision_status` (`NONE`/`PENDING_APPROVAL`/`APPROVED`/`SUPERSEDED`/`REJECTED`), `created_at`, `is_archived`.

- **Approve Decision** action: one-tap approve of `PROPOSAL`/`PENDING_APPROVAL` → `APPROVED`, appended to `DECISIONS.md`, execution agents notified.
- **Task/File Locks**: `LOCKED` with owner + timestamp; release on completion/handoff.
- **Turn Manager (anti-loop)**: cap on consecutive autonomous agent turns (default `2`); routing modes `@mention` / `Role Sequence`; on cap → `PAUSED_FOR_USER`.
- **STOP ALL AGENTS**: chat-header button + persistent notification → immediately halts runs (`STOPPED`).

## 9. System Bridges

### 9.1 Termux (`TermuxBridge`)
- Detect install + `com.termux.permission.RUN_COMMAND`.
- Dispatch via `com.termux.RUN_COMMAND` Intent (executable, args, cwd, background/foreground, result callback/PendingIntent).
- One-tap watcher script generation/launch in Termux.
- Command **allowlist** + user approval gate; ask User if Termux/permission missing.

### 9.2 Tasker (`TaskerBridge`)
- Outbound: `net.dinglisch.android.tasker.ACTION_TASK` with `%par1`/`%par2`.
- Inbound: local webhook endpoint + BroadcastReceiver (Wi-Fi/charging/schedule/notification) → switch network mode, start/pause service, post event to wake agents.
- Ask User if task names/variables/permissions unclear.

### 9.3 Shizuku (`ShizukuBridge`, `rikka.shizuku` API V23)
- Detect service, binder state, `moe.shizuku.manager.permission.API_V23` grant; direct request flow.
- Privileged (guarded by toggles + confirmation): one-tap `pm grant`, filtered `logcat` capture attached to thread, optional verified APK install (fallback to FileProvider installer).
- If Shizuku not running / permission not granted → ask User to start/grant rather than silently fail.

## 10. Memory, Files, Screenshots, Voice

- **Context compaction**: manual + auto (thresholds); produces `SUMMARY` message, archives old messages (`is_archived=true`) while preserving Room history.
- **Completed task cleanup**: mark `Completed`, persist outcomes to `PROJECT_MEMORY.md`/`DECISIONS.md`, archive with confirmation.
- **Memory Vault**: `PROJECT_MEMORY.md`, `DECISIONS.md`, `RULES.md`, `agent_<id>_memory.md` in app storage, indexed in Room, editable in-app.
- **Context slicing & redaction**: per-role slice; redact tokens/keys/bearer (`ghp_…`, `sk-…`, `Bearer …` → `***REDACTED***`) before sending to cloud LLMs.
- **Files**: attach `.kt/.java/.py/.js/.ts/.json/.md/.txt/.log/.xml/.gradle/.kts/.yaml/.yml/.patch/.diff/.zip` etc. Metadata + head/tail preview + size warnings + API access.
- **Images/screenshots**: attach `.png/.jpg/.jpeg/.webp`; metadata + thumbnails; expose via API (`is_image`, `mime_type`, `base64`/`data_url`); on-device OCR (ML Kit) → `extracted_text`, "Extract Text (OCR)" action, auto-OCR setting.
- **Built-in viewer/editor**: monospace, line count, copy, "Send to Chat".
- **Voice**: STT mic in composer (optional auto-send); TTS (configurable language/rate/pitch, modes `Off`/`On Card Button`/`Auto-Summary`); code/log blocks read via `summary` or stripped prose.

## 11. Background Execution, Settings, Permissions, Backup

- `HubForegroundService` (dataSync) keeps Ktor server + orchestrators alive.
- Settings: network bind mode, port, turn cap, compaction thresholds, auto-OCR, TTS/STT, provider configs, bridge toggles.
- Backup: `data_extraction_rules.xml` (cloud excludes prefs + db; device-transfer includes them).
- FileProvider (`${applicationId}.fileprovider`) with `cache-path updates/`, `files-path exports/ memory/`, `external-files-path Download/`.

## 12. Build, CI, Versioning & Release

- Local `./gradlew` does **not** work in the agent sandbox (PaX). **All APK builds run via GitHub Actions** `.github/workflows/android-ci.yml`.
- CI workflow (`.github/workflows/android-ci.yml`, Commit 2): triggered on push to `main` + manual `workflow_dispatch`. Steps: checkout → resolve current version from `app/build.gradle.kts` → **auto-increment `versionCode` (+1) and `versionName` (patch bump)** via sed → set up JDK 17 → Android SDK 36 / build-tools 36.0.0 → Gradle 8.13.2 → `gradle assembleRelease` → locate APK, verify ≥ 1 MB → generate `.sha256` checksum → upload APK + checksum as artifacts → create/update GitHub Release tagged `v<versionName>` with APK + checksum attached → **commit the incremented version back to `main` with `[skip ci]`** so the repository's `build.gradle.kts` and `MainActivity.kt` always reflect the last built version. No keystore secrets required (unsigned Release APK; production signing via GitHub Secrets later). The `[skip ci]` suffix prevents the version-bump commit from re-triggering the workflow.
- **Version bump model**: CI is the single source of version advancement. Each push to `main` triggers exactly one CI run which bumps version +1 and commits back. Local commits should NOT manually bump (to avoid double-count). The version in repo always equals the last successfully built CI version.
- APK delivered to shared folder + link in chat after each session with an APK.

## 13. Security & Secret Rules

- No hardcoded tokens/keys/passwords in code, tests, configs, or docs.
- Path-traversal protection on all file/memory endpoints.
- Privileged bridges require user approval gates + allowlists.
- Secrets stored only in app-private **EncryptedSharedPreferences** (Android Keystore-backed) via `SecretsManager`; never in repo files or plain SharedPreferences.
- `SecretRedactor` masks secrets in logs/UI (shows only last 4 chars).
- `ContextSlicing` isolates data access per project/task/actor to prevent cross-contamination.

## 14. User Escalation & Gate Protocol

- Execute **one numbered step/commit at a time**; stop after self-verification + GitHub sync + state update and await explicit user approval.
- When anything is unavailable/blocked/ambiguous/missing permission → ask the User clearly and pause; never guess or fake success.
- Unimplemented endpoints return `501 BRIDGE_NOT_READY` (not fake success).

## 15. TurnManager / Decision / TaskLock

- **TurnManager**: limits consecutive turns per agent (default: 3), auto-transitions to `PAUSED_FOR_USER` when exceeded, emergency `STOP ALL AGENTS` → `STOPPED`, routing of turns between agents.
- **DecisionManager**: 3 decision statuses — `APPROVED`, `SUPERSEDED`, `REJECTED`. Each decision is recorded in `DECISIONS.md` with project/task/seq metadata and sender info. Decisions with `REJECTED` or `SUPERSEDED` overwrite prior decisions for the same project#task#seq.
- **TaskLockManager**: acquire/release locks for tasks/files with owner and time checks. TaskLock entity in Room DB (task_locks table) with `acquiredAt`, `expiresAt`, `isActive`. Locks are checked before granting access to shared resources. DAO in `AppDatabase.TaskLockDao` handles persistence.
- DECISIONS.md maintained in `app/src/main/data/DECISIONS.md` — markdown table with all project/task decisions.

## 16. Ktor HTTP client & LLM clients (Mode A)

- **HttpClientFactory**: builds a Ktor `HttpClient` with OkHttp engine, JSON content negotiation (kotlinx), logging (INFO/ANDROID), 30s connect/read/write timeouts, redirects.
- **ProviderType**: enum of 9 providers (OPENROUTER, GEMINI, GROQ, NVIDIA_NIM, OPENAI, ANTHROPIC, DEEPSEEK, MISTRAL, CUSTOM), each with base URL, default model, and auth header scheme (Bearer, x-api-key, x-goog-api-key).
- **ProviderClient** interface: `suspend fun listModels(): List<ModelInfo>` and `suspend fun chat(request: ChatRequest): ChatResponse`.
- **OpenAiCompatibleClient**: for OpenAI-compatible endpoints (OpenRouter, Groq, NVIDIA NIM, OpenAI, DeepSeek, Mistral, custom). Uses `GET {baseUrl}/models` (Authorization: Bearer) and `POST {baseUrl}/chat/completions` with OpenAI schema.
- **AnthropicClient**: Anthropic Messages API — `POST {baseUrl}/v1/messages` with `x-api-key` and `anthropic-version: 2023-06-01` headers. No public model-list endpoint (returns empty list).
- **GeminiClient**: Google Gemini — `GET {baseUrl}/models` (x-goog-api-key) and `POST {baseUrl}/models/{model}:generateContent` with x-goog-api-key.
- **LlmModels**: wire models `ChatMessage`, `ChatRequest`, `ChatChoice`, `ChatResponse`, `Usage`, `ModelInfo`, `ModelListResponse`.
- **Secrets integration**: API keys are read from `SecretsManager` (EncryptedSharedPreferences) at client construction; never hardcoded or stored in repo.
- **SecretRedactor & ContextSlicing**: redact secrets in logs (`SecretRedactor.redactIn`), isolate data access per project/task via `ContextSlicing.slice(projectId, taskId)`.
- **ProviderConfig**: data class `ProviderConfig(providerId, baseUrl, apiKey, authType)` — built from encrypted secret store.
- No UI screens, bridges, voice, or attachments in this commit.

---

---