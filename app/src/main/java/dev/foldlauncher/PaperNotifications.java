package dev.foldlauncher;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import java.util.HashMap;
import java.util.Map;

/** The newest notification line per app, shown in red under its name on home. Nothing is stored or sent. */
public final class PaperNotifications extends NotificationListenerService {
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final Map<String,String> LINES=new HashMap<>();
    private static Runnable changed;
    private static PaperNotifications instance;

    static boolean allowed(Context context) {
        String enabled=Settings.Secure.getString(context.getContentResolver(),"enabled_notification_listeners");
        return enabled!=null && enabled.contains(new ComponentName(context,PaperNotifications.class).flattenToString());
    }
    static void setListener(Runnable listener) {changed=listener;}
    static String line(String pkg) {synchronized(LINES) {return LINES.get(pkg);}}

    @Override public void onListenerConnected() {instance=this;rebuild();}
    @Override public void onListenerDisconnected() {
        if(instance==this) instance=null;
        synchronized(LINES) {LINES.clear();}
        notifyChanged();
    }
    @Override public void onNotificationPosted(StatusBarNotification posted) {rebuild();}
    @Override public void onNotificationRemoved(StatusBarNotification removed) {rebuild();}

    private void rebuild() {
        StatusBarNotification[] active;
        try {active=getActiveNotifications();} catch(RuntimeException unavailable) {return;}
        Map<String,StatusBarNotification> newest=new HashMap<>();
        for(StatusBarNotification item:active==null ? new StatusBarNotification[0] : active) {
            Notification n=item.getNotification();
            if(item.isOngoing() || (n.flags&Notification.FLAG_GROUP_SUMMARY)!=0 || text(n).isEmpty()) continue;
            StatusBarNotification best=newest.get(item.getPackageName());
            if(best==null || item.getPostTime()>best.getPostTime()) newest.put(item.getPackageName(),item);
        }
        synchronized(LINES) {
            LINES.clear();
            for(Map.Entry<String,StatusBarNotification> entry:newest.entrySet()) LINES.put(entry.getKey(),text(entry.getValue().getNotification()));
        }
        notifyChanged();
    }

    private static String text(Notification n) {
        CharSequence title=n.extras.getCharSequence(Notification.EXTRA_TITLE),body=n.extras.getCharSequence(Notification.EXTRA_TEXT);
        String t=title==null ? "" : title.toString().trim(),b=body==null ? "" : body.toString().trim();
        return t.isEmpty() ? b : b.isEmpty() ? t : t+": "+b;
    }

    private static void notifyChanged() {Runnable listener=changed;if(listener!=null) MAIN.post(listener);}
}
