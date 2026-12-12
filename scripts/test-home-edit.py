"""In-place home editing, real drags, picker separation and persistent gaps.
Restores exactly the launcher-owned pins/layout keys through a shell-protected fixture.
"""
import importlib.util
import time
import shlex
import base64
import re
import xml.etree.ElementTree as ET

spec=importlib.util.spec_from_file_location('keyboard_ui','scripts/test-keyboard.py')
ui=importlib.util.module_from_spec(spec);spec.loader.exec_module(ui)
shell,wait,node,tap,rect=ui.shell,ui.wait,ui.node,ui.tap,ui.rect
LAYOUT_KEYS=('homeLayoutWide','homeLayoutCompact','homeClockHidden')

def prefs():
    root=ET.fromstring(shell('run-as','dev.foldlauncher','cat','shared_prefs/launcher.xml'))
    values={n.get('name'):n.text if n.tag=='string' else n.get('value') for n in root if n.tag in ('string','boolean')}
    values['pins']={n.text for n in root.findall("./set[@name='pins']/string")}
    return values

def restore(values):
    args=['am','start','-W','--user','0','-f','0x18000000','-n','dev.foldlauncher/.KeyboardProbeActivity',
          '--ez','restoreHomePins','true','--ez','restoreHomeLayout','true']
    if values['pins']:args+=['--esa','homePins',shlex.quote(','.join(sorted(values['pins'])))]
    for key in LAYOUT_KEYS:
        if key in values:args+=['--ez' if key=='homeClockHidden' else '--es',key,shlex.quote(values[key])]
    shell(*args);wait(lambda:prefs()['pins']==values['pins'])

def normal_home():
    shell('am','start','-W','--user','0','-n','dev.foldlauncher/.LauncherActivity')
    wait(lambda:node('All apps'));time.sleep(.4)

def tile_nodes():return [n for n in ui.ui() if n.get('resource-id')=='dev.foldlauncher:id/app_home_tile']
def pick(text):
    n=wait(lambda:next((n for n in ui.ui() if n.get('text')==text),None))
    l,t,r,b=rect(n);shell('input','tap',(l+r)//2,(t+b)//2);time.sleep(.4)

def edit():
    item=wait(lambda:tile_nodes()[0] if tile_nodes() else None);l,t,r,b=rect(item)
    shell('input','swipe',(l+r)//2,(t+b)//2,(l+r)//2,(t+b)//2,700)
    wait(lambda:next((n for n in ui.ui() if n.get('text')=='Edit'),None));pick('Edit')
    wait(lambda:node('Editable home grid'))
    assert not node('On home only'),'Edit opened the app picker'

def query(text):
    tap('Find apps to show on home');shell('input','text',text.replace(' ','%s'))
    shell('input','keyevent','KEYCODE_ENTER');time.sleep(.5)

def layout(key='homeLayoutWide'):
    result={}
    for row in prefs().get(key,'').split(';'):
        if not row:continue
        encoded,*coords=row.split(':');name=base64.urlsafe_b64decode(encoded+'='*((-len(encoded))%4)).decode()
        result[name]=tuple(map(int,coords))
    return result

def run():
    assert int(re.search(r'versionCode=(\d+)',shell('dumpsys','package','dev.foldlauncher')).group(1))>=16,'Install the home-edit APK first'
    assert shell('wm','size').strip().endswith('2448x1848'),'Unfold and unlock for home-grid tests'
    timeout=shell('settings','get','system','screen_off_timeout').strip();original=prefs()
    normal_home();original=prefs()
    calculator=shell('cmd','package','resolve-activity','--brief','--user','0','-a','android.intent.action.MAIN','-c','android.intent.category.LAUNCHER','-p','com.sec.android.app.popupcalculator').strip().splitlines()[-1]
    settings=shell('cmd','package','resolve-activity','--brief','--user','0','-a','android.intent.action.MAIN','-c','android.intent.category.LAUNCHER','-p','com.android.settings').strip().splitlines()[-1]
    def canonical(component):
        package,activity=component.split('/')
        return package+'/'+(package+activity if activity.startswith('.') else activity)
    calculator,settings=map(canonical,(calculator,settings))
    fixture={'pins':{calculator,settings}}
    try:
        shell('settings','put','system','screen_off_timeout','600000')
        restore(fixture);normal_home()
        assert not node('Edit home') and not node('Add a widget'),'Permanent Edit/widget button remains'
        assert not any(n.get('text')=='Edit' for n in ui.ui()),'Permanent Edit header remains'
        edit();assert node('Move Calculator') and node('Remove Calculator from home')
        print('PASS: app long-press menu enters editing on the existing home; no permanent Edit/Add widget controls',flush=True)
        baseline=prefs();grid=rect(node('Editable home grid'));l,t,r,b=rect(node('Move Calculator'))
        # Drag the icon down to a free row, with a real held pointer sequence.
        x=(l+r)//2;y=(t+b)//2;row_height=b-t+round(8*(b-t)/100)
        target_y=y+row_height*2
        shell('input','touchscreen','draganddrop',x,y,x,target_y,900)
        time.sleep(.6)
        moved=rect(wait(lambda:node('Move Calculator')))
        assert moved[1]>t+row_height,'Icon did not follow the drag'
        assert prefs().get('homeLayoutWide')==baseline.get('homeLayoutWide'),'Drag saved before Done'
        tap('Save home layout');wait(lambda:node('All apps'))
        saved=layout()['app:'+calculator];assert saved[1]>=2,'Moved cell was not saved'
        normal_home();edit();assert rect(node('Move Calculator'))==moved,'Saved icon position changed on reopening'
        tap('Remove Calculator from home');assert not node('Move Calculator');assert calculator in prefs()['pins'],'Remove saved before Done'
        tap('Cancel home editing');wait(lambda:node('All apps'));assert calculator in prefs()['pins']
        print('PASS: real drag leaves a gap, Done persists the cell, and Cancel discards an in-place removal',flush=True)

        edit();tap('Move Clock');pick('Resize');pick('2 × 2 cells');tap('Save home layout');wait(lambda:node('All apps'))
        assert layout()['clock'][2:]==(2,2),'Clock tile resize was not saved'
        edit();tap('Remove Calculator from home');tap('Save home layout');wait(lambda:node('All apps'))
        assert calculator not in prefs()['pins']
        edit();tap('Add apps to home');wait(lambda:node('On home only'))
        query('Calculator');check=wait(lambda:node('Home app Calculator'));assert not check['checked']
        tap('Home app Calculator');tap('Add selected apps');wait(lambda:node('Editable home grid'))
        assert calculator not in prefs()['pins'],'Picker saved the entire home draft early'
        assert node('Move Calculator');tap('Save home layout');wait(lambda:node('All apps'))
        assert calculator in prefs()['pins']
        print('PASS: widget tile resizing persists; remove happens on home; only Add apps opens the separate picker',flush=True)

        edit();tap('Add apps to home');tap('Work apps to choose')
        checks=[n for n in ui.ui() if n.get('resource-id')=='dev.foldlauncher:id/home_edit_app' and n.get('enabled')]
        if checks:
            choice=checks[0]['content-desc'];assert ' · Work' in choice;tap(choice);tap('Add selected apps');wait(lambda:node('Editable home grid'))
            tap('Save home layout');wait(lambda:node('All apps'))
            assert any(p.startswith('profile:') for p in prefs()['pins']),'Work profile identity missing'
            print('PASS: add picker includes independently identified work apps',flush=True)
        else:
            tap('Cancel');wait(lambda:node('Editable home grid'));tap('Cancel home editing');print('SKIP: no accessible work apps',flush=True)

        # Add widget belongs to the app long-press menu and includes a recoverable built-in clock.
        item=tile_nodes()[0];l,t,r,b=rect(item);shell('input','swipe',(l+r)//2,(t+b)//2,(l+r)//2,(t+b)//2,700)
        pick('Add a widget');pick('Clock · built in');wait(lambda:node('Move Clock'))
        tap('Cancel home editing');wait(lambda:node('All apps'))
        print('PASS: long-press Add a widget opens the widget chooser and returns to in-place editing',flush=True)
    finally:
        try:
            normal_home();restore(original)
            assert prefs()['pins']==original['pins'],'Original pins not restored'
            assert all(prefs().get(k)==original.get(k) for k in LAYOUT_KEYS),'Original layout not restored'
        finally:
            shell('CLASSPATH=/data/local/tmp/fold-keyboard-ui.jar','app_process','/system/bin','KeyboardUiDump','remove-probes')
            shell('settings','put','system','screen_off_timeout',timeout)
            shell('am','start','-W','--user','0','-n','com.termux/.app.TermuxActivity')
        print('Restored original home pins/layout, timeout, and Termux.',flush=True)

if __name__=='__main__':run()
