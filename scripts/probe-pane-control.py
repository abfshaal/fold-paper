"""On-device regression: a fixture app + Termux, actual APK controller, restore Termux in finally."""
import json
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

ADB = os.environ.get("FOLD_ADB_BIN", "adb")
ADDRESS = os.environ["FOLD_ADB_ADDRESS"]
FIXTURE_PACKAGE = os.environ.get("FOLD_FIXTURE_PACKAGE", "com.sec.android.app.popupcalculator"
                                 if os.environ.get("FOLD_USE_SWIPE") == "1" else "com.android.settings")
FIXTURE_LABEL = os.environ.get("FOLD_FIXTURE_LABEL", "Calculator"
                               if FIXTURE_PACKAGE == "com.sec.android.app.popupcalculator" else "Settings")


def shell(*args):
    result = subprocess.run([ADB, "-s", ADDRESS, "shell", *args],
                            capture_output=True, text=True, timeout=25)
    if result.returncode:
        raise RuntimeError(result.stderr.strip() or result.stdout.strip())
    if "Error:" in result.stdout:
        raise RuntimeError(result.stdout.strip())
    return result.stdout


def state():
    entries = {}
    pattern = (r"task=(\d+) listener=(.*?) wmMode=(\d+) pkg=(\S*) "
               r"bounds=(Rect\(.*?\)) running=(\w+) visible=(\w+) focused=(\w+)")
    for line in shell("wm", "shell", "dump").splitlines():
        match = re.search(pattern, line)
        if not match:
            continue
        task, listener, mode, package, bounds, running, visible, focused = match.groups()
        entries[int(task)] = {"task": int(task), "mode": int(mode), "package": package,
                              "bounds": bounds, "visible": visible == "true", "running": running == "true"}
    return entries


def wait_for(predicate):
    deadline = time.monotonic() + 6
    while time.monotonic() < deadline:
        observed = state()
        if predicate(observed):
            return observed
        time.sleep(0.2)
    relevant = [v for v in observed.values() if v["package"] in
                ("dev.foldlauncher", "com.termux", FIXTURE_PACKAGE)]
    print("LAST OBSERVATION:", json.dumps(relevant), flush=True)
    raise AssertionError("Window condition did not become true within six seconds")


def dismiss_keyboard():
    # Let picker/IME transitions settle: a Back sent after an IME has already begun
    # hiding can otherwise reach the underlying app and dismiss its activity.
    time.sleep(.5)
    if "mInputShown=true" not in shell("dumpsys", "input_method"):
        return
    shell("input", "keyevent", "BACK")
    deadline = time.monotonic() + 4
    while "mInputShown=true" in shell("dumpsys", "input_method") and time.monotonic() < deadline:
        time.sleep(.2)
    assert "mInputShown=true" not in shell("dumpsys", "input_method"), "Back did not dismiss the fixture keyboard"


def foreground_terminal():
    shell("am", "start", "-W", "--user", "0", "-f", "0x10000000", "-n", "com.termux/.app.TermuxActivity")


def swipe_handles():
    handles = {}
    dump = shell("dumpsys", "window", "windows")
    for block in re.split(r"(?=  Window #\d+)", dump):
        # An attached app window also lists its child windows; match the window's own header.
        title = re.search(r"Fold minimise (left|right)", block.splitlines()[0] if block.splitlines() else "")
        if not title:
            continue
        if "isOnScreen=true" not in block or "isVisible=true" not in block or "Surface: shown=true" not in block:
            continue
        frame = re.search(r"\bframe=\[(\d+),(\d+)\]\[(\d+),(\d+)\]", block)
        if frame:
            handles[0 if title.group(1) == "left" else 1] = tuple(map(int, frame.groups()))
    return handles


def wait_handles(expected, above=None, keyboard_span=None):
    deadline = time.monotonic() + 8
    while time.monotonic() < deadline:
        handles = swipe_handles()
        if set(handles) == expected and (above is None or all(
                frame[3] <= above for frame in handles.values()
                if keyboard_span is None or frame[0] < keyboard_span[1] and frame[2] > keyboard_span[0])):
            return handles
        time.sleep(0.3)
    raise AssertionError(f"Expected swipe handles {expected}, observed {handles}")


def swipe_minimise(side, selected, survivor, before):
    keyboard_shown = "mInputShown=true" in shell("dumpsys", "input_method")
    if os.environ.get("FOLD_REQUIRE_KEYBOARD") == "1":
        if not keyboard_shown:
            terminal = next(before[task] for task in (selected, survivor)
                            if before[task]["package"] == "com.termux")
            left, top, right, bottom = map(int, re.findall(r"\d+", terminal["bounds"]))
            shell("input", "tap", str((left + right) // 2), str(top + (bottom - top) // 3))
            deadline = time.monotonic() + 3
            while not keyboard_shown and time.monotonic() < deadline:
                time.sleep(0.2)
                keyboard_shown = "mInputShown=true" in shell("dumpsys", "input_method")
        assert keyboard_shown, "This case requires the keyboard to be open before the swipe"
    print("KEYBOARD SHOWN:", keyboard_shown, flush=True)
    expected = {side} if before[survivor]["package"] == "dev.foldlauncher" else {0, 1}
    if keyboard_shown:
        focused = next(int(match.group(1)) for line in shell("wm", "shell", "dump").splitlines()
                       if (match := re.search(r"task=(\d+).*visible=true focused=true", line)))
        assert focused in (selected, survivor), "Keyboard focus left the fixture split"
        keyboard_side = side if focused == selected else 1-side
        wait_handles(expected - {keyboard_side})
        print("PASS: keyboard-focused control hidden; the other half remains available", flush=True)
        dismiss_keyboard()
    handles = wait_handles(expected)
    x1, y1, x2, y2 = handles[side]
    print("DOUBLE-TAP BAR:", "left" if side == 0 else "right", handles[side], flush=True)
    x, y = (x1 + x2) // 2, (y1 + y2) // 2
    if os.environ.get("FOLD_TEST_NEGATIVE_GESTURES") == "1":
        density = (y2 - y1) / 28
        for command in [("tap", str(x), str(y)),
                        ("swipe", str(x), str(y), str(x), str(y - round(24 * density)), "250"),
                        ("swipe", str(x), str(y), str(x + round(80 * density)), str(y - round(80 * density)), "350"),
                        ("swipe", str(x), str(y), str(x), str(y-round(100*density)), "350")]:
            shell("input", *command)
            time.sleep(0.8)
            observed = state()
            for task in (selected, survivor):
                assert observed[task] == before[task], "An incomplete gesture changed the split"
        print("PASS: single tap and short/diagonal/full swipe left both app tasks unchanged.", flush=True)
    # Two taps in one injected input sequence; separate ADB calls can exceed Android's timeout.
    shell("CLASSPATH=/data/local/tmp/fold-keyboard-ui.jar", "app_process", "/system/bin", "KeyboardUiDump", "double-tap", f"{x},{y}")


def reopen_app_from_home(app, home, survivor, before):
    def tap(predicate):
        shell("uiautomator", "dump", "/data/local/tmp/fold-pane-ui.xml")
        root = ET.fromstring(shell("cat", "/data/local/tmp/fold-pane-ui.xml"))
        for node in root.iter("node"):
            if node.get("package") == "dev.foldlauncher" and predicate(node):
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
                shell("input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
                return
        raise AssertionError("Expected launcher search control was absent")

    tap(lambda n: n.get("content-desc") == "All apps")
    tap(lambda n: n.get("class") == "android.widget.EditText")
    shell("input", "text", FIXTURE_LABEL)
    time.sleep(0.5)
    shell("input", "keyevent", "KEYCODE_ENTER")
    after = wait_for(lambda s: s.get(app, {}).get("visible") and s.get(survivor, {}).get("visible"))
    time.sleep(1)
    after = state()
    assert after[app]["mode"] == 6, "Enter opened the app full-screen"
    assert after[app]["bounds"] == before[home]["bounds"], "Enter opened the app in a different half"
    assert after[survivor]["mode"] == 6 and after[survivor]["bounds"] == before[survivor]["bounds"], "Enter changed the other pane"
    print("PASS: Enter reopened", FIXTURE_LABEL, "in the restored home half and preserved the other app.", flush=True)


def run():
    requested = sys.argv[1] if len(sys.argv) > 1 else "both"
    assert requested in ("left", "right", "both")
    initial = wait_for(lambda s: any(v["package"] == "com.termux" and v["visible"] and v["mode"] == 1
                                    for v in s.values()))
    terminal = next(v["task"] for v in initial.values() if v["package"] == "com.termux" and v["visible"])
    assert initial[terminal]["mode"] == 1, "Start with Termux full-screen on the unfolded phone"
    if os.environ.get("FOLD_USE_SWIPE") == "1":
        wait_handles({0, 1})
    sides = [0, 1] if requested == "both" else [0 if requested == "left" else 1]
    homes = {}
    try:
        for side in sides:
            component = "dev.foldlauncher/." + ("LeftPaneActivity" if side == 0 else "RightPaneActivity")
            shell("am", "start", "-W", "--user", "0", "-f", "0x10000000", "-n", component)
            observed = state()
            homes[side] = next(v["task"] for v in observed.values() if v["package"] == "dev.foldlauncher" and v["visible"])
        foreground_terminal()
        wait_for(lambda s: s.get(terminal, {}).get("visible") and s[terminal]["mode"] == 1)
        uid_match = re.search(r"uid:(\d+)", shell("pm", "list", "packages", "--user", "0", "-U", "dev.foldlauncher"))
        assert uid_match, "Launcher UID not found"
        uid = int(uid_match.group(1))
        if FIXTURE_PACKAGE == "com.android.settings":
            shell("am", "start", "-W", "--user", "0", "-a", "android.settings.SETTINGS")
        else:
            component = shell("cmd", "package", "resolve-activity", "--brief", "--user", "0",
                              "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER",
                              "-p", FIXTURE_PACKAGE).strip().splitlines()[-1]
            assert "/" in component, "Fixture app has no launcher activity"
            shell("am", "start", "-W", "--user", "0", "-n", component)
        observed = wait_for(lambda s: any(v["package"] == FIXTURE_PACKAGE and v["visible"] for v in s.values()))
        app = next(v["task"] for v in observed.values() if v["package"] == FIXTURE_PACKAGE and v["visible"])
        shell("wm", "shell", "splitscreen", "moveToSideStage", str(terminal), "1")
        wait_for(lambda s: s.get(app, {}).get("visible") and s.get(terminal, {}).get("visible")
                 and s[app]["mode"] == 6 and s[terminal]["mode"] == 6)
        time.sleep(1.5)
        occupants = [app, terminal]
        for side in sides:
            before = state()
            selected, survivor, home = occupants[side], occupants[1 - side], homes[side]
            print("BEFORE:", json.dumps([before[selected], before[survivor]]), flush=True)
            if os.environ.get("FOLD_TEST_SHADE") == "1":
                shell("cmd", "statusbar", "expand-settings")
                time.sleep(0.5)
            if os.environ.get("FOLD_USE_SWIPE") == "1":
                swipe_minimise(side, selected, survivor, before)
            elif os.environ.get("FOLD_USE_SHIZUKU") == "1":
                # Exercise the real TileService -> app Binder client -> Shizuku user service.
                shell("cmd", "statusbar", "expand-settings")
                time.sleep(0.5)
                tile = "dev.foldlauncher/." + ("LeftHomeTile" if side == 0 else "RightHomeTile")
                shell("cmd", "statusbar", "click-tile", tile)
            else:
                command = ("CLASSPATH=/data/local/tmp/fold-task-probe.jar:/data/local/tmp/fold-launcher-test.apk "
                           f"app_process / PaneEngineProbe {side} {home} {uid}")
                print(shell(command).strip(), flush=True)
            triggered = time.monotonic()
            wait_for(lambda s: s.get(survivor, {}).get("visible") and s.get(home, {}).get("visible")
                     and not s.get(selected, {}).get("visible"))
            elapsed_ms = round((time.monotonic() - triggered) * 1000)
            print("MINIMISE RESPONSE:", elapsed_ms, "ms after input completed", flush=True)
            time.sleep(2)
            after = state()
            assert after[survivor]["visible"] and after[home]["visible"], "Replacement did not persist"
            assert selected in after and after[selected]["running"] and not after[selected]["visible"], "Selected app was not preserved in the background"
            assert after[survivor]["mode"] == 6 and after[home]["mode"] == 6, "Split collapsed"
            assert after[survivor]["bounds"] == before[survivor]["bounds"], "Other app moved or resized"
            assert after[home]["bounds"] == before[selected]["bounds"], "Home replaced the wrong half"
            print("AFTER:", json.dumps([after[survivor], after[home], after[selected]]), flush=True)
            print("PASS:", "left" if side == 0 else "right", "minimise preserved the other pane", flush=True)
            maximum_ms = int(os.environ.get("FOLD_MAX_MINIMISE_MS", "0"))
            if maximum_ms:
                assert elapsed_ms <= maximum_ms, f"Minimise took {elapsed_ms} ms; maximum is {maximum_ms} ms"
            occupants[side] = home
            if os.environ.get("FOLD_USE_SWIPE") == "1":
                wait_handles({pane for pane, task in enumerate(occupants) if task not in homes.values()})
            if side == 0 and os.environ.get("FOLD_TEST_REOPEN") == "1":
                reopen_app_from_home(app, home, survivor, after)
                occupants[side] = app
    finally:
        shell("rm", "/data/local/tmp/fold-pane-ui.xml") if os.environ.get("FOLD_TEST_REOPEN")=="1" else None
        shell("wm", "shell", "splitscreen", "exitSplitScreen", str(terminal))
        restored = state()
        if not restored.get(terminal, {}).get("visible"):
            shell("wm", "shell", "splitscreen", "moveToSideStage", str(terminal), "1")
            time.sleep(0.5)
            shell("wm", "shell", "splitscreen", "exitSplitScreen", str(terminal))
        restored = wait_for(lambda s: s.get(terminal, {}).get("visible") and s[terminal]["mode"] == 1)
        print("RESTORED:", json.dumps(restored[terminal]), flush=True)
        if os.environ.get("FOLD_USE_SWIPE") == "1":
            wait_handles({0, 1})
            print("PASS: full-screen bars return after leaving split-screen.", flush=True)


if __name__ == "__main__":
    run()
