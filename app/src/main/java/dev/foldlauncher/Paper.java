package dev.foldlauncher;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.widget.TextView;

/** The paper look: warm stock, ink, one vermilion accent, Fraunces for names and the clock. */
final class Paper {
    static final int PAPER=0xFFF1ECE1,CARD=0xFFFBF8F1,INK=0xFF1C1A17,ACCENT=0xFFB83A12,MUTED=0xFF6F675C,RULE=0xFFE0D8C9,SOFT=0xFF4A443C;
    private static Typeface serif;
    private Paper() {}

    static Typeface serif(Context context) {
        if(serif==null) {
            try {serif=context.getResources().getFont(R.font.fraunces);}
            catch(RuntimeException missing) {serif=Typeface.SERIF;}
        }
        return serif;
    }

    /** Fraunces at a weight, with the optical size following the text size. */
    static TextView serif(Context context,CharSequence value,float size,int weight) {
        TextView view=new TextView(context);view.setText(value);serif(view,size,weight);return view;
    }
    static void serif(TextView view,float size,int weight) {
        view.setTypeface(serif(view.getContext()));view.setTextSize(size);view.setTextColor(INK);
        view.setFontVariationSettings("'wght' "+weight+", 'opsz' "+Math.max(9,Math.min(144,Math.round(size))));
        view.setIncludeFontPadding(false);view.setGravity(Gravity.CENTER_VERTICAL);
    }

    static TextView sans(Context context,CharSequence value,float size,int color,boolean bold) {
        TextView view=new TextView(context);view.setText(value);sans(view,size,color,bold);return view;
    }
    static void sans(TextView view,float size,int color,boolean bold) {
        view.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif",Typeface.NORMAL));
        view.setTextSize(size);view.setTextColor(color);view.setGravity(Gravity.CENTER_VERTICAL);
    }

    /** Small capitals label, e.g. ON SCREEN. */
    static TextView label(Context context,String value,int color) {
        TextView view=sans(context,value.toUpperCase(java.util.Locale.getDefault()),11,color,true);
        view.setLetterSpacing(.14f);return view;
    }

    static GradientDrawable fill(int color,float radiusPx) {
        GradientDrawable shape=new GradientDrawable();shape.setColor(color);shape.setCornerRadius(radiusPx);return shape;
    }
    static GradientDrawable outline(int stroke,int widthPx,float radiusPx) {
        GradientDrawable shape=fill(0,radiusPx);shape.setStroke(widthPx,stroke);return shape;
    }
    /** A line under a row, drawn as a background so rows stay plain TextViews/LinearLayouts. */
    static Drawable ruled(Context context,int color,int heightPx) {
        android.graphics.drawable.LayerDrawable layers=new android.graphics.drawable.LayerDrawable(new Drawable[]{fill(color,0)});
        layers.setLayerGravity(0,Gravity.BOTTOM|Gravity.FILL_HORIZONTAL);layers.setLayerHeight(0,heightPx);
        return pressable(layers,0);
    }
    static Drawable pressable(Drawable content,float radiusPx) {
        return new RippleDrawable(ColorStateList.valueOf(0x221C1A17),content,fill(0xFF000000,radiusPx));
    }
}
