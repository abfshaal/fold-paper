package dev.foldlauncher;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/**
 * Home's app list. It never scrolls: rows sit at the bottom near the thumbs, fill column by column,
 * and any rows that do not fit are left out rather than pushed off screen.
 */
final class HomeList extends ViewGroup {
    private final int columns,minRow,maxRow,gap;
    private int rowHeight;

    /** Rows are as tall as maxRow when there is room and squeeze down to minRow before any app is left out. */
    HomeList(Context context,int columns,int minRowPx,int maxRowPx,int columnGapPx) {
        super(context);this.columns=columns;minRow=minRowPx;maxRow=maxRowPx;rowHeight=maxRowPx;gap=columnGapPx;
    }

    /** Rows per column shown in the given height; also settles the row height for it. */
    private int rowsUsed(int height) {
        int perColumn=(getChildCount()+columns-1)/columns;
        int rows=Math.min(perColumn,Math.max(0,height/minRow));
        rowHeight=rows==0 ? maxRow : Math.max(minRow,Math.min(maxRow,height/rows));
        return rows;
    }

    @Override protected void onMeasure(int widthSpec,int heightSpec) {
        int width=MeasureSpec.getSize(widthSpec);
        int available=MeasureSpec.getMode(heightSpec)==MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : MeasureSpec.getSize(heightSpec);
        int rows=rowsUsed(available);
        int columnWidth=(width-gap*(columns-1))/columns;
        for(int i=0;i<getChildCount();i++) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(columnWidth,MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(rowHeight,MeasureSpec.EXACTLY));
        int wanted=rows*rowHeight;
        setMeasuredDimension(width,MeasureSpec.getMode(heightSpec)==MeasureSpec.EXACTLY ? available : wanted);
    }

    @Override protected void onLayout(boolean changed,int l,int t,int r,int b) {
        int rows=rowsUsed(b-t);
        int columnWidth=(r-l-gap*(columns-1))/columns,top=(b-t)-rows*rowHeight;
        for(int i=0;i<getChildCount();i++) {
            View child=getChildAt(i);
            int column=rows==0 ? columns : i/rows,row=rows==0 ? 0 : i%rows;
            if(column>=columns) {child.setVisibility(INVISIBLE);child.layout(0,0,0,0);continue;}
            child.setVisibility(VISIBLE);
            int x=column*(columnWidth+gap),y=top+row*rowHeight;
            child.layout(x,y,x+columnWidth,y+rowHeight);
        }
    }

    /** How many apps are on screen now; the editor uses it to say which apps are hidden on this screen. */
    int shown() {
        int count=0;
        for(int i=0;i<getChildCount();i++) if(getChildAt(i).getVisibility()==VISIBLE && getChildAt(i).getWidth()>0) count++;
        return count;
    }
}
