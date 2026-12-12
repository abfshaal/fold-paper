package dev.foldlauncher;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Lines the user writes to themself as reminders for the day. A quote belongs to the day it was written
 * (or last brought back): home shows only today's, and older ones wait under "Earlier" in the sheet, where a
 * tap brings one back for today. Stored in the "launcher" preferences next to the tasks.
 */
final class PaperQuotes {
    static final String KEY="paperQuotes";
    /** Typed into search, these add a quote: "q slow is smooth", "quote …", or a line starting with a quote mark. */
    private static final Pattern COMMAND=Pattern.compile("^(?:(?:q|quote)\\s+|[\"“”]\\s*)(\\S.*)$",Pattern.CASE_INSENSITIVE);
    record Quote(long id,String text,long day) {}
    private PaperQuotes() {}

    private static long now() {return LocalDate.now().toEpochDay();}

    static List<Quote> all(Context context) {
        List<Quote> quotes=new ArrayList<>();
        try {
            JSONArray rows=new JSONArray(HomeAppearance.prefs(context).getString(KEY,"[]"));
            for(int i=0;i<rows.length();i++) {
                JSONObject row=rows.getJSONObject(i);
                quotes.add(new Quote(row.getLong("id"),row.getString("text"),row.getLong("day")));
            }
        } catch(JSONException corrupt) {quotes.clear();}
        return quotes;
    }
    static List<Quote> today(Context context) {
        long day=now();List<Quote> quotes=all(context);quotes.removeIf(quote->quote.day()!=day);return quotes;
    }
    private static void save(Context context,List<Quote> quotes) {
        JSONArray rows=new JSONArray();
        try {for(Quote quote:quotes) rows.put(new JSONObject().put("id",quote.id()).put("text",quote.text()).put("day",quote.day()));}
        catch(JSONException impossible) {return;}
        HomeAppearance.prefs(context).edit().putString(KEY,rows.toString()).apply();
    }
    static void add(Context context,String text) {
        text=text.trim();if(text.isEmpty()) return;
        List<Quote> quotes=all(context);
        long id=System.currentTimeMillis();
        for(Quote quote:quotes) id=Math.max(id,quote.id()+1);
        quotes.add(new Quote(id,text,now()));save(context,quotes);
    }
    /** Brings an earlier quote back for today, after the ones already there. */
    static void keep(Context context,long id) {
        List<Quote> quotes=all(context);
        for(int i=0;i<quotes.size();i++) if(quotes.get(i).id()==id) quotes.add(new Quote(id,quotes.remove(i).text(),now()));
        save(context,quotes);
    }
    static void remove(Context context,long id) {
        List<Quote> quotes=all(context);quotes.removeIf(quote->quote.id()==id);save(context,quotes);
    }
    static void clearEarlier(Context context) {
        long day=now();List<Quote> quotes=all(context);quotes.removeIf(quote->quote.day()!=day);save(context,quotes);
    }

    /** The quote a search query asks to add, or null when the query is an ordinary search. */
    static String command(String query) {
        Matcher matcher=COMMAND.matcher(query.trim());
        if(!matcher.matches()) return null;
        String text=matcher.group(1).replaceAll("[\"“”]+$","").trim();
        return text.isEmpty() ? null : text;
    }

    static void show(Context context,boolean keyboard) {
        float density=context.getResources().getDisplayMetrics().density;
        PaperSheet.show(context,"Quotes","Write a line to yourself","New quote for today",keyboard,(list,again)->{
            long day=now();
            List<Quote> quotes=all(context);
            boolean anyToday=false,anyEarlier=false;
            for(Quote quote:quotes) {if(quote.day()==day) anyToday=true;else anyEarlier=true;}
            for(Quote quote:quotes) if(quote.day()==day) list.addView(row(context,quote,true,again));
            if(!anyToday) {
                TextView empty=Paper.sans(context,"Nothing written for today. Type below and press Enter; in search, “q slow is smooth” does the same. Today's lines show on home until midnight.",14,Paper.MUTED,false);
                empty.setPadding(0,Math.round(14*density),0,Math.round(14*density));list.addView(empty);
            }
            if(anyEarlier) {
                list.addView(PaperSheet.section(context,"Earlier · tap to bring back","Clear",()->{clearEarlier(context);again.run();}));
                for(int i=quotes.size()-1;i>=0;i--) if(quotes.get(i).day()!=day) list.addView(row(context,quotes.get(i),false,again));
            }
        },text->add(context,text));
    }

    private static View row(Context context,Quote quote,boolean current,Runnable changed) {
        float density=context.getResources().getDisplayMetrics().density;
        LinearLayout row=new LinearLayout(context);row.setMinimumHeight(Math.round(52*density));
        row.setBackground(Paper.ruled(context,Paper.RULE,Math.round(density)));
        TextView text=Paper.serif(context,"“"+quote.text()+"”",20,300);
        text.getPaint().setTextSkewX(-.18f);
        text.setPadding(0,Math.round(10*density),0,Math.round(10*density));
        if(!current) text.setTextColor(Paper.MUTED);
        row.addView(text,new LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1));
        row.setContentDescription(current ? "Today, hold to delete: "+quote.text() : "Earlier, tap to bring back for today: "+quote.text());
        if(!current) row.setOnClickListener(v->{keep(context,quote.id());changed.run();});
        row.setOnLongClickListener(v->{
            remove(context,quote.id());changed.run();
            Toast.makeText(context,"Quote deleted",Toast.LENGTH_SHORT).show();return true;
        });
        return row;
    }
}
