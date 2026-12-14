# Бриф следующей смены (состояние на 14.12, 03:40)

**Версия:** 1.0.149 (build 150), установлена на устройство.
**HEAD:** код `f2ff52c` (CI 49217732008 — success), далее только docs.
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

## 14.12, вечер: разбор proot в Minis — PRoot отложен (решение владельца)

Прочитал, как PRoot сделан в Minis (`com.openminis.app`, версия 1.16, targetSdk 35):

```
libproot.so -0 --link2symlink -r <files>/alpine-rootfs -b /dev -b /proc -b /sys -w /root
  -b <session>:/var/minis/... (много -b) --native-offload=<pid>:<tools>
  --fake-netlink --xnet=<files>/net/xnet.routes /usr/bin/setsid /bin/sh -c ...
env: PROOT_LOADER=<lib>/libproot-loader.so, PROOT_LOADER_32=<lib>/libproot-loader32.so,
     PROOT_TMP_DIR=<cache>/proot-tmp, LD_LIBRARY_PATH=<nativeLibraryDir>
```

- `libproot.so` — 294 КБ, **ELF shared object, динамический (bionic)**, loader 18 КБ (и 6 КБ 32-бит).
- Всё лежит в APK как `lib*.so`, исполняется из `nativeLibraryDir`; rootfs — в `files/alpine-rootfs`
  (то есть exec из каталога приложения при targetSdk 35 разрешён — наш отказ не про SELinux/W^X).
- Есть собственные патчи Minis: `--native-offload`, `--fake-netlink`, `--xnet`.

**Решающий опыт (сделан на нашем устройстве):** чужой bionic-proot из Minis запущен из НАШЕГО
приложения на НАШЕМ rootfs:
`/bin/sh: cat: not found` (нет PATH), `ok-bionic-proot`, `rc=0`.
То есть bionic-proot работает в домене untrusted_app, а musl-static — нет (SIGSEGV/255).

Вывод: единственная нехватка — сборка proot под bionic (NDK + talloc). Мы добавили
`libproot-loader.so` и `PROOT_LOADER`/`PROOT_LOADER_32`/`LD_LIBRARY_PATH` (сборка 1.0.147),
но со musl-static это не помогло: `/bin/sh` по-прежнему `[код 255]` в бэкенде «Alpine».

**Решение владельца 14.12: PRoot откладываем**, Alpine-бэкенд остаётся в UI с честной пометкой.
Когда вернёмся — варианты: (1) NDK-сборка proot (talloc + bionic, флаги как у Minis),
(2) Alpine через Shizuku с rootfs в /data/local/tmp (там musl-proot уже работает).


## Добавлено после брифа (14.12, смена «продолжай»)

- **Счётчики по ключам (БД 20, `/api/v1/usage`)** — see PROGRESS.md; проверено
  живьём числом: failed=1 с текстом ошибки, затем ok=1 и 111+22 токена на mock.
- **Фикс:** цикл расписаний не стартовал при холодном старте службы — добавлен
  `startPlannerLoop()` в основную ветку `ensureServerRunning()` (`f2ff52c`).
- Открытые хвосты прежней смены не тронуты: PRoot/Alpine отложен (см. ниже),
  снятие маркера «забрал … ждём ответ», участники готовой комнаты.
- На устройстве остались тестовые следы проверки: два task-sch-* на доске и
  сообщение «⏱ расписание: проверка счётчиков» в переписке OR10; счётчики
  провайдера prov-aae1d52b показывают 2 запроса (1 ошибка + 1 успех).
