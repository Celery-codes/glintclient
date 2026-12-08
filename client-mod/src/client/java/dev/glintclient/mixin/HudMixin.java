package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import dev.glintclient.features.ChatTweaks;
import dev.glintclient.features.Crosshair;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.CameraType;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Glint's crosshair, drawn where the game draws its own, and the chat kept on leaving. The checks the game makes
 * first (spectators, the debug crosshair) and the attack indicator are left as they are.
 */
@Mixin(Hud.class)
abstract class HudMixin {
	/**
	 * Chat tweaks: leaving a world or server doesn't empty the chat. The game empties it
	 * here, along with what was typed; with the setting on both are left as they are.
	 */
	@WrapWithCondition(
			method = "onDisconnected",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/ChatComponent;clearMessages(Z)V"))
	private boolean glintclient$keepChat(ChatComponent chat, boolean clearTyped) {
		ChatTweaks tweaks = ChatTweaks.get();
		return tweaks == null || !tweaks.keepsChat();
	}

	/** Potion status: the game's own effect icons in the corner are left out while Glint shows the effects. */
	@Inject(method = "extractEffects", at = @At("HEAD"), cancellable = true)
	private void glintclient$hideEffects(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
		dev.glintclient.features.PotionHud potions = dev.glintclient.features.PotionHud.get();
		if (potions != null && potions.hidesVanillaHud()) {
			ci.cancel();
		}
	}

	/** Zoom: the spyglass's overlay, drawn as if the player were looking through one. */
	@com.llamalad7.mixinextras.injector.ModifyExpressionValue(
			method = "extractCameraOverlays",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;isScoping()Z"))
	private boolean glintclient$spyglass(boolean scoping) {
		dev.glintclient.features.Zoom zoom = dev.glintclient.features.Zoom.get();
		return scoping || zoom != null && zoom.spyglass();
	}

	/** Tab list: its key can switch the list on and off, and the list stays while it closes. */
	@com.llamalad7.mixinextras.injector.ModifyExpressionValue(
			method = "extractTabList",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/KeyMapping;isDown()Z"))
	private boolean glintclient$tabListShown(boolean down) {
		dev.glintclient.features.TabList tabList = dev.glintclient.features.TabList.get();
		return tabList == null ? down : tabList.shown(down);
	}

	/**
	 * A hotbar slot's item: a filled map can be drawn as its picture, as in an inventory's
	 * slots, and like them it can go without its enchant glint.
	 */
	@WrapOperation(
			method = "extractSlot",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;item(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;III)V"))
	private void glintclient$mapOnHotbar(GuiGraphicsExtractor graphics, net.minecraft.world.entity.LivingEntity owner, net.minecraft.world.item.ItemStack stack,
			int x, int y, int seed, Operation<Void> original) {
		dev.glintclient.features.MapPreviews previews = dev.glintclient.features.MapPreviews.get();
		if (previews == null || !previews.drawSlot(graphics, stack, x, y, true)) {
			boolean before = dev.glintclient.features.EnchantGlint.inventory(true);
			try {
				original.call(graphics, owner, stack, x, y, seed);
			} finally {
				dev.glintclient.features.EnchantGlint.inventory(before);
			}
		}
	}

	@Inject(method = "extractCrosshair", at = @At("HEAD"), cancellable = true)
	private void glintclient$hideCrosshair(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
		Crosshair crosshair = Crosshair.get();
		if (crosshair != null && crosshair.hidden(Minecraft.getInstance())) {
			ci.cancel();
		}
	}

	@WrapOperation(
			method = "extractCrosshair",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/CameraType;isFirstPerson()Z"))
	private boolean glintclient$inThirdPerson(CameraType camera, Operation<Boolean> original) {
		Crosshair crosshair = Crosshair.get();
		return original.call(camera) || crosshair != null && crosshair.showsInThirdPerson();
	}

	@WrapOperation(
			method = "extractCrosshair",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIII)V",
					ordinal = 0))
	private void glintclient$drawCrosshair(GuiGraphicsExtractor graphics, RenderPipeline pipeline, Identifier sprite,
			int x, int y, int width, int height, Operation<Void> original) {
		Crosshair crosshair = Crosshair.get();
		if (crosshair == null || !crosshair.draw(graphics, x, y)) {
			original.call(graphics, pipeline, sprite, x, y, width, height);
		}
	}
}
