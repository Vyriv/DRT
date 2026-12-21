package dev.vy.updater;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.font.LineBreakMeasurer;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.text.AttributedString;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Rasterizes Inter directly at the output pixel density, with a real semibold face. */
public final class UpdaterTextRaster {
    public static final int BODY=10, HEADING=15, PAD=2;
    private static final String RESOURCE="/assets/vyriv_updater/font/";
    // The semibold asset is an actual 600-weight, 28pt optical-size Inter instance.
    private static final Font REGULAR=load("inter.ttf"), SEMIBOLD=load("inter-semibold.ttf");
    private static final FontRenderContext CONTEXT=new FontRenderContext(new AffineTransform(),true,true);
    private UpdaterTextRaster(){}

    private static Font load(String name){
        try(InputStream in=UpdaterTextRaster.class.getResourceAsStream(RESOURCE+name)){
            if(in==null)throw new IOException("Missing updater font: "+name);
            return Font.createFont(Font.TRUETYPE_FONT,in);
        }catch(Exception error){throw new IllegalStateException("Could not load updater typography",error);}
    }
    private static Font face(boolean bold,int size,int pixels){return (bold?SEMIBOLD:REGULAR).deriveFont((float)size*pixels);}
    private static TextLayout layout(String value,boolean bold,int size,int pixels){return new TextLayout(value,face(bold,size,pixels),CONTEXT);}
    public static int width(String value,boolean bold,int size,int pixels){
        return value.isEmpty()?0:(int)Math.ceil(layout(value,bold,size,pixels).getAdvance()/pixels);
    }
    public static BufferedImage render(String value,boolean bold,int size,int pixels){
        TextLayout text=layout(value,bold,size,pixels);
        int w=(width(value,bold,size,pixels)+2*PAD)*pixels;
        int h=(size+5)*pixels;
        BufferedImage image=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
        Graphics2D g=image.createGraphics();
        try{
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            g.setColor(Color.WHITE);
            text.draw(g,PAD*pixels,size*pixels);
        }finally{g.dispose();}
        return image;
    }
    public static List<String> wrap(String value,boolean bold,int maxWidth,int pixels){
        if(value.isBlank())return List.of();
        var attributed=new AttributedString(value);
        attributed.addAttribute(TextAttribute.FONT,face(bold,BODY,pixels));
        var measurer=new LineBreakMeasurer(attributed.getIterator(),CONTEXT);
        List<String> lines=new ArrayList<>();
        while(measurer.getPosition()<value.length()){
            int start=measurer.getPosition();
            measurer.nextLayout(Math.max(1,maxWidth)*pixels);
            lines.add(value.substring(start,measurer.getPosition()).stripTrailing());
        }
        return List.copyOf(lines);
    }
    /** Drop only a heading which repeats this card's own name and release version. */
    public static boolean redundantHeading(String title,String id,String version){
        String names=id.equals("betterpv")?"(?:better\\s*pv)":"(?:drt|dungeon\\s*run\\s*tracker)";
        String release=version.split("\\+",2)[0].replaceFirst("^[vV]","");
        return Pattern.compile("^"+names+"[\\s:|_-]+(?:version\\s+|v)?"+Pattern.quote(release)+"(?:\\+[^\\s]+)?\\s*$",Pattern.CASE_INSENSITIVE)
            .matcher(title.strip()).matches();
    }
}
