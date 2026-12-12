"""GPU pixel regression: sharp right-hand content on opening; left-to-right content reveal on closing.

Uses only the debug fixture's synthetic stripe pattern, never the user's wallpaper.
Requires Pillow; captures only this fixture on the unlocked inner display.
"""
import io
import os
import statistics
import subprocess
import time
from PIL import Image

ADB=[os.environ.get('FOLD_ADB_BIN','adb'),'-s',os.environ['FOLD_ADB_ADDRESS']]
COMPONENT='dev.foldlauncher/.FoldMotionProbeActivity'


def frame(direction,progress):
    subprocess.run(ADB+['shell','am','start','-W','--user','0','-f','0x20000000','-n',COMPONENT,
                        '--es','motion','still'+direction,'--ef','progress',str(progress)],
                   check=True,stdout=subprocess.DEVNULL)
    time.sleep(.4)
    data=subprocess.check_output(ADB+['exec-out','screencap','-d','4630947004648141459','-p'])
    return Image.open(io.BytesIO(data)).convert('L')


def region(image,x):
    w,h=image.size
    return list(image.crop((int(w*x)-32,h//2-20,int(w*x)+32,h//2+20)).getdata())


def main():
    try:
        image=frame('Open',0)
        left,right=region(image,.2),region(image,.8)
        print('OPEN: left brightness',statistics.mean(left),'right contrast',statistics.pstdev(right),flush=True)
        assert statistics.mean(left)<20,'Opening must start with the left hidden under the shade'
        assert statistics.pstdev(right)>95,'The right-hand content must stay sharp'
        early=frame('Close',.25)
        late=frame('Close',.65)
        early_left=statistics.mean(region(early,.1));late_left=statistics.mean(region(late,.1))
        early_right=statistics.mean(region(early,.85));late_middle=statistics.mean(region(late,.45))
        late_right=statistics.mean(region(late,.9))
        print('CLOSE:',dict(early_left=early_left,late_left=late_left,early_right=early_right,
                            late_middle=late_middle,late_right=late_right),flush=True)
        assert early_left>100 and statistics.pstdev(region(early,.1))>95,'Closing must first reveal sharp pixels at the left'
        assert late_left>100 and late_middle>100,'Revealed pixels must stay visible as content extends to the right'
        assert early_right<10 and late_right<10,'The unrevealed right side must stay shaded'
        print('PASS: opening unchanged; closing reveals content continuously from left to right',flush=True)
    finally:
        subprocess.run(ADB+['shell','am','start','-W','--user','0','-f','0x20000000','-n',COMPONENT,'--es','motion','finish'],stdout=subprocess.DEVNULL)
        subprocess.run(ADB+['shell','input','keyevent','KEYCODE_HOME'])


if __name__=='__main__':main()
