package dev.foldlauncher;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;
import rikka.shizuku.Shizuku;

final class PaneControls {
    static void show(Activity activity) {
        boolean active = PaneGestureService.enabled(activity) && PaneGestureService.canShow(activity);
        new AlertDialog.Builder(activity).setTitle("Pane controls")
                .setItems(new String[]{PaneClient.available() ? "Shizuku connected" : "Connect Shizuku",
                        PaneAccessibilityService.connected() ? "Pane access on (no Shizuku)" : "Turn on pane access (no Shizuku)",
                        active ? "Turn off minimise buttons" : "Enable minimise buttons",
                        "Add Home left tile", "Add Home right tile", "About minimise buttons"}, (dialog, which) -> {
                    if (which == 0) connect(activity);
                    else if (which == 1) accessibility(activity);
                    else if (which == 2) minimiseBars(activity);
                    else if (which == 3 || which == 4) addTile(activity, which == 3 ? 0 : 1);
                    else new AlertDialog.Builder(activity).setTitle("Minimise one half")
                            .setMessage("With one full-screen app on the unfolded screen, double tap either bottom button to move that app to the right and open the launcher on the left. Choose another app from the launcher to fill the left half. In a split, double tap the small button near the bottom of either app half to minimise it. Hold the button to see recent apps in that half. Choose an app to replace just that half, or Close/Back to return. The other app stays open. Home panes are created automatically.\n\nThe buttons remain available after switching apps, including Settings. They return after app updates and ordinary process restarts. Start Shizuku again after a phone reboot; the buttons reconnect automatically. Allow Fold Paper in Shizuku and Display over other apps once.\n\nButtons appear over a supported full-screen app on the unfolded screen and in a settled side-by-side split. They hide over home, while locked, and in unsupported window layouts. The Home left and Home right tiles provide another way to minimise a half.\n\nWithout Shizuku, turn on Fold Paper pane controls in Accessibility instead. Double tap still minimises either half and starts a split from a full-screen app, and holding a button still shows recent apps for that half. Recent apps are the ones Fold has seen on screen since you turned this on. Only the Recents key and Samsung's swipe-and-hold need Shizuku.")
                            .setPositiveButton("OK", null).show();
                }).show();
    }

    private static void accessibility(Activity activity) {
        new AlertDialog.Builder(activity).setTitle("Pane access without Shizuku")
                .setMessage("Fold pane controls uses Accessibility to read window positions and use Samsung's split divider, so the minimise buttons work without Shizuku, Wireless debugging or USB debugging. It reads which app is in each half, not app contents.\n\nIn Accessibility → Installed apps, turn on Fold Paper pane controls. If Android says the setting is restricted, open Fold Paper's App info, choose ⋮ → Allow restricted settings, then try again.")
                .setNegativeButton("Later", null)
                .setPositiveButton("Open Accessibility", (dialog, which) -> activity.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                .show();
    }

    private static void minimiseBars(Activity activity) {
        if (PaneGestureService.enabled(activity) && PaneGestureService.canShow(activity)) {
            activity.getSharedPreferences("paneControls", Activity.MODE_PRIVATE).edit()
                    .putBoolean(PaneGestureService.ENABLED, false).apply();
            activity.stopService(new Intent(activity, PaneGestureService.class));
            toast(activity, "Minimise buttons turned off.");
            return;
        }
        if (!PaneClient.available() && !PaneAccessibilityService.connected()) { toast(activity, "Turn on pane access or connect Shizuku first."); return; }
        new AlertDialog.Builder(activity).setTitle("Enable minimise buttons")
                .setMessage("Two small handles appear near the bottom of an unfolded full-screen app or a side-by-side split. With one app, double tap either handle to open that app on the right beside the launcher. Double tap one to show home in that half, or hold it for recent apps in that half. The handles remain available after switching apps.\n\nAllow Display over other apps so the handles can receive your taps while an app is open. The existing system Home gesture stays available. Return to Fold Paper after allowing access. You can turn the handles off here at any time.")
                .setNegativeButton("Cancel", null).setPositiveButton("Enable", (dialog, which) -> {
                    activity.getSharedPreferences("paneControls", Activity.MODE_PRIVATE).edit()
                            .putBoolean(PaneGestureService.ENABLED, true).apply();
                    if (!PaneGestureService.canShow(activity)) {
                        activity.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + activity.getPackageName())));
                    } else PaneGestureService.resumeIfEnabled(activity);
                }).show();
    }

    private static void connect(Activity activity) {
        if (!Shizuku.pingBinder()) {
            new AlertDialog.Builder(activity).setTitle("Start Shizuku")
                    .setMessage("Install Shizuku from its official download page, then start it using Wireless debugging. Return here and choose Connect Shizuku to allow Fold Paper.")
                    .setPositiveButton("Open Shizuku", (dialog, which) -> {
                        Intent launch = activity.getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
                        try {
                            activity.startActivity(launch != null ? launch : new Intent(Intent.ACTION_VIEW,
                                    Uri.parse("https://shizuku.rikka.app/download/")));
                        } catch (android.content.ActivityNotFoundException | SecurityException none) {
                            android.widget.Toast.makeText(activity, "Get Shizuku from shizuku.rikka.app", android.widget.Toast.LENGTH_LONG).show();
                        }
                    }).setNegativeButton("Later", null).show();
            return;
        }
        if (Shizuku.isPreV11()) { toast(activity, "Update Shizuku to use Pane controls."); return; }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            PaneGestureService.resumeIfEnabled(activity);
            toast(activity, "Shizuku is connected. Home panes are prepared automatically."); return;
        }
        if (Shizuku.shouldShowRequestPermissionRationale()) {
            toast(activity, "Allow Fold Paper in Shizuku’s Authorized applications."); return;
        }
        android.content.Context context = activity.getApplicationContext();
        Shizuku.OnRequestPermissionResultListener listener = new Shizuku.OnRequestPermissionResultListener() {
            @Override public void onRequestPermissionResult(int code, int grant) {
                if (code != 812) return;
                Shizuku.removeRequestPermissionResultListener(this);
                if (grant == PackageManager.PERMISSION_GRANTED) PaneGestureService.resumeIfEnabled(context);
                Toast.makeText(context, grant == PackageManager.PERMISSION_GRANTED ?
                        "Connected. Home panes are prepared automatically." : "Pane controls need Shizuku permission.", Toast.LENGTH_LONG).show();
            }
        };
        Shizuku.addRequestPermissionResultListener(listener);
        try { Shizuku.requestPermission(812); }
        catch (RuntimeException unavailable) {
            Shizuku.removeRequestPermissionResultListener(listener);
            toast(activity, "Shizuku disconnected. Start it and try again.");
        }
    }

    private static void addTile(Activity activity, int side) {
        if (Build.VERSION.SDK_INT < 33) { toast(activity, "Edit Quick Settings and add Home left and Home right."); return; }
        activity.getSystemService(StatusBarManager.class).requestAddTileService(
                new ComponentName(activity, side == 0 ? LeftHomeTile.class : RightHomeTile.class),
                side == 0 ? "Home left" : "Home right", Icon.createWithResource(activity,
                        side == 0 ? R.drawable.ic_home_left : R.drawable.ic_home_right),
                activity.getMainExecutor(), result -> {});
    }

    private static void toast(Activity activity, String text) { Toast.makeText(activity, text, Toast.LENGTH_LONG).show(); }
    private PaneControls() {}
}
