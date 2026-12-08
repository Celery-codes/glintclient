package dev.glintclient.notify;

import dev.glintclient.theme.Theme;
import dev.glintclient.ui.Smooth;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastManager;

/**
 * A small notice from the launcher (a friend's message, a friend request, a friend
 * coming online), shown where the game shows its own toasts. It only tells; answering
 * happens in the launcher.
 *
 * <p>The game's toast manager owns it from the moment it is added, so nothing of Glint's
 * runs between notices: no tick, no draw.
 */
public final class GlintToast implements Toast {
	private static final int WIDTH = 160;
	private static final int HEIGHT = 32;
	private static final long SHOWN_MS = 5000;

	private final String title;
	private final String body;
	private Visibility wanted = Visibility.SHOW;

	public GlintToast(String title, String body) {
		this.title = title;
		this.body = body;
	}

	@Override
	public Visibility getWantedVisibility() {
		return wanted;
	}

	@Override
	public void update(ToastManager manager, long shownMs) {
		if (shownMs >= SHOWN_MS * manager.getNotificationDisplayTimeMultiplier()) {
			wanted = Visibility.HIDE;
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, Font gameFont, long shownMs) {
		Minecraft minecraft = Minecraft.getInstance();
		Font font = Smooth.font(minecraft, Math.max(1, minecraft.getWindow().getGuiScale()));
		// A panel with its corners taken off, and the accent down its left edge.
		graphics.fill(1, 0, WIDTH - 1, HEIGHT, Theme.BORDER);
		graphics.fill(0, 1, WIDTH, HEIGHT - 1, Theme.BORDER);
		graphics.fill(1, 1, WIDTH - 1, HEIGHT - 1, Theme.SURFACE);
		graphics.fill(1, 1, 3, HEIGHT - 1, Theme.ACCENT);
		int room = WIDTH - 16;
		graphics.text(font, fit(font, title, room), 9, 7, Theme.TEXT, false);
		graphics.text(font, fit(font, body, room), 9, 18, Theme.MUTED, false);
	}

	/** `text`, cut short with an ellipsis if it is wider than `room`. */
	private static String fit(Font font, String text, int room) {
		if (font.width(text) <= room) {
			return text;
		}
		String cut = font.plainSubstrByWidth(text, room - font.width("…"));
		return cut.stripTrailing() + "…";
	}

	@Override
	public int width() {
		return WIDTH;
	}

	@Override
	public int height() {
		return HEIGHT;
	}
}
