"""Work-profile launcher UI regression. Reads only launcher-owned UI nodes.

Does not enable/pause profiles, change the default Home app, or inspect work-app contents.
"""
import importlib.util
import re
import time
import xml.etree.ElementTree as ET

spec = importlib.util.spec_from_file_location('keyboard_ui', 'scripts/test-keyboard.py')
ui = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ui)
shell, wait, nodes, node, rect, tap = ui.shell, ui.wait, ui.ui, ui.node, ui.rect, ui.tap


def open_launcher():
    shell('am', 'start', '-W', '--user', '0', '-n', 'dev.foldlauncher/.LauncherActivity')
    # onNewIntent closes any earlier search. Wait for the resumed window layout.
    wait(lambda: node('All apps'))
    time.sleep(.4)
    tap('All apps')
    wait(lambda: node('Work apps filter'))


def results():
    return [n for n in nodes() if n.get('resource-id') == 'dev.foldlauncher:id/app_search_result']


def query(text):
    field = wait(lambda: next((n for n in nodes() if n.get('class') == 'android.widget.EditText'), None))
    l,t,r,b = rect(field)
    shell('input', 'tap', (l+r)//2, (t+b)//2)
    shell('input', 'text', text)


def text_node(value):
    return next((n for n in nodes() if n.get('text') == value), None)


def tap_text(value):
    previous, stable = None, 0
    def settled():
        nonlocal previous, stable
        entry = text_node(value)
        bounds = rect(entry) if entry else None
        stable = stable + 1 if bounds and bounds == previous else 0
        previous = bounds
        return bounds if stable >= 2 else None
    l,t,r,b = wait(settled)
    shell('input', 'tap', (l+r)//2, (t+b)//2)


def pins():
    prefs = ET.fromstring(shell('run-as', 'dev.foldlauncher', 'cat', 'shared_prefs/launcher.xml'))
    return {s.text for s in prefs.findall("./set[@name='pins']/string")}


def top_task():
    output = shell('dumpsys', 'activity', 'activities')
    # Task/user/package metadata only; no work activity UI or data is read.
    matches = re.findall(r'(?:mResumedActivity: |topResumedActivity=)ActivityRecord\{[^\n]*? u(\d+) ([^ /}]+)/[^\n]*? t(\d+)', output)
    return [(int(user), package, int(task)) for user, package, task in matches]


def run():
    if 'showing=true' in shell('dumpsys', 'window', 'policy'):
        raise RuntimeError('Unlock the phone before testing work-profile apps')
    timeout = shell('settings', 'get', 'system', 'screen_off_timeout').strip()
    newly_pinned = None
    try:
        shell('settings', 'put', 'system', 'screen_off_timeout', '600000')
        open_launcher()
        tap('Work apps filter')
        def work_results():
            rows = results()
            return rows if rows and all(' · Work' in row['content-desc'] for row in rows) else None
        work = wait(work_results)
        assert all(' · Work' in row['content-desc'] for row in work), 'Work filter included personal apps'
        print('PASS: work apps appear with work labels in the Work filter', flush=True)
        tap('Personal apps filter')
        def personal_results():
            rows = results()
            return rows if rows and all(' · Work' not in row['content-desc'] for row in rows) else None
        personal = wait(personal_results)
        assert all(' · Work' not in row['content-desc'] for row in personal), 'Personal filter included work apps'
        tap('All apps filter')
        print('PASS: Personal and All filters remain available', flush=True)

        # Prefer a benign app that can also exist in the personal profile.
        titles = [row['content-desc'].split(' · Work')[0] for row in work]
        label = next((name for name in ['Calculator', 'Settings', 'Chrome', 'Play Store', 'Contacts'] if name in titles), titles[0])
        # Restart the search so its query is empty and filter it before Enter.
        open_launcher()
        tap('Close search')
        original_pins = pins()
        tap('All apps')
        tap('Work apps filter')
        query(label.replace(' ', '%s'))
        work_row = wait(lambda: node(label + ' · Work, top result, Enter to open'))
        l,t,r,b = rect(work_row)
        shell('input', 'swipe', (l+r)//2, (t+b)//2, (l+r)//2, (t+b)//2, 700)
        wait(lambda: text_node('Add to home') or text_node('Remove from home'))
        if text_node('Add to home'):
            tap_text('Add to home'); newly_pinned = label
        else:
            shell('input', 'keyevent', 'KEYCODE_BACK')
        added = wait(lambda: pins() - original_pins) if newly_pinned else set()
        assert (not newly_pinned and not added) or (len(added) == 1 and next(iter(added)).startswith('profile:')), 'Work pin did not use a separate profile identity'
        print('PASS: work pin persisted using a separate profile identity', flush=True)
        tap('Close search')
        for _ in range(3):
            if node(label + ' · Work'):
                break
            l,t,r,b = rect(node('All apps'))
            shell('input', 'swipe', (l+r)//2, t-120, (l+r)//2, max(250,t-700), 350)
        wait(lambda: node(label + ' · Work'))
        assert {p for p in pins() if not p.startswith('profile:')} == {p for p in original_pins if not p.startswith('profile:')}, 'Pinning work changed personal pins'
        print('PASS: work app can be pinned separately on home', flush=True)

        open_launcher()
        tap('Work apps filter')
        query(label.replace(' ', '%s'))
        wait(lambda: node(label + ' · Work, top result, Enter to open'))
        shell('input', 'keyevent', 'KEYCODE_ENTER')
        launched = wait(lambda: [(user, package, task) for user,package,task in top_task()
                                  if user != 0 and package != 'dev.foldlauncher'])
        print('PASS: Enter opens the work-profile activity, user', launched[0][0], flush=True)
        # Return without inspecting third-party UI or changing its data.
        open_launcher()
        tap('Personal apps filter')
        query('Calculator')
        wait(lambda: node('Calculator, top result, Enter to open'))
        shell('input', 'keyevent', 'KEYCODE_ENTER')
        wait(lambda: any(user == 0 and package == 'com.sec.android.app.popupcalculator' for user,package,task in top_task()))
        print('PASS: Enter still opens the personal-profile app', flush=True)
    finally:
        try:
            if newly_pinned:
                open_launcher()
                tap('Work apps filter')
                query(newly_pinned.replace(' ', '%s'))
                row = wait(lambda: node(newly_pinned + ' · Work, top result, Enter to open'))
                l,t,r,b = rect(row)
                shell('input', 'swipe', (l+r)//2, (t+b)//2, (l+r)//2, (t+b)//2, 700)
                tap_text('Remove from home')
                tap('Close search')
        finally:
            shell('settings', 'put', 'system', 'screen_off_timeout', timeout)
            shell('am', 'start', '-W', '--user', '0', '-n', 'com.termux/.app.TermuxActivity')
            print('Restored test pin, timeout, and Termux.', flush=True)


if __name__ == '__main__':
    run()
