package dev.foldlauncher;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.LauncherApps;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One catalog for every home pane. Main-thread state; package/icon and save work on IO. */
final class AppCatalogStore {
    record Snapshot(List<AppCatalog.App> apps,boolean complete) {
        Snapshot {apps=List.copyOf(apps);}
    }
    interface Listener {void changed(Snapshot snapshot);}
    private static AppCatalogStore instance;
    static AppCatalogStore get(Context context) {
        if(instance==null) instance=new AppCatalogStore((Application)context.getApplicationContext());
        return instance;
    }
    private final Application context;
    private final SharedPreferences preferences;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final Set<Listener> observers=new LinkedHashSet<>();
    private Snapshot snapshot;
    private boolean loading,refreshAgain;
    private final Runnable scan=this::load;
    private final Runnable save=this::persist;
    private void persist() {
        List<AppCatalog.App> apps=snapshot.apps();
        io.execute(()->HomeIconCache.write(context,preferences,apps));
    }
    private final SharedPreferences.OnSharedPreferenceChangeListener pinsChanged=(prefs,key)->{
        if("pins".equals(key) && snapshot.complete()) saveSoon();
    };
    private final LauncherApps.Callback packages=new LauncherApps.Callback() {
        @Override public void onPackageRemoved(String name,UserHandle user) {refresh();}
        @Override public void onPackageAdded(String name,UserHandle user) {refresh();}
        @Override public void onPackageChanged(String name,UserHandle user) {refresh();}
        @Override public void onPackagesAvailable(String[] names,UserHandle user,boolean replacing) {refresh();}
        @Override public void onPackagesUnavailable(String[] names,UserHandle user,boolean replacing) {refresh();}
        @Override public void onPackagesSuspended(String[] names,UserHandle user) {refresh();}
        @Override public void onPackagesUnsuspended(String[] names,UserHandle user) {refresh();}
    };
    private final BroadcastReceiver profiles=new BroadcastReceiver() {
        @Override public void onReceive(Context context,Intent intent) {refresh();}
    };

    private AppCatalogStore(Application context) {
        this.context=context;preferences=context.getSharedPreferences("launcher",Context.MODE_PRIVATE);
        // A bounded home-only snapshot supplies the very first frame after process death.
        snapshot=new Snapshot(HomeIconCache.read(context,preferences),false);
        context.getSystemService(LauncherApps.class).registerCallback(packages,main);
        IntentFilter filter=new IntentFilter();
        filter.addAction(Intent.ACTION_MANAGED_PROFILE_ADDED);
        filter.addAction(Intent.ACTION_MANAGED_PROFILE_REMOVED);
        filter.addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE);
        filter.addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE);
        filter.addAction(Intent.ACTION_MANAGED_PROFILE_UNLOCKED);
        filter.addAction(Intent.ACTION_LOCALE_CHANGED);
        if(android.os.Build.VERSION.SDK_INT>=33) context.registerReceiver(profiles,filter,Context.RECEIVER_NOT_EXPORTED);
        else context.registerReceiver(profiles,filter);
        preferences.registerOnSharedPreferenceChangeListener(pinsChanged);
    }
    Snapshot current() {return snapshot;}
    void observe(Listener listener) {observers.add(listener);}
    void removeObserver(Listener listener) {observers.remove(listener);}
    void ensureLoaded() {if(!snapshot.complete() && !loading) {main.removeCallbacks(scan);main.post(scan);}}
    void refresh() {
        if(loading) {refreshAgain=true;return;}
        main.removeCallbacks(scan);main.postDelayed(scan,100);
    }
    private void load() {
        if(loading) return;
        loading=true;
        io.execute(()->{
            List<AppCatalog.App> loaded;
            try {loaded=AppCatalog.load(context,preferences);}
            catch(RuntimeException error) {
                main.post(()->{loading=false;if(refreshAgain) {refreshAgain=false;refresh();}});
                return; // Retain visible icons on a transient package-service failure.
            }
            Snapshot result=new Snapshot(loaded,true);
            main.post(()->{
                loading=false;snapshot=result;
                for(Listener observer:new ArrayList<>(observers)) observer.changed(snapshot);
                saveSoon();
                if(refreshAgain) {refreshAgain=false;refresh();}
            });
        });
    }
    private void saveSoon() {main.removeCallbacks(save);main.postDelayed(save,150);}
}
