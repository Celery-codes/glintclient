package dev.glintclient.features;

import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ChoiceSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.KeySetting;
import dev.glintclient.config.PlacesSetting;
import dev.glintclient.config.PlacesSetting.Place;
import dev.glintclient.config.Setting;
import dev.glintclient.config.TextSetting;
import dev.glintclient.feature.Category;
import dev.glintclient.hud.HudPosition;
import dev.glintclient.hud.HudPosition.AnchorX;
import dev.glintclient.hud.HudPosition.AnchorY;
import dev.glintclient.hud.TextHudElement;
import dev.glintclient.theme.Theme;
import dev.glintclient.ui.Icon;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

/**
 * Where the player is: the position, the way faced, the matching place in the other
 * dimension. The position can be copied with a key or a click, and saved under a name.
 */
public final class CoordinatesHud extends TextHudElement {
	public enum Layout {
		ONE_LINE("One line"),
		STACKED("Stacked");

		private final String label;

		Layout(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	public enum Facing {
		LETTER("Letter (N, NE)"),
		WORD("Word (North)");

		private final String label;

		Facing(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	// What a piece of a line is, which decides its color.
	private static final int VALUE = 0;
	private static final int LABEL = 1;
	private static final int DIRECTION = 2;
	private static final int OTHER = 3;
	private static final int MAX_LINES = 5;
	private static final int MAX_PIECES = 3;

	{
		group("Display");
	}

	private final ChoiceSetting<Layout> layout = setting(new ChoiceSetting<>(
			"layout", "Layout", "", Layout.ONE_LINE));
	private final BoolSetting direction = setting(new BoolSetting(
			"direction", "Show direction", "Show which way you are facing.", true));
	private final ChoiceSetting<Facing> directionStyle = setting(new ChoiceSetting<>(
			"direction-style", "Direction as", "", Facing.LETTER));
	private final BoolSetting showX = setting(new BoolSetting("show-x", "Show X", "", true));
	private final BoolSetting showY = setting(new BoolSetting("show-y", "Show Y", "", true));
	private final BoolSetting showZ = setting(new BoolSetting("show-z", "Show Z", "", true));
	private final FloatSetting decimals = setting(new FloatSetting(
			"decimals", "Decimal places", "", 0f, 0f, 3f, 1f, ""));
	private final BoolSetting otherDimension = setting(new BoolSetting(
			"other-dimension", "Other dimension",
			"In the Overworld, the matching Nether position (divided by 8); in the Nether, the Overworld one (times 8).", false));

	private final BoolSetting biome = setting(new BoolSetting(
			"biome", "Show biome", "The biome you are standing in, on a line of its own.", false));

	{
		group("Colors");
	}

	private final ColorSetting labelColor = setting(new ColorSetting(
			"label-color", "Label color", "The X, Y and Z of the stacked layout and the other dimension's name.", 0xFFA8A8A8));
	private final ColorSetting directionColor = setting(new ColorSetting(
			"direction-color", "Direction color", "", Theme.ACCENT));
	private final ColorSetting otherColor = setting(new ColorSetting(
			"other-color", "Other dimension color", "", 0xFFD0D0D0));

	{
		group("Copy");
	}

	private final KeySetting copyKey = setting(new KeySetting(
			"copy-key", "Copy key", "Copies your position to the clipboard.", KeySetting.NONE));
	private final BoolSetting clickToCopy = setting(new BoolSetting(
			"click-to-copy", "Click to copy", "Click the coordinates while chat or an inventory is open.", true));
	private final TextSetting copyFormat = setting(new TextSetting(
			"copy-format", "Copy format", "{x} {y} {z} are the position, {dim} the dimension, {facing} the direction.",
			"{x} {y} {z}", text -> !text.isBlank()));

	{
		group("Saved");
	}

	private final PlacesSetting places = setting(new PlacesSetting(
			"places", "Saved coordinates", "Click a name to change it. Copying uses the copy format."));

	private KeyMapping mapping;

	// What the cached lines were built from. Rebuilt only when one of these changes,
	// which while walking is a few times a second, not every frame.
	private boolean stale = true;
	private long lastX = Long.MIN_VALUE;
	private long lastY;
	private long lastZ;
	private int lastFacing;
	private String lastDimension = "";
	/** The biome's name, looked up again only when the player steps into another block. */
	private long biomeAt = Long.MIN_VALUE;
	private String biomeName = "";
	private String lastBiome = "";

	private final String[][] pieces = new String[MAX_LINES][MAX_PIECES];
	private final int[][] kinds = new int[MAX_LINES][MAX_PIECES];
	private final int[][] offsets = new int[MAX_LINES][MAX_PIECES];
	private final int[] pieceCounts = new int[MAX_LINES];
	private int lineCount;
	private int contentWidth;

	public CoordinatesHud() {
		super("coordinates", "Coordinates", "Shows your position in the world.", Category.QOL, true,
				new HudPosition(AnchorX.LEFT, AnchorY.TOP, 4, 20, 1f), 1);
		places.source(this::here, () -> worldName(Minecraft.getInstance()), this::placeText);
	}

	@Override
	public Icon icon() {
		return Icon.COORDS;
	}

	public KeySetting copyKey() {
		return copyKey;
	}

	/** Tie the key setting to the game's key binding, which is also listed in Controls. */
	public void bind(KeyMapping copy) {
		this.mapping = copy;
	}

	/** Take the binding's current key, in case it was changed in Controls. */
	public void pull() {
		if (mapping != null) {
			copyKey.adoptMain(mapping.saveString());
		}
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		stale = true;
		if (setting != copyKey || mapping == null || mapping.saveString().equals(copyKey.main())) {
			return;
		}
		try {
			mapping.setKey(com.mojang.blaze3d.platform.InputConstants.getKey(copyKey.main()));
		} catch (RuntimeException e) {
			// Not a key name the game knows: leave the binding as it was.
			pull();
			return;
		}
		KeyMapping.resetMapping();
		Minecraft.getInstance().options.save();
	}

	/** The world the dimension's name was last read from: asked every frame, and a name is a new piece of text each time it is put together. */
	private static Object dimensionOf;
	private static String dimensionName = Coords.OVERWORLD;

	private static String dimension(Minecraft minecraft) {
		if (minecraft.level == null) {
			return Coords.OVERWORLD;
		}
		if (minecraft.level != dimensionOf) {
			dimensionOf = minecraft.level;
			dimensionName = minecraft.level.dimension().identifier().toString();
		}
		return dimensionName;
	}

	@Override
	protected void update(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		// No world loaded (the HUD editor on the title screen): show a sample position.
		double x = player != null ? player.getX() : 128;
		double y = player != null ? player.getY() : 64;
		double z = player != null ? player.getZ() : -256;
		float yaw = player != null ? player.getYRot() : 180f;
		String dimension = dimension(minecraft);
		int places = Math.round(decimals.get());

		long stepX = Coords.step(x, places);
		long stepY = Coords.step(y, places);
		long stepZ = Coords.step(z, places);
		int facing = Coords.facing(yaw);
		String standingIn = biome.get() ? biomeName(minecraft) : "";
		if (!standingIn.equals(lastBiome)) {
			lastBiome = standingIn;
			stale = true;
		}
		if (stale || stepX != lastX || stepY != lastY || stepZ != lastZ || facing != lastFacing || !dimension.equals(lastDimension)) {
			stale = false;
			lastX = stepX;
			lastY = stepY;
			lastZ = stepZ;
			lastFacing = facing;
			lastDimension = dimension;
			build(minecraft.font, x, y, z, yaw, dimension, places);
		}
	}

	private void build(Font font, double x, double y, double z, float yaw, String dimension, int places) {
		lineCount = 0;
		String facing = direction.get() ? Coords.facingName(yaw, directionStyle.get() == Facing.WORD) : null;
		String xText = Coords.number(x, places);
		String yText = Coords.number(y, places);
		String zText = Coords.number(z, places);

		if (layout.get() == Layout.ONE_LINE) {
			String values = join(showX.get() ? xText : null, showY.get() ? yText : null, showZ.get() ? zText : null);
			if (!values.isEmpty() || facing != null) {
				int line = line();
				if (!values.isEmpty()) {
					piece(line, VALUE, values);
				}
				if (facing != null) {
					piece(line, DIRECTION, values.isEmpty() ? facing : "  " + facing);
				}
			}
		} else {
			int first = lineCount;
			if (showX.get()) {
				axis("X  ", xText);
			}
			if (showY.get()) {
				axis("Y  ", yText);
			}
			if (showZ.get()) {
				axis("Z  ", zText);
			}
			if (facing != null) {
				if (lineCount == first) {
					piece(line(), DIRECTION, facing);
				} else {
					piece(first, DIRECTION, "  " + facing);
				}
			}
		}

		if (otherDimension.get() && Coords.hasOther(dimension)) {
			int line = line();
			piece(line, LABEL, Coords.dimensionName(Coords.otherDimension(dimension)) + "  ");
			piece(line, OTHER, Coords.number(Coords.toOther(dimension, x), places) + ", " + Coords.number(Coords.toOther(dimension, z), places));
		}

		if (biome.get() && !lastBiome.isEmpty()) {
			int line = line();
			if (layout.get() != Layout.ONE_LINE) {
				piece(line, LABEL, "Biome  ");
			}
			piece(line, VALUE, lastBiome);
		}

		int widest = 0;
		for (int line = 0; line < lineCount; line++) {
			int width = 0;
			for (int i = 0; i < pieceCounts[line]; i++) {
				offsets[line][i] = width;
				width += font.width(pieces[line][i]);
			}
			widest = Math.max(widest, width);
		}
		contentWidth = widest;
	}

	/** The biome name on the HUD now, or "" when the line is off. For tests. */
	public String biomeShown() {
		return lastBiome;
	}

	/** The name of the biome the player stands in, as the game's language file has it. */
	private String biomeName(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		if (player == null || minecraft.level == null) {
			// No world loaded (the HUD editor on the title screen): a sample.
			return "Plains";
		}
		long at = player.blockPosition().asLong();
		if (at != biomeAt || biomeName.isEmpty()) {
			biomeAt = at;
			biomeName = minecraft.level.getBiome(player.blockPosition()).unwrapKey()
					.map(key -> Coords.biomeName(key.identifier().getNamespace(), key.identifier().getPath(),
							name -> net.minecraft.locale.Language.getInstance().has(name), name -> net.minecraft.locale.Language.getInstance().getOrDefault(name)))
					.orElse("Unknown");
		}
		return biomeName;
	}

	private int line() {
		pieceCounts[lineCount] = 0;
		return lineCount++;
	}

	private void piece(int line, int kind, String text) {
		int at = pieceCounts[line]++;
		pieces[line][at] = text;
		kinds[line][at] = kind;
	}

	private void axis(String label, String value) {
		int line = line();
		piece(line, LABEL, label);
		piece(line, VALUE, value);
	}

	private static String join(String x, String y, String z) {
		StringBuilder out = new StringBuilder();
		for (String part : new String[] {x, y, z}) {
			if (part != null) {
				if (out.length() > 0) {
					out.append(", ");
				}
				out.append(part);
			}
		}
		return out.toString();
	}

	@Override
	public int width() {
		return contentWidth + PADDING * 2;
	}

	@Override
	public int height() {
		int lineHeight = Minecraft.getInstance().font.lineHeight;
		int lines = Math.max(1, lineCount);
		return lines * lineHeight + (lines - 1) * LINE_GAP + PADDING * 2 - 1;
	}

	@Override
	protected void draw(GuiGraphicsExtractor graphics, Font font) {
		if (lineCount == 0) {
			return;
		}
		if (background.get()) {
			graphics.fill(0, 0, width(), height(), BACKDROP);
		}
		boolean shadow = textShadow.get();
		int y = PADDING;
		for (int line = 0; line < lineCount; line++) {
			for (int i = 0; i < pieceCounts[line]; i++) {
				graphics.text(font, pieces[line][i], PADDING + offsets[line][i], y, color(kinds[line][i]), shadow);
			}
			y += font.lineHeight + LINE_GAP;
		}
	}

	private int color(int kind) {
		return switch (kind) {
			case LABEL -> labelColor.get();
			case DIRECTION -> directionColor.get();
			case OTHER -> otherColor.get();
			default -> textColor.get();
		};
	}

	/** The text of each line as drawn, for the in-game test. */
	public String shown() {
		StringBuilder out = new StringBuilder();
		for (int line = 0; line < lineCount; line++) {
			if (line > 0) {
				out.append('\n');
			}
			for (int i = 0; i < pieceCounts[line]; i++) {
				out.append(pieces[line][i]);
			}
		}
		return out.toString();
	}

	// ------------------------------------------------------------------ copying

	/** The player's position in the copy format, or null outside a world. */
	public String copyText(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		if (player == null) {
			return null;
		}
		int places = Math.round(decimals.get());
		return Coords.fill(copyFormat.get(),
				Coords.number(player.getX(), places), Coords.number(player.getY(), places), Coords.number(player.getZ(), places),
				Coords.dimensionName(dimension(minecraft)),
				Coords.facingName(player.getYRot(), directionStyle.get() == Facing.WORD)).trim();
	}

	/** Put the player's position on the clipboard and say so above the hotbar. */
	public void copy(Minecraft minecraft) {
		String text = copyText(minecraft);
		if (text != null) {
			minecraft.keyboardHandler.setClipboard(text);
			minecraft.gui.hud.setOverlayMessage(Component.literal("Copied " + text), false);
		}
	}

	@Override
	public boolean click(Minecraft minecraft) {
		if (!clickToCopy.get() || minecraft.player == null) {
			return false;
		}
		copy(minecraft);
		return true;
	}

	// -------------------------------------------------------------------- saved

	public PlacesSetting places() {
		return places;
	}

	/** The world or server the player is in, as saved places are filed: null outside one. */
	public static String worldName(Minecraft minecraft) {
		if (minecraft == null || minecraft.level == null || minecraft.player == null) {
			return null;
		}
		if (minecraft.hasSingleplayerServer() && minecraft.getSingleplayerServer() != null) {
			return minecraft.getSingleplayerServer().getWorldData().getLevelName();
		}
		ServerData server = minecraft.getCurrentServer();
		if (server == null) {
			return "Unknown server";
		}
		if (server.isRealm()) {
			return "Realms";
		}
		return server.isLan() || server.ip == null || server.ip.isBlank() ? server.name : server.ip;
	}

	private Place here() {
		Minecraft minecraft = Minecraft.getInstance();
		String world = worldName(minecraft);
		if (world == null) {
			return null;
		}
		LocalPlayer player = minecraft.player;
		return new Place(places.freeName(world), world, dimension(minecraft), player.getBlockX(), player.getBlockY(), player.getBlockZ());
	}

	private String placeText(Place place) {
		return Coords.fill(copyFormat.get(),
				Integer.toString(place.x()), Integer.toString(place.y()), Integer.toString(place.z()),
				Coords.dimensionName(place.dimension()), "").trim();
	}
}
