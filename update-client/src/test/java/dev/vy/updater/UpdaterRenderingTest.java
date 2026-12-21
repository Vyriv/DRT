package dev.vy.updater;

import org.junit.jupiter.api.Test;
import java.awt.image.BufferedImage;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class UpdaterRenderingTest {
    @Test void modalUsesTheSameNativePixelsAtEveryMinecraftGuiScale(){
        for(int scale=1;scale<=6;scale++){
            var viewport=PopupLayout.Viewport.of((1920+scale-1)/scale,(1080+scale-1)/scale,1920,1080);
            assertEquals(2,viewport.pixels());
            var single=PopupLayout.fit(viewport,PopupLayout.SINGLE_WIDTH,PopupLayout.HEADER,90,PopupLayout.ACTIONS,true);
            var combined=PopupLayout.fit(viewport,PopupLayout.COMBINED_WIDTH,PopupLayout.HEADER,5000,PopupLayout.ACTIONS,true);
            assertEquals(636,single.panelWidth()*viewport.pixels());
            assertEquals(800,combined.panelWidth()*viewport.pixels());
            assertEquals(500,combined.panelHeight()*viewport.pixels());
            assertEquals(1.6,combined.panelWidth()/(double)combined.panelHeight(),0.01);
            assertEquals(combined.x()+20,viewport.x((combined.x()+20)*viewport.scaleX()),0.01);
            assertEquals(combined.y()+10,viewport.y((combined.y()+10)*viewport.scaleY()),0.01);
            assertEquals(184,combined.cardWidth(2));
            assertTrue(single.panelHeight()<combined.panelHeight());
        }
    }
    @Test void shortAndLongChangelogsAndSmallWindowsRemainBounded(){
        for(int[] size:new int[][]{{1920,1080},{1366,768},{1280,720},{800,600},{640,360},{480,270},{3840,2160},{1151,733}}){
            var v=PopupLayout.Viewport.of((size[0]+2)/3,(size[1]+2)/3,size[0],size[1]);
            var shortNotes=PopupLayout.fit(v,PopupLayout.SINGLE_WIDTH,49,60,66,true);
            var longNotes=PopupLayout.fit(v,PopupLayout.SINGLE_WIDTH,49,4000,66,true);
            var ready=PopupLayout.fit(v,310,137,0,0,false);
            for(var l:List.of(shortNotes,longNotes,ready)){
                assertTrue(l.x()>=0&&l.y()>=0);
                assertTrue(l.x()+l.panelWidth()<=l.width());
                assertTrue(l.y()+l.panelHeight()<=l.height());
                assertTrue(l.contentTop()+l.contentHeight()<=l.y()+l.panelHeight());
            }
            assertTrue(shortNotes.panelHeight()<=longNotes.panelHeight());
            assertTrue(longNotes.panelWidth()>longNotes.panelHeight());
        }
    }
    @Test void eachCardClampsItsOwnScrollAndHitArea(){
        var left=new PopupLayout.NoteArea(10,25,164,90,55);
        var right=new PopupLayout.NoteArea(190,25,164,90,600);
        assertEquals(0,left.maxScroll());assertEquals(510,right.maxScroll());
        assertEquals(510,right.clamp(1000));assertEquals(0,right.clamp(-3));
        assertTrue(left.contains(30,40));assertFalse(right.contains(30,40));
        assertTrue(right.contains(200,40));assertFalse(right.contains(200,115));
        assertEquals(right.height()-right.thumbHeight(),right.thumbOffset(right.maxScroll()));
    }
    @Test void trueSemiboldAndRegularProduceAntialiasedNativeMasks(){
        for(int pixels:new int[]{1,2}){
            String label="Update now";
            var regular=UpdaterTextRaster.render(label,false,10,pixels);
            var bold=UpdaterTextRaster.render(label,true,10,pixels);
            var heading=UpdaterTextRaster.render("Updates available!",true,15,pixels);
            assertEquals((UpdaterTextRaster.width(label,false,10,pixels)+4)*pixels,regular.getWidth());
            assertEquals(20*pixels,heading.getHeight());
            assertTrue(ink(bold)>ink(regular));
            assertTrue(partialAlpha(regular)>0);assertTrue(partialAlpha(bold)>0);assertTrue(partialAlpha(heading)>0);
            assertTrue(UpdaterTextRaster.wrap("A long changelog with several words that need to wrap.",false,80,pixels).size()>1);
            for(String line:UpdaterTextRaster.wrap("A long changelog with several words that need to wrap.",false,80,pixels))
                assertTrue(UpdaterTextRaster.width(line,false,10,pixels)<=80);
        }
    }
    @Test void onlyMatchingReleaseHeadingsAreRemoved(){
        assertTrue(UpdaterTextRaster.redundantHeading("BetterPV 90.0.1","betterpv","90.0.1"));
        assertTrue(UpdaterTextRaster.redundantHeading("DungeonRunTracker v90.0.1","drt","90.0.1+26.3"));
        assertTrue(UpdaterTextRaster.redundantHeading("DRT version 90.0.1","drt","90.0.1"));
        assertFalse(UpdaterTextRaster.redundantHeading("Additional validation","drt","90.0.1"));
        assertFalse(UpdaterTextRaster.redundantHeading("BetterPV 90.0.0","betterpv","90.0.1"));
    }
    private static long ink(BufferedImage image){
        long result=0;for(int y=0;y<image.getHeight();y++)for(int x=0;x<image.getWidth();x++)result+=image.getRGB(x,y)>>>24;
        return result;
    }
    private static int partialAlpha(BufferedImage image){
        int result=0;for(int y=0;y<image.getHeight();y++)for(int x=0;x<image.getWidth();x++){
            int alpha=image.getRGB(x,y)>>>24;if(alpha>0&&alpha<255)result++;
        }
        return result;
    }
}
