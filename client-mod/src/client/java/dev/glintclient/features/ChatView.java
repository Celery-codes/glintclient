package dev.glintclient.features;

import net.minecraft.client.multiplayer.chat.GuiMessage;

import java.util.List;

/**
 * What Glint asks the game's chat about where its messages are on screen. The chat
 * itself answers ({@code ChatComponentMixin} adds this to it), from the same numbers it
 * draws with.
 */
public interface ChatView {
	/** The message under this point of the screen, in GUI pixels, or null. */
	GuiMessage glintclient$messageAt(double x, double y, int guiHeight);

	/**
	 * Where a message's lines are drawn, in GUI pixels: x, y, width, height into
	 * {@code out}. False if none of it is in view.
	 */
	boolean glintclient$bounds(GuiMessage message, int guiHeight, int[] out);

	/** Every message the chat holds, newest first. */
	List<GuiMessage> glintclient$messages();
}
