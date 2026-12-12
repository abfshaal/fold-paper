package dev.foldlauncher;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.LauncherApps;
import android.content.pm.LauncherActivityInfo;
import android.graphics.drawable.Drawable;
import android.os.Process;
import android.os.UserHandle;
import android.os.UserManager;
import java.util.ArrayList;
import java.util.List;

final class AppCatalog {
    static final class App implements AppSearch.Item {
        final ComponentName component;
        final String title;
        final Drawable icon;
        final UserHandle user;
        final long profileSerial;
        final boolean work, paused;
        private final int launches;
        private final long lastOpened;

        App(ComponentName component, String title, Drawable icon, UserHandle user,
                long profileSerial, boolean paused, int launches, long lastOpened) {
            this.component = component;
            this.title = title;
            this.icon = icon;
            this.user = user;
            this.profileSerial = profileSerial;
            this.work = !user.equals(Process.myUserHandle());
            this.paused = paused;
            this.launches = launches;
            this.lastOpened = lastOpened;
        }
        public String label() { return title; }
        // Preserve existing personal pins/counts; serials survive user-ID reuse.
        public String id() { return identity(component, profileSerial, work); }
        public int launches() { return launches; }
        public long lastOpened() { return lastOpened; }
        String displayTitle() { return title + (work ? " · Work" : ""); }
    }

    private static String identity(ComponentName component, long serial, boolean work) {
        return (work ? "profile:" + serial + ":" : "") + component.flattenToString();
    }

    static List<App> load(Context context, SharedPreferences preferences) {
        LauncherApps launcher = context.getSystemService(LauncherApps.class);
        UserManager users = context.getSystemService(UserManager.class);
        List<App> apps = new ArrayList<>();
        for (UserHandle user : launcher.getProfiles()) {
            boolean work = !user.equals(Process.myUserHandle());
            long serial = users.getSerialNumberForUser(user);
            if (work && serial < 0) continue; // Profile was removed during the query.
            try {
                boolean paused = work && users.isQuietModeEnabled(user);
                for (LauncherActivityInfo info : launcher.getActivityList(null, user)) {
                    ComponentName component = info.getComponentName();
                    if (component.getPackageName().equals(context.getPackageName())) continue;
                    try {
                        String id = identity(component, serial, work);
                        apps.add(new App(component, info.getLabel().toString(), info.getBadgedIcon(0),
                                user, serial, paused, preferences.getInt("launches:" + id, 0),
                                preferences.getLong("lastOpened:" + id, 0)));
                    } catch (RuntimeException ignored) {
                        // A package may disappear while its label/icon is loaded.
                    }
                }
            } catch (SecurityException | IllegalStateException ignored) {
                // A removed, locked, or inaccessible profile must not hide personal apps.
            }
        }
        return AppSearch.rank(apps, "");
    }

    /** Usage changes need no package, label or icon queries. */
    static List<App> withUsage(List<App> apps, SharedPreferences preferences) {
        List<App> result=new ArrayList<>(apps.size());
        for(App app:apps) result.add(new App(app.component,app.title,app.icon,app.user,
                app.profileSerial,app.paused,preferences.getInt("launches:"+app.id(),0),
                preferences.getLong("lastOpened:"+app.id(),0)));
        return AppSearch.rank(result,"");
    }

    private AppCatalog() {}
}
