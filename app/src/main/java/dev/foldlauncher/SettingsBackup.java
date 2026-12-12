package dev.foldlauncher;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Settings as a JSON file. Widget ids and task ids belong to this install, so they are never written or restored. */
final class SettingsBackup {
    private static final String FORMAT="fold-launcher-settings";
    private static final String[] FILES={"launcher","keyboardSettings","paneControls"};
    private SettingsBackup() {}

    private static boolean portable(String file,String key) {
        if(file.equals("launcher")) return !key.equals("widgets") && !key.equals("pendingWidget");
        if(file.equals("paneControls")) return !key.equals("leftTask") && !key.equals("rightTask");
        return true;
    }

    static void write(Context context,OutputStream out) throws IOException,JSONException {
        JSONObject root=new JSONObject().put("format",FORMAT).put("version",1);
        JSONObject files=new JSONObject();
        for(String name:FILES) {
            JSONObject values=new JSONObject();
            for(Map.Entry<String,?> entry:context.getSharedPreferences(name,Context.MODE_PRIVATE).getAll().entrySet()) {
                if(!portable(name,entry.getKey())) continue;
                Object value=entry.getValue();
                if(name.equals("launcher") && entry.getKey().startsWith("homeLayout") && value instanceof String layout) value=withoutWidgets(layout);
                JSONObject typed=new JSONObject();
                if(value instanceof Set<?> set) typed.put("type","set").put("value",new JSONArray(set));
                else if(value instanceof Boolean) typed.put("type","boolean").put("value",value);
                else if(value instanceof Integer) typed.put("type","int").put("value",value);
                else if(value instanceof Long) typed.put("type","long").put("value",value);
                else if(value instanceof Float) typed.put("type","float").put("value",((Float)value).doubleValue());
                else if(value instanceof String) typed.put("type","string").put("value",value);
                else continue;
                values.put(entry.getKey(),typed);
            }
            files.put(name,values);
        }
        out.write(root.put("preferences",files).toString(2).getBytes(StandardCharsets.UTF_8));
    }

    /** Replaces each saved file's portable values; widgets on this phone keep their places. */
    static void read(Context context,InputStream in) throws IOException,JSONException {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();byte[] buffer=new byte[8192];int n;
        while((n=in.read(buffer))>0) { bytes.write(buffer,0,n); if(bytes.size()>4_000_000) throw new IOException("file is too large"); }
        JSONObject root=new JSONObject(new String(bytes.toByteArray(),StandardCharsets.UTF_8));
        if(!FORMAT.equals(root.optString("format"))) throw new JSONException("not a Fold Launcher settings file");
        JSONObject files=root.getJSONObject("preferences");
        for(String name:FILES) {
            JSONObject values=files.optJSONObject(name);if(values==null) continue;
            SharedPreferences prefs=context.getSharedPreferences(name,Context.MODE_PRIVATE);
            SharedPreferences.Editor edit=prefs.edit();
            for(String key:prefs.getAll().keySet()) if(portable(name,key)) edit.remove(key);
            for(java.util.Iterator<String> keys=values.keys();keys.hasNext();) {
                String key=keys.next();if(!portable(name,key)) continue;
                JSONObject typed=values.getJSONObject(key);
                switch(typed.getString("type")) {
                    case "set" -> {
                        JSONArray items=typed.getJSONArray("value");Set<String> set=new HashSet<>();
                        for(int i=0;i<items.length();i++) set.add(items.getString(i));edit.putStringSet(key,set);
                    }
                    case "boolean" -> edit.putBoolean(key,typed.getBoolean("value"));
                    case "int" -> edit.putInt(key,typed.getInt("value"));
                    case "long" -> edit.putLong(key,typed.getLong("value"));
                    case "float" -> edit.putFloat(key,(float)typed.getDouble("value"));
                    case "string" -> {
                        String value=typed.getString("value");
                        edit.putString(key,name.equals("launcher") && key.startsWith("homeLayout") ? keepWidgets(prefs.getString(key,""),value) : value);
                    }
                    default -> { /* A newer file's type this version does not know. */ }
                }
            }
            edit.apply();
        }
    }

    private static String withoutWidgets(String saved) {
        HomeLayout layout=HomeLayout.read(64,saved);
        for(String key:layout.entries().keySet()) if(key.startsWith("widget:")) layout.remove(key);
        return layout.save();
    }

    /** Imported apps and clock positions, plus this phone's widgets wherever they still fit. */
    private static String keepWidgets(String current,String imported) {
        HomeLayout layout=HomeLayout.read(64,withoutWidgets(imported)),here=HomeLayout.read(64,current);
        for(Map.Entry<String,HomeLayout.Cell> entry:here.entries().entrySet())
            if(entry.getKey().startsWith("widget:")) layout.place(entry.getKey(),entry.getValue());
        return layout.save();
    }
}
