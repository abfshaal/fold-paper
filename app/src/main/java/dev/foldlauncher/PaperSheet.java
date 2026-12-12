package dev.foldlauncher;

import android.app.Dialog;
import android.content.Context;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.function.Consumer;

/**
 * A sheet of paper at the bottom of the screen: a title, a scrolling list and a field by the thumb that adds
 * a line with Enter. Tasks and quotes both use it.
 */
final class PaperSheet {
    /** Fills the (already emptied) list; {@code again} redraws it after a change. */
    interface Body {void fill(LinearLayout list,Runnable again);}
    private PaperSheet() {}

    static void show(Context context,String title,String hint,String fieldLabel,boolean keyboard,Body body,Consumer<String> add) {
        Dialog dialog=new Dialog(context,android.R.style.Theme_Material_Light_Dialog_NoActionBar);
        float density=context.getResources().getDisplayMetrics().density;
        LinearLayout sheet=new LinearLayout(context);sheet.setOrientation(LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable paper=Paper.fill(Paper.PAPER,0);
        float r=24*density;paper.setCornerRadii(new float[]{r,r,r,r,0,0,0,0});
        sheet.setBackground(paper);
        int pad=Math.round(22*density);
        sheet.setPadding(pad,Math.round(18*density),pad,Math.round(14*density));
        LinearLayout header=new LinearLayout(context);header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackground(Paper.ruled(context,Paper.INK,Math.round(2*density)));header.setPadding(0,0,0,Math.round(8*density));
        header.addView(Paper.serif(context,title,30,600),new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        TextView close=Paper.sans(context,"Done",15,Paper.INK,true);close.setGravity(Gravity.CENTER);
        close.setPadding(Math.round(16*density),0,Math.round(16*density),0);
        close.setBackground(Paper.pressable(Paper.outline(Paper.INK,Math.round(density),22*density),22*density));
        close.setOnClickListener(v->dialog.dismiss());
        header.addView(close,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,Math.round(44*density)));
        sheet.addView(header);

        ScrollView scroll=new ScrollView(context);scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list=new LinearLayout(context);list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        sheet.addView(scroll,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1));
        Runnable[] render=new Runnable[1];
        render[0]=()->{list.removeAllViews();body.fill(list,render[0]);};
        render[0].run();

        EditText field=new EditText(context);field.setSingleLine(true);field.setHint(hint);field.setHintTextColor(0xFFA39B8D);
        Paper.serif(field,22,300);field.setBackground(Paper.ruled(context,Paper.INK,Math.round(density)));
        field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.setImeOptions(EditorInfo.IME_ACTION_DONE|EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.setContentDescription(fieldLabel);
        field.setOnEditorActionListener((view,action,event)->{
            if(event!=null && event.getAction()!=KeyEvent.ACTION_UP) return true;
            if(field.getText().toString().trim().isEmpty()) return true;
            add.accept(field.getText().toString());field.setText("");render[0].run();
            // Scroll by position: fullScroll would also pull keyboard focus out of the field.
            scroll.post(()->scroll.scrollTo(0,list.getHeight()));
            return true;
        });
        LinearLayout.LayoutParams fieldParams=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,Math.round(56*density));
        fieldParams.topMargin=Math.round(8*density);
        sheet.addView(field,fieldParams);

        // The sheet fills the bottom of a full-screen, see-through window and is lifted by the keyboard's own
        // inset. (A fixed-height dialog pinned to the bottom edge is simply covered by the keyboard.)
        android.widget.FrameLayout root=new android.widget.FrameLayout(context);
        root.setOnClickListener(v->dialog.dismiss());
        sheet.setClickable(true);
        int screenWidth=context.getResources().getDisplayMetrics().widthPixels,screenHeight=context.getResources().getDisplayMetrics().heightPixels;
        android.widget.FrameLayout.LayoutParams place=new android.widget.FrameLayout.LayoutParams(
                Math.min(screenWidth,Math.round(560*density)),Math.round(screenHeight*.62f),Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        root.addView(sheet,place);
        root.setOnApplyWindowInsetsListener((view,insets)->{
            android.graphics.Insets bars=insets.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout());
            int ime=insets.getInsets(android.view.WindowInsets.Type.ime()).bottom;
            int top=bars.top+Math.round(12*density),bottom=Math.max(ime,0);
            root.setPadding(bars.left,top,bars.right,bottom);
            int available=(view.getHeight()>0 ? view.getHeight() : screenHeight)-top-bottom;
            int height=Math.max(Math.round(180*density),Math.min(Math.round(screenHeight*.62f),available));
            sheet.setPadding(pad,Math.round(18*density),pad,Math.round(14*density)+(ime>0 ? 0 : bars.bottom));
            if(place.height!=height) {place.height=height;sheet.setLayoutParams(place);}
            return insets;
        });
        // The keyboard can also shrink the window itself after the insets were read, which would leave the sheet
        // taller than its space and its title cut off at the top; so the height is settled again on every layout.
        root.addOnLayoutChangeListener((view,left,top,right,bottom,ol,ot,or,ob)->{
            int available=(bottom-top)-view.getPaddingTop()-view.getPaddingBottom();
            int height=Math.max(Math.round(180*density),Math.min(Math.round(screenHeight*.62f),available));
            if(place.height!=height) {place.height=height;sheet.post(()->sheet.setLayoutParams(place));}
        });
        dialog.setContentView(root);
        Window window=dialog.getWindow();
        if(window!=null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT);
            window.setDecorFitsSystemWindows(false);
            window.setStatusBarColor(0);window.setNavigationBarColor(0);
            window.setDimAmount(.45f);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    |(keyboard ? WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE : WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN));
        }
        if(keyboard) field.requestFocus();
        dialog.show();
    }

    /** A small heading inside the list with one action at its right, e.g. "Finished … Clear". */
    static View section(Context context,String title,String action,Runnable run) {
        float density=context.getResources().getDisplayMetrics().density;
        LinearLayout head=new LinearLayout(context);head.setGravity(Gravity.CENTER_VERTICAL);head.setPadding(0,Math.round(18*density),0,0);
        head.addView(Paper.label(context,title,Paper.ACCENT),new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        TextView clear=Paper.label(context,action,Paper.MUTED);clear.setGravity(Gravity.CENTER);clear.setMinHeight(Math.round(40*density));
        clear.setPadding(Math.round(12*density),0,0,0);
        clear.setOnClickListener(v->run.run());
        head.addView(clear);
        return head;
    }
}
