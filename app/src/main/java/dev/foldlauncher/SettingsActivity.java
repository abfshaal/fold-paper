package dev.foldlauncher;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.role.RoleManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** Every option on one page of paper. Changes save immediately; home redraws through its preference listener. */
public final class SettingsActivity extends Activity {
    /** Result extra for the launcher: an editing step to start once settings close. */
    static final String ACTION="homeAction";
    static final int EDIT=1,ADD_WIDGET=3;
    private static final int EXPORT=91,IMPORT=92;
    private SharedPreferences prefs;
    private ScrollView scroll;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs=HomeAppearance.prefs(this);
        scroll=new ScrollView(this);scroll.setClipToPadding(false);scroll.setVerticalScrollBarEnabled(false);
        scroll.setBackgroundColor(Paper.PAPER);
        scroll.setOnApplyWindowInsetsListener((view,insets)->{
            android.graphics.Insets safe=insets.getInsets(android.view.WindowInsets.Type.systemBars()
                    |android.view.WindowInsets.Type.displayCutout()|android.view.WindowInsets.Type.ime());
            scroll.setPadding(safe.left,safe.top,safe.right,safe.bottom);return insets;
        });
        setContentView(scroll);
        render();
    }

    // Notification access is granted in system settings; reflect it on return.
    @Override protected void onResume() {super.onResume();render();}

    private void render() {
        int y=scroll.getScrollY();
        scroll.removeAllViews();
        LinearLayout page=column();page.setPadding(dp(22),dp(16),dp(22),dp(32));
        FrameLayout center=new FrameLayout(this);
        center.addView(page,new FrameLayout.LayoutParams(Math.min(dp(640),getResources().getDisplayMetrics().widthPixels),-2,Gravity.CENTER_HORIZONTAL));
        scroll.addView(center);
        LinearLayout header=row();header.setBackground(Paper.ruled(this,Paper.INK,dp(3)));header.setPadding(0,0,0,dp(8));
        header.addView(Paper.serif(this,"Settings",34,600),new LinearLayout.LayoutParams(0,dp(56),1));
        header.addView(pill("Close",false,this::finish),new LinearLayout.LayoutParams(-2,dp(44)));
        page.addView(header);

        LinearLayout home=section(page,"Home");
        LinearLayout quick=row();
        quick.addView(pill("Edit home apps",true,()->finishWith(EDIT)),new LinearLayout.LayoutParams(0,dp(48),1));
        LinearLayout.LayoutParams second=new LinearLayout.LayoutParams(0,dp(48),1);second.leftMargin=dp(8);
        quick.addView(pill("Add a widget",false,()->finishWith(ADD_WIDGET)),second);
        home.addView(quick,spaced(fullWidth(48),4));
        textSetting(home,"Masthead title","Leave empty to hide it",LauncherActivity.TITLE,prefs.getString(LauncherActivity.TITLE,"The Fold"));
        note(home,"Home never scrolls. It holds up to "+PaperHomeEditor.MAX_APPS+" apps unfolded; folded, it shows the first "+PaperHomeEditor.COVER_APPS+" that fit.");

        LinearLayout look=section(page,"Wallpaper");
        link(look,"Choose wallpaper","A picture behind home, or plain paper. Light pictures get a paper veil, dark ones are dimmed. Preview before you save.",
                ()->startActivity(new Intent(this,WallpaperActivity.class)));

        LinearLayout icons=section(page,"Icons");
        Switch line=new Switch(this);line.setText("Line-art icons");Paper.sans(line,16,Paper.INK,false);
        line.setChecked(LineIcons.on(prefs));
        line.setOnCheckedChangeListener((button,checked)->prefs.edit().putString(LineIcons.STYLE,checked ? "line" : "original").apply());
        icons.addView(line,fullWidth(52));
        note(icons,"Redraws every app icon as its outlines in one colour, to match a line-drawn wallpaper. Off shows the apps' own icons.");

        LinearLayout notes=section(page,"Notification lines");
        toggle(notes,"Show the newest notification under its app",LauncherActivity.NOTES,true);
        boolean allowed=PaperNotifications.allowed(this);
        link(notes,allowed ? "Notification access is on" : "Allow notification access",
                allowed ? "Fold Paper reads notification titles to show them on home. Nothing is stored or sent."
                        : "Needed for the red lines under apps. Fold Paper only shows them; nothing is stored or sent. "
                        + "If Android says the setting is restricted, open App info, tap ⋮ and choose Allow restricted settings.",
                ()->{
                    try { startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); }
                    catch (android.content.ActivityNotFoundException missing) {
                        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.fromParts("package",getPackageName(),null)));
                    }
                });

        LinearLayout gestures=section(page,"Gestures");
        toggle(gestures,"Swipe down anywhere to search",HomeAppearance.SWIPE_SEARCH,true);
        note(gestures,"Enter opens the top result. Unfolded, the top result also offers full screen, beside home, or either half.");
        toggle(gestures,"Swipe left or up for the accessibility menu (needs a one-time adb grant)",HomeAppearance.SWIPE_MENU,false);
        note(gestures,"The same services as Side + Volume up, switched on and off from home.");
        toggle(gestures,"Swipe right for tasks",PaperTasks.SWIPE,true);
        note(gestures,"Today's tasks sit beside the clock. Tap a ring to finish one, or type “t call the bank” in search to add one.");
        toggle(gestures,"Floating utility bubble",HomeAppearance.BUBBLE,true);
        note(gestures,"A bubble over every app: drag it anywhere, tap it for screenshot, flashlight, the accessibility menu, notifications and lock. Needs Fold Paper pane controls on in Accessibility.");
        toggle(gestures,"Double tap an app to open it beside home",HomeAppearance.DOUBLE_TAP,true);
        note(gestures,"Turning double tap off makes a single tap open apps instantly.");
        toggle(gestures,"Keep pop-up windows phone-sized (advanced, needs the adb watchdog)",ScalerKeeper.KEY,false);
        note(gestures,"Pop-ups are scaled by a helper that stops whenever the phone's debugging service restarts. With this on, Fold Paper turns Wireless debugging back on when needed (on Wi-Fi) so the Linux session can restart the helper.");

        LinearLayout commands=section(page,"Quick commands");
        note(commands,"Shortcuts from other apps land here: in an app that offers it (a smart-home routine, say), choose Add to Home screen. Run them from the floating bubble.");
        for(QuickCommands.Shortcut shortcut:QuickCommands.shortcuts(this))
            link(commands,shortcut.label(),"App shortcut · tap to remove",()->{QuickCommands.removeShortcut(this,shortcut);render();});

        LinearLayout system=section(page,"Panes, keyboard and system");
        link(system,"Pane controls","Minimise buttons, Shizuku or accessibility access",()->PaneControls.show(this));
        link(system,"Set as home app","Make Fold Paper your Home",this::requestHome);

        LinearLayout backup=section(page,"Backup");
        note(backup,"Saves home apps, these settings, keyboard and pane settings to a file. A file exported from Fold Launcher also works here: its keyboard settings come across, and its apps on home become your home list. Widgets are not included.");
        LinearLayout files=row();
        files.addView(pill("Export…",false,this::export),new LinearLayout.LayoutParams(0,dp(48),1));
        LinearLayout.LayoutParams importParams=new LinearLayout.LayoutParams(0,dp(48),1);importParams.leftMargin=dp(8);
        files.addView(pill("Import…",false,this::chooseImport),importParams);
        backup.addView(files,spaced(fullWidth(48),8));

        LinearLayout about=section(page,"About");
        note(about,"A quiet paper home for your Fold. Swipe down to search, press Enter to open the first app. Hold an app for its options; hold the paper to edit home. Fold Paper "+version()+".");
        scroll.post(()->scroll.scrollTo(0,y));
    }

    private void finishWith(int action) {setResult(RESULT_OK,new Intent().putExtra(ACTION,action));finish();}

    private void requestHome() {
        RoleManager roles=getSystemService(RoleManager.class);
        if(roles.isRoleAvailable(RoleManager.ROLE_HOME) && !roles.isRoleHeld(RoleManager.ROLE_HOME))
            startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME),701);
        else startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));
    }

    private void export() {
        String name="fold-paper-"+new java.text.SimpleDateFormat("yyyy-MM-dd",java.util.Locale.ROOT).format(new java.util.Date())+".json";
        try {startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json").putExtra(Intent.EXTRA_TITLE,name),EXPORT);}
        catch(android.content.ActivityNotFoundException missing) {toast("No file picker is available.");}
    }

    private void chooseImport() {
        try {startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"application/json","text/plain","application/octet-stream"}),IMPORT);}
        catch(android.content.ActivityNotFoundException missing) {toast("No file picker is available.");}
    }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        Uri uri=data==null ? null : data.getData();
        if(result!=RESULT_OK || uri==null) return;
        if(request==EXPORT) {
            try(java.io.OutputStream out=getContentResolver().openOutputStream(uri,"wt")) {
                SettingsBackup.write(this,out);toast("Settings exported.");
            } catch(Exception error) {toast("Could not export: "+error.getMessage());}
        } else if(request==IMPORT) {
            new AlertDialog.Builder(this).setTitle("Replace current settings?")
                    .setMessage("Your home apps and settings are replaced by the ones in this file. Widgets stay as they are.")
                    .setNegativeButton("Cancel",null).setPositiveButton("Import",(dialog,which)->{
                        try(java.io.InputStream in=getContentResolver().openInputStream(uri)) {
                            SettingsBackup.read(this,in);toast("Settings imported.");render();
                        } catch(Exception error) {toast("Could not import: "+error.getMessage());}
                    }).show();
        }
    }

    private String version() {
        try {return getPackageManager().getPackageInfo(getPackageName(),0).versionName;}
        catch(android.content.pm.PackageManager.NameNotFoundException impossible) {return "";}
    }

    // ---- Building blocks ----

    private LinearLayout section(LinearLayout page,String title) {
        TextView heading=Paper.label(this,title,Paper.ACCENT);heading.setPadding(0,dp(26),0,dp(6));
        heading.setBackground(Paper.ruled(this,Paper.INK,dp(1)));
        heading.setAccessibilityHeading(true);page.addView(heading);
        LinearLayout body=column();body.setPadding(0,dp(6),0,0);page.addView(body,fullWidth(-2));
        return body;
    }

    private void toggle(LinearLayout parent,String label,String key,boolean fallback) {
        Switch toggle=new Switch(this);toggle.setText(label);Paper.sans(toggle,16,Paper.INK,false);
        toggle.setChecked(prefs.getBoolean(key,fallback));
        toggle.setOnCheckedChangeListener((button,checked)->prefs.edit().putBoolean(key,checked).apply());
        parent.addView(toggle,fullWidth(52));
    }

    private void textSetting(LinearLayout parent,String label,String hint,String key,String value) {
        parent.addView(Paper.sans(this,label,16,Paper.INK,false),spaced(fullWidth(-2),14));
        EditText field=new EditText(this);field.setSingleLine(true);field.setText(value);field.setHint(hint);
        Paper.serif(field,22,300);field.setHintTextColor(0xFFA39B8D);field.setContentDescription(label);
        field.setBackground(Paper.ruled(this,Paper.RULE,dp(1)));
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count) {}
            @Override public void afterTextChanged(Editable text) {prefs.edit().putString(key,text.toString().trim()).apply();}
        });
        parent.addView(field,fullWidth(52));
    }

    private void link(LinearLayout parent,String title,String summary,Runnable action) {
        LinearLayout item=column();item.setPadding(0,dp(12),0,dp(12));
        item.addView(Paper.serif(this,title,21,400));
        TextView detail=Paper.sans(this,summary,13,Paper.MUTED,false);detail.setPadding(0,dp(4),0,0);item.addView(detail);
        item.setBackground(Paper.ruled(this,Paper.RULE,dp(1)));item.setOnClickListener(v->action.run());item.setContentDescription(title+", "+summary);
        parent.addView(item,fullWidth(-2));
    }

    private void note(LinearLayout parent,String value) {
        TextView note=Paper.sans(this,value,13,Paper.MUTED,false);note.setPadding(0,dp(6),0,dp(6));parent.addView(note);
    }

    private TextView pill(String label,boolean filled,Runnable action) {
        TextView button=Paper.sans(this,label,15,filled ? Paper.PAPER : Paper.INK,true);button.setGravity(Gravity.CENTER);button.setPadding(dp(16),0,dp(16),0);
        button.setBackground(Paper.pressable(filled ? Paper.fill(Paper.INK,dp(24)) : Paper.outline(Paper.INK,dp(1),dp(24)),dp(24)));
        button.setOnClickListener(v->action.run());
        return button;
    }

    private LinearLayout column() {LinearLayout view=new LinearLayout(this);view.setOrientation(LinearLayout.VERTICAL);return view;}
    private LinearLayout row() {LinearLayout view=new LinearLayout(this);view.setOrientation(LinearLayout.HORIZONTAL);view.setGravity(Gravity.CENTER_VERTICAL);return view;}
    private LinearLayout.LayoutParams fullWidth(int heightDp) {return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,heightDp<0 ? heightDp : dp(heightDp));}
    private LinearLayout.LayoutParams spaced(LinearLayout.LayoutParams params,int top) {params.topMargin=dp(top);return params;}
    private void toast(String message) {Toast.makeText(this,message,Toast.LENGTH_LONG).show();}
    private int dp(float value) {return Math.round(value*getResources().getDisplayMetrics().density);}
}
