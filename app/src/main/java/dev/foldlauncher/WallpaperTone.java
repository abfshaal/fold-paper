package dev.foldlauncher;

import android.graphics.Bitmap;

/** Whether home text should be light: the photo's average brightness after the paper veil is blended over it. */
final class WallpaperTone {
    private static Bitmap measured;
    private static float brightness;
    private WallpaperTone() {}

    static boolean dark(Bitmap image,int veilPercent) {
        if(image==null) return false;
        if(darkImage(image)) return true; // A dark picture is dimmed toward black, never lightened.
        float veil=veilPercent/100f,paper=.93f;
        return brightness*(1-veil)+paper*veil<.5f;
    }

    /** A mostly dark picture, such as white line art on black: it is dimmed with black instead of veiled with paper. */
    static boolean darkImage(Bitmap image) {
        if(image==null) return false;
        if(image!=measured) {measured=image;brightness=average(image);}
        return brightness<.5f;
    }

    private static float average(Bitmap image) {
        Bitmap small=Bitmap.createScaledBitmap(image,24,24,true);
        float total=0;
        for(int y=0;y<24;y++) for(int x=0;x<24;x++) {
            int c=small.getPixel(x,y);
            total+=(.2126f*((c>>16)&255)+.7152f*((c>>8)&255)+.0722f*(c&255))/255f;
        }
        if(small!=image) small.recycle();
        return total/(24*24);
    }
}
