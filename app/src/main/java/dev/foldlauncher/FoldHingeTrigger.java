package dev.foldlauncher;

import android.app.Activity;
import android.app.KeyguardManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.PowerManager;

/** Detects the start of closing once; hinge readings never control animation progress. */
final class FoldHingeTrigger implements SensorEventListener {
    private final Activity activity;
    private final SensorManager sensors;
    private final Runnable closing;
    private float peak=Float.NaN,last=Float.NaN;
    private boolean fired;
    FoldHingeTrigger(Activity activity,Runnable closing) {
        this.activity=activity;this.closing=closing;sensors=activity.getSystemService(SensorManager.class);
    }
    void start() {
        peak=last=Float.NaN;fired=false;
        // The closing hand-off is tuned to Samsung's Fold continuity; other foldables keep their own behaviour.
        if(!"samsung".equalsIgnoreCase(android.os.Build.MANUFACTURER)) return;
        Sensor hinge=sensors.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE);
        if(hinge!=null) sensors.registerListener(this,hinge,SensorManager.SENSOR_DELAY_GAME);
    }
    void stop() {sensors.unregisterListener(this);}
    @Override public void onSensorChanged(SensorEvent event) {
        float angle=event.values[0];
        if(Float.isNaN(peak)) {peak=last=angle;return;}
        if(angle>last+3 || angle>172) {fired=false;peak=angle;}
        peak=Math.max(peak,angle);last=angle;
        if(fired || angle>=166 || peak-angle<8 || peak<30) return;
        if(!activity.hasWindowFocus() || activity.isInMultiWindowMode()
                || !activity.getSystemService(PowerManager.class).isInteractive()
                || activity.getSystemService(KeyguardManager.class).isKeyguardLocked()) return;
        fired=true;closing.run();
    }
    @Override public void onAccuracyChanged(Sensor sensor,int accuracy) {}
}
