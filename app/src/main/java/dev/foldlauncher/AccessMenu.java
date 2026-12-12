package dev.foldlauncher;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.AccessibilityService;
import android.app.AlertDialog;
import android.content.Context;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.provider.Settings;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Home's accessibility menu: the services behind Samsung's Side + Volume up shortcut, switched on and off
 * from a swipe. Switching needs WRITE_SECURE_SETTINGS, granted once over adb; without it the menu opens
 * Android's Accessibility settings instead.
 */
final class AccessMenu {
    private static final String ENABLED=Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES;
    private static final String SHORTCUT="accessibility_direct_access_target_service"; // Samsung's Side + Volume up targets.
    private AccessMenu() {}

    /** From home, or from the accessibility service (the dialog then sits in its overlay layer, over any app). */
    static void show(Context activity) {
        Map<ComponentName,String> services=targets(activity);
        Intent settings=new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if(services.isEmpty() || activity.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS")!=PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(activity,"Switching services from home needs a one-time adb grant. Opening Accessibility settings.",Toast.LENGTH_LONG).show();
            activity.startActivity(settings);return;
        }
        ContentResolver resolver=activity.getContentResolver();
        List<ComponentName> order=new ArrayList<>(services.keySet());
        Set<ComponentName> on=enabled(resolver);
        boolean[] checked=new boolean[order.size()];
        for(int index=0;index<checked.length;index++) checked[index]=on.contains(order.get(index));
        AlertDialog menu=new AlertDialog.Builder(activity,android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Accessibility")
                .setMultiChoiceItems(services.values().toArray(new String[0]),checked,(dialog,which,value)->{
                    try {set(resolver,order.get(which),value);}
                    catch(SecurityException denied) {Toast.makeText(activity,"Android refused the change.",Toast.LENGTH_SHORT).show();}
                })
                .setNeutralButton("Settings",(dialog,which)->activity.startActivity(settings))
                .setPositiveButton("Done",null).create();
        if(activity instanceof AccessibilityService) menu.getWindow().setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY);
        menu.show();
    }

    /** Shortcut targets that are installed services, in shortcut order; every sideloaded or store service when there are none. */
    private static Map<ComponentName,String> targets(Context activity) {
        PackageManager packages=activity.getPackageManager();
        Map<ComponentName,String> installed=new LinkedHashMap<>(),result=new LinkedHashMap<>();
        Set<ComponentName> system=new LinkedHashSet<>();
        for(AccessibilityServiceInfo info:activity.getSystemService(AccessibilityManager.class).getInstalledAccessibilityServiceList()) {
            ServiceInfo service=info.getResolveInfo().serviceInfo;
            ComponentName name=new ComponentName(service.packageName,service.name);
            installed.put(name,info.getResolveInfo().loadLabel(packages).toString());
            if((service.applicationInfo.flags&ApplicationInfo.FLAG_SYSTEM)!=0) system.add(name);
        }
        String shortcut=null;
        try {shortcut=Settings.Secure.getString(activity.getContentResolver(),SHORTCUT);}
        catch(SecurityException hidden) {/* Not readable on this build; list installed services instead. */}
        for(ComponentName name:parse(shortcut)) if(installed.containsKey(name)) result.put(name,installed.get(name));
        if(result.isEmpty()) for(Map.Entry<ComponentName,String> entry:installed.entrySet())
            if(!system.contains(entry.getKey())) result.put(entry.getKey(),entry.getValue());
        return result;
    }

    private static Set<ComponentName> enabled(ContentResolver resolver) {return parse(Settings.Secure.getString(resolver,ENABLED));}

    private static Set<ComponentName> parse(String value) {
        Set<ComponentName> names=new LinkedHashSet<>();
        if(value!=null) for(String part:value.split(":")) {
            ComponentName name=ComponentName.unflattenFromString(part);
            if(name!=null) names.add(name);
        }
        return names;
    }

    private static void set(ContentResolver resolver,ComponentName service,boolean on) {
        Set<ComponentName> names=enabled(resolver);
        if(on ? !names.add(service) : !names.remove(service)) return;
        List<String> flat=new ArrayList<>();
        for(ComponentName name:names) flat.add(name.flattenToString());
        Settings.Secure.putString(resolver,ENABLED,String.join(":",flat));
        if(on) Settings.Secure.putInt(resolver,Settings.Secure.ACCESSIBILITY_ENABLED,1);
    }
}
