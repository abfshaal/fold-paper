package dev.foldlauncher;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Pane controls without Shizuku. Reads window bounds and packages and drops a home pane into a half; when that
 * drop cannot start, closes the half through Samsung's divider actions and a home pane re-forms the split. App contents are never read; only the
 * divider and Samsung's divider menu are inspected for actions.
 */
public final class PaneAccessibilityService extends AccessibilityService {
    static final String RELAUNCH = "paneRelaunch";
    private static final long SETTLE_MS = 150;
    private static final int SWAP_OFFSET_DP = 22; // Samsung's divider menu: layout button left, swap button right.
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static PaneAccessibilityService instance;
    private static Runnable windowsChanged;
    private static boolean busy;
    private long changedAt;
    private UtilityBubble bubble;
    private static final String HISTORY = "paneRecentApps";
    private final ArrayList<String> history = new ArrayList<>();
    private final Runnable record = this::recordVisible;
    private final StringBuilder timeline = new StringBuilder();
    private long timelineStart;

    /** Step timings for a minimise, logged once it finishes: adb logcat -s FoldPane */
    private void mark(String step) {
        if (step == null) { timeline.setLength(0); timelineStart = SystemClock.uptimeMillis(); return; }
        timeline.append(' ').append(step).append('=').append(SystemClock.uptimeMillis() - timelineStart);
    }

    private static final class Pane {
        final Rect bounds; final String pkg; final boolean focused;
        Pane(Rect bounds, String pkg, boolean focused) { this.bounds = bounds; this.pkg = pkg; this.focused = focused; }
    }

    private static final class Panes {
        Pane left, right; Rect divider; boolean fullscreen, ime;
    }

    static boolean connected() { return instance != null; }
    static void setWindowsListener(Runnable listener) { windowsChanged = listener; }
    static WindowManager windowManager() { PaneAccessibilityService s = instance; return s == null ? null : s.getSystemService(WindowManager.class); }

    private ScalerKeeper scalerKeeper;

    @Override protected void onServiceConnected() {
        instance = this; changedAt = SystemClock.uptimeMillis();
        history.clear();
        for (String pkg : getSharedPreferences("paneControls", MODE_PRIVATE).getString(HISTORY, "").split(","))
            if (!pkg.isEmpty()) history.add(pkg);
        PaneGestureService.resumeIfEnabled(this);
        bubble = new UtilityBubble(this);
        if (scalerKeeper == null) scalerKeeper = new ScalerKeeper(this);
        notifyChanged();
    }

    @Override public boolean onUnbind(Intent intent) { disconnect(); return super.onUnbind(intent); }
    @Override public void onDestroy() { disconnect(); super.onDestroy(); }
    @Override public void onInterrupt() { }
    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        if (bubble != null) bubble.screenChanged();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        changedAt = SystemClock.uptimeMillis();
        notifyChanged();
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) { MAIN.removeCallbacks(record); MAIN.postDelayed(record, 400); }
    }

    /** Remembers launchable apps as they appear on screen, most recent first: a stand-in for Shizuku's task list. */
    private void recordVisible() {
        boolean changed = false;
        for (AccessibilityWindowInfo window : windows()) {
            Rect r = new Rect(); window.getBoundsInScreen(r);
            if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION || r.width() < dp(200) || r.height() < dp(200)) continue;
            AccessibilityNodeInfo root = window.getRoot();
            if (root == null || root.getPackageName() == null) continue;
            String pkg = root.getPackageName().toString();
            if (ours(pkg) || pkg.equals("com.sec.android.app.launcher") || getPackageManager().getLaunchIntentForPackage(pkg) == null) continue;
            if (!history.isEmpty() && history.get(0).equals(pkg)) continue;
            history.remove(pkg); history.add(0, pkg); changed = true;
        }
        if (!changed) return;
        while (history.size() > 30) history.remove(history.size() - 1);
        getSharedPreferences("paneControls", MODE_PRIVATE).edit().putString(HISTORY, String.join(",", history)).apply();
    }

    /** Picker contents for one half, in PaneRecentsView's shape; the app showing in the other half is left out. */
    static Bundle recentApps(int side) {
        PaneAccessibilityService service = instance;
        Bundle result = new Bundle();
        if (service == null) { result.putString("error", "Turn on Fold pane controls in Accessibility settings."); return result; }
        Panes panes = service.panes();
        if (panes == null || panes.fullscreen || side < 0) { result.putString("error", "The split changed. Wait for the buttons."); return result; }
        service.recordVisible();
        Pane target = side == 0 ? panes.left : panes.right, other = side == 0 ? panes.right : panes.left;
        ArrayList<String> components = new ArrayList<>();
        int current = -1;
        for (String pkg : service.history) {
            if (pkg.equals(other.pkg)) continue;
            Intent launch = service.getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch == null || launch.getComponent() == null) continue;
            if (pkg.equals(target.pkg)) current = components.size();
            components.add(launch.getComponent().flattenToString());
        }
        int[] ids = new int[components.size()];
        for (int i = 0; i < ids.length; i++) ids[i] = i;
        Rect b = target.bounds;
        result.putInt("side", side); result.putInt("target", current); result.putIntArray("tasks", ids);
        result.putStringArray("components", components.toArray(new String[0]));
        result.putIntArray("bounds", new int[]{b.left, b.top, b.right, b.bottom});
        return result;
    }

    private void disconnect() {
        if (cover != null) { try { getSystemService(WindowManager.class).removeViewImmediate(cover); } catch (RuntimeException gone) { } cover = null; }
        removeDragSource();
        if (bubble != null) { bubble.destroy(); bubble = null; }
        if (scalerKeeper != null) { scalerKeeper.destroy(); scalerKeeper = null; }
        if (instance != this) return;
        instance = null; busy = false;
        notifyChanged();
    }

    private static void notifyChanged() { Runnable listener = windowsChanged; if (listener != null) MAIN.post(listener); }

    /** Same shape as the Shizuku snapshot: "layout" holds left[4], right[4] and a mask of sides with controls. */
    static Bundle snapshot() {
        PaneAccessibilityService service = instance;
        Bundle result = new Bundle();
        if (service == null || busy) return result;
        long settle = SETTLE_MS - (SystemClock.uptimeMillis() - service.changedAt);
        if (settle > 0) result.putInt("retryAfterMs", (int) settle);
        Panes panes = service.panes();
        if (panes == null) return result;
        int[] layout = {panes.left.bounds.left, panes.left.bounds.top, panes.left.bounds.right, panes.left.bounds.bottom,
                panes.right.bounds.left, panes.right.bounds.top, panes.right.bounds.right, panes.right.bounds.bottom, 3};
        if (panes.fullscreen) result.putBoolean("fullscreen", true);
        else {
            layout[8] = (service.ours(panes.left.pkg) ? 0 : 1) | (service.ours(panes.right.pkg) ? 0 : 2);
            if (panes.left.focused) result.putInt("focusedSide", 0);
            else if (panes.right.focused) result.putInt("focusedSide", 1);
        }
        result.putIntArray("layout", layout);
        result.putBoolean("imeVisible", panes.ime);
        return result;
    }

    /** Packages in the left and right halves, or null when the screen is not a left/right split. */
    static String[] halves() {
        PaneAccessibilityService service = instance;
        Panes panes = service == null || busy ? null : service.panes();
        return panes == null || panes.fullscreen ? null : new String[]{panes.left.pkg, panes.right.pkg};
    }

    /** Makes one half's app full screen by closing the other half. */
    static void makeFull(int side, Consumer<String> result) {
        PaneAccessibilityService service = instance;
        if (service == null) { result.accept("Turn on Fold Paper pane controls in Accessibility settings."); return; }
        Panes panes = busy ? null : service.panes();
        if (panes == null || panes.fullscreen || panes.divider == null) { result.accept("The split changed. Try again."); return; }
        result.accept(service.closeHalf(1 - side, panes.divider) ? "" : "Could not close the other half.");
    }

    /** Closes one half; a home pane then takes that half beside the surviving app. */
    static void minimise(int side, Consumer<String> result) { replace(side, null, result); }

    /** Puts a recent app in one half: home takes the half first, then opens the app from inside it. */
    static void replaceWith(int side, ComponentName app, Consumer<String> result) { replace(side, app, result); }

    private static void replace(int side, ComponentName open, Consumer<String> result) {
        PaneAccessibilityService service = instance;
        if (service == null) { result.accept("Turn on Fold pane controls in Accessibility settings."); return; }
        if (busy) { result.accept("A pane is already changing."); return; }
        Panes panes = service.panes();
        if (panes == null || panes.fullscreen) { result.accept("The split changed. Wait for the buttons."); return; }
        Pane survivor = side == 0 ? panes.right : panes.left, target = side == 0 ? panes.left : panes.right;
        if (open != null && open.getPackageName().equals(target.pkg)) { result.accept(""); return; }
        busy = true;
        service.mark(null);
        Consumer<String> finish = message -> {
            service.mark("done");
            android.util.Log.i("FoldPane", (open == null ? "minimise " : "replace ") + (side == 0 ? "left" : "right") + ":" + service.timeline);
            busy = false; service.uncover(); result.accept(message);
        };
        Consumer<String> homeReady = message -> {
            if (open == null || !message.isEmpty()) finish.accept(message);
            else service.openInHalf(side, open, finish);
        };
        // Hide Samsung's close/re-split/swap behind a still of the current screen; it fades once home is in place.
        Runnable resplit = () -> service.cover(target.bounds, () -> service.replaceHalf(side, panes, survivor, homeReady));
        if (open != null && service.ours(target.pkg)) service.cover(target.bounds, () -> service.openInHalf(side, open, finish));
        else if (service.ours(survivor.pkg)) resplit.run();
        else service.dropHome(side, target.bounds, survivor.pkg, homeReady, resplit);
    }

    private android.view.View dragSource;
    private static final long DROP_DELAY = 50; // An overlay takes input a little after its first frame.

    /**
     * Drags the home pane into one half as an activity drop, the same as dragging an app from the taskbar: Samsung swaps
     * that half in one transition and leaves the other app alone. The drag starts from an invisible overlay that an
     * injected touch presses and carries to the middle of the half.
     */
    private void dropHome(int side, Rect half, String survivor, Consumer<String> done, Runnable failed) {
        Class<?> pane = side == 0 ? LeftPaneActivity.class : RightPaneActivity.class;
        android.app.PendingIntent home = android.app.PendingIntent.getActivity(this, side, new Intent(this, pane)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
        // Hidden ClipDescription.MIMETYPE_APPLICATION_ACTIVITY and ClipDescription.EXTRA_PENDING_INTENT.
        Intent item = new Intent().putExtra("android.intent.extra.PENDING_INTENT", home)
                .putExtra(Intent.EXTRA_USER, android.os.Process.myUserHandle());
        android.content.ClipData clip = new android.content.ClipData(new android.content.ClipDescription("Fold home",
                new String[]{"application/vnd.android.activity"}), new android.content.ClipData.Item(item));
        boolean[] started = {false};
        android.view.View source = new android.view.View(this);
        source.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN && !started[0])
                started[0] = view.startDragAndDrop(clip, new android.view.View.DragShadowBuilder(view), null, android.view.View.DRAG_FLAG_GLOBAL);
            return true;
        });
        int size = dp(48), x = half.centerX() - size / 2, y = half.bottom - dp(160);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, android.graphics.PixelFormat.TRANSLUCENT);
        params.gravity = android.view.Gravity.TOP | android.view.Gravity.LEFT; params.x = x; params.y = y;
        params.setTitle("Fold pane drop");
        WindowManager wm = getSystemService(WindowManager.class);
        removeDragSource();
        try { wm.addView(source, params); } catch (RuntimeException unavailable) { failed.run(); return; }
        dragSource = source;
        int fromX = x + size / 2, fromY = y + size / 2;
        // The overlay needs a frame on screen before it can receive the injected touch.
        source.getViewTreeObserver().registerFrameCommitCallback(() -> MAIN.postDelayed(() -> {
            mark("source");
            Path press = new Path(); press.moveTo(fromX, fromY);
            Path carry = new Path(); carry.moveTo(fromX, fromY); carry.lineTo(half.centerX(), half.centerY());
            // Shorter than about 30 ms pressed or 120 ms moving and Samsung ignores the drop.
            GestureDescription.StrokeDescription down = new GestureDescription.StrokeDescription(press, 0, 40, true);
            Runnable abort = () -> { removeDragSource(); failed.run(); };
            boolean sent = dispatchGesture(new GestureDescription.Builder().addStroke(down).build(), new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription gesture) {
                    dispatchGesture(new GestureDescription.Builder().addStroke(down.continueStroke(carry, 0, 160, false)).build(), new GestureResultCallback() {
                        @Override public void onCompleted(GestureDescription gesture) {
                            mark("dropped");
                            removeDragSource();
                            // The touch reaches the overlay on this thread, so only now is it known whether the drag began.
                            if (!started[0]) { failed.run(); return; }
                            // Once dropped, Samsung owns the outcome; never close halves on top of an unknown layout.
                            waitFor(() -> side == 0 ? arranged(getPackageName(), survivor) : arranged(survivor, getPackageName()), 2500,
                                    () -> { mark("landed"); done.accept(""); }, () -> done.accept("The split changed. Wait for the buttons."));
                        }
                        @Override public void onCancelled(GestureDescription gesture) { abort.run(); }
                    }, null);
                }
                @Override public void onCancelled(GestureDescription gesture) { abort.run(); }
            }, null);
            if (!sent) abort.run();
        }, DROP_DELAY));
    }

    private void removeDragSource() {
        android.view.View view = dragSource; dragSource = null;
        if (view != null) try { getSystemService(WindowManager.class).removeViewImmediate(view); } catch (RuntimeException gone) { }
    }

    private void openInHalf(int side, ComponentName app, Consumer<String> finish) {
        if (!PaneHomeActivity.openInHalf(side == 0, app)) { finish.accept("Could not open that app in this half. Try again."); return; }
        waitFor(() -> {
            Panes panes = panes();
            return panes != null && !panes.fullscreen && (side == 0 ? panes.left : panes.right).pkg.equals(app.getPackageName());
        }, 3000, () -> { mark("opened"); finish.accept(""); }, () -> finish.accept("The app did not open in this half."));
    }

    private void replaceHalf(int side, Panes panes, Pane survivor, Consumer<String> finish) {
        mark("covered");
        if (!closeHalf(side, panes.divider)) { finish.accept("Could not close that half. Try again."); return; }
        if (ours(survivor.pkg)) { waitFor(() -> !split(), 1500, () -> finish.accept(""), () -> finish.accept("")); return; }
        waitFor(() -> !split(), 1500, () -> {
            mark("closed");
            openPane(side == 0 ? LeftPaneActivity.class : RightPaneActivity.class, survivor.pkg);
            // Samsung places the relaunched app on the right, so a right-half home needs one swap.
            waitFor(() -> arranged(getPackageName(), survivor.pkg), 4000,
                    () -> { mark("resplit"); if (side == 0) finish.accept(""); else swap(survivor.pkg, finish); },
                    () -> finish.accept("Home opened, but the split did not re-form. Try again."));
        }, () -> finish.accept("That half did not close. Try again."));
    }

    private android.view.View cover;
    private final Runnable coverTimeout = this::uncover;

    /** Shows a still of the screen with the closing half blurred, then runs next. Without a screenshot it just runs next. */
    private void cover(Rect closing, Runnable next) {
        uncover();
        try {
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
                @Override public void onSuccess(ScreenshotResult screenshot) {
                    android.hardware.HardwareBuffer buffer = screenshot.getHardwareBuffer();
                    android.graphics.Bitmap still = android.graphics.Bitmap.wrapHardwareBuffer(buffer, screenshot.getColorSpace());
                    buffer.close();
                    if (still == null || instance != PaneAccessibilityService.this) { next.run(); return; }
                    mark("screenshot");
                    showCover(still, closing, next);
                }
                @Override public void onFailure(int error) { next.run(); }
            });
        } catch (RuntimeException unavailable) { next.run(); }
    }

    /** Runs next as soon as the cover's first frame is on screen, so windows never move uncovered. */
    private void showCover(android.graphics.Bitmap still, Rect closing, Runnable next) {
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        android.widget.ImageView sharp = new android.widget.ImageView(this);
        sharp.setScaleType(android.widget.ImageView.ScaleType.FIT_XY); sharp.setImageBitmap(still);
        root.addView(sharp, new android.widget.FrameLayout.LayoutParams(-1, -1));
        android.widget.FrameLayout half = new android.widget.FrameLayout(this);
        android.widget.ImageView blurred = new android.widget.ImageView(this);
        blurred.setScaleType(android.widget.ImageView.ScaleType.FIT_XY); blurred.setImageBitmap(still);
        blurred.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(dp(24), dp(24), android.graphics.Shader.TileMode.CLAMP));
        blurred.setTranslationX(-closing.left); blurred.setTranslationY(-closing.top);
        half.addView(blurred, new android.widget.FrameLayout.LayoutParams(still.getWidth(), still.getHeight()));
        android.view.View scrim = new android.view.View(this); scrim.setBackgroundColor(0x66000000);
        half.addView(scrim, new android.widget.FrameLayout.LayoutParams(-1, -1));
        android.widget.FrameLayout.LayoutParams place = new android.widget.FrameLayout.LayoutParams(closing.width(), closing.height());
        place.leftMargin = closing.left; place.topMargin = closing.top;
        half.setAlpha(0f); root.addView(half, place);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(still.getWidth(), still.getHeight(),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE |
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                android.graphics.PixelFormat.OPAQUE);
        params.gravity = android.view.Gravity.TOP | android.view.Gravity.LEFT;
        params.setFitInsetsTypes(0);
        params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        params.setTitle("Fold pane transition");
        try { getSystemService(WindowManager.class).addView(root, params); }
        catch (RuntimeException unavailable) { next.run(); return; }
        cover = root;
        boolean[] started = {false};
        Runnable once = () -> { if (!started[0]) { started[0] = true; next.run(); } };
        root.getViewTreeObserver().registerFrameCommitCallback(() -> MAIN.post(once));
        MAIN.postDelayed(once, 150); // In case the frame callback never arrives.
        half.animate().alpha(1f).setDuration(120).start();
        MAIN.postDelayed(coverTimeout, 6000); // Never leave a frozen screen behind.
    }

    private void uncover() {
        MAIN.removeCallbacks(coverTimeout);
        android.view.View view = cover; cover = null;
        if (view == null) return;
        // Give home a moment to draw in its half, then fade the still away.
        view.animate().alpha(0f).setStartDelay(60).setDuration(150).withEndAction(() -> {
            try { getSystemService(WindowManager.class).removeView(view); }
            catch (IllegalArgumentException removed) { /* Display changed. */ }
        }).start();
    }

    /** One full-screen app: home on the left, the app on the right. */
    static void splitFullscreen(Consumer<String> result) {
        PaneAccessibilityService service = instance;
        if (service == null) { result.accept("Turn on Fold pane controls in Accessibility settings."); return; }
        if (busy) { result.accept("A pane is already changing."); return; }
        Panes panes = service.panes();
        if (panes == null || !panes.fullscreen) { result.accept("The app changed. Wait for the buttons."); return; }
        String app = panes.left.pkg;
        busy = true;
        service.openPane(LeftPaneActivity.class, app);
        service.waitFor(() -> service.arranged(service.getPackageName(), app), 4000,
                () -> { busy = false; result.accept(""); },
                () -> { busy = false; result.accept("Could not open the split. Try Samsung's split controls."); });
    }

    private void openPane(Class<?> pane, String relaunch) {
        startActivity(new Intent(this, pane).putExtra(RELAUNCH, relaunch).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK |
                Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    private void swap(String survivor, Consumer<String> finish) {
        Panes panes = panes();
        if (panes == null || panes.divider == null) { finish.accept("Home opened on the left. Use Samsung's swap button to move it."); return; }
        Rect divider = panes.divider;
        tap(divider.centerX(), divider.centerY());
        Runnable arranged = () -> waitFor(() -> arranged(survivor, getPackageName()), 2000, () -> { mark("swapped"); finish.accept(""); },
                () -> finish.accept("Home opened on the left. Use Samsung's swap button to move it."));
        // Samsung's divider menu exposes a "Switch window" button; click it as soon as it appears.
        waitFor(() -> swapButton(divider) != null, 800, () -> {
            mark("menu");
            AccessibilityNodeInfo button = swapButton(divider);
            if (button == null || !button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) tap(divider.centerX() + dp(SWAP_OFFSET_DP), divider.centerY());
            arranged.run();
        }, () -> { tap(divider.centerX() + dp(SWAP_OFFSET_DP), divider.centerY()); arranged.run(); });
    }

    private boolean arranged(String left, String right) {
        Panes panes = panes();
        return panes != null && !panes.fullscreen && panes.left.pkg.equals(left) && panes.right.pkg.equals(right);
    }

    private boolean split() {
        for (AccessibilityWindowInfo window : windows())
            if (window.getType() == AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER) return true;
        return false;
    }

    private void waitFor(BooleanSupplier condition, long timeoutMs, Runnable then, Runnable timeout) {
        long deadline = SystemClock.uptimeMillis() + timeoutMs;
        Runnable check = new Runnable() {
            @Override public void run() {
                if (instance != PaneAccessibilityService.this) { timeout.run(); return; }
                if (condition.getAsBoolean()) then.run();
                else if (SystemClock.uptimeMillis() > deadline) timeout.run();
                else MAIN.postDelayed(this, 30);
            }
        };
        MAIN.postDelayed(check, 30);
    }

    private Panes panes() {
        Rect display = getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
        if (display.width() < dp(600)) return null; // Cover screen.
        Panes panes = new Panes();
        List<Pane> apps = new ArrayList<>();
        for (AccessibilityWindowInfo window : windows()) {
            Rect r = new Rect(); window.getBoundsInScreen(r);
            int type = window.getType();
            if (type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) panes.ime = true;
            else if (type == AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER) panes.divider = r;
            else if (type == AccessibilityWindowInfo.TYPE_SYSTEM && r.width() * 2 > display.width() && r.height() * 2 > display.height())
                return null; // Notification shade or a system dialog covers the apps.
            else if (type == AccessibilityWindowInfo.TYPE_APPLICATION && r.width() >= dp(200) && r.height() >= dp(200)) {
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null || root.getPackageName() == null) return null; // Window still attaching.
                apps.add(new Pane(r, root.getPackageName().toString(), window.isFocused()));
            }
        }
        if (apps.isEmpty()) return null;
        if (panes.divider != null) {
            if (panes.divider.width() > panes.divider.height()) return null; // Only left/right splits.
            int middle = panes.divider.centerX();
            for (Pane app : apps) {
                if (app.bounds.right <= middle + dp(8)) panes.left = larger(panes.left, app);
                else if (app.bounds.left >= middle - dp(8)) panes.right = larger(panes.right, app);
                else return null; // A pop-up window or a transition spans the divider.
            }
            return panes.left != null && panes.right != null ? panes : null;
        }
        Pane app = null;
        for (Pane candidate : apps) app = larger(app, candidate);
        // One app may show two of its own screens side by side (activity embedding, e.g. WhatsApp's chat list and chat): still one full-screen app.
        Rect whole = new Rect(app.bounds);
        for (Pane other : apps) {
            if (app.bounds.contains(other.bounds)) continue;
            if (!other.pkg.equals(app.pkg)) return null;
            whole.union(other.bounds);
        }
        if (whole.width() < display.width() - dp(8) || ours(app.pkg) || app.pkg.equals("com.sec.android.app.launcher")) return null;
        panes.left = panes.right = new Pane(whole, app.pkg, true); panes.fullscreen = true;
        return panes;
    }

    private List<AccessibilityWindowInfo> windows() {
        try { return getWindows(); } catch (RuntimeException unavailable) { return new ArrayList<>(); }
    }

    private static Pane larger(Pane current, Pane candidate) {
        if (current == null) return candidate;
        return (long) candidate.bounds.width() * candidate.bounds.height() > (long) current.bounds.width() * current.bounds.height() ? candidate : current;
    }

    private boolean ours(String pkg) { return pkg.equals(getPackageName()); }

    /** Samsung labels its divider actions "Make left/right app full screen"; other languages fall back to a drag. */
    private boolean closeHalf(int side, Rect divider) {
        String wanted = side == 0 ? "make right app full screen" : "make left app full screen";
        AccessibilityNodeInfo node = dividerNode();
        if (node != null) for (AccessibilityNodeInfo.AccessibilityAction action : node.getActionList())
            if (action.getLabel() != null && action.getLabel().toString().toLowerCase(Locale.ROOT).equals(wanted))
                return node.performAction(action.getId());
        Rect display = getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
        Path drag = new Path(); drag.moveTo(divider.centerX(), divider.centerY());
        drag.lineTo(side == 0 ? dp(4) : display.width() - dp(4), divider.centerY());
        return dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(drag, 0, 700)).build(), null, null);
    }

    private AccessibilityNodeInfo dividerNode() {
        for (AccessibilityWindowInfo window : windows())
            if (window.getType() == AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER) return find(window.getRoot(), node -> {
                for (AccessibilityNodeInfo.AccessibilityAction action : node.getActionList()) if (action.getLabel() != null) return true;
                return false;
            }, 0);
        return null;
    }

    /** Samsung's divider menu, when exposed: a clickable swap/switch control next to the divider. */
    private AccessibilityNodeInfo swapButton(Rect divider) {
        for (AccessibilityWindowInfo window : windows()) {
            if (window.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            Rect r = new Rect(); window.getBoundsInScreen(r);
            if (Math.abs(r.centerX() - divider.centerX()) > dp(160)) continue;
            AccessibilityNodeInfo button = find(window.getRoot(), node -> {
                CharSequence label = node.getContentDescription() != null ? node.getContentDescription() : node.getText();
                if (label == null || !node.isClickable()) return false;
                String text = label.toString().toLowerCase(Locale.ROOT);
                return text.contains("swap") || text.contains("switch");
            }, 0);
            if (button != null) return button;
        }
        return null;
    }

    private static AccessibilityNodeInfo find(AccessibilityNodeInfo node, java.util.function.Predicate<AccessibilityNodeInfo> match, int depth) {
        if (node == null || depth > 10) return null;
        if (match.test(node)) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo hit = find(node.getChild(i), match, depth + 1);
            if (hit != null) return hit;
        }
        return null;
    }

    private static AccessibilityNodeInfo deep(AccessibilityNodeInfo node, java.util.function.Predicate<AccessibilityNodeInfo> match, int depth) {
        if (node == null || depth > 60) return null;
        if (match.test(node)) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo hit = deep(node.getChild(i), match, depth + 1);
            if (hit != null) return hit;
        }
        return null;
    }

    /**
     * Where the keyboard should sit when the app being typed into does not fill the screen: one half of a
     * side-by-side split, or a pop-up window. {left, top, right, bottom, 0 if it is on the left or 1 on the right}.
     * Empty when that app is full screen or not the focused window.
     */
    static int[] keyboardPane(String editorPackage) {
        PaneAccessibilityService service = instance;
        if (service == null || editorPackage == null) return new int[0];
        Rect display = service.getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
        if (Math.min(display.width(), display.height()) < service.dp(600)) return new int[0];
        for (AccessibilityWindowInfo window : service.windows()) {
            if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION || !window.isFocused()) continue;
            AccessibilityNodeInfo root;
            try { root = window.getRoot(); } catch (RuntimeException gone) { continue; }
            if (root == null || !editorPackage.contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) continue;
            Rect bounds = new Rect(); window.getBoundsInScreen(bounds);
            // A half or a pop-up: clearly narrower than the screen. The keyboard takes that window's width and
            // sits under it; a window pushed partly off-screen is followed only where it shows.
            if (!bounds.intersect(display) || bounds.width() >= display.width() * .9f) return new int[0];
            return new int[]{bounds.left, bounds.top, bounds.right, bounds.bottom, bounds.centerX() < display.centerX() ? 0 : 1};
        }
        return new int[0];
    }

    /** The first node in the tree whose description is exactly this, or null. */
    private static AccessibilityNodeInfo described(AccessibilityNodeInfo node, String description, int depth) {
        if (node == null || depth > 30) return null;
        if (description.contentEquals(node.getContentDescription() == null ? "" : node.getContentDescription())) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo found = described(node.getChild(i), description, depth + 1);
            if (found != null) return found;
        }
        return null;
    }

    private void tap(int x, int y) {
        Path point = new Path(); point.moveTo(x, y);
        dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(point, 0, 50)).build(), null, null);
    }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
