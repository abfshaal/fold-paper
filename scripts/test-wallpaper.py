"""Own synthetic picker results: preview/cancel, invalid images, durable apply and reset.
Refuses to replace an existing custom wallpaper. Never visits personal photo contents.
"""
import importlib.util
import json
import time

spec=importlib.util.spec_from_file_location('keyboard_ui','scripts/test-keyboard.py')
ui=importlib.util.module_from_spec(spec);spec.loader.exec_module(ui)
shell,wait,rect=ui.shell,ui.wait,ui.rect

def label(text):
    return next((n for n in ui.ui() if n.get('text')==text),None)

def click(text):
    n=wait(lambda:label(text));assert n['enabled'],text+' is disabled'
    l,t,r,b=rect(n);shell('input','tap',(l+r)//2,(t+b)//2)

def probe(kind=None):
    args=['am','start','-W','--user','0','-f','0x10008000','-n','dev.foldlauncher/.WallpaperProbeActivity']
    if kind:args+=['--es','fixture',kind]
    shell(*args);wait(lambda:label('Choose image'))

def state():
    output=shell('dumpsys','activity','dev.foldlauncher/.WallpaperProbeActivity')
    return next(json.loads(line.strip().split(' ',1)[1]) for line in output.splitlines() if line.strip().startswith('FOLD_WALLPAPER '))

def home():
    shell('am','start','-W','--user','0','-n','dev.foldlauncher/.LauncherActivity');wait(lambda:ui.node('Home grid'))

def run():
    assert 'missing' in shell('run-as','dev.foldlauncher','sh','-c',"'if test -e files/home-wallpaper.png; then echo existing; else echo missing; fi'"),'An existing custom wallpaper must be preserved; skip this synthetic regression.'
    timeout=shell('settings','get','system','screen_off_timeout').strip()
    changed=False
    try:
        shell('settings','put','system','screen_off_timeout','600000')
        home()
        tile=wait(lambda:next((n for n in ui.ui() if n.get('resource-id')=='dev.foldlauncher:id/app_home_tile'),None))
        l,t,r,b=rect(tile);shell('input','swipe',(l+r)//2,(t+b)//2,(l+r)//2,(t+b)//2,700)
        click('Wallpaper');wait(lambda:label('Choose image'))
        click('Choose image')
        wait(lambda:'com.google.android.documentsui' in shell('dumpsys','activity','activities').split('mResumedActivity:')[-1] or 'com.android.documentsui' in shell('dumpsys','activity','activities').split('mResumedActivity:')[-1])
        shell('input','keyevent','KEYCODE_BACK');wait(lambda:label('Choose image'))
        assert not label('Use wallpaper')['enabled'],'Cancelling picker enabled Apply'
        click('Cancel');home()
        print('PASS: app long-press exposes Wallpaper; real image chooser cancels without changes',flush=True)

        probe('valid');wait(lambda:label('Use wallpaper')['enabled'])
        assert not state()['custom'],'Preview changed wallpaper before Apply'
        click('Cancel');probe();assert not state()['custom'];click('Cancel')
        print('PASS: selecting and cancelling a synthetic preview leaves original background',flush=True)

        probe('valid');wait(lambda:label('Use wallpaper')['enabled']);changed=True;click('Use wallpaper')
        wait(lambda:not label('Use wallpaper'));probe()
        saved=wait(lambda:state() if state()['custom'] else None)
        assert (saved['width'],saved['height'])==(2560,1440),saved
        click('Cancel')
        # Kill only this APK to verify its private copy survives process death and original URI removal.
        shell('am','force-stop','--user','0','dev.foldlauncher');probe()
        assert wait(lambda:state()['custom']),'Saved wallpaper lost after process restart'
        print('PASS: bounded decode, explicit Apply and private image survive picker cleanup/process restart',flush=True)
        click('Cancel');probe('broken')
        wait(lambda:label('Could not open that image. Choose another.'))
        assert not label('Use wallpaper')['enabled'] and state()['custom'],'Invalid image changed the saved background'
        click('Cancel');probe();click('Restore original background');wait(lambda:not label('Use wallpaper'))
        probe();assert not state()['custom'];click('Cancel');changed=False
        print('PASS: invalid image preserves saved wallpaper; Restore removes it',flush=True)
    finally:
        if changed:
            probe();click('Restore original background');wait(lambda:not label('Use wallpaper'))
        shell('CLASSPATH=/data/local/tmp/fold-keyboard-ui.jar','app_process','/system/bin','KeyboardUiDump','remove-probes')
        shell('settings','put','system','screen_off_timeout',timeout)
        shell('am','start','-W','--user','0','-f','0x18000000','-n','dev.foldlauncher/.LeftPaneActivity','--ez','preparePane','true')
        shell('am','start','-W','--user','0','-n','com.termux/.app.TermuxActivity')
        print('Restored original background, timeout and Termux; removed owned probe and refreshed pane tasks.',flush=True)

if __name__=='__main__':run()
