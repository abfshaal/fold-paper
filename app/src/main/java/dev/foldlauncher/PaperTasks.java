package dev.foldlauncher;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * A short to-do list kept on home. Tasks live in the "launcher" preferences (so backups carry them) and home
 * redraws through its preference listener whenever the list changes. Finished tasks stay, struck through,
 * until cleared, so a slip of the thumb can be undone.
 */
final class PaperTasks {
    static final String KEY="paperTasks",SWIPE="swipeRightTasks";
    /** Typed into search, these add a task: "t call the bank", "todo …", "task …", "+ …". */
    private static final Pattern COMMAND=Pattern.compile("^(?:t|todo|task|\\+)\\s+(\\S.*)$",Pattern.CASE_INSENSITIVE);
    record Task(long id,String text,boolean done) {}
    private PaperTasks() {}

    static List<Task> all(Context context) {
        List<Task> tasks=new ArrayList<>();
        try {
            JSONArray rows=new JSONArray(HomeAppearance.prefs(context).getString(KEY,"[]"));
            for(int i=0;i<rows.length();i++) {
                JSONObject row=rows.getJSONObject(i);
                tasks.add(new Task(row.getLong("id"),row.getString("text"),row.optBoolean("done")));
            }
        } catch(JSONException corrupt) {tasks.clear();}
        return tasks;
    }
    static List<Task> open(Context context) {
        List<Task> open=all(context);open.removeIf(Task::done);return open;
    }
    private static void save(Context context,List<Task> tasks) {
        JSONArray rows=new JSONArray();
        try {for(Task task:tasks) rows.put(new JSONObject().put("id",task.id()).put("text",task.text()).put("done",task.done()));}
        catch(JSONException impossible) {return;}
        HomeAppearance.prefs(context).edit().putString(KEY,rows.toString()).apply();
    }
    static void add(Context context,String text) {
        text=text.trim();if(text.isEmpty()) return;
        List<Task> tasks=all(context);
        long id=System.currentTimeMillis();
        for(Task task:tasks) id=Math.max(id,task.id()+1);
        tasks.add(new Task(id,text,false));save(context,tasks);
    }
    static void toggle(Context context,long id) {
        List<Task> tasks=all(context);
        for(int i=0;i<tasks.size();i++) if(tasks.get(i).id()==id) tasks.set(i,new Task(id,tasks.get(i).text(),!tasks.get(i).done()));
        save(context,tasks);
    }
    static void remove(Context context,long id) {
        List<Task> tasks=all(context);tasks.removeIf(task->task.id()==id);save(context,tasks);
    }
    static void clearDone(Context context) {
        List<Task> tasks=all(context);tasks.removeIf(Task::done);save(context,tasks);
    }

    /** The task a search query asks to add, or null when the query is an ordinary search. */
    static String command(String query) {
        Matcher matcher=COMMAND.matcher(query.trim());
        return matcher.matches() ? matcher.group(1).trim() : null;
    }

    /** The full list on a sheet of paper at the bottom of the screen, with the field for a new task by the thumb. */
    static void show(Context context,boolean keyboard) {
        float density=context.getResources().getDisplayMetrics().density;
        PaperSheet.show(context,"Tasks","Add a task","New task",keyboard,(list,again)->{
            List<Task> tasks=all(context);
            boolean anyDone=false;
            for(Task task:tasks) if(!task.done()) list.addView(row(context,task,again));
            for(Task task:tasks) anyDone|=task.done();
            if(tasks.isEmpty()) {
                TextView empty=Paper.sans(context,"Nothing waiting. Type below and press Enter; in search, “t call the bank” does the same.",14,Paper.MUTED,false);
                empty.setPadding(0,Math.round(14*density),0,Math.round(14*density));list.addView(empty);
            }
            if(anyDone) {
                list.addView(PaperSheet.section(context,"Finished","Clear",()->{clearDone(context);again.run();}));
                for(Task task:tasks) if(task.done()) list.addView(row(context,task,again));
            }
        },text->add(context,text));
    }

    private static View row(Context context,Task task,Runnable changed) {
        float density=context.getResources().getDisplayMetrics().density;
        LinearLayout row=new LinearLayout(context);row.setGravity(Gravity.CENTER_VERTICAL);row.setMinimumHeight(Math.round(52*density));
        row.setBackground(Paper.ruled(context,Paper.RULE,Math.round(density)));
        View ring=new View(context);
        ring.setBackground(task.done() ? Paper.fill(Paper.ACCENT,11*density) : Paper.outline(Paper.INK,Math.round(1.5f*density),11*density));
        row.addView(ring,new LinearLayout.LayoutParams(Math.round(22*density),Math.round(22*density)));
        TextView text=Paper.serif(context,task.text(),20,300);
        text.setPadding(Math.round(14*density),Math.round(10*density),0,Math.round(10*density));
        if(task.done()) {text.setTextColor(Paper.MUTED);text.setPaintFlags(text.getPaintFlags()|Paint.STRIKE_THRU_TEXT_FLAG);}
        row.addView(text,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        row.setContentDescription((task.done() ? "Finished, tap to reopen: " : "To do, tap to finish: ")+task.text());
        row.setOnClickListener(v->{toggle(context,task.id());changed.run();});
        row.setOnLongClickListener(v->{
            remove(context,task.id());changed.run();
            android.widget.Toast.makeText(context,"Task deleted",android.widget.Toast.LENGTH_SHORT).show();return true;
        });
        return row;
    }
}
