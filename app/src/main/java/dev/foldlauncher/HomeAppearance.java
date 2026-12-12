package dev.foldlauncher;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Set;

/** Home and launcher look settings, all in the "launcher" preferences; SettingsActivity edits them and home redraws on change. */
final class HomeAppearance {
    static final String SIZE="homeIconSize",NAMES="homeShowAppNames",MODE="homeDisplayMode";
    static final String COLUMNS_COMPACT="homeColumnsCompact",COLUMNS_WIDE="homeColumnsWide",ROW_HEIGHT="homeRowHeight";
    static final String SHAPE="homeIconShape",LABEL_SIZE="homeLabelSize",TITLE="homeTitle",TAGLINE="homeClockTagline";
    static final String GLASS="glassOpacity",BLUR="glassBlur",TINT="glassTint";
    static final String DOCK="homeShowDock",DOCK_SEARCH="dockSearch",DOCK_APPS="dockAllApps",DOCK_EDIT="dockEdit",DOCK_SETTINGS="dockSettings";
    static final String SWIPE_SEARCH="swipeDownSearch",SWIPE_MENU="swipeAccessMenu",BUBBLE="utilityBubble",DOUBLE_TAP="doubleTapBeside",HOLD_EMPTY="holdEmptyEdits";
    /** Keys that change how panels are drawn; the cached search panel is rebuilt when one changes. */
    static final Set<String> LOOK=Set.of(GLASS,BLUR,TINT);
    private static final Set<String> KEYS=Set.of(SIZE,NAMES,MODE,COLUMNS_COMPACT,COLUMNS_WIDE,ROW_HEIGHT,SHAPE,LABEL_SIZE,TITLE,TAGLINE,
            GLASS,BLUR,TINT,DOCK,DOCK_SEARCH,DOCK_APPS,DOCK_EDIT,DOCK_SETTINGS,SWIPE_SEARCH,SWIPE_MENU,BUBBLE,DOUBLE_TAP,HOLD_EMPTY);

    /** A bounded integer setting; values snap to the step. */
    record Range(String key,int min,int max,int step,int fallback) {
        int get(SharedPreferences prefs) {
            int value=Math.max(min,Math.min(max,prefs.getInt(key,fallback)));
            return min+Math.round((value-min)/(float)step)*step;
        }
    }
    static final Range ICON=new Range(SIZE,32,80,4,56);
    static final Range COMPACT=new Range(COLUMNS_COMPACT,3,6,1,4);
    static final Range WIDE=new Range(COLUMNS_WIDE,6,10,1,8);
    static final Range ROW=new Range(ROW_HEIGHT,72,144,4,108);
    static final Range CORNERS=new Range(SHAPE,0,50,2,24);
    static final Range LABEL=new Range(LABEL_SIZE,9,16,1,11);
    static final Range OPACITY=new Range(GLASS,0,60,2,14);
    static final Range BLUR_RADIUS=new Range(BLUR,0,40,2,22);

    /** Panel tints: the colour laid over blurred glass, at the alpha the original blue used. */
    static final String[] TINT_NAMES={"Blue","Violet","Teal","Rose","Amber","Neutral"};
    private static final int[] TINTS={0x7F9AC8,0x9A84D6,0x5FB3A8,0xC98AA0,0xC9A46A,0x9AA0AA};

    private HomeAppearance() {}

    static boolean isKey(String key) {return KEYS.contains(key);}
    static SharedPreferences prefs(Context context) {return context.getSharedPreferences("launcher",Context.MODE_PRIVATE);}

    static boolean semicircle(SharedPreferences prefs) {return "semicircle".equals(prefs.getString(MODE,"grid"));}
    static int iconSize(SharedPreferences prefs) {return ICON.get(prefs);}
    static boolean showNames(SharedPreferences prefs) {return prefs.getBoolean(NAMES,false);}
    static int columns(SharedPreferences prefs,boolean expanded) {return (expanded ? WIDE : COMPACT).get(prefs);}
    static int rowHeight(SharedPreferences prefs) {return ROW.get(prefs);}
    /** Icon corner radius as a fraction of the icon: 0 is square, .5 is a circle. */
    static float corners(SharedPreferences prefs) {return CORNERS.get(prefs)/100f;}
    static int labelSize(SharedPreferences prefs) {return LABEL.get(prefs);}
    static String title(SharedPreferences prefs) {return prefs.getString(TITLE,"Fold");}
    static String tagline(SharedPreferences prefs) {return prefs.getString(TAGLINE,"A little room for everything.");}
    static boolean flag(SharedPreferences prefs,String key) {return prefs.getBoolean(key,!DOCK_EDIT.equals(key) && !DOCK_SETTINGS.equals(key) && !SWIPE_MENU.equals(key));}
    static int tintIndex(SharedPreferences prefs) {return Math.max(0,Math.min(TINTS.length-1,prefs.getInt(TINT,0)));}
    static int panelFill(Context context) {return OPACITY.get(prefs(context))*255/100<<24|0xFFFFFF;}
    static int panelTint(Context context) {return 0x26000000|TINTS[tintIndex(prefs(context))];}
    static float blur(Context context) {return BLUR_RADIUS.get(prefs(context));}
}
