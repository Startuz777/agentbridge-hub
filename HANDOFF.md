# HANDOFF — AgentBridge Hub

**Состояние на 2026-12-13:** v1.0.91 (build 92), HEAD `153d419` (авто-bump после `f7dee2e`), CI run 49105403376 — **success**.
На устройстве установлена v1.0.91 (versionCode 92), данные целы: `/health` → `agents:5, tasks:5, messages:27`.

## Что сделано в этой итерации (Ф0 из ROADMAP)

### 1. Namespaced API `/api/v1` — добавлен, старые маршруты живы
- `GET /api/v1/health` — та же сводка, что `/health`.
- `/api/v1/projects/{pid}`: `GET` сводка проекта (`agents`, `tasks`, `activeTasks`, `messages`, `filesHubWide`),
  `GET /tasks?limit=`, `GET|POST /messages`, `POST /ack`, `GET|POST /memory`,
  `GET|POST /files`, `GET|DELETE /files/{id}`.
- `POST /api/v1/locks`, `DELETE /api/v1/locks/{id}?owner=`.
- Плоские `/agent/{key}/…`, `/messages`, `/files`, … не изменены — внешние клиенты продолжают работать.
- Агентские `/api/v1` маршруты отвечают `404 project_not_found`, если `pid` не проект этого агента
  (агенту нельзя читать чужой проект, зная id). Файловые — hubKey + существование проекта.

### 2. Журнал вызовов инструментов
- Таблица `tool_calls` (id, tool, actor, projectId, argsJson, success, resultSummary, error, durationMs, createdAt),
  **БД v15 + MIGRATION_14_15** (только CREATE TABLE + CREATE INDEX, данные не трогаются).
- Единственный писатель — `core/ToolCallJournal`: обрезает аргументы (400 симв.) и итог (300), пишет реальный
  `success` и реальную ошибку, инициализируется в `Application.onCreate`.
- Пока наполняется вызовами `POST /bridges/execute` (Termux / Shizuku / Tasker — это уже настоящие вызовы инструментов).
  С Ф1 журнал начнёт наполняться реестром инструментов.
- Экран «Настройки → Журнал инструментов»: записи новые сверху, метка успех/ошибка, кто, длительность, аргументы, результат;
  кнопки «Обновить», «Копировать», «Очистить». Сброс входит в `HubStorage.wipeEverything`.

### 3. Локи задач
- `POST /api/v1/locks` `{"owner":"…","taskId":"…","lockType":"task","ttlSec":300}` — один держатель на цель,
  TTL 10…86 400 с, занятая цель → `409 lock_held` с `lockId`, `owner`, `expiresAt`; просроченный лок снимается автоматически.
- `DELETE /api/v1/locks/{id}?owner=` — `403 not_lock_owner` чужому, идемпотентно (`released:true` / `released:false`).
- Строка остаётся в `task_locks` с `isActive=0` — история «кто держал» сохраняется.

## Проверено живьём (v1.0.91, curl из песочницы + UI)
`tasks` 200 (5 задач), сводка `/projects/default` 200, чужой проект 404, `POST .../messages` 202, плоский `POST` 202 (совместимость),
`memory` 200/202, `ack` 400 `missing_ids` / 200 `missing:1`, файлы upload/list/download/delete 200, чужой проект 404,
локи 200 → 409 (с владельцем) → 403 чужому → 200 `released:true` → 200 `released:false` → 401 без hubKey.
UI: журнал показывает 2 записи (`bridges.termux` ошибка 3 мс, `bridges.shizuku` успех 79 мс).
После установки `/health` = `agents:5, tasks:5, messages:27` — миграция 14→15 данные не потеряла.
Тестовый агент `f0smoke` удалён через UI.

## Открытые задачи
1. **Ф1 (ROADMAP):** реестр инструментов + runtime-цикл; после него журнал перестаёт зависеть от мостов.
2. Не проверено: истечение TTL лока по времени, `?room=` на `/api/v1/messages`, `/api/v1` для комнат.
3. UX: журнал без фильтров (уровень/инструмент/поиск) — добавить вместе с Ф1, когда записей станет много.
4. Старые хвосты: комната с двумя встроенными агентами (авто-раунд), Tasker-квитанции, индикатор «прочитано» в UI комнаты.

## Правила работы (не нарушать)
- CI проверять таймером `minis-scheduled create --after 4m`, **не блокирующим ожиданием**.
- Не пушить, пока идёт прогон CI: авто-bump шаг падает с `fetch first`. Если push отклонён — `git pull --rebase` и снова push.
- Сообщения коммитов — только `git commit -F <файл>` (обратные кавычки в `-m` исполняет sh).
- State-файлы и docs-коммиты — только при зелёном CI и **всегда с `[skip ci]`**.
- После живого UI-теста нажимать HOME.
- Отчёты — по-русски, только проверенные факты; ошибки и непроверенное указывать явно.
- Локальной сборки нет (PaX) — только GitHub Actions.
