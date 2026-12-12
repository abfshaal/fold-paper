# Fold Paper: developer notes

A paper-style home screen for the Galaxy Z Fold 8 (inner 932 × 704 dp, cover 475 × 751 dp). It installs as `dev.fold.paper`.

## Home
- A fixed list of up to 12 chosen apps that never scrolls. Unfolded: two columns of six beside the clock, widgets and the *On screen* bar. Folded or in one half: one column whose rows squeeze from 58 to 46 dp before any app is left out (11 fit on the cover screen without widgets; `HomeList`).
- Hold the paper → Edit home apps (drag ≡ to reorder, − to remove, + to add), Add a widget, or Settings.
- Hold an app → Open beside home, Add to / Remove from home, App info. Double tap opens it beside home (Settings → Gestures).
- Hold an app → Open in pop-up (also *Pop-up* on the top search result) opens it in Samsung pop-up view as a centred, phone-shaped 1:2 window (`openInPopup`, `popupBounds` in `LauncherActivity`). Needs no special permission.
- With notification access, the newest notification shows in red under its app (`PaperNotifications`). Nothing is stored.

## Tasks
Today's open tasks sit beside the clock when folded (up to three lines, costing the app rows nothing) and under it
when unfolded. Tap a ring to finish one; tap the block, or swipe right on home, for the full list (`PaperTasks.show`):
tap to finish or reopen, hold to delete, *Clear* removes finished ones, and the field at the bottom adds with Enter.
In search, `t call the bank` (also `todo …`, `task …`, `+ …`) then Enter adds a task. Tasks are stored under
`paperTasks` in the launcher preferences, so backups carry them. Settings → Gestures turns the swipe off.

## Quotes
Lines you write to yourself as reminders for the day (`PaperQuotes`). Today's show on home as a block quote: one
under the clock when folded (two lines at most; with several, the next one each time home comes back), up to three
under the tasks when unfolded. With none, folded shows only "+ Quote for today" beside "+ New task"; folded rows squeeze to 42 dp to make room for a quote. Tap the quote, or hold the paper →
*Quotes for today*, for the sheet: Enter adds, hold deletes. A quote belongs to the day it was written; after
midnight it moves to *Earlier*, where a tap brings it back for today. In search, `q slow is smooth` (also
`quote …`, or a line starting with `"`) then Enter adds one. Stored under `paperQuotes`. The sheet itself
(`PaperSheet`) is shared with tasks.

## Line-art icons
Settings → Icons → Line-art icons (on by default) redraws every app icon as its outlines in one colour, to match a line-drawn wallpaper. `LineTrace` is the edge tracer (plain arrays, no Android, so it can be run on a desktop JVM); `LineIcons` renders, caches and tints the result for home, search and the editor. An icon with nothing to trace becomes its first letter in a ring.

## Dark wallpapers
A mostly dark picture (`WallpaperTone.darkImage`) is dimmed toward black instead of veiled with paper, 65% by default (`PaperBackdrop.DIM`; the Wallpaper screen's slider edits it). It dims further while search is open. An app with a notification line shows its line icon in the accent colour.

## Search
An A–Z strip under the tabs browses without typing: touch or slide to a letter for the apps filed under it in name order; touch the chosen letter again to go back to recents (`LetterStrip`). Double tap for "beside home" is ignored on the cover screen (`folded()`), so single taps open at once there.

Swipe down anywhere. The keyboard opens straight away, Enter opens the top result, and All / Personal / Work filters the list. Unfolded, the top result also offers *Full* and *Beside home*. When home is in a half, it offers *Left half* and *Right half* (the other half uses `PaneAccessibilityService.replaceWith`).

## Accessibility menu
Swipe left or up on home (a quick flick, outside widgets) for the same services as Side + Volume up, each with a tick to switch it on or off (`AccessMenu`). Switching needs a one-time grant, which survives updates but not a reinstall:
```
adb shell pm grant dev.fold.paper android.permission.WRITE_SECURE_SETTINGS
```
Without it the swipe opens Android's Accessibility settings. Settings → Gestures turns the swipe off.

## Utility bubble
A bubble floats over every app (`UtilityBubble`, drawn by the pane accessibility service). At rest it is drawn at 22% opacity (`IDLE_ALPHA`), a faint trace for someone who knows where it is; it becomes clear while touched or while its tools are open. Drag it anywhere; its place is remembered across folding. Tap it and the tools fan out in a ring, or in an arc near an edge or corner: Screenshot (the bubble hides first), Flashlight (on/off), Accessibility menu, Notifications, Lock screen. It is hidden on the lock screen. Add a tool by adding a `Tool` to the list in the constructor. Settings → Gestures turns it off.

## Panes
The *On screen* bar shows the two most recent apps to open beside home. In a split, it names the other half's app, and tapping it makes that app full screen (`PaneAccessibilityService.makeFull`). Minimise handles, recents and the Home left/right tiles work as in Fold Launcher (accessibility drag-to-split or Shizuku).

## Setup on the phone
1. Settings → Set as home app.
2. Accessibility → Installed apps → **Fold Paper pane controls**.
3. Optional: Settings → Notification lines → allow access.

Settings → Backup exports and imports settings and home apps.

## Build
```
./gradlew assembleDebug
# On an ARM64 Linux host (e.g. Termux/proot) pass a native aapt2:
#   ./gradlew assembleDebug -Pandroid.aapt2FromMavenOverride=/path/to/aapt2
```
Fraunces (SIL OFL) is bundled in `res/font`. Its licence is in `assets/licenses/OFL-Fraunces.txt`.

## App-open animation (2026-12-03)
On this phone (Android 17, One UI 9) a third-party launcher's `makeScaleUpAnimation` / `makeClipRevealAnimation`
hints are ignored and the system plays its generic slide-in; the stock icon zoom needs the system-only
`CONTROL_REMOTE_APP_TRANSITION_ANIMATIONS`. `Intent.FLAG_ACTIVITY_NO_ANIMATION` is honoured (apps then appear instantly). A launcher-drawn opening built on
that (a sheet growing from the tapped row, then a no-animation launch) was tried and removed the same day: the user
found it looked bad. Fold Paper is back to a plain `startActivity` and the system's slide.

## Quick commands
A tool on the utility bubble lists apps' *Add to Home screen* shortcuts, filed there through
`PinShortcutActivity` and run with `LauncherApps.startShortcut`.


## Pop-up scaling (PopupScaler, watchdog, ScalerKeeper)
`PopupScaler` gives each pop-up window a density at which it lays out as a 412 dp phone. It is a shell process started over adb, and Android kills it whenever adbd restarts; toggling Wireless debugging restarts adbd (tested 2026-12-04). Without it a pop-up is laid out at the raw 420 dpi, e.g. 220 dp wide with oversized content.

Two parts keep it alive:
- `scripts/popup_watchdog.py` runs in the Linux session, checks every 30 s over its own adb server (port 5038, device `127.0.0.1:<port>`) and restarts the scaler. Log and last port: `~/.cache/popup-watchdog.log`, `~/.cache/popup-watchdog.port` (the port is also the current Wireless debugging port).
- `ScalerKeeper` (in the pane accessibility service; Settings → Gestures → *Keep pop-up windows phone-sized*) asks the watchdog on 127.0.0.1:47631 once a minute. On `need-port` it turns Wireless debugging on (once per Wi-Fi connection, needs WRITE_SECURE_SETTINGS), finds this phone's port over mDNS and sends it. This is why the app holds INTERNET; it only talks to localhost.

The watchdog must be running for any of this to work. Start it from Termux (not from inside a Linux login, which kills its children on exit):
```
(setsid nohup proot-distro login ubuntu -- python3 /path/to/fold-paper/scripts/popup_watchdog.py >/dev/null 2>&1 &)
```
Put that line in Termux's `~/.bashrc` to start it with every Termux shell; a second copy exits at once.
