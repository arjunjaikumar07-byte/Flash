# Flash – notes for Claude

- Owner: Gana. Works only from Android phones, no laptop. Keep explanations short and non-technical.
- Plain Java Android app, no AndroidX, no dependencies. minSdk 26, targetSdk 34, AGP 8.5.2, Gradle 8.7.
- Can't build locally in Claude sessions (Google Maven is blocked). Push to `main`; GitHub Actions builds and publishes `Flash.apk` as a Release. Check the run with `gh api repos/arjunjaikumar07-byte/flash/actions/runs` and fix any compile errors.
- Signing key is app/flash-signing.jks (committed on purpose, owner's choice; repo secrets can't be set from Claude sessions). Never replace it, or updates stop installing over the old app.
- New voice command = pattern + branch in `Commands.run()`, action method in `PhoneActions`. Use `flash.say(...)`, `flash.askConfirm(...)`, `flash.askForText(...)`. Anything destructive must use askConfirm.
- Bump nothing manually: versionCode comes from the Actions run number.
