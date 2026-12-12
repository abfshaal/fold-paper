package dev.foldlauncher;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

/** Private Shizuku user-service Binder with one scoped window operation. */
public final class PaneService extends Binder {
    static final String DESCRIPTOR = "dev.foldlauncher.PaneService";
    static final int MINIMISE = FIRST_CALL_TRANSACTION;
    static final int GESTURE_LAYOUT = FIRST_CALL_TRANSACTION + 1;
    static final int MINIMISE_GESTURE = FIRST_CALL_TRANSACTION + 2;
    static final int KEYBOARD_LAYOUT = FIRST_CALL_TRANSACTION + 3;
    static final int RECENTS_LIST = FIRST_CALL_TRANSACTION + 5;
    static final int RECENTS_SELECT = FIRST_CALL_TRANSACTION + 6;
    static final int RECENTS_VALID = FIRST_CALL_TRANSACTION + 7;
    static final int RECENTS_GATE = FIRST_CALL_TRANSACTION + 8;
    static final int GESTURE_WINDOWS = FIRST_CALL_TRANSACTION + 9;
    static final int SPLIT_FULLSCREEN = FIRST_CALL_TRANSACTION + 10;
    private PaneTaskController controller;
    private PaneRecentsGate recentGate;

    public PaneService() { attachInterface(null, DESCRIPTOR); }

    @Override protected synchronized boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == 16777115) { // Shizuku's documented user-service destroy transaction.
            if (getCallingUid() != 0 && getCallingUid() != 2000) throw new SecurityException("Only Shizuku may stop the service.");
            if(recentGate!=null) recentGate.close();
            if(controller!=null) controller.closeWindows();
            System.exit(0);
            return true;
        }
        if (code != MINIMISE && code != GESTURE_LAYOUT && code != MINIMISE_GESTURE && code != KEYBOARD_LAYOUT &&
                code != RECENTS_LIST && code != RECENTS_SELECT && code != RECENTS_VALID && code != RECENTS_GATE && code != GESTURE_WINDOWS && code != SPLIT_FULLSCREEN)
            return super.onTransact(code, data, reply, flags);
        data.enforceInterface(DESCRIPTOR);
        if(code==RECENTS_GATE) {
            IBinder callback=data.readStrongBinder();int callerUid=getCallingUid();long identity=clearCallingIdentity();
            try {
                if(controller==null) controller=new PaneTaskController();controller.checkLauncher(callerUid);
                if(recentGate!=null) { recentGate.close();recentGate=null; }
                if(callback!=null) recentGate=new PaneRecentsGate(callback);
                else controller.closeWindows();
                reply.writeNoException();
            } catch(Exception unavailable) { reply.writeException(new IllegalStateException("Recents key hook unavailable",unavailable)); }
            finally { restoreCallingIdentity(identity); }
            return true;
        }
        if(code==RECENTS_LIST || code==RECENTS_SELECT || code==RECENTS_VALID || code==GESTURE_WINDOWS || code==SPLIT_FULLSCREEN) {
            android.os.Bundle request=data.readBundle(getClass().getClassLoader());
            if(request==null) throw new IllegalArgumentException("Missing recents request");
            int callerUid=getCallingUid(); long identity=clearCallingIdentity();
            android.os.Bundle result=new android.os.Bundle();
            try {
                if(controller==null) controller=new PaneTaskController();
                if(code==GESTURE_WINDOWS) {
                    result=controller.gestureWindows(callerUid);
                    int[] layout=result.getIntArray("layout");
                    if(recentGate!=null) {
                        recentGate.arm(layout!=null && layout.length==9 && !result.getBoolean("fullscreen"));
                        result.putInt("windowSignals",recentGate.windowSignals());
                    }
                } else if(code==SPLIT_FULLSCREEN) {
                    if(recentGate!=null) recentGate.arm(false);
                    result.putString("message",controller.splitFullscreen(callerUid,request.getInt("task",-1)));
                } else if(code==RECENTS_LIST) result=controller.recentApps(callerUid,request.getInt("side",-1));
                else if(code==RECENTS_SELECT) result.putString("error",controller.selectRecent(callerUid,request.getLong("session"),request.getInt("task",-1)));
                else {
                    boolean valid=controller.recentValid(callerUid,request.getLong("session"));result.putBoolean("valid",valid);
                    if(recentGate!=null) recentGate.arm(valid);
                }
            } catch(Exception failure) {
                result.putString("error",failure.getMessage()==null ? "Recent apps are unavailable. Try again." : failure.getMessage());
            } finally { restoreCallingIdentity(identity); }
            reply.writeNoException(); reply.writeBundle(result); return true;
        }
        if (code == GESTURE_LAYOUT || code == KEYBOARD_LAYOUT) {
            String editorPackage = code == KEYBOARD_LAYOUT ? data.readString() : null;
            int callerUid = getCallingUid();
            long identity = clearCallingIdentity();
            int[] layout;
            try {
                if (controller == null) controller = new PaneTaskController();
                layout = code == KEYBOARD_LAYOUT ? controller.keyboardLayout(callerUid, editorPackage)
                        : controller.gestureLayout(callerUid);
                if(code==GESTURE_LAYOUT && recentGate!=null) recentGate.arm(layout.length==9);
            } catch (Exception unavailable) { layout = new int[0]; }
            finally { restoreCallingIdentity(identity); }
            reply.writeNoException();
            reply.writeIntArray(layout);
            return true;
        }
        int side = data.readInt(), home = data.readInt();
        int callerUid = getCallingUid();
        long identity = clearCallingIdentity();
        String result;
        try {
            if (controller == null) controller = new PaneTaskController();
            result = controller.minimise(side, home, callerUid, code == MINIMISE_GESTURE);
        } catch (Exception failure) {
            result = "Could not minimise: " + (failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage());
        } finally {
            restoreCallingIdentity(identity);
        }
        reply.writeNoException();
        reply.writeString(result);
        return true;
    }
}
