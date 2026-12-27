<h1 align="center"><img src="docs/logo.svg" width="38" height="38" alt=""> FFlag Studio</h1>

<p align="center">
  A FastFlag editor for Roblox and Roblox VNG on Android.<br>
  <a href="https://github.com/nani201992/fflag-studio/releases/latest/download/FFlagStudio.apk"><strong>Download the APK</strong></a>
  · <a href="docs/tutorial.mp4">Shizuku setup video</a>
  · <a href="CHANGELOG.md">Changelog</a>
</p>

Use FFlag Studio to change a few flags, import a JSON file, or switch between saved presets.
It uses [Shizuku](https://shizuku.rikka.app/) to write `/data/local/tmp/ClientAppSettings.json`.
It doesn't need root or inject anything into the game.

**Roblox and VNG share that file.** The switch in the editor picks which app to restart.
If you want different settings for each, save two presets and load the one you want before playing.

## First run

You'll need Android 8 or later and either version of Roblox.

1. **Start Shizuku.** On Android 11 or later, connect to Wi-Fi and pair through
   **Developer options → Wireless debugging**. You can do this on the phone.
   On Android 8–10, use the [computer setup instructions](https://shizuku.rikka.app/guide/setup/)
   unless you're rooted. Start Shizuku again after a reboot.
2. **Install [FFlagStudio.apk](https://github.com/nani201992/fflag-studio/releases/latest/download/FFlagStudio.apk).**
   This is the universal build. You can ignore the files with CPU names on the
   [release page](https://github.com/nani201992/fflag-studio/releases/latest).
3. **Grant access.** If the editor says `Shizuku privilege not granted`, tap **Apply** and
   allow the prompt. Take a look at the list before you tap **Apply** again. The next tap
   writes the entire list to disk.

<details>
<summary>See the pairing steps and the editor</summary>

<p>
  <img src="docs/tutorial.gif" width="240" alt="Pairing Shizuku through Android wireless debugging">
  <img src="docs/screenshot.png" width="192" alt="Flag search, client switch and editable values in v0.12">
</p>

[Watch the full setup video](docs/tutorial.mp4) · [Open the editor screenshot](docs/screenshot.png)

</details>

## Try a flag pack without losing your settings

1. In **Preset → Save current set**, give your working set a name like `Before testing`.
2. Open **JSON → .json file** and pick the pack. Review the import report, then tap **Replace**.
   You can also paste JSON directly into the box.
3. Pick **Roblox** or **VNG** and tap **Apply**. The app writes the file, reads it back,
   and restarts the selected client if the contents match.

**To go back**, tap **Clear all**, select your saved preset, then tap **Apply** once.
The order matters. A preset merges into the editor, so loading it over the test pack would
leave any extra flags in place. Clearing the editor keeps your saved presets.

To remove every override, use **Clear all → Apply**. To remove just one, search for its name,
tap **✕** on that row, then **Apply**. Edits stay in a draft until you apply them.

### Sharing presets

Tap **⤴** beside a saved preset to copy its `FFS1:` code. Anyone with the code can read the
flags. Paste a code into **Preset → Import code…** to save a copy on your phone.

**Publish to the public list** sends the preset and optional author credit for review.
Approved sets appear under **Preset → Public list**.

### What the editor checks

The [Rust parser](rust/src/lib.rs) checks the type of each value. For example, it converts
`"DFIntTaskSchedulerTargetFps": "60"` to `"DFIntTaskSchedulerTargetFps": 60`.
A valid entry can still have no effect in your version of Roblox.

| Prefix | Value |
| --- | --- |
| `FFlag`, `DFFlag` | Boolean, such as `true` |
| `FInt`, `DFInt`, `FLog`, `DFLog` | Integer, such as `60` |
| `FString`, `DFString` | Text, such as `"example"` |

On import, the app keeps valid entries and lists the ones it skipped. If a name has no
prefix, the importer looks for a matching prefixed key. Otherwise it tries to infer the
type and creates both `F` and `DF` variants. Check the report before applying a large pack.

## If something goes wrong

| What you see | What to do |
| --- | --- |
| Shizuku isn't running | Start it in Shizuku, then reopen FFlag Studio. |
| Apply failed | Tap **Copy** in the error dialog. Look for `write=denied` in the report if Shizuku is running but the file won't save. |
| Flags written, restart failed | Open the selected client manually. The write already succeeded. |
| Roblox starts and immediately closes | Try **Clear all → Apply**, then add flags back in small groups. |

Use **Feedback** at the bottom of the editor to report a problem. Include what you did and
what happened. You can attach up to three files, **3 MB each** in v0.31. Check screenshots
and logs for personal information before sending. A reply address is optional.

<details>
<summary>What leaves my phone?</summary>

- **Feedback** sends your message, optional contact, attachments, app version, time and file
  count. The app can submit reports but can't read them back. [Preview the form](docs/feedback.png).
- **Ask AI** sends your question, recent conversation, selected client, flag count and up to
  40 matching flags to the provider you choose in **Setup…**. The app stores the API key
  in its private preferences. **New** clears the local conversation. **Add flags** puts
  suggestions in the draft for you to review.
- **Update** checks GitHub Releases. The updater verifies the APK size, SHA-256, package,
  version and signing certificate before offering to install it through Shizuku.

</details>

<details>
<summary>Check the APK signature</summary>

Tap the version in the header or run `apksigner verify --print-certs FFlagStudio.apk`.
The SHA-256 fingerprint of the v0.31 signing certificate is

```text
1A:BF:8F:19:81:4F:AD:98:F3:B4:39:32:AD:F2:BA:1F:74:25:97:7A:DF:6A:D2:31:D7:7D:C8:D2:2B:60:C9:03
```

</details>

## Building in Termux

The [Android app](src/com/kizu/fflagstudio/) is written in Java. The [build script](build.sh)
packages the Rust engine for arm64, armv7, x86 and x86_64.

<details>
<summary>Tools, paths and build commands</summary>

Install a JDK, `aapt2`, `zip`, `clang`, `rust`, `rust-src` and `ndk-multilib`. The scripts
expect the following files under your Termux home directory.

| File | Source |
| --- | --- |
| `~/apkbuild/tools/android.jar` | Android SDK Platform 34 |
| `~/apkbuild/tools/d8.jar` and `apksigner.jar` | Android SDK Build Tools 34, under `lib/` |
| `~/apkbuild/shizuku/{api,provider,aidl}/classes.jar` | Extract each [Shizuku](https://github.com/RikkaApps/Shizuku-API) 13.1.5 AAR into its own directory |
| `~/apkbuild/debug.keystore` | Your signing key. Set `KEYPASS` or use `~/.config/fflagstudio/keystore.pass` for the password. |

Run these commands from the repository root.

```sh
export CARGO_TARGET_DIR="$HOME/.cache/fflagcore"
cargo test --locked --manifest-path rust/Cargo.toml
sh rust/build-android.sh
sh build.sh
```

The universal APK is `out/app.apk`. A build signed with your own key can't update over
an official build.

</details>

For backend changes, see the [preset review guide](presets/README.md),
[Firestore rules](presets/firestore.rules) and [feedback regression tests](presets/test_feedback_rules.py).

[MIT license](LICENSE) · [Shizuku API](https://github.com/RikkaApps/Shizuku-API) · [Rust dependencies](rust/Cargo.toml)
