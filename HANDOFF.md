# HANDOFF — AgentBridge Hub (после итерации Commit 46)

**Состояние:** v1.0.83 (build 84), HEAD `a114d49`, CI run 49073909180 — success, APK установлен, `/health` = agents:3, tasks:3, messages:15.

## Что закрыто в этой итерации
Файлы (`FileVault`, `/files`), мосты (`SystemBridges`, `/bridges`), режим биндинга (`NetworkPrefs`), «СТОП ВСЁ» в уведомлении, решения (`DECISIONS.md`, `/decisions`), компакция (`isArchived`, БД v12, `/compact`), лимит ходов (`TurnPrefs`), голос (`VoiceEngine`).

## Что осталось

1. **exec через Shizuku** — подключить `dev.rikka.shizuku:api`, запрос разрешения, `/bridges/execute` для `shizuku`
   (сейчас 501 «только обнаружение»).
2. **`/api/v1/projects/{pid}/…`** — совместимые алиасы поверх плоских маршрутов (§5), если нужен внешний SDK-контракт.
3. **Backup export/import** — zip с `VACUUM INTO` снимком БД + `filesDir/memory` + `attachments`, импорт требует перезапуска.
4. **Настройки OCR/TTS** — переключатель авто-OCR, режим TTS «авто-сводка» (сейчас только кнопка «🔊»).
5. **Мост Tasker** — сейчас broadcast отправляется, приём не подтверждён (501 при отсутствии Tasker).

## Правила (обязательные)
- CI не ждать в цикле: `minis-scheduled create --after 4m`, проверять по срабатыванию.
- **Не пушить, пока идёт прогон CI** — иначе шаг «Commit version bump» падает с `fetch first` (проверено дважды).
- State-файлы и отчёт — только после `conclusion == success`.
- Сообщения коммитов писать через `git commit -F -` (обратные кавычки в `-m` ломает sh).
- После UI-теста — HOME; поворот экрана не менять.
- Живой UI-ввод: `android-a11y-cli ui dump` → свежий `nodeId` → тап; текст кириллицей через `android-a11y-cli input text --node`.
