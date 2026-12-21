package dev.vy.updater;

/** Compact layout at a stable integer number of physical pixels per logical unit. */
public record PopupLayout(int width,int height,int x,int y,int panelWidth,int panelHeight,
                          int contentTop,int contentHeight) {
    public static final int PADDING=12, GAP=8, HEADER=49, ACTIONS=66, DONE=34;
    public static final int SINGLE_WIDTH=318, COMBINED_WIDTH=400;

    public record Viewport(int width,int height,int pixels,float scaleX,float scaleY) {
        public static Viewport of(int screenWidth,int screenHeight,int framebufferWidth,int framebufferHeight) {
            int fw=Math.max(1,framebufferWidth),fh=Math.max(1,framebufferHeight);
            int pixels=fw>=640&&fh>=440?2:1;
            return new Viewport(fw/pixels,fh/pixels,pixels,
                screenWidth*(float)pixels/fw,screenHeight*(float)pixels/fh);
        }
        public double x(double screenX){return screenX/scaleX;}
        public double y(double screenY){return screenY/scaleY;}
    }

    public static int width(Viewport viewport,int preferred){return Math.min(preferred,Math.max(1,viewport.width()-20));}
    public static PopupLayout fit(Viewport viewport,int preferred,int header,int content,int footer,boolean landscape) {
        int w=width(viewport,preferred);
        int cap=viewport.height()-20;
        if(landscape)cap=Math.min(cap,Math.round(w/1.6F));
        int visible=Math.min(Math.max(0,content),Math.max(0,cap-header-footer));
        int h=header+visible+footer;
        return new PopupLayout(viewport.width(),viewport.height(),(viewport.width()-w)/2,(viewport.height()-h)/2,
            w,h,(viewport.height()-h)/2+header,visible);
    }
    public int cardWidth(int count){return (panelWidth-2*PADDING-(count-1)*GAP)/count;}

    public record NoteArea(int x,int y,int width,int height,int contentHeight) {
        public int maxScroll(){return Math.max(0,contentHeight-height);}
        public int clamp(int offset){return Math.clamp(offset,0,maxScroll());}
        public boolean contains(double mx,double my){return mx>=x&&mx<x+width&&my>=y&&my<y+height;}
        public int thumbHeight(){return Math.min(height,Math.max(10,(int)((long)height*height/Math.max(1,contentHeight))));}
        public int thumbOffset(int offset){return maxScroll()==0?0:(int)((long)(height-thumbHeight())*clamp(offset)/maxScroll());}
    }
}
