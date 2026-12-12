package dev.foldlauncher;

import android.app.Activity;
import android.content.pm.LauncherApps;
import android.content.pm.ShortcutInfo;
import android.os.Bundle;
import android.widget.Toast;

/**
 * Receives an app's "Add to Home screen" shortcut (for example a smart-home routine) and files it under the
 * utility bubble's quick commands, where a tap runs it. Home has no icon grid to drop it on.
 */
public final class PinShortcutActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            LauncherApps.PinItemRequest request=getSystemService(LauncherApps.class).getPinItemRequest(getIntent());
            ShortcutInfo info=request==null || request.getRequestType()!=LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT || !request.isValid()
                    ? null : request.getShortcutInfo();
            if(info==null) Toast.makeText(this,"Fold Paper can only keep app shortcuts, not widgets, from here.",Toast.LENGTH_LONG).show();
            else if(request.accept()) {
                CharSequence label=info.getShortLabel()!=null ? info.getShortLabel() : info.getLongLabel();
                QuickCommands.addShortcut(this,info.getPackage(),info.getId(),label==null ? info.getId() : label.toString());
                Toast.makeText(this,"Added to quick commands on the bubble",Toast.LENGTH_LONG).show();
            }
        } catch(RuntimeException refused) {
            Toast.makeText(this,"That shortcut could not be added.",Toast.LENGTH_LONG).show();
        }
        finish();
    }
}
