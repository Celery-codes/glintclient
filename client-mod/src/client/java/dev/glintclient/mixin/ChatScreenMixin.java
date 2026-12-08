package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.glintclient.features.Chat;
import dev.glintclient.ui.ChatOverlay;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The chat feature: the copy buttons and the opening slide are drawn with the chat screen
 * and get its clicks first ({@link ChatOverlay}); and what is typed is sent with its shortcuts and aliases replaced and the
 * tab's prefix in front. Done where the game sends, after it has put the message as
 * typed into the input history. A message can change from chat to a command on the way
 * (a prefix such as /tc), so both ways out decide again which one it is.
 */
@Mixin(ChatScreen.class)
abstract class ChatScreenMixin {
	/** When this screen first drew, for the slide as it opens. */
	@Unique
	private long glintclient$openedAt;

	@Inject(method = "extractRenderState", at = @At("HEAD"))
	private void glintclient$beforeDraw(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
		if (glintclient$openedAt == 0L) {
			glintclient$openedAt = System.nanoTime();
		}
		ChatOverlay.before(graphics, glintclient$openedAt);
	}

	@Inject(method = "extractRenderState", at = @At("RETURN"))
	private void glintclient$afterDraw(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
		ChatOverlay.after(graphics, mouseX, mouseY);
	}

	/** The copy buttons, right-click copy and Ctrl+click marking come before the game's own handling of a click. */
	@Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
	private void glintclient$click(MouseButtonEvent event, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
		if (ChatOverlay.click(event)) {
			cir.setReturnValue(true);
		}
	}

	@WrapOperation(
			method = "handleChatInput",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientPacketListener;sendChat(Ljava/lang/String;)V"))
	private void glintclient$chat(ClientPacketListener connection, String message, Operation<Void> original) {
		Chat chat = Chat.get();
		String out = chat == null ? message : chat.outgoing(message);
		if (out.startsWith("/") && !out.equals(message)) {
			connection.sendCommand(out.substring(1));
		} else {
			original.call(connection, out);
		}
	}

	@WrapOperation(
			method = "handleChatInput",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientPacketListener;sendCommand(Ljava/lang/String;)V"))
	private void glintclient$command(ClientPacketListener connection, String command, Operation<Void> original) {
		Chat chat = Chat.get();
		String out = chat == null ? "/" + command : chat.outgoing("/" + command);
		original.call(connection, out.startsWith("/") ? out.substring(1) : out);
	}
}
