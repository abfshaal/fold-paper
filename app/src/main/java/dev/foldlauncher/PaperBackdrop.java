package dev.foldlauncher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * Home's background: plain paper, or the chosen picture. A light picture sits under a paper veil so ink text stays
 * readable; a dark one is dimmed toward black so light text and line icons are the brightest things on screen.
 */
final class PaperBackdrop extends View {
    static final String VEIL="paperVeil",DIM="wallpaperDim";
    static final int DEFAULT_VEIL=70,DEFAULT_DIM=65;
    /** How much darker a dark picture gets while search is open, so results read as a plain list. */
    private static final float SEARCH_DIM=.62f;
    private float searchDim;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final RectF bounds=new RectF();
    private final Runnable changed=this::invalidate;
    private Bitmap preview;
    private int veil=-1;
    private boolean plain;

    PaperBackdrop(Context context) {super(context);}

    /** A picked image shown before it is saved, with its own veil; null returns to the saved wallpaper. */
    void preview(Bitmap image,int veilPercent) {preview=image;veil=veilPercent;plain=false;invalidate();}
    /** Previews plain paper even while a photo is saved. */
    void previewPlain() {preview=null;plain=true;invalidate();}

    static int veil(Context context) {return HomeAppearance.prefs(context).getInt(VEIL,DEFAULT_VEIL);}
    static int dim(Context context) {return HomeAppearance.prefs(context).getInt(DIM,DEFAULT_DIM);}
    /** 0 on home, 1 with search fully open. */
    void searchDim(float progress) {if(searchDim!=progress) {searchDim=progress;invalidate();}}

    @Override protected void onAttachedToWindow() {super.onAttachedToWindow();WallpaperStore.observe(getContext(),changed);invalidate();}
    @Override protected void onDetachedFromWindow() {WallpaperStore.removeObserver(changed);super.onDetachedFromWindow();}

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawColor(Paper.PAPER);
        if(plain) return;
        Bitmap image=preview!=null ? preview : WallpaperStore.current();
        if(image==null) return;
        float width=getWidth(),height=getHeight();
        float scale=Math.max(width/image.getWidth(),height/image.getHeight());
        float w=image.getWidth()*scale,h=image.getHeight()*scale;
        bounds.set((width-w)/2,(height-h)/2,(width+w)/2,(height+h)/2);
        canvas.drawBitmap(image,null,bounds,paint);
        boolean dark=WallpaperTone.darkImage(image);
        int percent=veil>=0 ? veil : dark ? dim(getContext()) : veil(getContext());
        canvas.drawColor((Math.round(percent*2.55f)<<24)|(dark ? 0 : Paper.PAPER&0xFFFFFF));
        if(dark && searchDim>0) canvas.drawColor(Math.round(searchDim*SEARCH_DIM*255)<<24);
    }
}
