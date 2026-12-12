package dev.foldlauncher;

import android.content.Intent;

/** Each pane owns its own regular task; neither is Android's global HOME task. */
abstract class PaneHomeActivity extends LauncherActivity {
    static final String PREPARE = "preparePane";
    private static final java.util.Set<PaneHomeActivity> LIVE = new java.util.HashSet<>();
    abstract int side();

    @Override protected void onResume() { super.onResume(); LIVE.add(this); }
    @Override protected void onDestroy() { LIVE.remove(this); super.onDestroy(); }

    /** Opens an app from the home pane showing in that half; Samsung keeps launches from a split pane in its half. */
    static boolean openInHalf(boolean left, android.content.ComponentName app) {
        for (PaneHomeActivity pane : LIVE) {
            android.graphics.Rect bounds = pane.getWindowManager().getCurrentWindowMetrics().getBounds();
            int width = pane.getWindowManager().getMaximumWindowMetrics().getBounds().width();
            if (!pane.isInMultiWindowMode() || (bounds.centerX() < width / 2) != left) continue;
            try {
                pane.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(app)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
                return true;
            } catch (android.content.ActivityNotFoundException removed) { return false; }
        }
        return false;
    }

    @Override protected void onPostResume() {
        super.onPostResume();
        getSharedPreferences("paneControls", MODE_PRIVATE).edit()
                .putInt(side() == 0 ? "leftTask" : "rightTask", getTaskId()).apply();
        String relaunch = getIntent().getStringExtra(PaneAccessibilityService.RELAUNCH);
        if (relaunch != null) {
            // Without Shizuku, re-form the split from this pane: the surviving app opens beside home.
            getIntent().removeExtra(PaneAccessibilityService.RELAUNCH);
            getWindow().getDecorView().post(() -> relaunchBeside(relaunch));
            return;
        }
        if (!getIntent().getBooleanExtra(PREPARE, false)) return;
        getIntent().removeExtra(PREPARE);
        if (side() == 0) {
            startActivity(new Intent(this, RightPaneActivity.class)
                    .putExtra(PREPARE, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK));
        }
        moveTaskToBack(true);
    }

    private void relaunchBeside(String pkg) {
        Intent app = getPackageManager().getLaunchIntentForPackage(pkg);
        if (app == null) return;
        try { startActivity(app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)); }
        catch (android.content.ActivityNotFoundException removed) { /* The app was uninstalled meanwhile. */ }
    }
}
