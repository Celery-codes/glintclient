package dev.glintclient.ui;

import dev.glintclient.permit.ServerPermissions;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The question asked the first time freecam or the autoclicker is used on a server:
 * allow them here, not now, or never. Escape is "Not now".
 */
public final class PermissionScreen extends Screen {
	private static final int BUTTON_WIDTH = 100;
	private static final int BUTTON_HEIGHT = 20;
	private static final int GAP = 6;

	private final ServerPermissions permissions;
	private final String server;
	private final Runnable allowed;
	private boolean answered;

	public PermissionScreen(ServerPermissions permissions, String server, Runnable allowed) {
		super(Component.literal("Allow freecam and autoclicker?"));
		this.permissions = permissions;
		this.server = server;
		this.allowed = allowed;
	}

	/** The server asked about, for tests. */
	public String server() {
		return server;
	}

	@Override
	protected void init() {
		int total = BUTTON_WIDTH * 3 + GAP * 2;
		int left = (width - total) / 2;
		int top = height / 2 + 14;
		addRenderableWidget(Button.builder(Component.literal("Allow"), button -> answer(0))
				.bounds(left, top, BUTTON_WIDTH, BUTTON_HEIGHT).build());
		addRenderableWidget(Button.builder(Component.literal("Not now"), button -> answer(1))
				.bounds(left + BUTTON_WIDTH + GAP, top, BUTTON_WIDTH, BUTTON_HEIGHT).build());
		addRenderableWidget(Button.builder(Component.literal("Never"), button -> answer(2))
				.bounds(left + (BUTTON_WIDTH + GAP) * 2, top, BUTTON_WIDTH, BUTTON_HEIGHT).build());
	}

	/** 0 Allow, 1 Not now, 2 Never. */
	public void answer(int choice) {
		answered = true;
		switch (choice) {
			case 0 -> permissions.allow(server);
			case 2 -> permissions.never(server);
			default -> permissions.notNow(server);
		}
		minecraft.setScreenAndShow(null);
		if (choice == 0) {
			allowed.run();
		}
	}

	@Override
	public void removed() {
		// Closed some other way (Escape): the same as "Not now".
		if (!answered) {
			permissions.notNow(server);
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		int middle = width / 2;
		int top = height / 2 - 46;
		graphics.centeredText(font, "Allow freecam and autoclicker on " + server + "?", middle, top, 0xFFFFFFFF);
		graphics.centeredText(font, "Many servers forbid these and can ban for them.", middle, top + 16, 0xFFB0B0B8);
		graphics.centeredText(font, "Only allow them where the rules do.", middle, top + 27, 0xFFB0B0B8);
		graphics.centeredText(font, "You can change this later in Glint's Settings.", middle, top + 41, 0xFF80808A);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
