package dev.glintclient.mixin;

import net.minecraft.client.gui.components.PlayerSkinWidget;
import net.minecraft.client.model.Model;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Which way the game's player figure faces, so the one on the title screen can watch the pointer. */
@Mixin(PlayerSkinWidget.class)
public interface PlayerSkinWidgetAccessor {
	@Accessor("rotationX")
	void glint$setRotationX(float rotation);

	@Accessor("rotationY")
	void glint$setRotationY(float rotation);

	/** The figure's two models (wide and slim arms), whose head Glint turns by itself. */
	@Accessor("wideModel")
	Model.Simple glint$wideModel();

	@Accessor("slimModel")
	Model.Simple glint$slimModel();
}
