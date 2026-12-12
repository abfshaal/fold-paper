package dev.foldlauncher;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.function.IntConsumer;

/** A task picker in one overlay window. It never takes a full-display window or dims the survivor. */
final class PaneRecentsView extends LinearLayout {
    private final Runnable close;

    PaneRecentsView(Context context, Bundle snapshot, Runnable close, IntConsumer select) {
        super(context); this.close=close;
        int side=snapshot.getInt("side"), current=snapshot.getInt("target");
        setOrientation(VERTICAL); setPadding(dp(16),dp(24),dp(16),dp(16));
        setFocusableInTouchMode(true);
        setContentDescription("Recent apps in "+(side==0 ? "left" : "right")+" half");
        GradientDrawable background=new GradientDrawable();background.setColor(Color.rgb(17,24,36));
        background.setCornerRadius(dp(20));setBackground(background);
        LinearLayout header=new LinearLayout(context);header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=text("Recent apps",22);title.setTypeface(null,Typeface.BOLD);
        header.addView(title,new LinearLayout.LayoutParams(0,dp(56),1));
        Button dismiss=new Button(context);dismiss.setText("Close");dismiss.setContentDescription("Close recent apps");
        dismiss.setOnClickListener(v->close.run());header.addView(dismiss,new LinearLayout.LayoutParams(dp(88),dp(48)));
        addView(header);
        ArrayList<Entry> entries=new ArrayList<>();
        int[] tasks=snapshot.getIntArray("tasks");String[] components=snapshot.getStringArray("components");
        if(tasks!=null && components!=null && tasks.length==components.length) {
            PackageManager packages=context.getPackageManager();
            for(int i=0;i<tasks.length;i++) {
                ComponentName component=ComponentName.unflattenFromString(components[i]);
                if(component==null) continue;
                try {
                    ApplicationInfo app=packages.getApplicationInfo(component.getPackageName(),0);
                    entries.add(new Entry(tasks[i],app,packages.getApplicationLabel(app).toString()));
                } catch(PackageManager.NameNotFoundException removed) { /* A package can disappear between query and display. */ }
            }
        }
        if(entries.isEmpty()) {
            TextView empty=text("No recent apps available for this half",16);
            empty.setGravity(Gravity.CENTER);addView(empty,new LinearLayout.LayoutParams(-1,0,1));
        } else {
            ListView list=new ListView(context);list.setDivider(null);list.setClipToPadding(false);
            list.setPadding(0,dp(8),0,0);list.setContentDescription("Recent app list");
            list.setAdapter(new BaseAdapter() {
                @Override public int getCount() { return entries.size(); }
                @Override public Object getItem(int position) { return entries.get(position); }
                @Override public long getItemId(int position) { return entries.get(position).task; }
                @Override public boolean hasStableIds() { return true; }
                @Override public View getView(int position,View convert,ViewGroup parent) {
                    LinearLayout row;
                    if(convert instanceof LinearLayout recycled) row=recycled;
                    else {
                        row=new LinearLayout(context);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(12),0,dp(12),0);
                        row.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1,dp(80)));
                        ImageView icon=new ImageView(context);icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                        row.addView(icon,new LinearLayout.LayoutParams(dp(44),dp(44)));
                        LinearLayout labels=new LinearLayout(context);labels.setOrientation(VERTICAL);labels.setPadding(dp(16),0,0,0);
                        labels.addView(text("",17));labels.addView(text("",12));
                        row.addView(labels,new LinearLayout.LayoutParams(0,-2,1));
                    }
                    Entry entry=entries.get(position);
                    ((ImageView)row.getChildAt(0)).setImageDrawable(context.getPackageManager().getApplicationIcon(entry.app));
                    LinearLayout labels=(LinearLayout)row.getChildAt(1);
                    ((TextView)labels.getChildAt(0)).setText(entry.label);
                    TextView detail=(TextView)labels.getChildAt(1);detail.setText(entry.task==current ? "Current app" : "");
                    detail.setVisibility(entry.task==current ? VISIBLE : GONE);
                    row.setContentDescription("Open "+entry.label+" in "+(side==0 ? "left" : "right")+" half");
                    return row;
                }
            });
            list.setOnItemClickListener((parent,view,position,id)->{list.setEnabled(false);select.accept(entries.get(position).task);});
            addView(list,new LinearLayout.LayoutParams(-1,0,1));
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if(event.getKeyCode()==KeyEvent.KEYCODE_BACK || event.getKeyCode()==KeyEvent.KEYCODE_ESCAPE) {
            if(event.getAction()==KeyEvent.ACTION_UP) close.run();return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private TextView text(String value,int size) {
        TextView view=new TextView(getContext());view.setText(value);view.setTextSize(size);
        view.setTextColor(Color.rgb(231,239,251));view.setGravity(Gravity.CENTER_VERTICAL);return view;
    }
    private int dp(float value) { return Math.round(value*getResources().getDisplayMetrics().density); }
    private record Entry(int task,ApplicationInfo app,String label) {}
}
