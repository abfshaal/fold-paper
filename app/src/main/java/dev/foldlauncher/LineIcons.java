package dev.foldlauncher;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The line-art icon theme: every app icon redrawn as its outlines in one colour, to sit with a line-drawn wallpaper.
 * Traces are made on first use and kept for as long as the catalog keeps the source icon.
 */
final class LineIcons {
    static final String STYLE="iconStyle";
    private static final int SIZE=192;
    private static final float STROKE=SIZE*.028f;
    private static final Map<Drawable,Bitmap> MASKS=new WeakHashMap<>();
    private LineIcons() {}

    static boolean on(SharedPreferences prefs) {return "line".equals(prefs.getString(STYLE,"line"));}

    /** Shows the app's icon in the current style; line icons are drawn in the given colour. */
    static void show(ImageView view,AppCatalog.App app,int color) {
        Context context=view.getContext();
        if(!on(HomeAppearance.prefs(context))) {view.setImageDrawable(copy(context,app.icon));return;}
        Bitmap mask=MASKS.get(app.icon);
        if(mask==null) {mask=mask(context,app);MASKS.put(app.icon,mask);}
        BitmapDrawable drawable=new BitmapDrawable(context.getResources(),mask);
        drawable.setTint(color);
        view.setImageDrawable(drawable);
    }

    private static Drawable copy(Context context,Drawable icon) {
        return icon.getConstantState()==null ? icon : icon.getConstantState().newDrawable(context.getResources()).mutate();
    }

    private static Bitmap mask(Context context,AppCatalog.App app) {
        Bitmap source=Bitmap.createBitmap(SIZE,SIZE,Bitmap.Config.ARGB_8888);
        byte[] cover;
        try {
            Drawable icon=copy(context,app.icon);
            android.graphics.Rect bounds=icon.copyBounds();
            icon.setBounds(0,0,SIZE,SIZE);icon.draw(new Canvas(source));icon.setBounds(bounds);
            int[] pixels=new int[SIZE*SIZE];
            source.getPixels(pixels,0,SIZE,0,0,SIZE,SIZE);
            cover=LineTrace.trace(pixels,SIZE,STROKE);
        } finally {source.recycle();}
        Bitmap mask=Bitmap.createBitmap(SIZE,SIZE,Bitmap.Config.ALPHA_8);
        if(LineTrace.coverage(cover)<.012f) initial(context,mask,app.title);
        else mask.copyPixelsFromBuffer(ByteBuffer.wrap(cover));
        return mask;
    }

    /** An icon with nothing to trace (one flat colour) becomes its first letter in a ring. */
    private static void initial(Context context,Bitmap mask,String title) {
        Canvas canvas=new Canvas(mask);
        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);paint.setColor(0xFF000000);
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(STROKE);
        canvas.drawCircle(SIZE/2f,SIZE/2f,SIZE*.36f,paint);
        String letter=title.isBlank() ? "·" : title.strip().substring(0,title.strip().offsetByCodePoints(0,1)).toUpperCase(java.util.Locale.getDefault());
        paint.setStyle(Paint.Style.FILL);paint.setTypeface(Paper.serif(context));paint.setTextSize(SIZE*.42f);paint.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics metrics=paint.getFontMetrics();
        canvas.drawText(letter,SIZE/2f,SIZE/2f-(metrics.ascent+metrics.descent)/2f,paint);
    }
}
