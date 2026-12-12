"""Real home first-render and return checks. Never alters the user's pins or layout."""
import importlib.util
import json
import os
import time

spec=importlib.util.spec_from_file_location('keyboard_ui','scripts/test-keyboard.py')
ui=importlib.util.module_from_spec(spec);spec.loader.exec_module(ui)
shell,wait=ui.shell,ui.wait
COMPONENT='dev.foldlauncher/.HomeCatalogProbeActivity'

def state():
    output=shell('dumpsys','activity',COMPONENT)
    states=[json.loads(line.strip().split(' ',1)[1]) for line in output.splitlines() if line.strip().startswith('FOLD_HOME_CATALOG ')]
    return max(states,key=lambda item:item['taskId'])

def launch():
    shell('am','start','-W','--user','0','-f','0x18000000','-n',COMPONENT)
    wait(lambda:state()['loaded']);time.sleep(.3)
    return state()

def run():
    original_ime=shell('settings','get','secure','default_input_method').strip()
    try:
        warm=launch();assert warm['tiles']>0,'Pin at least one app before testing'
        fresh=launch();print('NEW HOME:',fresh,flush=True)
        assert fresh['initialTiles']==warm['tiles'],'New home starts empty while discovering the same installed apps'
        assert fresh['catalogRevision']==warm['catalogRevision'],'New home needlessly rescanned the same app catalog'
        assert fresh['homePreserved'],'New home rebuilt its already cached icons'
        shell('am','start','-W','--user','0','-n','com.termux/.app.TermuxActivity')
        shell('am','start','-W','--user','0','--task',fresh['taskId'],'--activity-single-top','-n',COMPONENT);time.sleep(1)
        resumed=state();print('RETURN HOME:',resumed,flush=True)
        assert resumed['focused'],'Return test did not focus the measured Home'
        assert resumed['homePreserved'],'Returning home unnecessarily rebuilt its icon/widget views'
        assert resumed['catalogRevision']==fresh['catalogRevision'],'Returning home triggered another full catalog query'
        shell('am','start','-W','--user','0','--task',fresh['taskId'],'--activity-single-top','-n',COMPONENT,'--ez','refreshCatalog','true')
        wait(lambda:state()['refreshNotifications']>0);time.sleep(.4)
        updated=state();print('BACKGROUND REFRESH:',updated,flush=True)
        assert updated['refreshNotifications']==1,'A burst of app-change callbacks queued duplicate catalog scans'
        assert updated['minTiles']==warm['tiles'] and updated['tiles']==warm['tiles'],'Refreshing temporarily cleared pinned icons'
        if os.environ.get('FOLD_HOME_CATALOG_COLD')=='1':
            wait(lambda:state()['savedBytes']>0)
            shell('am','force-stop','--user','0','dev.foldlauncher')
            cold=launch();print('COLD HOME:',cold,flush=True)
            assert cold['initialTiles']==warm['tiles'],'Process restart discarded saved home icons'
        print('PASS: new home, return and requested cold start keep pinned apps present',flush=True)
    finally:
        if original_ime:shell('ime','set',original_ime)
        shell('CLASSPATH=/data/local/tmp/fold-keyboard-ui.jar','app_process','/system/bin','KeyboardUiDump','remove-probes')
        shell('am','start','-W','--user','0','-n','com.termux/.app.TermuxActivity')

if __name__=='__main__':run()
