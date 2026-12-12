package dev.foldlauncher;

import android.app.Activity;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;

/**
 * Measurement-only logger for designing hinge-driven animations. Silent unless
 * {@code adb shell setprop log.tag.FoldProbe DEBUG}. Logs every hinge reading, display state and
 * physical-panel change, and lifecycle/config events, all on the uptime clock.
 */
final class FoldProbe implements SensorEventListener, DisplayManager.DisplayListener {
    static final String TAG="FoldProbe";
    private final Activity activity;
    private final SensorManager sensors;
    private final DisplayManager displays;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private boolean on;

    FoldProbe(Activity activity) {
        this.activity=activity;
        sensors=activity.getSystemService(SensorManager.class);
        displays=activity.getSystemService(DisplayManager.class);
    }

    static boolean enabled() {return Log.isLoggable(TAG,Log.DEBUG);}

    void start() {
        if(on || !enabled()) return;
        on=true;
        Sensor hinge=sensors.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE);
        if(hinge!=null) sensors.registerListener(this,hinge,SensorManager.SENSOR_DELAY_FASTEST,handler);
        displays.registerDisplayListener(this,handler);
        // Candidate continuous fold-angle sources available without privileged permissions.
        for(Sensor x:sensors.getSensorList(Sensor.TYPE_ALL)) {
            int t=x.getType();
            if(t==Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED || t==Sensor.TYPE_GYROSCOPE || t==Sensor.TYPE_ACCELEROMETER
                    || t==65649 || t==65559 || t==65579 || t==65643)
                if(!sensors.registerListener(this,x,20_000,handler)) Log.d(TAG,"cannot register "+x.getName());
                else Log.d(TAG,"registered "+t+" "+x.getName());
        }
        event("probe start hinge="+(hinge==null ? "none" : hinge.getName()+" minDelay="+hinge.getMinDelay()));
        dumpDisplays();
    }

    void stop() {
        if(!on) return;
        on=false;sensors.unregisterListener(this);displays.unregisterDisplayListener(this);
        event("probe stop");
    }

    void event(String what) {
        if(!enabled()) return;
        Display d=activity.getDisplay();
        String panel="?";
        if(d!=null) {Display.Mode m=d.getMode();panel=m.getPhysicalWidth()+"x"+m.getPhysicalHeight()+" state="+d.getState();}
        Log.d(TAG,"t="+SystemClock.uptimeMillis()+" EV "+what+" panel="+panel);
    }

    private void dumpDisplays() {
        for(Display d:displays.getDisplays()) {
            Display.Mode m=d.getMode();
            Log.d(TAG,"t="+SystemClock.uptimeMillis()+" DISP id="+d.getDisplayId()+" "+m.getPhysicalWidth()+"x"+m.getPhysicalHeight()
                    +" state="+d.getState()+" flags="+d.getFlags()+" name="+d.getName());
        }
    }

    @Override public void onSensorChanged(SensorEvent e) {
        // Sensor timestamp is elapsedRealtimeNanos; log both so latency can be read off.
        int type=e.sensor.getType();
        if(type!=Sensor.TYPE_HINGE_ANGLE) {
            StringBuilder b=new StringBuilder("t=").append(SystemClock.uptimeMillis()).append(" S").append(type);
            for(int i=0;i<Math.min(6,e.values.length);i++) b.append(' ').append(String.format(java.util.Locale.ROOT,"%.3f",e.values[i]));
            Log.d(TAG,b.toString());return;
        }
        Log.d(TAG,"t="+SystemClock.uptimeMillis()+" H "+e.values[0]
                +" lag="+(SystemClock.elapsedRealtimeNanos()-e.timestamp)/1_000_000);
    }
    @Override public void onAccuracyChanged(Sensor sensor,int accuracy) {}
    @Override public void onDisplayAdded(int id) {dumpDisplays();}
    @Override public void onDisplayRemoved(int id) {dumpDisplays();}
    @Override public void onDisplayChanged(int id) {
        Display d=displays.getDisplay(id);
        if(d==null) return;
        Display.Mode m=d.getMode();
        Log.d(TAG,"t="+SystemClock.uptimeMillis()+" DCHG id="+id+" "+m.getPhysicalWidth()+"x"+m.getPhysicalHeight()+" state="+d.getState());
    }
}
