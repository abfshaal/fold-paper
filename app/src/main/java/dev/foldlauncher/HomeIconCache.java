package dev.foldlauncher;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.LauncherApps;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Process;
import android.os.UserHandle;
import android.os.UserManager;
import android.util.AtomicFile;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Last verified pinned labels/icons only. Never authoritative for removing apps or tiles. */
final class HomeIconCache {
    private static final int ICON_SIZE=128,MAX_BYTES=8*1024*1024;
    private HomeIconCache() {}
    private static AtomicFile file(Context context) {return new AtomicFile(new File(context.getFilesDir(),"home-icons-v1.json"));}
    static List<AppCatalog.App> read(Context context,SharedPreferences prefs) {
        List<AppCatalog.App> apps=new ArrayList<>();
        Set<String> pins=prefs.getStringSet("pins",Set.of());
        if(pins.isEmpty()) return apps;
        try {
            JSONObject data;
            try(var input=file(context).openRead()) {
                ByteArrayOutputStream dataBytes=new ByteArrayOutputStream();
                byte[] chunk=new byte[8192];int length;
                while((length=input.read(chunk))!=-1) {
                    if(dataBytes.size()+length>MAX_BYTES) return apps;
                    dataBytes.write(chunk,0,length);
                }
                byte[] bytes=dataBytes.toByteArray();
                if(bytes.length>MAX_BYTES) return apps;
                data=new JSONObject(new String(bytes,StandardCharsets.UTF_8));
            }
            if(data.getInt("version")!=1) return apps;
            UserManager users=context.getSystemService(UserManager.class);
            Map<Long,UserHandle> profiles=new HashMap<>();
            for(UserHandle user:context.getSystemService(LauncherApps.class).getProfiles())
                profiles.put(users.getSerialNumberForUser(user),user);
            JSONArray rows=data.getJSONArray("apps");
            for(int i=0;i<rows.length();i++) {
                JSONObject row=rows.getJSONObject(i);
                if(!pins.contains(row.getString("id"))) continue;
                try {
                    UserHandle user=profiles.get(row.getLong("serial"));
                    ComponentName component=ComponentName.unflattenFromString(row.getString("component"));
                    if(user==null || component==null) continue; // Removed/replaced profiles never reuse cached identities.
                    byte[] png=Base64.decode(row.getString("icon"),Base64.DEFAULT);
                    BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;
                    BitmapFactory.decodeByteArray(png,0,png.length,bounds);
                    if(bounds.outWidth!=ICON_SIZE || bounds.outHeight!=ICON_SIZE) continue;
                    Bitmap bitmap=BitmapFactory.decodeByteArray(png,0,png.length);
                    if(bitmap==null) continue;
                    AppCatalog.App app=new AppCatalog.App(component,row.getString("title"),
                            new BitmapDrawable(context.getResources(),bitmap),user,row.getLong("serial"),
                            !user.equals(Process.myUserHandle()) && users.isQuietModeEnabled(user),0,0);
                    if(app.id().equals(row.getString("id"))) apps.add(app);
                } catch(RuntimeException ignored) { /* Skip an invalid icon/profile, retain the other pins. */ }
            }
        } catch(Exception ignored) { /* Missing/corrupt cache falls back to background discovery. */ }
        return apps;
    }
    static void write(Context context,SharedPreferences prefs,List<AppCatalog.App> apps) {
        FileOutputStream output=null;
        AtomicFile file=file(context);
        try {
            Set<String> pins=prefs.getStringSet("pins",Set.of());
            JSONArray rows=new JSONArray();
            for(AppCatalog.App app:apps) {
                if(!pins.contains(app.id())) continue;
                Drawable.ConstantState state=app.icon.getConstantState();
                // Do not mutate a drawable attached to a UI when a provider cannot clone it.
                if(state==null) continue;
                Drawable icon=state.newDrawable(context.getResources()).mutate();
                Bitmap bitmap=Bitmap.createBitmap(ICON_SIZE,ICON_SIZE,Bitmap.Config.ARGB_8888);
                String encoded;
                try {
                    icon.setBounds(0,0,ICON_SIZE,ICON_SIZE);icon.draw(new Canvas(bitmap));
                    ByteArrayOutputStream png=new ByteArrayOutputStream();
                    if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,png)) continue;
                    encoded=Base64.encodeToString(png.toByteArray(),Base64.NO_WRAP);
                } finally {bitmap.recycle();}
                rows.put(new JSONObject().put("id",app.id()).put("component",app.component.flattenToString())
                        .put("title",app.title).put("serial",app.profileSerial).put("icon",encoded));
            }
            byte[] bytes=new JSONObject().put("version",1).put("apps",rows).toString().getBytes(StandardCharsets.UTF_8);
            if(bytes.length>MAX_BYTES) return;
            output=file.startWrite();output.write(bytes);file.finishWrite(output);output=null;
        } catch(Exception error) {if(output!=null) file.failWrite(output);}
    }
}
