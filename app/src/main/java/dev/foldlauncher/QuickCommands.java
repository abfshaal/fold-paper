package dev.foldlauncher;

import android.accessibilityservice.AccessibilityService;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.view.WindowManager;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/**
 * Shortcuts that apps offer through "Add to Home screen" (a smart-home routine, say), kept in a list that the
 * utility bubble can open over any app. They arrive through PinShortcutActivity and run directly in their own app.
 */
final class QuickCommands {
    static final String SHORTCUTS="quickShortcuts";
    /** A pinned app shortcut kept as a quick command. */
    record Shortcut(String pkg,String id,String label) {}
    private QuickCommands() {}

    static List<Shortcut> shortcuts(Context context) {
        List<Shortcut> shortcuts=new ArrayList<>();
        for(String line:HomeAppearance.prefs(context).getString(SHORTCUTS,"").split("\n")) {
            String[] parts=line.split("\t",3);
            if(parts.length==3) shortcuts.add(new Shortcut(parts[0],parts[1],parts[2]));
        }
        return shortcuts;
    }
    private static void saveShortcuts(Context context,List<Shortcut> shortcuts) {
        List<String> lines=new ArrayList<>();
        for(Shortcut shortcut:shortcuts) lines.add(shortcut.pkg()+"\t"+shortcut.id()+"\t"+shortcut.label().replace('\t',' ').replace('\n',' '));
        HomeAppearance.prefs(context).edit().putString(SHORTCUTS,String.join("\n",lines)).apply();
    }
    static void addShortcut(Context context,String pkg,String id,String label) {
        List<Shortcut> shortcuts=shortcuts(context);
        shortcuts.removeIf(old->old.pkg().equals(pkg) && old.id().equals(id));
        shortcuts.add(new Shortcut(pkg,id,label));saveShortcuts(context,shortcuts);
    }
    static void removeShortcut(Context context,Shortcut shortcut) {
        List<Shortcut> shortcuts=shortcuts(context);
        shortcuts.removeIf(old->old.pkg().equals(shortcut.pkg()) && old.id().equals(shortcut.id()));
        saveShortcuts(context,shortcuts);
        // Tell the system this launcher no longer keeps it: pin only what is left from that app.
        List<String> kept=new ArrayList<>();
        for(Shortcut other:shortcuts) if(other.pkg().equals(shortcut.pkg())) kept.add(other.id());
        try {context.getSystemService(android.content.pm.LauncherApps.class).pinShortcuts(shortcut.pkg(),kept,android.os.Process.myUserHandle());}
        catch(RuntimeException notHome) {/* Only the current home app may change pins; the list is already updated. */}
    }
    private static void runShortcut(Context context,Shortcut shortcut) {
        try {context.getSystemService(android.content.pm.LauncherApps.class).startShortcut(shortcut.pkg(),shortcut.id(),null,null,android.os.Process.myUserHandle());}
        catch(RuntimeException gone) {Toast.makeText(context,"“"+shortcut.label()+"” is no longer available. Remove it in Fold Paper settings.",Toast.LENGTH_LONG).show();}
    }

    /** The list, from home or from the utility bubble (then in the accessibility overlay layer, over any app). */
    static void show(Context context) {
        List<Shortcut> shortcuts=shortcuts(context);
        Intent edit=new Intent(context,SettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        AlertDialog.Builder builder=new AlertDialog.Builder(context,android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Quick commands")
                .setNeutralButton("Edit",(dialog,which)->context.startActivity(edit)).setNegativeButton("Close",null);
        List<String> labels=new ArrayList<>();
        for(Shortcut shortcut:shortcuts) labels.add(shortcut.label());
        if(labels.isEmpty()) builder.setMessage("No commands yet. In any app that offers it, choose “Add to Home screen” and pick Fold Paper’s quick commands.");
        else builder.setItems(labels.toArray(new String[0]),(dialog,which)->runShortcut(context,shortcuts.get(which)));
        AlertDialog menu=builder.create();
        if(context instanceof AccessibilityService) menu.getWindow().setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY);
        menu.show();
    }

}
