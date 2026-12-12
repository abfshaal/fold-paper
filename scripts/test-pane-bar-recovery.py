"""Repeat the reported path: select Settings from pane Recents, then use the bar again."""
import importlib.util
import re

spec = importlib.util.spec_from_file_location('recents', 'scripts/test-pane-recents.py')
recents = importlib.util.module_from_spec(spec)
spec.loader.exec_module(recents)
pane, ui = recents.pane, recents.ui


def run():
    timeout = pane.shell('settings', 'get', 'system', 'screen_off_timeout').strip()
    terminal = None
    try:
        pane.shell('input', 'keyevent', 'WAKEUP')
        assert 'mDreamingLockscreen=true' not in pane.shell('dumpsys', 'window'), 'Unlock the phone before running this check'
        pane.shell('settings', 'put', 'system', 'screen_off_timeout', '600000')
        pane.foreground_terminal()
        terminal = ui.wait(lambda: next((task for task, value in pane.state().items()
                                        if value['package'] == 'com.termux' and value['visible']), None))
        pane.shell('wm', 'shell', 'splitscreen', 'exitSplitScreen', str(terminal))
        pane.shell('am', 'start', '-W', '-n', 'com.android.settings/.Settings')
        settings = ui.wait(lambda: next((task for task, value in pane.state().items()
                                        if value['package'] == 'com.android.settings' and value['visible']), None))
        pane.foreground_terminal()
        pane.shell('input', 'keyevent', 'BACK')
        pane.shell('am', 'start', '-W', '-n', 'com.sec.android.app.popupcalculator/.Calculator')
        pane.shell('wm', 'shell', 'splitscreen', 'moveToSideStage', str(terminal), '1')
        pane.wait_handles({0, 1})
        before = pane.state()[terminal]
        recents.hold(0)
        ui.tap('Open Settings in left half')
        picked = pane.wait_for(lambda s: any(v['package'] == 'com.android.settings' and v['visible'] and v['mode'] == 6
                                          for v in s.values()) and s[terminal]['visible'])
        settings = next(task for task, value in picked.items()
                        if value['package'] == 'com.android.settings' and value['visible'] and value['mode'] == 6 and task not in (4,5,6,7))
        assert pane.state()[terminal] == before, 'Recents disturbed the other app'
        # Exact user symptom: the first selection succeeds, but neither bar can be used again.
        try:
            handles = pane.wait_handles({0, 1})
        except AssertionError:
            print(pane.shell('dumpsys', 'activity', 'service', 'dev.foldlauncher/.PaneGestureService'), flush=True)
            print('Fixture app panes:', [v for v in pane.state().values()
                  if v['task'] in (settings, terminal)], flush=True)
            dump = pane.shell('dumpsys', 'window', 'windows')
            for block in re.split(r'(?=  Window #\d+)', dump):
                if 'Fold minimise' not in (block.splitlines()[0] if block.splitlines() else ''):
                    continue
                title = re.search(r'Fold minimise (left|right)', block).group(0)
                print(title, 'forceHidden=', 'mIsForceHiddenNonSystemOverlayWindow=true' in block, flush=True)
            raise AssertionError('First Recents selection succeeded, but both bars disappeared') from None
        assert set(handles) == {0, 1}
        for side in (0, 1):
            recents.hold(side)
            recents.close(side)
            pane.wait_handles({0, 1})
        assert pane.state()[terminal] == before
        print('PASS: both bars remain usable after choosing Settings, including repeat holds in each half', flush=True)
    except Exception:
        print(pane.shell('dumpsys', 'activity', 'service', 'dev.foldlauncher/.PaneGestureService'), flush=True)
        for block in re.split(r'(?=  Window #\d+)', pane.shell('dumpsys', 'window', 'windows')):
            header = block.splitlines()[0] if block.splitlines() else ''
            if 'Fold recents' not in header and 'Fold minimise' not in header:
                continue
            print('\n'.join(line for line in block.splitlines() if any(label in line for label in
                  ('Window #', 'mAttrs=', 'Frames:', 'Surface: shown=', 'isVisible=', 'mPolicyVisibility='))), flush=True)
        raise
    finally:
        pane.shell('input', 'keyevent', 'BACK')
        if terminal is not None:
            pane.shell('wm', 'shell', 'splitscreen', 'exitSplitScreen', str(terminal))
        pane.foreground_terminal()
        pane.shell('settings', 'put', 'system', 'screen_off_timeout', timeout)


if __name__ == '__main__':
    run()
