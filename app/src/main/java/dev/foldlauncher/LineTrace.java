package dev.foldlauncher;

/**
 * Turns an icon into a line drawing: the outlines of its shapes as an even stroke, like an edge-traced photo.
 * Plain arrays in, a coverage mask out, so it runs and is tested without Android.
 */
final class LineTrace {
    private LineTrace() {}

    /**
     * @param argb   size×size pixels, not premultiplied
     * @param stroke line width in pixels
     * @return size×size coverage, 0–255
     */
    static byte[] trace(int[] argb,int size,float stroke) {
        int n=size*size;
        float[][] channel=new float[4][n];
        int solid=0;
        for(int i=0;i<n;i++) {
            int c=argb[i];float a=(c>>>24)/255f;
            if(a>.5f) solid++;
            channel[0][i]=a;channel[1][i]=((c>>16)&255)/255f*a;channel[2][i]=((c>>8)&255)/255f*a;channel[3][i]=(c&255)/255f*a;
        }
        // A full plate (squircle, circle) is the launcher's mask, not the drawing: keep only what is inside it.
        boolean plate=solid>n*.6f;
        boolean[] inside=null;
        if(plate) {
            inside=new boolean[n];
            int margin=Math.max(2,Math.round(size*.05f));
            for(int y=0;y<size;y++) for(int x=0;x<size;x++) inside[y*size+x]=channel[0][y*size+x]>.5f;
            inside=erode(inside,size,margin);
        }
        float[] gx=new float[n],gy=new float[n],mag=new float[n];
        for(int k=plate ? 1 : 0;k<4;k++) {
            float[] v=blur(channel[k],size);
            for(int y=1;y<size-1;y++) for(int x=1;x<size-1;x++) {
                int i=y*size+x;
                float dx=v[i-size+1]+2*v[i+1]+v[i+size+1]-v[i-size-1]-2*v[i-1]-v[i+size-1];
                float dy=v[i+size-1]+2*v[i+size]+v[i+size+1]-v[i-size-1]-2*v[i-size]-v[i-size+1];
                float m=dx*dx+dy*dy;
                if(m>mag[i]) {mag[i]=m;gx[i]=dx;gy[i]=dy;}
            }
        }
        float peak=0;
        for(int i=0;i<n;i++) {
            mag[i]=(float)Math.sqrt(mag[i]);
            if(inside!=null && !inside[i]) mag[i]=0;
            peak=Math.max(peak,mag[i]);
        }
        boolean[] edge=new boolean[n];
        if(peak<.2f) return new byte[n]; // A flat tile has nothing to draw.
        // Thresholds follow the icon's own strongest edge, so soft pastel icons still draw and gradients stay quiet.
        float high=Math.max(.3f,peak*.16f),low=high*.45f;
        boolean[] thin=new boolean[n];
        for(int y=1;y<size-1;y++) for(int x=1;x<size-1;x++) {
            int i=y*size+x;float m=mag[i];
            if(m<low) continue;
            float ax=Math.abs(gx[i]),ay=Math.abs(gy[i]);
            int sx=gx[i]>0 ? 1 : -1,sy=gy[i]>0 ? 1 : -1;
            int step=ax>2.414f*ay ? sx : ay>2.414f*ax ? sy*size : sx+sy*size;
            if(m>=mag[i+step] && m>mag[i-step]) thin[i]=true;
        }
        // Hysteresis: strong ridges, plus the weaker ridge pixels connected to them.
        int[] stack=new int[n];int top=0;
        for(int i=0;i<n;i++) if(thin[i] && mag[i]>=high) {edge[i]=true;stack[top++]=i;}
        while(top>0) {
            int i=stack[--top],x=i%size,y=i/size;
            for(int dy=-1;dy<=1;dy++) for(int dx=-1;dx<=1;dx++) {
                int xx=x+dx,yy=y+dy;
                if(xx<0 || yy<0 || xx>=size || yy>=size) continue;
                int j=yy*size+xx;
                if(thin[j] && !edge[j]) {edge[j]=true;stack[top++]=j;}
            }
        }
        dropSpecks(edge,size,Math.max(4,size/12));
        // Fit the drawing to the frame: without its plate a glyph would sit small, and each app at a different size.
        int left=size,topEdge=size,right=-1,bottom=-1;
        for(int i=0;i<n;i++) if(edge[i]) {
            int x=i%size,y=i/size;
            left=Math.min(left,x);right=Math.max(right,x);topEdge=Math.min(topEdge,y);bottom=Math.max(bottom,y);
        }
        if(right<0) return new byte[n];
        float radius=stroke/2f;int reach=(int)Math.ceil(radius+1);
        float room=size-2*(radius+1.5f),extent=Math.max(1,Math.max(right-left,bottom-topEdge));
        float zoom=Math.max(.7f,Math.min(1.8f,room/extent));
        float fromX=(left+right)/2f,fromY=(topEdge+bottom)/2f,centre=(size-1)/2f;
        // An even, anti-aliased stroke around the one-pixel ridges; midpoints keep it unbroken when zoomed.
        float[] nearest=new float[n];java.util.Arrays.fill(nearest,Float.MAX_VALUE);
        for(int i=0;i<n;i++) {
            if(!edge[i]) continue;
            int x=i%size,y=i/size;
            for(int ny=0;ny<=1;ny++) for(int nx=-1;nx<=1;nx++) {
                if(ny==0 && nx<0) continue;
                int xx=x+nx,yy=y+ny;
                if(xx<0 || xx>=size || yy>=size || !edge[yy*size+xx]) continue;
                stamp(nearest,size,reach,centre+(x+nx/2f-fromX)*zoom,centre+(y+ny/2f-fromY)*zoom);
            }
        }
        byte[] out=new byte[n];
        for(int i=0;i<n;i++) {
            if(nearest[i]==Float.MAX_VALUE) continue;
            float cover=radius+.5f-(float)Math.sqrt(nearest[i]);
            if(cover>0) out[i]=(byte)Math.round(Math.min(1f,cover)*255);
        }
        return out;
    }

    private static void stamp(float[] nearest,int size,int reach,float cx,float cy) {
        int x0=Math.round(cx),y0=Math.round(cy);
        for(int y=Math.max(0,y0-reach);y<=Math.min(size-1,y0+reach);y++) for(int x=Math.max(0,x0-reach);x<=Math.min(size-1,x0+reach);x++) {
            float dx=x-cx,dy=y-cy,d=dx*dx+dy*dy;
            if(d<nearest[y*size+x]) nearest[y*size+x]=d;
        }
    }

    /** Share of the mask that is drawn; callers fall back to another look when a trace comes out empty. */
    static float coverage(byte[] mask) {
        int total=0;
        for(byte value:mask) total+=value&255;
        return total/(255f*mask.length);
    }

    private static float[] blur(float[] source,int size) {
        float[] pass=new float[source.length],out=new float[source.length];
        for(int y=0;y<size;y++) for(int x=0;x<size;x++) {
            int i=y*size+x;
            pass[i]=(source[y*size+Math.max(0,x-1)]+2*source[i]+source[y*size+Math.min(size-1,x+1)])/4f;
        }
        for(int y=0;y<size;y++) for(int x=0;x<size;x++) {
            int i=y*size+x;
            out[i]=(pass[Math.max(0,y-1)*size+x]+2*pass[i]+pass[Math.min(size-1,y+1)*size+x])/4f;
        }
        return out;
    }

    private static boolean[] erode(boolean[] mask,int size,int steps) {
        boolean[] current=mask;
        for(int s=0;s<steps;s++) {
            boolean[] next=new boolean[current.length];
            for(int y=1;y<size-1;y++) for(int x=1;x<size-1;x++) {
                int i=y*size+x;
                next[i]=current[i] && current[i-1] && current[i+1] && current[i-size] && current[i+size];
            }
            current=next;
        }
        return current;
    }

    private static void dropSpecks(boolean[] edge,int size,int minimum) {
        int n=edge.length;
        boolean[] seen=new boolean[n];int[] stack=new int[n],members=new int[n];
        for(int start=0;start<n;start++) {
            if(!edge[start] || seen[start]) continue;
            int top=0,count=0;stack[top++]=start;seen[start]=true;
            while(top>0) {
                int i=stack[--top];members[count++]=i;int x=i%size,y=i/size;
                for(int dy=-1;dy<=1;dy++) for(int dx=-1;dx<=1;dx++) {
                    int xx=x+dx,yy=y+dy;
                    if(xx<0 || yy<0 || xx>=size || yy>=size) continue;
                    int j=yy*size+xx;
                    if(edge[j] && !seen[j]) {seen[j]=true;stack[top++]=j;}
                }
            }
            if(count<minimum) for(int k=0;k<count;k++) edge[members[k]]=false;
        }
    }
}
