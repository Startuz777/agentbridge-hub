# HANDOFF — AgentBridge Hub (после итерации Commit 46)

**Состояние:** v1.0.83 (build 84), HEAD `a114d49`, CI run 49073909180 — success, APK установлен, `/health` = agents:3, tasks:3, messages:15.

## Что закрыто в этой итерации
Файлы (`FileVault`, `/files`), мосты (`SystemBridges`, `/bridges`), режим биндинга (`NetworkPrefs`), «СТОП ВСЁ» в уведомлении, решения (`DECISIONS.md`, `/decisions`), компакция (`isArchived`, БД v12, `/compact`), лимит ходов (`TurnPrefs`), голос (`VoiceEngine`).

## Что осталось по PROJECT_SPEC.md
1. **OCR** (ML Kit) — распознавание текста на картинках, `extracted_text`.
2. **exec через Shizuku** — нужна библиотека `dev.rikka.shizuku:api`, сейчас мост только детектит.
3. **`/api/v1/projects/{pid}/...`** (§5) — сейчас плоский контракт + `/agent/{key}`.
4. **Индикатор «прочитано»** — сейчас «забрано/в очереди».
5. **Экспорт/импорт бэкапа** — только `backup_rules.xml`.

## Правила (обязательные)
- CI не ждать в цикле: `minis-scheduled create --after 4m`, проверять по срабатыванию.
- **Не пушить, пока идёт прогон CI** — иначе шаг «Commit version bump» падает с `fetch first` (проверено дважды).
- State-файлы и отчёт — только после `conclusion == success`.
- Сообщения коммитов писать через `git commit -F -` (обратные кавычки в `-m` ломает sh).
- После UI-теста — HOME; поворот экрана не менять.
- Живой UI-ввод: `android-a11y-cli ui dump` → свежий `nodeId` → тап; текст кириллицей через `android-a11y-cli input text --node`.
