package dev.glintclient.ui.title;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import dev.glintclient.GlintClient;
import dev.glintclient.features.ImageClipboard;
import dev.glintclient.theme.Theme;
import dev.glintclient.ui.Canvas;
import dev.glintclient.ui.Icon;
import dev.glintclient.ui.Smooth;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/**
 * This instance's screenshots, from the title screen: a page of small pictures, newest
 * first; click one to see it large, step through with the arrow keys, copy it, delete
 * it, or open the folder.
 *
 * <p>Screenshots are large files. Each is read and shrunk off the game's thread, one
 * page at a time, and only the small copies are kept while the screen is open.
 */
public final class ScreenshotsScreen extends Screen {
	private static final int COLUMNS = 4;
	private static final int THUMB_WIDTH = 320;

	private final Screen parent;
	private final Path folder;
	private final List<Path> files = new ArrayList<>();
	private final Map<Path, Identifier> thumbs = new HashMap<>();
	/** Width and height of each small picture, to draw it uncropped in its tile. */
	private final Map<Path, int[]> sizes = new HashMap<>();
	private final Set<Path> loading = new HashSet<>();
	private int page;
	private int rows = 2;
	/** Which picture is open large, or -1 for the grid. */
	private int viewing = -1;
	private Identifier large;
	private NativeImage largePixels;
	private int largeFor = -1;
	private boolean confirmingDelete;
	private String notice;
	private int textures;

	// The panel, laid out in init().
	private int px;
	private int py;
	private int pw;
	private int ph;

	public ScreenshotsScreen(Screen parent) {
		super(Component.literal("Screenshots"));
		this.parent = parent;
		this.folder = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("screenshots");
		list();
	}

	/** How many screenshots there are, for tests. */
	public int count() {
		return files.size();
	}

	/** Which picture is open large (from 0), or -1. For tests. */
	public int viewing() {
		return viewing;
	}

	private void list() {
		files.clear();
		if (Files.isDirectory(folder)) {
			try (Stream<Path> found = Files.list(folder)) {
				found.filter(file -> file.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".png"))
						.sorted(Comparator.comparing(ScreenshotsScreen::taken).reversed())
						.forEach(files::add);
			} catch (IOException e) {
				GlintClient.LOG.warn("Couldn't list the screenshots", e);
			}
		}
	}

	private static FileTime taken(Path file) {
		try {
			return Files.getLastModifiedTime(file);
		} catch (IOException e) {
			return FileTime.fromMillis(0);
		}
	}

	private int perPage() {
		return COLUMNS * rows;
	}

	private int pages() {
		return Math.max(1, (files.size() + perPage() - 1) / perPage());
	}

	// ----------------------------------------------------------------- layout

	@Override
	protected void init() {
		pw = Math.min(width - 24, 560);
		ph = Math.min(height - 20, 330);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		int tile = (pw - 24 - (COLUMNS - 1) * 6) / COLUMNS;
		int tileHeight = tile * 9 / 16;
		rows = Math.max(1, (ph - 34 - 30) / (tileHeight + 6));
		page = Math.min(page, pages() - 1);
		int bottom = py + ph - 26;
		int right = px + pw - 12;
		if (viewing >= 0) {
			right = button(right, bottom, "back", "Back", Icon.BACK, false, () -> view(-1));
			right = button(right, bottom, "delete", confirmingDelete ? "Delete for good?" : "Delete", null, false, this::delete);
			if (ImageClipboard.supported()) {
				right = button(right, bottom, "copy", "Copy", null, false, this::copy);
			}
			button(px + 12 + 0, bottom, "older", "Older", Icon.FORWARD, viewing < files.size() - 1, () -> view(viewing + 1), true);
		} else {
			right = button(right, bottom, "done", "Done", null, true, this::onClose);
			right = button(right, bottom, "folder", "Open folder", null, false, this::openFolder);
			if (pages() > 1) {
				right = button(right, bottom, "next", "Next page", null, false, () -> turn(1));
				button(right, bottom, "previous", "Previous page", null, false, () -> turn(-1));
			}
		}
	}

	/** Add a button with its right edge at {@code right}; returns where the next one's right edge goes. */
	private int button(int right, int y, String key, String label, Icon icon, boolean primary, Runnable action) {
		int w = Smooth.font(minecraft).width(label) + (icon != null ? 42 : 20);
		TitleButton button = new TitleButton(key, Component.literal(label), primary ? TitleButton.Style.PRIMARY : TitleButton.Style.PLAIN,
				icon, null, pressed -> action.run());
		button.setX(right - w);
		button.setY(y);
		button.setSize(w, 18);
		addRenderableWidget(button);
		return right - w - 4;
	}

	/** A button from the left edge instead. */
	private void button(int left, int y, String key, String label, Icon icon, boolean shown, Runnable action, boolean fromLeft) {
		if (!shown) {
			return;
		}
		int w = Smooth.font(minecraft).width(label) + (icon != null ? 42 : 20);
		button(left + w, y, key, label, icon, false, action);
	}

	private void turn(int by) {
		page = Math.floorMod(page + by, pages());
	}

	private void view(int index) {
		viewing = index < 0 || files.isEmpty() ? -1 : Math.max(0, Math.min(files.size() - 1, index));
		confirmingDelete = false;
		notice = null;
		rebuildWidgets();
	}

	private void openFolder() {
		try {
			Files.createDirectories(folder);
			new ProcessBuilder("explorer.exe", folder.toString()).start();
		} catch (IOException e) {
			notice = "Couldn't open the folder: " + folder;
		}
	}

	private void copy() {
		if (largePixels != null && largeFor == viewing) {
			boolean copied = ImageClipboard.copy(largePixels.getPixels(), largePixels.getWidth(), largePixels.getHeight());
			notice = copied ? "Copied to the clipboard" : "Couldn't copy the picture";
		}
	}

	private void delete() {
		if (!confirmingDelete) {
			confirmingDelete = true;
			rebuildWidgets();
			return;
		}
		Path file = files.get(viewing);
		try {
			Files.deleteIfExists(file);
		} catch (IOException e) {
			notice = "Couldn't delete it";
			confirmingDelete = false;
			rebuildWidgets();
			return;
		}
		Identifier thumb = thumbs.remove(file);
		if (thumb != null) {
			minecraft.getTextureManager().release(thumb);
		}
		files.remove(viewing);
		view(files.isEmpty() ? -1 : Math.min(viewing, files.size() - 1));
	}

	// ---------------------------------------------------------------- loading

	private static NativeImage read(Path file) throws IOException {
		try (InputStream in = Files.newInputStream(file)) {
			return NativeImage.read(in);
		}
	}

	/** Start making a tile's small picture, if it isn't made or being made. */
	private void wantThumb(Path file) {
		if (thumbs.containsKey(file) || !loading.add(file)) {
			return;
		}
		CompletableFuture.supplyAsync(() -> {
			try (NativeImage full = read(file)) {
				int h = Math.max(1, THUMB_WIDTH * full.getHeight() / full.getWidth());
				NativeImage small = new NativeImage(THUMB_WIDTH, h, false);
				full.resizeSubRectTo(0, 0, full.getWidth(), full.getHeight(), small);
				return small;
			} catch (IOException | RuntimeException e) {
				return null;
			}
		}).thenAcceptAsync(small -> {
			if (small == null) {
				return;
			}
			if (minecraft.gui.screen() != this) {
				// Closed while this one was being made.
				small.close();
				return;
			}
			Identifier id = GlintClient.id("screenshots/thumb_" + textures++);
			sizes.put(file, new int[] {small.getWidth(), small.getHeight()});
			minecraft.getTextureManager().register(id, new SmoothTexture("glint screenshot", small));
			thumbs.put(file, id);
		}, minecraft);
	}

	/** Start loading the picture being viewed at full size. */
	private void wantLarge() {
		if (largeFor == viewing) {
			return;
		}
		int wanted = viewing;
		largeFor = wanted;
		releaseLarge();
		Path file = files.get(wanted);
		CompletableFuture.supplyAsync(() -> {
			try {
				return read(file);
			} catch (IOException | RuntimeException e) {
				return null;
			}
		}).thenAcceptAsync(image -> {
			if (image == null) {
				return;
			}
			if (minecraft.gui.screen() != this || viewing != wanted) {
				image.close();
				return;
			}
			large = GlintClient.id("screenshots/large_" + textures++);
			largePixels = image;
			minecraft.getTextureManager().register(large, new SmoothTexture("glint screenshot", image));
		}, minecraft);
	}

	private void releaseLarge() {
		if (large != null) {
			// Releasing the texture closes its picture too.
			minecraft.getTextureManager().release(large);
			large = null;
			largePixels = null;
		}
	}

	@Override
	public void removed() {
		releaseLarge();
		for (Identifier id : thumbs.values()) {
			minecraft.getTextureManager().release(id);
		}
		thumbs.clear();
	}

	// ---------------------------------------------------------------- drawing

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		if (!Backgrounds.draw(graphics, width, height, 0f, 0f, 0xFF4A4E58)) {
			graphics.fillGradient(0, 0, width, height, Theme.BG, Theme.SURFACE);
		}
	}

	/** Draw a picture inside a box without cropping or stretching it. */
	private static void fit(GuiGraphicsExtractor graphics, Identifier texture, int imageWidth, int imageHeight, int x, int y, int w, int h) {
		float scale = Math.min(w / (float) imageWidth, h / (float) imageHeight);
		graphics.pose().pushMatrix();
		graphics.pose().translate(x + (w - imageWidth * scale) / 2f, y + (h - imageHeight * scale) / 2f);
		graphics.pose().scale(scale, scale);
		graphics.blit(RenderPipelines.GUI_TEXTURED, texture, 0, 0, 0f, 0f, imageWidth, imageHeight, imageWidth, imageHeight, 0xFFFFFFFF);
		graphics.pose().popMatrix();
	}

	private int[] tile(int slot) {
		int tile = (pw - 24 - (COLUMNS - 1) * 6) / COLUMNS;
		int tileHeight = tile * 9 / 16;
		return new int[] {px + 12 + (slot % COLUMNS) * (tile + 6), py + 30 + (slot / COLUMNS) * (tileHeight + 6), tile, tileHeight};
	}

	/** Where a tile on this page is (x, y, width, height), for tests. */
	public int[] locateTile(int slot) {
		return slot >= 0 && page * perPage() + slot < files.size() && slot < perPage() ? tile(slot) : null;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		Canvas c = GlintTitle.canvas(graphics);
		c.dt = GlintTitle.frame();
		c.round(px, py, pw, ph, 2, Theme.withAlpha(Theme.BG, 0xF2));
		c.outline(px, py, pw, ph, 2, Theme.BORDER);
		c.wideText("Screenshots", px + 12, py + 11, Theme.TEXT);
		String count = files.isEmpty() ? "" : viewing >= 0 ? (viewing + 1) + " of " + files.size()
				: files.size() == 1 ? "1 picture" : files.size() + " pictures"
						+ (pages() > 1 ? ", page " + (page + 1) + " of " + pages() : "");
		c.text(count, px + 12 + c.wide().width("Screenshots") + 8, py + 11, Theme.MUTED);

		if (files.isEmpty()) {
			c.textCentered("No screenshots yet", px + pw / 2, py + ph / 2 - 10, Theme.TEXT);
			c.textCentered("Press F2 in the game to take one.", px + pw / 2, py + ph / 2 + 2, Theme.MUTED);
		} else if (viewing >= 0) {
			wantLarge();
			int x = px + 12;
			int y = py + 30;
			int w = pw - 24;
			int h = ph - 30 - 34;
			c.round(x, y, w, h, 1, Theme.withAlpha(0xFF000000, 0x66));
			Path file = files.get(viewing);
			if (large != null && largePixels != null) {
				fit(graphics, large, largePixels.getWidth(), largePixels.getHeight(), x + 2, y + 2, w - 4, h - 4);
			} else if (thumbs.containsKey(file)) {
				// The small one fills in while the full picture loads.
				int[] size = sizes.get(file);
				fit(graphics, thumbs.get(file), size[0], size[1], x + 2, y + 2, w - 4, h - 4);
			}
			c = GlintTitle.canvas(graphics);
			String when = new SimpleDateFormat("d MMM yyyy, HH:mm").format(new Date(taken(file).toMillis()));
			c.textRight(notice != null ? notice : when, px + pw - 12, py + 11, notice != null ? Theme.ACCENT : Theme.MUTED);
		} else {
			int first = page * perPage();
			for (int slot = 0; slot < perPage() && first + slot < files.size(); slot++) {
				Path file = files.get(first + slot);
				wantThumb(file);
				int[] box = tile(slot);
				boolean hovered = mouseX >= box[0] && mouseX < box[0] + box[2] && mouseY >= box[1] && mouseY < box[1] + box[3];
				c.round(box[0], box[1], box[2], box[3], 1, Theme.SURFACE);
				Identifier thumb = thumbs.get(file);
				if (thumb != null) {
					int[] size = sizes.get(file);
					fit(graphics, thumb, size[0], size[1], box[0] + 1, box[1] + 1, box[2] - 2, box[3] - 2);
					c = GlintTitle.canvas(graphics);
				}
				c.outline(box[0], box[1], box[2], box[3], 1, hovered ? Theme.ACCENT : Theme.BORDER);
			}
			if (notice != null) {
				c.textRight(notice, px + pw - 12, py + 11, Theme.ACCENT);
			}
		}
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
	}

	// ------------------------------------------------------------------ input

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (super.mouseClicked(event, doubleClick)) {
			return true;
		}
		if (viewing < 0 && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
			int first = page * perPage();
			for (int slot = 0; slot < perPage() && first + slot < files.size(); slot++) {
				int[] box = tile(slot);
				if (event.x() >= box[0] && event.x() < box[0] + box[2] && event.y() >= box[1] && event.y() < box[1] + box[3]) {
					view(first + slot);
					return true;
				}
			}
		}
		return false;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (viewing >= 0) {
			if (event.key() == InputConstants.KEY_LEFT && viewing > 0) {
				view(viewing - 1);
				return true;
			}
			if (event.key() == InputConstants.KEY_RIGHT && viewing < files.size() - 1) {
				view(viewing + 1);
				return true;
			}
			if (event.key() == InputConstants.KEY_ESCAPE) {
				// Back to the grid first; a second Escape leaves.
				view(-1);
				return true;
			}
		}
		return super.keyPressed(event);
	}

	@Override
	public void onClose() {
		minecraft.setScreenAndShow(parent);
	}
}
