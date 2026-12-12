<div align="center">

# Fold Paper

**A calm, paper-like home screen for Android foldables (and ordinary phones).**

No app grid. No endless pages. Just the apps you chose, the time, today's tasks and a line you want to remember today.

[**Download the latest APK**](../../releases/latest) · Free and open source (GPL-3.0) · No ads, no accounts, no tracking

</div>

## Screenshots

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/cover-home.png" width="200" alt="Home with today's tasks and a quote"><br><sub>Home</sub></td>
    <td align="center"><img src="docs/screenshots/search.png" width="200" alt="Swipe-down search with the A–Z strip"><br><sub>Swipe down to search</sub></td>
    <td align="center"><img src="docs/screenshots/tasks.png" width="200" alt="Today's tasks"><br><sub>Swipe right for tasks</sub></td>
    <td align="center"><img src="docs/screenshots/bubble.png" width="200" alt="The utility bubble's ring of tools"><br><sub>Utility bubble</sub></td>
  </tr>
</table>

<sub>Galaxy Z Fold cover screen, line-art icons on. Wallpaper is a generic sample.</sub>

### Unfolded: side by side

<table>
  <tr>
    <td align="center" width="50%"><img src="docs/screenshots/unfolded-home.png" alt="Unfolded home with the On screen bar"><br><sub>Unfolded home. The <i>On screen</i> bar opens recent apps beside home</sub></td>
    <td align="center" width="50%"><img src="docs/screenshots/unfolded-split.png" alt="An app open beside home"><br><sub>One tap: Calculator beside home, with a button to make it full screen</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/open-beside-menu.png" alt="Hold an app: Open beside home or Open in pop-up"><br><sub>Hold any app: <i>Open beside home</i> or <i>Open in pop-up</i></sub></td>
    <td align="center"><img src="docs/screenshots/popup.png" alt="An app in a phone-shaped pop-up window"><br><sub>A phone-shaped pop-up window over home</sub></td>
  </tr>
</table>

## Why

Most launchers try to show you everything. Fold Paper shows you as little as possible: a short, fixed list that never scrolls, so picking up the phone doesn't pull you into it. It was designed on a Galaxy Z Fold, so the cover screen gets a tidy one-handed home and the inner screen becomes a place to work side by side.

## Main features

### A short, fixed home
- Up to **12 apps you pick**, in one column on a phone or the cover screen and two columns when unfolded. It never scrolls. Hold the paper to edit.
- **Line-art icons** (Settings → Icons) trace every app icon into white outlines, to match a line-drawn wallpaper. Dark wallpapers are dimmed gently toward black.
- **Notification lines:** with notification access, the newest notification shows in red under its app. Nothing is stored or sent.

### Tasks and quotes for today
- **Tasks** sit beside or under the clock. Tap a ring to finish one, swipe right for the full list, or type `t call the bank` in search.
- **Quotes for today** are short lines you write to yourself. They show as a block quote under the clock. Type `q slow is smooth` in search. After midnight they move to *Earlier*.

### Search
- **Swipe down** anywhere on home. The keyboard opens straight away and Enter opens the top result.
- An **A–Z strip** lets you browse every app without typing.

### Made for foldables
- **Split-screen bar (unfolded):** open an app beside home, make one half full screen, or swap halves. Small minimise handles appear on split apps.
- **Open in pop-up:** hold an app → *Open in pop-up* opens it as a phone-shaped floating window (Samsung and other phones with freeform windows).

### Quick access over any app
- **Utility bubble:** an optional floating bubble you can drag anywhere. Tap it for a ring of tools: screenshot, flashlight, notifications, lock screen, the accessibility menu and quick commands.
- **Quick commands:** in any app that offers *Add to Home screen* (a smart-home routine, say), add the shortcut to Fold Paper and run it from the bubble with one tap.
- **Accessibility menu:** swipe left or up on home to switch your accessibility services on and off (needs a one-time adb grant, below).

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
