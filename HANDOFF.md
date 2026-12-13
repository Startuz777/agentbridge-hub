# Бриф для нового чата — AgentBridge Hub (составлен 14.12.2026, ночь)

## Проект и правила

- Репозиторий: `/root/agentbridge-hub`, ветка `main`, GitHub `Startuz777/agentbridge-hub`.
- Локальной сборки НЕТ (`./gradlew` падает в PRoot). Все APK только через GitHub Actions.
- Цикл: правка → `git commit -F /tmp/msg.txt` (не `-m`) → `git fetch origin && git rebase origin/main` → `git push` → ждать `gh run list --limit 1` до `completed` через `delay=` (не `sleep`) → при `failure` читать `gh run view <id> --log-failed` → `gh run download <id>` → раздать → установить → проверить живьём.
- Раздача APK: `nohup python3 /root/apkserve.py <порт> <apk> &` затем `android-shizuku-cli exec "rm -f /data/local/tmp/x.apk; timeout 240 nc 127.0.0.1 <порт> > /data/local/tmp/x.apk; ls -l …"` → **сверить размер и sha256** (обрывы на ~20–40 МБ, повторять) → `android-shizuku-cli package install …`.
- Останавливать apkserve/mockhub только поиском pid в `/proc/*/cmdline` + `os.kill`; `pkill -f` убивает сессию. И не класть строку «apkserve.py» в cmdline самого скрипта поиска — он убьёт себя (так и было).
- Документацию пушить только после зелёного CI и с `[skip ci]`. Версию поднимает CI сам.
- Отчёт пользователю — по-русски, только проверенные факты.

## Стенд

- SM-A556E, Android 16. Хаб слушает **127.0.0.1:8080** (`curl -s http://127.0.0.1:8080/health`).
- Ключи: `AGENTBRIDGE_OperatorSelfTest0001` (привязан к агенту, scope=agent!), `AGENTBRIDGE_MinisAgent01` (agentMinisQA). Для операторских маршрутов (не-GET `/api/v1/agents`, `/config`, `/files`, `/backup`) нужен **непривязанный** `AGENTBRIDGE_*` (например `AGENTBRIDGE_UnboundProbeKey0001`): `HubKeys.validate` проверяет только формат.
- Инструменты: `POST /api/v1/tools/run?hubKey=…&actor=operator`, тело `{"name":"…","args":{…}}`.
- Агентские маршруты: `key=<свой ключ>&hubKey=<он же>`; `card` регистрирует, `poll` забирает события, `POST /agent/{key}/messages` с `{"room":"grp-…","content":"…"}` пишет в комнату.
- UI: `python3 /root/uicheck.py com.ridmark.agentbridgehub`, `android-a11y-cli tap xy|tap text|scroll to-text|ui screenshot|ui dump`. Скриншоты `/var/minis/attachments/screenshots/a11y_*.png` → `read_image`.
- Mock-LLM: `/root/mockhub.py` на `127.0.0.1:9098/v1`, провайдер «Свой адрес» активен.

## Состояние на конец смены (14.12, 00:30)

- HEAD `70fb5e6`, CI **49165087220 success**, версия **1.0.131 (build 132)**, APK установлен и проверен живьём: `/var/minis/attachments/AgentBridgeHub-1.0.131-1603e3c.apk` (sha256 `1603e3cc…181c`).
- **Встроенная оболочка закрыта и проверена:** `pwd`/`cd site`/`ls -la`/`seq 1 5000 | wc -l` в «Терминале» (код 0, папка запоминается), API `shell.exec backend=auto|local` → `ok:true`, код 0; мосты по-прежнему требуют подтверждения (`high_risk_needs_app`), ключ агента — `scope_denied`.
- **E2E комнаты пройден целиком:** `room2`/`grp-779c6a73`, агент `e2e`/`agent-23aba3e05ad3`; человек `@e2e test two` → поллинг `speak:true` → `POST /messages` → `202 accepted, seq 89` → в ленте «real client answer 00:26».
- Исправлены по ходу: дубль агента при первом обращении по ключу (`resolveAgent` по хешу + нормализация в `authorized()`); подменный ответ приложения за внешнего агента в комнате (`AutoResponder` пропускает не-встроенных); пережатый ряд бэкендов в «Терминале».
- Добавлены: `DELETE /api/v1/agents/{id}` (200 / 404 `agent_not_found`, не-GET `/api/v1/agents` закрыт ключам агентов), поиск по переписке в чате (кнопка «Поиск», «Найдено: N из M»).
- Тестовые данные в хабе: комнаты `E2Eкомната`/`grp-c5a9a9b3` и `room2`/`grp-779c6a73`, агенты `E2Eклиент`, `e2e` — можно удалить из UI (агента — и через API).

## Что делать в новом чате (по порядку)

1. `cd /root/agentbridge-hub && git fetch origin && git log --oneline -3 && gh run list --limit 2` — HEAD ≥ `70fb5e6`, CI зелёный.
2. Сверить, что на устройстве стоит именно последний артефакт: `pm path` + `sha256sum` base.apk против sha256 из `gh run download`. **Совпадение versionCode ничего не доказывает** — в этой смене так и оказалось.
3. **PRoot-оболочка (следующий большой пункт):** проверить наличие `proot`/`proot-distro` на устройстве (Termux), решение о встроенном rootfs принимать по факту, а не по предположению; абстракция `ShellBackend` уже есть, третий бэкенд — «Встроенная».
4. Довести мелочи комнаты: маркер «забрал в HH:mm, ждём ответ» остаётся в ленте после ответа внешнего клиента (косметика); в UI нельзя ни добавить существующего агента в готовую комнату, ни убрать участника.
5. Проверить поиск на длинной истории (>100 сообщений) и ввод кириллицы в композер комнаты (сейчас там работает только ASCII: `input text` падает на не-ASCII, `ACTION_SET_TEXT` на композере отказывает — кириллицу проверять через ASCII-имя агента или клавиатуру).
6. Безопасность по-крупному: `HubKeys.validate` пускает любой `AGENTBRIDGE_*` без привязки — решить, закрывать ли это (нужен настоящий ключ хаба + миграция клиентов).

## Грабли (не повторять)

- `displayName` у агента и участника — `String?`; карты имён собирать через `mapNotNull` (CI упал на этом).
- Computed-выражения в `remember` для `LazyColumn` с `key` требуют `scrollToItem(0)` — иначе «поиск ничего не нашёл», хотя фильтр сработал.
- `suspend`-вызов внутрь лямбды `firstOrNull` не положить — предвычислять `associate { … }` перед ней.
- `return@TextButton`/`return@OutlinedButton` ломают сборку после замены на `HubTextButton`/`HubOutlinedButton`.
- В Kotlin-строках `"$__rc"`, `"$?"` интерполируются — экранировать `\$`.
- Не пушить, пока идёт прогон CI: авто-bump падает с `fetch first`.
- Android 16: `input text` падает на не-ASCII (NullPointerException); буфер обмена недоступен, когда Minis не на переднем плане.
- Перед выводами о UI сверять не только дамп, но и скриншот: дамп не показывает пережатые до нуля элементы (ряд «Встроенная» так и терялся).
