# ⚡ Flash

A hands-free personal voice assistant for Android. Say **"Flash"** and a command.

## What it can do (v1)
- **Flash, call Amma** – places a call
- **Flash, message Ravi saying I'll be late** – sends an SMS (asks yes/no first)
- **Flash, send a message to Ravi** – asks what to say, then confirms
- **Flash, delete call history of Ravi** – counts the calls, asks yes/no, deletes
- **Flash, stop** – turns Flash off

## Install on your phone
1. Open the **Releases** section of this repo on your phone and download `Flash.apk` from the newest build.
2. Open it and allow "Install unknown apps" if asked.
3. In Flash: tap **Grant permissions**, then **Keep Flash running in background**, then **Start Flash**.
4. If a permission is greyed out: Settings → Apps → Flash → ⋮ → **Allow restricted settings**, then try again.

Every push to `main` builds a new APK automatically (GitHub Actions).

## Code map (where to change things)
| File | What it does |
|---|---|
| `app/src/main/java/com/gana/flash/Commands.java` | All voice phrases. Add new commands here. |
| `app/src/main/java/com/gana/flash/PhoneActions.java` | Call, SMS, delete call history, contact lookup. |
| `app/src/main/java/com/gana/flash/FlashService.java` | Background listener, wake word, yes/no flow, speaking. |
| `app/src/main/java/com/gana/flash/MainActivity.java` | The app screen. |

## Ideas for next versions
- Google Flow / video automation (would need an Accessibility service)
- WhatsApp messages, reading out incoming messages
- Tamil commands
