package dev.foldlauncher;

import android.annotation.SuppressLint;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.Toast;

/** Scoped pane buttons and a picker; no display-wide input monitoring. */
public final class PaneGestureService extends Service {
    static final String ENABLED = "swipeHandles";
    private static final String STOP = "dev.foldlauncher.STOP_SWIPE_HANDLES";
    private static final String CHANNEL = "pane-gestures";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Handle[] handles = new Handle[2];
    private WindowManager windows;
    private boolean destroyed, minimising;
    private boolean querying,refreshPending;
    private int windowSignals;
    private PaneRecentsView recentView;
    private WindowManager recentOwner;
    private long recentSession, recentRequest;
    private boolean loadingRecents, selectingRecent;
    private PaneClient.RecentsGateConnection recentGate;
    private long nextGateAttempt;
    private String status;
    private boolean keyboardVisible;
    private int focusedSide = -1;
    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if(Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {closeRecents();hideHandles();}
            else refreshWindows();
        }
    };
    private final Runnable poll = this::poll;
    private final Runnable keyboardChanged = this::refreshWindows;

    static boolean enabled(Context context) {
        return context.getSharedPreferences("paneControls", MODE_PRIVATE).getBoolean(ENABLED, splitScreenDevice(context));
    }

    /**
     * Foldables and tablets, where side-by-side apps are an everyday thing: something with a hinge, or a screen
     * at least 600 dp on its short side. Ordinary phones get none of the split-screen extras unless asked for.
     */
    static boolean splitScreenDevice(Context context) {
        try {
            android.hardware.SensorManager sensors = context.getSystemService(android.hardware.SensorManager.class);
            if (sensors != null && sensors.getDefaultSensor(android.hardware.Sensor.TYPE_HINGE_ANGLE) != null) return true;
        } catch (RuntimeException ignored) { }
        return context.getResources().getConfiguration().smallestScreenWidthDp >= 600;
    }

    /** Accessibility overlays replace "Display over other apps" when pane access runs without Shizuku. */
    static boolean canShow(Context context) {
        return Settings.canDrawOverlays(context) || PaneAccessibilityService.connected();
    }

    static void resumeIfEnabled(Context context) {
        if (enabled(context) && canShow(context)) {
            try { context.startForegroundService(new Intent(context, PaneGestureService.class)); }
            catch (IllegalStateException | SecurityException unavailable) { /* Retry from the next visible launcher visit. */ }
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        windows = getSystemService(WindowManager.class);
        KeyboardGeometry.addListener(keyboardChanged);
        PaneAccessibilityService.setWindowsListener(this::refreshWindows);
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Split-screen minimise bars",
                NotificationManager.IMPORTANCE_LOW));
        startForeground(14, notification("Checking pane controls"));
        IntentFilter screenEvents=new IntentFilter(Intent.ACTION_SCREEN_OFF);
        screenEvents.addAction(Intent.ACTION_SCREEN_ON);screenEvents.addAction(Intent.ACTION_USER_PRESENT);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenOff,screenEvents,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(screenOff,screenEvents);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) {
            getSharedPreferences("paneControls", MODE_PRIVATE).edit().putBoolean(ENABLED, false).apply();
        }
        if (!enabled(this) || !canShow(this)) { stopSelf(); return START_NOT_STICKY; }
        refreshWindows();
        return START_STICKY;
    }

    private Notification notification(String message) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, LauncherActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, PaneGestureService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_home_left).setContentTitle("Split-screen minimise buttons")
                .setContentText(message).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null, "Turn off", stop).build()).build();
    }

    private void status(String message) {
        if (message.equals(status)) return;
        status = message;
        startForeground(14, notification(message));
    }

    private void poll() {
        if (destroyed) return;
        if(querying) {refreshPending=true;return;}
        if (!enabled(this) || !canShow(this)) { hideHandles(); stopSelf(); return; }
        if (!PaneClient.available()) {
            if(recentGate!=null) { recentGate.close();recentGate=null; }
            if (PaneAccessibilityService.connected()) { pollAccessibility(); return; }
            closeRecents();
            hideHandles();status("Turn on Fold pane controls in Accessibility, or start Shizuku");
            main.postDelayed(poll, 1500);
            return;
        }
        if((recentGate==null || recentGate.failed()) && android.os.SystemClock.uptimeMillis()>=nextGateAttempt) {
            if(recentGate!=null) recentGate.close();
            recentGate=new PaneClient.RecentsGateConnection(this,()->openRecents(-1),this::refreshWindows);
            nextGateAttempt=android.os.SystemClock.uptimeMillis()+6000;
        }
        if (minimising || getSystemService(KeyguardManager.class).isKeyguardLocked() ||
                !getSystemService(PowerManager.class).isInteractive()) {
            closeRecents();
            hideHandles();
            main.postDelayed(poll, 750);
            return;
        }
        if(recentView!=null) {
            if(selectingRecent) { main.postDelayed(poll,250);return; }
            long session=recentSession;
            PaneClient.recentValid(this,session,response->{
                if(destroyed) return;
                if(recentView!=null && recentSession==session && !response.getBoolean("valid")) closeRecents();
                main.removeCallbacks(poll);main.postDelayed(poll,750);
            });
            return;
        }
        querying=true;
        java.util.function.Consumer<android.os.Bundle> accept=snapshot -> {
            querying=false;
            if (destroyed) return;
            windowSignals=snapshot.getInt("windowSignals",windowSignals);
            if(refreshPending) {refreshPending=false;hideHandles();refreshWindows();return;}
            int[] observed=snapshot.getIntArray("layout");int[] layout=observed==null ? new int[0] : observed;
            if (minimising || recentView!=null || loadingRecents || getSystemService(KeyguardManager.class).isKeyguardLocked() ||
                    !getSystemService(PowerManager.class).isInteractive()) hideHandles();
            else {
                showLayout(layout,snapshot);
                status(snapshot.getBoolean("fullscreen") ? "Double tap either button to open app on the right beside home" :
                        layout.length == 9 && layout[8] != 0 ? "Double tap to minimise · hold for recent apps"
                        : "Ready · buttons appear over unfolded apps and side-by-side splits");
            }
            main.removeCallbacks(poll);
            main.postDelayed(poll,snapshot.containsKey("retryAfterMs") ? Math.max(16,Math.min(100,snapshot.getInt("retryAfterMs"))) : 750);
        };
        if(recentGate==null || !recentGate.gestureWindows(accept)) PaneClient.gestureWindows(this,accept);
    }

    /** Without Shizuku: window bounds come from the accessibility service, which also signals window changes. */
    private void pollAccessibility() {
        main.removeCallbacks(poll);
        if (minimising || getSystemService(KeyguardManager.class).isKeyguardLocked() ||
                !getSystemService(PowerManager.class).isInteractive()) {
            closeRecents();hideHandles();main.postDelayed(poll, 750);return;
        }
        android.os.Bundle snapshot=PaneAccessibilityService.snapshot();
        if(recentView!=null) {
            // Keep the picker while its split stays; close it when the layout changes underneath.
            int[] split=snapshot.getIntArray("layout");
            if(split!=null && (split.length!=9 || snapshot.getBoolean("fullscreen"))) closeRecents();
            else hideHandles();
            main.postDelayed(poll,750);return;
        }
        int[] observed=snapshot.getIntArray("layout");int[] layout=observed==null ? new int[0] : observed;
        showLayout(layout,snapshot);
        status(snapshot.getBoolean("fullscreen") ? "Double tap either button to open app on the right beside home" :
                layout.length == 9 && layout[8] != 0 ? "Double tap to minimise · no Shizuku needed"
                : "Ready · buttons appear over unfolded apps and side-by-side splits");
        main.postDelayed(poll,snapshot.containsKey("retryAfterMs") ? Math.max(16,snapshot.getInt("retryAfterMs")) : 1000);
    }

    private void refreshWindows() {
        if(destroyed) return;
        if(querying) {refreshPending=true;return;}
        main.removeCallbacks(poll);main.post(poll);
    }

    @SuppressLint("RtlHardcoded") // Coordinates come from physical screen bounds, independent of text direction.
    private void showLayout(int[] layout,android.os.Bundle snapshot) {
        if (layout.length != 9) { hideHandles(); return; }
        boolean fullscreen=snapshot.getBoolean("fullscreen");int task=snapshot.getInt("task",-1);
        android.view.WindowMetrics metrics = windows.getCurrentWindowMetrics();
        // A child panel can report zero IME insets. Our IME publishes immediately; the shell
        // also observes the system IME window, including keyboards from other packages.
        keyboardVisible = KeyboardGeometry.visible() || snapshot.getBoolean("imeVisible") ||
                metrics.getWindowInsets().isVisible(android.view.WindowInsets.Type.ime());
        focusedSide = snapshot.getInt("focusedSide", -1);
        int navigation=metrics.getWindowInsets().getInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars()).bottom;
        int visibleBottom = metrics.getBounds().bottom - navigation;
        for (int side = 0; side < 2; side++) {
            if ((layout[8] & (1 << side)) == 0 || keyboardVisible && (fullscreen || side == focusedSide)) {
                hide(side); continue;
            }
            int offset = side * 4;
            int paneWidth = layout[offset + 2] - layout[offset];
            int width = Math.min(dp(112), paneWidth - dp(32)), height = dp(28);
            if (width <= 0 || layout[offset + 3] - layout[offset + 1] < dp(120)) { hide(side); continue; }
            int x = layout[offset] + (fullscreen ? paneWidth*(side==0 ? 1 : 3)/4-width/2 : (paneWidth-width)/2);
            int bottom = Math.min(layout[offset + 3], visibleBottom);
            if (bottom - layout[offset + 1] < dp(120)) { hide(side); continue; }
            int y = bottom - height - dp(12);
            IBinder parent=snapshot.getBinder(side==0 ? "leftParent" : "rightParent");
            WindowManager accessibility=parent==null && !PaneClient.available() ? PaneAccessibilityService.windowManager() : null;
            WindowManager owner=accessibility!=null ? accessibility : windows;
            if (handles[side] != null) {
                WindowManager.LayoutParams current = (WindowManager.LayoutParams) handles[side].getLayoutParams();
                int localX=parent==null ? x : x-layout[offset],localY=parent==null ? y : y-layout[offset+1];
                if (current.x == localX && current.y == localY && current.width == width && current.height == height &&
                        // The accessibility window manager fills in its own token, so only panel tokens are compared.
                        (accessibility!=null || java.util.Objects.equals(current.token,parent)) &&
                        handles[side].owner==owner && handles[side].fullscreen==fullscreen &&
                        handles[side].task==task) continue;
                hide(side);
            }
            Handle handle = new Handle(side,fullscreen,task,owner);
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(width, height,
                    accessibility!=null ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY :
                    parent==null ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL |
                            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.LEFT;
            params.token=parent;
            params.x = parent==null ? x : x-layout[offset];
            params.y = parent==null ? y : y-layout[offset+1];
            params.setFitInsetsTypes(0);
            params.setTitle(side == 0 ? "Fold minimise left" : "Fold minimise right");
            try { owner.addView(handle, params); handles[side] = handle; }
            catch (WindowManager.BadTokenException | WindowManager.InvalidDisplayException changed) {
                hideHandles();return; // A pane's activity window can disappear between query and add; retry the next poll.
            }
            catch (RuntimeException unavailable) { hideHandles(); stopSelf(); return; }
        }
    }

    private void minimise(int side) {
        if (minimising || destroyed || getSystemService(KeyguardManager.class).isKeyguardLocked()) return;
        minimising = true;
        hideHandles();
        if (PaneClient.available()) PaneClient.minimiseGesture(this, side, paneDone());
        else PaneAccessibilityService.minimise(side, paneDone());
    }

    private java.util.function.Consumer<String> paneDone() {
        return message -> {
            minimising = false;
            if (destroyed) return;
            if (!message.isEmpty()) Toast.makeText(this, message, Toast.LENGTH_LONG).show();
            main.removeCallbacks(poll);
            main.post(poll);
        };
    }

    private void splitFullscreen(int task) {
        if(minimising || destroyed || getSystemService(KeyguardManager.class).isKeyguardLocked()) return;
        minimising=true;hideHandles();
        if(PaneClient.available()) PaneClient.splitFullscreen(this,task,paneDone());
        else PaneAccessibilityService.splitFullscreen(paneDone());
    }

    @SuppressLint("RtlHardcoded")
    private void openRecents(int side) {
        if(destroyed || minimising || loadingRecents || selectingRecent ||
                getSystemService(KeyguardManager.class).isKeyguardLocked()) return;
        if(recentView!=null) { closeRecents();return; }
        if(!PaneClient.available()) {
            android.os.Bundle snapshot=PaneAccessibilityService.recentApps(side);
            String error=snapshot.getString("error","");
            if(!error.isEmpty()) { Toast.makeText(this,error,Toast.LENGTH_LONG).show();return; }
            showRecents(snapshot,index->{
                android.content.ComponentName app=android.content.ComponentName.unflattenFromString(snapshot.getStringArray("components")[index]);
                closeRecents();
                if(app==null || minimising) return;
                minimising=true;hideHandles();
                // Let the picker leave the screen before the transition still is captured.
                main.postDelayed(()->PaneAccessibilityService.replaceWith(snapshot.getInt("side"),app,paneDone()),48);
            });
            return;
        }
        loadingRecents=true;long request=++recentRequest;
        PaneClient.recentApps(this,side,snapshot->{
            if(destroyed || request!=recentRequest) return;
            loadingRecents=false;
            String error=snapshot.getString("error","");int[] bounds=snapshot.getIntArray("bounds");
            if(!error.isEmpty() || bounds==null || bounds.length!=4) {
                Toast.makeText(this,error.isEmpty() ? "Recent apps are unavailable. Try again." : error,Toast.LENGTH_LONG).show();return;
            }
            if(getSystemService(KeyguardManager.class).isKeyguardLocked() || !getSystemService(PowerManager.class).isInteractive()) return;
            recentSession=snapshot.getLong("session");
            showRecents(snapshot,task->{
                if(selectingRecent) return;
                selectingRecent=true;long session=recentSession;
                PaneClient.selectRecent(this,session,task,response->{
                    selectingRecent=false;
                    if(destroyed || recentSession!=session) return;
                    String message=response.getString("error","");closeRecents();
                    if(!message.isEmpty()) Toast.makeText(this,message,Toast.LENGTH_LONG).show();
                });
            });
        });
    }

    @SuppressLint("RtlHardcoded")
    private void showRecents(android.os.Bundle snapshot,java.util.function.IntConsumer select) {
        int[] bounds=snapshot.getIntArray("bounds");
        hideHandles();
        recentView=new PaneRecentsView(this,snapshot,this::closeRecents,select);
        IBinder parent=snapshot.getBinder("parent");
        WindowManager accessibility=parent==null && !PaneClient.available() ? PaneAccessibilityService.windowManager() : null;
        recentOwner=accessibility!=null ? accessibility : windows;
        WindowManager.LayoutParams params=new WindowManager.LayoutParams(bounds[2]-bounds[0],bounds[3]-bounds[1],
                accessibility!=null ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY :
                parent==null ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.token=parent;params.gravity=Gravity.TOP | Gravity.LEFT;
        params.x=parent==null ? bounds[0] : 0;params.y=parent==null ? bounds[1] : 0;params.setFitInsetsTypes(0);
        params.softInputMode=WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN;
        params.setTitle(snapshot.getInt("side")==0 ? "Fold recents left" : "Fold recents right");
        try { recentOwner.addView(recentView,params);recentView.requestFocus(); }
        catch(RuntimeException unavailable) { closeRecents(); }
    }

    private void closeRecents() {
        boolean wasOpen=recentView!=null || loadingRecents;
        recentRequest++;loadingRecents=false;
        PaneRecentsView view=recentView;recentView=null;
        if(view!=null) {
            try { (recentOwner!=null ? recentOwner : windows).removeView(view); }
            catch(IllegalArgumentException removed) { /* Display or overlay permission changed. */ }
        }
        if(wasOpen) {
            main.removeCallbacks(poll);
            if(!destroyed) main.post(poll);
        }
    }

    private void hide(int side) {
        Handle handle = handles[side];
        handles[side] = null;
        if (handle != null) {
            try { handle.owner.removeView(handle); }
            catch (IllegalArgumentException alreadyRemoved) { /* Permission/display may have changed. */ }
        }
    }

    private void hideHandles() { hide(0); hide(1); }
    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        closeRecents();
        hideHandles();
        refreshWindows();
    }

    @Override public void onDestroy() {
        destroyed = true;
        KeyboardGeometry.removeListener(keyboardChanged);
        PaneAccessibilityService.setWindowsListener(null);
        if(recentGate!=null) { recentGate.close();recentGate=null; }
        main.removeCallbacksAndMessages(null);
        closeRecents();
        hideHandles();
        unregisterReceiver(screenOff);
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override protected void dump(java.io.FileDescriptor fd,java.io.PrintWriter writer,String[] args) {
        writer.println("Pane controls: loading="+loadingRecents+" selecting="+selectingRecent+" picker="+(recentView!=null)+
                " polling="+main.hasCallbacks(poll)+" querying="+querying+" pending="+refreshPending+
                " windowSignals="+windowSignals+" windowUpdates="+(recentGate==null ? 0 : recentGate.windowUpdates())+
                " keyboardVisible="+keyboardVisible+" focusedSide="+focusedSide+" status="+status);
        for(int side=0;side<2;side++) writer.println("Handle "+side+": "+(handles[side]==null ? "absent" :
                "windowVisibility="+handles[side].getWindowVisibility()+" shown="+handles[side].isShown()));
    }

    private final class Handle extends View {
        private final int side;
        private final boolean fullscreen;
        private final int task;
        final WindowManager owner;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final DoubleTapMinimise taps;
        private float downX,downY;
        private boolean holding;
        private final Runnable hold=this::fireHold;

        Handle(int side,boolean fullscreen,int task,WindowManager owner) {
            super(PaneGestureService.this);
            this.side = side;
            this.fullscreen=fullscreen;this.task=task;this.owner=owner;
            ViewConfiguration config=ViewConfiguration.get(getContext());
            taps=new DoubleTapMinimise(config.getScaledTouchSlop(),config.getScaledDoubleTapSlop(),
                    ViewConfiguration.getDoubleTapTimeout(),ViewConfiguration.getLongPressTimeout());
            setContentDescription(fullscreen ? "Double tap to open app on right beside launcher" :
                    "Double tap to minimise " + (side == 0 ? "left" : "right") + " app; hold for recent apps");
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            setClickable(true);
            setLongClickable(!fullscreen);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            paint.setColor(Color.argb(180, 24, 35, 55));
            canvas.drawRoundRect(0, 0, getWidth(), getHeight(), dp(14), dp(14), paint);
            paint.setColor(Color.argb(235, 225, 235, 255));
            float center = getWidth() / 2f;
            canvas.drawRoundRect(center - dp(23), getHeight() / 2f - dp(2),
                    center + dp(23), getHeight() / 2f + dp(2), dp(2), dp(2), paint);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX=event.getRawX();downY=event.getRawY();holding=true;
                    if(!fullscreen) main.postDelayed(hold,ViewConfiguration.getLongPressTimeout());
                    taps.down(event.getRawX(),event.getRawY(),event.getEventTime());setAlpha(.65f);break;
                case MotionEvent.ACTION_MOVE:
                    if(Math.hypot(event.getRawX()-downX,event.getRawY()-downY)>ViewConfiguration.get(getContext()).getScaledTouchSlop()) cancelHold();
                    taps.move(event.getRawX(),event.getRawY());break;
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_CANCEL:
                    cancelHold();taps.cancel();setAlpha(1f);break;
                case MotionEvent.ACTION_UP:
                    cancelHold();
                    setAlpha(1f);
                    if(taps.up(event.getRawX(),event.getRawY(),event.getEventTime())) performClick();
                    break;
                default:break;
            }
            return true;
        }

        @Override public boolean performClick() {
            super.performClick();
            if(fullscreen) splitFullscreen(task);else minimise(side);
            return true;
        }

        private void cancelHold() { holding=false;main.removeCallbacks(hold); }
        private void fireHold() {
            if(!holding) return;
            holding=false;taps.cancel();setAlpha(1f);performLongClick();
        }
        @Override protected void onDetachedFromWindow() {
            cancelHold();taps.cancel();super.onDetachedFromWindow();
        }
        @Override public boolean performLongClick() {
            if(fullscreen) return false;
            cancelHold();taps.cancel();performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            openRecents(side);return true;
        }
    }
}
