#!/usr/bin/env python3
"""Exercise the ordinary-permission long-press action on an unlocked Fold.
Set FOLD_ADB_BIN/FOLD_ADB_ADDRESS; --cold starts a fresh launcher process.
Only launcher-owned accessibility nodes are inspected. Termux is restored afterward.
"""
import importlib.util
import re
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

spec = importlib.util.spec_from_file_location("pane", Path(__file__).with_name("probe-pane-control.py"))
pane = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pane)


def own_nodes():
    pane.shell("uiautomator", "dump", "/data/local/tmp/fold-own-ui.xml")
    root = ET.fromstring(pane.shell("cat", "/data/local/tmp/fold-own-ui.xml"))
    return [node for node in root.iter("node") if node.get("package") == "dev.foldlauncher"]


def tap_node(node, long_press=False):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    x, y = (x1 + x2) // 2, (y1 + y2) // 2
    if long_press:
        pane.shell("input", "swipe", str(x), str(y), str(x), str(y), "800")
    else:
        pane.shell("input", "tap", str(x), str(y))


def find_node(predicate):
    for node in own_nodes():
        if predicate(node):
            return node
    raise AssertionError("Expected launcher UI control was absent")


def run():
    policy = pane.shell("dumpsys", "window", "policy")
    if re.search(r"(?m)^\s*showing=true\s*$", policy):
        raise RuntimeError("Phone is locked. Unfold and unlock it before this test.")
    role = pane.shell("cmd", "role", "get-role-holders", "--user", "0", "android.app.role.HOME")
    if role.strip() != "dev.foldlauncher":
        raise RuntimeError("Set Fold Launcher as the default home app before this test.")
    initial = pane.state()
    terminal = next(v["task"] for v in initial.values() if v["package"] == "com.termux")
    try:
        if "--cold" in sys.argv:
            pane.shell("am", "force-stop", "--user", "0", "dev.foldlauncher")
        pane.shell("input", "keyevent", "KEYCODE_HOME")
        time.sleep(0.7)
        tap_node(find_node(lambda n: n.get("content-desc") == "All apps"))
        tap_node(find_node(lambda n: n.get("class") == "android.widget.EditText"))
        pane.shell("input", "text", "Settings")
        time.sleep(0.5)
        tap_node(find_node(lambda n: n.get("content-desc") == "Settings, top result, Enter to open"), long_press=True)
        tap_node(find_node(lambda n: n.get("text") == "Open beside launcher"))
        time.sleep(3)
        observed = pane.state()
        activities = pane.shell("dumpsys", "activity", "activities")
        workspace = re.search(r"\* Task\{[^\n]*?#(\d+)[^\n]*?A=\d+:dev\.foldlauncher\.workspace(?: |\})", activities)
        assert workspace, "Workspace task was not created"
        home = observed[int(workspace.group(1))]
        # Assert on the actual workspace leaf, not a stage root with copied app metadata.
        assert home["visible"] and home["mode"] == 6, "Launcher did not enter a split pane"
        settings = [v for v in observed.values() if v["visible"] and v["mode"] == 6
                    and v["package"] == "com.android.settings"]
        assert settings, "Settings did not enter the other split pane"
        assert all(v["bounds"] != home["bounds"] for v in settings), "Apps did not occupy different halves"
        print("VISIBLE WORKSPACE:", home, flush=True)
        print("PASS: Actual long-press action shows Settings beside the launcher.", flush=True)
    finally:
        pane.shell("am", "start", "-W", "--user", "0", "-f", "0x10000000", "-n", "com.termux/.app.TermuxActivity")
        pane.wait_for(lambda s: s.get(terminal, {}).get("visible") and s[terminal]["mode"] == 1)
        pane.shell("rm", "-f", "/data/local/tmp/fold-own-ui.xml")
        print("RESTORED: full-screen Termux.", flush=True)


if __name__ == "__main__":
    run()
