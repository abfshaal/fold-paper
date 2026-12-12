package dev.foldlauncher;

import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.graphics.Rect;
import android.os.IBinder;
import java.util.List;
import java.util.function.BiConsumer;

/** Shell-only lookup of the two visible app windows. No input events or activity contents. */
final class PaneWindowRegistry {
    private final Object listener;
    private volatile List<?> windows=List.of();
    private final BiConsumer<Object,Object> updates=(observed,displays)->windows=List.copyOf((List<?>)observed);

    @SuppressLint({"PrivateApi","BlockedPrivateApi"})
    PaneWindowRegistry() throws Exception {
        listener=Class.forName("android.window.WindowInfosListenerForTest").getConstructor().newInstance();
        listener.getClass().getMethod("addWindowInfosListener",BiConsumer.class).invoke(listener,updates);
    }

    boolean imeVisible() throws Exception {
        for(Object window:windows) {
            Class<?> type=window.getClass();
            if((Integer)type.getField("displayId").get(window)==0 &&
                    (Boolean)type.getField("isVisible").get(window) &&
                    ((String)type.getField("name").get(window)).endsWith(" InputMethod")) return true;
        }
        return false;
    }

    IBinder parent(ComponentName component,Rect pane) throws Exception {
        return parent(component,pane,false);
    }

    IBinder parent(ComponentName component,Rect pane,boolean fullscreen) throws Exception {
        IBinder selected=null;int area=0,bestMatch=0;
        String name=component.flattenToString();
        for(Object window:windows) {
            Class<?> type=window.getClass();
            if((Integer)type.getField("displayId").get(window)!=0 || !(Boolean)type.getField("isVisible").get(window)) continue;
            String title=(String)type.getField("name").get(window);
            // Activity aliases can name a different implementation in the actual window title.
            int match=title.contains(name) || title.contains(component.flattenToShortString()) ? 2 :
                    title.contains(component.getPackageName()+"/") ? 1 : 0;
            if(match==0) continue;
            Rect bounds=(Rect)type.getField("bounds").get(window);
            if(bounds.width()<pane.width()/2 || bounds.height()<pane.height()/2 || !Rect.intersects(bounds,pane)) continue;
            if(fullscreen) {
                // Surface bounds translate beyond the display during Android's app-opening animation.
                // A child panel follows that parent; it need not wait for the final transformed frame.
                Rect visible=new Rect(bounds);
                if(!visible.intersect(pane)) continue;
                if(visible.width()<pane.width()/2 || visible.height()<pane.height()/2) continue;
            } else if(bounds.left<pane.left || bounds.right>pane.right) continue;
            int size=bounds.width()*bounds.height();
            if(match>bestMatch || match==bestMatch && size>area) {
                selected=(IBinder)type.getField("windowToken").get(window);area=size;bestMatch=match;
            }
        }
        return selected;
    }

    void close() {
        windows=List.of();
        try { listener.getClass().getMethod("removeWindowInfosListener",BiConsumer.class).invoke(listener,updates); }
        catch(Exception removed) {}
    }
}
