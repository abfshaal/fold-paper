#!/usr/bin/env python3
"""Keeps Fold Paper's PopupScaler alive.

PopupScaler is a shell-uid process started over adb, so Android kills it whenever adbd restarts (wireless
debugging toggled, reboot). This watchdog runs in the Linux session on the phone, checks every 30 s and starts
the scaler again when it is gone.

It cannot discover the wireless-debugging port by itself (no mDNS inside proot), so Fold Paper's accessibility
service (ScalerKeeper) asks it for its state on 127.0.0.1:47631 and, when it answers "need-port", turns wireless
debugging on, finds the port and sends "port N". The watchdog only ever connects to 127.0.0.1, i.e. this phone.

It uses its own adb server (port 5038) so its localhost device never shows up in the adb the user works with.
"""
import os
import socket
import subprocess
import sys
import time

LISTEN = ("127.0.0.1", 47631)
STATE = os.path.expanduser("~/.cache/popup-watchdog.port")
LOG = os.path.expanduser("~/.cache/popup-watchdog.log")
ADB = os.environ.get("FOLD_ADB_BIN", "adb")
ENV = dict(os.environ, ANDROID_ADB_SERVER_PORT="5038")
START = ("CLASSPATH=$(pm path dev.fold.paper | cut -d: -f2) setsid nohup app_process / "
         "dev.foldlauncher.PopupScaler >/data/local/tmp/popupscaler.log 2>&1 </dev/null &")
last_note = ""


def note(text):
    global last_note
    if text == last_note:
        return
    last_note = text
    try:
        if os.path.exists(LOG) and os.path.getsize(LOG) > 200_000:
            os.replace(LOG, LOG + ".1")
        with open(LOG, "a") as log:
            log.write(time.strftime("%Y-%m-%d %H:%M:%S ") + text + "\n")
    except OSError:
        pass


def adb(*args, timeout=15):
    try:
        done = subprocess.run([ADB, *args], env=ENV, capture_output=True, text=True, timeout=timeout)
        return done.returncode, done.stdout + done.stderr
    except (subprocess.TimeoutExpired, OSError) as error:
        return 1, str(error)


def saved_port():
    try:
        with open(STATE) as state:
            return int(state.read().strip())
    except (OSError, ValueError):
        return 0


def connected():
    """The localhost serial that is in the 'device' state, dropping dead ones."""
    _, out = adb("devices")
    live = None
    for line in out.splitlines():
        parts = line.split("\t")
        if len(parts) != 2 or not parts[0].startswith("127.0.0.1:"):
            continue
        if parts[1] == "device" and live is None:
            live = parts[0]
        else:
            adb("disconnect", parts[0])
    return live


def connect(port):
    if not 1024 < port < 65536:
        return None
    serial = "127.0.0.1:%d" % port
    adb("connect", serial)
    code, out = adb("-s", serial, "get-state", timeout=8)
    if code == 0 and out.strip() == "device":
        os.makedirs(os.path.dirname(STATE), exist_ok=True)
        with open(STATE, "w") as state:
            state.write(str(port))
        return serial
    adb("disconnect", serial)
    return None


def ensure(port_hint=0):
    """True when the scaler is running (starting it if needed); False when adb cannot be reached."""
    serial = connected()
    if serial:
        code, out = adb("-s", serial, "shell", "ps -A -o ARGS | grep -c '[d]ev.foldlauncher.PopupScaler'")
        if code > 1 or not out.strip().isdigit():  # grep exits 1 for "none"; anything else is a dead link
            adb("disconnect", serial)
            serial = None
    if not serial:
        for port in (port_hint, saved_port()):
            serial = port and connect(port)
            if serial:
                break
        else:
            note("adb unreachable; waiting for Fold Paper to send the port")
            return False
        code, out = adb("-s", serial, "shell", "ps -A -o ARGS | grep -c '[d]ev.foldlauncher.PopupScaler'")
    if out.strip() not in ("", "0"):
        note("scaler running (via %s)" % serial)
        return True
    adb("-s", serial, "shell", START)
    time.sleep(1.5)
    _, out = adb("-s", serial, "shell", "ps -A -o ARGS | grep -c '[d]ev.foldlauncher.PopupScaler'")
    alive = out.strip() not in ("", "0")
    global last_note
    last_note = ""
    note("scaler was gone; restarted it" if alive else "scaler would not start: " + out.strip()[:200])
    return alive


def main():
    server = socket.socket()
    server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    try:
        server.bind(LISTEN)
    except OSError:
        return 0  # another watchdog already runs
    server.listen(4)
    server.settimeout(30)
    note("watchdog started")
    alive = ensure()
    while True:
        try:
            client, _ = server.accept()
        except socket.timeout:
            alive = ensure()
            continue
        with client:
            try:
                client.settimeout(3)
                words = client.recv(64).decode("ascii", "replace").split()
                hint = int(words[1]) if len(words) == 2 and words[0] == "port" and words[1].isdigit() else 0
                if hint or not alive:
                    alive = ensure(hint)
                client.sendall(b"alive\n" if alive else b"need-port\n")
            except (OSError, ValueError):
                pass


if __name__ == "__main__":
    sys.exit(main())
