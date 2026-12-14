# Бриф следующей смены (состояние на 14.12, 03:40)

**Версия:** 1.0.146 (build 147), установлена на устройство.
**HEAD:** `5b529f7` (CI 49185641652 — success), код — `0b07ea5`.
**APK:** `/var/minis/attachments/AgentBridgeHub-1.0.146-5b529f7.apk`
sha256 `cda3db18…900f886f43d`.

## Что сделано в этой смене (подтверждено живьём)

1. **targetSdk 37 → 28** (как у Termux). Домен приложения стал
   `untrusted_app_27`. Без этого Android 10+ запрещает приложению
   исполнять файлы из своего каталога данных, что нужно встроенной
   оболочке. Проверено в `ps -AZ`. Lint `ExpiredTargetSdkVersion`
   отключён точечно (`lint { disable += … }`), Play Store нам не нужен.
2. **proot теперь musl-static** (`libproot.so` 1 369 112 байт, собран из
   proot-me/proot v5.4.0 в Alpine, talloc влинкован). Патч исходника:
   `cli/cli.c` — подключён `<libgen.h>`. Предыдущий glibc-static от
   ysdragon падал с SIGSYS (seccomp, syscall 99 `set_robust_list`).
3. **Права файлов из tar.** `TarGz.extract` не применял поле mode — все
   файлы Alpine были 0644, `/bin/busybox` не исполнялся. Теперь права
   применяются к файлам, каталогам и копиям жёстких ссылок;
   `isReady` требует бит запуска у `/bin/busybox`.
4. **PROOT_TMP_DIR** в `cache/proot-tmp` — иначе proot не может создать
   склеенный корень (по умолчанию `/tmp`, которого в Android нет).
5. **Пометка в Терминале** у бэкенда Alpine: rootfs ставится, но запуск
   proot в домене приложения пока не доводит команду до конца.

## Главный нерешённый вопрос: proot в домене приложения

Замеры на устройстве, все 14.12:

| Проверка | Домен shell (`/data/local/tmp`) | Домен приложения |
|---|---|---|
| rootfs распаковка | ок | ок (87 файлов, 334 ссылки) |
| `libproot.so -V`, `--help` | ок | ок |
| склеенный корень | ок | ок (с PROOT_TMP_DIR) |
| `busybox` под proot | ок («hello») | SIGSEGV |
| `/bin/sh -c id` под proot | ок | код 255 без вывода |
| статический бинарь под proot | не проверяли | SIGSEGV |
| ptrace: GETREGSET, PEEKDATA, POKEDATA, POKETEXT, process_vm_readv | — | **все работают** (проба `tools/probe_ptrace_mem.c`) |

Вывод: права файлов и ptrace не при чём; tracee умирает уже после
exec. Наиболее вероятная причина — musl-static proot в домене
`untrusted_app_27` (Termux использует proot под bionic).

### Варианты продолжения (по убыванию шансов)

- **A. Собрать proot против bionic** (NDK, `aarch64-linux-android28-clang`,
  статическая ссылка `libc++_static` + talloc). Это то, что реально
  работает в Termux.
- **B. Alpine через Shizuku:** rootfs кладём в `/data/local/tmp/alpine`
  (доступен shell-uid), proot запускаем мостом Shizuku. Ручной прогон
  под shell уже подтверждён: `busybox echo` работает.
- **C. Оставить встроенную оболочку** (`/system/bin/sh` + песочница
  приложения) — работает и покрывает большинство задач.

## Что по-прежнему открыто (из прежних смен)

- Снятие маркера «забрал … ждём ответ» после ответа клиента.
- Добавление/удаление участника уже созданной комнаты (правки в
  `ChatScreen.kt` есть, живьём не проверялись).
- Поиск по переписке проверен («Найдено: 1 из 4»), но только на ASCII.

## Рабочие правила (не менялись)

- Только CI-сборки, локально `./gradlew` не работает (PaX).
- Пушить docs с `[skip ci]` и только после зелёного CI на коде.
- Отчёт по-русски, по фактам, без «должно работать».

## Приёмы среды (пригодятся)

- APK на устройство: `python3 /root/apkserve.py <port> <apk>` +
  `android-shizuku-cli exec 'nc -w 60 127.0.0.1 <port> > /data/local/tmp/x.apk'`
  (первый `nc` иногда обрывается — повторять, сверять sha256), затем
  `pm install -r` с `--timeout-ms 300000` (ставится >30 с).
- Скрипты для приложения кладём в
  `/storage/emulated/0/Android/data/com.ridmark.agentbridgehub/files/`
  и запускаем `/system/bin/sh <путь>` — так обходится автозаглавная
  буква при `input text` в Compose-поле (`cp` → `CP`, `ls` → `LS`).
- Экран телефона сам гаснет и включает keyguard: `svc power stayon true`
  + `input keyevent 224`, иначе a11y-дамп показывает шторку.
- Имя поля команды в Терминале меняется после каждой перерисовки —
  искать по тексту «команда», а не по nodeId.
