# Quire

A note-taking app for Android phones and Wear OS watches (built for a Pixel phone + Pixel Watch).
Notes are made of blocks — text, checklists, **tables** and **images** — and stay in sync between
phone and watch through the Wearable Data Layer. No account, no server, and no `INTERNET`
permission at all: notes only travel over the phone–watch link.

## Features

**Phone**
- Staggered grid of notes with pinned section, colors, labels, archive and trash
- Notes built from blocks: text, checklist, table, image (gallery or camera), in any order
- Table editor: add/remove rows and columns, optional header row, horizontal scrolling
- Images are rotated upright, downscaled to 1600 px and re-encoded on import (EXIF and GPS removed)
- Full-text search across titles, text, checklist items, table cells, captions and labels
- "Share to Quire" from other apps (text and images), "Share as text" (tables as Markdown)

**Watch**
- List of notes (pinned first) with a one-glance summary
- Read text, tick checklist items, browse tables (each row as a card) and images
- Dictate or type a new note or list, add checklist items and text, pin, move to trash

## How sync works

Each device publishes every note as a data item at `/quire/note/<id>` (JSON of the whole note) and
each image it imported at `/quire/image/<id>` (JPEG asset). Google Play services replicates them to
the paired device, where `QuireListenerService` merges them into the local Room database:

- **Last writer wins** per note, by `updatedAt`. Equal timestamps are ignored, which stops echo loops.
- **Deletions** travel as tombstones (`deleted = true`), so a note deleted on one side disappears on
  the other; orphaned image files are removed on both.
- Opening either app runs a full reconciliation (`syncAll`) to catch anything missed while offline.

Phone and watch apps **must** share `applicationId` (`app.quire`) and signing key, or the Data Layer
will not deliver anything between them.

## Project layout

| Module | What |
|---|---|
| `core` | Note model (kotlinx-serialization), Room database, image store, Data Layer sync, listener service, app icon |
| `app` | Phone app (Jetpack Compose, Material 3) |
| `wear` | Watch app (Compose for Wear OS, Material 3) |

## Build

Requirements: JDK 17+, Android SDK with platform `android-37.0`. Build output goes to
`%LOCALAPPDATA%\quire-android-build` (kept out of OneDrive on purpose).

`local.properties` (not in git) holds:

```properties
sdk.dir=C\:\\Users\\<you>\\AppData\\Local\\Android\\Sdk
quire.keystore=C\:\\Users\\<you>\\.android\\quire.keystore
quire.keystorePassword=...
```

```bash
./gradlew :core:testDebugUnitTest   # model tests
./gradlew assembleRelease           # phone + watch APKs
```

APKs: `%LOCALAPPDATA%\quire-android-build\app\outputs\apk\release\app-release.apk` and
`...\wear\outputs\apk\release\wear-release.apk`; copies go to `dist/` (gitignored).

> **Keep the keystore** (`%USERPROFILE%\.android\quire.keystore`) and its password safe. A different
> key means the next APK cannot be installed over the old one, and phone and watch stop syncing.

## Install

`adb` lives in `%LOCALAPPDATA%\Android\Sdk\platform-tools\` (not on PATH).

**Phone** (USB debugging on):

```bash
adb install -r dist/Quire-phone-0.1.0.apk
```

**Pixel Watch** (Settings → Developer options → Wireless debugging → Pair new device):

```bash
adb pair <watch-ip>:<pair-port>        # enter the pairing code shown on the watch
adb connect <watch-ip>:<debug-port>
adb -s <watch-ip>:<debug-port> install -r dist/Quire-watch-0.1.0.apk
```

## Versioning

Bump `versionCode` (+1) and `versionName` for every release in `app/build.gradle.kts`; the watch app
uses the same `versionName` and a `versionCode` in the `1000000+` range.
