"""Compare native launcher frame deadlines; no UI polling during the gesture.
Requires the shell-only LauncherMotionBenchmark helper; emits numeric metrics only.
"""
import argparse
import json
import os
import re
from pathlib import Path
import statistics
import subprocess
import time

ADB = os.environ.get('FOLD_ADB_BIN', 'adb')
ADDRESS = os.environ['FOLD_ADB_ADDRESS']
SAMSUNG = 'com.sec.android.app.launcher'
FOLD = 'dev.foldlauncher'

def shell(*args):
    result = subprocess.run([ADB, '-s', ADDRESS, 'shell', *map(str, args)], capture_output=True, text=True, timeout=25)
    if result.returncode:
        raise RuntimeError(result.stderr.strip())
    return result.stdout

def gesture(x, y, end_y, duration, package):
    output = shell('CLASSPATH=/data/local/tmp/fold-motion-benchmark.jar', 'app_process', '/system/bin',
                   'LauncherMotionBenchmark', x, y, end_y, duration, package)
    return json.loads(next(line for line in output.splitlines() if line.startswith('{')))

def frames(package, stamps):
    output = shell('dumpsys', 'gfxinfo', package, 'framestats')
    rows = []
    keyboard_rows = []
    columns = None
    window = ''
    for line in output.splitlines():
        if line.startswith('Window:'):
            window = line
        elif line.startswith('Flags,'):
            columns = line.strip(',').split(',')
        elif columns and line[:1].isdigit():
            values = line.strip(',').split(',')
            if len(values) == len(columns):
                row = dict(zip(columns, map(int, values)))
                if row['Flags'] == 0 and stamps['downNs'] <= row['IntendedVsync'] <= stamps['upNs'] + 750_000_000:
                    if 'SearchMotionProbeActivity' in window or (package == SAMSUNG and 'LauncherActivity' in window):
                        rows.append(row)
                    elif 'InputMethod' in window:
                        keyboard_rows.append(row)
    rows.sort(key=lambda row: row['IntendedVsync'])
    assert rows, 'No rendered frames captured for the actual gesture'
    costs = [(r['FrameCompleted'] - r['IntendedVsync']) / 1e6 for r in rows]
    overruns = [(r['FrameCompleted'] - r['FrameDeadline']) / 1e6 for r in rows]
    clusters = []
    for row in rows:
        if not clusters or row['IntendedVsync'] - clusters[-1][-1]['IntendedVsync'] > 50_000_000:
            clusters.append([])
        clusters[-1].append(row)
    cluster = max(clusters, key=len)
    def percentile(values, fraction):
        return sorted(values)[min(len(values)-1, int((len(values)-1)*fraction))]
    summary = dict(stamps, frames=len(rows), missedDeadlines=sum(v > 0 for v in overruns),
                   p50FrameMs=statistics.median(costs), p95FrameMs=percentile(costs, .95),
                   p95OverrunMs=percentile(overruns, .95),
                   p95LayoutMs=percentile([(r['DrawStart']-r['PerformTraversalsStart'])/1e6 for r in rows], .95),
                   p95GpuMs=percentile([(r['GpuCompleted']-r['IssueDrawCommandsStart'])/1e6 for r in rows], .95),
                   keyboardFrames=len(keyboard_rows),
                   activeReleaseMs=(cluster[-1]['IntendedVsync'] - stamps['upNs']) / 1e6)
    return summary, rows

def run(args):
    results = []
    timeout = shell('settings', 'get', 'system', 'screen_off_timeout').strip()
    try:
        shell('settings', 'put', 'system', 'screen_off_timeout', '600000')
        shell('input', 'keyevent', 'KEYCODE_WAKEUP')
        shell('wm', 'dismiss-keyguard')
        width,height=map(int,re.search(r'Physical size: (\d+)x(\d+)',shell('wm','size')).groups())
        density=float(shell('wm','density').strip().split()[-1])/160
        for index in range(args.repeats):
            shell('cmd', 'statusbar', 'collapse')
            if args.target == 'samsung-finder':
                shell('input', 'keyevent', 'KEYCODE_BACK')
                shell('input', 'keyevent', 'KEYCODE_HOME')
                time.sleep(.8)
                package = SAMSUNG
            else:
                shell('am', 'start', '-W', '--user', 0, '-f', '0x20000000', '-n', 'dev.foldlauncher/.SearchMotionProbeActivity')
                time.sleep(.8)
                state = shell('dumpsys', 'activity', 'dev.foldlauncher/.SearchMotionProbeActivity')
                data = json.loads(next(line.removeprefix('FOLD_SEARCH_MOTION ') for line in state.splitlines() if line.startswith('FOLD_SEARCH_MOTION ')))
                assert not data['present'] and not data['keyboard'], 'Benchmark must start on closed home with keyboard hidden'
                if 'focused' in data: assert data['focused'], 'Unlock the phone before benchmarking'
                package = FOLD
            shell('dumpsys', 'gfxinfo', package, 'reset')
            if args.target == 'samsung-finder':
                stamps = gesture(round(width*.49),round(height*.37),round(height*.37+160*density),args.duration,package)
            else:
                if 'gridBounds' in data:
                    left,top,right,bottom=map(int,re.findall(r'\d+',data['gridBounds']))
                    x=left+(right-left)*.72;y=top+min((bottom-top)*.6,650)
                else: x=width*.72;y=height*.37
                stamps = gesture(round(x),round(y),round(y+160*density),args.duration,package)
            summary, rows = frames(package, stamps)
            results.append(dict(summary=summary, frameRows=rows))
            print(json.dumps(dict(target=args.target, iteration=index, **summary)), flush=True)
            if args.target == 'samsung-finder':
                controls = shell('CLASSPATH=/data/local/tmp/fold-motion-benchmark.jar', 'app_process', '/system/bin', 'LauncherMotionBenchmark', 'controls')
                assert 'search_src_text' in controls, 'Downward swipe did not open Samsung Finder'
            if args.target.startswith('fold'):
                state = shell('dumpsys', 'activity', 'dev.foldlauncher/.SearchMotionProbeActivity')
                data = json.loads(next(line.removeprefix('FOLD_SEARCH_MOTION ') for line in state.splitlines() if line.startswith('FOLD_SEARCH_MOTION ')))
                assert data['present'] and data['alpha'] == 1, 'Gesture did not open the actual search panel'
        Path(args.output).write_text(json.dumps(dict(target=args.target, runs=results), indent=2))
        if args.max_release is not None:
            observed = statistics.median(r['summary']['activeReleaseMs'] for r in results)
            assert observed <= args.max_release, f'Release motion {observed:.1f} ms exceeds {args.max_release:.1f} ms target'
        if args.max_p95 is not None:
            observed = statistics.median(r['summary']['p95FrameMs'] for r in results)
            assert observed <= args.max_p95, f'P95 rendered-frame time {observed:.1f} ms exceeds {args.max_p95:.1f} ms target'
    finally:
        shell('settings', 'put', 'system', 'screen_off_timeout', timeout)
        shell('input', 'keyevent', 'KEYCODE_HOME')

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('target', choices=['samsung-finder', 'fold'])
    parser.add_argument('--duration', type=int, default=80)
    parser.add_argument('--repeats', type=int, default=3)
    parser.add_argument('--max-release', type=float)
    parser.add_argument('--max-p95', type=float)
    parser.add_argument('--output', required=True)
    run(parser.parse_args())
