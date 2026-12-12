"""Exercise automatic missing-task recovery and real double-tap controls, without manual preparation."""
import importlib.util
import json
import os
import re
import time

spec = importlib.util.spec_from_file_location('pane', 'scripts/probe-pane-control.py')
pane = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pane)


def helper(command):
    return pane.shell('CLASSPATH=/data/local/tmp/fold-keyboard-ui.jar', 'app_process',
                      '/system/bin', 'KeyboardUiDump', command)


def homes():
    return [json.loads(line) for line in helper('pane-tasks').splitlines() if line.startswith('{')]


def unchanged(before, tasks):
    after = pane.state()
    for task in tasks:
        assert before[task] == after[task], 'Preparing homes moved/resized/hid an app'


def settings_case():
    spec = importlib.util.spec_from_file_location('keyboard_ui', 'scripts/test-keyboard.py')
    ui = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(ui)

    def text(label):
        return next((n for n in ui.ui() if n.get('text', '').casefold() == label.casefold()), None)

    def tap_text(label):
        left, top, right, bottom = ui.rect(ui.wait(lambda: text(label)))
        ui.shell('input', 'tap', (left+right)//2, (top+bottom)//2)

    def controls():
        ui.shell('am', 'start', '-W', '--user', '0', '-n', 'dev.foldlauncher/.LauncherActivity')
        time.sleep(.8) # Samsung can still intercept input during a cold launch's window transition.
        for _ in range(3):
            if ui.node('Launcher options'):
                break
            ui.shell('input', 'keyevent', 'KEYCODE_BACK') # Dismiss this fixture's previous settings dialog.
            time.sleep(.25)
        ui.wait(lambda: ui.node('Launcher options'))
        ui.tap('Launcher options')
        tap_text('Pane controls')

    def running():
        return 'isForeground=true' in ui.shell('dumpsys', 'activity', 'services', 'dev.foldlauncher/.PaneGestureService')

    try:
        controls()
        if text('Enable minimise buttons'):
            tap_text('Enable minimise buttons')
            tap_text('Enable')
            ui.wait(running)
            controls()
        assert not text('Prepare home panes'), 'Manual preparation remains in normal setup'
        tap_text('Turn off minimise buttons')
        ui.wait(lambda: not running())
        pane.foreground_terminal()
        ui.shell('am', 'start', '-W', '--user', '0', '-n', 'dev.foldlauncher/.LauncherActivity')
        time.sleep(1)
        assert not running(), 'Visiting home ignored the explicit Turn off choice'
        print('PASS: explicit Turn off survives a launcher revisit', flush=True)
    finally:
        controls()
        if text('Enable minimise buttons'):
            tap_text('Enable minimise buttons')
            tap_text('Enable')
        ui.wait(running)
        print('Restored enabled minimise buttons through the normal settings UI', flush=True)


def run():
    timeout = pane.shell('settings', 'get', 'system', 'screen_off_timeout').strip()
    terminal = None
    try:
        pane.shell('input', 'keyevent', 'KEYCODE_WAKEUP')
        pane.shell('wm', 'dismiss-keyguard')
        pane.shell('cmd', 'statusbar', 'collapse')
        pane.shell('settings', 'put', 'system', 'screen_off_timeout', '600000')
        pane.foreground_terminal()
        terminal = next(task for task, value in pane.state().items() if value['package'] == 'com.termux' and value['visible'])
        if os.environ.get('FOLD_TEST_PANE_SETTINGS_ONLY') == '1':
            settings_case()
            return
        if os.environ.get('FOLD_TEST_SERVICE_RESTART') == '1':
            original_pid = pane.shell('pidof', 'dev.foldlauncher').strip()
            assert original_pid.isdecimal(), 'Expected one launcher process'
            pane.shell('run-as', 'dev.foldlauncher', 'kill', '-9', original_pid)
            deadline = time.monotonic() + 45
            while time.monotonic() < deadline:
                service = pane.shell('dumpsys', 'activity', 'services', 'dev.foldlauncher/.PaneGestureService')
                process = re.search(r'app=ProcessRecord\{\S+ (\d+):dev\.foldlauncher/', service)
                if process and process.group(1) != original_pid and 'isForeground=true' in service and 'startCommandResult=1' in service:
                    break
                time.sleep(.5)
            else:
                raise AssertionError('Enabled foreground controls did not restart after process death')
            print('PASS: enabled foreground controls restart after process death without visiting home', flush=True)
        helper('remove-pane-homes')
        assert not homes(), 'Fixture must start with no home panes'
        pane.shell('am', 'start', '-W', '--user', '0', '-n', 'com.sec.android.app.popupcalculator/.Calculator')
        app = next(task for task, value in pane.state().items()
                   if value['package'] == 'com.sec.android.app.popupcalculator' and value['visible'])
        pane.shell('wm', 'shell', 'splitscreen', 'moveToSideStage', str(terminal), '1')
        before = pane.wait_for(lambda s: s.get(app, {}).get('visible') and s.get(terminal, {}).get('visible')
                               and s[app]['mode'] == 6 and s[terminal]['mode'] == 6)
        pane.wait_handles({0, 1})
        unchanged(before, [app, terminal])
        created = homes()
        assert len(created) == 2 and {h['side'] for h in created} == {0, 1}, created
        assert all(not h['visible'] for h in created), created
        print('PASS: no manual preparation; both buttons appear without changing the apps', flush=True)

        helper('remove-pane-homes')
        pane.wait_handles({0, 1})
        # The old overlay may still be present until its next poll: wait for replacement task IDs.
        deadline = time.monotonic() + 8
        while time.monotonic() < deadline:
            recovered = homes()
            if len(recovered) == 2 and all(h['task'] not in {old['task'] for old in created} for h in recovered):
                break
            time.sleep(.25)
        else:
            raise AssertionError('Removed homes were not recreated')
        unchanged(before, [app, terminal])
        time.sleep(2)
        assert homes() == recovered, 'Repeated polling created duplicate home tasks'
        pane.wait_handles({0, 1})
        print('PASS: removing homes from Recents repairs both tasks automatically without duplicates', flush=True)

        occupants = [app, terminal]
        for side in [0, 1]:
            snapshot = pane.state()
            selected, survivor = occupants[side], occupants[1-side]
            home = next(h['task'] for h in recovered if h['side'] == side)
            pane.swipe_minimise(side, selected, survivor, snapshot)
            pane.wait_for(lambda s: s.get(home, {}).get('visible') and s.get(survivor, {}).get('visible')
                          and not s.get(selected, {}).get('visible'))
            time.sleep(1.2)
            after = pane.state()
            assert after[survivor] == snapshot[survivor], 'Other pane changed during minimise'
            assert after[home]['mode'] == 6 and after[home]['bounds'] == snapshot[selected]['bounds']
            assert after[selected]['running'] and not after[selected]['visible'], 'Minimised app was not retained'
            occupants[side] = home
            pane.wait_handles({i for i, task in enumerate(occupants) if task not in {h['task'] for h in recovered}})
            print('PASS: double tap minimises', 'left' if side == 0 else 'right', 'with automatic homes', flush=True)
    finally:
        if terminal is not None:
            pane.shell('wm', 'shell', 'splitscreen', 'exitSplitScreen', str(terminal))
        pane.foreground_terminal()
        try:
            if os.environ.get('FOLD_TEST_PANE_SETTINGS') == '1':
                settings_case()
        finally:
            pane.foreground_terminal()
            pane.shell('settings', 'put', 'system', 'screen_off_timeout', timeout)
            pane.wait_handles({0, 1})
        print('Restored Termux and timeout; full-screen buttons return', flush=True)


if __name__ == '__main__':
    run()
