"""Real two-mode home settings, arc paging, clock clearance, persistence and edit handoff.
Uses only the launcher's own UI and shell-protected home probe. Restores appearance/timeout.
"""
import importlib.util

spec = importlib.util.spec_from_file_location('appearance', 'scripts/test-home-appearance.py')
a = importlib.util.module_from_spec(spec)
spec.loader.exec_module(a)
shell, wait, tap, node, rect = a.shell, a.wait, a.tap, a.node, a.rect


def mode():
    value = a.preference_root().find("./string[@name='homeDisplayMode']")
    return value.text if value is not None else 'grid'


def set_mode(value):
    a.pick('Right-thumb semicircle' if value == 'semicircle' else 'Grid')
    wait(lambda: mode() == value)


def overlaps(left, right):
    return (left['x'] < right['x']+right['width'] and left['x']+left['width'] > right['x']
            and left['y'] < right['y']+right['height'] and left['y']+left['height'] > right['y'])


def check_arc():
    state = a.state()
    assert state['semicircle'], 'Mode did not apply to the real home'
    visible = [t for t in state['iconTiles'] if t['visible']]
    assert visible, 'No reachable apps on this page'
    surface = state['arc']
    for i, tile in enumerate(visible):
        assert tile['x'] >= surface['x'] and tile['y'] >= surface['y'], tile
        assert tile['x']+tile['width'] <= surface['x']+surface['width'], tile
        assert tile['y']+tile['height'] <= surface['y']+surface['height'], tile
        assert min(tile['width'], tile['height']) >= int(48*state['density']), 'Touch target shrank below 48 dp'
        assert all(not overlaps(tile, other) for other in visible[:i]), 'App targets overlap'
        assert 'clock' not in state or not overlaps(tile, state['clock']), 'App covers the clock'
    if 'clock' in state:
        clock = state['clock']
        assert clock['x']+clock['width'] == surface['x']+surface['width'], 'Clock is not at the right edge'
        # The bottom 40 dp is reserved for the overflow controls.
        centre = surface['y']+(surface['height']-round(40*state['density']))/2
        assert abs(clock['y']+clock['height']/2-centre) <= 1, 'Clock hub is not vertically centred'
    return state, visible


def run():
    timeout = shell('settings', 'get', 'system', 'screen_off_timeout').strip()
    shell('settings', 'put', 'system', 'screen_off_timeout', '600000')
    shell('input', 'keyevent', 'KEYCODE_WAKEUP')
    shell('cmd', 'statusbar', 'collapse')
    original_mode, (original_size, original_names) = mode(), a.appearance_values()
    try:
        if node('Home icon size'):
            a.pick('Done')
        a.launch()
        a.settings();set_mode('grid');a.pick('Done')
        baseline = a.state()
        baseline_prefs = a.preferences()
        original_ids = {tile['id'] for tile in baseline['iconTiles']}
        baseline_positions = {tile['id']: (tile['x'], tile['y'], tile['width'], tile['height']) for tile in baseline['iconTiles']}
        assert original_ids, 'Pin at least one app before this regression'
        a.settings();set_mode('semicircle');a.pick('Done')
        arc, visible = check_arc()
        assert {t['id'] for t in arc['iconTiles']} == original_ids, 'Mode changed the pinned apps'
        if 'clock' in baseline:
            assert arc['clock']['width'] < baseline['clock']['width'], 'Clock did not become compact'
        print('PASS: same home pins form right-edge arcs; compact centred clock and app targets do not overlap', flush=True)

        # Force useful overflow on the cover screen without pinning any extra apps.
        a.settings();a.set_size(80);a.set_names(True);a.pick('Done')
        current, _ = check_arc()
        seen = set()
        for _ in range(current['pages']):
            current, visible = check_arc()
            seen.update(tile['id'] for tile in visible)
            if current['pages'] > 1:
                tap('Next app page');wait(lambda: a.state()['page'] != current['page'])
        assert seen == original_ids, 'Some pinned apps cannot be reached on any page'
        if current['pages'] > 1:
            page = a.state()['page'];tap('Previous app page');wait(lambda: a.state()['page'] != page)
        print('PASS: maximum-size labelled apps remain reachable across all overflow pages', flush=True)

        shell('am', 'force-stop', '--user', '0', 'dev.foldlauncher');a.launch()
        assert mode() == 'semicircle' and a.appearance_values() == (80, True)
        check_arc()
        print('PASS: semicircle mode, size and names survive process restart', flush=True)

        # Long press the actual arc tile. Editing remains the existing, non-destructive grid.
        _, visible = check_arc();tile = visible[0]
        x, y = tile['x']+tile['width']//2, tile['y']+tile['height']//2
        shell('input', 'swipe', x, y, x, y, 700)
        a.pick('Edit');wait(lambda: node('Editable home grid'))
        assert not a.state()['semicircle'], 'Edit did not temporarily use the grid'
        tap('Cancel home editing');wait(lambda: a.state()['semicircle']);check_arc()
        print('PASS: app long-press enters the grid editor; Cancel returns to semicircle', flush=True)

        a.settings();a.set_size(original_size);a.set_names(original_names);set_mode('grid');a.pick('Done')
        restored = a.state()
        assert {tile['id']: (tile['x'], tile['y'], tile['width'], tile['height']) for tile in restored['iconTiles']} == baseline_positions
        keys = ('pins', 'widgets', 'homeLayoutWide', 'homeLayoutCompact', 'homeClockHidden')
        assert all(a.preferences().get(k) == baseline_prefs.get(k) for k in keys), 'Switching modes rewrote the saved grid/pins/widgets'
        print('PASS: Grid restores exact tile bounds and clock placement; no saved pins, layouts or widgets changed', flush=True)
    finally:
        try:
            if node('Home icon size'):
                a.pick('Done')
            a.launch();a.settings();a.set_size(original_size);a.set_names(original_names);set_mode(original_mode);a.pick('Done')
            shell('CLASSPATH=/data/local/tmp/fold-keyboard-ui.jar', 'app_process', '/system/bin', 'KeyboardUiDump', 'remove-probes')
            shell('am', 'start', '-W', '--user', '0', '-n', 'dev.foldlauncher/.LauncherActivity')
        finally:
            shell('settings', 'put', 'system', 'screen_off_timeout', timeout)


if __name__ == '__main__':
    run()
