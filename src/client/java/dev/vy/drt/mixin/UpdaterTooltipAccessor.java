package dev.vy.drt.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Style;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(GuiGraphicsExtractor.class)
public interface UpdaterTooltipAccessor {
    @Accessor("deferredTooltip")
    void drt$setUpdaterTooltip(Runnable tooltip);

    @Accessor("hoveredTextStyle")
    void drt$setUpdaterHover(Style style);
}
