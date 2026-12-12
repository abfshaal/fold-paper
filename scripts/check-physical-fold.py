"""Check a real close on launcher home: cover stays awake and unlocked.

Run while unfolded/unlocked, then physically close the phone when READY prints.
No device-state override or input wake-up is used after READY.
"""
import json
import os
import re
import subprocess
import time

ADB = [os.environ.get('FOLD_ADB_BIN', 'adb'), '-s', os.environ['FOLD_ADB_ADDRESS'], 'shell']


def shell(*args):
    return subprocess.check_output(ADB + list(args), text=True, timeout=10)


def snapshot():
    state = int(shell('cmd', 'device_state', 'print-state').strip())
    power = shell('dumpsys', 'power')
    policy = shell('dumpsys', 'window', 'policy')
    return dict(state=state, awake='mWakefulness=Awake' in power,
                locked='showing=true' in policy,
                sleepReason=(re.search(r'mLastSleepReason=(\S+)', power) or ['','unknown'])[1])


def main():
    timeout = shell('settings', 'get', 'system', 'screen_off_timeout').strip()
    try:
        shell('settings', 'put', 'system', 'screen_off_timeout', '600000')
        shell('input', 'keyevent', 'KEYCODE_HOME')
        initial = snapshot()
        assert initial['state'] == 3 and initial['awake'] and not initial['locked'], 'Start unfolded and unlocked'
        print('READY: physically close the phone from launcher home', flush=True)
        deadline = time.monotonic() + 90
        while time.monotonic() < deadline:
            current = snapshot()
            if current['state'] == 0:
                time.sleep(.8)
                closed = snapshot()
                top=shell('dumpsys','activity','activities')
                closed['launcherVisible']=bool(re.search(r'topResumedActivity=.*dev\.foldlauncher/',top))
                closed['continuityVisible']='topResumedActivity' in top and bool(re.search(r'topResumedActivity=.*FoldContinuityActivity',top))
                print(json.dumps(closed), flush=True)
                assert closed['awake'] and not closed['locked'], 'Closing home slept/locked the cover screen'
                assert closed['launcherVisible'], 'Closing left home hidden on the cover'
                print('PASS: physical closing keeps the cover awake and unlocked', flush=True)
                return
            time.sleep(.15)
        raise AssertionError('No physical closing event within 90 seconds')
    finally:
        shell('settings', 'put', 'system', 'screen_off_timeout', timeout)


if __name__ == '__main__':
    main()
