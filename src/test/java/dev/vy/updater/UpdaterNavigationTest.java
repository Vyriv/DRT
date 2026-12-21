package dev.vy.updater;

import net.minecraft.client.StringSplitter;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static dev.vy.updater.UpdaterNavigation.*;

class UpdaterNavigationTest {
    @Test void readerHasFourteenLinesAndStablePhysicalBounds() {
        for(int scale=1;scale<=6;scale++) {
            var view=PopupLayout.Viewport.of((1920+scale-1)/scale,(1080+scale-1)/scale,1920,1080);
            var layout=layout(view,true,false,4000);
            assertEquals(852,layout.panelWidth()*view.pixels());
            assertEquals(500,layout.panelHeight()*view.pixels());
            assertEquals(14,(layout.contentHeight()-NOTES_INSET)/LINE);
            assertEquals(302,columns(WIDTH,true,70).reader());
            assertEquals(layout,layout(view,true,false,9));
            assertEquals(layout.x(),view.x(layout.x()*view.scaleX()),0.001);
        }
    }

    @Test void singleUpdateUsesEntireWidthAndAdaptsToLength() {
        for(int[] size:new int[][]{{3840,2160},{1920,1080},{1366,768},{800,600},{640,440},{480,270},{320,240}}) {
            var view=PopupLayout.Viewport.of(size[0]/2,size[1]/2,size[0],size[1]);
            var small=layout(view,false,false,27);
            var large=layout(view,false,false,9000);
            assertTrue(small.panelHeight()<=large.panelHeight());
            assertEquals(0,columns(small.panelWidth(),false,70).selector());
            assertEquals(small.panelWidth()-2*PAD,columns(small.panelWidth(),false,70).reader());
            for(var l:List.of(small,large,layout(view,true,true,9000),layout(view,true,false,9000))) {
                assertTrue(l.x()>=0 && l.y()>=0);
                assertTrue(l.panelWidth()>l.panelHeight());
                assertTrue(l.contentHeight()>NOTES_INSET);
                assertTrue(l.contentTop()+l.contentHeight()<=l.y()+l.panelHeight()-DONE);
            }
        }
    }

    @Test void compactHeadersGiveSelectionSpaceBackToTheChangelog() {
        var view=PopupLayout.Viewport.of(960,540,1920,1080);
        for(boolean combined:new boolean[]{false,true}) {
            int width=combined?852:740;
            int height=combined?500:368;
            var selection=layout(view,combined,false,54);
            assertEquals(width,selection.panelWidth()*view.pixels());
            assertEquals(height,selection.panelHeight()*view.pixels());
            assertEquals(height/2-26-FOOTER,selection.contentHeight());
            assertEquals(selection.y()+26,selection.contentTop());
        }
        var results=layout(view,false,true,100);
        assertEquals(results.y()+38,results.contentTop());
    }

    @Test void choosingNotesNeverChangesInstallationConsent() {
        var tabs=new UpdaterNavigation();
        var ids=List.of("betterpv","drt");
        var checked=new HashSet<>(ids);
        assertEquals("betterpv",tabs.current(ids));
        tabs.select("drt");
        assertEquals(2,checked.size());
        toggle(checked,"drt");
        assertEquals("drt",tabs.current(ids));
        toggle(checked,"betterpv");
        assertTrue(checked.isEmpty());
        assertEquals("drt",tabs.current(ids));
        assertEquals("betterpv",tabs.current(List.of("betterpv")));
    }

    @Test void scrollIsClampedAndRestoredPerMod() {
        var tabs=new UpdaterNavigation();
        var area=new PopupLayout.NoteArea(110,64,247,108,600);
        tabs.scroll("betterpv",area,-3);
        tabs.scroll("drt",area,-500);
        assertEquals(492,tabs.offset("drt",area));
        assertEquals(90,tabs.offset("betterpv",area));
        assertEquals(0,tabs.offset("drt",new PopupLayout.NoteArea(110,64,247,108,30)));
        assertFalse(area.contains(109,70));
        assertFalse(area.contains(120,172));
        assertTrue(area.contains(110,64));
    }

    @Test void checkboxAndRowEdgesAreExclusive() {
        var box=new Rect(17,60,11,11);
        assertTrue(box.contains(17,60));
        assertFalse(box.contains(28,65));
        assertFalse(box.contains(19,71));
        assertTrue(new Rect(12,56,94,30).contains(28,65));
    }

    @Test void meaningfulReleaseSectionsAreRetained() {
        for(String title:List.of("Features","Improvements","Fixes","BetterPV 90.0.0"))
            assertFalse(repeated(title,"betterpv","90.0.1"));
        assertTrue(repeated("BetterPV 90.0.1","betterpv","90.0.1"));
        assertTrue(repeated("DungeonRunTracker v90.0.1","drt","90.0.1+26.3"));
        assertTrue(repeated("What's new","drt","90.0.1"));
    }

    @Test public void modalMasksHoverTargetsAndRestoresThemAfterDismissal() {
        for(Rect target:List.of(new Rect(10,50,50,12),new Rect(400,60,16,16),new Rect(50,10,26,26))) {
            int x=target.x()+2,y=target.y()+2;
            assertTrue(target.contains(x,y));
            assertFalse(target.contains(UpdaterInput.parentCoordinate(true,x),UpdaterInput.parentCoordinate(true,y)));
            assertTrue(target.contains(UpdaterInput.parentCoordinate(false,x),UpdaterInput.parentCoordinate(false,y)));
        }
    }

    @Test public void dismissalConsumesDragReleaseAndKeyRepeatOnlyUntilRelease() {
        var input=new UpdaterInput();
        input.pressButton(1,true);
        assertTrue(input.drag(1,false));
        assertTrue(input.releaseButton(1,false));
        assertFalse(input.drag(1,false));
        assertFalse(input.releaseButton(1,false));
        assertTrue(input.releaseButton(2,true));
        assertFalse(input.repeatedKey(256,true));
        assertTrue(input.repeatedKey(256,false));
        assertTrue(input.releaseKey(256,false));
        assertFalse(input.repeatedKey(256,false));
        assertFalse(input.releaseKey(256,false));
        assertTrue(input.drag(1,true));
    }

    @Test public void readerAndFooterDoNotOverlapAtAnyScrollPosition() {
        var view=PopupLayout.Viewport.of(640,360,1920,1080);
        var l=layout(view,true,false,1000);
        var c=columns(WIDTH,true,70);
        assertEquals(284,c.bodyWidth());
        int bottom=l.y()+l.panelHeight();
        assertEquals(l.y()+26,l.contentTop());
        assertEquals(bottom-48,l.contentTop()+l.contentHeight());
        assertEquals(7,FOOTER-8-25-8);
        var area=new PopupLayout.NoteArea(0,l.contentTop()+25,c.bodyWidth(),l.contentHeight()-NOTES_INSET,500);
        assertEquals(146,area.height());
        assertEquals(354,area.maxScroll());
        assertEquals(area.height(),area.thumbOffset(354)+area.thumbHeight());
        assertFalse(area.contains(0,bottom-FOOTER));
        assertEquals(0,new PopupLayout.NoteArea(0,0,284,120,120).maxScroll());
    }

    @Test public void wrappedBulletsKeepIndentAndSectionBreaks() {
        // Use Minecraft's line splitter with deterministic metrics outside the game.
        var splitter=new StringSplitter((codepoint,style)->6);
        Font font=new Font(null) {
            @Override public List<FormattedCharSequence> split(FormattedText line,int width) {
                return splitter.splitLines(line,width,Style.EMPTY).stream()
                    .map(part->FormattedCharSequence.forward(part.getString(),Style.EMPTY)).toList();
            }
        };
        var block=UpdaterUi.wrap(font,"- One two three four five six\n## Fixes\n- Test\n\n",80,"drt","90.0.1");
        var lines=block.lines();
        assertTrue(lines.getFirst().bullet());
        assertFalse(lines.get(1).bullet());
        assertEquals(8,lines.get(1).indent());
        assertEquals(2,lines.stream().filter(UpdaterUi.Note::bullet).count());
        assertEquals(1,lines.stream().filter(n->n.line()==null).count());
        assertTrue(lines.getLast().bullet());
        assertEquals(lines.stream().mapToInt(UpdaterUi.Note::height).sum(),block.height());
    }
}
