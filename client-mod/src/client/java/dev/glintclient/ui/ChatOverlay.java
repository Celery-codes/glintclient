package dev.glintclient.ui;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import dev.glintclient.GlintClient;
import dev.glintclient.features.Chat;
import dev.glintclient.features.ChatView;
import dev.glintclient.features.ImageClipboard;
import dev.glintclient.theme.Theme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;

import java.io.File;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * What the chat feature adds on top of the game's chat screen: copying. Pointing at a
 * message shows two small buttons at its right end, copy its text and copy it as a
 * picture; right-click copies the text; Ctrl+click marks messages so the buttons take
 * all the marked ones together. Also the short slide as the chat opens.
 *
 * <p>The picture is the messages as they are on screen. The buttons and marks are left
 * out for one frame, and the frame after that the part of the window holding the
 * messages is read back and put on the clipboard.
 */
public final class ChatOverlay {
	private static final int BUTTON = 9;
	private static final int MARK = 0x38F2C14E;
	private static final float OPEN_SECONDS = 0.14f;
	private static final int OPEN_DISTANCE = 10;
	private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss");

	private static final Set<GuiMessage> marked = Collections.newSetFromMap(new IdentityHashMap<>());
	private static final int[] bounds = new int[4];
	private static final int[] capture = new int[4];
	/** Frames until the window is read back; 0 when no picture is being taken. */
	private static int captureIn;
	private static GuiMessage hovered;
	private static int copyX;
	private static int imageX;
	private static int buttonY;
	private static boolean pushed;
	private static int pictures;

	private ChatOverlay() {
	}

	private static Chat chat() {
		Chat chat = Chat.get();
		return chat != null && chat.isEnabled() ? chat : null;
	}

	private static ChatView view(Minecraft minecraft) {
		return (ChatView) minecraft.gui.hud.getChat();
	}

	/** How many pictures have been handed to the clipboard or saved, for tests. */
	public static int pictures() {
		return pictures;
	}

	// ------------------------------------------------------------- drawing

	/** Before the chat screen draws anything. */
	public static void before(GuiGraphicsExtractor graphics, long openedAtNanos) {
		Minecraft minecraft = Minecraft.getInstance();
		if (captureIn > 0 && --captureIn == 0) {
			grab(minecraft);
		}
		Chat chat = chat();
		pushed = false;
		if (chat != null && chat.smoothOpening()) {
			float t = (System.nanoTime() - openedAtNanos) / 1e9f / OPEN_SECONDS;
			if (t < 1f) {
				float left = (1f - t) * (1f - t);
				graphics.pose().pushMatrix();
				graphics.pose().translate(0f, left * OPEN_DISTANCE);
				pushed = true;
			}
		}
	}

	/** After the chat screen has drawn itself. */
	public static void after(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		if (pushed) {
			graphics.pose().popMatrix();
			pushed = false;
		}
		hovered = null;
		Chat chat = chat();
		if (chat == null || !chat.copying() || captureIn > 0) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		ChatView view = view(minecraft);
		int guiHeight = graphics.guiHeight();
		if (!marked.isEmpty()) {
			// A marked message that has left the chat is forgotten.
			marked.removeIf(message -> !contains(view.glintclient$messages(), message));
			for (GuiMessage message : marked) {
				if (view.glintclient$bounds(message, guiHeight, bounds)) {
					graphics.fill(bounds[0], bounds[1], bounds[0] + bounds[2], bounds[1] + bounds[3], MARK);
				}
			}
		}
		GuiMessage under = view.glintclient$messageAt(mouseX, mouseY, guiHeight);
		if (under == null || !view.glintclient$bounds(under, guiHeight, bounds)) {
			return;
		}
		hovered = under;
		imageX = bounds[0] + bounds[2] - BUTTON - 1;
		copyX = imageX - BUTTON - 1;
		buttonY = bounds[1] + Math.max(0, (Math.min(bounds[3], 9) - BUTTON) / 2);
		boolean overCopy = inside(mouseX, mouseY, copyX);
		boolean overImage = inside(mouseX, mouseY, imageX);
		button(graphics, copyX, overCopy);
		// Two sheets, one behind the other.
		graphics.fill(copyX + 2, buttonY + 2, copyX + 6, buttonY + 6, 0xFF9C9CAA);
		graphics.fill(copyX + 3, buttonY + 3, copyX + 7, buttonY + 7, 0xFFFFFFFF);
		button(graphics, imageX, overImage);
		// A frame with a dot in it.
		graphics.fill(imageX + 2, buttonY + 2, imageX + 7, buttonY + 7, 0xFFFFFFFF);
		graphics.fill(imageX + 3, buttonY + 3, imageX + 6, buttonY + 6, 0xFF15171C);
		graphics.fill(imageX + 4, buttonY + 4, imageX + 5, buttonY + 5, Theme.ACCENT);
		if (overCopy || overImage) {
			String many = marked.isEmpty() ? "" : " (" + marked.size() + ")";
			String label = (overCopy ? "Copy text" : "Copy as picture") + many;
			int width = minecraft.font.width(label) + 6;
			int left = Math.max(2, imageX + BUTTON - width);
			graphics.fill(left, buttonY - 12, left + width, buttonY - 1, 0xE015171C);
			graphics.text(minecraft.font, label, left + 3, buttonY - 10, 0xFFFFFFFF, false);
		}
	}

	private static void button(GuiGraphicsExtractor graphics, int left, boolean over) {
		graphics.fill(left, buttonY, left + BUTTON, buttonY + BUTTON, over ? 0xFF3A3F4B : 0xD015171C);
	}

	private static boolean inside(double mouseX, double mouseY, int left) {
		return mouseX >= left && mouseX < left + BUTTON && mouseY >= buttonY && mouseY < buttonY + BUTTON;
	}

	private static boolean contains(List<GuiMessage> messages, GuiMessage wanted) {
		for (int i = 0; i < messages.size(); i++) {
			if (messages.get(i) == wanted) {
				return true;
			}
		}
		return false;
	}

	// ------------------------------------------------------------ clicking

	/** A click on the chat screen. True if it was for the overlay and is used up. */
	public static boolean click(MouseButtonEvent event) {
		Chat chat = chat();
		if (chat == null || !chat.copying()) {
			return false;
		}
		Minecraft minecraft = Minecraft.getInstance();
		ChatView view = view(minecraft);
		int guiHeight = minecraft.getWindow().getGuiScaledHeight();
		GuiMessage under = view.glintclient$messageAt(event.x(), event.y(), guiHeight);
		if (under == null) {
			return false;
		}
		if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
			copyText(minecraft, chat, view, under);
			return true;
		}
		if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
			return false;
		}
		if (under == hovered && inside(event.x(), event.y(), copyX)) {
			copyText(minecraft, chat, view, under);
			return true;
		}
		if (under == hovered && inside(event.x(), event.y(), imageX)) {
			copyPicture(minecraft, view, under, guiHeight);
			return true;
		}
		if (event.hasControlDown()) {
			if (!marked.remove(under)) {
				marked.add(under);
			}
			return true;
		}
		return false;
	}

	/** The marked messages, oldest first; or just this one if none are marked. */
	private static List<GuiMessage> targets(ChatView view, GuiMessage under) {
		List<GuiMessage> targets = new ArrayList<>();
		if (marked.isEmpty()) {
			targets.add(under);
			return targets;
		}
		List<GuiMessage> all = view.glintclient$messages();
		for (int i = all.size() - 1; i >= 0; i--) {
			if (marked.contains(all.get(i))) {
				targets.add(all.get(i));
			}
		}
		return targets;
	}

	private static void copyText(Minecraft minecraft, Chat chat, ChatView view, GuiMessage under) {
		List<GuiMessage> targets = targets(view, under);
		StringBuilder text = new StringBuilder();
		for (GuiMessage message : targets) {
			if (text.length() > 0) {
				text.append('\n');
			}
			text.append(chat.copyText(message.content().getString()));
		}
		minecraft.keyboardHandler.setClipboard(text.toString());
		marked.clear();
		say(minecraft, targets.size() == 1 ? "Copied" : "Copied " + targets.size() + " messages");
	}

	private static void copyPicture(Minecraft minecraft, ChatView view, GuiMessage under, int guiHeight) {
		int left = Integer.MAX_VALUE;
		int top = Integer.MAX_VALUE;
		int right = Integer.MIN_VALUE;
		int bottom = Integer.MIN_VALUE;
		for (GuiMessage message : targets(view, under)) {
			if (view.glintclient$bounds(message, guiHeight, bounds)) {
				left = Math.min(left, bounds[0]);
				top = Math.min(top, bounds[1]);
				right = Math.max(right, bounds[0] + bounds[2]);
				bottom = Math.max(bottom, bounds[1] + bounds[3]);
			}
		}
		marked.clear();
		if (right <= left || bottom <= top) {
			return;
		}
		capture[0] = left;
		capture[1] = top;
		capture[2] = right - left;
		capture[3] = bottom - top;
		// One frame drawn without the buttons, then the read.
		captureIn = 2;
	}

	private static void grab(Minecraft minecraft) {
		int scale = minecraft.getWindow().getGuiScale();
		Screenshot.takeScreenshot(minecraft.gameRenderer.mainRenderTarget(), whole -> {
			try (whole) {
				int x = Math.clamp(capture[0] * scale, 0, whole.getWidth() - 1);
				int y = Math.clamp(capture[1] * scale, 0, whole.getHeight() - 1);
				int width = Math.min(capture[2] * scale, whole.getWidth() - x);
				int height = Math.min(capture[3] * scale, whole.getHeight() - y);
				try (NativeImage part = new NativeImage(width, height, false)) {
					whole.copyRect(part, x, y, 0, 0, width, height, false, false);
					deliver(minecraft, part);
				}
			} catch (RuntimeException e) {
				GlintClient.LOG.warn("Couldn't take the chat picture", e);
			}
		});
	}

	private static void deliver(Minecraft minecraft, NativeImage picture) {
		pictures++;
		if (ImageClipboard.copy(picture.getPixels(), picture.getWidth(), picture.getHeight())) {
			minecraft.execute(() -> say(minecraft, "Copied as a picture"));
			return;
		}
		// No picture clipboard here: a file in the screenshots folder, with a line in chat to open it.
		File folder = new File(minecraft.gameDirectory, Screenshot.SCREENSHOT_DIR);
		File file = new File(folder, "chat_" + FILE_TIME.format(LocalDateTime.now()) + ".png");
		try {
			folder.mkdirs();
			picture.writeToFile(file);
		} catch (IOException e) {
			GlintClient.LOG.warn("Couldn't save the chat picture", e);
			return;
		}
		minecraft.execute(() -> minecraft.gui.hud.getChat().addClientSystemMessage(Component.literal("Chat picture saved: ")
				.append(Component.literal(file.getName()).withStyle(style -> style.withUnderlined(true).withClickEvent(new ClickEvent.OpenFile(file))))));
	}

	private static void say(Minecraft minecraft, String text) {
		minecraft.gui.hud.setOverlayMessage(Component.literal(text), false);
	}
}
