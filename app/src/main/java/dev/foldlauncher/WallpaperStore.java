package dev.foldlauncher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** One bounded image shared by home panes and their frosted backdrop samples. */
final class WallpaperStore {
    private static final ExecutorService IO=Executors.newSingleThreadExecutor();
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final Set<Runnable> LISTENERS=Collections.newSetFromMap(new WeakHashMap<>());
    private static Bitmap bitmap;
    private static boolean loaded;

    private WallpaperStore() {}
    static Bitmap current() {return bitmap;}
    static void observe(Context context,Runnable listener) {
        LISTENERS.add(listener);
        if(loaded) return;
        loaded=true;
        Context app=context.getApplicationContext();
        IO.execute(()->{
            Bitmap image=null;
            AtomicFile file=file(app);
            try {
                // openRead recovers an interrupted write before decoding.
                try(java.io.FileInputStream input=file.openRead()) {
                    image=decode(ImageDecoder.createSource(file.getBaseFile()));
                }
            } catch(IOException|RuntimeException error) { /* Keep the original backdrop if missing or invalid. */ }
            Bitmap result=image;
            MAIN.post(()->publish(result));
        });
    }
    static void removeObserver(Runnable listener) {LISTENERS.remove(listener);}
    static void read(Context context,Uri uri,Consumer<Bitmap> callback) {
        Context app=context.getApplicationContext();
        IO.execute(()->{
            Bitmap image=null;
            try {image=decode(ImageDecoder.createSource(app.getContentResolver(),uri));}
            catch(IOException|RuntimeException error) { /* The chooser reports an unreadable image. */ }
            Bitmap result=image;MAIN.post(()->callback.accept(result));
        });
    }
    static void apply(Context context,Bitmap image,Consumer<Boolean> callback) {
        Context app=context.getApplicationContext();
        IO.execute(()->{
            AtomicFile file=file(app);
            FileOutputStream output=null;
            boolean success=false;
            try {
                if(image==null) {
                    file.delete();
                    if(file.getBaseFile().exists()) throw new IOException("Cannot remove wallpaper");
                } else {
                    output=file.startWrite();
                    if(!image.compress(Bitmap.CompressFormat.PNG,100,output)) throw new IOException("Cannot save wallpaper");
                    file.finishWrite(output);output=null;
                }
                success=true;
            } catch(IOException|RuntimeException error) {if(output!=null) file.failWrite(output);}
            boolean saved=success;
            MAIN.post(()->{if(saved) {loaded=true;publish(image);} callback.accept(saved);});
        });
    }
    private static AtomicFile file(Context context) {return new AtomicFile(new File(context.getFilesDir(),"home-wallpaper.png"));}
    private static Bitmap decode(ImageDecoder.Source source) throws IOException {
        return ImageDecoder.decodeBitmap(source,(decoder,info,src)->{
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            int width=info.getSize().getWidth(),height=info.getSize().getHeight();
            float scale=Math.min(1f,2560f/Math.max(width,height));
            decoder.setTargetSize(Math.max(1,Math.round(width*scale)),Math.max(1,Math.round(height*scale)));
        });
    }
    private static void publish(Bitmap image) {
        bitmap=image;
        for(Runnable listener:LISTENERS.toArray(new Runnable[0])) listener.run();
    }
}
