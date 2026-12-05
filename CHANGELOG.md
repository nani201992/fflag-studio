# Changelog

All notable changes to FFlag Studio, newest first. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), with one entry per release and sections for
**Added**, **Changed**, **Fixed**, **Removed** and **Security** — only the ones that apply.

There is no 1.0 yet: every release bumps the minor number by 0.1, and the APK for a version is
always `FFlagStudio-<version>.apk` (plus `FFlagStudio.apk` for the universal build). The GitHub
release page for a version carries the same section as this file.

## [0.31] — 2026-12-05

### Changed
- Attachments can be up to 3 MB each instead of 900 KB. A file is split into 900 KB documents and
  rejoined on the dashboard before it is shown or downloaded; 3 MB is the ceiling because the
  dashboard function cannot return more than 4.5 MB at once.

## [0.30] — 2026-12-03

### Added
- In-app feedback: a **Feedback** link in the footer opens a dialog with a message, an optional reply
  address and up to three files. Screenshots are shrunk to 1600 px and re-encoded before sending.
- The app version is attached automatically; nothing else is — no device model, no Android
  version, no account.
- Under the form, a live preview shows the report as the dashboard receives it — the message, the
  reply address, the app version, the time and the file count — so it is clear where the report goes
  and what it carries.
- The moderation dashboard shows an attached screenshot inline in the report, full card width, and
  opens it full size on tap. Other attachments stay a named file.
### Security
- Feedback and its attachments are create-only collections: a client can write but never read,
  change or delete, so a report is visible only through the moderation dashboard.

## [0.29] — 2026-11-30

### Security
- The downloaded APK is hashed a second time immediately before `pm install`. The confirm dialog can
  stay open for minutes, and on Android 10 and older another app with storage access can rewrite the
  file in that window; it is now refused if it changed.
- A release whose APK has no published SHA-256 is refused, instead of installed without that check.
- The signing keystore no longer uses a default password. Key and certificate are unchanged, so 0.29
  updates over 0.28 normally.
- `build.sh` takes the signing password from `KEYPASS` or `~/.config/fflagstudio/keystore.pass`;
  neither the keystore nor its password is in the repository.

## [0.28] — 2026-11-30

### Security
- Updates are checked before anything is installed: HTTPS from a GitHub host, length and SHA-256
  against the digest GitHub publishes for the asset, package `com.kizu.fflagstudio`, a versionCode
  higher than the installed build, and the same signing certificate. A file that fails is deleted.
### Added
- Update dialog showing the version, size, SHA-256 and signer fingerprint read out of the downloaded
  file, with **Install** and **Cancel**; nothing installs by itself.
- Tapping the version chip shows the installed build's signing certificate.
### Changed
- Update downloads use connect and read timeouts and a size cap.

## [0.27] — 2026-11-30

### Added
- Ask AI keeps the conversation: the last 8 exchanges are stored on the phone and sent with every
  question, so follow-ups like "and what about the fps one?" work.
- The dialog reopens with the previous thread as You/AI blocks, and survives closing the dialog and
  restarting the app.
- **New** starts a clean chat and deletes the transcript.
### Changed
- The transcript is bounded to 4,000 characters per message and 12,000 in total, so a long chat does
  not make every request bigger. Stored locally only.

## [0.26] — 2026-11-29

### Fixed
- String flags holding `null` or `1` were rejected as "expected string" when merging a public preset,
  importing a share code, adding a flag, or accepting an Ask AI suggestion. The prefix decides the
  type, so `FString`/`DFString` values are now taken verbatim.
- Engine rebuilt for all four ABIs, with a test for string values that look like JSON.

## [0.25] — 2026-11-29

### Fixed
- The public list could stay empty for an hour after presets were approved, because the empty result
  had been cached.
### Changed
- Empty results are not cached; the cache window is 15 minutes instead of 60.
### Added
- **Refresh** in the public list dialog, which bypasses the cache.

## [0.24] — 2026-11-29

### Fixed
- Publishing failures did not say what was wrong. The app now checks the same limits as the rules
  before sending and names the field: "the name is 52 characters; the public list allows 60".
- Server refusals open a readable, copyable dialog with the server's own message; sign-in failures
  are reported as sign-in failures.
### Changed
- Limits raised to 60 characters for name and credit line, 60,000 for the code (~8,000 flags) and
  6,000 flags per preset. The Firestore rules must match.

## [0.23] — 2026-11-29

### Added
- Publishing from the app: the preset code, its name and an optional credit line go to a queue that
  only the maintainer can read.
- The public list shows approved presets and merges one on tap.
### Changed
- Anonymous sign-in only, token in private preferences. Publishing an identical preset twice is
  refused.
### Security
- Queue rules deny read, update and delete from clients, so nothing reaches users without approval
  and a spam flood costs free quota rather than money.

## [0.22] — 2026-11-29

### Added
- Share codes: `FFS1:` plus gzipped url-safe base64 of the name and flags — about 1 KB for 300 flags —
  copyable or sent through the Android share sheet.
- **Import code** accepts a bare code or a whole message containing one. Every key passes through the
  engine first and refused keys are counted.
- Public list backed by `presets/index.json`, with a prefilled GitHub issue for submissions.
### Changed
- Importing never writes to the device; only **Apply** does.

## [0.21] — 2026-11-28

### Added
- Ask AI works with any OpenAI-compatible endpoint: base URL, `/v1` URL, bare host or full
  chat-completions URL, plus model id and key. A local server needs no key.
- **Fetch** lists the model ids the endpoint actually serves; any id can still be typed.
### Changed
- The grounding brief covers typed values, the F/DF/SF lifetime letters and the flat file shape, and
  the model is told to mark guesses as guesses. Limits raised to 20 per hour and 100 per day.
### Fixed
- Server errors name the cause: 401 key rejected, 402 no credits, 404 endpoint or model not found,
  429 rate limited.

## [0.20] — 2026-11-27

### Added
- Ask AI: one question per send, answered from a fixed FastFlag brief, with a key you supply and that
  is stored in private app storage only.
- Every proposed flag is validated by the engine before it can enter your set.
- On-device limits: 5 seconds between questions, 8 per hour, 30 per day, remainder shown. A 402
  retries the free variant once.
### Changed
- Action row is Add / Preset / JSON, Ask AI / Clear all / Update, with Apply full width underneath.

## [0.19] — 2026-11-24

### Added
- One APK per ABI in every release; the updater downloads the matching one, about 220 KB instead of
  the ~700 KB universal build.
### Changed
- Updates install from the app's own storage instead of pushing the APK through Shizuku as base64;
  the old path stays as a fallback.

## [0.18] — 2026-11-24

### Changed
- The boolean control shows the value itself, `true` or `false`, widened to 66 dp.

## [0.17] — 2026-11-24

### Fixed
- The system switch was invisible against the row background, so a boolean flag read as a dot that
  appeared and disappeared. Booleans now use a drawn pill: filled when on, outlined when off.

## [0.16] — 2026-11-24

### Added
- `FFlag` and `DFFlag` rows are toggles instead of text fields. A flip is committed immediately and
  still only reaches the client on **Apply**.

## [0.15] — 2026-11-24

### Added
- Universal APK: the engine ships for `arm64-v8a`, `armeabi-v7a`, `x86_64` and `x86`.

## [0.14] — 2026-11-24

### Added
- Full-width update banner under the action row when a newer release exists, hidden when the build is
  current.

## [0.13] — 2026-11-24

### Added
- Presets are your own saved sets: save the current flags under a name, merge a preset back into the
  current set, delete it, with an empty state until the first one is saved.
### Removed
- The built-in `fps`, `performance` and `clean` presets.

## [0.12] — 2026-11-24

### Changed
- New UI: header card with status and version chip, 3×2 action grid, live search counter,
  **Roblox | VNG** segmented control, card-style flag rows, themed system bars.
- Deterministic client restart, so the system "keeps stopping" dialog is not provoked.

## [0.11] — 2026-11-21

### Changed
- Undo became **Clear all**: emptying the editor and applying writes an empty file.
### Removed
- Optimize and the AI Prompt button.

## [0.10] — 2026-11-21

### Fixed
- Optimize no longer rewrites flag values. It reads the client crash buffer and acts only when a crash
  is actually there.

## [0.9] — 2026-11-21

### Fixed
- The updater left its downloaded APK behind, because installing kills the process before a follow-up
  `rm` can run. Install and cleanup are now one remote shell command.

## [0.8] — 2026-11-21

### Added
- Device tuning on import: fps, buffer, MSAA and quality caps from RAM and core count, PC-only keys
  dropped, heavy features off on low-end phones.
- Self-update from the latest release through Shizuku, with no unknown-sources prompt.

## [0.7] — 2026-11-21

### Changed
- The list is a recycled ListView — about ten live row views instead of 1,300 — with a live filter and
  edits committed on blur and on Apply.

## [0.6] — 2026-11-21

### Fixed
- Lenient import: `FLog`/`DFLog` accepted, bare names that duplicate a prefixed key dropped, orphan
  bare names written as both variants, and the report copyable.

## [0.5] — 2026-11-21

### Fixed
- Drafts are versioned and keep only unapplied edits, so a draft written while Shizuku was unavailable
  can no longer shadow the real flag file.
### Added
- Adaptive app icon, and Copy / Share for the AI prompt.

## [0.4] — 2026-11-21

### Added
- Autosave: the working set is stored on every change and on pause, and restored on reopen even if
  **Apply** was never pressed.
- AI prompt button with the flag format rules, the client version, the current flags and a goal slot.
- Adaptive app icon with a monochrome layer, and the same mark in the header.
