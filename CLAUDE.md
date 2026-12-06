# CLAUDE.md – Navigation Buddy

Android app (Kotlin, Jetpack Compose) that reads AI-generated stories and road alerts about what lies ahead while you travel. `PLAN.md` (Swedish) is the source of truth for scope, decisions and phases. Read it before working.

## Owner and workflow
- The owner does not read code. Explain progress and questions in plain Swedish.
- Work phase by phase as `PLAN.md` §7 describes: branch `phase-N-<name>`, commits per logical step, tests green, PR, merge to `main`.
- Every finished change ends with a release: bump `versionCode`/`versionName`, `./gradlew clean assembleRelease`, verify the signature, and publish the signed APK with `gh release create vX.Y.Z` (Swedish notes). The owner installs from GitHub Releases.
- The repo is public. Every commit, including GitHub's own merge commits, must carry the noreply address `2822859+behedwin@users.noreply.github.com`: never merge on GitHub (its merge commits carry the owner's account e-mail, and it refuses the noreply address as merge author). Instead rebase the branch on `main` to one commit, wait for CI on the PR, then `git merge --ff-only <branch>` locally and push `main`, which marks the PR merged. Check `git log --format='%ae %ce'` before every push. Never put the owner's e-mail addresses or Azure resource names in the repo.
- Stop and ask only for things only the owner can provide: keys, accounts, device pairing, or a choice that the plan doesn't settle.

## Build and test
- `./gradlew assembleDebug testDebugUnitTest lintDebug`: must be green before every merge.
- JDK 17 toolchain (JDK 21 installed). Android SDK at `%LOCALAPPDATA%\Android\Sdk`. compileSdk 37.2, minSdk 29.
- Emulator AVD: `nb_api37` (Pixel 9 Pro, Android 17, Play Services).
- Live smoke tests against real services read keys from `secrets.properties` (git-ignored) and are skipped when a key is missing. CI never has keys.

## Conventions
- Code, comments and commit messages in English. UI strings in `res/values` (English, default) and `res/values-sv` (Swedish): never hard-code UI text.
- Never log or commit API keys, positions or routes. Use `util.Log` (redacting wrapper), not `android.util.Log` directly.
- All external HTTP goes through `net.Http` (User-Agent, timeouts, error mapping).
- Every tunable default lives in `settings/Defaults.kt`.
- Each data source, LLM provider and TTS provider sits behind an interface so that it can be disabled or swapped.
- Pure logic (geometry, lookahead, ranking, scheduling) is plain Kotlin without Android types, so it can be unit-tested on the JVM.
- Manual DI: `AppContainer` is created in `NavigationBuddyApp` and passed down. No DI framework.

## Package map
`location` · `lookahead` · `osm` · `poi` · `alerts` · `llm` · `narration` · `speech` · `audio` · `service` · `settings` · `data` (Room) · `net` · `geo` · `ui` · `tile` · `util`
