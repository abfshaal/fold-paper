"""Installed launcher's real animation frames and optional hardware display handoffs.

FOLD_ADB_ADDRESS=ip:port FOLD_ADB_BIN=/path/to/adb python3 scripts/test-fold-motion.py
Add --display-handoff to briefly emulate closed/open displays, restoring the physical state.
Requires an unlocked phone. Does not modify pins, widgets, wallpaper, or the keyboard.
"""
import json
import os
import re
import subprocess
import sys
import time

ADB = [os.environ.get('FOLD_ADB_BIN', 'adb'), '-s', os.environ['FOLD_ADB_ADDRESS']]
COMPONENT = 'dev.foldlauncher/.FoldMotionProbeActivity'


def shell(*args):
    return subprocess.check_output(ADB + ['shell', *map(str, args)], text=True)


def state():
    lines = shell('dumpsys', 'activity', COMPONENT).splitlines()
    return next(json.loads(line.strip().split(' ', 1)[1]) for line in reversed(lines)
                if line.strip().startswith('FOLD_MOTION '))


def wait_for(predicate, seconds=8):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        result = predicate()
        if result:
            return result
        time.sleep(.12)
    raise AssertionError('Timed out waiting for animation/device state')


def launch(motion=None):
    args = ['am', 'start', '-W', '--user', '0', '-f', '0x20000000', '-n', COMPONENT]
    if motion:
        args += ['--es', 'motion', motion]
    shell(*args)


def settled():
    current = state()
    return current if not current['running'] and current['progress'] == 1 and current['scaleX'] == 1 and current['scaleY'] == 1 else None


def check_play(before, opening):
    wait_for(lambda: state()['plays'] > before)
    wait_for(settled)
    current = state()
    assert current['plays'] == before + 1, 'Duplicate callbacks restarted the animation'
    frames = [s for s in current['samples'] if s['plays'] == before + 1 and s['running']]
    assert len(frames) >= 5, f'Expected visible intermediate frames, got {len(frames)}'
    assert all(s['opening'] == opening for s in frames), 'Wrong fold direction'
    assert any(.05 < s['progress'] < .95 for s in frames), 'No intermediate reveal'
    assert all(a['progress'] <= b['progress'] for a, b in zip(frames, frames[1:])), 'Reveal did not run forward'
    assert all(s['scaleX'] == 1 and s['scaleY'] == 1 for s in frames), 'Rolling shade moved/scaled the content'
    print(json.dumps({'opening': opening, 'frames': len(frames), 'plays': current['plays'],
                      'first': frames[0], 'last': frames[-1], 'width': current['width'], 'height': current['height']}), flush=True)


def run():
    timeout = shell('settings', 'get', 'system', 'screen_off_timeout').strip()
    scale = shell('settings', 'get', 'global', 'animator_duration_scale').strip()
    rotation = shell('wm', 'user-rotation').strip()
    handoff = '--display-handoff' in sys.argv
    device_override = False
    try:
        assert float(scale) > 0, 'Enable system animations before the normal-motion regression'
        shell('settings', 'put', 'system', 'screen_off_timeout', '600000')
        launch()
        wait_for(lambda: state()['focused'])
        before = state()['plays']
        launch()
        time.sleep(.3)
        assert state()['plays'] == before, 'Ordinary home return played a fold animation'
        shell('wm', 'user-rotation', 'lock', '1')
        time.sleep(.8)
        assert state()['plays'] == before and settled(), 'Rotation triggered a fold animation'
        shell('wm', 'user-rotation', 'free') if rotation == 'free' else shell('wm', 'user-rotation', 'lock', re.search(r'\d+', rotation).group())
        for name in ('open', 'close'):
            before = state()['plays']
            launch(name)
            check_play(before, name == 'open')
        # Reversal must replace the first animation; both must clean up their effects.
        before = state()['plays']
        launch('open')
        wait_for(lambda: state()['running'])
        launch('close')
        wait_for(lambda: state()['plays'] == before + 2)
        wait_for(settled)
        assert state()['plays'] == before + 2, 'Reversal replayed an old handoff'
        assert not state()['opening'], 'Reversal retained the old direction'
        shell('settings', 'put', 'global', 'animator_duration_scale', '0')
        before = state()['plays']
        launch('open')
        time.sleep(.9)
        assert state()['plays'] == before and settled(), 'Disabled animations left an effect behind'
        shell('settings', 'put', 'global', 'animator_duration_scale', scale)
        if handoff:
            original = int(shell('cmd', 'device_state', 'print-state').strip())
            assert original in (0, 3), 'Begin fully closed or fully open without a device-state override'
            for target in ((0, 3) if original == 3 else (3, 0)):
                before = state()['plays']
                device_override = True
                shell('cmd', 'device_state', 'state', target)
                check_play(before, target == 3)
        print('PASS: complete open/close, intermediate frames, reversal, cleanup and disabled animations', flush=True)
    finally:
        if device_override:
            shell('cmd', 'device_state', 'state', 'reset')
        shell('wm', 'user-rotation', 'free') if rotation == 'free' else shell('wm', 'user-rotation', 'lock', re.search(r'\d+', rotation).group())
        shell('settings', 'put', 'global', 'animator_duration_scale', scale)
        shell('settings', 'put', 'system', 'screen_off_timeout', timeout)
        launch('finish')
        shell('input', 'keyevent', 'KEYCODE_HOME')


if __name__ == '__main__':
    run()
