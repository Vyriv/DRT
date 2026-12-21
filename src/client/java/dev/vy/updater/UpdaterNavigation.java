package dev.vy.updater;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Tab focus and reading positions are independent of installation consent. */
final class UpdaterNavigation {
    static final int PAD=8, GAP=6, FOOTER=48, DONE=33, LINE=10;
    static final int SELECTION_HEADER=26, STATUS_HEADER=38;
    private static final int APPROVED_SELECTION_HEADER=52;
    static final int WIDTH=426, HEIGHT=250, NOTES_INSET=30;
    private String active="";
    private final Map<String,Integer> offsets=new HashMap<>();

    String current(List<String> ids) {
        if (!ids.contains(active)) active=ids.getFirst();
        return active;
    }

    void select(String id) { active=id; }

    static void toggle(Set<String> checked,String id) {
        if (!checked.add(id)) checked.remove(id);
    }

    int offset(String id,PopupLayout.NoteArea area) {
        return area.clamp(offsets.getOrDefault(id,0));
    }

    void scroll(String id,PopupLayout.NoteArea area,double delta) {
        offsets.put(id,area.clamp(offset(id,area)-(int)Math.round(delta*LINE*3)));
    }

    record Rect(int x,int y,int width,int height) {
        boolean contains(double mx,double my) {
            return mx>=x && mx<x+width && my>=y && my<y+height;
        }
    }

    record Columns(int selector,int reader,int bodyWidth) {}
    static Columns columns(int width,boolean combined,int transitionWidth) {
        int inner=width-2*PAD;
        int selector=combined?Math.min(inner/2,Math.max(inner/4,transitionWidth+18)):0;
        int reader=inner-selector-(combined?GAP:0);
        return new Columns(selector,reader,reader-18);
    }

    static PopupLayout layout(PopupLayout.Viewport view,boolean combined,boolean results,int notesHeight) {
        int footer=results?DONE:FOOTER;
        int width=PopupLayout.width(view,combined?WIDTH:370);
        int cap=Math.min(HEIGHT,Math.round(width/1.6F));
        int header=results?STATUS_HEADER:SELECTION_HEADER;
        // Preserve the standalone selection dialog's existing content-driven footprint.
        int sizingHeader=results?STATUS_HEADER:APPROVED_SELECTION_HEADER;
        int desired=combined?cap:Math.clamp(sizingHeader+footer+NOTES_INSET+notesHeight,Math.min(164,cap),cap);
        return PopupLayout.fit(view,width,header,Math.max(0,desired-header-footer),footer,false);
    }

    static boolean repeated(String line,String id,String version) {
        if (line.equalsIgnoreCase("What's new") || line.equalsIgnoreCase("What’s new")) return true;
        String name=id.equals("betterpv")?"better\\s*pv":"(?:drt|dungeon\\s*run\\s*tracker)";
        String release=Pattern.quote(version.split("\\+",2)[0].replaceFirst("^[vV]",""));
        return line.matches("(?i)(?:"+name+"[\\s:|_-]+)?(?:version\\s+|v)?"+release+"(?:\\+\\S+)?")
            || line.matches("(?i)"+name);
    }
}
