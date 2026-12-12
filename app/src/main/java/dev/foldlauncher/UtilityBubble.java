package dev.foldlauncher;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.Toast;
import java.util.List;

/**
 * A bubble that floats over every app and can be dragged anywhere. A tap fans a ring of utilities out of it;
 * near an edge or corner the ring becomes an arc that opens into the screen. It is drawn in
 * PaneAccessibilityService's overlay layer, so it needs no extra permission. Add a utility by adding a Tool.
 */
final class UtilityBubble {
    private record Tool(String label,int icon,Runnable run) {}
    private static final int SIZE_DP=52,ITEM_DP=48,RADIUS_DP=88,MARGIN_DP=4;
    private static final String X="utilityBubbleX",Y="utilityBubbleY"; // Position as fractions of the free travel, so it survives folding.
    private final AccessibilityService service;
    private final WindowManager windows;
    private final SharedPreferences prefs;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final List<Tool> tools;
    private final View bubble;
    private final WindowManager.LayoutParams place;
    private final SharedPreferences.OnSharedPreferenceChangeListener watch=(changed,key)->{if(HomeAppearance.BUBBLE.equals(key)) sync();};
    private final Runnable restore=()->{capturing=false;refresh();};
    /** The bubble stays off the lock screen: its tools are for an unlocked phone. */
    private final BroadcastReceiver lock=new BroadcastReceiver() {
        @Override public void onReceive(Context context,Intent intent) {
            if(Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) collapse(null);
            refresh();
        }
    };
    private boolean capturing;
    private String torchCamera;
    private boolean torchOn;
    /** Follows the torch wherever it is switched, so the tool always toggles from its real state. */
    private final CameraManager.TorchCallback torch=new CameraManager.TorchCallback() {
        @Override public void onTorchModeChanged(String camera,boolean enabled) {if(camera.equals(torchCamera)) torchOn=enabled;}
    };
    private FrameLayout ring;
    private boolean attached;

    UtilityBubble(AccessibilityService service) {
        this.service=service;windows=service.getSystemService(WindowManager.class);prefs=HomeAppearance.prefs(service);
        tools=List.of(
                new Tool("Screenshot",R.drawable.ic_tool_screenshot,this::screenshot),
                new Tool("Flashlight",R.drawable.ic_tool_torch,this::toggleTorch),
                new Tool("Quick commands",R.drawable.ic_tool_commands,()->QuickCommands.show(service)),
                new Tool("Accessibility menu",R.drawable.ic_tool_access,()->AccessMenu.show(service)),
                new Tool("Notifications",R.drawable.ic_tool_notifications,()->service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)),
                new Tool("Lock screen",R.drawable.ic_tool_lock,()->service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)));
        bubble=new View(service);
        GradientDrawable disc=Paper.fill(Paper.INK,dp(SIZE_DP));disc.setStroke(dp(1.5f),Paper.CARD);
        LayerDrawable face=new LayerDrawable(new Drawable[]{disc,Paper.fill(Paper.ACCENT,dp(SIZE_DP))});
        int inset=dp(SIZE_DP/2f-6);face.setLayerInset(1,inset,inset,inset,inset);
        bubble.setBackground(face);bubble.setAlpha(IDLE_ALPHA);bubble.setContentDescription("Utilities");
        bubble.setOnTouchListener(this::touch);
        place=overlay(dp(SIZE_DP),dp(SIZE_DP),0);
        prefs.registerOnSharedPreferenceChangeListener(watch);
        IntentFilter events=new IntentFilter(Intent.ACTION_SCREEN_OFF);events.addAction(Intent.ACTION_SCREEN_ON);events.addAction(Intent.ACTION_USER_PRESENT);
        service.registerReceiver(lock,events);
        CameraManager cameras=service.getSystemService(CameraManager.class);
        try {
            for(String camera:cameras.getCameraIdList())
                if(Boolean.TRUE.equals(cameras.getCameraCharacteristics(camera).get(CameraCharacteristics.FLASH_INFO_AVAILABLE))) {torchCamera=camera;break;}
        } catch(CameraAccessException|RuntimeException unavailable) {/* No torch: the tool says so when tapped. */}
        cameras.registerTorchCallback(torch,main);
        refresh();sync();
    }

    /** Shows or removes the bubble to match its setting. */
    private void sync() {
        boolean wanted=HomeAppearance.flag(prefs,HomeAppearance.BUBBLE);
        if(wanted==attached) return;
        if(wanted) {
            position();
            try {windows.addView(bubble,place);attached=true;} catch(RuntimeException unavailable) {/* The service is going away. */}
        } else detach();
    }

    void destroy() {
        prefs.unregisterOnSharedPreferenceChangeListener(watch);
        service.getSystemService(CameraManager.class).unregisterTorchCallback(torch);
        try {service.unregisterReceiver(lock);} catch(RuntimeException gone) {/* Never registered. */}
        main.removeCallbacksAndMessages(null);detach();
    }

    /** The screen changed size (fold, unfold, rotation): keep the bubble at the same relative spot. */
    void screenChanged() {
        if(!attached) return;
        collapse(null);position();
        try {windows.updateViewLayout(bubble,place);} catch(RuntimeException gone) {attached=false;}
    }

    private void detach() {
        collapse(null);
        if(attached) try {windows.removeViewImmediate(bubble);} catch(RuntimeException gone) {/* Already removed with the service. */}
        attached=false;
    }

    private WindowManager.LayoutParams overlay(int width,int height,int extraFlags) {
        WindowManager.LayoutParams params=new WindowManager.LayoutParams(width,height,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        |WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS|extraFlags,PixelFormat.TRANSLUCENT);
        params.gravity=Gravity.TOP|Gravity.START;
        params.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        return params;
    }

    private Rect screen() {return windows.getMaximumWindowMetrics().getBounds();}
    private int travelX() {return Math.max(1,screen().width()-dp(SIZE_DP)-2*dp(MARGIN_DP));}
    private int travelY() {return Math.max(1,screen().height()-dp(SIZE_DP)-2*dp(MARGIN_DP));}
    private void position() {
        place.x=dp(MARGIN_DP)+Math.round(clamp(prefs.getFloat(X,1f))*travelX());
        place.y=dp(MARGIN_DP)+Math.round(clamp(prefs.getFloat(Y,.4f))*travelY());
    }
    private static float clamp(float fraction) {return Math.max(0f,Math.min(1f,fraction));}

    /** Barely there until touched: the bubble only needs to be findable by someone who knows where it is. */
    private static final float IDLE_ALPHA=.22f;
    /** Clear while its tools are open, then back to a faint trace. */
    private void settle() {
        bubble.animate().cancel();
        if(ring!=null) bubble.setAlpha(.92f);
        else bubble.animate().alpha(IDLE_ALPHA).setStartDelay(700).setDuration(400).start();
    }
    private float downX,downY;
    private int startX,startY;
    private boolean dragging;
    private boolean touch(View view,MotionEvent event) {
        switch(event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {downX=event.getRawX();downY=event.getRawY();startX=place.x;startY=place.y;dragging=false;bubble.animate().cancel();bubble.setAlpha(.92f);}
            case MotionEvent.ACTION_MOVE -> {
                float dx=event.getRawX()-downX,dy=event.getRawY()-downY;
                if(!dragging && Math.hypot(dx,dy)>ViewConfiguration.get(service).getScaledTouchSlop()) {dragging=true;collapse(null);}
                if(dragging) {
                    place.x=dp(MARGIN_DP)+Math.max(0,Math.min(travelX(),startX-dp(MARGIN_DP)+Math.round(dx)));
                    place.y=dp(MARGIN_DP)+Math.max(0,Math.min(travelY(),startY-dp(MARGIN_DP)+Math.round(dy)));
                    try {windows.updateViewLayout(bubble,place);} catch(RuntimeException gone) {attached=false;}
                }
            }
            case MotionEvent.ACTION_UP -> {
                if(dragging) prefs.edit().putFloat(X,(place.x-dp(MARGIN_DP))/(float)travelX()).putFloat(Y,(place.y-dp(MARGIN_DP))/(float)travelY()).apply();
                else if(ring==null) expand();
                else collapse(null);
                settle();
            }
            case MotionEvent.ACTION_CANCEL -> settle();
            default -> {}
        }
        return true;
    }

    /** Fans the tools out around the bubble: a full ring in open space, an arc into the screen near an edge or corner. */
    private void expand() {
        if(ring!=null || !attached) return;
        Rect screen=screen();
        int item=dp(ITEM_DP),margin=dp(MARGIN_DP),count=tools.size();
        float cx=place.x+dp(SIZE_DP)/2f,cy=place.y+dp(SIZE_DP)/2f,reach=dp(RADIUS_DP)+item/2f+margin;
        int inwardX=cx<reach ? 1 : cx>screen.width()-reach ? -1 : 0,inwardY=cy<reach ? 1 : cy>screen.height()-reach ? -1 : 0;
        double start,step;
        if(inwardX==0 && inwardY==0) {step=2*Math.PI/count;start=-Math.PI/2;}
        else {
            double span=inwardX!=0 && inwardY!=0 ? Math.PI/2 : Math.PI*5/6;
            step=count>1 ? span/(count-1) : 0;start=Math.atan2(inwardY,inwardX)-span/2;
        }
        // Widen the ring until neighbours clear each other.
        float radius=count>1 ? Math.max(dp(RADIUS_DP),(float)(item*1.2/(2*Math.sin(step/2)))) : dp(RADIUS_DP);
        FrameLayout layer=new FrameLayout(service);
        layer.setBackgroundColor(0x22000000);
        layer.setOnClickListener(view->collapse(null));
        for(int index=0;index<count;index++) {
            Tool tool=tools.get(index);
            double angle=start+index*step;
            int left=Math.max(margin,Math.min(screen.width()-item-margin,Math.round(cx+radius*(float)Math.cos(angle)-item/2f)));
            int top=Math.max(margin,Math.min(screen.height()-item-margin,Math.round(cy+radius*(float)Math.sin(angle)-item/2f)));
            ImageView button=new ImageView(service);
            GradientDrawable disc=Paper.fill(Paper.CARD,item);disc.setStroke(dp(1.5f),Paper.INK);
            button.setBackground(Paper.pressable(disc,item));
            button.setImageResource(tool.icon());button.setScaleType(ImageView.ScaleType.CENTER);
            button.setContentDescription(tool.label());
            button.setOnClickListener(view->collapse(tool.run));
            FrameLayout.LayoutParams params=new FrameLayout.LayoutParams(item,item);params.leftMargin=left;params.topMargin=top;
            layer.addView(button,params);
            // Each tool flies out of the bubble.
            button.setTranslationX(cx-item/2f-left);button.setTranslationY(cy-item/2f-top);
            button.setAlpha(0f);button.setScaleX(.5f);button.setScaleY(.5f);
            button.animate().translationX(0).translationY(0).alpha(1f).scaleX(1f).scaleY(1f)
                    .setStartDelay(index*18L).setDuration(190).setInterpolator(new DecelerateInterpolator(1.6f));
        }
        try {
            windows.addView(layer,overlay(WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.MATCH_PARENT,0));
            // The bubble stays on top of the ring's layer, so a second tap on it closes the ring.
            windows.removeViewImmediate(bubble);windows.addView(bubble,place);
            ring=layer;
        } catch(RuntimeException unavailable) {/* The service is going away. */}
    }

    private void collapse(Runnable then) {
        FrameLayout layer=ring;ring=null;
        if(bubble!=null) bubble.animate().alpha(IDLE_ALPHA).setStartDelay(300).setDuration(400).start();
        if(layer!=null) try {windows.removeViewImmediate(layer);} catch(RuntimeException gone) {/* Already removed with the service. */}
        if(then!=null) main.post(then);
    }

    /** Takes the bubble off screen first so it is not in the picture, then brings it back. */
    private void screenshot() {
        capturing=true;refresh();
        main.postDelayed(()->service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT),250);
        main.removeCallbacks(restore);main.postDelayed(restore,1800);
    }
    private void toggleTorch() {
        try {
            if(torchCamera==null) throw new IllegalStateException();
            service.getSystemService(CameraManager.class).setTorchMode(torchCamera,!torchOn);
        } catch(CameraAccessException|RuntimeException busy) {
            Toast.makeText(service,"The flashlight is unavailable right now.",Toast.LENGTH_SHORT).show();
        }
    }
    private void refresh() {
        boolean locked=service.getSystemService(KeyguardManager.class).isKeyguardLocked();
        bubble.setVisibility(capturing || locked ? View.GONE : View.VISIBLE);
    }

    private int dp(float value) {return Math.round(value*service.getResources().getDisplayMetrics().density);}
}
