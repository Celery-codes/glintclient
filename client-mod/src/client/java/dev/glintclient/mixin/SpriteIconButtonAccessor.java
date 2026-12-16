package dev.glintclient.mixin;

import net.minecraft.client.gui.components.ScaledWidgetSprites;
import net.minecraft.client.gui.components.SpriteIconButton;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The picture on one of the game's small square buttons, so Glint's stand-in can show the same one. */
@Mixin(SpriteIconButton.class)
public interface SpriteIconButtonAccessor {
	@Accessor("sprite")
	ScaledWidgetSprites glint$sprite();

	/** Not every button with a picture is a square one: quitting and disconnecting are ordinary buttons that can show one. */
	@Accessor("displayState")
	SpriteIconButton.DisplayState glint$displayState();
}
