# Quire

A note-taking app for Android phones and Wear OS watches (built for a Pixel phone + Pixel Watch).
Notes are made of blocks — text, checklists, **tables** and **images** — and stay in sync between
phone and watch through the Wearable Data Layer. No account and no cloud: notes only travel over the
phone–watch link. An optional, self-hosted **AI inbox** lets Claude and other AI assistants drop new
notes in (they can add notes, never read or change existing ones).

## Features

**Phone**
- Staggered grid of notes with pinned section, colors, labels, archive and trash
- Notes built from blocks: text, checklist, table, image (gallery or camera), in any order
- Table editor: add/remove rows and columns, optional header row, horizontal scrolling
- Images are rotated upright, downscaled to 1600 px and re-encoded on import (EXIF and GPS removed)
- Full-text search across titles, text, checklist items, table cells, captions and labels
- "Share to Quire" from other apps (text and images), "Share as text" (tables as Markdown)
- AI inbox: notes left by AI assistants are imported every 15 minutes and when the app opens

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

## AI inbox

`inbox/` is a small stdlib-only Python service (SQLite, Docker) where AI agents leave notes for the
phone to pick up. Nothing in it can read the notes already in Quire: the inbox only ever holds what
agents send, until the phone has imported it.

```
AI agent ──(MCP or REST, agent token)──▶ inbox server ◀──(pull + ack, device token)── phone ──▶ watch
```

- **Agents** authenticate with one shared bearer token (`QUIRE_AGENT_TOKEN`) and may send an
  `X-Agent: <name>` header; the name becomes a label on the note.
  - MCP (streamable HTTP) at `/mcp`: tools `create_note`, `create_notes`, `list_notes`, `cancel_note`.
  - REST: `POST /api/notes`, `POST /api/notes/batch`, `GET /api/notes?status=pending|delivered|all`,
    `DELETE /api/notes/<id>` (only while still pending), `POST /api/images` (raw PNG/JPEG/WebP/GIF
    bytes, returns an `image_id` to use in an image block).
  - `GET /llms.txt` (also `/`) documents the note format for agents without MCP.
- A note is `{title, text?, checklist?, table?, blocks?, labels?, color?, pinned?}`; blocks are
  `text`, `checklist`, `table` and `image`.
- **The phone** pairs once with a 6-digit one-time code (valid 10 minutes, 5 attempts) and gets its
  own device token. It then calls `GET /api/device/pending`, saves each note (id `inbox-<server id>`,
  so a retry never duplicates it), downloads images through the normal image import, and acknowledges
  with `POST /api/device/ack`. A note that fails to import stays pending and is retried. WorkManager
  runs this every 15 minutes on any network; it also runs when the app opens and on the sync button.
- Delivered notes are purged after 30 days, unused images after 1 day.

The phone app talks plain HTTP to the address you type (the inbox is meant for the home network), so
it allows cleartext traffic; the pairing token is excluded from backups.

**Deploy** (on the Docker host):

```bash
scp -r inbox/ <host>:~/docker/quire-inbox
cd ~/docker/quire-inbox
echo "QUIRE_AGENT_TOKEN=$(openssl rand -hex 24)" > .env && chmod 600 .env
docker compose up -d --build
docker exec quire-inbox python server.py pair-code   # then in the app: menu → AI inbox
```

**Claude Code:**

```bash
claude mcp add --transport http --scope user quire http://<host>:8789/mcp \
  --header "Authorization: Bearer <QUIRE_AGENT_TOKEN>" --header "X-Agent: claude"
```

**Claude Desktop** and other clients that only speak stdio, through `mcp-remote`
(`claude_desktop_config.json`; the header goes through an env variable because Windows splits
arguments that contain spaces):

```json
"quire": {
  "command": "npx",
  "args": ["-y", "mcp-remote@latest", "http://<host>:8789/mcp", "--allow-http",
           "--header", "Authorization:${QUIRE_AUTH}", "--header", "X-Agent:claude"],
  "env": { "QUIRE_AUTH": "Bearer <QUIRE_AGENT_TOKEN>" }
}
```

Tests: `python inbox/test_server.py` (starts the server on a free port with a temporary database).

## Project layout

| Module | What |
|---|---|
| `core` | Note model (kotlinx-serialization), Room database, image store, Data Layer sync, listener service, app icon |
| `app` | Phone app (Jetpack Compose, Material 3) |
| `wear` | Watch app (Compose for Wear OS, Material 3) |
| `inbox` | AI inbox server (Python stdlib, SQLite, Docker) |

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
adb install -r dist/Quire-phone-0.2.0.apk
```

**Pixel Watch** (Settings → Developer options → Wireless debugging → Pair new device):

```bash
adb pair <watch-ip>:<pair-port>        # enter the pairing code shown on the watch
adb connect <watch-ip>:<debug-port>
adb -s <watch-ip>:<debug-port> install -r dist/Quire-watch-0.1.0.apk
```

## Versioning

Bump `versionCode` (+1) and `versionName` for every release in `app/build.gradle.kts`; the watch app
uses a `versionCode` in the `1000000+` range. The two can be released separately (phone 0.2.0 only
added the AI inbox, so the watch stays on 0.1.0); keep `core` changes in step on both.

## License

[MIT](LICENSE)
