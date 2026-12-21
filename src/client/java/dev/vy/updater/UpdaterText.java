package dev.vy.updater;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/** A bounded cache of native-resolution text masks. Minecraft composites the masks as UI textures. */
final class UpdaterText {
    private static final int MAX_TEXTURES=180;
    private record Key(String text,boolean bold,int size,int pixels){}
    private static final class Mask {
        final Identifier id;
        final int width,height;
        long frame;
        Mask(Identifier id,int width,int height,long frame){this.id=id;this.width=width;this.height=height;this.frame=frame;}
    }
    private static final Map<Key,Mask> CACHE=new LinkedHashMap<>(32,0.75F,true);
    private static int pixels=2,nextId;
    private static long frame;
    private UpdaterText(){}

    static void begin(int density){
        pixels=density;
        frame++;
        Iterator<Mask> entries=CACHE.values().iterator();
        while(entries.hasNext()){
            Mask mask=entries.next();
            if(CACHE.size()<=MAX_TEXTURES&&frame-mask.frame<120)break;
            if(frame-mask.frame<=1)break;
            Minecraft.getInstance().getTextureManager().release(mask.id);
            entries.remove();
        }
    }
    static int pixels(){return pixels;}
    static int width(String value,boolean bold,int size){
        Mask mask=CACHE.get(new Key(value,bold,size,pixels));
        return mask==null?UpdaterTextRaster.width(value,bold,size,pixels):mask.width/pixels-2*UpdaterTextRaster.PAD;
    }
    static void draw(GuiGraphicsExtractor graphics,String value,int x,int y,int color,boolean bold,int size){
        if(value.isBlank())return;
        Key key=new Key(value,bold,size,pixels);
        Mask mask=CACHE.get(key);
        if(mask==null){
            var image=UpdaterTextRaster.render(value,bold,size,pixels);
            NativeImage nativeImage=new NativeImage(image.getWidth(),image.getHeight(),false);
            for(int row=0;row<image.getHeight();row++)for(int col=0;col<image.getWidth();col++)
                nativeImage.setPixel(col,row,image.getRGB(col,row));
            Identifier id=Identifier.fromNamespaceAndPath("vyriv_updater","text/"+(nextId++));
            Minecraft.getInstance().getTextureManager().register(id,new DynamicTexture(()->"Updater text",nativeImage));
            mask=new Mask(id,image.getWidth(),image.getHeight(),frame);
            CACHE.put(key,mask);
        }
        mask.frame=frame;
        graphics.blit(RenderPipelines.GUI_TEXTURED,mask.id,x-UpdaterTextRaster.PAD,y,0,0,
            mask.width/pixels,mask.height/pixels,mask.width,mask.height,mask.width,mask.height,color);
    }
}
