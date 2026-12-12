"""Real launcher gesture regression: observe native view transforms during held input.
Uses a shell-protected launcher subclass and reports only geometry/state, never user text.
"""
import importlib.util
import json
import os
import re
import time

spec=importlib.util.spec_from_file_location('keyboard_ui','scripts/test-keyboard.py')
ui=importlib.util.module_from_spec(spec);spec.loader.exec_module(ui)
shell,wait,node,tap,rect=ui.shell,ui.wait,ui.node,ui.tap,ui.rect
COMPONENT='dev.foldlauncher/.SearchMotionProbeActivity'

def home():
    shell('input','keyevent','KEYCODE_WAKEUP')
    shell('wm','dismiss-keyguard')
    shell('cmd','statusbar','collapse')
    shell('am','start','-W','--user','0','-f','0x20000000','-n',COMPONENT)
    wait(lambda:node('Home grid') and node('All apps'))
    wait(lambda:not node('Fold keyboard panel'));time.sleep(.5)
    if state().get('scrollY',0)>0:
        assert_closed(motion([0,20,80])[-1])
        wait(lambda:state().get('scrollY',0)==0)

def points(offsets,horizontal=False):
    l,t,r,b=rect(node('Home grid') or node('Editable home grid'))
    # Start in blank space under the original home icons, away from widgets/dock.
    x=l+(r-l)*.72;y=t+min((b-t)*.6,650)
    density=float(shell('wm','density').strip().split()[-1])/160
    return ':'.join(f'{round(x+dp*density if horizontal else x)},{round(y if horizontal else y+dp*density)}' for dp in offsets)

def motion(offsets,finish='up',horizontal=False):
    output=shell('CLASSPATH=/data/local/tmp/fold-keyboard-ui.jar','app_process','/system/bin','KeyboardUiDump',
                 'search-motion-regrab' if os.environ.get('FOLD_SEARCH_REGRAB_ONLY')=='1' else 'search-motion-fast' if os.environ.get('FOLD_SEARCH_FAST_SWIPE_ONLY')=='1' else 'search-motion-close' if os.environ.get('FOLD_SEARCH_INTERRUPT_ONLY')=='1' else 'search-motion-timing' if os.environ.get('FOLD_SEARCH_TIMING_ONLY')=='1' or os.environ.get('FOLD_SEARCH_LONG_SWIPE_ONLY')=='1' else 'search-motion-frames' if os.environ.get('FOLD_SEARCH_FRAMES')=='1' else 'search-motion',points(offsets,horizontal),finish)
    return [json.loads(line) for line in output.splitlines() if line.startswith('{')]

def state():
    output=shell('dumpsys','activity',COMPONENT)
    return json.loads(next(line.removeprefix('FOLD_SEARCH_MOTION ') for line in output.splitlines() if line.startswith('FOLD_SEARCH_MOTION ')))

def assert_closed(result):
    assert not result['present'] and result['homeAlpha']==1 and result['homeTranslation']==0 and not result['keyboard'],result

def split_case():
    assert 'Physical size: 2448x1848' in shell('wm','size'),'Unfold the phone for a left/right split test'
    home();search_task=state()['taskId']
    shell('am','start','-W','--user','0','-f','0x18000000','-n','dev.foldlauncher/.KeyboardProbeActivity','--es','name','Search-survivor')
    wait(lambda:node('Probe editor Search-survivor'))
    survivor=next(task_id for task_id,task in ui.tasks().items() if task['package']=='dev.foldlauncher' and task['visible'] and task['mode']==1)
    try:
        shell('cmd','statusbar','collapse')
        shell('wm','shell','splitscreen','moveToSideStage',survivor,'1')
        wait(lambda:ui.tasks().get(search_task,{}).get('visible') and ui.tasks().get(survivor,{}).get('mode')==6)
        time.sleep(1)
        before=ui.tasks()[survivor]['bounds']
        samples=motion([0,20,160] if os.environ.get('FOLD_SEARCH_SPLIT_LONG')=='1' else [0,20,80]);assert 0<samples[0]['alpha']<samples[1]['alpha']<1,samples
        print('SPLIT SEARCH SAMPLES:',samples,flush=True)
        assert not samples[0]['keyboard'] and not samples[1]['keyboard'],samples
        assert samples[-1]['present'] and samples[-1]['alpha']==1,samples
        try:wait(lambda:ui.panel_in(search_task))
        except AssertionError:
            print('SPLIT SEARCH OWN TASKS:',{i:task for i,task in ui.tasks().items() if task['package']=='dev.foldlauncher'},flush=True)
            print('SPLIT SEARCH KEYBOARD:',rect(node('Fold keyboard panel')) if node('Fold keyboard panel') else None,flush=True)
            raise
        assert ui.tasks()[survivor]['bounds']==before and ui.tasks()[survivor]['visible'],'Search changed the other pane'
        tap('Close search');wait(lambda:not node('Close search'));wait(lambda:not node('Fold keyboard panel'))
        assert_closed(state());assert ui.tasks()[survivor]['bounds']==before
        print('PASS: split-half reveal and focused-only keyboard preserve the surviving editor bounds',flush=True)
    finally:
        shell('wm','shell','splitscreen','exitSplitScreen',search_task)

def run():
    assert int(re.search(r'versionCode=(\d+)',shell('dumpsys','package','dev.foldlauncher')).group(1))>=17,'Install the search-motion APK first'
    timeout=shell('settings','get','system','screen_off_timeout').strip()
    animation_scale=shell('settings','get','global','animator_duration_scale').strip()
    original_ime=shell('settings','get','secure','default_input_method').strip()
    try:
        shell('ime','enable',ui.IME);shell('ime','set',ui.IME)
        shell('settings','put','system','screen_off_timeout','600000')
        if os.environ.get('FOLD_SEARCH_RECYCLE_ONLY')=='1':
            home();tap('All apps');wait(lambda:state()['present'] and state()['alpha']==1)
            listing=wait(lambda:next((n for n in ui.ui() if n.get('class')=='android.widget.ListView'),None))
            l,t,r,b=rect(listing);shell('input','swipe',(l+r)//2,round(t+(b-t)*.8),(l+r)//2,round(t+(b-t)*.2),400)
            wait(lambda:state()['firstResultPosition']>0)
            sample=state();assert sample['mountedResultRows']<sample['resultCount'],'Scrolled results did not recycle'
            query=wait(lambda:next((n for n in ui.ui() if n.get('class')=='android.widget.EditText'),None))
            l,t,r,b=rect(query);shell('input','tap',(l+r)//2,(t+b)//2);shell('input','text','Calculator')
            wait(lambda:node('Calculator, top result, Enter to open'));tap('Calculator, top result, Enter to open')
            wait(lambda:any(task['package']=='com.sec.android.app.popupcalculator' and task['visible'] for task in ui.tasks().values()))
            print('PASS: scrolling recycles rows, and a rebound result tap launches the correct app',flush=True)
            return
        if os.environ.get('FOLD_SEARCH_REGRAB_ONLY')=='1':
            home();initial=state()['viewportBottomInset'];samples=motion([0,160]);print('REGRAB:',samples,flush=True)
            assert 0<samples[0]['alpha']<1,'No opening animation available to re-grab'
            assert samples[1]['captured'],'The reverse gesture was not captured'
            assert_closed(samples[-1]);assert samples[-1]['viewportBottomInset']==initial,'Re-grab left keyboard space behind'
            print('PASS: re-grabbing an opening transition reverses it and cancels the keyboard',flush=True)
            return
        if os.environ.get('FOLD_SEARCH_FAST_SWIPE_ONLY')=='1':
            if os.environ.get('FOLD_SEARCH_FAST_FROM_NUMBER')=='1':
                shell('am','start','-W','--user','0','-f','0x18000000','-n','dev.foldlauncher/.KeyboardProbeActivity','--es','name','Fast-source')
                tap('Probe number Fast-source');wait(lambda:node('Fold keyboard panel'));time.sleep(.5)
                print('NUMBER PRELUDE:',rect(node('Fold keyboard panel')),flush=True)
            home();samples=motion([0,160]);print('FAST SWIPE:',samples,flush=True)
            transitions=[sample for sample in samples if sample['phase'].startswith('transition')]
            initial=samples[0]['viewportBottomInset'];final=samples[-1]['viewportBottomInset']
            assert samples[-1]['present'] and samples[-1]['alpha']==1 and samples[-1]['keyboard']
            assert 0<samples[-1]['releaseDurationMs']<300,'Fast release retained the fixed slow finish'
            assert any(0<sample['alpha']<1 for sample in transitions),'Fast swipe lost the release animation'
            assert all(sample['homeTranslation']==0 for sample in samples)
            assert all(sample['contentBottom']==samples[0]['contentBottom'] for sample in samples),'Keyboard resized the whole home container'
            assert samples[-1]['imeInsetTarget']==final,'IME animation used a stale keyboard height'
            assert any(initial<sample['viewportBottomInset']<final for sample in transitions),'Fast swipe keyboard viewport jumped to its final height'
            assert all(initial<=sample['viewportBottomInset']<=final for sample in samples),'Keyboard resize overshot the final viewport'
            print('PASS: fast flick has a gradual reveal and correctly sized, interpolated keyboard space',flush=True)
            return
        if os.environ.get('FOLD_SEARCH_LONG_SWIPE_ONLY')=='1':
            home();samples=motion([0,20,160]);first,held=samples[:2]
            print('LONG SWIPE:',samples,flush=True)
            assert 0<first['alpha']<held['alpha']<.8,'Long swipe exhausted the reveal before release: '+str(held)
            assert not first['keyboard'] and not held['keyboard']
            transitions=[sample for sample in samples if sample['phase'].startswith('transition')]
            assert any(held['alpha']<sample['alpha']<1 for sample in transitions),'Release has no remaining reveal animation'
            assert any(sample['keyboard'] and sample['alpha']<1 for sample in transitions),'Keyboard motion no longer overlaps release'
            assert samples[-1]['alpha']==1 and samples[-1]['keyboard']
            assert all(sample['homeTranslation']==0 for sample in samples)
            assert all(sample['contentBottom']==samples[0]['contentBottom'] for sample in samples),'Keyboard resized the whole home container'
            print('PASS: long manual-style swipe retains a gradual release with keyboard overlap and stationary home',flush=True)
            return
        if os.environ.get('FOLD_SEARCH_INTERRUPT_ONLY')=='1':
            home();samples=motion([0,20,80]);assert_closed(samples[-1])
            assert samples[-1]['viewportBottomInset']==samples[0]['viewportBottomInset'],'Early close left keyboard space behind: '+str(samples)
            print('PASS: closing during reveal cancels keyboard and restores layout',flush=True)
            return
        if os.environ.get('FOLD_SEARCH_TIMING_ONLY')=='1':
            home();samples=motion([0,20,80]);transitions=[sample for sample in samples if sample['phase'].startswith('transition')]
            assert any(sample['keyboard'] and 0<sample['alpha']<1 for sample in transitions),'Keyboard followed the completed reveal instead of overlapping: '+str(transitions)
            assert all(sample['homeTranslation']==0 for sample in samples)
            assert samples[-1]['alpha']==1 and samples[-1]['keyboard']
            initial=samples[0]['viewportBottomInset'];final=samples[-1]['viewportBottomInset']
            assert any(initial<sample['viewportBottomInset']<final for sample in transitions),'Keyboard viewport jumped instead of interpolating: '+str(samples)
            print('PASS: keyboard and reveal overlap, with stationary home',transitions,flush=True)
            return
        if os.environ.get('FOLD_SEARCH_HOME_STILL_ONLY')=='1':
            home();samples=motion([0,20,80],'cancel');
            assert all(sample['homeTranslation']==0 for sample in samples),'Home moves during search swipe: '+str(samples)
            print('PASS: actual held swipe leaves the whole home stationary',flush=True)
            return
        if os.environ.get('FOLD_SEARCH_SPLIT_ONLY')=='1':
            split_case();return
        home();samples=motion([0,20,80]);first,second,settled=samples
        assert first['present'] and second['present'],samples
        assert all(sample['homeTranslation']==0 for sample in samples),'Search moved home: '+str(samples)
        assert 0<first['alpha']<second['alpha']<1,samples
        assert first['translation']<second['translation']<0,samples
        assert first['scale']<second['scale']<1,samples
        assert not first['keyboard'] and not second['keyboard'],'Keyboard opened under a held swipe'
        assert settled['present'] and settled['alpha']==1 and settled['translation']==0 and settled['scale']==1,samples
        assert 0<settled['mountedResultRows']<settled['resultCount'],'Search materialized the entire app catalog'
        wait(lambda:node('Fold keyboard panel'))
        print('PASS: held swipe follows the pointer; keyboard stays hidden until commit',samples,flush=True)
        tap('Close search');wait(lambda:not node('Close search'));wait(lambda:not node('Fold keyboard panel'))
        assert_closed(state())
        print('PASS: closing restores home alpha/position and hides keyboard',flush=True)

        home();samples=motion([0,20,80,10])
        assert samples[1]['alpha']>samples[2]['alpha'],samples
        assert_closed(samples[-1]);assert not node('Close search')
        print('PASS: pulling back cancels the reveal without keyboard or stale overlay',flush=True)
        home();samples=motion([0,20,50],'cancel');assert_closed(samples[-1])
        home();samples=motion([0,20]);assert_closed(samples[-1])
        print('PASS: cancelled and short swipes return cleanly to home',flush=True)
        home();assert_closed(motion([0,35,80],horizontal=True)[-1])
        home();assert_closed(motion([0,-20,-60])[-1])
        print('PASS: horizontal/upward gestures do not reveal search',flush=True)

        # The cached results must remain usable after a close/reopen.
        home();tap('All apps');wait(lambda:node('Close search'))
        assert any(n.get('resource-id')=='dev.foldlauncher:id/app_search_result' for n in ui.ui())
        tap('Close search');wait(lambda:not node('Close search'))
        tap('Search apps');wait(lambda:node('Fold keyboard panel'))
        query=wait(lambda:next((n for n in ui.ui() if n.get('class')=='android.widget.EditText'),None))
        l,t,r,b=rect(query);shell('input','tap',(l+r)//2,(t+b)//2);shell('input','text','Calculator')
        wait(lambda:node('Calculator, top result, Enter to open'));shell('input','keyevent','KEYCODE_ENTER')
        wait(lambda:any(task['package']=='com.sec.android.app.popupcalculator' and task['visible'] for task in ui.tasks().values()))
        print('PASS: cached panel reopens with live results and Enter still launches the top result',flush=True)

        home();tap('Launcher options')
        edit=wait(lambda:next((n for n in ui.ui() if n.get('text')=='Edit home'),None));l,t,r,b=rect(edit);shell('input','tap',(l+r)//2,(t+b)//2)
        wait(lambda:node('Editable home grid'));time.sleep(.4)
        # Editing uses the same view bounds, but search must remain suppressed.
        assert_closed(motion([0,20,80])[-1])
        tap('Cancel home editing');wait(lambda:node('All apps'))
        print('PASS: home editing keeps downward drags for editing/scrolling',flush=True)

        shell('settings','put','global','animator_duration_scale','0')
        home();samples=motion([0,20,80]);assert samples[-1]['alpha']==1 and samples[-1]['present']
        tap('Close search');wait(lambda:not node('Close search'));assert_closed(state())
        print('PASS: disabled Android animations still settle and clean up correctly',flush=True)
    finally:
        if original_ime:shell('ime','set',original_ime)
        if os.environ.get('FOLD_SEARCH_FRAMES')=='1':
            import subprocess
            for phase in ('initial','drag1','drag2'):
                result=subprocess.run([ui.ADB,'-s',ui.ADDRESS,'pull',f'/data/local/tmp/fold-search-frame-{phase}.png',f'/tmp/fold-search-frame-{phase}.png'],capture_output=True,text=True)
                if result.returncode==0:shell('rm',f'/data/local/tmp/fold-search-frame-{phase}.png')
        if animation_scale=='null':shell('settings','delete','global','animator_duration_scale')
        else:shell('settings','put','global','animator_duration_scale',animation_scale)
        shell('CLASSPATH=/data/local/tmp/fold-keyboard-ui.jar','app_process','/system/bin','KeyboardUiDump','remove-probes')
        shell('settings','put','system','screen_off_timeout',timeout)
        shell('am','start','-W','--user','0','-n','com.termux/.app.TermuxActivity')
        print('Restored animation setting, timeout and Termux; removed owned probes.',flush=True)

if __name__=='__main__':run()
