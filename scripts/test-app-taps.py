"""Installed launcher tap gestures, inspecting only owned UI and task metadata."""
import importlib.util
import time
import xml.etree.ElementTree as ET

spec = importlib.util.spec_from_file_location('keyboard_ui', 'scripts/test-keyboard.py')
ui = importlib.util.module_from_spec(spec); spec.loader.exec_module(ui)
shell, wait, node, tap, rect, tasks = ui.shell, ui.wait, ui.node, ui.tap, ui.rect, ui.tasks
CALC = 'com.sec.android.app.popupcalculator'
CALC_ID = CALC + '/com.sec.android.app.popupcalculator.Calculator'


def preferences():
    return ET.fromstring(shell('run-as', 'dev.foldlauncher', 'cat', 'shared_prefs/launcher.xml'))


def count():
    entry = preferences().find("./int[@name='launches:" + CALC_ID + "']")
    return int(entry.get('value')) if entry is not None else 0


def double_tap(description):
    l,t,r,b = rect(wait(lambda: node(description)))
    shell('CLASSPATH=/data/local/tmp/fold-keyboard-ui.jar', 'app_process', '/system/bin',
          'KeyboardUiDump', 'double-tap', f'{(l+r)//2},{(t+b)//2}')


def full_launcher(terminal):
    shell('wm', 'shell', 'splitscreen', 'exitSplitScreen', terminal)
    shell('am', 'start', '-W', '--user', '0', '-n', 'dev.foldlauncher/.LauncherActivity')
    wait(lambda: node('All apps'))
    time.sleep(.5)


def search_calculator():
    tap('All apps')
    tap('Personal apps filter')
    field = wait(lambda: next((n for n in ui.ui() if n.get('class')=='android.widget.EditText'), None))
    l,t,r,b=rect(field); shell('input','tap',(l+r)//2,(t+b)//2)
    shell('input', 'text', 'Calculator')
    wait(lambda: node('Calculator, top result, Enter to open'))


def menu_pin():
    l,t,r,b = rect(node('Calculator, top result, Enter to open'))
    shell('input', 'swipe', (l+r)//2, (t+b)//2, (l+r)//2, (t+b)//2, 700)
    wait(lambda: any(n.get('text') in ('Add to home','Remove from home') for n in ui.ui()))


def text_tap(label):
    n = wait(lambda: next((n for n in ui.ui() if n.get('text') == label), None))
    l,t,r,b=rect(n); shell('input','tap',(l+r)//2,(t+b)//2)


def fresh(component, *extras):
    before = set(tasks())
    shell('am', 'start', '-W', '--user', '0', '-f', '0x18000000', '-n', component, *extras)
    return wait(lambda: next((i for i,t in tasks().items() if i not in before and t['visible'] and
                              t['package']=='dev.foldlauncher'), None))


def run():
    assert 'versionName=0.1.10' in shell('dumpsys','package','dev.foldlauncher'), 'Install 0.1.10 before the tap regression'
    assert 'showing=true' not in shell('dumpsys','window','policy'), 'Unlock the phone first'
    assert '2448x1848' in shell('wm','size'), 'Leave the phone unfolded'
    timeout = shell('settings','get','system','screen_off_timeout').strip()
    terminal = next(i for i,t in tasks().items() if t['package']=='com.termux')
    added_pin = False
    try:
        shell('settings','put','system','screen_off_timeout','600000')
        full_launcher(terminal)
        search_calculator()
        original_count=count()
        menu_pin()
        assert count()==original_count, 'Long press also launched the app'
        if CALC_ID not in {n.text for n in preferences().findall("./set[@name='pins']/string")}:
            text_tap('Add to home'); added_pin=True
        else:
            shell('input','keyevent','KEYCODE_BACK')
        print('PASS: long press still opens app options without launching',flush=True)
        double_tap('Calculator, top result, Enter to open')
        def workspace_pair():
            # Samsung's dump also lists the enclosing stage with the same
            # package/bounds as its child; count each physical slot once.
            slots = {}
            for i,t in tasks().items():
                if t['visible'] and t['mode']==6 and t['package']:
                    key=(t['package'],t['bounds'])
                    if key not in slots or i>slots[key][0]: slots[key]=(i,t)
            visible = dict(slots.values())
            return visible if len(visible)==2 and {t['package'] for t in visible.values()}=={'dev.foldlauncher',CALC} else None
        split = wait(workspace_pair)
        assert len(split)==2 and {t['package'] for t in split.values()}=={'dev.foldlauncher',CALC}, \
            'Full-screen double tap did not open Calculator beside the launcher'
        time.sleep(.5)
        assert count()==original_count+1, 'Double tap also fired a single-tap launch'
        print('PASS: search double tap creates a two-pane workspace and launches once',flush=True)

        for side in [0,1]:
            shell('wm','shell','splitscreen','exitSplitScreen',terminal)
            survivor=fresh('dev.foldlauncher/.KeyboardProbeActivity','--es','name',f'TapSurvivor{side}')
            home=fresh('dev.foldlauncher/.'+('LeftPaneActivity' if side==0 else 'RightPaneActivity'))
            shell('wm','shell','splitscreen','moveToSideStage',home,side)
            wait(lambda: all(tasks().get(i,{}).get('visible') and tasks()[i]['mode']==6 for i in [home,survivor]))
            time.sleep(.7)
            if not node('Calculator'):
                # Home pins may need scrolling in a narrow launcher half.
                l,t,r,b=rect(node('All apps'))
                shell('input','swipe',(l+r)//2,t-150,(l+r)//2,max(250,t-900),400)
            wait(lambda: node('Calculator'))
            before=tasks(); old_count=count()
            double_tap('Calculator')
            calc=wait(lambda: next((i for i,t in tasks().items() if t['package']==CALC and t['visible'] and t['mode']==6),None))
            time.sleep(.5); after=tasks()
            assert after[calc]['bounds']==before[home]['bounds'], 'App did not fill the launcher half'
            assert after[survivor]['visible'] and after[survivor]['mode']==6 and \
                after[survivor]['bounds']==before[survivor]['bounds'], 'Double tap moved or hid the other app'
            assert count()==old_count+1, 'Home double tap fired more than one launch'
            print('PASS: home double tap fills', 'left' if side==0 else 'right', 'half and preserves the other app',flush=True)

        full_launcher(terminal); search_calculator(); old_count=count()
        tap('Calculator, top result, Enter to open')
        wait(lambda: any(t['package']==CALC and t['visible'] and t['mode']==1 for t in tasks().values()))
        assert count()==old_count+1, 'Single tap did not launch exactly once'
        print('PASS: single tap still launches normally',flush=True)
        full_launcher(terminal); search_calculator(); old_count=count()
        shell('input','keyevent','KEYCODE_ENTER')
        wait(lambda: any(t['package']==CALC and t['visible'] and t['mode']==1 for t in tasks().values()))
        assert count()==old_count+1, 'Enter did not launch exactly once'
        print('PASS: search Enter still launches normally',flush=True)
    except BaseException:
        print('VISIBLE FIXTURE GEOMETRY:', {i:t for i,t in tasks().items()
              if t['visible'] and t['package'] in ('dev.foldlauncher',CALC)},flush=True)
        print('OWNED LAUNCHER CONTROLS:', [(n.get('content-desc'),n.get('text'),n.get('bounds')) for n in ui.ui()
              if n.get('resource-id')=='dev.foldlauncher:id/app_search_result' or
              n.get('class')=='android.widget.EditText' or n.get('content-desc') in ('All apps','Calculator')],flush=True)
        raise
    finally:
        try:
            if added_pin:
                full_launcher(terminal); search_calculator(); menu_pin(); text_tap('Remove from home')
        finally:
            shell('wm','shell','splitscreen','exitSplitScreen',terminal)
            shell('CLASSPATH=/data/local/tmp/fold-keyboard-ui.jar','app_process','/system/bin','KeyboardUiDump','remove-probes')
            shell('settings','put','system','screen_off_timeout',timeout)
            shell('am','start','-W','--user','0','-n','com.termux/.app.TermuxActivity')
            print('Restored test pin, timeout, and Termux; removed owned probes.',flush=True)


if __name__=='__main__': run()
