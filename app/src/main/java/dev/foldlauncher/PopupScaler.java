package dev.foldlauncher;

import android.content.res.Configuration;
import android.graphics.Rect;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Shell-only daemon: keeps every pop-up (freeform) window laid out like a full-size phone by giving its task a
 * density at which its short side is PHONE_DP wide, so shrinking a pop-up scales the app instead of squeezing it.
 * The override is removed as soon as the task leaves pop-up view. Run with
 * {@code CLASSPATH=$(pm path dev.fold.paper | cut -d: -f2) app_process / dev.foldlauncher.PopupScaler}.
 */
// Runs as the adb shell user through app_process, not inside the app, so the app-targeting block does not apply.
@android.annotation.SuppressLint({"BlockedPrivateApi","PrivateApi"})
public final class PopupScaler {
    private static final int PHONE_DP = 412, FREEFORM = 5, POLL_MS = 350;

    public static void main(String[] args) throws Exception {
        if (android.os.Process.myUid() != 2000 && android.os.Process.myUid() != 0)
            throw new SecurityException("PopupScaler must run as shell.");
        Object tasksService = Class.forName("android.app.ActivityTaskManager").getDeclaredMethod("getService").invoke(null);
        Method getter = Class.forName("android.window.WindowOrganizer").getDeclaredMethod("getWindowOrganizerController");
        getter.setAccessible(true);
        Object controller = getter.invoke(null);
        Class<?> tokenType = Class.forName("android.window.WindowContainerToken");
        Class<?> transactionType = Class.forName("android.window.WindowContainerTransaction");
        Method getTasks = tasksService.getClass().getMethod("getTasks", int.class, boolean.class, boolean.class, int.class);
        Method setDensity = transactionType.getMethod("setDensityDpi", tokenType, int.class);
        Method apply = controller.getClass().getMethod("applyTransaction", transactionType);
        boolean once = args.length > 0 && args[0].equals("reset");
        Set<Integer> scaled = new HashSet<>();
        Map<Integer, Rect> lastBounds = new HashMap<>();
        boolean first = true;
        System.out.println("PopupScaler running");
        if (!once) HingeAngleServer.startInBackground();
        while (true) {
            try {
                List<?> tasks = (List<?>) getTasks.invoke(tasksService, 100, false, false, -1);
                Set<Integer> seen = new HashSet<>();
                for (Object task : tasks) {
                    int id = task.getClass().getField("taskId").getInt(task);
                    Configuration config = (Configuration) task.getClass().getField("configuration").get(task);
                    Object window = Configuration.class.getField("windowConfiguration").get(config);
                    int mode = (Integer) window.getClass().getMethod("getWindowingMode").invoke(window);
                    Rect bounds = new Rect((Rect) window.getClass().getMethod("getBounds").invoke(window));
                    Rect max = (Rect) window.getClass().getMethod("getMaxBounds").invoke(window);
                    Object token = task.getClass().getField("token").get(task);
                    seen.add(id);
                    int want = 0;
                    if (mode == FREEFORM && !once) {
                        // Wait until a drag-resize settles so the app is not reconfigured on every frame.
                        Rect before = lastBounds.put(id, bounds);
                        if (!bounds.equals(before)) continue;
                        int natural = android.content.res.Resources.getSystem().getDisplayMetrics().densityDpi;
                        want = Math.round(Math.min(bounds.width(), bounds.height()) * 160f / PHONE_DP);
                        // Never enlarge: a pop-up already wider than a phone keeps the normal density.
                        if (want >= natural) want = 0;
                        if (want != 0 && Math.abs(want - config.densityDpi) <= 2) { scaled.add(id); continue; }
                        if (want == 0 && !scaled.contains(id)) continue;
                    } else {
                        lastBounds.remove(id);
                        // Clean up tasks we scaled, and on start-up anything a previous run left behind
                        // (full-screen tasks whose width in dp exceeds what the display itself can offer).
                        boolean stale = first && max.width() > 0 && config.screenWidthDp > 0
                                && config.screenWidthDp * (long) android.content.res.Resources.getSystem().getDisplayMetrics().densityDpi
                                > bounds.width() * 160L + 4L * android.content.res.Resources.getSystem().getDisplayMetrics().densityDpi;
                        if (!scaled.contains(id) && !stale) continue;
                    }
                    Object transaction = transactionType.getConstructor().newInstance();
                    setDensity.invoke(transaction, token, want);
                    apply.invoke(controller, transaction);
                    if (want == 0) scaled.remove(id); else scaled.add(id);
                }
                scaled.retainAll(seen);
                lastBounds.keySet().retainAll(seen);
                first = false;
                if (once) return;
            } catch (Exception error) {
                System.out.println("PopupScaler: " + (error.getCause() != null ? error.getCause() : error));
            }
            Thread.sleep(POLL_MS);
        }
    }
}
