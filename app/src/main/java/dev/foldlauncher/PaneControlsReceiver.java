package dev.foldlauncher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Resume the user's enabled controls after boot or an update; does not start Shizuku. */
public final class PaneControlsReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction()) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction()))
            PaneGestureService.resumeIfEnabled(context);
    }
}
