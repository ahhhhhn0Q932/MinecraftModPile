package dev.geow.mixin;

import net.minecraft.client.gui.Drawable;
import net.minecraft.client.gui.Element;
import net.minecraft.client.gui.Selectable;
import net.minecraft.client.gui.screen.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Screen.class)
public interface IScreenAccessor {
    @Invoker("addDrawable")
    <T extends Drawable> T geow$addDrawableOnly(T drawable);

    @Invoker("addSelectableChild")
    <T extends Element & Selectable> T geow$addSelectableOnly(T selectable);
}
