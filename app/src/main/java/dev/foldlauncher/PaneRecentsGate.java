package dev.foldlauncher;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import java.lang.reflect.Method;
import java.util.List;
import java.util.function.BiConsumer;

/** Shell launch hook: cancels only Samsung Recents while a recently verified split is armed. */
final class PaneRecentsGate extends Binder {
    static final String CALLBACK="dev.foldlauncher.RecentsTrigger";
    static final int WINDOWS_CHANGED=IBinder.FIRST_CALL_TRANSACTION+1;
    private final Object activityManager;
    private final Class<?> controllerType;
    private final Object controller;
    private volatile IBinder callback;
    private volatile long armedAt;
    private long lastTrigger;
    private volatile boolean registered;
    private final java.util.concurrent.atomic.AtomicBoolean closed=new java.util.concurrent.atomic.AtomicBoolean();
    private final Object windowInfos;
    private volatile boolean pickerAvailable;
    private long windowSignature;
    private volatile int windowSignals;
    private final android.os.Handler notifications=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable notifyWindows=()->{
        IBinder target=callback;
        if(target==null) return;
        Parcel event=Parcel.obtain();
        try {
            event.writeInterfaceToken(CALLBACK);
            if(target.transact(WINDOWS_CHANGED,event,null,IBinder.FLAG_ONEWAY)) windowSignals++;
        } catch(RemoteException gone) {callback=null;armedAt=0;}
        finally {event.recycle();}
    };
    private final BiConsumer<Object,Object> windowEvents=this::observeWindows;
    private final IBinder.DeathRecipient death=()->new Thread(this::close,"fold-recents-release").start();

    @SuppressLint({"PrivateApi","BlockedPrivateApi"})
    PaneRecentsGate(IBinder callback) throws Exception {
        attachInterface(null,"android.app.IActivityController");
        activityManager=Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
        controllerType=Class.forName("android.app.IActivityController");
        controller=Class.forName("android.app.IActivityController$Stub").getMethod("asInterface",IBinder.class).invoke(null,this);
        windowInfos=Class.forName("android.window.WindowInfosListenerForTest").getConstructor().newInstance();
        this.callback=callback;
        callback.linkToDeath(death,0);
        try {
            windowInfos.getClass().getMethod("addWindowInfosListener",BiConsumer.class).invoke(windowInfos,windowEvents);
            setController(controller);registered=true;
            if(closed.get()) {registered=false;setController(null);}
        } catch(Exception unavailable) {
            removeWindowListener();callback.unlinkToDeath(death,0);this.callback=null;throw unavailable;
        }
    }

    void arm(boolean splitReady) { armedAt=splitReady ? SystemClock.uptimeMillis() : 0; }
    int windowSignals() {return windowSignals;}

    @Override protected synchronized boolean onTransact(int code,Parcel data,Parcel reply,int flags) throws RemoteException {
        if(code<1 || code>6) return super.onTransact(code,data,reply,flags);
        data.enforceInterface("android.app.IActivityController");
        int result=0;
        if(code==1) {
            Intent intent=data.readTypedObject(Intent.CREATOR);String pkg=data.readString();
            boolean recents="com.sec.android.app.launcher".equals(pkg) && intent!=null && intent.getComponent()!=null &&
                    "com.android.quickstep.RecentsActivity".equals(intent.getComponent().getClassName());
            result=1;
            IBinder target=callback;long now=SystemClock.uptimeMillis();
            if(recents && target!=null && armedAt!=0 && now-armedAt<2200 && (pickerAvailable || now-lastTrigger<250)) {
                // No system-service calls in this callback: ActivityStarter holds its window lock.
                if(now-lastTrigger<1000) result=0; // One UI retries an aborted launch immediately.
                else {
                    Parcel event=Parcel.obtain();
                    try {
                        event.writeInterfaceToken(CALLBACK);
                        if(target.transact(IBinder.FIRST_CALL_TRANSACTION,event,null,IBinder.FLAG_ONEWAY)) {
                            lastTrigger=now;result=0;
                        }
                    } catch(RemoteException gone) { callback=null;armedAt=0; }
                    finally { event.recycle(); }
                }
            }
        } else if(code==2 || code==3) result=1; // Resume/crash handling keeps Android's normal behavior.
        else if(code==6) result=-1; // Let the system watchdog act normally.
        reply.writeNoException();reply.writeInt(result);return true;
    }

    void close() {
        if(!closed.compareAndSet(false,true)) return;
        IBinder target=callback;callback=null;armedAt=0;
        notifications.removeCallbacks(notifyWindows);
        pickerAvailable=false;removeWindowListener();
        if(target!=null) target.unlinkToDeath(death,0);
        if(!registered) return;
        registered=false;
        // Android can call onTransact while holding its window lock. Never hold this Binder's
        // monitor while calling back into Android, including during package replacement/death.
        try { setController(null); }
        catch(Exception unavailable) { /* A dead process also fails open on Android's next launch. */ }
    }

    private void setController(Object value) throws Exception {
        Method method=activityManager.getClass().getMethod("setActivityController",controllerType,boolean.class);
        method.setAccessible(true);method.invoke(activityManager,value,false);
    }

    private void observeWindows(Object windows,Object displays) {
        boolean available=false;
        long signature=1;
        // Only visibility of our own named windows is retained; no touches or other-app metadata leave this process.
        try {
            for(Object window : (List<?>)windows) {
                Class<?> type=window.getClass();
                if((Integer)type.getField("displayId").get(window)!=0) continue;
                String name=(String)type.getField("name").get(window);
                boolean ownControl=name.endsWith("Fold minimise left") || name.endsWith("Fold minimise right") ||
                        name.endsWith("Fold recents left") || name.endsWith("Fold recents right");
                boolean visible=(Boolean)type.getField("isVisible").get(window);
                if(ownControl && visible) available=true;
                // Our handles/picker must not generate an endless refresh/reattach loop.
                if(!ownControl && visible && (name.contains("/") || name.endsWith(" InputMethod"))) {
                    Object token=type.getField("windowToken").get(window);
                    if(token==null) continue;
                    signature=31*signature+name.hashCode();
                    signature=31*signature+token.hashCode();
                    signature=31*signature+type.getField("bounds").get(window).hashCode();
                }
            }
        } catch(Exception unsupported) { available=false; }
        pickerAvailable=available;
        if(signature!=windowSignature) {
            windowSignature=signature;
            // Never query Android services from this callback. Deliver only a coalesced, empty notification.
            // Throttle a moving window instead of waiting until its animation stops changing.
            if(!notifications.hasCallbacks(notifyWindows)) notifications.postDelayed(notifyWindows,32);
        }
    }

    private void removeWindowListener() {
        try { windowInfos.getClass().getMethod("removeWindowInfosListener",BiConsumer.class).invoke(windowInfos,windowEvents); }
        catch(Exception removed) {}
    }
}
