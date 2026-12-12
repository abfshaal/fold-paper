package dev.foldlauncher;

import android.content.ComponentName;
import android.content.Intent;
import android.widget.Toast;

/** An ordinary app task: Android's HOME task is not a split-screen container. */
public final class WorkspaceActivity extends LauncherActivity {
    private boolean launchQueued;

    @Override protected void onPostResume() {
        super.onPostResume();
        queueAdjacentLaunch();
    }

    private void queueAdjacentLaunch() {
        // onPostResume can precede focus. Samsung ignores adjacent launch from that
        // not-yet-foreground task, so wait for focus and launch on the next frame.
        if (!hasWindowFocus() || launchQueued || !getIntent().hasExtra("app")) return;
        launchQueued = true;
        getWindow().getDecorView().postOnAnimation(() -> {
            launchQueued = false;
            if (!hasWindowFocus() || isFinishing() || isDestroyed()) return;
            launchAdjacentApp();
        });
    }

    private void launchAdjacentApp() {
        String target = getIntent().getStringExtra("app");
        if (target == null) return;
        getIntent().removeExtra("app");
        ComponentName component = ComponentName.unflattenFromString(target);
        if (component == null) return;
        // A reused workspace may already occupy a half. Fill its own slot and
        // preserve the other app rather than issuing another adjacent request.
        int flags = Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED;
        if (!isInMultiWindowMode()) flags |= Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT;
        try {
            startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(component)
                    .addFlags(flags));
            recordLaunch(component.flattenToString());
        } catch (android.content.ActivityNotFoundException | SecurityException error) {
            Toast.makeText(this, "This app could not open beside the launcher.", Toast.LENGTH_LONG).show();
        }
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) queueAdjacentLaunch();
    }
}
