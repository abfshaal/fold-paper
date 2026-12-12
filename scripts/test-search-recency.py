"""Real swipe-search recency using launcher-owned UI and Calculator/Settings launches.
Does not alter pins, layouts, clipboard, or IME. The three real launches remain in history.
"""
import importlib.util
import re
import time
import xml.etree.ElementTree as ET

spec = importlib.util.spec_from_file_location('search_motion', 'scripts/test-search-motion.py')
motion = importlib.util.module_from_spec(spec); spec.loader.exec_module(motion)
ui = motion.ui
shell, wait, node, tap, rect = ui.shell, ui.wait, ui.node, ui.tap, ui.rect


def preferences():
    return ET.fromstring(shell('run-as', 'dev.foldlauncher', 'cat', 'shared_prefs/launcher.xml'))


def order():
    entry = preferences().find("./long[@name='lastLaunchOrder']")
    return int(entry.get('value')) if entry is not None else 0


def results():
    rows = [n for n in ui.ui() if n.get('resource-id') == 'dev.foldlauncher:id/app_search_result']
    return [n.get('content-desc', '').split(', top result, Enter to open')[0]
            for n in sorted(rows, key=lambda n: rect(n)[1])]


def open_search():
    motion.home()
    samples = motion.motion([0, 20, 80])
    assert samples[-1]['present'], 'Home swipe did not open search'
    wait(lambda: node('Personal apps filter'))
    tap('Personal apps filter')
    field = next(n for n in ui.ui() if n.get('class') == 'android.widget.EditText')
    assert not field.get('text') or field.get('showing-hint'), 'Fresh search retained a previous query'
    return wait(results)


def launch(label):
    field = next(n for n in ui.ui() if n.get('class') == 'android.widget.EditText')
    l, t, r, b = rect(field)
    shell('input', 'tap', (l+r)//2, (t+b)//2)
    shell('input', 'text', label)
    wait(lambda: node(label + ', top result, Enter to open'))
    before = order()
    tap(label + ', top result, Enter to open')
    wait(lambda: order() == before + 1)
    data = preferences()
    recent = [entry for entry in data.findall('long')
              if entry.get('name', '').startswith('lastOpened:') and int(entry.get('value')) == before + 1]
    assert len(recent) == 1, 'Successful launch did not persist one new app recency'
    time.sleep(.4)


def run():
    assert int(re.search(r'versionCode=(\d+)', shell('dumpsys', 'package', 'dev.foldlauncher')).group(1)) >= 48, 'Install the recency build first'
    assert 'showing=true' not in shell('dumpsys', 'window', 'policy'), 'Unlock the phone first'
    timeout = shell('settings', 'get', 'system', 'screen_off_timeout').strip()
    try:
        shell('settings', 'put', 'system', 'screen_off_timeout', '600000')
        open_search(); launch('Calculator')
        rows = open_search()
        assert rows[0] == 'Calculator', f'Just-opened app was not first: {rows}'
        print('PASS: real home swipe shows the just-opened app before any query', flush=True)
        launch('Settings')
        rows = open_search()
        assert rows[:2] == ['Settings', 'Calculator'], f'Recency order differs: {rows}'
        print('PASS: second launch moves ahead of the previously opened app', flush=True)
        launch('Calculator')
        rows = open_search()
        assert rows[:2] == ['Calculator', 'Settings'], f'Reopening an app did not promote it: {rows}'
        print('PASS: reopening an older app promotes it; typed exact-name matching still works', flush=True)
        tap('Close search')
    finally:
        shell('settings', 'put', 'system', 'screen_off_timeout', timeout)
        shell('CLASSPATH=/data/local/tmp/fold-keyboard-ui.jar', 'app_process', '/system/bin',
              'KeyboardUiDump', 'remove-probes')
        shell('am', 'start', '-W', '--user', '0', '-n', 'dev.foldlauncher/.LauncherActivity')
        print('Restored timeout, removed owned probes, and returned home. Real launch history retained.', flush=True)


if __name__ == '__main__':
    run()
