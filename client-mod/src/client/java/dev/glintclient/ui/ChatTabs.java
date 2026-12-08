package dev.glintclient.ui;

import dev.glintclient.features.Chat;
import dev.glintclient.theme.Theme;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.ComponentPath;
import net.minecraft.client.gui.navigation.FocusNavigationEvent;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * The chat feature's tab bar: a row of small buttons just above the chat box, added to
 * the game's chat screen each time it is laid out. They are ordinary screen widgets, so
 * the game does the clicking; only their look is Glint's.
 */
public final class ChatTabs {
	private static final int HEIGHT = 12;
	private static final int GAP = 2;
	private static final int PAD = 5;
	private static final String ALL = "All";

	private ChatTabs() {
	}

	/** Called after any screen is laid out. */
	public static void attach(Minecraft minecraft, Screen screen) {
		Chat chat = Chat.get();
		if (!(screen instanceof ChatScreen) || chat == null) {
			return;
		}
		if (!chat.showsTabs()) {
			// Switched off, or the last tab was deleted, while one was chosen: back to everything.
			chat.selectTab(null);
			return;
		}
		// The chat box is the bottom 14 pixels of the screen.
		int top = screen.height - 14 - HEIGHT - 2;
		int left = 2;
		left = add(minecraft, screen, chat, null, left, top);
		List<String> names = chat.tabNames();
		for (int i = 0; i < names.size(); i++) {
			left = add(minecraft, screen, chat, names.get(i), left, top);
		}
	}

	private static int add(Minecraft minecraft, Screen screen, Chat chat, String tab, int left, int top) {
		String label = tab == null ? ALL : tab;
		int width = minecraft.font.width(label) + PAD * 2;
		Screens.getWidgets(screen).add(new Tab(left, top, width, label, tab, chat, screen));
		return left + width + GAP;
	}

	/** One tab. Public so the in-game test can find them among a screen's widgets. */
	public static final class Tab extends Button {
		private final String tab;
		private final Chat chat;

		private Tab(int x, int y, int width, String label, String tab, Chat chat, Screen screen) {
			super(x, y, width, HEIGHT, Component.literal(label), button -> {
			}, DEFAULT_NARRATION);
			this.tab = tab;
			this.chat = chat;
			this.screen = screen;
		}

		private final Screen screen;

		/** The tab's name, or null for All. */
		public String tab() {
			return tab;
		}

		@Override
		public void onPress(InputWithModifiers input) {
			chat.selectTab(tab);
		}

		/** The screen gives the keyboard to whatever takes a click; typing has to stay in the chat box. */
		@Override
		public boolean shouldTakeFocusAfterInteraction() {
			return false;
		}

		/** Never the keyboard's: Tab in the chat box completes names, it doesn't walk the buttons. */
		@Override
		public ComponentPath nextFocusPath(FocusNavigationEvent event) {
			return null;
		}

		private boolean selected() {
			return tab == null ? chat.tab() == null : tab.equals(chat.tab());
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
			boolean selected = selected();
			int x = getX();
			int y = getY();
			graphics.fill(x, y, x + getWidth(), y + getHeight(), selected ? 0xD015171C : isHovered() ? 0xB0262A33 : 0x90000000);
			if (selected) {
				graphics.fill(x, y + getHeight() - 1, x + getWidth(), y + getHeight(), Theme.ACCENT);
			}
			graphics.text(Minecraft.getInstance().font, getMessage().getString(), x + PAD, y + 2,
					selected ? 0xFFFFFFFF : isHovered() ? 0xFFE0E0E0 : 0xFFB0B0B8, false);
		}
	}
}
