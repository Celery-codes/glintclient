package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.glintclient.features.Chat;
import dev.glintclient.features.ChatTweaks;
import dev.glintclient.features.ChatView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.client.multiplayer.chat.GuiMessageTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.function.Predicate;

/**
 * Glint's two chat features, where they meet the game's chat.
 *
 * <p>Chat tweaks: every message passes through it on the way in, and the chat keeps as
 * many messages as it says.
 *
 * <p>Chat: only the messages of the tab being shown are drawn; the background color;
 * a new message fades in while the rest slide up to
 * make room; a player's head in front of their message; and where each message is on
 * screen, for the copy buttons ({@link ChatView}).
 */
@Mixin(ChatComponent.class)
abstract class ChatComponentMixin implements ChatView {
	@Shadow
	@Final
	private List<GuiMessage> allMessages;

	@Shadow
	@Final
	private List<GuiMessage.Line> trimmedMessages;

	@Shadow
	private int chatScrollbarPos;

	@Shadow
	private int getWidth() {
		throw new AssertionError();
	}

	@Shadow
	private double getScale() {
		throw new AssertionError();
	}

	@Shadow
	private int getLineHeight() {
		throw new AssertionError();
	}

	@Shadow
	public int getLinesPerPage() {
		throw new AssertionError();
	}

	/** The frame being drawn into, only while the chat draws itself. */
	@Unique
	private GuiGraphicsExtractor glintclient$graphics;
	/** Which walk over the lines this is within one draw: 1 the backgrounds, 2 the text. */
	@Unique
	private int glintclient$pass;
	/** True while the lines to draw are being rebuilt, when nothing is new. */
	@Unique
	private boolean glintclient$rebuilding;

	// ------------------------------------------------------- messages in

	@WrapMethod(method = "addMessage")
	private void glintclient$tweak(Component content, MessageSignature signature, GuiMessageSource source, GuiMessageTag tag,
			Operation<Void> original) {
		ChatTweaks tweaks = ChatTweaks.get();
		Chat chat = Chat.get();
		Component shown = content;
		if (tweaks != null && tweaks.isEnabled()) {
			shown = tweaks.incoming(content, this::glintclient$remove);
			if (shown == null) {
				return;
			}
		}
		original.call(shown, signature, source, tag);
		// The game puts the newest message first.
		GuiMessage added = allMessages.isEmpty() ? null : allMessages.getFirst();
		if (tweaks != null && tweaks.isEnabled()) {
			tweaks.added(added);
			if (shown != content) {
				tweaks.remember(added, content.getString(), allMessages);
			}
		}
		if (chat != null && added != null) {
			chat.noteSender(added, content.getString(), allMessages);
		}
	}

	/** Take an earlier message, and the lines it was split into, out of the chat. */
	@Unique
	private boolean glintclient$remove(Object message) {
		if (!allMessages.remove(message)) {
			return false;
		}
		trimmedMessages.removeIf(line -> line.parent() == message);
		return true;
	}

	@ModifyExpressionValue(
			method = {"addMessageToDisplayQueue", "addMessageToQueue"},
			at = @At(value = "CONSTANT", args = "intValue=100"))
	private int glintclient$historyLimit(int usual) {
		ChatTweaks tweaks = ChatTweaks.get();
		return tweaks == null ? usual : tweaks.historyLimit(usual);
	}

	// ---------------------------------------------------------------- tabs

	/** Whether the chat tab being shown has this message. */
	@Unique
	private static boolean glintclient$inTab(GuiMessage message) {
		Chat chat = Chat.get();
		if (chat == null || chat.tab() == null) {
			return true;
		}
		ChatTweaks tweaks = ChatTweaks.get();
		String arrived = tweaks == null ? null : tweaks.arrived(message);
		return chat.shows(arrived != null ? arrived : message.content().getString());
	}

	/** A new message is kept either way, and drawn only if the tab being shown has it. */
	@WrapWithCondition(
			method = "addMessage",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/client/gui/components/ChatComponent;addMessageToDisplayQueue(Lnet/minecraft/client/multiplayer/chat/GuiMessage;)V"))
	private boolean glintclient$newMessageInTab(ChatComponent chat, GuiMessage message) {
		return glintclient$inTab(message);
	}

	/** When the lines to draw are rebuilt (a tab was chosen), the game's own filter and the tab both apply. */
	@WrapOperation(
			method = "refreshTrimmedMessages",
			at = @At(value = "INVOKE", target = "Ljava/util/function/Predicate;test(Ljava/lang/Object;)Z"))
	private boolean glintclient$filterByTab(Predicate<Object> filter, Object message, Operation<Boolean> original) {
		return original.call(filter, message) && glintclient$inTab((GuiMessage) message);
	}

	@Inject(method = "refreshTrimmedMessages", at = @At("HEAD"))
	private void glintclient$rebuildStarts(CallbackInfo ci) {
		glintclient$rebuilding = true;
	}

	@Inject(method = "refreshTrimmedMessages", at = @At("RETURN"))
	private void glintclient$rebuildEnds(CallbackInfo ci) {
		glintclient$rebuilding = false;
	}

	/** A message that has just become lines to draw, and was not there before, is the one to animate. */
	@Inject(method = "addMessageToDisplayQueue", at = @At("RETURN"))
	private void glintclient$shown(GuiMessage message, CallbackInfo ci) {
		Chat chat = Chat.get();
		if (chat != null && !glintclient$rebuilding) {
			chat.messageShown(message, chatScrollbarPos == 0);
		}
	}

	// ------------------------------------------------------------- drawing

	@Unique
	private static int glintclient$indent() {
		Chat chat = Chat.get();
		return chat == null ? 0 : chat.headIndent();
	}

	/** The chat feature's background color, in place of the game's black. */
	@ModifyArg(
			method = "lambda$extractRenderState$1",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/ChatComponent$ChatGraphicsAccess;fill(IIIII)V"),
			index = 4)
	private static int glintclient$background(int color) {
		Chat chat = Chat.get();
		return chat == null ? color : chat.backgroundColor(color);
	}

	/** With heads on, the text starts further right. */
	@ModifyArg(
			method = "lambda$extractRenderState$0",
			at = @At(value = "INVOKE", target = "Lorg/joml/Matrix3x2f;translate(FF)Lorg/joml/Matrix3x2f;"),
			index = 0)
	private static float glintclient$textLeft(float left) {
		return left + glintclient$indent();
	}

	@Inject(
			method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/gui/Font;IIILnet/minecraft/client/gui/components/ChatComponent$DisplayMode;Z)V",
			at = @At(value = "INVOKE", target = "Lorg/joml/Matrix3x2fStack;pushMatrix()Lorg/joml/Matrix3x2fStack;", shift = At.Shift.AFTER, remap = false))
	private void glintclient$drawStarts(GuiGraphicsExtractor graphics, Font font, int a, int b, int c, ChatComponent.DisplayMode mode, boolean flag,
			CallbackInfo ci) {
		glintclient$graphics = graphics;
		glintclient$pass = 0;
		Chat chat = Chat.get();
		if (chat != null && chatScrollbarPos == 0) {
			// The lines start a little low and slide up as the newest message fades in.
			float slide = chat.slide();
			if (slide > 0f) {
				graphics.pose().translate(0f, slide * getLineHeight() * (float) getScale());
			}
		}
	}

	@Inject(
			method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/gui/Font;IIILnet/minecraft/client/gui/components/ChatComponent$DisplayMode;Z)V",
			at = @At("RETURN"))
	private void glintclient$drawEnds(CallbackInfo ci) {
		glintclient$graphics = null;
	}

	@Inject(method = "forEachLine", at = @At("HEAD"))
	private void glintclient$walkStarts(CallbackInfoReturnable<Integer> cir) {
		glintclient$pass++;
	}

	/** Each line as the game walks them: the newest message's fade, and the head in front of a message's first line. */
	@WrapOperation(
			method = "forEachLine",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/client/gui/components/ChatComponent$LineConsumer;accept(Lnet/minecraft/client/multiplayer/chat/GuiMessage$Line;IF)V"))
	private void glintclient$line(@org.spongepowered.asm.mixin.injection.Coerce Object consumer, GuiMessage.Line line, int index, float alpha,
			Operation<Void> original) {
		Chat chat = Chat.get();
		float shown = alpha;
		if (chat != null && glintclient$graphics != null) {
			shown = alpha * chat.fade(line.parent());
			if (glintclient$pass == 1 && chat.headIndent() > 0) {
				// The line's background, carried on to the left under where the head goes.
				int lineHeight = getLineHeight();
				int bottom = Mth.floor((glintclient$graphics.guiHeight() - 40) / (float) getScale());
				int top = bottom - (index + 1) * lineHeight;
				float opacity = Minecraft.getInstance().options.textBackgroundOpacity().get().floatValue();
				glintclient$graphics.fill(-4 - chat.headIndent(), top, -4, top + lineHeight,
						chat.backgroundColor(ARGB.black(shown * opacity)));
			}
			if (glintclient$pass == 2 && shown > 0.02f && chat.headIndent() > 0) {
				// A message's first line is the one whose neighbor above belongs to another message.
				int at = index + chatScrollbarPos + 1;
				boolean first = at >= trimmedMessages.size() || trimmedMessages.get(at).parent() != line.parent();
				PlayerSkin skin = first ? chat.head(line.parent()) : null;
				if (skin != null) {
					int lineHeight = getLineHeight();
					int bottom = Mth.floor((glintclient$graphics.guiHeight() - 40) / (float) getScale());
					int top = bottom - (index + 1) * lineHeight + (lineHeight - 8) / 2;
					PlayerFaceExtractor.extractRenderState(glintclient$graphics, skin, -chat.headIndent(), top, 8,
							(int) (shown * 255f) << 24 | 0xFFFFFF);
				}
			}
		}
		original.call(consumer, line, index, shown);
	}

	// ------------------------------------------------- where messages are

	@Override
	public GuiMessage glintclient$messageAt(double x, double y, int guiHeight) {
		double scale = getScale();
		int lineHeight = getLineHeight();
		double across = x / scale;
		double down = y / scale;
		int bottom = Mth.floor((guiHeight - 40) / (float) scale);
		if (across < 0 || across > Mth.ceil(getWidth() / (float) scale) + 12 + glintclient$indent() || down >= bottom) {
			return null;
		}
		int index = (int) ((bottom - down) / lineHeight);
		int visible = Math.min(trimmedMessages.size() - chatScrollbarPos, getLinesPerPage());
		return index >= 0 && index < visible ? trimmedMessages.get(index + chatScrollbarPos).parent() : null;
	}

	@Override
	public boolean glintclient$bounds(GuiMessage message, int guiHeight, int[] out) {
		double scale = getScale();
		int lineHeight = getLineHeight();
		int bottom = Mth.floor((guiHeight - 40) / (float) scale);
		int visible = Math.min(trimmedMessages.size() - chatScrollbarPos, getLinesPerPage());
		int lowest = -1;
		int highest = -1;
		for (int i = 0; i < visible; i++) {
			if (trimmedMessages.get(i + chatScrollbarPos).parent() == message) {
				if (lowest < 0) {
					lowest = i;
				}
				highest = i;
			}
		}
		if (lowest < 0) {
			return false;
		}
		out[0] = 0;
		out[1] = Mth.floor((bottom - (highest + 1) * lineHeight) * scale);
		out[2] = Mth.ceil((Mth.ceil(getWidth() / (float) scale) + 12 + glintclient$indent()) * scale);
		out[3] = Mth.ceil((highest - lowest + 1) * lineHeight * scale);
		return true;
	}

	@Override
	public List<GuiMessage> glintclient$messages() {
		return allMessages;
	}
}
