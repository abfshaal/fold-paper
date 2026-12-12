package dev.foldlauncher;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Edit home apps: a draft order saved on Done. Widgets are added and removed straight away. */
final class PaperHomeEditor {
    static final int MAX_APPS=12,COVER_APPS=11;
    record Widget(int id,String label) {}
    interface Host {
        List<Widget> widgets();
        void addWidget();
        void removeWidget(int id);
        void save(List<String> order);
        void cancel();
    }

    private final Context context;
    private final Host host;
    private final ArrayList<String> draft;
    private final Map<String,AppCatalog.App> byId=new HashMap<>();
    private List<AppCatalog.App> apps=List.of();
    private final FrameLayout view;
    private final LinearLayout pinnedBox,widgetBox,addBox;
    private final TextView count;
    private final EditText query;

    PaperHomeEditor(Context context,List<String> order,Bundle state,Host host) {
        this.context=context;this.host=host;
        draft=new ArrayList<>(state!=null && state.containsKey("draft") ? state.getStringArrayList("draft") : order);
        view=new FrameLayout(context);view.setBackgroundColor(Paper.PAPER);view.setClickable(true);
        view.setContentDescription("Edit home apps");
        LinearLayout page=column();page.setPadding(dp(22),dp(16),dp(22),dp(12));
        android.content.res.Configuration shape=context.getResources().getConfiguration();
        boolean wide=shape.screenWidthDp>=600 && shape.screenHeightDp>=480;
        view.addView(page,new FrameLayout.LayoutParams(wide ? dp(560) : ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT,Gravity.CENTER_HORIZONTAL));

        LinearLayout header=row();
        header.addView(Paper.serif(context,"Home apps",30,600),new LinearLayout.LayoutParams(0,dp(48),1));
        count=Paper.sans(context,"",13,Paper.ACCENT,true);header.addView(count);
        page.addView(header);
        TextView help=Paper.sans(context,"Home never scrolls. Drag ≡ to reorder. Up to "+MAX_APPS+" open; closed shows the first "+COVER_APPS+" that fit.",13,Paper.MUTED,false);
        help.setPadding(0,dp(2),0,dp(10));help.setBackground(Paper.ruled(context,Paper.INK,dp(1)));page.addView(help);

        ScrollView scroll=new ScrollView(context);scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body=column();scroll.addView(body);
        page.addView(scroll,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1));
        pinnedBox=column();body.addView(pinnedBox);

        body.addView(section("Widgets"));
        widgetBox=column();body.addView(widgetBox);

        body.addView(section("Add"));
        query=new EditText(context);Paper.sans(query,16,Paper.INK,false);query.setHint("Find an app");query.setHintTextColor(Paper.MUTED);
        query.setSingleLine(true);query.setBackground(Paper.ruled(context,Paper.RULE,dp(1)));query.setSaveEnabled(false);
        query.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int a,int b,int c) {}
            public void onTextChanged(CharSequence s,int a,int b,int c) {renderAdd();}
            public void afterTextChanged(Editable e) {}
        });
        if(state!=null) query.setText(state.getString("query",""));
        body.addView(query,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(48)));
        addBox=column();body.addView(addBox);

        LinearLayout footer=row();footer.setPadding(0,dp(10),0,0);
        TextView cancel=pill("Cancel",false,host::cancel);
        TextView done=pill("Done",true,()->host.save(new ArrayList<>(draft)));
        footer.addView(cancel,new LinearLayout.LayoutParams(0,dp(50),1));
        LinearLayout.LayoutParams doneParams=new LinearLayout.LayoutParams(0,dp(50),1);doneParams.leftMargin=dp(10);
        footer.addView(done,doneParams);page.addView(footer);
        render();
    }

    View view() {return view;}
    Bundle state() {
        Bundle state=new Bundle();state.putStringArrayList("draft",new ArrayList<>(draft));state.putString("query",query.getText().toString());return state;
    }
    void updateApps(List<AppCatalog.App> latest) {
        apps=latest;byId.clear();for(AppCatalog.App app:latest) byId.put(app.id(),app);render();
    }
    void widgetsChanged() {renderWidgets();}

    private void render() {renderPinned();renderWidgets();renderAdd();}

    private void renderPinned() {
        pinnedBox.removeAllViews();
        count.setText(draft.size()+" of "+MAX_APPS);
        for(int i=0;i<draft.size();i++) {
            String id=draft.get(i);AppCatalog.App app=byId.get(id);
            String name=app==null ? "Unavailable app" : app.displayTitle();
            LinearLayout row=row();row.setBackground(Paper.ruled(context,Paper.RULE,dp(1)));
            TextView handle=Paper.sans(context,"≡",20,0xFFA39B8D,false);handle.setGravity(Gravity.CENTER);
            handle.setContentDescription("Drag to reorder "+name);
            attachDrag(handle,row,i);
            row.addView(handle,new LinearLayout.LayoutParams(dp(40),dp(56)));
            if(app!=null) row.addView(icon(app),new LinearLayout.LayoutParams(dp(28),dp(28)));
            TextView label=Paper.serif(context,name,22,300);label.setPadding(dp(12),0,dp(8),0);label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            if(i>=COVER_APPS) label.setAlpha(.75f);
            row.addView(label,new LinearLayout.LayoutParams(0,dp(56),1));
            if(i>=COVER_APPS) {
                TextView open=Paper.sans(context,"open only",11,Paper.MUTED,false);open.setPadding(0,0,dp(12),0);row.addView(open);
            }
            row.addView(round("−",false,"Remove "+name,()->{draft.remove(id);render();}),new LinearLayout.LayoutParams(dp(40),dp(40)));
            pinnedBox.addView(row);
        }
        if(draft.isEmpty()) {
            TextView empty=Paper.sans(context,"No apps yet. Add some below.",14,Paper.MUTED,false);
            empty.setPadding(0,dp(12),0,dp(12));pinnedBox.addView(empty);
        }
    }

    /** Rows shift out of the way while one is dragged; the order commits when the finger lifts. */
    @SuppressLint("ClickableViewAccessibility")
    private void attachDrag(View handle,View dragged,int start) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            private float downY;private int target=start;
            @Override public boolean onTouch(View v,MotionEvent event) {
                int h=dragged.getHeight();
                switch(event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {
                        downY=event.getRawY();target=start;v.getParent().requestDisallowInterceptTouchEvent(true);
                        dragged.setElevation(dp(6));dragged.setBackgroundColor(Paper.CARD);
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                    }
                    case MotionEvent.ACTION_MOVE -> {
                        if(h==0) return true;
                        float dy=event.getRawY()-downY;
                        int next=Math.max(0,Math.min(draft.size()-1,start+Math.round(dy/h)));
                        if(next!=target) {target=next;v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);}
                        dragged.setTranslationY(dy);
                        for(int i=0;i<pinnedBox.getChildCount();i++) {
                            if(i==start) continue;
                            float shift=start<i && i<=target ? -h : target<=i && i<start ? h : 0;
                            pinnedBox.getChildAt(i).setTranslationY(shift);
                        }
                    }
                    case MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL -> {
                        if(target!=start) draft.add(target,draft.remove(start));
                        // Rebuilding the rows inside their own touch dispatch crashes the view tree; wait a frame.
                        pinnedBox.post(PaperHomeEditor.this::renderPinned);
                    }
                    default -> { }
                }
                return true;
            }
        });
    }

    private void renderWidgets() {
        widgetBox.removeAllViews();
        for(Widget widget:host.widgets()) {
            LinearLayout row=row();row.setBackground(Paper.ruled(context,Paper.RULE,dp(1)));
            TextView label=Paper.serif(context,widget.label(),20,300);label.setSingleLine(true);label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(label,new LinearLayout.LayoutParams(0,dp(52),1));
            row.addView(round("−",false,"Remove widget "+widget.label(),()->host.removeWidget(widget.id())),new LinearLayout.LayoutParams(dp(40),dp(40)));
            widgetBox.addView(row);
        }
        LinearLayout add=row();add.setBackground(Paper.ruled(context,Paper.RULE,dp(1)));
        add.addView(Paper.serif(context,"Add a widget",20,300),new LinearLayout.LayoutParams(0,dp(52),1));
        add.addView(round("+",true,"Add a widget",host::addWidget),new LinearLayout.LayoutParams(dp(40),dp(40)));
        widgetBox.addView(add);
    }

    private void renderAdd() {
        addBox.removeAllViews();
        String q=query.getText().toString().trim().toLowerCase(Locale.getDefault());
        List<AppCatalog.App> shown=new ArrayList<>();
        for(AppCatalog.App app:apps) if(!draft.contains(app.id()) && (q.isEmpty() || app.displayTitle().toLowerCase(Locale.getDefault()).contains(q))) shown.add(app);
        shown.sort((a,b)->String.CASE_INSENSITIVE_ORDER.compare(a.displayTitle(),b.displayTitle()));
        boolean full=draft.size()>=MAX_APPS;
        if(full) {
            TextView note=Paper.sans(context,"Home is full. Remove an app to add another.",13,Paper.ACCENT,false);
            note.setPadding(0,dp(10),0,dp(4));addBox.addView(note);
        }
        for(AppCatalog.App app:shown) {
            LinearLayout row=row();row.setBackground(Paper.ruled(context,Paper.RULE,dp(1)));
            row.addView(icon(app),new LinearLayout.LayoutParams(dp(28),dp(28)));
            TextView label=Paper.serif(context,app.displayTitle(),20,300);label.setTextColor(Paper.SOFT);label.setPadding(dp(12),0,dp(8),0);
            label.setSingleLine(true);label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(label,new LinearLayout.LayoutParams(0,dp(52),1));
            TextView plus=round("+",true,"Add "+app.displayTitle()+" to home",()->{if(draft.size()<MAX_APPS) {draft.add(app.id());render();}});
            plus.setAlpha(full ? .35f : 1f);
            row.addView(plus,new LinearLayout.LayoutParams(dp(40),dp(40)));
            addBox.addView(row);
        }
    }

    private View section(String title) {
        TextView label=Paper.label(context,title,Paper.MUTED);label.setPadding(0,dp(22),0,dp(6));
        label.setBackground(Paper.ruled(context,Paper.INK,dp(1)));return label;
    }
    private ImageView icon(AppCatalog.App app) {
        ImageView icon=new ImageView(context);
        LineIcons.show(icon,app,Paper.INK);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);return icon;
    }
    private TextView round(String symbol,boolean filled,String description,Runnable click) {
        TextView view=Paper.sans(context,symbol,18,filled ? Paper.PAPER : Paper.INK,false);view.setGravity(Gravity.CENTER);
        view.setBackground(Paper.pressable(filled ? Paper.fill(Paper.ACCENT,dp(20)) : Paper.outline(Paper.INK,dp(1),dp(20)),dp(20)));
        view.setContentDescription(description);view.setOnClickListener(v->click.run());return view;
    }
    private TextView pill(String title,boolean filled,Runnable click) {
        TextView view=Paper.sans(context,title,15,filled ? Paper.PAPER : Paper.INK,true);view.setGravity(Gravity.CENTER);
        view.setBackground(Paper.pressable(filled ? Paper.fill(Paper.INK,dp(25)) : Paper.outline(Paper.INK,dp(1),dp(25)),dp(25)));
        view.setOnClickListener(v->click.run());return view;
    }
    private LinearLayout column() {LinearLayout v=new LinearLayout(context);v.setOrientation(LinearLayout.VERTICAL);return v;}
    private LinearLayout row() {LinearLayout v=new LinearLayout(context);v.setOrientation(LinearLayout.HORIZONTAL);v.setGravity(Gravity.CENTER_VERTICAL);return v;}
    private int dp(float value) {return Math.round(value*context.getResources().getDisplayMetrics().density);}
}
