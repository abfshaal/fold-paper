package dev.foldlauncher;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import rikka.shizuku.Shizuku;

final class PaneClient {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean BUSY = new AtomicBoolean();

    private static Shizuku.UserServiceArgs serviceArgs(Context context) {
        return new Shizuku.UserServiceArgs(new ComponentName(context, PaneService.class))
                .tag("pane-controls").processNameSuffix("panes").daemon(false).version(19);
    }

    static boolean available() {
        try { return Shizuku.pingBinder() && !Shizuku.isPreV11() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED; }
        catch (IllegalStateException | SecurityException unavailable) { return false; }
    }

    static final class RecentsGateConnection implements ServiceConnection {
        private final Shizuku.UserServiceArgs args;
        private final Runnable trigger;
        private final Runnable windowsChanged;
        private volatile IBinder service;
        private volatile boolean closed, failed;
        private int windowUpdates;
        private final android.os.Binder callback=new android.os.Binder() {
            @Override protected boolean onTransact(int code,Parcel data,Parcel reply,int flags) {
                if((code!=IBinder.FIRST_CALL_TRANSACTION && code!=PaneRecentsGate.WINDOWS_CHANGED) || closed) return false;
                if(getCallingUid()!=2000 && getCallingUid()!=0) throw new SecurityException("Only Shizuku may trigger Recents");
                data.enforceInterface(PaneRecentsGate.CALLBACK);
                MAIN.post(()->{if(!closed) {
                    if(code==PaneRecentsGate.WINDOWS_CHANGED) {windowUpdates++;windowsChanged.run();}
                    else trigger.run();
                }});return true;
            }
        };
        RecentsGateConnection(Context context,Runnable trigger,Runnable windowsChanged) {
            args=serviceArgs(context);this.trigger=trigger;this.windowsChanged=windowsChanged;
            try { Shizuku.bindUserService(args,this); }
            catch(RuntimeException unavailable) { failed=true; }
        }
        boolean failed() { return failed; }
        int windowUpdates() {return windowUpdates;}
        boolean gestureWindows(Consumer<android.os.Bundle> result) {
            IBinder binder=service;
            if(closed || failed || binder==null || !binder.isBinderAlive()) return false;
            // Reuse the live controls connection instead of binding/unbinding on every refresh.
            AtomicBoolean complete=new AtomicBoolean();
            Consumer<android.os.Bundle> finish=response->{
                if(complete.compareAndSet(false,true)) MAIN.post(()->{if(!closed) result.accept(response);});
            };
            WORKER.execute(()->{
                Parcel data=Parcel.obtain(),reply=Parcel.obtain();
                try {
                    if(BUSY.get()) {finish.accept(new android.os.Bundle());return;}
                    data.writeInterfaceToken(PaneService.DESCRIPTOR);data.writeBundle(new android.os.Bundle());
                    if(!binder.transact(PaneService.GESTURE_WINDOWS,data,reply,0)) throw new IllegalStateException("Unsupported window query");
                    reply.readException();android.os.Bundle response=reply.readBundle(PaneClient.class.getClassLoader());
                    finish.accept(response==null ? new android.os.Bundle() : response);
                } catch(Exception unavailable) {failed=true;finish.accept(new android.os.Bundle());}
                finally {data.recycle();reply.recycle();}
            });
            MAIN.postDelayed(()->finish.accept(new android.os.Bundle()),6000);
            return true;
        }
        @Override public void onServiceConnected(ComponentName name,IBinder binder) {
            service=binder;
            WORKER.execute(()->{
                if(closed) return;
                try { register(binder,callback); }
                catch(Exception unavailable) { failed=true; }
            });
        }
        @Override public void onServiceDisconnected(ComponentName name) { service=null;failed=true; }
        void close() {
            if(closed) return;closed=true;
            IBinder binder=service;
            WORKER.execute(()->{
                try { if(binder!=null && binder.isBinderAlive()) register(binder,null); }
                catch(Exception unavailable) {}
                MAIN.post(()->{
                    try { if(Shizuku.pingBinder()) Shizuku.unbindUserService(args,this,false); }
                    catch(RuntimeException unavailable) {}
                });
            });
        }
        private void register(IBinder binder,IBinder listener) throws Exception {
            Parcel data=Parcel.obtain(),reply=Parcel.obtain();
            try {
                data.writeInterfaceToken(PaneService.DESCRIPTOR);data.writeStrongBinder(listener);
                if(!binder.transact(PaneService.RECENTS_GATE,data,reply,0)) throw new IllegalStateException("Unsupported Recents hook");
                reply.readException();
            } finally { data.recycle();reply.recycle(); }
        }
    }

    static void recentApps(Context context,int side,Consumer<android.os.Bundle> result) {
        android.os.Bundle request=new android.os.Bundle(); request.putInt("side",side);
        recentCall(context,PaneService.RECENTS_LIST,request,result);
    }

    static void gestureWindows(Context context,Consumer<android.os.Bundle> result) {
        if(BUSY.get()) { result.accept(new android.os.Bundle());return; }
        recentCall(context,PaneService.GESTURE_WINDOWS,new android.os.Bundle(),result);
    }

    static void splitFullscreen(Context context,int task,Consumer<String> result) {
        if(!BUSY.compareAndSet(false,true)) { result.accept("A pane is already changing.");return; }
        android.os.Bundle request=new android.os.Bundle();request.putInt("task",task);
        recentCall(context,PaneService.SPLIT_FULLSCREEN,request,response->{
            BUSY.set(false);
            result.accept(response.getString("error",response.getString("message","Could not open the split. Try again.")));
        });
    }

    static void selectRecent(Context context,long session,int task,Consumer<android.os.Bundle> result) {
        android.os.Bundle request=new android.os.Bundle(); request.putLong("session",session);request.putInt("task",task);
        recentCall(context,PaneService.RECENTS_SELECT,request,result);
    }

    static void recentValid(Context context,long session,Consumer<android.os.Bundle> result) {
        android.os.Bundle request=new android.os.Bundle(); request.putLong("session",session);
        recentCall(context,PaneService.RECENTS_VALID,request,result);
    }

    private static void recentCall(Context context,int operation,android.os.Bundle request,Consumer<android.os.Bundle> result) {
        if(!available()) {
            android.os.Bundle error=new android.os.Bundle();error.putString("error","Start Shizuku and allow Fold Launcher first.");
            result.accept(error);return;
        }
        Shizuku.UserServiceArgs args=serviceArgs(context);
        AtomicBoolean complete=new AtomicBoolean();
        class RecentConnection implements ServiceConnection {
            void finish(android.os.Bundle response) {
                if(!complete.compareAndSet(false,true)) return;
                MAIN.post(()->{
                    try { if(Shizuku.pingBinder()) Shizuku.unbindUserService(args,this,false); }
                    catch(RuntimeException ignored) {}
                    result.accept(response);
                });
            }
            void fail() {
                android.os.Bundle error=new android.os.Bundle();error.putString("error","Recent apps are unavailable. Reconnect Shizuku and try again.");
                finish(error);
            }
            @Override public void onServiceConnected(ComponentName name,IBinder service) {
                if(complete.get()) return;
                WORKER.execute(()->{
                    if(complete.get()) return;
                    Parcel data=Parcel.obtain(),reply=Parcel.obtain();
                    try {
                        data.writeInterfaceToken(PaneService.DESCRIPTOR);data.writeBundle(request);
                        if(!service.transact(operation,data,reply,0)) throw new IllegalStateException("Unsupported recents request");
                        reply.readException();
                        android.os.Bundle response=reply.readBundle(PaneClient.class.getClassLoader());
                        if(response==null) fail();else finish(response);
                    } catch(Exception unavailable) { fail(); }
                    finally { data.recycle();reply.recycle(); }
                });
            }
            @Override public void onServiceDisconnected(ComponentName name) { fail(); }
        }
        RecentConnection connection=new RecentConnection();
        try { Shizuku.bindUserService(args,connection);MAIN.postDelayed(connection::fail,operation==PaneService.SPLIT_FULLSCREEN ? 12000 : 6000); }
        catch(RuntimeException unavailable) { connection.fail(); }
    }

    static void minimise(Context context, int side, Consumer<String> result) {
        minimise(context, side, false, result);
    }

    static void minimiseGesture(Context context, int side, Consumer<String> result) {
        minimise(context, side, true, result);
    }

    private static void minimise(Context context, int side, boolean gesture, Consumer<String> result) {
        if (!available()) { result.accept("Start Shizuku and allow Fold Launcher in Pane controls first."); return; }
        if (!BUSY.compareAndSet(false, true)) { result.accept("A pane is already being minimised."); return; }
        Shizuku.UserServiceArgs args = serviceArgs(context);
        AtomicBoolean complete = new AtomicBoolean();
        ServiceConnection connection = new ServiceConnection() {
            void finish(String message) {
                if (!complete.compareAndSet(false, true)) return;
                MAIN.post(() -> {
                    BUSY.set(false);
                    try { if (Shizuku.pingBinder()) Shizuku.unbindUserService(args, this, false); }
                    catch (RuntimeException ignored) { /* Binder may die during cleanup. */ }
                    result.accept(message);
                });
            }

            @Override public void onServiceConnected(ComponentName name, IBinder service) {
                WORKER.execute(() -> {
                    Parcel data = Parcel.obtain(), reply = Parcel.obtain();
                    try {
                        data.writeInterfaceToken(PaneService.DESCRIPTOR);
                        data.writeInt(side);
                        data.writeInt(-1); // The shell controller discovers/recreates the live home task.
                        if (!service.transact(gesture ? PaneService.MINIMISE_GESTURE : PaneService.MINIMISE, data, reply, 0))
                            throw new IllegalStateException("Pane service does not support this operation.");
                        reply.readException();
                        finish(reply.readString());
                    } catch (Exception failure) {
                        finish("Could not minimise. Restart Shizuku and try again.");
                    } finally { data.recycle(); reply.recycle(); }
                });
            }

            @Override public void onServiceDisconnected(ComponentName name) {
                finish("Shizuku disconnected. Start it again and retry.");
            }
        };
        try {
            Shizuku.bindUserService(args, connection);
            MAIN.postDelayed(() -> {
                if (complete.compareAndSet(false, true)) {
                    BUSY.set(false);
                    try { if (Shizuku.pingBinder()) Shizuku.unbindUserService(args, connection, false); }
                    catch (RuntimeException ignored) {}
                    result.accept("Shizuku did not answer. Start it again and retry.");
                }
            }, 12000);
        } catch (RuntimeException failure) {
            complete.set(true);
            BUSY.set(false);
            result.accept("Could not connect to Shizuku. Start it again and retry.");
        }
    }

    static void gestureLayout(Context context, Consumer<int[]> result) {
        if (!available() || BUSY.get()) { result.accept(new int[0]); return; }
        queryLayout(context, PaneService.GESTURE_LAYOUT, null, result);
    }

    static void keyboardLayout(Context context, String editorPackage, Consumer<int[]> result) {
        if (!available()) { result.accept(new int[0]); return; }
        queryLayout(context, PaneService.KEYBOARD_LAYOUT, editorPackage, result);
    }

    private static void queryLayout(Context context, int operation, String editorPackage, Consumer<int[]> result) {
        Shizuku.UserServiceArgs args = serviceArgs(context);
        AtomicBoolean complete = new AtomicBoolean();
        ServiceConnection connection = new ServiceConnection() {
            void finish(int[] layout) {
                if (!complete.compareAndSet(false, true)) return;
                MAIN.post(() -> {
                    try { if (Shizuku.pingBinder()) Shizuku.unbindUserService(args, this, false); }
                    catch (RuntimeException ignored) {}
                    result.accept(layout);
                });
            }
            @Override public void onServiceConnected(ComponentName name, IBinder service) {
                WORKER.execute(() -> {
                    Parcel data = Parcel.obtain(), reply = Parcel.obtain();
                    try {
                        data.writeInterfaceToken(PaneService.DESCRIPTOR);
                        if (operation == PaneService.KEYBOARD_LAYOUT) data.writeString(editorPackage);
                        if (!service.transact(operation, data, reply, 0))
                            throw new IllegalStateException("Unsupported layout query");
                        reply.readException();
                        int[] layout = reply.createIntArray();
                        finish(layout == null ? new int[0] : layout);
                    } catch (Exception unavailable) { finish(new int[0]); }
                    finally { data.recycle(); reply.recycle(); }
                });
            }
            @Override public void onServiceDisconnected(ComponentName name) { finish(new int[0]); }
        };
        try {
            Shizuku.bindUserService(args, connection);
            MAIN.postDelayed(() -> {
                if (!complete.compareAndSet(false, true)) return;
                try { if (Shizuku.pingBinder()) Shizuku.unbindUserService(args, connection, false); }
                catch (RuntimeException ignored) {}
                result.accept(new int[0]);
            }, 6000);
        } catch (RuntimeException unavailable) {
            if (complete.compareAndSet(false, true)) result.accept(new int[0]);
        }
    }

    private PaneClient() {}
}
