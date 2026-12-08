package dev.glintclient.ui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.cosmetics.CapeService.Account;
import dev.glintclient.cosmetics.CapeService.Cape;
import dev.glintclient.cosmetics.CapeService.Owned;
import dev.glintclient.cosmetics.GlintCapes;
import dev.glintclient.theme.Theme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

/**
 * The menu's Capes section: what the player wears, which stays put at the top; the
 * capes to choose from; and how capes move. Everything here is also in
 * the launcher's Cosmetics page, and a change in either shows in the other: the cape
 * worn goes through the cape service, the rest through a file the two share.
 */
final class CapesPage {
	private CapesPage() {
	}

	static Page build(MenuScreen menu, Font font) {
		GlintCapes capes = GlintCapes.get();
		Page page = new Page();
		page.header = new Status(capes);
		if (!capes.isEnabled()) {
			page.items.add(new Parts.Note("Glint capes are turned off, so no Glint cape is drawn on anyone."));
			Parts.Buttons on = new Parts.Buttons(font).add("Turn Glint capes on", true, () -> {
				capes.enabled.set(true);
				menu.refreshPage();
			});
			on.key = "enable";
			page.items.add(on);
		}

		Account account = capes.account();
		page.items.add(new Parts.GroupLabel("Glint capes"));
		page.items.add(new Tile(capes, null, null, null, "No cape", "Wear nothing"));
		for (Cape cape : capes.catalogCapes()) {
			page.items.add(new Tile(capes, cape.id(), null, cape, cape.name(), cape.frames() > 1 ? "Animated" : "Glint cape"));
		}
		page.items.add(new Parts.GroupLabel("Your capes"));
		if (account == null) {
			page.items.add(new Parts.Note("Looking up the capes you added in the Glint launcher..."));
		} else if (account.capes().isEmpty()) {
			page.items.add(new Parts.Note("Capes you add on the Glint launcher's Cosmetics page are listed here."));
		} else {
			for (Owned owned : account.capes()) {
				page.items.add(new Tile(capes, "custom", owned.id(), owned.cape(), owned.name(),
						owned.cape().frames() > 1 ? "Animated" : "Your cape"));
			}
			Parts.Note manage = new Parts.Note("Add, rename and delete your capes on the Glint launcher's Cosmetics page.");
			page.items.add(manage);
		}

		page.items.add(new Parts.GroupLabel("Wavy capes"));
		for (String id : new String[] {"wavy", "flow", "wind", "wave", "wavy-distance"}) {
			page.items.add(Rows.forSetting(menu, capes.settingById(id)));
		}
		Parts.Buttons reset = new Parts.Buttons(font).add("Reset to defaults", false, capes::resetLook);
		reset.key = "reset";
		page.items.add(reset);

		page.items.add(new Parts.GroupLabel("Other players"));
		page.items.add(Rows.forSetting(menu, capes.settingById("others")));
		return page;
	}

	/**
	 * What the player is wearing, and anything they should know about their last change:
	 * that it is being saved, or why the cape service refused it.
	 */
	static final class Status extends Widget {
		private static final int PAD = 8;
		private final GlintCapes capes;
		private String wrappedNote;
		private int wrappedWidth = -1;
		private String wrappedWearing = "";
		private List<String> wearingLines = List.of();
		private List<FormattedCharSequence> lines = List.of();

		Status(GlintCapes capes) {
			this.capes = capes;
			this.h = 34;
			this.key = "status";
		}

		/** The line under the title's message: a problem, or that a change is on its way. */
		private String note() {
			String problem = capes.accountNote();
			return problem != null ? problem : capes.accountBusy() ? "Saving..." : null;
		}

		@Override
		void update(Canvas c) {
			String note = note();
			String wearing = wearing();
			if (w > 0 && (wrappedWidth != w || !java.util.Objects.equals(note, wrappedNote) || !wearing.equals(wrappedWearing))) {
				wrappedWidth = w;
				wrappedNote = note;
				wrappedWearing = wearing;
				wearingLines = Canvas.wrap(c.font, wearing, w - PAD * 2 - 18);
				lines = note == null ? List.of() : c.font.split(Component.literal(note), w - PAD * 2);
				h = 34 + extraWearing() + (lines.isEmpty() ? 0 : lines.size() * 10 + 2);
			}
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			// While this is on screen the player's record is kept fresh: the launcher may change it.
			capes.watchAccount();
			c.round(x, y, w, h, 2, Theme.SURFACE);
			c.icon(Icon.CAPE, x + PAD, y + 7, Theme.ACCENT);
			c.text("Capes", x + PAD + 18, y + 7, Theme.TEXT);
			Account account = capes.account();
			for (int i = 0; i < wearingLines.size(); i++) {
				c.text(wearingLines.get(i), x + PAD + 18, y + 19 + i * 10, Theme.MUTED);
			}
			int color = capes.accountNote() != null ? Theme.DANGER : Theme.FAINT;
			for (int i = 0; i < lines.size(); i++) {
				c.text(lines.get(i), x + PAD, y + 33 + extraWearing() + i * 10, color);
			}
		}

		/** Height the wearing line takes beyond its usual one line. */
		private int extraWearing() {
			return (Math.max(1, wearingLines.size()) - 1) * 10;
		}

		/** What the player wears, in words. */
		private String wearing() {
			Account account = capes.account();
			if (account == null) {
				return "Checking what you wear...";
			} else if (account.cape() == null) {
				return "You aren't wearing a Glint cape";
			} else if (account.worn() != null) {
				return "Wearing " + account.worn().name();
			}
			return "Wearing " + nameOf(account.cape());
		}

		private String nameOf(String capeId) {
			for (Cape cape : capes.catalogCapes()) {
				if (cape.id().equals(capeId)) {
					return cape.name();
				}
			}
			return "a Glint cape";
		}
	}

	/** One cape to wear: its outer face, its name, and a mark when it is the one worn. */
	static final class Tile extends Widget {
		private final GlintCapes capes;
		/** A catalog id, "custom" with {@link #customId}, or null for no cape. */
		private final String cape;
		private final String customId;
		/** Where the picture comes from; null for "No cape". */
		private final Cape texture;
		private final String name;
		private final String kind;
		private float worn;
		private int wrappedWidth = -1;
		private List<String> nameLines = List.of();
		private List<String> kindLines = List.of();

		Tile(GlintCapes capes, String cape, String customId, Cape texture, String name, String kind) {
			this.capes = capes;
			this.cape = cape;
			this.customId = customId;
			this.texture = texture;
			this.name = name;
			this.kind = kind;
			this.h = 36;
			this.key = cape == null ? "cape:none" : customId == null ? "cape:" + cape : "cape:custom:" + customId;
		}

		@Override
		boolean cell() {
			return true;
		}

		@Override
		boolean focusable() {
			return true;
		}

		@Override
		void update(Canvas c) {
			if (w > 0 && wrappedWidth != w) {
				wrappedWidth = w;
				// Room is kept for the "Worn" mark either way, so wearing a cape doesn't rewrap its name.
				int textW = w - 31 - 8 - 30;
				nameLines = Canvas.wrap(c.font, name, textW);
				kindLines = Canvas.wrap(c.font, kind, textW);
				h = Math.max(36, 8 + (nameLines.size() + kindLines.size()) * 10 + 1 + 8);
			}
		}

		boolean isWorn() {
			Account account = capes.account();
			if (account == null) {
				return false;
			}
			return cape == null ? account.cape() == null
					: cape.equals(account.cape()) && (customId == null || customId.equals(account.customId()));
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			float lift = hover(c, hovered);
			worn = c.approach(worn, isWorn() ? 1f : 0f, 18f);
			c.round(x, y, w, h, 2, Canvas.mix(Canvas.mix(Theme.SURFACE, Theme.RAISED, lift * 0.7f), Theme.withAlpha(Theme.ACCENT, 0x30), worn * 0.5f));
			c.outline(x, y, w, h, 2, Canvas.mix(Canvas.mix(Theme.BORDER, Theme.FAINT, lift), Theme.ACCENT, worn));

			// The cape's outer face: the 10x16 block one pixel in from the texture's corner.
			int faceX = x + 8;
			int faceY = y + 6;
			Identifier image = texture == null ? null : capes.thumbnail(texture);
			if (image != null) {
				c.imageRegion(image, faceX, faceY, 15, 24, 1, 1, 10, 16, 64, 32);
			} else {
				c.round(faceX, faceY, 15, 24, 1, Theme.BG);
				c.outline(faceX, faceY, 15, 24, 1, Theme.BORDER);
			}
			int textX = faceX + 23;
			int lineY = y + 8;
			for (String line : nameLines) {
				c.text(line, textX, lineY, Theme.TEXT);
				lineY += 10;
			}
			lineY += 1;
			for (String line : kindLines) {
				c.text(line, textX, lineY, Theme.FAINT);
				lineY += 10;
			}
			if (worn > 0.5f) {
				c.textRight("Worn", x + w - 8, y + 8, Theme.ACCENT);
			}
			if (focused) {
				c.focusRing(x, y, w, h, 2);
			}
		}

		private void wear() {
			capes.choose(Minecraft.getInstance(), cape, customId);
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			if (button != InputConstants.MOUSE_BUTTON_LEFT) {
				return false;
			}
			wear();
			UiSounds.next(UiSounds.Effect.SELECT);
			return true;
		}

		@Override
		boolean keyDown(KeyEvent event) {
			if (event.isSelection()) {
				wear();
				return true;
			}
			return false;
		}
	}
}
