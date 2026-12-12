"""Native pane Recents checks. Uses Calculator/Tips task metadata and launcher-owned UI only."""
import importlib.util
import os
import re
import time

spec = importlib.util.spec_from_file_location('pane', 'scripts/probe-pane-control.py')
pane = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pane)
spec = importlib.util.spec_from_file_location('ui', 'scripts/test-keyboard.py')
ui = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ui)


def recent_window(side):
    for block in re.split(r'(?=  Window #\d+)', pane.shell('dumpsys', 'window', 'windows')):
        header = block.splitlines()[0] if block.splitlines() else ''
        if f'Fold recents {"left" if side == 0 else "right"}' not in header:
            continue
        if 'isVisible=true' not in block or 'Surface: shown=true' not in block:
            continue
        frame = re.search(r'\bframe=\[(\d+),(\d+)\]\[(\d+),(\d+)\]', block)
        if frame:
            return tuple(map(int, frame.groups()))
    return None


def unchanged(before, *ids):
    after = pane.state()
    for task in ids:
        assert before[task] == after[task], f'Opening/dismissing Recents changed task {task}'


def hold(side):
    pane.dismiss_keyboard()
    bounds = pane.wait_handles({0, 1})[side]
    left, top, right, bottom = bounds
    x, y = (left + right)//2, (top + bottom)//2
    pane.shell('input', 'swipe', str(x), str(y), str(x), str(y), '750')
    return ui.wait(lambda: recent_window(side))


def close(side):
    ui.tap('Close recent apps')
    ui.wait(lambda: not recent_window(side))
    pane.dismiss_keyboard()


def run():
    timeout = pane.shell('settings', 'get', 'system', 'screen_off_timeout').strip()
    terminal = None
    try:
        pane.shell('input', 'keyevent', 'WAKEUP')
        pane.shell('wm', 'dismiss-keyguard')
        assert 'mDreamingLockscreen=true' not in pane.shell('dumpsys', 'window'), 'Unlock the phone before running touch checks'
        pane.shell('settings', 'put', 'system', 'screen_off_timeout', '600000')
        pane.foreground_terminal()
        terminal = ui.wait(lambda: next((task for task, value in pane.state().items() if value['package'] == 'com.termux' and value['visible']), None))
        pane.shell('wm', 'shell', 'splitscreen', 'exitSplitScreen', str(terminal))
        pane.shell('am', 'start', '-W', '-n', 'com.samsung.android.app.tips/.TipsMainActivity')
        tips = ui.wait(lambda: next((task for task, value in pane.state().items() if value['package'] == 'com.samsung.android.app.tips' and value['visible']), None))
        pane.foreground_terminal()
        pane.shell('input', 'keyevent', 'BACK')
        pane.shell('am', 'start', '-W', '-n', 'com.sec.android.app.popupcalculator/.Calculator')
        calculator = ui.wait(lambda: next((task for task, value in pane.state().items() if value['package'] == 'com.sec.android.app.popupcalculator' and value['visible']), None))
        pane.shell('wm', 'shell', 'splitscreen', 'moveToSideStage', str(terminal), '1')
        pane.wait_for(lambda s: s[terminal]['mode'] == 6 and s[calculator]['mode'] == 6)
        pane.dismiss_keyboard()
        pane.wait_handles({0, 1})
        before = pane.state()
        for side, target, survivor in [(0, calculator, terminal), (1, terminal, calculator)]:
            expected = tuple(map(int, re.findall(r'\d+', before[target]['bounds'])))
            assert hold(side) == expected, 'Picker extends outside the requested half'
            unchanged(before, target, survivor)
            # The other visible app must not be offered: it cannot be pulled out of its pane.
            label = 'Termux' if survivor == terminal else 'Calculator'
            assert not ui.node(f'Open {label} in {"left" if side == 0 else "right"} half')
            close(side)
            unchanged(before, target, survivor)
            hold(side)
            pane.shell('input', 'keyevent', 'BACK')
            ui.wait(lambda: not recent_window(side))
            pane.dismiss_keyboard()
            unchanged(before, target, survivor)
            print(f'PASS: hold opens only half {side}; Close/Back preserve both apps', flush=True)

        if os.environ.get('FOLD_RECENTS_LONG_ONLY') != '1':
            for side, target in [(0, calculator), (1, terminal)]:
                pane.wait_handles({0, 1})
                left, top, right, bottom = map(int, re.findall(r'\d+', pane.state()[target]['bounds']))
                pane.shell('input', 'tap', str((left+right)//2), str(top+(bottom-top)//3))
                time.sleep(.8)
                pane.shell('input', 'keyevent', 'APP_SWITCH')
                assert ui.wait(lambda: recent_window(side)) == (left, top, right, bottom)
                unchanged(before, calculator, terminal)
                close(side)
                print(f'PASS: Recents key opens focused half {side}, preserving the split', flush=True)
            # The phone's actual navigation mode is gesture navigation.
            pane.wait_handles({0, 1})
            left, top, right, bottom = map(int, re.findall(r'\d+', before[terminal]['bounds']))
            pane.shell('input', 'tap', str((left+right)//2), str(top+(bottom-top)//3))
            time.sleep(.8)
            display_right = max(v['bounds'][2] for v in ui.tasks().values() if v['visible'])
            pane.shell('input', 'swipe', str(display_right//2), str(bottom+20),
                       str(display_right//2), str(top+(bottom-top)*2//3), '1000')
            ui.wait(lambda: recent_window(1))
            unchanged(before, calculator, terminal)
            close(1)
            print('PASS: native swipe-and-hold opens focused-half Recents without full-screen takeover', flush=True)

        hold(0)
        ui.tap('Open Tips in left half')
        pane.wait_for(lambda s: s[tips]['visible'] and s[tips]['mode'] == 6 and s[terminal]['visible'])
        ui.wait(lambda: not recent_window(0))
        after = pane.state()
        assert after[tips]['bounds'] == before[calculator]['bounds']
        assert after[terminal] == before[terminal]
        assert not after[calculator]['visible'], 'Replaced app is still visible'
        print('PASS: selecting a recent task replaces only the left half', flush=True)

        hold(1)
        ui.tap('Open Calculator in right half')
        pane.wait_for(lambda s: s[calculator]['visible'] and s[calculator]['mode'] == 6 and s[tips]['visible'])
        after_right = pane.state()
        assert after_right[calculator]['bounds'] == before[terminal]['bounds']
        assert after_right[tips] == after[tips]
        assert not after_right[terminal]['visible']
        print('PASS: selecting a recent task replaces only the right half', flush=True)

        # A short swipe cannot open the picker or minimise an app; double tap still minimises.
        handles = pane.wait_handles({0, 1})
        left, top, right, bottom = handles[1]
        x, y = (left+right)//2, (top+bottom)//2
        for args in [('tap', str(x), str(y)), ('swipe', str(x), str(y), str(x+120), str(y-120), '250')]:
            pane.shell('input', *args)
            time.sleep(.7)
            assert not recent_window(1)
            unchanged(after_right, calculator, tips)
        pane.shell('CLASSPATH=/data/local/tmp/fold-keyboard-ui.jar', 'app_process', '/system/bin', 'KeyboardUiDump', 'double-tap', f'{x},{y}')
        pane.wait_for(lambda s: not s[calculator]['visible'] and s[tips]['visible'])
        assert pane.state()[tips] == after_right[tips]
        print('PASS: single taps/drags remain inert; double tap still minimises only its half', flush=True)

        # Relaunch a stopped recent app rather than relying only on live task reparenting.
        pane.shell('am', 'force-stop', 'com.sec.android.app.popupcalculator')
        home_snapshot = pane.state()
        left, top, right, bottom = pane.wait_handles({0})[0]
        x, y = (left+right)//2, (top+bottom)//2
        pane.shell('input', 'swipe', str(x), str(y), str(x), str(y), '750')
        ui.wait(lambda: recent_window(0))
        ui.tap('Open Calculator in left half')
        pane.wait_for(lambda s: s.get(calculator, {}).get('visible') and s[calculator]['mode'] == 6)
        cold = pane.state()
        assert cold[calculator]['bounds'] == home_snapshot[tips]['bounds']
        survivor_home = next(task for task, value in home_snapshot.items()
                             if value['package'] == 'dev.foldlauncher' and value['visible'] and value['mode'] == 6)
        assert cold[survivor_home] == home_snapshot[survivor_home]
        print('PASS: a stopped recent app reopens in the chosen half with the other half unchanged', flush=True)

        # Settings forbids app overlays; attached controls must still remain usable.
        pane.shell('wm', 'shell', 'splitscreen', 'exitSplitScreen', str(terminal))
        pane.foreground_terminal()
        pane.shell('am', 'start', '-W', '-n', 'com.android.settings/.Settings')
        settings = ui.wait(lambda: next((task for task, value in pane.state().items()
                                       if value['package'] == 'com.android.settings' and value['visible']), None))
        pane.shell('wm', 'shell', 'splitscreen', 'moveToSideStage', str(terminal), '1')
        pane.wait_for(lambda s: s[settings]['mode'] == 6 and s[terminal]['mode'] == 6)
        pane.dismiss_keyboard()
        pane.wait_handles({0, 1})
        left, top, right, bottom = map(int, re.findall(r'\d+', pane.state()[terminal]['bounds']))
        pane.shell('input', 'tap', str((left+right)//2), str(top+(bottom-top)//3))
        time.sleep(1)
        pane.shell('input', 'keyevent', 'APP_SWITCH')
        ui.wait(lambda: recent_window(1))
        assert pane.state()[settings]['visible'] and pane.state()[settings]['mode'] == 6
        close(1)
        pane.wait_handles({0, 1})
        print('PASS: Recents and both bars remain usable beside protected Settings', flush=True)
    except Exception:
        observed = pane.state()
        print('FAILURE FIXTURE TASKS:', [v for v in observed.values() if v['package'] in
              ('com.termux', 'com.samsung.android.app.tips', 'com.android.settings', 'com.sec.android.app.popupcalculator', 'dev.foldlauncher') and v['visible']], flush=True)
        print('PICKERS:', recent_window(0), recent_window(1), 'HANDLES:', pane.swipe_handles(), flush=True)
        print('SERVICE:', pane.shell('dumpsys', 'activity', 'services', 'dev.foldlauncher/.PaneGestureService')[-2200:], flush=True)
        raise
    finally:
        pane.shell('input', 'keyevent', 'BACK')
        if terminal is not None:
            pane.shell('wm', 'shell', 'splitscreen', 'exitSplitScreen', str(terminal))
        pane.foreground_terminal()
        pane.shell('settings', 'put', 'system', 'screen_off_timeout', timeout)


if __name__ == '__main__':
    run()
