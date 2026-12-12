# Nightshift Tracker

Native Android app for managing hospital shifts, built for an Australian
JMO. Kotlin + Jetpack Compose + Room. Everything is stored locally on the
device. The only network use is the opt-in Claude feature in each flavor,
which sends nothing until you press Send on its review screen.

One codebase, two apps (Gradle product flavors), installable side by side:

- **Nightshift** (`assembleNightshiftRelease`): true dark theme; tabs
  Jobs / Reviews / Guides for overnight cover shifts.
- **UroDay** (`assembleUrodayRelease`): light theme; tabs Jobs / Rounds /
  Reviews / Learn for urology day shifts — ward-round notes per patient
  with a round-note generator, plus urology ward-skill tutorials,
  condition guides and a self-test deck.

### Designed for one hand — either hand

Settings offers a left-handed layout that mirrors the interface rather than
shrinking it: the capture bar's send key, the add buttons, the Done action
on every job card and the tick boxes on round cards all move inside the
left thumb's arc, and destructive actions move out of it. Also there:
larger text, a warm night-vision tint that keeps dark adaptation, and
haptic confirmation so a tap can be felt without looking.

### UroDay: batch notes, optional AI tidy, email

Tick any number of beds in the Rounds tab, then **Tidy & email** opens one
combined set of notes. From there you can copy them, hand them to your
mail app via the system share sheet, or — optionally — have Claude tidy
the formatting first.

The AI step is off unless you add your own Anthropic API key (stored only
in this app's private storage). Before any request leaves the phone,
patient name, MRN and bed are replaced with placeholders (`[[P1]]`,
`[[B1]]`, `[[M1]]`) and restored locally afterwards, so identifiers never
leave the device. The model is instructed to reformat only — never to add
clinical content — and the tidied text must be explicitly confirmed as
read before it can be copied or emailed.

Both flavors declare `INTERNET`, for their one opt-in Claude feature each
(note tidying in UroDay, AI import on the board in Nightshift). Cleartext is
off, only system CAs are trusted, and the import client refuses any host
but `api.anthropic.com`.

### AI import (board, "AI import" button)

Photo (camera or gallery) → ML Kit OCR on the phone → rules scrub on the
phone (MRN, name, DOB, dates, phones, addresses, Medicare/IHI, ward/bed,
staff and family names become placeholders) → **review screen** showing
exactly what will be sent, with a leak check that blocks Send → Claude
(structured JSON: summary, priority, red flags, workup, questions) → job
filed on the bed, with initials and MRN put back on the phone. Without a
key, or offline, the job is saved as "AI pending" with a Retry button.
The key is set in Settings → AI IMPORT and stored with Android Keystore.

**On-phone Gemma check (Phase 2).** After the rules scrub, Gemma 4 E4B
runs on the phone through Google's LiteRT-LM (GPU, CPU fallback) and lists
anything else that could identify someone: a relative's first name, a
suburb, a workplace. Code, not the model, swaps each listed string for a
placeholder, and only if it is really in the text, so the model can remove
but never add. Its finds join the leak check, and Send waits until it has
finished (or you press Skip). The rules scrub always runs first and stays in
force if Gemma is off, missing or fails. The model (3.7 GB, Apache-2.0) is
not in the APK: Settings → AI IMPORT → Download model fetches it once from
Hugging Face through Android's DownloadManager (Wi-Fi only by default),
into the app's own files folder. That download is the only connection to a
host other than `api.anthropic.com`, and it carries no patient data.

Test build that installs beside the real app with its own empty data:
`./gradlew assembleNightshiftRelease -PaiTest` (app name "Nightshift AI test").

## Why this exists

A previous single-file web app version kept losing data (localStorage
eviction). This rewrite makes persistence the core design constraint:

- **Room (SQLite) in write-ahead-logging mode** is the single source of
  truth. Every mutation — including each keystroke in a text field — is
  committed to disk immediately. There is no in-memory model to lose:
  the UI is a projection of database `Flow`s, so force-quit, crash, or
  process death lose nothing.
- **Automatic JSON backup after every save** (bursts coalesce into one
  snapshot ~1.5 s after the last write) to `filesDir/backups/` **and**
  the app-specific external dir (`Android/data/com.nightshift.tracker/files/backups/`,
  readable over USB). Latest + 10 rotating timestamped copies, written
  atomically (temp file + rename). These locations are never cache-evicted.
- **Export backup** (always visible on the home screen) writes a JSON
  file anywhere via the system file picker — Downloads survives even
  uninstall. **Import / restore** validates the file and takes a safety
  snapshot of current data before replacing anything.
- **App updates** can't wipe data: destructive Room migration is disabled;
  schema changes require explicit migrations.
- **Job timers** are stored as absolute deadlines in the DB and re-armed
  after reboot (`BOOT_COMPLETED`), fired via exact `AlarmManager` alarms
  with an audible alarm-channel notification.

## Build

Requirements: Android Studio (Ladybug or newer) with Android SDK 35, or a
command line with JDK 17+ and `ANDROID_HOME` pointing at an SDK with
platform 35.

```bash
cd nightshift-tracker
./gradlew assembleDebug
# APK lands in app/build/outputs/apk/debug/app-debug.apk
```

Or open the `nightshift-tracker` folder in Android Studio and Build →
Build APK(s).

## Sideload

1. Copy `app-debug.apk` to the phone (USB, or Quick Share to yourself).
2. Tap the APK in My Files → allow "Install unknown apps" for My Files
   when prompted → Install.
3. First launch: allow notifications (needed for timer alarms).
4. Optional but recommended on Samsung: Settings → Apps → Nightshift →
   Battery → **Unrestricted**, so timer alarms are never deferred.

## Clinical content disclaimer

The Guides tab and ABCDE prompts are a memory aid written to align with
Australian practice (Therapeutic Guidelines style), current to early 2026.
They are **not** a prescribing reference. Doses marked `VERIFY` in
particular must be checked against current eTG / local hospital protocols
before prescribing. Local protocols always win.
