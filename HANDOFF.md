# HANDOFF.md — Handoff Briefing for Next Model / Agent

## Exact state reached

- **Commit:** Commit 1 — Repository & Android Skeleton (not yet committed/pushed at time of writing)
- **Working directory:** `/root/agentbridge-hub` on branch `main`
- **GitHub repo:** `https://github.com/Startuz777/agentbridge-hub`
- **Files created:** see `PROGRESS.md` Commit 1 list
- **Latest commit hash:** none yet (first commit will be created in this session)
- **Branch:** `main`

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
- **Version bump protocol:** every commit bumps `versionCode +1` / `versionName` in `build.gradle.kts`, mirrored in `MainActivity.kt` + `SettingsScreen.kt` once they exist.
- **No APK yet** — APK comes only after CI build in a later session with APK target.

## Exact starting file & function for next model

- **File:** `app/src/main/java/com/ridmark/agentbridgehub/ui/composers/MainActivity.kt`
- **Function:** `onCreate(savedInstanceState)` — placeholder scaffold showing "AgentBridge Hub — Запуск коммита 1"
- **Next step:** Commit 2 — add CI workflow `.github/workflows/android-ci.yml` + first real screen (Dashboard placeholder), then push and await approval.

## Working assumptions

- GitHub PAT (`GITHUB_TOKEN`) is valid with `repo` scope — verified (user `Startuz777`).
- Maven Central + Google Maven reachable from this environment — verified (HTTP 200).
- Local `./gradlew` cannot run due to PaX on Alpine PRoot Android — CI must build APKs.