package dev.glintclient.ui.title;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.cosmetics.CapeService;
import dev.glintclient.cosmetics.GlintCapes;
import dev.glintclient.cosmetics.SkinApi;
import dev.glintclient.cosmetics.Skins;
import dev.glintclient.theme.Theme;
import dev.glintclient.ui.Canvas;
import dev.glintclient.ui.Icon;
import dev.glintclient.ui.MenuScreen;
import dev.glintclient.ui.Smooth;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerSkinWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * The player's look, from the title screen (click the figure, or the account button):
 * the skin to wear, from the skins saved in the Glint launcher, and the cape, Glint's
 * or Minecraft's. One click puts either on.
 */
public final class CosmeticsScreen extends Screen {
	public enum Tab {
		SKINS, CAPES
	}

	private static final int TILE_HEIGHT = 44;
	private static final int GAP = 6;
	/** Which tab was open last; kept while the game runs. */
	private static Tab remembered = Tab.SKINS;

	/** One row of the list: a heading, a line of words, or a thing to wear. */
	private static final class Entry {
		String key;
		String title;
		String kind;
		/** Null for a tile; otherwise a heading (true) or a note (false). */
		Boolean heading;
		BooleanSupplier worn;
		Runnable action;
		/** What the tile shows: a skin (64x64), a cape (its 64x32 layout), or nothing. */
		Identifier skin;
		boolean slim;
		java.util.function.Supplier<Identifier> cape;
		boolean drawn;
		int x;
		int y;
		int w;
		int h;
		List<String> lines = List.of();
	}

	private final Screen parent;
	private Tab tab = remembered;
	private final List<Entry> entries = new ArrayList<>();
	private final Map<String, float[]> motion = new HashMap<>();
	private int built = -1;
	private float scroll;
	private float scrollTarget;
	private int contentHeight;
	private String dropNote;
	private boolean dropProblem;

	// The panel, laid out in init().
	private int px;
	private int py;
	private int pw;
	private int ph;
	private int listX;
	private int listY;
	private int listW;
	private int listH;
	private int figureWidth;

	public CosmeticsScreen(Screen parent) {
		super(Component.literal("Cosmetics"));
		this.parent = parent;
	}

	public Tab tab() {
		return tab;
	}

	/** Where a tile is (x, y, width, height), by its key; null if it isn't in the list or is scrolled out of view. For tests. */
	public int[] locate(String key) {
		for (Entry entry : entries) {
			if (key.equals(entry.key) && entry.drawn && entry.y >= listY && entry.y + entry.h <= listY + listH) {
				return new int[] {entry.x, entry.y, entry.w, entry.h};
			}
		}
		return null;
	}

	/** The keys of everything that can be worn on this tab, in order. For tests. */
	public List<String> keys() {
		List<String> keys = new ArrayList<>();
		for (Entry entry : entries) {
			if (entry.heading == null) {
				keys.add(entry.key);
			}
		}
		return keys;
	}

	// ----------------------------------------------------------------- layout

	@Override
	protected void init() {
		pw = Math.min(width - 24, 440);
		ph = Math.min(height - 16, 250);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		figureWidth = Math.max(70, Math.min(116, pw * 3 / 11));
		int figureHeight = ph - 34 - 62;
		try {
			PlayerSkinWidget figure = new PlayerSkinWidget(figureWidth, figureHeight, minecraft.getEntityModels(), Skins.mine());
			figure.setX(px + 12);
			figure.setY(py + 34);
			addRenderableWidget(figure);
		} catch (IllegalArgumentException notLoaded) {
			// Opened before the game has its player model (possible with a mod that removes
			// the loading screen): the screen works without the figure.
		}

		listX = px + 12 + figureWidth + 12;
		listY = py + 36;
		listW = px + pw - 12 - listX - 6;
		listH = py + ph - 34 - listY;

		// The tabs, top right; the open one is filled.
		int right = px + pw - 12;
		right = tabButton(right, Tab.CAPES, "Capes", Icon.CAPE);
		tabButton(right, Tab.SKINS, "Skins", Icon.USER);

		int bottom = py + ph - 26;
		right = px + pw - 12;
		right = button(right, bottom, "done", "Done", TitleButton.Style.PRIMARY, this::onClose);
		if (tab == Tab.CAPES) {
			button(right, bottom, "cape-settings", "Cape settings", TitleButton.Style.PLAIN, () -> minecraft.setScreenAndShow(MenuScreen.capes(this)));
		} else {
			button(right, bottom, "folder", "Open folder", TitleButton.Style.PLAIN, this::openFolder);
		}
		built = -1;
		Skins.lookUpProfile();
	}

	private int tabButton(int right, Tab which, String label, Icon icon) {
		int w = Smooth.font(minecraft).width(label) + 40;
		TitleButton button = new TitleButton("tab-" + which.name().toLowerCase(java.util.Locale.ROOT), Component.literal(label),
				tab == which ? TitleButton.Style.PRIMARY : TitleButton.Style.PLAIN, icon, null, pressed -> show(which));
		button.setX(right - w);
		button.setY(py + 10);
		button.setSize(w, 18);
		addRenderableWidget(button);
		return right - w - 4;
	}

	private int button(int right, int y, String key, String label, TitleButton.Style style, Runnable action) {
		int w = Smooth.font(minecraft).width(label) + 22;
		TitleButton button = new TitleButton(key, Component.literal(label), style, null, null, pressed -> action.run());
		button.setX(right - w);
		button.setY(y);
		button.setSize(w, 18);
		addRenderableWidget(button);
		return right - w - 4;
	}

	private void show(Tab which) {
		if (tab != which) {
			tab = which;
			remembered = which;
			scroll = 0f;
			scrollTarget = 0f;
			dropNote = null;
			rebuildWidgets();
		}
	}

	private void openFolder() {
		try {
			Files.createDirectories(Skins.folder());
			new ProcessBuilder("explorer.exe", Skins.folder().toString()).start();
		} catch (IOException e) {
			dropNote = "Couldn't open the folder: " + Skins.folder();
			dropProblem = true;
		}
	}

	// ---------------------------------------------------------------- content

	private Entry heading(String text) {
		Entry entry = new Entry();
		entry.key = "heading:" + text;
		entry.title = text;
		entry.heading = true;
		entries.add(entry);
		return entry;
	}

	private void note(String text) {
		Entry entry = new Entry();
		entry.key = "note:" + text;
		entry.title = text;
		entry.heading = false;
		entries.add(entry);
	}

	private Entry tile(String key, String title, String kind, BooleanSupplier worn, Runnable action) {
		Entry entry = new Entry();
		entry.key = key;
		entry.title = title;
		entry.kind = kind;
		entry.worn = worn;
		entry.action = action;
		entries.add(entry);
		return entry;
	}

	/** What the list holds now. Rebuilt when something it shows has changed. */
	private void build() {
		entries.clear();
		if (tab == Tab.SKINS) {
			List<Skins.Saved> saved = Skins.saved();
			heading("Saved skins");
			if (saved.isEmpty()) {
				note("No saved skins yet. Drop a skin's PNG file onto this window, or save one on the Glint launcher's Cosmetics page.");
			}
			for (Skins.Saved skin : saved) {
				Entry entry = tile("skin:" + skin.id(), skin.name(), skin.slim() ? "Slim arms" : "Classic arms",
						() -> skin.id().equals(Skins.wornId()), () -> Skins.wear(skin));
				entry.skin = Skins.texture(skin);
				entry.slim = skin.slim();
			}
			if (!saved.isEmpty()) {
				note("Drop a skin's PNG file onto this window to add it.");
			}
			return;
		}

		GlintCapes capes = GlintCapes.get();
		CapeService.Account account = capes.account();
		heading("Glint capes");
		if (!capes.isEnabled()) {
			note("Glint capes are turned off in Cape settings, so none is drawn.");
		}
		tile("cape:none", "No cape", "Take it off", () -> capes.account() != null && capes.account().cape() == null,
				() -> capes.choose(minecraft, null, null));
		for (CapeService.Cape cape : capes.catalogCapes()) {
			tile("cape:" + cape.id(), cape.name(), cape.frames() > 1 ? "Animated" : "Glint cape",
					() -> capes.account() != null && cape.id().equals(capes.account().cape()),
					() -> capes.choose(minecraft, cape.id(), null)).cape = () -> capes.thumbnail(cape);
		}
		if (account != null && !account.capes().isEmpty()) {
			heading("Your capes");
			for (CapeService.Owned owned : account.capes()) {
				tile("cape:custom:" + owned.id(), owned.name(), owned.cape().frames() > 1 ? "Animated" : "Your cape",
						() -> capes.account() != null && "custom".equals(capes.account().cape()) && owned.id().equals(capes.account().customId()),
						() -> capes.choose(minecraft, "custom", owned.id())).cape = () -> capes.thumbnail(owned.cape());
			}
		}
		List<SkinApi.OwnedCape> minecraftCapes = Skins.minecraftCapes();
		if (minecraftCapes != null && !minecraftCapes.isEmpty()) {
			heading("Minecraft capes");
			note("Everyone sees these. A Glint cape, when you wear one, is drawn over it for Glint players.");
			tile("minecraft-cape:none", "No cape", "Take it off", () -> active(null), () -> Skins.wearMinecraftCape(null));
			for (SkinApi.OwnedCape cape : minecraftCapes) {
				tile("minecraft-cape:" + cape.id(), cape.alias(), "Minecraft cape", () -> active(cape.id()),
						() -> Skins.wearMinecraftCape(cape)).cape = () -> Skins.minecraftCapeTexture(cape);
			}
		}
	}

	/** Whether this Minecraft cape (or none, for null) is the one worn. */
	private static boolean active(String id) {
		List<SkinApi.OwnedCape> capes = Skins.minecraftCapes();
		if (capes == null) {
			return false;
		}
		for (SkinApi.OwnedCape cape : capes) {
			if (cape.active()) {
				return cape.id().equals(id);
			}
		}
		return id == null;
	}

	/** A number that changes when the list would come out differently. */
	private int stamp() {
		GlintCapes capes = GlintCapes.get();
		CapeService.Account account = capes.account();
		return java.util.Objects.hash(tab, Skins.changes(), capes.catalogCapes().size(), account == null ? -1 : account.capes().hashCode(),
				capes.isEnabled(), capes.listRevision());
	}

	private void place(Canvas c) {
		int columns = listW >= 230 ? 2 : 1;
		int tileWidth = (listW - GAP * (columns - 1)) / columns;
		int top = listY - Math.round(scroll);
		int cursor = 0;
		int column = 0;
		for (Entry entry : entries) {
			if (entry.heading != null) {
				if (column != 0) {
					cursor += TILE_HEIGHT + GAP;
					column = 0;
				}
				if (entry.heading) {
					cursor += cursor == 0 ? 0 : 6;
					entry.h = 12;
				} else {
					entry.lines = Canvas.wrap(c.font, entry.title, listW);
					entry.h = entry.lines.size() * 10 + 2;
				}
				entry.x = listX;
				entry.w = listW;
				entry.y = top + cursor;
				cursor += entry.h + (entry.heading ? 2 : GAP);
			} else {
				entry.x = listX + column * (tileWidth + GAP);
				entry.w = tileWidth;
				entry.h = TILE_HEIGHT;
				entry.y = top + cursor;
				column++;
				if (column == columns) {
					column = 0;
					cursor += TILE_HEIGHT + GAP;
				}
			}
			entry.drawn = true;
		}
		if (column != 0) {
			cursor += TILE_HEIGHT + GAP;
		}
		contentHeight = cursor;
		float limit = Math.max(0, contentHeight - listH);
		scrollTarget = Math.clamp(scrollTarget, 0f, limit);
		scroll = Math.min(scroll, limit);
	}

	// ---------------------------------------------------------------- drawing

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		if (!Backgrounds.draw(graphics, width, height, 0f, 0f, 0xFF4A4E58)) {
			graphics.fillGradient(0, 0, width, height, Theme.BG, Theme.SURFACE);
		}
	}

	/** The front of a skin, flat: head, body, arms and legs with their outer layers, 16 by 32. */
	private static void skinFront(Canvas c, Identifier skin, boolean slim, int x, int y) {
		int arm = slim ? 3 : 4;
		int[][] parts = {
				// x, y, width, height, then where on the skin the part and its outer layer are
				{4, 0, 8, 8, 8, 8, 40, 8},
				{4, 8, 8, 12, 20, 20, 20, 36},
				{4 - arm, 8, arm, 12, 44, 20, 44, 36},
				{12, 8, arm, 12, 36, 52, 52, 52},
				{4, 20, 4, 12, 4, 20, 4, 36},
				{8, 20, 4, 12, 20, 52, 4, 52},
		};
		for (int[] part : parts) {
			c.imageRegion(skin, x + part[0], y + part[1], part[2], part[3], part[4], part[5], part[2], part[3], 64, 64);
			c.imageRegion(skin, x + part[0], y + part[1], part[2], part[3], part[6], part[7], part[2], part[3], 64, 64);
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		Canvas c = GlintTitle.canvas(graphics);
		c.dt = GlintTitle.frame();
		c.animate = dev.glintclient.GlintClient.get().settings().animations.get();
		c.mouseX = mouseX;
		c.mouseY = mouseY;
		GlintCapes capes = GlintCapes.get();
		if (tab == Tab.CAPES) {
			// While this is open the player's record is kept fresh: the launcher may change it.
			capes.watchAccount();
		}
		Skins.saved();
		int stamp = stamp();
		if (stamp != built) {
			built = stamp;
			build();
		}
		scroll = c.approach(scroll, scrollTarget, 30f);
		place(c);

		c.round(px, py, pw, ph, 2, Theme.withAlpha(Theme.BG, 0xF2));
		c.outline(px, py, pw, ph, 2, Theme.BORDER);
		c.heading("Cosmetics", px + 14, py + 12, Theme.TEXT);

		// Under the figure: whose it is, and how to turn it.
		int nameY = py + ph - 58;
		c.textCentered(Canvas.fit(c.font, minecraft.getUser().getName(), figureWidth), px + 12 + figureWidth / 2, nameY, Theme.TEXT);
		c.textCentered("Drag to turn", px + 12 + figureWidth / 2, nameY + 11, Theme.FAINT);

		graphics.enableScissor(listX - 2, listY - 1, listX + listW + 2, listY + listH);
		for (Entry entry : entries) {
			if (entry.y + entry.h < listY || entry.y > listY + listH) {
				continue;
			}
			if (entry.heading == null) {
				drawTile(c, entry, mouseX, mouseY);
			} else if (entry.heading) {
				c.text(entry.title, entry.x, entry.y + 2, Theme.MUTED);
			} else {
				for (int i = 0; i < entry.lines.size(); i++) {
					c.text(entry.lines.get(i), entry.x, entry.y + i * 10, Theme.FAINT);
				}
			}
		}
		graphics.disableScissor();
		if (contentHeight > listH) {
			int bar = Math.max(14, listH * listH / contentHeight);
			int barY = listY + Math.round((listH - bar) * (scroll / (contentHeight - listH)));
			c.round(listX + listW + 4, barY, 2, bar, 0, Theme.BORDER);
		}

		// What the last change came to, bottom left, beside the buttons.
		String status = status(capes);
		if (status != null) {
			int room = pw - 24 - (tab == Tab.CAPES ? 140 : 132);
			List<String> lines = Canvas.wrap(c.font, status, Math.max(60, room));
			int y = py + ph - 26 + (lines.size() > 1 ? -2 : 5);
			for (int i = 0; i < Math.min(2, lines.size()); i++) {
				c.text(lines.get(i), px + 12, y + i * 10, statusIsProblem(capes) ? Theme.DANGER : Theme.MUTED);
			}
		}
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
	}

	private String status(GlintCapes capes) {
		if (dropNote != null) {
			return dropNote;
		}
		if (Skins.busy() || tab == Tab.CAPES && capes.accountBusy()) {
			return "Saving...";
		}
		if (tab == Tab.CAPES && capes.accountNote() != null) {
			return capes.accountNote();
		}
		return Skins.note();
	}

	private boolean statusIsProblem(GlintCapes capes) {
		if (dropNote != null) {
			return dropProblem;
		}
		if (Skins.busy() || tab == Tab.CAPES && capes.accountBusy()) {
			return false;
		}
		return tab == Tab.CAPES && capes.accountNote() != null || Skins.noteIsProblem();
	}

	private boolean over(Entry entry, double mouseX, double mouseY) {
		return mouseX >= entry.x && mouseX < entry.x + entry.w && mouseY >= Math.max(entry.y, listY)
				&& mouseY < Math.min(entry.y + entry.h, listY + listH);
	}

	private void drawTile(Canvas c, Entry entry, int mouseX, int mouseY) {
		float[] moved = motion.computeIfAbsent(entry.key, key -> new float[2]);
		moved[0] = c.approach(moved[0], over(entry, mouseX, mouseY) ? 1f : 0f, 18f);
		moved[1] = c.approach(moved[1], entry.worn.getAsBoolean() ? 1f : 0f, 18f);
		float lift = moved[0];
		float worn = moved[1];
		int x = entry.x;
		int y = entry.y;
		c.round(x, y, entry.w, entry.h, 2, Canvas.mix(Canvas.mix(Theme.SURFACE, Theme.RAISED, lift * 0.7f), Theme.withAlpha(Theme.ACCENT, 0x30), worn * 0.5f));
		c.outline(x, y, entry.w, entry.h, 2, Canvas.mix(Canvas.mix(Theme.BORDER, Theme.FAINT, lift), Theme.ACCENT, worn));
		int textX = x + 34;
		if (entry.skin != null) {
			skinFront(c, entry.skin, entry.slim, x + 9, y + 6);
		} else if (entry.cape != null && entry.cape.get() != null) {
			// The cape's outer face: the 10x16 block one pixel in from the texture's corner.
			c.imageRegion(entry.cape.get(), x + 8, y + 6, 20, 32, 1, 1, 10, 16, 64, 32);
		} else {
			c.round(x + 8, y + 6, 20, 32, 1, Theme.BG);
			c.outline(x + 8, y + 6, 20, 32, 1, Theme.BORDER);
		}
		int room = entry.w - 34 - 6;
		c.text(Canvas.fit(c.font, entry.title, room), textX, y + 9, Theme.TEXT);
		c.text(Canvas.fit(c.font, entry.kind, room), textX, y + 20, Theme.FAINT);
		if (worn > 0.5f) {
			c.text("Worn", textX, y + 31, Theme.ACCENT);
		}
	}

	// ------------------------------------------------------------------ input

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
			for (Entry entry : entries) {
				if (entry.heading == null && entry.drawn && over(entry, event.x(), event.y())) {
					dropNote = null;
					dev.glintclient.ui.UiSounds.click();
					entry.action.run();
					return true;
				}
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		scrollTarget = Math.clamp(scrollTarget - (float) scrollY * 34f, 0f, Math.max(0, contentHeight - listH));
		return true;
	}

	/** A skin's PNG dropped on the window is added to the saved skins. */
	@Override
	public void onFilesDrop(List<Path> files) {
		int added = 0;
		String problem = null;
		for (Path file : files) {
			String wrong = Skins.add(file);
			if (wrong == null) {
				added++;
			} else {
				problem = wrong;
			}
		}
		dropProblem = added == 0;
		dropNote = added == 0 ? problem : added == 1 ? "Skin added. Click it to wear it." : added + " skins added.";
		if (added > 0) {
			show(Tab.SKINS);
			built = -1;
		}
	}

	@Override
	public void onClose() {
		minecraft.setScreenAndShow(parent);
	}
}
