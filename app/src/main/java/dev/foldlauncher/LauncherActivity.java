package dev.foldlauncher;

import android.app.Activity;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.LauncherApps;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.UserManager;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.VelocityTracker;
import android.view.WindowInsets;
import android.view.WindowInsetsAnimation;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Fold Paper home: a fixed list of chosen apps that never scrolls, swipe down anywhere to search,
 * Enter opens the top result, and pane buttons move apps between full screen and the two halves.
 */
public class LauncherActivity extends Activity {
    static final String HOME_APPS="homeApps",TITLE="paperTitle",NOTES="paperNotes";
    private static final int SETTINGS=702;
    private AppCatalogStore catalog;
    private final AppCatalogStore.Listener catalogChanged=this::acceptCatalog;
    private List<AppCatalog.App> apps=new ArrayList<>();
    private List<AppCatalog.App> visibleResults=new ArrayList<>();
    private SharedPreferences preferences;
    private WidgetController widgets;
    private FrameLayout root;
    private FoldTransition foldTransition;
    private FoldHingeTrigger foldHinge;
    private FoldProbe foldProbe;
    private long probeConfigAt;
    private FrameLayout content;
    private PaperBackdrop backdrop;
    /** Home's text colours: ink on paper or a bright photo, cream with a soft shadow on a dark photo. */
    private record Tone(int ink,int muted,int rule,int accent,int paper,boolean shadow) {}
    private static final Tone ON_PAPER=new Tone(Paper.INK,Paper.MUTED,Paper.RULE,Paper.ACCENT,Paper.PAPER,false);
    private static final Tone ON_DARK=new Tone(0xFFFFF8EE,0xFFEFE6D6,0x66FFF8EE,0xFFFFB59E,Paper.INK,true);
    private Tone tone=ON_PAPER;
    private final Runnable wallpaperChanged=()->{if(content!=null) {content.removeCallbacks(this.refreshHome);content.post(this.refreshHome);}};
    private View home;
    private PaperPanel searchPanel;
    private EditText searchInput;
    private LinearLayout topCard,topActions;
    private ImageView topIcon;
    private LetterStrip letters;
    private char letterDown;
    private boolean letterWasSelected;
    private TextView topName;
    private ListView resultsList;
    private final SearchResultAdapter searchResultAdapter=new SearchResultAdapter();
    private TextView searchStatus;
    private LinearLayout profileTabs;
    private int profileFilter;
    private LauncherApps launcherApps;
    private boolean searchVisible;
    private PaperHomeEditor editor;
    private boolean appsLoaded;
    private boolean expanded;
    private final Runnable refreshHome=this::renderHome;
    /** Which of today's quotes leads on home; moves on each time home comes back to the front. */
    private int quoteTurn;
    private float downX,downY;
    private boolean swipeCandidate,menuCandidate;
    private boolean searchDragging,searchTouchCaptured,searchClosing;
    private boolean searchRegrabCandidate,searchRegrabDragging;
    private float searchDragDistance,searchDragOriginY,searchDragOriginProgress;
    private boolean searchResultsDirty=true;
    private int searchKeyboardRequest;
    private boolean imeInsetsAnimating;
    private WindowInsetsAnimation activeImeAnimation;
    private boolean searchOwnsImeInsets;
    private WindowInsets lastWindowInsets;
    private int imeInsetStart,imeInsetTarget;
    private int searchViewportInset;
    private float searchProgress;
    private ValueAnimator searchAnimator;
    private VelocityTracker searchVelocity;
    private final Runnable warmSearch=()->{
        if(isDestroyed() || searchVisible || editor!=null || !appsLoaded) return;
        ensureSearchPanel();
        if(letters.selected()!=0) {letters.select((char)0);searchResultsDirty=true;}
        if(searchInput.length()>0) searchInput.setText("");
        else if(searchResultsDirty) updateSearch();
        attachSearchPanel(false);
        searchPanel.setCoveredBottom(0,true);
        content.postOnAnimation(()->{
            if(!hasWindowFocus() || searchVisible || editor!=null || swipeCandidate || searchTouchCaptured || searchPanel.getHeight()==0) return;
            // Populate display lists and icon textures before the first swipe.
            searchPanel.setLayerType(View.LAYER_TYPE_HARDWARE,null);
            searchPanel.buildLayer();
            searchPanel.setLayerType(View.LAYER_TYPE_NONE,null);
        });
    };
    private final List<View> gestureExclusions=new ArrayList<>();
    private long downTime;
    private final SharedPreferences.OnSharedPreferenceChangeListener homeChanged=(prefs,key)->{
        if(key==null || content==null || isDestroyed()) return;
        if(PaperBackdrop.VEIL.equals(key) || PaperBackdrop.DIM.equals(key)) {backdrop.invalidate();wallpaperChanged.run();return;}
        if(editor!=null) return;
        // Search rows keep their icons until rebound, so a new icon style needs a fresh panel.
        if(LineIcons.STYLE.equals(key) && searchPanel!=null && !searchVisible) {content.removeView(searchPanel);searchPanel=null;}
        if(HOME_APPS.equals(key) || "widgets".equals(key) || TITLE.equals(key) || NOTES.equals(key) || LineIcons.STYLE.equals(key) || PaperTasks.KEY.equals(key) || PaperQuotes.KEY.equals(key)) {
            content.removeCallbacks(refreshHome);content.post(refreshHome);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        // Android 15 draws targetSdk-35 apps edge to edge on its own; earlier versions need asking.
        getWindow().setDecorFitsSystemWindows(false);
        preferences=getSharedPreferences("launcher",MODE_PRIVATE);
        launcherApps=getSystemService(LauncherApps.class);
        catalog=AppCatalogStore.get(this);
        AppCatalogStore.Snapshot initial=catalog.current();
        apps=AppCatalog.withUsage(initial.apps(),preferences);appsLoaded=initial.complete();
        widgets=new WidgetController(this,preferences,id->{renderHome();if(editor!=null) editor.widgetsChanged();});
        preferences.registerOnSharedPreferenceChangeListener(homeChanged);
        root=new FrameLayout(this);
        backdrop=new PaperBackdrop(this);root.addView(backdrop,fill());
        content=new FrameLayout(this);
        root.addView(content,fill());
        root.setOnApplyWindowInsetsListener((view,insets)->{
            lastWindowInsets=insets;
            if(!imeInsetsAnimating) applyContentInsets(insets);
            return insets;
        });
        root.setWindowInsetsAnimationCallback(new WindowInsetsAnimation.Callback(
                WindowInsetsAnimation.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
            @Override public void onPrepare(WindowInsetsAnimation animation) {
                if((animation.getTypeMask()&WindowInsets.Type.ime())!=0) {
                    activeImeAnimation=animation;imeInsetsAnimating=true;
                    imeInsetStart=searchVisible ? searchViewportInset : content.getPaddingBottom();
                    if(searchVisible) applySearchViewport(false);
                }
            }
            @Override public WindowInsetsAnimation.Bounds onStart(WindowInsetsAnimation animation,WindowInsetsAnimation.Bounds bounds) {
                if(animation==activeImeAnimation) {
                    int base=lastWindowInsets==null ? 0 : lastWindowInsets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()).bottom;
                    int low=Math.max(base,bounds.getLowerBound().bottom),high=Math.max(base,bounds.getUpperBound().bottom);
                    high=Math.max(high,KeyboardGeometry.bottomInset(getWindowManager().getCurrentWindowMetrics().getBounds()));
                    // One UI can expose the old inset and empty bounds until onEnd; our keyboard supplies its measured frame.
                    imeInsetTarget=searchClosing || Math.abs(imeInsetStart-high)<Math.abs(imeInsetStart-low) ? low : high;
                }
                return bounds;
            }
            @Override public WindowInsets onProgress(WindowInsets insets,List<WindowInsetsAnimation> running) {
                for(WindowInsetsAnimation animation:running) {
                    if(imeInsetsAnimating && animation==activeImeAnimation) {
                        Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                        int bottom=Math.round(imeInsetStart+(imeInsetTarget-imeInsetStart)*animation.getInterpolatedFraction());
                        applyAnimatedContentInsets(safe,Math.max(safe.bottom,bottom));return insets;
                    }
                }
                applyContentInsets(insets);return insets;
            }
            @Override public void onEnd(WindowInsetsAnimation animation) {
                if(animation==activeImeAnimation) {
                    activeImeAnimation=null;imeInsetsAnimating=false;
                    if(lastWindowInsets!=null) applyContentInsets(lastWindowInsets);
                }
            }
        });
        foldTransition=new FoldTransition(this,root);
        foldHinge=new FoldHingeTrigger(this,this::hingeClosing);
        setContentView(foldTransition);
        foldProbe=new FoldProbe(this);foldProbe.start();foldProbe.event("create "+getClass().getSimpleName());
        foldTransition.getViewTreeObserver().addOnDrawListener(()->{
            if(probeConfigAt!=0 && android.os.SystemClock.uptimeMillis()-probeConfigAt<1500)
                foldProbe.event("draw "+foldTransition.getWidth()+"x"+foldTransition.getHeight());
        });
        renderHome();
        catalog.observe(catalogChanged);
        restoreFoldHomeState(state);
    }

    private void applyContentInsets(WindowInsets insets) {
        if(!searchVisible && !imeInsetsAnimating && !insets.isVisible(WindowInsets.Type.ime())) searchOwnsImeInsets=false;
        Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
        Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
        applyAnimatedContentInsets(bars,safe.bottom);
        if(searchVisible) applySearchViewport(true);
    }

    private void applyAnimatedContentInsets(Insets bars,int bottom) {
        content.setPadding(bars.left,bars.top,bars.right,searchVisible || searchOwnsImeInsets ? bars.bottom : bottom);
        searchViewportInset=bottom;
        if(searchVisible) applySearchViewport(false);
    }

    private void applySearchViewport(boolean settled) {
        if(searchPanel==null) return;
        searchPanel.setCoveredBottom(Math.max(0,searchViewportInset-content.getPaddingBottom()),settled);
    }

    @Override protected void onStart() {
        super.onStart();
        widgets.start();
        foldHinge.start();
        foldProbe.start();foldProbe.event("start");
        foldTransition.hingeStart();
        WallpaperStore.observe(this,wallpaperChanged);
        PaperNotifications.setListener(refreshHome);
    }

    @Override protected void onResume() {
        super.onResume();
        foldTransition.resume();
        foldProbe.event("resume");
        catalog.ensureLoaded();
        apps=AppCatalog.withUsage(apps,preferences);searchResultsDirty=true;
        if(searchVisible) updateSearch();
        else {content.removeCallbacks(warmSearch);content.postDelayed(warmSearch,200);}
        quoteTurn++;
        renderHome();
        PaneGestureService.resumeIfEnabled(this);
    }

    @Override protected void onPause() {
        foldTransition.pause();
        foldProbe.event("pause");
        super.onPause();
    }

    @Override protected void onStop() {
        foldHinge.stop();
        foldProbe.event("stop");
        foldTransition.hingeStop();
        WallpaperStore.removeObserver(wallpaperChanged);
        PaperNotifications.setListener(null);
        searchKeyboardRequest++;
        if(searchDragging || searchClosing) hideSearch();
        else if(searchVisible) {cancelSearchAnimation();setSearchProgress(1f);}
        recycleSearchVelocity();searchTouchCaptured=false;swipeCandidate=false;
        widgets.stop();
        super.onStop();
    }

    @Override protected void onDestroy() {
        foldTransition.stop();
        foldProbe.event("destroy");foldProbe.stop();
        catalog.removeObserver(catalogChanged);
        preferences.unregisterOnSharedPreferenceChangeListener(homeChanged);
        content.removeCallbacks(refreshHome);content.removeCallbacks(warmSearch);
        cancelSearchAnimation();recycleSearchVelocity();
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("searchVisible",searchVisible && !searchDragging && !searchClosing);
        state.putInt("profileFilter",profileFilter);
        if(searchVisible) state.putString("query",searchInput.getText().toString());
        if(editor!=null) state.putBundle("homeEdit",editor.state());
        super.onSaveInstanceState(state);
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        probeConfigAt=android.os.SystemClock.uptimeMillis();
        foldProbe.event("config "+configuration.screenWidthDp+"x"+configuration.screenHeightDp);
        foldTransition.configurationChanged();
        String query=searchVisible && !searchDragging && !searchClosing ? searchInput.getText().toString() : null;
        Bundle editing=editor==null ? null : editor.state();
        hideSearch();
        if(editing!=null) {closeEditor();}
        // The search sheet's two-column or single-column body depends on the screen.
        if(searchPanel!=null) {content.removeView(searchPanel);searchPanel=null;}
        renderHome();
        if(editing!=null) showEditor(editing);
        if(query!=null) {showSearch(false);searchInput.setText(query);}
    }

    @Override public void onMultiWindowModeChanged(boolean inMultiWindow,Configuration configuration) {
        super.onMultiWindowModeChanged(inMultiWindow,configuration);
        renderHome();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        foldProbe.event("focus "+focused);
        // The other half may have changed apps while this home stayed resumed beside it.
        if(focused && isInMultiWindowMode()) renderHome();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        hideSearch();
        closeEditor();
    }

    private void hingeClosing() {
        foldProbe.event("hingeClosing");
        if(getClass()==LauncherActivity.class) {
            Bundle state=new Bundle();onSaveInstanceState(state);
            Intent continuation=new Intent(this,FoldContinuityActivity.class)
                    .putExtra("foldHomeState",state)
                    .putExtra("foldClosing",true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_NO_ANIMATION);
            startActivity(continuation,android.app.ActivityOptions.makeCustomAnimation(this,0,0).toBundle());
        } else beginFoldClosing();
    }

    protected final void beginFoldClosing() {foldTransition.closingStarted();}

    protected final void restoreFoldHomeState(Bundle state) {
        if(state==null) return;
        if(state.containsKey("homeEdit")) showEditor(state.getBundle("homeEdit"));
        else if(state.getBoolean("searchVisible")) {
            profileFilter=state.getInt("profileFilter",0);showSearch(false);
            searchInput.setText(state.getString("query",""));
        }
    }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request==SETTINGS) {
            int action=result==RESULT_OK && data!=null ? data.getIntExtra(SettingsActivity.ACTION,0) : 0;
            if(action==SettingsActivity.EDIT) showEditor(null);
            else if(action==SettingsActivity.ADD_WIDGET) chooseWidget();
            return;
        }
        widgets.result(request,result);
    }

    private void reloadApps() {if(!isDestroyed()) catalog.refresh();}

    private void acceptCatalog(AppCatalogStore.Snapshot snapshot) {
        if(isDestroyed()) return;
        apps=AppCatalog.withUsage(snapshot.apps(),preferences);searchResultsDirty=true;
        appsLoaded=snapshot.complete();
        renderHome();
        if(searchVisible) updateSearch();
        else {content.removeCallbacks(warmSearch);content.postDelayed(warmSearch,200);}
        if(editor!=null) editor.updateApps(apps);
    }

    /** Home's ordered app ids. A first run takes apps from an imported Fold Launcher backup, or the most used apps. */
    private List<String> homeOrder() {
        String saved=preferences.getString(HOME_APPS,null);
        List<String> order=new ArrayList<>();
        if(saved!=null) {for(String id:saved.split("\n")) if(!id.isEmpty()) order.add(id);return order;}
        if(!appsLoaded || apps.isEmpty()) return order;
        Set<String> imported=preferences.getStringSet("pins",null);
        List<AppCatalog.App> picks=new ArrayList<>();
        if(imported==null) picks.addAll(starterApps());
        else {
            for(AppCatalog.App app:apps) if(imported.contains(app.id())) picks.add(app);
            picks.sort((a,b)->String.CASE_INSENSITIVE_ORDER.compare(a.label(),b.label()));
        }
        int limit=imported==null ? PaperHomeEditor.COVER_APPS : PaperHomeEditor.MAX_APPS;
        for(AppCatalog.App app:picks.subList(0,Math.min(limit,picks.size()))) order.add(app.id());
        saveOrder(order);
        return order;
    }
    /**
     * A fresh install has no launch counts, so home starts with the phone's own everyday apps (phone, messages,
     * camera, browser, …) found through the intents that open them, then fills up with the rest alphabetically.
     */
    private List<AppCatalog.App> starterApps() {
        Intent[] roles={
                new Intent(Intent.ACTION_DIAL),
                new Intent(Intent.ACTION_SENDTO,android.net.Uri.parse("smsto:")),
                new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE),
                new Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://example.com")),
                new Intent(Intent.ACTION_VIEW,android.net.Uri.parse("geo:0,0")),
                new Intent(Intent.ACTION_SENDTO,android.net.Uri.parse("mailto:")),
                new Intent(Intent.ACTION_VIEW,android.net.Uri.parse("content://media/internal/images/media")),
                new Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS),
                new Intent(android.provider.Settings.ACTION_SETTINGS),
                new Intent(Intent.ACTION_VIEW,android.net.Uri.parse("market://details?id=dev.fold.paper"))};
        List<String> packages=new ArrayList<>();
        android.content.pm.PackageManager pm=getPackageManager();
        for(Intent role:roles) {
            try {
                android.content.pm.ResolveInfo info=pm.resolveActivity(role,android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
                if(info==null || info.activityInfo==null) continue;
                String pkg=info.activityInfo.packageName;
                // "android" is the chooser: no single default app for this role.
                if(!"android".equals(pkg) && !packages.contains(pkg)) packages.add(pkg);
            } catch(RuntimeException ignored) {}
        }
        List<AppCatalog.App> picks=new ArrayList<>();
        for(String pkg:packages) for(AppCatalog.App app:apps)
            if(!app.work && app.component.getPackageName().equals(pkg)) {picks.add(app);break;}
        List<AppCatalog.App> rest=new ArrayList<>();
        for(AppCatalog.App app:apps) if(!app.work && !picks.contains(app) && !getPackageName().equals(app.component.getPackageName())) rest.add(app);
        rest.sort((a,b)->String.CASE_INSENSITIVE_ORDER.compare(a.label(),b.label()));
        int room=6-picks.size();
        for(int i=0;i<room && i<rest.size();i++) picks.add(rest.get(i));
        return picks;
    }
    private void saveOrder(List<String> order) {preferences.edit().putString(HOME_APPS,String.join("\n",order)).apply();}

    private void renderHome() {
        if(content==null) return;
        gestureExclusions.clear();
        // Wide and tall: an unfolded foldable or a tablet. A phone turned sideways is wide but short, and keeps
        // the one-column home.
        android.content.res.Configuration shape=getResources().getConfiguration();
        expanded=shape.screenWidthDp>=600 && shape.screenHeightDp>=480;
        if(home!=null) content.removeView(home);
        List<AppCatalog.App> chosen=new ArrayList<>();
        for(String id:homeOrder()) for(AppCatalog.App app:apps) if(app.id().equals(id)) {chosen.add(app);break;}
        Tone previous=tone;
        tone=WallpaperTone.dark(WallpaperStore.current(),PaperBackdrop.veil(this)) ? ON_DARK : ON_PAPER;
        if(tone!=previous && searchPanel!=null && !searchVisible) {content.removeView(searchPanel);searchPanel=null;}
        LinearLayout page=expanded ? openHome(chosen) : closedHome(chosen);
        applyTone(page);updateBars();
        page.setOnLongClickListener(v->{homeOptions();return true;});
        home=page;content.addView(page,0,fill());
        if(searchVisible || editor!=null) home.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        setSearchProgress(searchProgress);
    }

    /** Unfolded: masthead, then the clock, widgets and pane bar on the left and two columns of apps on the right. */
    private LinearLayout openHome(List<AppCatalog.App> chosen) {
        LinearLayout page=column();page.setPadding(dp(40),dp(20),dp(40),dp(22));
        LinearLayout masthead=row();masthead.setPadding(0,0,0,dp(8));masthead.setBackground(Paper.ruled(this,tone.ink,dp(1)));
        masthead.addView(dateLine("EEEEdMMMM",true),new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        TextView title=Paper.serif(this,title(),20,600);title.setGravity(Gravity.CENTER);
        masthead.addView(title,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView hint=Paper.label(this,"Swipe ↓ to search",tone.muted);hint.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        masthead.addView(hint,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        page.addView(masthead);

        LinearLayout body=row();body.setGravity(Gravity.TOP);body.setPadding(0,dp(22),0,0);
        page.addView(body,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1));
        LinearLayout left=column();left.setPadding(0,0,dp(32),0);
        left.setBackground(sideRule());
        left.addView(clock(104));
        LinearLayout.LayoutParams tasksParams=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        tasksParams.topMargin=dp(14);
        left.addView(tasksBlock(4,false),tasksParams);
        left.addView(quotesBlock(3,3,true));
        left.addView(widgetStack(),new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1));
        View bar=paneBar();if(bar!=null) left.addView(bar);
        body.addView(left,new LinearLayout.LayoutParams(dp(300),ViewGroup.LayoutParams.MATCH_PARENT));
        HomeList list=appList(chosen,2,64,64,24);
        LinearLayout.LayoutParams listParams=new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.MATCH_PARENT,1);listParams.leftMargin=dp(48);
        body.addView(list,listParams);
        return page;
    }

    /** Folded, or in one half: a small masthead, the clock, widgets, then the apps near the thumb. */
    private LinearLayout closedHome(List<AppCatalog.App> chosen) {
        LinearLayout page=column();page.setPadding(dp(26),dp(16),dp(26),dp(18));
        LinearLayout masthead=row();masthead.setPadding(0,0,0,dp(6));masthead.setBackground(Paper.ruled(this,tone.ink,dp(1)));
        masthead.addView(dateLine("EEEdMMM",true),new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        masthead.addView(Paper.serif(this,title(),17,600));
        page.addView(masthead);
        // The clock only needs the left half of this line; today's tasks take the space beside it,
        // so the list costs the app rows nothing.
        LinearLayout top=row();top.setGravity(Gravity.BOTTOM);
        top.addView(clock(84));
        LinearLayout.LayoutParams tasksParams=new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1);
        tasksParams.leftMargin=dp(20);tasksParams.bottomMargin=dp(8);
        top.addView(tasksBlock(3,true),tasksParams);
        page.addView(top);
        View quotes=quotesBlock(1,2,false);if(quotes!=null) page.addView(quotes);
        // Widgets get at most a third of the screen; the apps always keep the space nearest the thumb.
        int widgetCap=dp(getResources().getConfiguration().screenHeightDp*.3f);
        View stack=widgetStack();
        if(stack instanceof ViewGroup group && group.getChildCount()>0) {
            FrameLayout capped=new FrameLayout(this){
                @Override protected void onMeasure(int w,int h) {
                    super.onMeasure(w,MeasureSpec.makeMeasureSpec(Math.min(widgetCap,MeasureSpec.getMode(h)==MeasureSpec.UNSPECIFIED ? widgetCap : MeasureSpec.getSize(h)),MeasureSpec.AT_MOST));
                }
            };
            capped.addView(stack,new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
            page.addView(capped);
        }
        // A quote for today may take two lines above the list; rows give up to 4 dp more before an app is left out.
        page.addView(appList(chosen,1,42,58,0),new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1));
        View bar=paneBar();if(bar!=null) page.addView(bar);
        return page;
    }

    /** Serif text starts as paper ink; recolour it and add a shadow so cream text holds on a busy photo. */
    private void applyTone(View view) {
        if(view==topCard) return;
        if(view instanceof TextView text && text.getTag(R.id.keep_text_color)==null) {
            int color=text.getCurrentTextColor();
            if(color==Paper.INK) text.setTextColor(tone.ink);
            else if(color==Paper.MUTED) text.setTextColor(tone.muted);
            else if(color==Paper.ACCENT) text.setTextColor(tone.accent);
            if(tone.shadow && text.getCurrentTextColor()!=tone.paper) text.setShadowLayer(dp(6),0,dp(1),0x99000000);
        }
        if(view instanceof ViewGroup group) for(int i=0;i<group.getChildCount();i++) applyTone(group.getChildAt(i));
    }

    /** Light system bar icons over a dark photo; dark ones over paper and the editor. */
    private void updateBars() {
        int light=android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        android.view.WindowInsetsController bars=getWindow().getInsetsController();
        if(bars!=null) bars.setSystemBarsAppearance(tone.shadow && editor==null ? 0 : light,light);
    }

    private String title() {return preferences.getString(TITLE,"The Fold");}

    /** A thin vertical rule along the right edge of the left column. */
    private android.graphics.drawable.Drawable sideRule() {
        android.graphics.drawable.LayerDrawable layers=new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{Paper.fill(tone.rule,0)});
        layers.setLayerGravity(0,Gravity.END|Gravity.FILL_VERTICAL);layers.setLayerWidth(0,dp(1));
        return layers;
    }

    private TextClock dateLine(String skeleton,boolean small) {
        TextClock date=new TextClock(this);
        String pattern=DateFormat.getBestDateTimePattern(Locale.getDefault(),skeleton);
        date.setFormat12Hour(pattern);date.setFormat24Hour(pattern);
        Paper.sans(date,small ? 11 : 14,tone.muted,true);date.setLetterSpacing(small ? .14f : 0f);date.setAllCaps(small);
        date.setSingleLine(true);return date;
    }

    private TextClock clock(float size) {
        TextClock clock=new TextClock(this);clock.setId(R.id.home_clock);
        clock.setFormat12Hour("h:mm");clock.setFormat24Hour("HH:mm");
        Paper.serif(clock,size,300);clock.setLetterSpacing(-.04f);clock.setSingleLine(true);
        clock.setPadding(0,dp(14),0,0);
        clock.setOnLongClickListener(v->{homeOptions();return true;});
        return clock;
    }

    /**
     * Today's open tasks on home. Tap a ring to finish one; tap anywhere else for the full list.
     * Beside the clock there is room for three lines, so the "new task" line gives way once three are open.
     */
    private View tasksBlock(int limit,boolean beside) {
        List<PaperTasks.Task> open=PaperTasks.open(this);
        LinearLayout block=column();
        LinearLayout head=row();head.setPadding(0,0,0,dp(4));head.setBackground(Paper.ruled(this,tone.rule,dp(1)));
        head.addView(Paper.label(this,"Today",Paper.MUTED),new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        head.addView(Paper.label(this,open.isEmpty() ? "Clear" : open.size()+" open",Paper.MUTED));
        block.addView(head);
        int rowHeight=dp(beside ? 28 : 36);
        for(int i=0;i<Math.min(limit,open.size());i++) {
            PaperTasks.Task task=open.get(i);
            LinearLayout line=row();
            View ring=new View(this);ring.setBackground(Paper.outline(tone.ink,dp(1.5f),dp(8)));
            FrameLayout hit=new FrameLayout(this);
            hit.addView(ring,new FrameLayout.LayoutParams(dp(16),dp(16),Gravity.CENTER_VERTICAL));
            hit.setContentDescription("Finish "+task.text());
            hit.setOnClickListener(v->{
                v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                ring.setBackground(Paper.fill(tone.accent,dp(8)));
                line.animate().alpha(0f).setDuration(220).withEndAction(()->PaperTasks.toggle(this,task.id())).start();
            });
            line.addView(hit,new LinearLayout.LayoutParams(dp(28),rowHeight));
            TextView text=Paper.sans(this,task.text(),beside ? 15 : 17,Paper.INK,false);
            text.setSingleLine(true);text.setEllipsize(TextUtils.TruncateAt.END);
            line.addView(text,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            line.setOnClickListener(v->PaperTasks.show(this,false));
            block.addView(line,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,rowHeight));
        }
        if(!beside || open.size()<limit) {
            TextView more=Paper.sans(this,open.size()>limit ? "+ "+(open.size()-limit)+" more" : "+ New task",13,Paper.MUTED,false);
            more.setMinHeight(dp(28));
            more.setOnClickListener(v->PaperTasks.show(this,open.size()<=limit));
            if(beside && PaperQuotes.today(this).isEmpty()) {
                // Folded there is no room for a separate invitation, so it shares the "new task" line.
                LinearLayout adds=row();
                adds.addView(more,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
                TextView quote=Paper.sans(this,"+ Quote for today",13,Paper.MUTED,false);quote.setMinHeight(dp(28));quote.setGravity(Gravity.CENTER_VERTICAL|Gravity.END);
                quote.setOnClickListener(v->PaperQuotes.show(this,true));
                adds.addView(quote);block.addView(adds);
            } else block.addView(more);
        }
        block.setContentDescription("Tasks, "+(open.isEmpty() ? "none open" : open.size()+" open"));
        block.setOnClickListener(v->PaperTasks.show(this,false));
        return block;
    }

    /**
     * Today's quotes to self, set like a block quote. Folded there is room for one, so each return to home
     * shows the next; unfolded up to three. Tap for the sheet. Null when there is nothing to show and no
     * room for an invitation.
     */
    private View quotesBlock(int limit,int lines,boolean invite) {
        List<PaperQuotes.Quote> today=PaperQuotes.today(this);
        if(today.isEmpty() && !invite) return null;
        LinearLayout block=column();block.setPadding(0,dp(invite ? 10 : 4),0,dp(6));
        if(today.isEmpty()) {
            TextView more=Paper.sans(this,"+ Quote for today",13,Paper.MUTED,false);more.setMinHeight(dp(28));more.setGravity(Gravity.CENTER_VERTICAL);
            more.setOnClickListener(v->PaperQuotes.show(this,true));
            block.addView(more);return block;
        }
        int shown=Math.min(limit,today.size());
        for(int i=0;i<shown;i++) {
            PaperQuotes.Quote quote=today.get(Math.floorMod(quoteTurn+i,today.size()));
            LinearLayout line=row();line.setGravity(Gravity.TOP);
            View bar=new View(this);bar.setBackgroundColor(tone.accent);
            LinearLayout.LayoutParams barParams=new LinearLayout.LayoutParams(dp(2),ViewGroup.LayoutParams.MATCH_PARENT);
            barParams.topMargin=dp(3);barParams.bottomMargin=dp(3);
            line.addView(bar,barParams);
            TextView text=Paper.serif(this,quote.text(),17,300);
            // Slanted in the paint: swapping the typeface for an italic one would drop the font's weight setting.
            text.getPaint().setTextSkewX(-.18f);text.setLineSpacing(dp(2),1f);
            text.setMaxLines(lines);text.setEllipsize(TextUtils.TruncateAt.END);text.setPadding(dp(10),0,0,0);
            line.addView(text,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            LinearLayout.LayoutParams lineParams=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
            if(i>0) lineParams.topMargin=dp(8);
            block.addView(line,lineParams);
        }
        if(today.size()>shown) {
            TextView more=Paper.label(this,today.size()+" today · the next one when you come back",Paper.MUTED);
            more.setPadding(dp(12),dp(4),0,0);block.addView(more);
        }
        block.setContentDescription("Quotes for today: "+today.size());
        block.setOnClickListener(v->PaperQuotes.show(this,false));
        return block;
    }

    private View widgetStack() {
        LinearLayout stack=column();stack.setPadding(0,dp(10),0,0);
        for(int id:widgets.ids()) {
            AppWidgetProviderInfo info=widgets.info(id);AppWidgetHostView widget=widgets.view(id);
            if(info==null || widget==null) continue;
            gestureExclusions.add(widget);
            widget.addOnLayoutChangeListener((v,l,t,r,b,oldL,oldT,oldR,oldB)->{
                if(r<=l || b<=t || (r-l==oldR-oldL && b-t==oldB-oldT)) return;
                float density=getResources().getDisplayMetrics().density;
                widget.updateAppWidgetSize(new Bundle(),List.of(new android.util.SizeF((r-l)/density,(b-t)/density)));
            });
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,Math.max(dp(96),info.minHeight));
            params.bottomMargin=dp(12);stack.addView(widget,params);
        }
        return stack;
    }

    /** The whole display is phone-sized: the cover screen, where there is no second half to open an app beside. */
    private boolean folded() {
        android.graphics.Rect bounds=getWindowManager().getMaximumWindowMetrics().getBounds();
        return Math.min(bounds.width(),bounds.height())/getResources().getDisplayMetrics().density<600;
    }

    private HomeList appList(List<AppCatalog.App> chosen,int columns,int minRowDp,int maxRowDp,int gapDp) {
        HomeList list=new HomeList(this,columns,dp(minRowDp),dp(maxRowDp),dp(gapDp));list.setContentDescription("Home apps");
        boolean notes=preferences.getBoolean(NOTES,true) && PaperNotifications.allowed(this);
        // Waiting for a possible second tap delays every launch, so it is only worth it where "beside home" exists.
        boolean doubleTap=HomeAppearance.flag(preferences,HomeAppearance.DOUBLE_TAP) && !folded();
        float nameSize=expanded ? 24 : chosen.size()>8 ? 24 : 26;
        for(AppCatalog.App app:chosen) {
            LinearLayout row=row();row.setId(R.id.app_home_tile);row.setTag(app.id());
            row.setBackground(Paper.pressable(Paper.fill(0,dp(10)),dp(10)));
            String line=notes ? PaperNotifications.line(app.component.getPackageName()) : null;
            // With every icon one colour, the accent is the glanceable cue: this app has something waiting.
            ImageView icon=icon(app,30);
            if(line!=null) LineIcons.show(icon,app,tone.accent);
            row.addView(icon,new LinearLayout.LayoutParams(dp(30),dp(30)));
            LinearLayout text=column();text.setPadding(dp(14),0,0,0);
            TextView name=Paper.serif(this,app.displayTitle(),nameSize,300);name.setSingleLine(true);name.setEllipsize(TextUtils.TruncateAt.END);
            text.addView(name);
            if(line!=null) {
                TextView note=Paper.sans(this,line,12,tone.accent,false);note.setSingleLine(true);note.setEllipsize(TextUtils.TruncateAt.END);
                text.addView(note);
            }
            row.addView(text,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            row.setContentDescription(app.displayTitle()+(line!=null ? ", "+line : "")+(app.paused ? ", work apps paused" : ""));
            row.setAlpha(app.paused ? .55f : 1f);
            row.setOnClickListener(v->openApp(app));
            row.setOnLongClickListener(v->{appOptions(app);return true;});
            if(doubleTap) AppTapGesture.attach(row,()->hasWindowFocus() && editor==null && !searchVisible,()->openInAvailablePane(app));
            list.addView(row);
        }
        if(chosen.isEmpty() && appsLoaded) {
            TextView empty=Paper.serif(this,"Hold the paper to choose your home apps.",20,300);
            empty.setTextColor(tone.muted);list.addView(empty);
        }
        return list;
    }

    /** Which app is in each half, and one tap from half to full screen or from full screen to a half. */
    private View paneBar() {
        Rect display=getWindowManager().getMaximumWindowMetrics().getBounds();
        if(display.width()/getResources().getDisplayMetrics().density<600) return null; // Cover screen: no splits.
        LinearLayout bar=column();bar.setPadding(0,dp(12),0,0);
        bar.addView(Paper.label(this,"On screen",tone.muted));
        LinearLayout chips=row();chips.setPadding(0,dp(8),0,0);bar.addView(chips);
        if(isInMultiWindowMode()) {
            int side=ourSide();
            String[] halves=PaneAccessibilityService.halves();
            String otherPkg=halves==null ? null : halves[1-side];
            String other=otherPkg==null ? "Other app" : labelFor(otherPkg);
            TextView ours=chip(side==0 ? "◧ Home" : "Home ◨",true,"Home is in this half",null);
            TextView full=chip("▢ "+other+" full",false,"Make "+other+" full screen",()->PaneAccessibilityService.makeFull(1-side,this::toastIfAny));
            View[] order=side==0 ? new View[]{ours,full} : new View[]{full,ours};
            for(View chip:order) addChip(chips,chip);
            return bar;
        }
        // Other launchers are not apps to work beside.
        Set<String> launchers=new java.util.HashSet<>();
        for(android.content.pm.ResolveInfo info:getPackageManager().queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),0))
            launchers.add(info.activityInfo.packageName);
        List<AppCatalog.App> recent=new ArrayList<>();
        for(AppCatalog.App app:apps) if(!app.work && app.lastOpened()>0 && !launchers.contains(app.component.getPackageName())) recent.add(app);
        recent.sort((a,b)->Long.compare(b.lastOpened(),a.lastOpened()));
        for(AppCatalog.App app:recent.subList(0,Math.min(2,recent.size())))
            addChip(chips,chip(app.label()+" ◨",false,"Open "+app.label()+" beside home",()->openInAvailablePane(app)));
        if(recent.isEmpty()) chips.addView(Paper.sans(this,"Hold an app, then Open beside home.",13,tone.muted,false));
        return bar;
    }
    private void addChip(LinearLayout chips,View chip) {
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,dp(46),1);
        if(chips.getChildCount()>0) params.leftMargin=dp(8);chips.addView(chip,params);
    }
    private TextView chip(String title,boolean dark,String description,Runnable click) {
        TextView view=Paper.sans(this,title,14,dark ? tone.paper : tone.ink,false);view.setGravity(Gravity.CENTER);
        view.setSingleLine(true);view.setEllipsize(TextUtils.TruncateAt.END);view.setPadding(dp(12),0,dp(12),0);
        view.setBackground(dark ? Paper.fill(tone.ink,dp(23)) : Paper.pressable(Paper.outline(tone.ink,dp(1),dp(23)),dp(23)));
        // A filled chip already contrasts with its own fill; applyTone must not recolour it to match the fill.
        if(dark) view.setTag(R.id.keep_text_color,true);
        view.setContentDescription(description);
        if(click!=null) view.setOnClickListener(v->click.run());
        return view;
    }

    private int ourSide() {
        Rect bounds=getWindowManager().getCurrentWindowMetrics().getBounds();
        return bounds.centerX()<getWindowManager().getMaximumWindowMetrics().getBounds().width()/2 ? 0 : 1;
    }
    private String labelFor(String pkg) {
        for(AppCatalog.App app:apps) if(!app.work && app.component.getPackageName().equals(pkg)) return app.label();
        if(pkg.equals(getPackageName())) return "Home";
        try {return getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg,0)).toString();}
        catch(android.content.pm.PackageManager.NameNotFoundException gone) {return "Other app";}
    }
    private void toastIfAny(String message) {if(!message.isEmpty()) Toast.makeText(this,message,Toast.LENGTH_LONG).show();}

    private void homeOptions() {
        if(editor!=null) return;
        content.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        new AlertDialog.Builder(this).setTitle("Home").setItems(new String[]{"Quotes for today","Edit home apps","Add a widget","Wallpaper","Settings"},(dialog,which)->{
            if(which==0) PaperQuotes.show(this,PaperQuotes.today(this).isEmpty());
            else if(which==1) showEditor(null);else if(which==2) chooseWidget();
            else if(which==3) startActivity(new Intent(this,WallpaperActivity.class));else showOptions();
        }).show();
    }
    private void chooseWidget() {widgets.choose(null);}

    private void showEditor(Bundle state) {
        if(editor!=null) return;
        if(!appsLoaded && state==null) {Toast.makeText(this,R.string.home_edit_loading,Toast.LENGTH_SHORT).show();return;}
        hideSearch();
        editor=new PaperHomeEditor(this,homeOrder(),state,new PaperHomeEditor.Host() {
            @Override public List<PaperHomeEditor.Widget> widgets() {
                List<PaperHomeEditor.Widget> list=new ArrayList<>();
                for(int id:widgets.ids()) {
                    AppWidgetProviderInfo info=widgets.info(id);
                    list.add(new PaperHomeEditor.Widget(id,info==null ? "Unavailable widget" : info.loadLabel(getPackageManager())));
                }
                return list;
            }
            @Override public void addWidget() {chooseWidget();}
            @Override public void removeWidget(int id) {widgets.remove(id);renderHome();if(editor!=null) editor.widgetsChanged();}
            @Override public void save(List<String> order) {saveOrder(order);closeEditor();}
            @Override public void cancel() {closeEditor();}
        });
        editor.updateApps(apps);
        content.addView(editor.view(),fill());updateBars();
        home.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }
    private void closeEditor() {
        if(editor==null) return;
        ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(editor.view().getWindowToken(),0);
        content.removeView(editor.view());editor=null;renderHome();
    }

    private void showSearch(boolean keyboard) {showSearch(keyboard,false);}

    private void showSearch(boolean keyboard,boolean dragging) {
        if(searchVisible) {
            if(searchClosing) settleSearch(true,keyboard);
            else if(keyboard && !searchDragging) showKeyboard();
            return;
        }
        // Another visible home pane can launch an app without this activity resuming.
        apps=AppCatalog.withUsage(apps,preferences);searchResultsDirty=true;
        ensureSearchPanel();
        searchVisible=true;searchOwnsImeInsets=true;searchDragging=dragging;searchClosing=false;updateBars();
        if(lastWindowInsets!=null) applyContentInsets(lastWindowInsets);
        home.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        if(letters.selected()!=0) {letters.select((char)0);searchResultsDirty=true;}
        if(searchInput.length()>0) searchInput.setText("");
        else if(searchResultsDirty) updateSearch();
        attachSearchPanel(true);
        searchPanel.getChildAt(0).requestFocus();
        setSearchProgress(0);
        if(!dragging) settleSearch(true,keyboard);
    }

    private void attachSearchPanel(boolean visible) {
        searchPanel.setDescendantFocusability(visible ? ViewGroup.FOCUS_BEFORE_DESCENDANTS : ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        if(!visible) searchPanel.clearFocus();
        searchPanel.setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
        if(searchPanel.getParent()==null) content.addView(searchPanel,fill());
    }

    /** Unfolded: query and the top result on the left, other matches on the right. Folded: one column. */
    private void ensureSearchPanel() {
        if(searchPanel!=null) return;
        searchPanel=new PaperPanel(this);
        searchPanel.setContentDescription("App search");
        LinearLayout body=expanded ? row() : column();body.setGravity(Gravity.TOP);
        body.setPadding(dp(expanded ? 40 : 22),dp(20),dp(expanded ? 40 : 22),dp(8));
        LinearLayout lead=column();

        LinearLayout bar=row();bar.setBackground(Paper.ruled(this,tone.ink,dp(2)));
        searchInput=new EditText(this);
        Paper.serif(searchInput,expanded ? 36 : 34,300);
        searchInput.setBackground(null);searchInput.setPadding(0,dp(4),0,dp(8));
        searchInput.setSingleLine(true);
        searchInput.setHint("Search");searchInput.setHintTextColor(tone.shadow ? 0xCCFFF8EE : 0xFFA39B8D);
        searchInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_GO|EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        bar.addView(searchInput,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        TextView close=Paper.sans(this,"×",26,Paper.INK,false);close.setGravity(Gravity.CENTER);close.setContentDescription("Close search");
        close.setBackground(Paper.pressable(Paper.fill(0,dp(24)),dp(24)));close.setOnClickListener(v->dismissSearch());
        bar.addView(close,new LinearLayout.LayoutParams(dp(48),dp(48)));
        lead.addView(bar);

        profileTabs=row();profileTabs.setPadding(0,dp(6),0,0);lead.addView(profileTabs);
        letters=new LetterStrip(this,this::browseLetter);
        letters.colors(tone.ink,tone.rule,tone.accent);
        lead.addView(letters,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(40)));

        topCard=column();topCard.setPadding(dp(16),dp(14),dp(16),dp(14));
        topCard.setBackground(Paper.pressable(Paper.fill(Paper.INK,dp(16)),dp(16)));
        LinearLayout topRow=row();
        topIcon=new ImageView(this);topIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        topRow.addView(topIcon,new LinearLayout.LayoutParams(dp(36),dp(36)));
        topName=Paper.serif(this,"",28,300);topName.setTextColor(Paper.PAPER);topName.setPadding(dp(14),0,dp(8),0);
        topName.setSingleLine(true);topName.setEllipsize(TextUtils.TruncateAt.END);
        topRow.addView(topName,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        TextView enter=Paper.sans(this,"Enter ↵",12,Paper.PAPER,false);enter.setPadding(dp(8),dp(3),dp(8),dp(3));
        enter.setBackground(Paper.outline(Paper.MUTED,dp(1),dp(6)));topRow.addView(enter);
        topCard.addView(topRow);
        topActions=row();topActions.setPadding(0,dp(12),0,0);topCard.addView(topActions);
        LinearLayout.LayoutParams cardParams=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.topMargin=dp(6);lead.addView(topCard,cardParams);

        searchStatus=Paper.sans(this,"",13,Paper.MUTED,false);searchStatus.setPadding(0,dp(10),0,dp(4));lead.addView(searchStatus);

        resultsList=new ListView(this);
        resultsList.setDivider(null);resultsList.setDividerHeight(0);
        resultsList.setAdapter(searchResultAdapter);resultsList.setSelector(new android.graphics.drawable.ColorDrawable(0));
        if(expanded) {
            body.addView(lead,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            LinearLayout others=column();
            TextView also=Paper.label(this,"Also",Paper.MUTED);also.setPadding(0,dp(10),0,dp(6));also.setBackground(Paper.ruled(this,tone.ink,dp(1)));
            others.addView(also);
            others.addView(resultsList,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1));
            LinearLayout.LayoutParams othersParams=new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.MATCH_PARENT,1);othersParams.leftMargin=dp(40);
            body.addView(others,othersParams);
        } else {
            body.addView(lead);
            LinearLayout.LayoutParams listParams=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1);listParams.topMargin=dp(6);
            body.addView(resultsList,listParams);
        }
        searchPanel.addView(body,fill());
        applyTone(body);
        searchInput.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            public void onTextChanged(CharSequence s,int start,int before,int count) {
                if(s.length()>0) letters.select((char)0); // Typing takes over from browsing by letter.
                updateSearch();
            }
            public void afterTextChanged(Editable editable) {}
        });
        searchInput.setOnEditorActionListener((view,action,event)->{
            if(event!=null && (event.getKeyCode()==KeyEvent.KEYCODE_ENTER || event.getKeyCode()==KeyEvent.KEYCODE_NUMPAD_ENTER)) {
                if(event.getAction()==KeyEvent.ACTION_UP && !event.isCanceled()) openTopResult();
                return true;
            }
            if(action==EditorInfo.IME_ACTION_GO || action==EditorInfo.IME_ACTION_SEARCH
                    || action==EditorInfo.IME_ACTION_DONE || action==EditorInfo.IME_NULL) {
                openTopResult();
                return true;
            }
            return false;
        });
        body.setFocusableInTouchMode(true);body.requestFocus();
        updateSearch();
    }

    private void updateSearch() {
        if(searchPanel==null) return;
        searchResultsDirty=false;
        profileTabs.removeAllViews();
        String[] filters={"All","Personal","Work"};
        for(int i=0;i<filters.length;i++) {
            int selected=i;
            TextView tab=Paper.sans(this,filters[i],14,profileFilter==i ? Paper.ACCENT : Paper.INK,profileFilter==i);
            tab.setGravity(Gravity.CENTER);tab.setContentDescription(filters[i]+" apps filter");
            tab.setPadding(dp(4),0,dp(14),0);tab.setOnClickListener(v->{profileFilter=selected;updateSearch();});
            profileTabs.addView(tab,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,dp(40)));
        }
        applyTone(profileTabs);
        List<AppCatalog.App> filtered=new ArrayList<>();
        for(AppCatalog.App app:apps) if(profileFilter==0 || (profileFilter==2)==app.work) filtered.add(app);
        letters.available(filtered);
        char letter=letters.selected();
        if(letter!=0) {
            List<AppCatalog.App> filed=new ArrayList<>();
            for(AppCatalog.App app:filtered) if(LetterStrip.of(app.title)==letter) filed.add(app);
            filed.sort(java.util.Comparator.comparing((AppCatalog.App app)->app.title,String.CASE_INSENSITIVE_ORDER).thenComparing(AppCatalog.App::id));
            visibleResults=filed;
        } else visibleResults=AppSearch.rank(filtered,searchInput.getText().toString());
        // "t call the bank" is a task to add, not an app to find.
        String task=PaperTasks.command(searchInput.getText().toString());
        String quote=task==null ? PaperQuotes.command(searchInput.getText().toString()) : null;
        if(task!=null || quote!=null) visibleResults=new ArrayList<>();
        if(visibleResults.isEmpty()) {
            topCard.setVisibility(View.GONE);
            searchStatus.setVisibility(View.VISIBLE);
            searchStatus.setText(task!=null ? "Enter adds “"+task+"” to your tasks"
                    : quote!=null ? "Enter keeps “"+quote+"” on home for today"
                    : profileFilter==2 ? "No matching work apps. Check that your work profile is available." : "No matching apps. Start with “t ” to add a task, “q ” for a quote to yourself.");
        } else {
            AppCatalog.App top=visibleResults.get(0);
            topCard.setVisibility(View.VISIBLE);
            LineIcons.show(topIcon,top,Paper.PAPER);
            topName.setText(top.displayTitle());
            topCard.setAlpha(top.paused ? .6f : 1f);
            topCard.setContentDescription(top.displayTitle()+", top result, Enter to open");
            topCard.setOnClickListener(v->openApp(top));
            topCard.setOnLongClickListener(v->{appOptions(top);return true;});
            topActions.removeAllViews();
            for(PaneAction action:paneActions(top)) {
                TextView button=Paper.sans(this,action.title,13,Paper.PAPER,false);button.setGravity(Gravity.CENTER);
                button.setBackground(Paper.pressable(Paper.outline(Paper.MUTED,dp(1),dp(20)),dp(20)));
                button.setContentDescription(action.description);button.setOnClickListener(v->action.run.run());
                LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,dp(40),1);
                if(topActions.getChildCount()>0) params.leftMargin=dp(8);
                topActions.addView(button,params);
            }
            topActions.setVisibility(topActions.getChildCount()==0 ? View.GONE : View.VISIBLE);
            searchStatus.setVisibility(top.paused ? View.VISIBLE : View.GONE);
            searchStatus.setText("Work apps are paused. Turn them on in Quick Settings.");
        }
        searchResultAdapter.notifyDataSetChanged();
        resultsList.setSelection(0);
    }

    private record PaneAction(String title,String description,Runnable run) {}

    /** Where the top result can open from here: either half while home is in a split, or full screen or beside home. */
    private List<PaneAction> paneActions(AppCatalog.App app) {
        List<PaneAction> actions=new ArrayList<>();
        Rect display=getWindowManager().getMaximumWindowMetrics().getBounds();
        if(display.width()/getResources().getDisplayMetrics().density<600) return actions;
        if(isInMultiWindowMode()) {
            int side=ourSide();
            for(int s=0;s<2;s++) {
                int target=s;
                String title=s==0 ? "◧ Left half" : "Right half ◨";
                if(s==side) actions.add(new PaneAction(title,"Open "+app.label()+" in this half",()->openApp(app)));
                else if(!app.work) actions.add(new PaneAction(title,"Open "+app.label()+" in the other half",()->{
                    hideSearch();recordLaunch(app.id());
                    PaneAccessibilityService.replaceWith(target,app.component,this::toastIfAny);
                }));
            }
            return actions;
        }
        actions.add(new PaneAction("▢ Full","Open "+app.label()+" full screen",()->openApp(app)));
        if(!app.work) actions.add(new PaneAction("Beside home ◨","Open "+app.label()+" beside home",()->openInAvailablePane(app)));
        if(supportsPopup()) actions.add(new PaneAction("Pop-up ▯","Open "+app.label()+" in a pop-up",()->openInPopup(app)));
        return actions;
    }

    /** Matches after the top one; only visible rows are kept alive while the keyboard resizes the list. */
    private final class SearchResultAdapter extends BaseAdapter {
        @Override public int getCount() {return Math.max(0,visibleResults.size()-1);}
        @Override public AppCatalog.App getItem(int position) {return visibleResults.get(position+1);}
        @Override public long getItemId(int position) {return position;}
        @Override public View getView(int index,View convertView,ViewGroup parent) {
            AppCatalog.App app=getItem(index);
            LinearLayout result;
            if(convertView instanceof LinearLayout cached) result=cached;
            else {
                result=row();result.setId(R.id.app_search_result);
                result.setPadding(dp(4),0,dp(4),0);result.setMinimumHeight(dp(54));
                result.setBackground(Paper.pressable(Paper.fill(0,dp(10)),dp(10)));
                ImageView icon=new ImageView(LauncherActivity.this);icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                result.addView(icon,new LinearLayout.LayoutParams(dp(28),dp(28)));
                TextView label=Paper.serif(LauncherActivity.this,"",22,300);
                label.setPadding(dp(14),0,dp(8),0);label.setSingleLine(true);label.setEllipsize(TextUtils.TruncateAt.END);
                result.addView(label,new LinearLayout.LayoutParams(0,dp(54),1));
                result.addView(Paper.sans(LauncherActivity.this,"",12,Paper.MUTED,false));
                applyTone(result);
            }
            AppCatalog.App previous=(AppCatalog.App)result.getTag();
            if(previous==null || previous.icon!=app.icon)
                LineIcons.show((ImageView)result.getChildAt(0),app,tone.ink);
            result.setTag(app);
            if(previous!=app) {
                LinearLayout target=result;
                target.setPressed(false);
                target.setOnClickListener(v->openApp(app));
                target.setOnLongClickListener(v->{appOptions(app);return true;});
                // A pending single tap must not activate a different app after row recycling.
                if(HomeAppearance.flag(preferences,HomeAppearance.DOUBLE_TAP) && !folded())
                    AppTapGesture.attach(target,()->target.getTag()==app && hasWindowFocus() && searchVisible && !searchClosing && editor==null,
                            ()->openInAvailablePane(app));
                else target.setOnTouchListener(null);
            }
            ((TextView)result.getChildAt(1)).setText(app.label());
            ((TextView)result.getChildAt(2)).setText(app.work ? "work app" : "");
            result.setContentDescription(app.displayTitle()+(app.paused ? ", work apps paused" : ""));
            result.setAlpha(app.paused ? .55f : 1f);
            return result;
        }
    }

    /** A–Z strip: show the apps filed under a letter, in name order. Touching the chosen letter again returns to recents. */
    private void browseLetter(char letter,boolean released) {
        if(released) {
            if(letterDown==letter && letterWasSelected) {letters.select((char)0);updateSearch();resultsList.setSelection(0);}
            // The keyboard is not needed for browsing; hiding it gives the list the whole screen.
            else ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(searchInput.getWindowToken(),0);
            letterDown=0;return;
        }
        if(letterDown==0) {letterDown=letter;letterWasSelected=letters.selected()==letter;}
        else if(letter!=letterDown) letterWasSelected=false;
        if(letters.selected()==letter) return;
        searchKeyboardRequest++;
        letters.select(letter);
        if(searchInput.length()>0) {searchInput.setText("");letters.select(letter);}
        updateSearch();resultsList.setSelection(0);
    }

    private void openTopResult() {
        String task=searchVisible ? PaperTasks.command(searchInput.getText().toString()) : null;
        if(task!=null) {
            PaperTasks.add(this,task);
            Toast.makeText(this,"Task added",Toast.LENGTH_SHORT).show();
            dismissSearch();return;
        }
        String quote=searchVisible ? PaperQuotes.command(searchInput.getText().toString()) : null;
        if(quote!=null) {
            PaperQuotes.add(this,quote);
            Toast.makeText(this,"Quote kept for today",Toast.LENGTH_SHORT).show();
            dismissSearch();return;
        }
        if(searchVisible && !visibleResults.isEmpty()) openApp(visibleResults.get(0));
    }

    private void showKeyboard() {
        int request=++searchKeyboardRequest;
        EditText input=searchInput;
        input.requestFocus();
        // Wait only for the next layout/frame; begin IME motion alongside the committed reveal.
        input.postOnAnimation(()->{
            if(request!=searchKeyboardRequest || !searchVisible || searchDragging || searchClosing || !hasWindowFocus()) return;
            ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(input,InputMethodManager.SHOW_IMPLICIT);
        });
    }

    private void setSearchProgress(float value) {
        searchProgress=Math.max(0f,Math.min(1f,value));
        if(backdrop!=null) backdrop.searchDim(searchProgress);
        if(searchPanel!=null) {
            searchPanel.setAlpha(searchProgress);
            searchPanel.setTranslationY(-dp(18)*(1-searchProgress));
        }
        if(home!=null) {home.setAlpha(1-searchProgress);home.setTranslationY(dp(12)*searchProgress);}
    }
    private void cancelSearchAnimation() {
        if(searchAnimator==null) return;
        searchAnimator.removeAllListeners();searchAnimator.cancel();searchAnimator=null;
    }
    private void settleSearch(boolean open,boolean keyboard) {
        settleSearch(open,keyboard,0f);
    }
    private void settleSearch(boolean open,boolean keyboard,float progressVelocity) {
        cancelSearchAnimation();searchDragging=false;searchClosing=!open;
        if(!open) {
            searchKeyboardRequest++;
            if(searchInput.hasFocus()) ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(searchInput.getWindowToken(),0);
        }
        float remaining=Math.abs((open ? 1f : 0f)-searchProgress);
        if(!ValueAnimator.areAnimatorsEnabled() || remaining<.0001f) {
            setSearchProgress(open ? 1 : 0);if(!open) hideSearch();else if(keyboard) showKeyboard();return;
        }
        searchAnimator=ValueAnimator.ofFloat(searchProgress,open ? 1f : 0f);
        float towardVelocity=(open ? 1f : -1f)*progressVelocity;
        long duration=Math.round((open ? 300f : 220f)*(float)Math.sqrt(remaining));
        duration=Math.max(open ? 240 : 100,Math.min(open ? 300 : 220,duration));
        float initialY=.25f;
        if(towardVelocity>.15f) {
            duration=Math.round(remaining*1000f*(.25f/.22f)/towardVelocity);
            duration=Math.max(open ? 180 : 100,Math.min(open ? 300 : 220,duration));
            initialY=Math.max(.15f,Math.min(.8f,.22f*towardVelocity*duration/(remaining*1000f)));
        }
        searchAnimator.setDuration(duration);
        // Samsung's basic curve; adjust only the starting tangent to carry swipe momentum.
        searchAnimator.setInterpolator(new PathInterpolator(.22f,initialY,0f,1f));
        searchAnimator.addUpdateListener(animation->setSearchProgress((Float)animation.getAnimatedValue()));
        searchAnimator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if(animation!=searchAnimator) return;
                searchAnimator=null;
                if(!open) hideSearch();
            }
        });
        searchAnimator.start();
        if(open && keyboard) showKeyboard();
    }
    private void dismissSearch() {
        if(!searchVisible) return;
        settleSearch(false,false);
    }
    private void hideSearch() {
        searchKeyboardRequest++;
        cancelSearchAnimation();searchDragging=false;searchClosing=false;
        if(searchVisible) {
            ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(searchInput.getWindowToken(),0);
            searchPanel.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            searchPanel.clearFocus();searchPanel.setVisibility(View.INVISIBLE);
        }
        searchVisible=false;setSearchProgress(0);updateBars();
        if(lastWindowInsets!=null) applyContentInsets(lastWindowInsets);
        content.removeCallbacks(warmSearch);content.postDelayed(warmSearch,200);
        if(home!=null && editor==null) home.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    }
    private void recycleSearchVelocity() {
        if(searchVelocity!=null) {searchVelocity.recycle();searchVelocity=null;}
    }

    private void openApp(AppCatalog.App app) {
        try {
            if(app.work && getSystemService(UserManager.class).isQuietModeEnabled(app.user)) {
                Toast.makeText(this,"Work apps are paused. Turn them on in Quick Settings.",Toast.LENGTH_LONG).show();
                reloadApps();return;
            }
            if(app.work) launcherApps.startMainActivity(app.component,app.user,null,null);
            else startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(app.component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
            recordLaunch(app.id());
            hideSearch();
        } catch(android.content.ActivityNotFoundException|SecurityException|IllegalStateException error) {
            Toast.makeText(this,app.work ? "This work app is unavailable. Check that your work profile is on and unlocked."
                    : "This app is no longer available.",Toast.LENGTH_SHORT).show();
            reloadApps();
        }
    }

    protected final void recordLaunch(String id) {
        String key="launches:"+id;
        // A persisted ordinal preserves exact order across fast launches, restarts and clock changes.
        long order=preferences.getLong("lastLaunchOrder",0)+1;
        preferences.edit().putInt(key,Math.min(1_000_000,preferences.getInt(key,0)+1))
                .putLong("lastOpened:"+id,order).putLong("lastLaunchOrder",order).apply();
    }

    private void openInAvailablePane(AppCatalog.App app) {
        if(isInMultiWindowMode()) {
            Rect bounds=getWindowManager().getCurrentWindowMetrics().getBounds();
            Rect display=getWindowManager().getMaximumWindowMetrics().getBounds();
            // A launcher half is the free slot. Launch from it without asking to
            // replace the other half, including for ordinary work-profile launches.
            if(bounds.width()<=display.width()*.6f && bounds.height()>=display.height()*.75f) openApp(app);
            else Toast.makeText(this,"Use a left/right split to open an app in a free half.",Toast.LENGTH_SHORT).show();
            return;
        }
        if(!expanded) {
            Toast.makeText(this,"Unfold the phone to open an app beside home.",Toast.LENGTH_SHORT).show();
            return;
        }
        if(app.work) {
            Toast.makeText(this,"Use Samsung's split controls for work apps, or open one from a home half.",Toast.LENGTH_LONG).show();
            return;
        }
        hideSearch();
        startActivity(new Intent(this,WorkspaceActivity.class).putExtra("app",app.id())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /** Phone-shaped (1:2) pop-up window, centred, as tall as the screen comfortably allows. */
    private android.graphics.Rect popupBounds() {
        android.graphics.Rect screen=getSystemService(android.view.WindowManager.class).getMaximumWindowMetrics().getBounds();
        int top=dp(64),bottom=dp(40);
        int height=screen.height()-top-bottom,width=height/2;
        int maxWidth=screen.width()-dp(32);
        if(width>maxWidth) {width=maxWidth;height=Math.min(height,width*2);}
        int left=screen.left+(screen.width()-width)/2,y=screen.top+top+(screen.height()-top-bottom-height)/2;
        return new android.graphics.Rect(left,y,left+width,y+height);
    }

    /** Pop-up (freeform) windows: Samsung's pop-up view, or any phone that declares freeform windows. */
    private boolean supportsPopup() {
        if("samsung".equalsIgnoreCase(android.os.Build.MANUFACTURER)) return true;
        if(getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT)) return true;
        return android.provider.Settings.Global.getInt(getContentResolver(),"enable_freeform_support",0)==1;
    }

    private void openInPopup(AppCatalog.App app) {
        try {
            if(app.work && getSystemService(UserManager.class).isQuietModeEnabled(app.user)) {
                Toast.makeText(this,"Work apps are paused. Turn them on in Quick Settings.",Toast.LENGTH_LONG).show();return;
            }
            android.os.Bundle options=android.app.ActivityOptions.makeBasic().setLaunchBounds(popupBounds()).toBundle();
            options.putInt("android.activity.windowingMode",5); // freeform = Samsung pop-up view
            if(app.work) launcherApps.startMainActivity(app.component,app.user,null,options);
            else startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(app.component)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),options);
            recordLaunch(app.id());hideSearch();
        } catch(android.content.ActivityNotFoundException|SecurityException|IllegalStateException error) {
            Toast.makeText(this,"This app could not open in a pop-up.",Toast.LENGTH_SHORT).show();
        }
    }

    private void appOptions(AppCatalog.App app) {
        List<String> order=homeOrder();
        boolean pinned=order.contains(app.id());
        List<String> choices=new ArrayList<>();
        if(!app.work && expanded && !isInMultiWindowMode()) choices.add("Open beside home");
        if(supportsPopup()) choices.add("Open in pop-up");
        choices.add(pinned ? "Remove from home" : "Add to home");choices.add("Edit home apps");choices.add("App info");
        new AlertDialog.Builder(this).setTitle(app.displayTitle()).setItems(choices.toArray(new String[0]),(dialog,which)->{
            switch(choices.get(which)) {
                case "Edit home apps" -> showEditor(null);
                case "Add to home" -> {
                    if(order.size()>=PaperHomeEditor.MAX_APPS) Toast.makeText(this,"Home holds "+PaperHomeEditor.MAX_APPS+" apps. Remove one first.",Toast.LENGTH_LONG).show();
                    else {order.add(app.id());saveOrder(order);}
                }
                case "Remove from home" -> {order.remove(app.id());saveOrder(order);}
                case "Open beside home" -> openInAvailablePane(app);
                case "Open in pop-up" -> openInPopup(app);
                default -> {
                    try {launcherApps.startAppDetailsActivity(app.component,app.user,null,null);}
                    catch(android.content.ActivityNotFoundException|SecurityException|IllegalStateException error) {Toast.makeText(this,"App info is unavailable for this profile.",Toast.LENGTH_SHORT).show();}
                }
            }
        }).show();
    }

    private void showOptions() {
        startActivityForResult(new Intent(this,SettingsActivity.class),SETTINGS);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN) {
            recycleSearchVelocity();searchTouchCaptured=false;
            downX=event.getX();downY=event.getY();downTime=event.getEventTime();
            searchRegrabCandidate=searchVisible && searchAnimator!=null;
            swipeCandidate=(!searchVisible || searchRegrabCandidate) && editor==null && downY>=content.getPaddingTop()
                    && (searchVisible || HomeAppearance.flag(preferences,HomeAppearance.SWIPE_SEARCH));
            menuCandidate=!searchVisible && editor==null && downY>=content.getPaddingTop()
                    && (HomeAppearance.flag(preferences,HomeAppearance.SWIPE_MENU) || preferences.getBoolean(PaperTasks.SWIPE,true));
            int[] location=new int[2];
            if(searchRegrabCandidate && resultsList!=null) {
                resultsList.getLocationInWindow(location);
                // Results remain immediately scrollable while the panel is settling.
                if(downX>=location[0] && downX<=location[0]+resultsList.getWidth()
                        && downY>=location[1] && downY<=location[1]+resultsList.getHeight()) swipeCandidate=false;
            }
            for(View view:gestureExclusions) {
                view.getLocationInWindow(location);
                boolean inside=downX>=location[0] && downX<=location[0]+view.getWidth() && downY>=location[1] && downY<=location[1]+view.getHeight();
                // Widgets keep their own sideways and upward swipes.
                if(inside && view instanceof AppWidgetHostView) menuCandidate=false;
                if(inside && (view instanceof AppWidgetHostView || view.canScrollVertically(-1))) {swipeCandidate=false;break;}
            }
            if(swipeCandidate) {searchVelocity=VelocityTracker.obtain();searchVelocity.addMovement(event);}
        } else {
            if(searchVelocity!=null) searchVelocity.addMovement(event);
            float dx=event.getX()-downX,dy=event.getY()-downY;
            if(action==MotionEvent.ACTION_MOVE && swipeCandidate) {
                if(event.getPointerCount()!=1 || Math.abs(dx)>dp(32) || (!searchRegrabCandidate && dy<-dp(16)) || event.getEventTime()-downTime>700) swipeCandidate=false;
                else if((searchRegrabCandidate ? Math.abs(dy) : dy)>ViewConfiguration.get(this).getScaledTouchSlop() && Math.abs(dy)>Math.abs(dx)*1.5f) {
                    swipeCandidate=false;searchTouchCaptured=true;
                    MotionEvent cancel=MotionEvent.obtain(event);cancel.setAction(MotionEvent.ACTION_CANCEL);super.dispatchTouchEvent(cancel);cancel.recycle();
                    searchRegrabDragging=searchRegrabCandidate;
                    if(searchRegrabDragging) {
                        cancelSearchAnimation();searchKeyboardRequest++;
                        searchDragging=true;searchClosing=false;
                        searchDragOriginY=event.getY();searchDragOriginProgress=searchProgress;
                    } else showSearch(false,true);
                }
            }
            if(action==MotionEvent.ACTION_MOVE && menuCandidate) {
                if(event.getPointerCount()!=1 || searchTouchCaptured || event.getEventTime()-downTime>700) menuCandidate=false;
                else if(dx>dp(56) && dx>Math.abs(dy)*1.5f && preferences.getBoolean(PaperTasks.SWIPE,true)) {
                    // A quick swipe right opens the task list.
                    menuCandidate=false;
                    MotionEvent cancel=MotionEvent.obtain(event);cancel.setAction(MotionEvent.ACTION_CANCEL);super.dispatchTouchEvent(cancel);cancel.recycle();
                    PaperTasks.show(this,false);
                    return true;
                }
                else if(HomeAppearance.flag(preferences,HomeAppearance.SWIPE_MENU)
                        && ((dx<-dp(56) && -dx>Math.abs(dy)*1.5f) || (dy<-dp(56) && -dy>Math.abs(dx)*1.5f))) {
                    // A quick swipe left or up opens the accessibility menu.
                    menuCandidate=false;
                    MotionEvent cancel=MotionEvent.obtain(event);cancel.setAction(MotionEvent.ACTION_CANCEL);super.dispatchTouchEvent(cancel);cancel.recycle();
                    AccessMenu.show(this);
                    return true;
                }
            }
            if(searchTouchCaptured) {
                if(action==MotionEvent.ACTION_MOVE && searchDragging) {
                    if(searchRegrabDragging) setSearchProgress(searchDragOriginProgress+(event.getY()-searchDragOriginY)/dp(160f));
                    else {
                        searchDragDistance=Math.max(0f,dy);
                        setSearchProgress(.9f*searchDragDistance/(searchDragDistance+dp(64f)));
                    }
                }
                if(action==MotionEvent.ACTION_POINTER_DOWN || action==MotionEvent.ACTION_CANCEL) {
                    if(searchDragging) settleSearch(false,false);
                } else if(action==MotionEvent.ACTION_UP && searchDragging) {
                    float velocity=0;
                    if(searchVelocity!=null) {searchVelocity.computeCurrentVelocity(1000);velocity=searchVelocity.getYVelocity();}
                    boolean open;
                    float progressVelocity;
                    if(searchRegrabDragging) {
                        open=Math.abs(velocity)>=dp(700) ? velocity>0 : searchProgress>=.5f;
                        progressVelocity=velocity/dp(160f);
                    } else {
                        open=dy>Math.abs(dx)*1.5f && velocity>-dp(700) && (dy>=dp(56) || (dy>=dp(24) && velocity>=dp(700)));
                        float range=searchDragDistance+dp(64f);
                        progressVelocity=velocity*.9f*dp(64f)/(range*range);
                    }
                    settleSearch(open,open,progressVelocity);
                }
                if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL) {searchTouchCaptured=false;recycleSearchVelocity();}
                return true;
            }
            if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL || action==MotionEvent.ACTION_POINTER_DOWN) {
                swipeCandidate=false;menuCandidate=false;recycleSearchVelocity();
            }
        }
        return super.dispatchTouchEvent(event);
    }

    @Override public void onBackPressed() {
        if(editor!=null) closeEditor();
        else if(searchVisible) dismissSearch();
        else if(this instanceof WorkspaceActivity) super.onBackPressed();
        // The HOME activity stays on home instead of finishing.
    }

    private ImageView icon(AppCatalog.App app,int size) {
        ImageView icon=new ImageView(this);
        LineIcons.show(icon,app,tone.ink);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return icon;
    }

    private LinearLayout column() {
        LinearLayout view=new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private LinearLayout row() {
        LinearLayout view=new LinearLayout(this);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private FrameLayout.LayoutParams fill() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private int dp(float value) {return Math.round(value*getResources().getDisplayMetrics().density);}
}
