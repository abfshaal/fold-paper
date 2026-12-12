package dev.foldlauncher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import java.text.Normalizer;

/** A row of A–Z and # for browsing apps without typing: touch or slide to a letter. */
final class LetterStrip extends View {
    interface Listener {void letter(char letter,boolean released);}
    static final String LETTERS="ABCDEFGHIJKLMNOPQRSTUVWXYZ#";
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean[] available=new boolean[LETTERS.length()];
    private final Listener listener;
    private int ink,faint,accent;
    private char selected;

    LetterStrip(Context context,Listener listener) {
        super(context);this.listener=listener;
        paint.setTextAlign(Paint.Align.CENTER);paint.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        setContentDescription("Browse apps by letter");
    }

    /** The strip letter an app name files under. */
    static char of(String title) {
        String plain=Normalizer.normalize(title.trim(),Normalizer.Form.NFD).replaceAll("\\p{M}+","");
        char first=plain.isEmpty() ? '#' : Character.toUpperCase(plain.charAt(0));
        return first>='A' && first<='Z' ? first : '#';
    }

    void colors(int ink,int faint,int accent) {this.ink=ink;this.faint=faint;this.accent=accent;invalidate();}
    void available(Iterable<AppCatalog.App> apps) {
        java.util.Arrays.fill(available,false);
        for(AppCatalog.App app:apps) available[LETTERS.indexOf(of(app.title))]=true;
        invalidate();
    }
    void select(char letter) {if(selected!=letter) {selected=letter;invalidate();}}
    char selected() {return selected;}

    @Override protected void onDraw(Canvas canvas) {
        float cell=getWidth()/(float)LETTERS.length(),density=getResources().getDisplayMetrics().scaledDensity;
        for(int i=0;i<LETTERS.length();i++) {
            char letter=LETTERS.charAt(i);boolean chosen=letter==selected;
            paint.setTextSize((chosen ? 20 : 12)*density);
            paint.setColor(chosen ? accent : available[i] ? ink : faint);
            Paint.FontMetrics metrics=paint.getFontMetrics();
            canvas.drawText(String.valueOf(letter),cell*(i+.5f),getHeight()/2f-(metrics.ascent+metrics.descent)/2f,paint);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_CANCEL) return true;
        if(action!=MotionEvent.ACTION_DOWN && action!=MotionEvent.ACTION_MOVE && action!=MotionEvent.ACTION_UP) return true;
        getParent().requestDisallowInterceptTouchEvent(true);
        int index=Math.max(0,Math.min(LETTERS.length()-1,(int)(event.getX()/getWidth()*LETTERS.length())));
        // Slide past the letters nobody uses: land on the nearest one that has apps.
        int best=-1;
        for(int step=0;step<LETTERS.length() && best<0;step++) {
            if(index-step>=0 && available[index-step]) best=index-step;
            else if(index+step<LETTERS.length() && available[index+step]) best=index+step;
        }
        if(best<0) return true;
        char letter=LETTERS.charAt(best);
        if(action==MotionEvent.ACTION_UP) {listener.letter(letter,true);return true;}
        if(letter!=selected || action==MotionEvent.ACTION_DOWN) {
            if(letter!=selected) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            listener.letter(letter,false);
        }
        return true;
    }
}
