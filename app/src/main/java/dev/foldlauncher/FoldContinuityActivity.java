package dev.foldlauncher;

import android.content.Intent;
import android.os.Bundle;

/** A regular launcher window lets Samsung's Always continuity policy carry home onto the cover. */
public final class FoldContinuityActivity extends LauncherActivity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state!=null ? state : getIntent().getBundleExtra("foldHomeState"));
        getIntent().removeExtra("foldHomeState");
    }
    @Override protected void onNewIntent(Intent intent) {
        // Keep the ordinary launcher's new-intent behavior, while restoring its current view state below.
        super.onNewIntent(intent);
        restoreFoldHomeState(intent.getBundleExtra("foldHomeState"));
        intent.removeExtra("foldHomeState");
    }
    @Override protected void onResume() {
        super.onResume();
        if(getIntent().getBooleanExtra("foldClosing",false)) {
            getIntent().removeExtra("foldClosing");beginFoldClosing();
        }
    }
}
