package dev.foldlauncher;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.KeyguardManager;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Build;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.Display;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;

/** A complete blur/dim/reveal on a physical cover/inner display handoff, without hinge polling. */
@SuppressLint("ViewConstructor") // Wraps the existing launcher scene programmatically; never inflated from XML.
final class FoldTransition extends FrameLayout implements DisplayManager.DisplayListener {
    private static final long DURATION_MS=680, PENDING_MS=2200;
    private static final float COVER_SETTLE_MS=650;
    private final Activity activity;
    private final View scene;
    private final Shade shade;
    private final DisplayManager displays;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final RollingShader renderer;
    private final ViewTreeObserver.OnPreDrawListener beforeDraw=this::beforeDraw;
    private ValueAnimator animator;
    private int physicalShort,physicalLong;
    private boolean resumed,pending,opening,listening;
    private long pendingAt;
    private float progress=1;
    private int playCount;
    // Hinge-driven mode (true angle from HingeAngleStream); replaces the timed effect while live.
    private final HingeLook hingeLook=Build.VERSION.SDK_INT>=33 ? new HingeLook() : null;
    private HingeAngleStream hingeStream;
    private float hingeTarget=Float.NaN,hingeShown=Float.NaN,hingeRestAngle=Float.NaN;
    private float hingeMotion,hingeApplied=-1;
    private long hingeFrameAt,hingeMovedAt,coverSettleAt;
    private boolean hingeLooping;
    private final Choreographer.FrameCallback hingeFrame=this::hingeFrame;

    FoldTransition(Activity activity,View scene) {
        super(activity);
        this.activity=activity;this.scene=scene;
        renderer=Build.VERSION.SDK_INT>=33 ? new RollingShader() : null;
        setBackgroundColor(0xFF101A32);
        setClipChildren(true);
        addView(scene,new LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT));
        shade=new Shade(activity);
        if(renderer!=null) shade.setVisibility(GONE);
        shade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(shade,new LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT));
        displays=activity.getSystemService(DisplayManager.class);
        observeDisplay(false);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        displays.registerDisplayListener(this,handler);
        getViewTreeObserver().addOnPreDrawListener(beforeDraw);listening=true;
    }

    @Override protected void onDetachedFromWindow() {
        stop();
        if(listening) {
            displays.unregisterDisplayListener(this);
            getViewTreeObserver().removeOnPreDrawListener(beforeDraw);listening=false;
        }
        super.onDetachedFromWindow();
    }

    void resume() {resumed=true;observeDisplay(true);invalidate();hingeKick();}

    /** Connects to the shell-side hinge stream; called from the activity's onStart/onStop. */
    void hingeStart() {
        if(hingeLook==null) return;
        // The stream comes from the optional adb-run PopupScaler daemon; only listen for it when that is in use
        // and the phone really folds.
        if(!HomeAppearance.prefs(getContext()).getBoolean(ScalerKeeper.KEY,false)) return;
        android.hardware.SensorManager sensors=getContext().getSystemService(android.hardware.SensorManager.class);
        if(sensors==null || sensors.getDefaultSensor(android.hardware.Sensor.TYPE_HINGE_ANGLE)==null) return;
        if(hingeStream==null) hingeStream=new HingeAngleStream(this::hingeAngle);
        hingeStream.start();
    }

    void hingeStop() {
        if(hingeStream!=null) hingeStream.stop();
        hingeTarget=hingeShown=hingeRestAngle=Float.NaN;
        hingeEnd();
    }

    boolean hingeLive() {return hingeStream!=null && hingeStream.live();}

    private void hingeAngle(float degrees) {
        if(!Float.isNaN(hingeTarget) && Math.abs(degrees-hingeTarget)<.5f) return;
        hingeTarget=degrees;
        hingeKick();
    }

    private void hingeKick() {
        if(hingeLook==null || hingeLooping || Float.isNaN(hingeTarget)) return;
        hingeLooping=true;hingeFrameAt=0;
        Choreographer.getInstance().postFrameCallback(hingeFrame);
    }

    private void hingeFrame(long frameNanos) {
        hingeLooping=false;
        if(Float.isNaN(hingeTarget)) {hingeEnd();return;}
        long now=SystemClock.uptimeMillis();
        float dt=hingeFrameAt==0 ? .016f : Math.min(.05f,(now-hingeFrameAt)/1000f);
        hingeFrameAt=now;
        // The node moves in 1 degree steps every few ms; a short time constant hides the steps, not the motion.
        if(Float.isNaN(hingeShown)) hingeShown=hingeTarget;
        else hingeShown+=(hingeTarget-hingeShown)*(1f-(float)Math.exp(-dt/.03f));
        if(Float.isNaN(hingeRestAngle) || Math.abs(hingeShown-hingeRestAngle)>1.5f) {hingeRestAngle=hingeShown;hingeMovedAt=now;}
        // Motion envelope: on at once when the hinge moves, relaxes when it is held still (e.g. Flex mode).
        boolean moving=now-hingeMovedAt<350;
        float tau=moving ? .05f : .28f;
        hingeMotion+=((moving ? 1f : 0f)-hingeMotion)*(1f-(float)Math.exp(-dt/tau));
        boolean inner=physicalLong>0 && (float)physicalShort/physicalLong>.7f;
        float settle=0;
        if(!inner && coverSettleAt==-1 && getWidth()<getHeight()) coverSettleAt=now;
        if(!inner && coverSettleAt>0) {
            float t=(now-coverSettleAt)/COVER_SETTLE_MS;
            if(t>=1) coverSettleAt=0; else {float r=1-t;settle=r*r*(1.6f-.6f*r);}
        }
        float strength;
        if(inner) strength=(1-smooth(100,178,hingeShown))*hingeMotion;
        else strength=Math.max(smooth(3,100,hingeShown)*hingeMotion,settle);
        float tilt=inner ? (float)Math.toRadians((180-Math.min(180,Math.max(0,hingeShown)))/2) : 0;
        float counter=1+((float)Math.cos(tilt)-1)*hingeMotion;
        boolean active=allowed() && resumed && getWidth()>0 && (strength>.004f || counter<.998f);
        if(active) {
            if(animator==null && !pending) {
                scene.setRenderEffect(hingeLook.effect(getWidth(),getHeight(),inner,strength,counter,
                        getResources().getDisplayMetrics().density));
                hingeApplied=strength;
            }
        } else if(hingeApplied>=0) {scene.setRenderEffect(null);hingeApplied=-1;}
        if(FoldProbe.enabled()) android.util.Log.d(FoldProbe.TAG,"t="+now+" HF target="+hingeTarget+" shown="+hingeShown
                +" inner="+inner+" motion="+hingeMotion+" strength="+strength+" counter="+counter+" active="+active
                +" resumed="+resumed+" allowed="+allowed());
        boolean busy=Math.abs(hingeTarget-hingeShown)>.05f || hingeMotion>.002f || settle>0 || coverSettleAt==-1 || active;
        if(busy) {hingeLooping=true;Choreographer.getInstance().postFrameCallback(hingeFrame);}
    }

    private void hingeEnd() {
        if(hingeLooping) {Choreographer.getInstance().removeFrameCallback(hingeFrame);hingeLooping=false;}
        if(hingeApplied>=0 && animator==null) scene.setRenderEffect(null);
        hingeApplied=-1;hingeMotion=0;coverSettleAt=0;
    }

    private static float smooth(float a,float b,float x) {
        float t=Math.max(0,Math.min(1,(x-a)/(b-a)));
        return t*t*(3-2*t);
    }

    // Metadata for on-device checks.
    float hingeShown() {return hingeShown;}
    float hingeStrength() {return hingeApplied;}

    void pause() {
        resumed=false;
        // A pending display handoff can span pause/resume. A running effect must never survive leaving home.
        cancelAnimator();reset();
    }

    void stop() {pending=false;cancelAnimator();reset();hingeStop();}

    void configurationChanged() {observeDisplay(true);}

    void closingStarted() {if(!hingeLive() && (animator==null || opening)) request(false);}

    @Override public void onDisplayAdded(int id) {observeDisplay(true);}
    @Override public void onDisplayRemoved(int id) {observeDisplay(true);}
    @Override public void onDisplayChanged(int id) {
        Display display=activity.getDisplay();
        if(display!=null && display.getDisplayId()==id) {observeDisplay(true);invalidate();}
    }

    private void observeDisplay(boolean animate) {
        Display display=activity.getDisplay();
        if(display==null || display.getDisplayId()!=Display.DEFAULT_DISPLAY) return;
        Display.Mode mode=display.getMode();
        int shortSide=Math.min(mode.getPhysicalWidth(),mode.getPhysicalHeight());
        int longSide=Math.max(mode.getPhysicalWidth(),mode.getPhysicalHeight());
        if(shortSide==physicalShort && longSide==physicalLong) return;
        // Physical mode geometry is independent of split bounds, rotation, display zoom and IME insets.
        // A resolution setting preserves aspect ratio; a cover/inner handoff changes it substantially.
        float previous=physicalLong==0 ? 0 : (float)physicalShort/physicalLong;
        float current=(float)shortSide/Math.max(1,longSide);
        boolean changed=previous>0 && Math.abs(current-previous)>.08f;
        physicalShort=shortSide;physicalLong=longSide;
        if(animate && changed && hingeLive()) {
            // The hinge drives everything; closing onto the cover only needs a short focus-in.
            if(current<previous) coverSettleAt=-1;
            hingeKick();
            return;
        }
        if(animate && changed) request(current>previous);
    }

    private boolean allowed() {
        PowerManager power=activity.getSystemService(PowerManager.class);
        KeyguardManager keyguard=activity.getSystemService(KeyguardManager.class);
        return ValueAnimator.areAnimatorsEnabled() && power.isInteractive() && !keyguard.isKeyguardLocked();
    }

    private void request(boolean unfolding) {
        cancelAnimator();reset();pending=false;
        if(!allowed()) return;
        opening=unfolding;pendingAt=SystemClock.uptimeMillis();pending=true;
        // Set before layout so the first frame of the new layout is already frosted.
        if(resumed) apply(0);
        invalidate();
    }

    private boolean beforeDraw() {
        observeDisplay(true);
        if(!pending) return true;
        if(SystemClock.uptimeMillis()-pendingAt>PENDING_MS || !allowed()) {stop();return true;}
        Display display=activity.getDisplay();
        if(!resumed || !activity.hasWindowFocus() || getWindowVisibility()!=VISIBLE
                || display==null || display.getState()!=Display.STATE_ON || getWidth()==0) return true;
        // A display callback may precede configuration/layout. Start only once the target fills this window.
        Rect bounds=activity.getWindowManager().getCurrentWindowMetrics().getBounds();
        if(Math.abs(getWidth()-bounds.width())>2 || Math.abs(getHeight()-bounds.height())>2) return true;
        Rect displayBounds=activity.getWindowManager().getMaximumWindowMetrics().getBounds();
        float layoutAspect=(float)Math.min(displayBounds.width(),displayBounds.height())/Math.max(1,Math.max(displayBounds.width(),displayBounds.height()));
        if(Math.abs(layoutAspect-(float)physicalShort/Math.max(1,physicalLong))>.04f) return true;
        pending=false;play();return true;
    }

    private void play() {
        apply(0);playCount++;
        ValueAnimator next=ValueAnimator.ofFloat(0,1);
        animator=next;next.setDuration(DURATION_MS);
        next.setInterpolator(new PathInterpolator(.45f,0,.25f,1));
        next.addUpdateListener(value->{if(animator==next) apply((float)value.getAnimatedValue());});
        next.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if(animator==next) {animator=null;reset();}
            }
        });
        next.start();
    }

    private void apply(float value) {
        progress=value;
        // Content coordinates remain fixed. Only the rolling edge is blurred and shaded.
        scene.setScaleX(1);scene.setScaleY(1);
        if(value>=1) scene.setRenderEffect(null);
        else if(renderer!=null) scene.setRenderEffect(renderer.effect(getWidth(),getHeight(),value,opening,
                getResources().getDisplayMetrics().density));
        shade.progress=value;shade.opening=opening;shade.invalidate();
    }

    private void cancelAnimator() {
        ValueAnimator old=animator;animator=null;
        if(old!=null) {old.removeAllUpdateListeners();old.removeAllListeners();old.cancel();}
    }

    private void reset() {
        progress=1;scene.setRenderEffect(null);scene.setScaleX(1);scene.setScaleY(1);
        shade.progress=1;shade.invalidate();
    }

    // Metadata only, used by the shell-protected device regression.
    boolean running() {return animator!=null;}
    float progress() {return progress;}
    int playCount() {return playCount;}
    boolean opening() {return opening;}

    private static final class Shade extends View {
        private final Paint paint=new Paint();
        private final Matrix transform=new Matrix();
        private final Shader reveal=new LinearGradient(-.08f,0,.08f,0,0xFF000000,0,Shader.TileMode.CLAMP);
        private final Shader extend=new LinearGradient(-.08f,0,.08f,0,0,0xFF000000,Shader.TileMode.CLAMP);
        float progress=1;
        boolean opening;
        Shade(Activity activity) {super(activity);setWillNotDraw(false);}
        @Override protected void onDraw(Canvas canvas) {
            if(progress>=1) return;
            float width=Math.max(1,getWidth());
            float edge=opening ? width*(.5f-.62f*progress) : width*(-.08f+1.16f*progress);
            Shader gradient=opening ? reveal : extend;
            transform.setScale(width,1);transform.postTranslate(edge,0);gradient.setLocalMatrix(transform);
            paint.setShader(gradient);
            canvas.drawRect(0,0,getWidth(),getHeight(),paint);
        }
    }

    /** GPU samples only the launcher's own RenderNode; untouched regions remain completely sharp. */
    @android.annotation.TargetApi(33)
    @SuppressLint("UseRequiresApi") // Framework-only app; caller guards this private implementation with SDK_INT.
    private static final class RollingShader {
        private final RuntimeShader shader=new RuntimeShader("""
                uniform shader content;
                uniform float2 size;
                uniform float progress;
                uniform float opening;
                uniform float radius;
                half4 sampleAt(float2 p) { return content.eval(clamp(p,float2(0),size-float2(1))); }
                half4 main(float2 p) {
                    float w=max(1.0,size.x);
                    float edge=opening>0.5 ? w*(0.5-0.62*progress) : w*(-0.08+1.16*progress);
                    float distance=abs(p.x-edge);
                    float mask=opening>0.5
                        ? 1.0-smoothstep(edge-w*0.08,edge+w*0.08,p.x)
                        : smoothstep(edge-w*0.08,edge+w*0.08,p.x);
                    float softness=1.0-smoothstep(0.0,w*(opening>0.5 ? 0.18 : 0.08),distance);
                    half4 color=sampleAt(p);
                    if(softness>0.01) {
                        float r=radius*softness;
                        color=color*0.2;
                        color+=sampleAt(p+float2(r,0))*0.1;
                        color+=sampleAt(p-float2(r,0))*0.1;
                        color+=sampleAt(p+float2(0,r*0.5))*0.1;
                        color+=sampleAt(p-float2(0,r*0.5))*0.1;
                        color+=sampleAt(p+float2(r*0.7,r*0.35))*0.1;
                        color+=sampleAt(p-float2(r*0.7,r*0.35))*0.1;
                        color+=sampleAt(p+float2(r*0.7,-r*0.35))*0.1;
                        color+=sampleAt(p+float2(-r*0.7,r*0.35))*0.1;
                    }
                    return half4(color.rgb*half(1.0-mask*0.995),color.a);
                }
                """);
        RenderEffect effect(int width,int height,float progress,boolean opening,float density) {
            shader.setFloatUniform("size",Math.max(1,width),Math.max(1,height));
            shader.setFloatUniform("progress",progress);shader.setFloatUniform("opening",opening ? 1 : 0);
            shader.setFloatUniform("radius",18*density);
            return RenderEffect.createRuntimeShaderEffect(shader,"content");
        }
    }

    /**
     * The hinge-driven look. Inner screen: each half is counter-foreshortened by cos(tilt) so the picture seems to
     * stay put in space while the halves swing, with a depth blur and light fall-off that clear as it opens flat.
     * Cover screen: the picture recedes, dims and blurs as the phone opens, like looking through a window.
     */
    @android.annotation.TargetApi(33)
    @SuppressLint("UseRequiresApi")
    private static final class HingeLook {
        private final RuntimeShader shader=new RuntimeShader("""
                uniform shader content;
                uniform float2 size;
                uniform float inner;
                uniform float strength;
                uniform float counter;
                half4 main(float2 p) {
                    float2 q=p;
                    float dim=1.0;
                    if(inner>0.5) {
                        bool across=size.x>=size.y;
                        float span=across ? size.x : size.y;
                        float c=span*0.5;
                        float d=(across ? p.x : p.y)-c;
                        float u=abs(d)/c;
                        float x=c+d*counter;
                        // Squeezed toward the middle: the narrow cover picture stretching out to full width.
                        x=c+(x-c)*(1.0+0.55*strength);
                        float other=across ? p.y : p.x;
                        float oc=(across ? size.y : size.x)*0.5;
                        other=oc+(other-oc)*(1.0+0.05*strength);
                        q=across ? float2(x,other) : float2(other,x);
                        dim=1.0-strength*(0.18+0.42*smoothstep(0.3,1.0,u));
                        float crease=d/(span*0.045);
                        dim*=1.0-0.28*strength*exp(-crease*crease);
                    } else {
                        float2 c=size*0.5;
                        // Widens (stretches toward the opening) and recedes slightly.
                        q=c+(p-c)/float2(1.0+0.30*strength,1.0+0.07*strength);
                        float2 v=(p-c)/c;
                        dim=1.0-strength*(0.30+0.35*smoothstep(0.4,1.3,length(v)));
                    }
                    half4 color=content.eval(clamp(q,float2(0.5),size-float2(0.5)));
                    return half4(color.rgb*half(dim),color.a);
                }
                """);
        RenderEffect effect(int width,int height,boolean inner,float strength,float counter,float density) {
            shader.setFloatUniform("size",Math.max(1,width),Math.max(1,height));
            shader.setFloatUniform("inner",inner ? 1 : 0);
            shader.setFloatUniform("strength",strength);
            shader.setFloatUniform("counter",counter);
            RenderEffect look=RenderEffect.createRuntimeShaderEffect(shader,"content");
            float radius=(inner ? 24 : 26)*density*strength;
            if(radius<.5f) return look;
            return RenderEffect.createChainEffect(RenderEffect.createBlurEffect(radius,radius,Shader.TileMode.CLAMP),look);
        }
    }
}
