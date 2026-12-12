"""Installed-APK home appearance checks via real settings input and measured home views.
Requires the shell UI helper from test-keyboard.sh. Does not alter pins/widgets/layouts.
Restores the original appearance choices, and leaves the normal launcher visible.
"""
import importlib.util
import json
import time
import xml.etree.ElementTree as ET

spec = importlib.util.spec_from_file_location('keyboard_ui', 'scripts/test-keyboard.py')
ui = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ui)
shell, wait, node, tap, rect = ui.shell, ui.wait, ui.node, ui.tap, ui.rect
COMPONENT = 'dev.foldlauncher/.HomeCatalogProbeActivity'


def preference_root():
    # SharedPreferences may be replacing its XML while the slider saves a step.
    for attempt in range(10):
        try:
            return ET.fromstring(shell('run-as', 'dev.foldlauncher', 'cat', 'shared_prefs/launcher.xml'))
        except ET.ParseError:
            if attempt == 9:
                raise
            time.sleep(.05)


def preferences():
    root = preference_root()
    return {n.get('name'): ET.tostring(n, encoding='unicode') for n in root}


def appearance_values():
    root = preference_root()
    size = root.find("./int[@name='homeIconSize']")
    names = root.find("./boolean[@name='homeShowAppNames']")
    return (int(size.get('value')) if size is not None else 56,
            names is not None and names.get('value') == 'true')


def state():
    output = shell('dumpsys', 'activity', COMPONENT)
    values = [json.loads(line.strip().split(' ', 1)[1]) for line in output.splitlines()
              if line.strip().startswith('FOLD_HOME_CATALOG ')]
    return max(values, key=lambda item: item['taskId'])


def launch():
    shell('am', 'start', '-W', '--user', '0', '-f', '0x18000000', '-n', COMPONENT)
    wait(lambda: state()['loaded'] and state()['tiles'] > 0)
    time.sleep(.4)


def pick(text):
    found = wait(lambda: next((n for n in ui.ui() if n.get('text', '').casefold() == text.casefold()), None))
    l, t, r, b = rect(found)
    shell('input', 'tap', (l+r)//2, (t+b)//2)
    time.sleep(.3)


def settings():
    tap('Launcher options')
    pick('Home screen')
    wait(lambda: node('Home icon size'))


def set_size(dp):
    if appearance_values()[0] == dp:
        return
    # Target only the launcher-owned slider, even if another app takes focus.
    shell('CLASSPATH=/data/local/tmp/fold-keyboard-ui.jar', 'app_process', '/system/bin',
          'KeyboardUiDump', 'set-home-icon-size', (dp-32)//4)
    wait(lambda: appearance_values()[0] == dp)


def set_names(show):
    if appearance_values()[1] != show:
        pick('Show app names')
    wait(lambda: appearance_values()[1] == show)


def check(dp, names):
    current = state()
    tiles = current['iconTiles']
    assert tiles, 'No measured home icons'
    expected = int(dp*current['density'] + .5)
    for tile in tiles:
        if not tile.get('visible', True):
            continue
        side = tile['iconWidth']
        assert tile['description'], 'Hidden label lost its accessible app name'
        assert tile['labelCount'] == int(names), tile
        assert 0 < side <= expected and side == tile['iconHeight'], tile
        assert 0 <= tile['iconLeft'] and tile['iconLeft']+side <= tile['width'], tile
        assert 0 <= tile['iconTop'] and tile['iconTop']+side <= tile['height'], tile
    return tiles[0]['iconWidth']


def run():
    timeout = shell('settings', 'get', 'system', 'screen_off_timeout').strip()
    shell('settings', 'put', 'system', 'screen_off_timeout', '600000')
    shell('input', 'keyevent', 'KEYCODE_WAKEUP')
    shell('cmd', 'statusbar', 'collapse')
    # A prior interrupted run may have left its dialog open.
    if node('Home icon size'):
        pick('Done')
    launch()
    original_size, original_names = appearance_values()
    original = preferences()
    layout_keys = ('pins', 'widgets', 'homeLayoutWide', 'homeLayoutCompact', 'homeClockHidden')
    try:
        settings()
        set_names(False)
        set_size(32)
        pick('Done')
        small = check(32, False)
        settings()
        set_size(80)
        pick('Done')
        large = check(80, False)
        assert large > small, 'Size setting did not change the actual home icons'
        print('PASS: real settings resize square, bounded, icon-only home tiles from 32 to 80 dp', flush=True)
        settings()
        set_names(True)
        pick('Done')
        check(80, True)
        print('PASS: optional app names return without clipping large icons', flush=True)
        shell('am', 'force-stop', '--user', '0', 'dev.foldlauncher')
        launch()
        assert appearance_values() == (80, True)
        check(80, True)
        print('PASS: icon size and label choice survive process restart', flush=True)
        settings()
        set_names(False)
        pick('Done')
        check(80, False)
        # Names must still be available in the app list/search, not just to TalkBack.
        tap('All apps')
        wait(lambda: node('App search panel'))
        assert any(n.get('resource-id') == 'dev.foldlauncher:id/app_search_result'
                   and n.get('content-desc') for n in ui.ui()), 'App list lost labelled results'
        tap('Close search')
        current = preferences()
        assert all(current.get(k) == original.get(k) for k in layout_keys), 'Appearance changed home placement or pins'
        print('PASS: All apps retains names; home pins, widget choices and saved positions unchanged', flush=True)
    finally:
        if node('Home icon size'):
            pick('Done')
        launch()
        settings()
        set_size(original_size)
        set_names(original_names)
        pick('Done')
        shell('CLASSPATH=/data/local/tmp/fold-keyboard-ui.jar', 'app_process', '/system/bin',
              'KeyboardUiDump', 'remove-probes')
        shell('am', 'start', '-W', '--user', '0', '-n', 'dev.foldlauncher/.LauncherActivity')
        shell('settings', 'put', 'system', 'screen_off_timeout', timeout)


if __name__ == '__main__':
    run()
