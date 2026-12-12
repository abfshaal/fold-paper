"""Real full-screen bar gestures, launcher app selection, and existing pane actions."""
import importlib.util
import re
import time

spec = importlib.util.spec_from_file_location('recents', 'scripts/test-pane-recents.py')
recents = importlib.util.module_from_spec(spec)
spec.loader.exec_module(recents)
pane, ui = recents.pane, recents.ui


def double_tap(side):
    l, t, r, b = pane.wait_handles({0, 1})[side]
    pane.shell('CLASSPATH=/data/local/tmp/fold-keyboard-ui.jar', 'app_process',
               '/system/bin', 'KeyboardUiDump', 'double-tap', f'{(l+r)//2},{(t+b)//2}')


def run():
    timeout = pane.shell('settings', 'get', 'system', 'screen_off_timeout').strip()
    app = None
    try:
        pane.shell('input', 'keyevent', 'WAKEUP')
        assert 'mDreamingLockscreen=true' not in pane.shell('dumpsys', 'window'), 'Unfold and unlock the phone first'
        pane.shell('settings', 'put', 'system', 'screen_off_timeout', '600000')
        pane.shell('cmd', 'statusbar', 'collapse')
        pane.foreground_terminal()
        terminal = ui.wait(lambda: next((k for k, v in pane.state().items()
                                        if v['package'] == 'com.termux' and v['visible']), None))
        pane.shell('wm', 'shell', 'splitscreen', 'exitSplitScreen', str(terminal))
        for side in (0, 1):
            pane.shell('am', 'start', '-W', '-n', 'dev.foldlauncher/.LauncherActivity')
            pane.wait_handles(set())
            # Settle the window for fixed-coordinate negative gestures; exercise the other bar
            # without waiting for Android's opening animation.
            launch = ['am', 'start'] + (['-W'] if side == 0 else [])
            pane.shell(*launch, '-n', 'com.sec.android.app.popupcalculator/.Calculator')
            app = ui.wait(lambda: next((k for k, v in pane.state().items()
                                       if v['package'] == 'com.sec.android.app.popupcalculator' and v['visible'] and v['mode'] == 1), None))
            handles = pane.wait_handles({0, 1})
            before = pane.state()[app]
            if side == 0:
                l, t, r, b = handles[side]
                x, y = (l+r)//2, (t+b)//2
                for gesture in [('tap', str(x), str(y)),
                                ('swipe', str(x), str(y), str(x), str(y), '750'),
                                ('swipe', str(x), str(y), str(x+120), str(y-120), '250')]:
                    pane.shell('input', *gesture)
                    time.sleep(.6)
                    after = pane.state()[app]
                    assert after == before, f'Full-screen gesture {gesture} changed task: before={before} after={after}'
                print('PASS: full-screen single tap, hold, and swipe leave the app unchanged', flush=True)
            double_tap(side)
            split = pane.wait_for(lambda s: s[app]['visible'] and s[app]['mode'] == 6 and
                                  any(v['package'] == 'dev.foldlauncher' and v['visible'] and v['mode'] == 6
                                      for v in s.values()))
            home = next(k for k, v in split.items() if v['package'] == 'dev.foldlauncher' and v['visible'] and v['mode'] == 6)
            left_bounds = tuple(map(int, re.findall(r'\d+', split[home]['bounds'])))
            right_bounds = tuple(map(int, re.findall(r'\d+', split[app]['bounds'])))
            assert left_bounds[2] <= right_bounds[0] and left_bounds[1::2] == right_bounds[1::2], 'App did not open on physical right'
            pane.wait_handles({1})
            print(f'PASS: full-screen bar {side} keeps the same app task on the right and launcher on the left', flush=True)

            # Pick another app through the actual launcher. Enter fills its existing half.
            ui.tap('All apps')
            editor = ui.wait(lambda: next((n for n in ui.ui() if n.get('class') == 'android.widget.EditText'), None))
            l, t, r, b = ui.rect(editor)
            pane.shell('input', 'tap', str((l+r)//2), str((t+b)//2))
            pane.shell('input', 'text', 'Tips')
            time.sleep(.5)
            pane.shell('input', 'keyevent', 'ENTER')
            selected = pane.wait_for(lambda s: any(v['package'] == 'com.samsung.android.app.tips' and v['visible'] and v['mode'] == 6
                                                 for v in s.values()))
            second = next(k for k, v in selected.items() if v['package'] == 'com.samsung.android.app.tips' and v['visible'] and v['mode'] == 6)
            assert selected[second]['bounds'] == split[home]['bounds']
            assert selected[app] == split[app], 'Picking another app changed the right app'
            pane.wait_handles({0, 1})
            for half in (0, 1):
                recents.hold(half)
                recents.close(half)
            assert pane.state()[app] == split[app]
            print('PASS: launcher fills the left half; both long-press Recents actions still work', flush=True)
            double_tap(0)
            minimised = pane.wait_for(lambda s: s[home]['visible'] and s[app]['visible'] and not s[second]['visible'])
            assert minimised[app] == split[app]
            assert minimised[home]['bounds'] == split[home]['bounds']
            pane.wait_handles({1})
            l, t, r, b = pane.swipe_handles()[1]
            pane.shell('CLASSPATH=/data/local/tmp/fold-keyboard-ui.jar', 'app_process',
                       '/system/bin', 'KeyboardUiDump', 'double-tap', f'{(l+r)//2},{(t+b)//2}')
            pane.wait_for(lambda s: not s[app]['visible'])
            pane.wait_handles(set())
            print('PASS: double-tap minimise still works in both halves', flush=True)
            pane.shell('wm', 'shell', 'splitscreen', 'exitSplitScreen', str(home))
    except Exception:
        print(pane.shell('dumpsys', 'activity', 'service', 'dev.foldlauncher/.PaneGestureService'), flush=True)
        for block in re.split(r'(?=  Window #\d+)', pane.shell('dumpsys', 'window', 'windows')):
            header = block.splitlines()[0] if block.splitlines() else ''
            if 'Fold minimise' in header:
                print('\n'.join(line for line in block.splitlines() if any(label in line for label in
                      ('Window #', 'mAttrs=', 'Frames:', 'Surface: shown=', 'isVisible=', 'mPolicyVisibility='))), flush=True)
        raise
    finally:
        pane.shell('input', 'keyevent', 'BACK')
        pane.foreground_terminal()
        pane.shell('settings', 'put', 'system', 'screen_off_timeout', timeout)


if __name__ == '__main__':
    run()
