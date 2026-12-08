package dev.glintclient.features;

import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.feature.Category;
import dev.glintclient.hud.HudElement;
import dev.glintclient.hud.HudPosition;
import dev.glintclient.hud.HudPosition.AnchorX;
import dev.glintclient.hud.HudPosition.AnchorY;
import dev.glintclient.perf.Tweaks;
import dev.glintclient.ui.Icon;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.state.MapRenderState;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

import java.util.Optional;

/**
 * Pictures of filled maps where the game shows only the item: in the tooltip, in the
 * slot itself, and above the hotbar while one is held.
 *
 * <p>The picture is the game's own texture for the map, the one it keeps for item
 * frames and the map in hand, so showing it again costs a quad. What Glint keeps per map
 * is the list of markers and the info text, refreshed at most once a tick.
 */
public final class MapPreviews extends HudElement {
	/** What a filled map carries into its tooltip. */
	public record MapTooltip(MapId id, boolean named) implements TooltipComponent {
	}

	/** One map as last looked at. */
	private static final class Entry {
		final MapRenderState state = new MapRenderState();
		MapItemSavedData data;
		int tick = Integer.MIN_VALUE;
		/** When the integrated server was last asked for a map this client hasn't been sent. */
		int asked = Integer.MIN_VALUE;
		String idLine = "";
		String scaleLine = "";
		String lockLine = "";
	}

	public static final int MAP_SIZE = 128;
	private static final int HUD_SIZE = 64;
	private static final int BORDER = 0xFF1B1B1F;
	private static final int PAPER = 0xFFD6C7A1;
	private static final int ASK_EVERY = 40;
	public static final String NOT_LOADED = "Not loaded yet: the server sends a map once you carry it";

	private static MapPreviews instance;

	{
		group("Tooltip");
	}

	private final BoolSetting tooltip = setting(new BoolSetting("tooltip", "Preview in the tooltip", "Pointing at a filled map in any inventory or container shows its picture.", true));
	private final FloatSetting tooltipSize = setting(new FloatSetting("tooltip-size", "Preview size", "", 128f, 32f, 256f, 8f, " px"));
	private final BoolSetting info = setting(new BoolSetting(
			"info", "Map info", "The map's number, its scale and whether it is locked: whichever of those the game's own tooltip doesn't already say, under the picture.", true));

	{
		group("Without pointing");
	}

	private final BoolSetting inSlots = setting(new BoolSetting(
			"in-slots", "Always show maps in their slots", "A filled map's slot shows its picture in place of the map item, in every inventory and container and on the hotbar.", false));
	private final BoolSetting hotbar = setting(new BoolSetting(
			"hotbar", "Preview while holding a map", "A small picture on the HUD while the selected hotbar item is a filled map. Move and size it in the HUD editor.", false));

	{
		group("Markers");
	}

	private final BoolSetting markers = setting(new BoolSetting("markers", "Show map markers", "Players, banners and the like, in every preview.", true));

	private final Int2ObjectOpenHashMap<Entry> maps = new Int2ObjectOpenHashMap<>();
	private ClientLevel level;
	private Entry held;
	private boolean sample;
	private int requests;

	public MapPreviews() {
		super("map-previews", "Map previews", "See what is on a map without holding it.", Category.QOL, false,
				new HudPosition(AnchorX.CENTER, AnchorY.BOTTOM, 0, 62, 1f));
		instance = this;
	}

	public static MapPreviews get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.MAP;
	}

	// ------------------------------------------------------------ the maps

	/** The map a stack is of, or null if it isn't a filled map. */
	public static MapId idOf(ItemStack stack) {
		return stack.isEmpty() ? null : stack.get(DataComponents.MAP_ID);
	}

	/**
	 * A map ready to draw, or an entry with no data if this client hasn't been sent the
	 * map. Looked up again once a tick at most.
	 */
	private Entry entry(Minecraft minecraft, MapId id) {
		if (minecraft.level != level) {
			// Another world: its map 3 is not this world's map 3.
			level = minecraft.level;
			maps.clear();
		}
		Entry entry = maps.get(id.id());
		if (entry == null) {
			entry = new Entry();
			entry.idLine = "Map #" + id.id();
			maps.put(id.id(), entry);
		}
		int tick = Tweaks.tick;
		if (entry.tick == tick || level == null) {
			return entry;
		}
		entry.tick = tick;
		MapItemSavedData data = level.getMapData(id);
		if (data == null) {
			entry.data = null;
			askServer(minecraft, id, entry, tick);
			return entry;
		}
		if (data != entry.data) {
			entry.data = data;
			entry.scaleLine = "Scale 1:" + (1 << data.scale) + " (level " + data.scale + " of " + MapItemSavedData.MAX_SCALE + ")";
			entry.lockLine = data.locked ? "Locked" : "Not locked";
		}
		// The game's own: the texture is uploaded only if the map changed since it last was.
		minecraft.getMapRenderer().extractRenderState(id, data, entry.state);
		if (!markers.get()) {
			entry.state.decorations.clear();
		} else {
			// The game's map drawing for screens leaves out markers that item frames don't show,
			// the players among them. These are this preview's own copies, so all are marked to show.
			for (int i = 0; i < entry.state.decorations.size(); i++) {
				entry.state.decorations.get(i).renderOnFrame = true;
			}
		}
		return entry;
	}

	/**
	 * In singleplayer the world's maps are on this computer, so one this client was never
	 * sent (a map in a chest, never carried) is read from the world, on its own thread,
	 * and handed to the client as the server would. On a server there is nobody to ask.
	 */
	private void askServer(Minecraft minecraft, MapId id, Entry entry, int tick) {
		IntegratedServer server = minecraft.getSingleplayerServer();
		if (server == null || tick - entry.asked < ASK_EVERY && entry.asked != Integer.MIN_VALUE) {
			return;
		}
		entry.asked = tick;
		requests++;
		ClientLevel askedIn = level;
		server.execute(() -> {
			MapItemSavedData real = server.overworld().getMapData(id);
			if (real == null) {
				return;
			}
			MapItemSavedData copy = MapItemSavedData.createForClient(real.scale, real.locked, real.dimension);
			System.arraycopy(real.colors, 0, copy.colors, 0, Math.min(real.colors.length, copy.colors.length));
			minecraft.execute(() -> {
				if (minecraft.level == askedIn && askedIn.getMapData(id) == null) {
					askedIn.overrideMapData(id, copy);
				}
			});
		});
	}

	/** Draw a map as a square of a size at a place, on paper: parts nobody has explored have no picture. */
	private static void drawMap(GuiGraphicsExtractor graphics, Entry entry, int x, int y, float size) {
		graphics.fill(x, y, x + Math.round(size), y + Math.round(size), PAPER);
		graphics.pose().pushMatrix();
		graphics.pose().translate(x, y);
		graphics.pose().scale(size / MAP_SIZE, size / MAP_SIZE);
		graphics.map(entry.state);
		graphics.pose().popMatrix();
	}

	// ------------------------------------------------------------ the slot

	/**
	 * Draw a slot's filled map as its picture. Returns false, having drawn nothing, if the
	 * stack is not one, the setting is off, or the map isn't loaded: the game then draws
	 * the item as usual.
	 */
	public boolean drawSlot(GuiGraphicsExtractor graphics, ItemStack stack, int x, int y, boolean onHotbar) {
		if (!isEnabled() || !inSlots.get()) {
			return false;
		}
		MapId id = idOf(stack);
		if (id == null) {
			return false;
		}
		Entry entry = entry(Minecraft.getInstance(), id);
		if (entry.data == null) {
			return false;
		}
		graphics.fill(x, y, x + 16, y + 16, BORDER);
		drawMap(graphics, entry, x + 1, y + 1, 14f);
		if (onHotbar) {
			hotbarDrawn++;
		} else {
			slotsDrawn++;
		}
		return true;
	}

	// --------------------------------------------------------- the tooltip

	/** What a stack adds to its tooltip: the picture, if it is a filled map and the tooltip preview is on. */
	public Optional<TooltipComponent> tooltipFor(ItemStack stack) {
		if (!isEnabled() || !tooltip.get()) {
			return Optional.empty();
		}
		MapId id = idOf(stack);
		return id == null ? Optional.empty() : Optional.of(new MapTooltip(id, stack.has(DataComponents.CUSTOM_NAME)));
	}

	/** The drawn half of a map's tooltip. */
	public ClientTooltipComponent component(MapTooltip data) {
		return new Preview(data.id(), data.named());
	}

	private final class Preview implements ClientTooltipComponent {
		private final MapId id;
		private final boolean named;
		private final String[] shown = new String[3];

		Preview(MapId id, boolean named) {
			this.id = id;
			this.named = named;
		}

		/**
		 * The info lines to draw. The game's own tooltip already has some of this, depending
		 * on the map and on advanced tooltips (F3+H), so only what it leaves out is added:
		 * each fact is there once.
		 */
		private int info(Entry entry) {
			int count = 0;
			if (!info.get()) {
				return 0;
			}
			if (named) {
				// The game leaves the number out for a renamed map.
				shown[count++] = entry.idLine;
			}
			if (!Minecraft.getInstance().options.advancedItemTooltips) {
				shown[count++] = entry.scaleLine;
			}
			if (!entry.data.locked) {
				// It says "Locked" itself, and nothing for a map that isn't.
				shown[count++] = entry.lockLine;
			}
			return count;
		}

		private Entry entry() {
			return MapPreviews.this.entry(Minecraft.getInstance(), id);
		}

		private int picture(Entry entry) {
			return entry.data == null ? 0 : Math.round(tooltipSize.get());
		}

		private int lines(Entry entry) {
			return entry.data == null ? 1 : info(entry);
		}

		@Override
		public int getHeight(Font font) {
			Entry entry = entry();
			int picture = picture(entry);
			int lines = lines(entry);
			return (picture > 0 ? picture + 2 : 0) + lines * (font.lineHeight + 1) + 2;
		}

		@Override
		public int getWidth(Font font) {
			Entry entry = entry();
			if (entry.data == null) {
				return font.width(NOT_LOADED);
			}
			int width = picture(entry) + 2;
			int lines = info(entry);
			for (int i = 0; i < lines; i++) {
				width = Math.max(width, font.width(shown[i]));
			}
			return width;
		}

		@Override
		public void extractImage(Font font, int x, int y, int width, int height, GuiGraphicsExtractor graphics) {
			Entry entry = entry();
			int textY = y + 1;
			if (entry.data == null) {
				graphics.text(font, NOT_LOADED, x, textY, 0xFFAAAAAA, true);
				return;
			}
			int picture = picture(entry);
			graphics.fill(x, y, x + picture + 2, y + picture + 2, BORDER);
			drawMap(graphics, entry, x + 1, y + 1, picture);
			tooltipsDrawn++;
			int lines = info(entry);
			textY = y + picture + 4;
			for (int i = 0; i < lines; i++) {
				graphics.text(font, shown[i], x, textY, 0xFFAAAAAA, true);
				textY += font.lineHeight + 1;
			}
		}
	}

	// ------------------------------------------------------- above the hotbar

	@Override
	protected void update(Minecraft minecraft) {
		held = null;
		sample = false;
		if (!hotbar.get()) {
			return;
		}
		if (minecraft.player != null) {
			MapId id = idOf(minecraft.player.getMainHandItem());
			if (id != null) {
				Entry entry = entry(minecraft, id);
				if (entry.data != null) {
					held = entry;
				}
			}
		}
		// Something to move in the HUD editor.
		sample = held == null && (minecraft.player == null || dev.glintclient.hud.HudManager.showingOff(minecraft));
	}

	@Override
	public int width() {
		return held != null || sample ? HUD_SIZE + 2 : 0;
	}

	@Override
	public int height() {
		return width();
	}

	@Override
	protected void draw(GuiGraphicsExtractor graphics, Font font) {
		if (held == null && !sample) {
			return;
		}
		graphics.fill(0, 0, HUD_SIZE + 2, HUD_SIZE + 2, BORDER);
		if (held != null) {
			drawMap(graphics, held, 1, 1, HUD_SIZE);
			return;
		}
		graphics.fill(1, 1, HUD_SIZE + 1, HUD_SIZE + 1, PAPER);
		graphics.text(font, "Map", (HUD_SIZE + 2 - font.width("Map")) / 2, (HUD_SIZE + 2 - font.lineHeight) / 2, 0xFF6B5B3A, false);
	}

	// --------------------------------------------------------------- tests

	private int slotsDrawn;
	private int hotbarDrawn;

	/** How many hotbar slots have been drawn as maps since the game started. */
	public int hotbarDrawn() {
		return hotbarDrawn;
	}
	private int tooltipsDrawn;

	/** How many inventory and container slots have been drawn as maps since the game started. */
	public int slotsDrawn() {
		return slotsDrawn;
	}

	public int tooltipsDrawn() {
		return tooltipsDrawn;
	}

	/** Whether the hotbar preview has a map to show. */
	public boolean holding() {
		return held != null;
	}

	/** The info lines of a map as its tooltip shows them, or the not-loaded line. Client thread. */
	public String infoOf(MapId id) {
		Entry entry = entry(Minecraft.getInstance(), id);
		return entry.data == null ? NOT_LOADED : entry.idLine + "\n" + entry.scaleLine + "\n" + entry.lockLine;
	}

	/** How many markers a map's preview has. Client thread. */
	public int markersOf(MapId id) {
		Entry entry = entry(Minecraft.getInstance(), id);
		return entry.data == null ? -1 : entry.state.decorations.size();
	}

	/** How many times the world was asked for a map this client had not been sent. */
	public int requests() {
		return requests;
	}
}
