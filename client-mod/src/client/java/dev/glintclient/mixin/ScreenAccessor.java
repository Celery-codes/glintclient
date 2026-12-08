package dev.glintclient.mixin;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

/** Everything a screen draws, for Glint's title screen to draw in its own order. */
@Mixin(Screen.class)
public interface ScreenAccessor {
	@Accessor("renderables")
	List<Renderable> glint$renderables();

	/** The font a screen draws and measures with, so Glint's menu can use its smooth one throughout. */
	@Mutable
	@Accessor("font")
	void glint$setFont(Font font);
}
