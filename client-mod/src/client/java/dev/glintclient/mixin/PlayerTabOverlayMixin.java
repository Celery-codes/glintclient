package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.glintclient.features.TabList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * The Tab List feature. The game keeps laying the player list out and drawing it; these
 * change what it works from: who is listed, whether there is a header, footer and
 * heads, how wide the ping column is and what goes in it, the four background colors,
 * the text shadow, and the size it is all drawn at while it opens and closes.
 */
@Mixin(PlayerTabOverlay.class)
abstract class PlayerTabOverlayMixin {
	private static final String DRAW = "extractContents";
	private static final String FILL = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;fill(IIIII)V";
	private static final String LINE_TEXT = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;III)V";
	private static final String TEXT = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;III)V";

	@Shadow
	@Final
	private Minecraft minecraft;

	@ModifyReturnValue(method = "getPlayerInfos", at = @At("RETURN"))
	private List<PlayerInfo> glintclient$players(List<PlayerInfo> players) {
		TabList tabList = TabList.get();
		return tabList == null ? players : tabList.players(players, minecraft);
	}

	/** Tab list: its key can switch the list on and off, and the list stays while it closes. */
	@ModifyExpressionValue(
			method = "extractRenderState",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/KeyMapping;isDown()Z"))
	private boolean glintclient$tabListShown(boolean down) {
		TabList tabList = TabList.get();
		return tabList == null ? down : tabList.shown(down);
	}

	@WrapMethod(method = DRAW)
	private void glintclient$animate(GuiGraphicsExtractor graphics, int screenWidth, Scoreboard scoreboard, Objective displayObjective,
			Operation<Void> original) {
		TabList tabList = TabList.get();
		if (tabList == null) {
			original.call(graphics, screenWidth, scoreboard, displayObjective);
		} else {
			tabList.draw(graphics, screenWidth, () -> original.call(graphics, screenWidth, scoreboard, displayObjective));
		}
	}

	/** The game checks for a header once, and only reads it again if there was one. */
	@ModifyExpressionValue(
			method = DRAW,
			at = @At(value = "FIELD", target = "Lnet/minecraft/client/gui/components/PlayerTabOverlay;header:Lnet/minecraft/network/chat/Component;", ordinal = 0))
	private Component glintclient$header(Component header) {
		TabList tabList = TabList.get();
		return tabList != null && tabList.hidesHeader() ? null : header;
	}

	@ModifyExpressionValue(
			method = DRAW,
			at = @At(value = "FIELD", target = "Lnet/minecraft/client/gui/components/PlayerTabOverlay;footer:Lnet/minecraft/network/chat/Component;", ordinal = 0))
	private Component glintclient$footer(Component footer) {
		TabList tabList = TabList.get();
		return tabList != null && tabList.hidesFooter() ? null : footer;
	}

	@ModifyExpressionValue(method = DRAW, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientPacketListener;onlineMode()Z"))
	private boolean glintclient$heads(boolean online) {
		TabList tabList = TabList.get();
		return tabList == null ? online : tabList.heads(online);
	}

	/** The room each row keeps for the ping bars. */
	@ModifyExpressionValue(method = DRAW, at = @At(value = "CONSTANT", args = "intValue=13"))
	private int glintclient$pingWidth(int width) {
		TabList tabList = TabList.get();
		return tabList == null ? width : tabList.pingWidth(width);
	}

	@Inject(method = "extractPingIcon", at = @At("HEAD"), cancellable = true)
	private void glintclient$ping(GuiGraphicsExtractor graphics, int slotWidth, int x, int y, PlayerInfo info, CallbackInfo ci) {
		TabList tabList = TabList.get();
		if (tabList != null && tabList.drawPing(graphics, minecraft.font, slotWidth, x, y, info.getLatency())) {
			ci.cancel();
		}
	}

	// The game fills four things, in this order: behind the header, behind the players,
	// each player's row, behind the footer.

	@ModifyArg(method = DRAW, at = @At(value = "INVOKE", target = FILL, ordinal = 0), index = 4)
	private int glintclient$headerBackground(int color) {
		TabList tabList = TabList.get();
		return tabList == null ? color : tabList.headerBackground(color);
	}

	@ModifyArg(method = DRAW, at = @At(value = "INVOKE", target = FILL, ordinal = 1), index = 4)
	private int glintclient$bodyBackground(int color) {
		TabList tabList = TabList.get();
		return tabList == null ? color : tabList.bodyBackground(color);
	}

	@ModifyArg(method = DRAW, at = @At(value = "INVOKE", target = FILL, ordinal = 2), index = 4)
	private int glintclient$rowBackground(int color) {
		TabList tabList = TabList.get();
		return tabList == null ? color : tabList.rowBackground(color);
	}

	@ModifyArg(method = DRAW, at = @At(value = "INVOKE", target = FILL, ordinal = 3), index = 4)
	private int glintclient$footerBackground(int color) {
		TabList tabList = TabList.get();
		return tabList == null ? color : tabList.footerBackground(color);
	}

	@WrapOperation(method = DRAW, at = @At(value = "INVOKE", target = LINE_TEXT))
	private void glintclient$lineShadow(GuiGraphicsExtractor graphics, Font font, FormattedCharSequence text, int x, int y, int color,
			Operation<Void> original) {
		TabList tabList = TabList.get();
		if (tabList == null || tabList.shadow()) {
			original.call(graphics, font, text, x, y, color);
		} else {
			graphics.text(font, text, x, y, color, false);
		}
	}

	@WrapOperation(method = {DRAW, "extractTablistScore", "extractTablistHearts"}, at = @At(value = "INVOKE", target = TEXT))
	private void glintclient$shadow(GuiGraphicsExtractor graphics, Font font, Component text, int x, int y, int color, Operation<Void> original) {
		TabList tabList = TabList.get();
		if (tabList == null || tabList.shadow()) {
			original.call(graphics, font, text, x, y, color);
		} else {
			graphics.text(font, text, x, y, color, false);
		}
	}
}
