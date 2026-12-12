package dev.foldlauncher;

import android.annotation.SuppressLint;
import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Rect;
import android.os.Bundle;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Runs only in a Shizuku shell process. Hidden framework APIs stay behind this boundary. */
public final class PaneTaskController {
    private static final long WINDOW_SETTLE_MS=100;
    private final Class<?> tokenType;
    private final Object activityService, windowController, organizer;
    private List<Task> gestureSplit;
    private int gestureCaller = -1;
    private long gestureObservedSince;
    private Task gestureFullscreen;
    private int fullscreenCaller = -1;
    private long fullscreenObservedSince;
    private Task recentTarget, recentSurvivor;
    private long recentSession;
    private final java.util.Set<Integer> recentCandidates = new java.util.HashSet<>();
    private PaneWindowRegistry paneWindows;

    public synchronized Bundle gestureWindows(int callerUid) throws Exception {
        int[] layout=gestureLayout(callerUid);
        Bundle result=new Bundle();result.putIntArray("layout",layout);
        if(layout.length!=9) {
            if(layout.length==1) retryAfter(result,gestureObservedSince);
            if(layout.length==0) addFullscreenWindows(callerUid,result);
            return result;
        }
        gestureFullscreen=null;
        List<Task> split=appSplit(tasks());
        if(paneWindows==null) paneWindows=new PaneWindowRegistry();
        result.putBoolean("imeVisible",paneWindows.imeVisible());
        for(int side=0;side<2;side++) {
            Task task=split.get(side);int offset=side*4;
            if(task.focused) result.putInt("focusedSide",side);
            if(task.bounds.left!=layout[offset] || task.bounds.top!=layout[offset+1] ||
                    task.bounds.right!=layout[offset+2] || task.bounds.bottom!=layout[offset+3])
                throw new IllegalStateException("The split changed. Wait for the buttons.");
            android.os.IBinder parent=paneWindows.parent(task.component,task.bounds);
            if(parent==null) {result.putIntArray("layout",new int[]{0});result.putInt("retryAfterMs",32);return result;}
            result.putBinder(side==0 ? "leftParent" : "rightParent",parent);
        }
        return result;
    }

    private Task fullscreenApp(List<Task> all) {
        Task app=null;
        for(Task task:all) {
            if(!task.visible || task.display!=0) continue;
            if(task.user!=0 || task.mode!=1) return null; // Floating/split windows need their own controls.
            if(task.focused) {if(app!=null) return null;app=task;}
        }
        if(app==null || app.activityType!=1 || !app.resizable || app.widthDp<600 || app.bounds.isEmpty() ||
                app.component.getPackageName().equals(BuildConfig.APPLICATION_ID) ||
                app.component.getPackageName().equals("com.sec.android.app.launcher")) return null;
        // Android keeps the outgoing task visible during its opening/closing animation.
        // A focused app covering those fullscreen bounds can already own a verified child panel.
        for(Task task:all) if(task.visible && task.display==0 && task.id!=app.id && !app.bounds.contains(task.bounds)) return null;
        return app;
    }

    private void addFullscreenWindows(int callerUid,Bundle result) throws Exception {
        Task app=fullscreenApp(tasks());
        if(app==null) { gestureFullscreen=null;return; }
        if(gestureFullscreen==null || fullscreenCaller!=callerUid || gestureFullscreen.id!=app.id ||
                gestureFullscreen.parent!=app.parent || !gestureFullscreen.component.equals(app.component) ||
                !gestureFullscreen.bounds.equals(app.bounds)) {
            gestureFullscreen=app;fullscreenCaller=callerUid;
            fullscreenObservedSince=android.os.SystemClock.uptimeMillis();
        }
        if(android.os.SystemClock.uptimeMillis()-fullscreenObservedSince<WINDOW_SETTLE_MS) {retryAfter(result,fullscreenObservedSince);return;}
        if(paneWindows==null) paneWindows=new PaneWindowRegistry();
        android.os.IBinder parent=paneWindows.parent(app.component,app.bounds,true);
        if(parent==null) {result.putInt("retryAfterMs",32);return;}
        Rect b=app.bounds;
        result.putIntArray("layout",new int[]{b.left,b.top,b.right,b.bottom,b.left,b.top,b.right,b.bottom,3});
        result.putBoolean("fullscreen",true);result.putInt("task",app.id);
        result.putBoolean("imeVisible",paneWindows.imeVisible());
        result.putBinder("leftParent",parent);result.putBinder("rightParent",parent);
    }

    private static void retryAfter(Bundle result,long observedSince) {
        long remaining=WINDOW_SETTLE_MS-(android.os.SystemClock.uptimeMillis()-observedSince);
        result.putInt("retryAfterMs",(int)Math.max(16,remaining));
    }

    /** The shell owns split creation; both full-screen handles use the same right-side default. */
    @SuppressLint("PrivateApi")
    public synchronized String splitFullscreen(int callerUid,int taskId) throws Exception {
        requireLauncher(callerUid);
        Task app=fullscreenApp(tasks());
        if(app==null || app.id!=taskId || gestureFullscreen==null || gestureFullscreen.id!=taskId ||
                fullscreenCaller!=callerUid || !gestureFullscreen.component.equals(app.component) ||
                android.os.SystemClock.uptimeMillis()-fullscreenObservedSince<WINDOW_SETTLE_MS)
            throw new IllegalStateException("The app changed. Wait for the buttons and try again.");
        requireUnchanged(gestureFullscreen,app);
        Task home=ensureHome(0,callerUid,tasks());
        if(home.focused || home.mode!=1 || home.parent>=0)
            throw new IllegalStateException("The launcher pane is busy. Try again.");
        Task latest=fullscreenApp(tasks());
        if(latest==null || latest.id!=app.id) throw new IllegalStateException("The app changed. Try again.");
        requireUnchanged(app,latest);
        Class<?> transactionType=Class.forName("android.window.WindowContainerTransaction");
        Object foreground=transactionType.getConstructor().newInstance();
        call(foreground,"reorder",new Class<?>[]{tokenType,boolean.class},home.token,true);
        try {
            call(windowController,"applyTransaction",new Class<?>[]{transactionType},foreground);
            long deadline=android.os.SystemClock.uptimeMillis()+2000;
            boolean homeReady=false;
            while(android.os.SystemClock.uptimeMillis()<deadline) {
                Task current=find(tasks(),home.id);
                if(current.visible && current.focused && current.mode==1) { homeReady=true;break; }
                Thread.sleep(40);
            }
            if(!homeReady) throw new IllegalStateException("The launcher could not open. Try again.");
            // Recheck focus immediately before asking Samsung's existing split organizer to move this task.
            if(!find(tasks(),home.id).focused) throw new IllegalStateException("The focused app changed. Try again.");
            runSplitCommand("moveToSideStage",Integer.toString(app.id),"1");
            deadline=android.os.SystemClock.uptimeMillis()+3500;
            List<Task> settled=null;
            while(android.os.SystemClock.uptimeMillis()<deadline) {
                try {
                    List<Task> split=appSplit(tasks());
                    if(split.get(0).id==home.id && split.get(1).id==app.id) { settled=split;break; }
                } catch(IllegalStateException transitioning) { /* Wait for Samsung's split animation. */ }
                Thread.sleep(80);
            }
            if(settled==null)
                throw new IllegalStateException("The phone could not create a left/right split. Try Samsung's split controls.");
            Thread.sleep(500);
            List<Task> after=appSplit(tasks());
            if(after.get(0).id!=home.id || after.get(1).id!=app.id)
                throw new IllegalStateException("The split changed. Try again.");
            gestureFullscreen=null;gestureSplit=after;gestureCaller=callerUid;
            gestureObservedSince=android.os.SystemClock.uptimeMillis()-WINDOW_SETTLE_MS;
            return "App opened on the right. Choose another app on the left.";
        } catch(Exception failure) {
            try { restoreFullscreenApp(app.id,home.id); }
            catch(Exception recovery) { failure.addSuppressed(recovery); }
            throw failure;
        }
    }

    private void restoreFullscreenApp(int appId,int homeId) throws Exception {
        List<Task> current=tasks();Task app=find(current,appId),home=find(current,homeId);
        if(!app.focused && !home.focused) return; // The user may already have switched away.
        long splitCount=current.stream().filter(t->t.visible && t.display==0 && t.mode==6).count();
        if(splitCount==2 && home.visible && app.visible && home.mode==6 && app.mode==6) {
            runSplitCommand("exitSplitScreen",Integer.toString(appId));
        } else if(app.mode==1 && home.mode==1) {
            Class<?> transactionType=Class.forName("android.window.WindowContainerTransaction");
            Object restore=transactionType.getConstructor().newInstance();
            call(restore,"reorder",new Class<?>[]{tokenType,boolean.class},app.token,true);
            call(windowController,"applyTransaction",new Class<?>[]{transactionType},restore);
        }
    }

    private static void runSplitCommand(String... args) throws Exception {
        ArrayList<String> command=new ArrayList<>(List.of("/system/bin/wm","shell","splitscreen"));
        command.addAll(List.of(args));
        Process process=new ProcessBuilder(command).redirectErrorStream(true).start();
        if(!process.waitFor(2,TimeUnit.SECONDS)) { process.destroy();throw new IllegalStateException("Split-screen did not respond."); }
        if(process.exitValue()!=0) throw new IllegalStateException("Split-screen is unavailable on this phone.");
    }

    void closeWindows() { if(paneWindows!=null) { paneWindows.close();paneWindows=null; } }

    /** A short-lived list of personal-profile, resizable recent tasks for one physical pane. */
    @SuppressLint("PrivateApi")
    public synchronized Bundle recentApps(int callerUid, int side) throws Exception {
        requireLauncher(callerUid);
        List<Task> all = tasks(), split = appSplit(all);
        if (side == -1) side = split.get(0).focused ? 0 : split.get(1).focused ? 1 : -1;
        if (side != 0 && side != 1) throw new IllegalStateException("Tap an app half first.");
        Task target = split.get(side), survivor = split.get(1 - side);
        Object slice = call(activityService,"getRecentTasks",new Class<?>[]{int.class,int.class,int.class},80,0,0);
        List<?> recent = (List<?>)call(slice,"getList",new Class<?>[0]);
        ArrayList<Integer> ids = new ArrayList<>();
        ArrayList<String> components = new ArrayList<>();
        recentCandidates.clear();
        for (Object item : recent) {
            int id = (Integer)field(item,"taskId");
            if (id == survivor.id || (Integer)field(item,"userId") != 0 ||
                    !(Boolean)field(item,"supportsMultiWindow")) continue;
            ComponentName component = (ComponentName)field(item,"baseActivity");
            if(component == null) component = ((Intent)field(item,"baseIntent")).getComponent();
            if(component == null || component.getPackageName().equals(BuildConfig.APPLICATION_ID) ||
                    component.getPackageName().equals("com.sec.android.app.launcher")) continue;
            Object config = field(field(item,"configuration"),"windowConfiguration");
            if ((Integer)call(config,"getActivityType",new Class<?>[0]) != 1) continue;
            Task running = null;
            for(Task task : all) if(task.id == id) running = task;
            if(running != null && running.visible && id != target.id) continue;
            if(recentCandidates.add(id)) { ids.add(id); components.add(component.flattenToString()); }
        }
        recentTarget = target; recentSurvivor = survivor; recentSession++;
        Bundle result = new Bundle();
        result.putLong("session",recentSession); result.putInt("side",side);
        result.putInt("target",target.id); result.putInt("survivor",survivor.id);
        result.putIntArray("bounds",new int[]{target.bounds.left,target.bounds.top,target.bounds.right,target.bounds.bottom});
        if(paneWindows==null) paneWindows=new PaneWindowRegistry();
        result.putBinder("parent",paneWindows.parent(target.component,target.bounds));
        result.putIntArray("tasks",ids.stream().mapToInt(Integer::intValue).toArray());
        result.putStringArray("components",components.toArray(new String[0]));
        return result;
    }

    private List<Task> appSplit(List<Task> all) throws Exception {
        List<Task> split = new ArrayList<>();
        for(Task task : all) {
            if(!task.visible || task.display != 0) continue;
            if(task.mode == 5) throw new IllegalStateException("Close the pop-up window first.");
            if(task.mode == 6 && task.user == 0 && task.parent >= 0) split.add(task);
        }
        split.sort((a,b)->Integer.compare(a.bounds.left,b.bounds.left));
        if(split.size()!=2) throw new IllegalStateException("Open two apps side by side first.");
        Task left=split.get(0),right=split.get(1);
        if(left.parent==right.parent || left.bounds.right>right.bounds.left ||
                left.bounds.top!=right.bounds.top || left.bounds.bottom!=right.bounds.bottom ||
                stage(left.parent).rootId!=stage(right.parent).rootId)
            throw new IllegalStateException("Recent apps need a left/right split.");
        return split;
    }

    public synchronized boolean recentValid(int callerUid,long session) throws Exception {
        requireLauncher(callerUid);
        if(session!=recentSession || recentTarget==null) return false;
        try {
            List<Task> all=tasks(); appSplit(all);
            requireUnchanged(recentTarget,find(all,recentTarget.id));
            requireUnchanged(recentSurvivor,find(all,recentSurvivor.id));
            return true;
        } catch(IllegalStateException changed) { return false; }
    }

    void checkLauncher(int callerUid) throws Exception { requireLauncher(callerUid); }

    @SuppressLint("PrivateApi")
    public synchronized String selectRecent(int callerUid,long session,int id) throws Exception {
        if(!recentValid(callerUid,session) || !recentCandidates.contains(id))
            throw new IllegalStateException("The split changed. Hold the button again.");
        if(id==recentTarget.id) return "";
        List<Task> before=tasks();
        Task candidate=null;
        for(Task task : before) if(task.id==id) candidate=task;
        if(candidate!=null && candidate.visible) throw new IllegalStateException("That app is already visible.");
        Stage targetStage=stage(recentTarget.parent);
        Class<?> transactionType=Class.forName("android.window.WindowContainerTransaction");
        Object transaction=transactionType.getConstructor().newInstance();
        if(candidate!=null) {
            call(transaction,"setWindowingMode",new Class<?>[]{tokenType,int.class},candidate.token,0);
            call(transaction,"setBounds",new Class<?>[]{tokenType,Rect.class},candidate.token,null);
            call(transaction,"reparent",new Class<?>[]{tokenType,tokenType,boolean.class},candidate.token,targetStage.token,true);
            call(transaction,"reparent",new Class<?>[]{tokenType,tokenType,boolean.class},recentTarget.token,null,false);
        } else {
            ActivityOptions options=ActivityOptions.makeBasic().setLaunchDisplayId(0);
            call(options,"setLaunchRootTask",new Class<?>[]{tokenType},targetStage.token);
            call(transaction,"startTask",new Class<?>[]{int.class,Bundle.class},id,options.toBundle());
        }
        // Reject stale geometry after resolving stage/task tokens.
        if(!recentValid(callerUid,session)) throw new IllegalStateException("The split changed. Hold the button again.");
        call(windowController,"applyTransaction",new Class<?>[]{transactionType},transaction);
        long deadline=android.os.SystemClock.uptimeMillis()+2500;
        while(android.os.SystemClock.uptimeMillis()<deadline) {
            List<Task> after=tasks();
            requireUnchanged(recentSurvivor,find(after,recentSurvivor.id));
            Task selected=null;
            for(Task task : after) if(task.id==id) selected=task;
            if(selected!=null && selected.visible && selected.mode==6 && selected.bounds.equals(recentTarget.bounds)) {
                if(candidate==null) {
                    Object cleanup=transactionType.getConstructor().newInstance();
                    call(cleanup,"reparent",new Class<?>[]{tokenType,tokenType,boolean.class},recentTarget.token,null,false);
                    call(windowController,"applyTransaction",new Class<?>[]{transactionType},cleanup);
                }
                recentTarget=null;
                return "";
            }
            Thread.sleep(80);
        }
        throw new IllegalStateException("That app could not open in this half.");
    }

    @SuppressLint({"BlockedPrivateApi", "PrivateApi"}) // Shizuku's shell process has no non-SDK restrictions.
    public PaneTaskController() throws Exception {
        if (android.os.Process.myUid() != 2000 && android.os.Process.myUid() != 0)
            throw new SecurityException("Pane task control must run in the Shizuku shell process.");
        tokenType = Class.forName("android.window.WindowContainerToken");
        activityService = Class.forName("android.app.ActivityTaskManager")
                .getDeclaredMethod("getService").invoke(null);
        Method getter = Class.forName("android.window.WindowOrganizer")
                .getDeclaredMethod("getWindowOrganizerController");
        getter.setAccessible(true);
        windowController = getter.invoke(null);
        organizer = call(windowController, "getTaskOrganizerController", new Class<?>[0]);
    }

    public synchronized String minimise(int side, int homeId, int callerUid) throws Exception {
        return minimise(side, homeId, callerUid, false);
    }

    @SuppressLint("PrivateApi") // The same shell-only boundary as the constructor.
    public synchronized String minimise(int side, int homeId, int callerUid, boolean gesture) throws Exception {
        if (side != 0 && side != 1) throw new IllegalArgumentException("Unknown pane");
        requireLauncher(callerUid);
        if (!gesture) {
            // Tiles need time for Quick Settings/Samsung's entry transition to settle.
            Process collapse = new ProcessBuilder("/system/bin/cmd", "statusbar", "collapse").start();
            if (!collapse.waitFor(2, TimeUnit.SECONDS)) collapse.destroy();
            Thread.sleep(1500);
        }
        List<Task> before = tasks();
        List<Task> split = new ArrayList<>();
        for (Task task : before) {
            if (task.mode == 6 && task.visible && task.parent >= 0 && task.user == 0 && task.display == 0)
                split.add(task);
        }
        if (split.size() != 2) throw new IllegalStateException("Open two apps side by side first.");
        split.sort((a, b) -> Integer.compare(a.bounds.left, b.bounds.left));
        Task left = split.get(0), right = split.get(1);
        if (left.parent == right.parent || left.bounds.right > right.bounds.left ||
                left.bounds.top != right.bounds.top || left.bounds.bottom != right.bounds.bottom) {
            throw new IllegalStateException("These controls need a left/right split on the unfolded screen.");
        }
        Task target = split.get(side), survivor = split.get(1 - side);
        if (gesture) {
            if (gestureSplit == null || gestureCaller != callerUid ||
                    android.os.SystemClock.uptimeMillis() - gestureObservedSince < WINDOW_SETTLE_MS)
                throw new IllegalStateException("Let the split settle and wait for the swipe handles.");
            for (int i = 0; i < 2; i++) {
                if (gestureSplit.get(i).id != split.get(i).id)
                    throw new IllegalStateException("The split changed. Wait for the swipe handles and retry.");
                requireUnchanged(gestureSplit.get(i), split.get(i));
            }
        }
        Task home = ensureHome(side, callerUid, before);
        if (target.id == home.id) return (side == 0 ? "Left" : "Right") + " already shows home.";
        if (home.visible) throw new IllegalStateException("This home pane is already visible in another window.");
        Stage targetStage = stage(target.parent), otherStage = stage(survivor.parent);
        if (targetStage.rootId != otherStage.rootId)
            throw new IllegalStateException("The apps are not in the same split.");
        // Recheck after resolving tokens, before touching any task.
        List<Task> latest = tasks();
        requireUnchanged(target, find(latest, target.id));
        requireUnchanged(survivor, find(latest, survivor.id));
        Class<?> transactionType = Class.forName("android.window.WindowContainerTransaction");
        Object transaction = transactionType.getConstructor().newInstance();
        call(transaction, "setWindowingMode", new Class<?>[]{tokenType, int.class}, home.token, 0);
        call(transaction, "setBounds", new Class<?>[]{tokenType, Rect.class}, home.token, null);
        call(transaction, "reparent", new Class<?>[]{tokenType, tokenType, boolean.class}, home.token, targetStage.token, true);
        call(transaction, "reparent", new Class<?>[]{tokenType, tokenType, boolean.class}, target.token, null, false);
        call(windowController, "applyTransaction", new Class<?>[]{transactionType}, transaction);
        // A momentary appearance is not success; check the settled task layout.
        Thread.sleep(1000);
        List<Task> after = tasks();
        Task replacement = find(after, home.id), other = find(after, survivor.id), minimised = find(after, target.id);
        requireUnchanged(survivor, other);
        if (!replacement.visible || replacement.mode != 6 ||
                !replacement.bounds.equals(target.bounds) || minimised.visible) {
            throw new IllegalStateException("The phone did not keep both panes open. Restore the app from Recents.");
        }
        // These stages are already settled and verified, so keep the surviving handle ready.
        gestureSplit = side == 0 ? List.of(replacement, other) : List.of(other, replacement);
        gestureCaller = callerUid;
        gestureObservedSince = android.os.SystemClock.uptimeMillis() - WINDOW_SETTLE_MS;
        return (side == 0 ? "Left" : "Right") + " app minimised. The other pane stayed open.";
    }

    /** Geometry only: no app names, activity contents, or touch monitoring leave this process. */
    public synchronized int[] gestureLayout(int callerUid) throws Exception {
        try {
            int[] layout = inspectGestureLayout(callerUid);
            if (layout.length == 0) { gestureSplit = null; gestureCaller = -1; }
            return layout;
        } catch (Exception unavailable) {
            gestureSplit = null;
            gestureCaller = -1;
            throw unavailable;
        }
    }

    private int[] inspectGestureLayout(int callerUid) throws Exception {
        requireLauncher(callerUid);
        List<Task> all = tasks(), split = new ArrayList<>();
        for (Task task : all) {
            if (task.display != 0 || task.user != 0 || !task.visible) continue;
            if (task.mode == 5) return new int[0]; // Leave floating-window interactions alone.
            if (task.mode == 6 && task.parent >= 0) split.add(task);
        }
        if (split.size() != 2) return new int[0];
        split.sort((a, b) -> Integer.compare(a.bounds.left, b.bounds.left));
        Task left = split.get(0), right = split.get(1);
        if (left.parent == right.parent || left.bounds.right > right.bounds.left ||
                left.bounds.top != right.bounds.top || left.bounds.bottom != right.bounds.bottom ||
                stage(left.parent).rootId != stage(right.parent).rootId) return new int[0];
        ensureHome(0, callerUid, all);
        ensureHome(1, callerUid, tasks());
        List<Task> prepared = tasks();
        requireUnchanged(left, find(prepared, left.id));
        requireUnchanged(right, find(prepared, right.id));
        if (left.focused != find(prepared, left.id).focused || right.focused != find(prepared, right.id).focused)
            throw new IllegalStateException("Pane preparation changed focus.");
        boolean unchanged = gestureSplit != null && gestureCaller == callerUid;
        if (unchanged) {
            for (int i = 0; i < 2; i++) {
                Task previous = gestureSplit.get(i), current = split.get(i);
                if (previous.id != current.id || previous.parent != current.parent ||
                        previous.mode != current.mode || !previous.component.equals(current.component) ||
                        !previous.bounds.equals(current.bounds)) unchanged = false;
            }
        }
        if (!unchanged) {
            gestureSplit = split;
            gestureCaller = callerUid;
            gestureObservedSince = android.os.SystemClock.uptimeMillis();
        }
        // Observe stability before exposing a handle, rather than sleeping after its swipe.
        if (android.os.SystemClock.uptimeMillis() - gestureObservedSince < WINDOW_SETTLE_MS)
            return new int[]{0};
        int enabled = 0;
        for (int side = 0; side < 2; side++) {
            Task task = split.get(side);
            String home = side == 0 ? "dev.foldlauncher.LeftPaneActivity" : "dev.foldlauncher.RightPaneActivity";
            if (!(task.uid == callerUid && task.component.getClassName().equals(home))) enabled |= 1 << side;
        }
        return new int[]{left.bounds.left, left.bounds.top, left.bounds.right, left.bounds.bottom,
                right.bounds.left, right.bounds.top, right.bounds.right, right.bounds.bottom, enabled};
    }

    /** Read-only geometry of the focused editor's pane; never returns another app's metadata. */
    @SuppressLint("PrivateApi")
    public synchronized int[] keyboardLayout(int callerUid, String editorPackage) throws Exception {
        requireLauncher(callerUid);
        if (editorPackage == null || editorPackage.length() > 255) return new int[0];
        List<Task> all = tasks(), split = new ArrayList<>();
        Task focused = null;
        for (Task task : all) {
            if (task.display != 0 || task.user != 0 || !task.visible) continue;
            if (task.focused) {
                if (focused != null) return new int[0];
                focused = task;
            }
            if (task.mode == 5) return new int[0];
            if (task.mode == 6 && task.parent >= 0) split.add(task);
        }
        if (focused == null || focused.mode != 6 || split.size() != 2 ||
                !focused.component.getPackageName().equals(editorPackage)) return new int[0];
        split.sort((a, b) -> Integer.compare(a.bounds.left, b.bounds.left));
        Task left = split.get(0), right = split.get(1);
        if (left.parent == right.parent || left.bounds.right > right.bounds.left ||
                left.bounds.top != right.bounds.top || left.bounds.bottom != right.bounds.bottom ||
                focused.bounds.isEmpty()) return new int[0];
        return new int[]{focused.bounds.left, focused.bounds.top, focused.bounds.right,
                focused.bounds.bottom, focused.id == left.id ? 0 : 1};
    }

    @SuppressLint("PrivateApi")
    private void requireLauncher(int callerUid) throws Exception {
        Object packages = Class.forName("android.app.AppGlobals").getMethod("getPackageManager").invoke(null);
        int launcherUid = (Integer) call(packages, "getPackageUid",
                new Class<?>[]{String.class, long.class, int.class}, BuildConfig.APPLICATION_ID, 0L, 0);
        if (launcherUid != callerUid) throw new SecurityException("Only Fold Launcher may control panes.");
    }

    private Task ownedHome(int side, int callerUid, List<Task> all) {
        String component = side == 0 ? "dev.foldlauncher.LeftPaneActivity" : "dev.foldlauncher.RightPaneActivity";
        for (Task task : all) {
            if (task.uid == callerUid && task.user == 0 && task.display == 0 && task.running &&
                    task.component.getPackageName().equals(BuildConfig.APPLICATION_ID) && task.component.getClassName().equals(component)) return task;
        }
        return null;
    }

    /** Create only our missing regular tasks, behind the current apps and outside their split stages. */
    @SuppressLint("PrivateApi")
    private Task ensureHome(int side, int callerUid, List<Task> all) throws Exception {
        Task existing = ownedHome(side, callerUid, all);
        if (existing != null) return existing;
        ActivityOptions options = ActivityOptions.makeBasic().setLaunchDisplayId(0);
        call(options, "setLaunchWindowingMode", new Class<?>[]{int.class}, 1);
        call(options, "setAvoidMoveToFront", new Class<?>[0]);
        String component = side == 0 ? "dev.foldlauncher.LeftPaneActivity" : "dev.foldlauncher.RightPaneActivity";
        Intent intent = new Intent().setComponent(new ComponentName(BuildConfig.APPLICATION_ID, component))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
        int result = (Integer) call(activityService, "startActivityAsUser", new Class<?>[]{
                Class.forName("android.app.IApplicationThread"), String.class, String.class, Intent.class, String.class,
                android.os.IBinder.class, String.class, int.class, int.class,
                Class.forName("android.app.ProfilerInfo"), android.os.Bundle.class, int.class},
                null, "com.android.shell", null, intent, null, null, null, -1, 0, null, options.toBundle(), 0);
        if (result < 0) throw new IllegalStateException("Could not create a home pane.");
        long deadline = android.os.SystemClock.uptimeMillis() + 2000;
        do {
            Task home = ownedHome(side, callerUid, tasks());
            if (home != null) {
                if (home.visible || home.mode != 1 || home.parent >= 0)
                    throw new IllegalStateException("The phone did not create a background home pane.");
                return home;
            }
            Thread.sleep(40);
        } while (android.os.SystemClock.uptimeMillis() < deadline);
        throw new IllegalStateException("The home pane did not become ready. Try again.");
    }

    private static void requireUnchanged(Task before, Task after) {
        if (!after.visible || after.mode != before.mode || after.parent != before.parent ||
                !after.bounds.equals(before.bounds))
            throw new IllegalStateException("The split changed. Let the window animation finish and try again.");
    }

    private List<Task> tasks() throws Exception {
        List<?> raw = (List<?>) call(activityService, "getTasks",
                new Class<?>[]{int.class, boolean.class, boolean.class, int.class}, 100, false, false, 0);
        List<Task> tasks = new ArrayList<>();
        for (Object item : raw) {
            if ((Integer) field(item, "userId") == 0 && field(item, "topActivity") != null)
                tasks.add(new Task(item));
        }
        return tasks;
    }

    private static Task find(List<Task> tasks, int id) {
        for (Task task : tasks) if (task.id == id) return task;
        throw new IllegalStateException("The split changed. Wait for the buttons and try again.");
    }

    private Stage stage(int id) throws Exception {
        List<?> roots = (List<?>) call(organizer, "getRootTasks", new Class<?>[]{int.class, int[].class}, 0, null);
        for (Object root : roots) {
            List<?> children;
            try {
                children = (List<?>) call(organizer, "getChildTasks", new Class<?>[]{tokenType, int[].class}, field(root, "token"), null);
            } catch (IllegalArgumentException notOrganized) { continue; }
            if (children == null) continue;
            for (Object child : children)
                if ((Integer) field(child, "taskId") == id)
                    return new Stage((Integer) field(root, "taskId"), field(child, "token"));
        }
        throw new IllegalStateException("The split stage is no longer available.");
    }

    private static Object field(Object object, String name) throws Exception {
        Field field = object.getClass().getField(name);
        field.setAccessible(true);
        return field.get(object);
    }

    private static Object call(Object owner, String name, Class<?>[] types, Object... args) throws Exception {
        Method method = owner.getClass().getMethod(name, types);
        method.setAccessible(true);
        try { return method.invoke(owner, args); }
        catch (InvocationTargetException error) {
            if (error.getCause() instanceof Exception cause) throw cause;
            throw error;
        }
    }

    private static final class Stage {
        final int rootId;
        final Object token;
        Stage(int rootId, Object token) { this.rootId = rootId; this.token = token; }
    }

    private static final class Task {
        final int id, parent, mode, user, display, uid, activityType, widthDp;
        final boolean visible, focused, running, resizable;
        final ComponentName component;
        final Rect bounds;
        final Object token;
        Task(Object value) throws Exception {
            id = (Integer) field(value, "taskId");
            parent = (Integer) field(value, "parentTaskId");
            user = (Integer) field(value, "userId");
            display = (Integer) field(value, "displayId");
            visible = (Boolean) field(value, "isVisible");
            focused = (Boolean) field(value, "isFocused");
            running = (Boolean) field(value, "isRunning");
            resizable = (Boolean) field(value,"supportsMultiWindow");
            component = (ComponentName) field(value, "topActivity");
            token = field(value, "token");
            ActivityInfo info = (ActivityInfo) field(value, "topActivityInfo");
            uid = info == null ? -1 : info.applicationInfo.uid;
            Object window = field(field(value, "configuration"), "windowConfiguration");
            widthDp=((android.content.res.Configuration)field(value,"configuration")).screenWidthDp;
            activityType=(Integer)call(window,"getActivityType",new Class<?>[0]);
            mode = (Integer) call(window, "getWindowingMode", new Class<?>[0]);
            bounds = new Rect((Rect) call(window, "getBounds", new Class<?>[0]));
        }
    }
}
