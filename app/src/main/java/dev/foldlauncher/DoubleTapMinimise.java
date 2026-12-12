package dev.foldlauncher;

/** Pointer-only recogniser; a swipe, hold, cancellation or extra finger resets both taps. */
final class DoubleTapMinimise {
    private final float slop,doubleSlop;
    private final long timeout,tapTimeout;
    private float downX,downY,lastX,lastY;
    private long downTime,lastUp=-1;
    private boolean candidate;
    DoubleTapMinimise(float slop,float doubleSlop,long timeout,long tapTimeout) {
        this.slop=slop;this.doubleSlop=doubleSlop;this.timeout=timeout;this.tapTimeout=tapTimeout;
    }
    void down(float x,float y,long time) {downX=x;downY=y;downTime=time;candidate=true;}
    void move(float x,float y) {if(Math.hypot(x-downX,y-downY)>slop) cancel();}
    void cancel() {candidate=false;lastUp=-1;}
    boolean up(float x,float y,long time) {
        move(x,y);
        if(!candidate || time-downTime>tapTimeout) {cancel();return false;}
        candidate=false;
        boolean doubleTap=lastUp>=0 && downTime-lastUp>=0 && time-lastUp<=timeout && Math.hypot(x-lastX,y-lastY)<=doubleSlop;
        if(doubleTap) {lastUp=-1;return true;}
        lastUp=time;lastX=x;lastY=y;return false;
    }
}
