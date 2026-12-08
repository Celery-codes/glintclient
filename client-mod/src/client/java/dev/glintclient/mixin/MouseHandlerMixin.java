package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.glintclient.features.Freecam;
import dev.glintclient.features.Zoom;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Freecam: the mouse turns the camera instead of the player, and the scroll wheel
 * changes the fly speed instead of the hotbar slot. Autoclicker: which mouse button was
 * really pressed, apart from the clicks it makes itself. Zoom: the mouse slows down by
 * as much as the view is zoomed, the wheel zooms, and the smooth camera can come on.
 */
@Mixin(MouseHandler.class)
abstract class MouseHandlerMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	@WrapOperation(
			method = "turnPlayer",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
	private void glintclient$turn(LocalPlayer player, double dx, double dy, Operation<Void> original) {
		if (Freecam.flying()) {
			Freecam.get().turn(dx, dy);
		} else {
			Zoom zoom = Zoom.get();
			double scale = zoom == null ? 1.0 : zoom.mouseScale();
			original.call(player, dx * scale, dy * scale);
		}
	}

	/** Zoom's cinematic camera: the game's smooth camera, on for as long as the zoom is. */
	@ModifyExpressionValue(
			method = "turnPlayer",
			at = @At(value = "FIELD", target = "Lnet/minecraft/client/Options;smoothCamera:Z"))
	private boolean glintclient$cinematic(boolean smooth) {
		Zoom zoom = Zoom.get();
		return smooth || zoom != null && zoom.cinematic();
	}

	/** A real press of a mouse button, for the autoclicker's sticky mode to pick a button by. */
	@Inject(method = "onButton", at = @At("HEAD"))
	private void glintclient$button(long handle, net.minecraft.client.input.MouseButtonInfo info, int action, CallbackInfo ci) {
		if (action == 1 && handle == minecraft.getWindow().handle() && minecraft.gui.screen() == null && dev.glintclient.features.AutoClicker.get() != null) {
			dev.glintclient.features.AutoClicker.get().mousePressed(info.button());
		}
	}

	@Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
	private void glintclient$scroll(long handle, double xOffset, double yOffset, CallbackInfo ci) {
		if (Freecam.flying() && handle == minecraft.getWindow().handle() && minecraft.gui.overlay() == null && minecraft.gui.screen() == null) {
			Freecam.get().scroll(minecraft, yOffset);
			ci.cancel();
			return;
		}
		Zoom zoom = Zoom.get();
		if (zoom != null && handle == minecraft.getWindow().handle() && minecraft.gui.overlay() == null && minecraft.gui.screen() == null
				&& zoom.scroll(yOffset)) {
			ci.cancel();
		}
	}
}
