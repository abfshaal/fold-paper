package dev.foldlauncher;

import android.content.Context;
import android.graphics.Outline;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;

/** The search sheet: see-through over home's backdrop, clipped above the keyboard while the keyboard animates. */
final class PaperPanel extends FrameLayout {
    private int coveredBottom;
    private boolean fitViewport;

    PaperPanel(Context context) {
        super(context);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view,Outline outline) {outline.setRect(0,0,getWidth(),viewportHeight());}
        });
        setClipToOutline(true);
    }

    /** Animate a clip while keeping the result layout stable; once settled the body fits the visible part. */
    void setCoveredBottom(int pixels,boolean settled) {
        int covered=Math.max(0,pixels);
        if(coveredBottom!=covered) {coveredBottom=covered;invalidateOutline();}
        fitViewport=settled;fitContent();
    }
    private int viewportHeight() {return Math.max(0,getHeight()-coveredBottom);}
    private void fitContent() {
        if(getChildCount()==0) return;
        View body=getChildAt(0);LayoutParams params=(LayoutParams)body.getLayoutParams();
        int height=fitViewport && getHeight()>0 ? viewportHeight() : LayoutParams.MATCH_PARENT;
        if(params.height!=height) {params.height=height;body.setLayoutParams(params);}
    }
    @Override protected void onSizeChanged(int width,int height,int oldWidth,int oldHeight) {
        super.onSizeChanged(width,height,oldWidth,oldHeight);invalidateOutline();fitContent();
    }
}
