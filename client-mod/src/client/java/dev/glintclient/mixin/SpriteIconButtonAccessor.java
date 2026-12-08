package dev.glintclient.mixin;

import net.minecraft.client.gui.components.SpriteIconButton;
import net.minecraft.client.gui.components.WidgetSprites;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The picture on one of the game's small square buttons, so Glint's stand-in can show the same one. */
@Mixin(SpriteIconButton.class)
public interface SpriteIconButtonAccessor {
	@Accessor("sprite")
	WidgetSprites glint$sprite();

	@Accessor("spriteWidth")
	int glint$spriteWidth();

	@Accessor("spriteHeight")
	int glint$spriteHeight();
}
