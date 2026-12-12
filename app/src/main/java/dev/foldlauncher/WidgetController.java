package dev.foldlauncher;

import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Owns widget IDs, permission/configuration flows, and cancellation cleanup. */
final class WidgetController {
    private static final int HOST_ID = 1024;
    private static final int BIND = 601;
    private static final int CONFIGURE = 602;
    private static final int NONE = AppWidgetManager.INVALID_APPWIDGET_ID;
    private static AppWidgetHost sharedHost;
    private static int listeningActivities;
    private final Activity activity;
    private final SharedPreferences preferences;
    private final AppWidgetHost host;
    private final AppWidgetManager manager;
    private final java.util.function.IntConsumer changed;
    private int pending;

    WidgetController(Activity activity, SharedPreferences preferences, java.util.function.IntConsumer changed) {
        this.activity = activity;
        this.preferences = preferences;
        this.changed = changed;
        if (sharedHost == null) sharedHost = new AppWidgetHost(activity.getApplicationContext(), HOST_ID);
        host = sharedHost;
        manager = AppWidgetManager.getInstance(activity);
        pending = preferences.getInt("pendingWidget", NONE);
    }

    void start() { if (listeningActivities++ == 0) host.startListening(); }
    void stop() { if (--listeningActivities == 0) host.stopListening(); }

    List<Integer> ids() {
        List<Integer> valid = new ArrayList<>();
        for (String value : preferences.getStringSet("widgets", Set.of())) {
            try {
                int id = Integer.parseInt(value);
                if (manager.getAppWidgetInfo(id) != null) valid.add(id);
                else remove(id);
            } catch (NumberFormatException ignored) {}
        }
        valid.sort(Integer::compareTo);
        return valid;
    }

    AppWidgetProviderInfo info(int id) { return manager.getAppWidgetInfo(id); }

    AppWidgetHostView view(int id) {
        AppWidgetProviderInfo info = info(id);
        return info == null ? null : host.createView(activity, id, info);
    }

    void choose(Runnable addClock) {
        if (pending != NONE) cancelPending();
        List<AppWidgetProviderInfo> providers = new ArrayList<>(manager.getInstalledProviders());
        providers.sort(Comparator.comparing(p -> p.loadLabel(activity.getPackageManager()),
                String.CASE_INSENSITIVE_ORDER));
        // A null addClock means the host always shows its own clock, so there is no built-in entry.
        int first=addClock==null ? 0 : 1;
        String[] names=new String[providers.size()+first];if(first==1) names[0]="Clock · built in";
        for(int i=0;i<providers.size();i++) names[i+first]=providers.get(i).loadLabel(activity.getPackageManager());
        if (names.length == 0) {
            new AlertDialog.Builder(activity).setMessage("No widgets are available in this profile.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        new AlertDialog.Builder(activity).setTitle("Add a widget").setItems(names, (dialog, position) -> {
            if(position<first) {addClock.run();return;}
            AppWidgetProviderInfo provider = providers.get(position-first);
            pending = host.allocateAppWidgetId();
            preferences.edit().putInt("pendingWidget", pending).apply();
            try {
                if (manager.bindAppWidgetIdIfAllowed(pending, provider.provider)) configure();
                else activity.startActivityForResult(new Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pending)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, provider.provider), BIND);
            } catch (ActivityNotFoundException | SecurityException error) {
                cancelPending();
                explainUnavailable();
            }
        }).setNegativeButton("Cancel", null).show();
    }

    boolean result(int request, int result) {
        if (request != BIND && request != CONFIGURE) return false;
        if (pending == NONE) return true;
        if (result != Activity.RESULT_OK || manager.getAppWidgetInfo(pending) == null) cancelPending();
        else if (request == BIND) configure();
        else commit();
        return true;
    }

    private void configure() {
        AppWidgetProviderInfo info = info(pending);
        if (info == null) { cancelPending(); return; }
        if (info.configure == null) { commit(); return; }
        try {
            host.startAppWidgetConfigureActivityForResult(activity, pending, 0, CONFIGURE, null);
        } catch (ActivityNotFoundException | SecurityException error) {
            cancelPending();
            explainUnavailable();
        }
    }

    private void commit() {
        Set<String> ids = new LinkedHashSet<>(preferences.getStringSet("widgets", Set.of()));
        ids.add(Integer.toString(pending));
        preferences.edit().putStringSet("widgets", ids).remove("pendingWidget").apply();
        int added=pending;pending = NONE;
        changed.accept(added);
    }

    void remove(int id) {
        host.deleteAppWidgetId(id);
        Set<String> ids = new LinkedHashSet<>(preferences.getStringSet("widgets", Set.of()));
        ids.remove(Integer.toString(id));
        preferences.edit().putStringSet("widgets", ids).apply();
    }

    private void cancelPending() {
        if (pending != NONE) host.deleteAppWidgetId(pending);
        pending = NONE;
        preferences.edit().remove("pendingWidget").apply();
    }

    private void explainUnavailable() {
        new AlertDialog.Builder(activity).setMessage("This widget could not be added. Try another widget.")
                .setPositiveButton("OK", null).show();
    }
}
