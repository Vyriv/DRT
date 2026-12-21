package dev.vy.updater;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.ChatFormatting;

/** Standalone equivalents of PvDraw, IconButtonBar and HomeLeftColumn controls. */
final class UpdaterUi {
    static final int PANEL=0xD0101018, INNER=0xC0181824, BORDER=0xFF3A3A4A, DIVIDER=0xFF2A2A33;
    static final int TEXT=0xFFE8E8F0, WHITE=0xFFFFFFFF, MUTED=0xFF9A9AAC, ACCENT=0xFF5B8CFF;
    static final int BUTTON=0xFF101018, TAB=0xF012121C, HOVER=0xF0202030;
    static final int GREEN=0xFF55FF55, RED=0xFFFF5555, GOLD=0xFFFFAA00;
    static int brand(String id) { return id.equals("betterpv")?0xFFC9A7FF:0xFFFF8A8A; }
    private UpdaterUi() {}

    static void box(GuiGraphicsExtractor g,int x,int y,int w,int h,int fill,int border) {
        g.fill(x,y,x+w,y+h,fill);
        g.outline(x,y,w,h,border);
    }

    static void text(GuiGraphicsExtractor g,Font f,String value,int x,int y,int color) {
        g.text(f,value,x,y,color,true);
    }

    static void bold(GuiGraphicsExtractor g,Font f,String value,int x,int y,int color) {
        g.text(f,Component.literal(value).withStyle(ChatFormatting.BOLD),x,y,color,true);
    }

    static void centered(GuiGraphicsExtractor g,Font f,String value,int cx,int y,int color) {
        text(g,f,value,cx-f.width(value)/2,y,color);
    }

    static void check(GuiGraphicsExtractor g,int x,int y,int color) {
        for(int i=0;i<3;i++) g.fill(x+2+i,y+5+i,x+3+i,y+7+i,color);
        for(int i=0;i<5;i++) g.fill(x+4+i,y+7-i,x+5+i,y+9-i,color);
    }

    static void bar(GuiGraphicsExtractor g,int x,int y,int w,int color) {
        if(w<=0)return;
        if(w>2)g.fill(x+1,y,x+w-1,y+6,color);
        g.fill(x,y+1,x+w,y+5,color);
    }

    record Note(FormattedCharSequence line,int indent,boolean bullet,boolean title,int height) {}
    record Notes(List<Note> lines,int height) {}

    static Notes wrap(Font font,String source,int width,String id,String version) {
        List<Note> lines=new ArrayList<>();
        for(String raw:(source==null?"":source).lines().toList()) {
            String line=raw.strip();
            if(line.isEmpty()) {
                if(!lines.isEmpty() && lines.getLast().line()!=null)lines.add(new Note(null,0,false,false,4));
                continue;
            }
            boolean title=line.startsWith("#") || (line.startsWith("**")&&line.endsWith("**"));
            boolean bullet=line.matches("^[-*•]\\s+.*");
            line=line.replaceFirst("^#+\\s*","").replaceFirst("^[-*•]\\s+","")
                .replace("**","").replace("__","").replace("\u0060","").strip();
            if(!id.isEmpty() && !bullet && (title||lines.isEmpty()) && UpdaterNavigation.repeated(line,id,version))continue;
            if(title && !lines.isEmpty() && lines.getLast().line()!=null)
                lines.add(new Note(null,0,false,false,4));
            var value=Component.literal(line);
            if(title)value.withStyle(ChatFormatting.BOLD);
            boolean first=true;
            for(var part:font.split(value,Math.max(1,width-(bullet?8:0)))) {
                lines.add(new Note(part,bullet?8:0,bullet&&first,title,UpdaterNavigation.LINE+(title?2:0)));
                first=false;
            }
        }
        while(!lines.isEmpty() && lines.getLast().line()==null)lines.removeLast();
        if(lines.isEmpty())lines.add(new Note(Component.literal("No release notes provided.").getVisualOrderText(),0,false,false,10));
        return new Notes(List.copyOf(lines),lines.stream().mapToInt(Note::height).sum());
    }
}
