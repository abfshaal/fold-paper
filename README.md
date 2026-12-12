# Fold Paper

A calm, paper-like home screen for Android. It has no app grid and no endless pages: just the apps you choose, the time, today's tasks and a line or two you want to remember today. It was designed on a Galaxy Z Fold and makes the most of a foldable, but it works on ordinary phones too.

## What it does

- **A short, fixed home.** Up to 12 apps you pick, in one column on a phone or the cover screen and two columns when unfolded. It never scrolls. Hold the paper to edit.
- **Tasks for today.** Open tasks sit beside or under the clock. Tap a ring to finish one, swipe right for the full list, or type `t call the bank` in search.
- **Quotes for today.** Short lines you write to yourself for the day appear as a block quote under the clock. Type `q slow is smooth` in search, or use *+ Quote for today*. After midnight they move to *Earlier*.
- **Swipe down to search.** Your keyboard opens straight away. Press Enter for the top result, or use the A–Z strip to browse without typing.
- **Split-screen buttons (foldables and tablets).** Unfolded, an *On screen* bar along the bottom lets you open an app beside home, make one half full screen, or swap halves. Small minimise handles appear on split apps.
- **Pop-up windows** (Samsung and other phones with freeform windows): hold an app → *Open in pop-up* opens it as a phone-shaped floating window.
- **Line-art icons** that match a line-drawn wallpaper (Settings → Icons), and dark wallpapers dimmed gently toward black.
- **Notification lines.** With notification access, the newest notification shows in red under its app. Nothing is stored or sent.
- **Utility bubble.** An optional floating bubble with screenshot, flashlight, notifications, lock screen and quick commands.

## Install

1. On your phone, open the [latest release](../../releases/latest) and download `fold-paper-vX.Y.Z.apk`.
2. Open it and allow your browser or file manager to install unknown apps when Android asks.
3. Press Home and choose **Fold Paper**, then *Always*. You can also use Settings → Apps → Default apps → Home app.

Requires **Android 12L (API 32) or newer**. Updates install over the top as long as they come from this repo's releases.

> Play Protect may warn about an app that uses accessibility services. Fold Paper works without any extra access. The
> optional features below are why the access exists, and the app talks to nothing outside your phone.

### Optional extras

| Feature | What to turn on |
| --- | --- |
| Utility bubble, split-screen handles | Settings → Accessibility → Installed apps → **Fold Paper pane controls** |
| Red notification lines | Fold Paper Settings → Notification lines → *Allow notification access* |
| Swipe left/up accessibility menu | One-time grant from a computer: `adb shell pm grant dev.fold.paper android.permission.WRITE_SECURE_SETTINGS`, then Fold Paper Settings → Gestures |

On **Android 13 and newer**, sideloaded apps can't get accessibility or notification access until you allow it. If
the switch is greyed out ("Restricted setting"), go to Settings → Apps → Fold Paper, tap **⋮** at the top right, and choose
**Allow restricted settings**. Then try again.

## Privacy

Fold Paper has no analytics, no ads and no accounts. Tasks, quotes and settings stay on the phone in the app's
own storage. The Internet permission is used only to talk to `127.0.0.1` for the optional, advanced pop-up scaler
(see [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)), which is off by default.

## Known limitations

- The split-screen and pop-up extras are built on Samsung's One UI behaviour. On other foldables and tablets, some
  of the half-swapping controls may tell you to use the system's own split controls instead.
- On very small screens (around 360 × 640 dp) or with very large font sizes, fewer home apps fit. The rest stay in
  search.

## Build from source

Requires JDK 17 and the Android SDK (platform 35).

```sh
./gradlew assembleDebug                 # app/build/outputs/apk/debug/app-debug.apk
./gradlew lintRelease                   # static checks
```

Signed release builds read their key from a properties file kept **outside** the repo:

```sh
./gradlew assembleRelease -PkeystoreProperties=/path/to/keystore.properties
```

```properties
storeFile=/path/to/release.jks
storePassword=…
keyAlias=…
keyPassword=…
```

GitHub Actions (`.github/workflows/build.yml`) builds and lints every push. Pushing a tag such as `v1.1.0` builds
a signed APK and attaches it to a GitHub Release. This needs the four `SIGNING_*` repository secrets described in
the workflow file.

Architecture notes, gesture details and on-device test scripts are in [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)
and `scripts/`.

## Licence

Fold Paper is free software under the [GNU General Public License v3.0](LICENSE).

Bundled third-party material:
- **Fraunces** font, SIL Open Font License 1.1 (`app/src/main/assets/licenses/OFL-Fraunces.txt`)
- **Shizuku API** by RikkaApps, Apache License 2.0 (Gradle dependency)
