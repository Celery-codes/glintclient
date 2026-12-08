package dev.glintclient.hud;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * A feature that draws on the in-game HUD and can be moved and resized in the editor.
 *
 * <p>HUD elements are drawn every frame, so {@link #update} must be cheap: compare
 * against the last value and only build new strings when something actually changed.
 */
public abstract class HudElement extends Feature {
	public final HudPosition position;
	private final HudPosition defaultPosition;

	/**
	 * @param category where the element is listed besides the menu's HUD section, which
	 *                 shows every HUD element; {@link Category#HUD} for nowhere else
	 */
	protected HudElement(String id, String name, String description, Category category, boolean enabledByDefault, HudPosition defaultPosition) {
		super(id, name, description, category, enabledByDefault);
		this.defaultPosition = defaultPosition.copy();
		this.position = defaultPosition.copy();
	}

	/**
	 * Refresh whatever is cached for drawing. {@code minecraft.player} is null on the
	 * title screen, where elements still show in the HUD editor with sample content.
	 */
	protected abstract void update(Minecraft minecraft);

	/** Unscaled size in GUI pixels, valid after {@link #update}. */
	public abstract int width();

	public abstract int height();

	/** Draw at the origin; the caller has already moved and scaled the canvas. */
	protected abstract void draw(GuiGraphicsExtractor graphics, Font font);

	public final int scaledWidth() {
		return HudLayout.scaled(width(), position.scale);
	}

	public final int scaledHeight() {
		return HudLayout.scaled(height(), position.scale);
	}

	/** Update and draw at its saved position. Returns nothing; bounds come from {@link HudLayout}. */
	public final void extract(GuiGraphicsExtractor graphics, Minecraft minecraft) {
		update(minecraft);
		int x = HudLayout.left(position, graphics.guiWidth(), scaledWidth());
		int y = HudLayout.top(position, graphics.guiHeight(), scaledHeight());
		graphics.pose().pushMatrix();
		graphics.pose().translate(x, y);
		graphics.pose().scale(position.scale, position.scale);
		draw(graphics, minecraft.font);
		graphics.pose().popMatrix();
	}

	/** Refresh what is drawn, so {@link #width} and {@link #height} are right: for something that shows the element off its place. */
	public final void measure(Minecraft minecraft) {
		update(minecraft);
	}

	/** Draw at the origin of the canvas as it stands, at its own size, after {@link #measure}: for a preview. */
	public final void drawHere(GuiGraphicsExtractor graphics, Minecraft minecraft) {
		draw(graphics, minecraft.font);
	}

	/**
	 * The element was clicked while a screen that leaves the HUD in view (chat, an
	 * inventory) is open. Returns true if it did something with the click, which then
	 * doesn't reach the screen.
	 */
	public boolean click(Minecraft minecraft) {
		return false;
	}

	/** A few words for the HUD editor about what a click on this element does there, or null if nothing. */
	public String editHint() {
		return null;
	}

	/**
	 * The element was clicked in the HUD editor without being dragged, while it was
	 * already selected. The point is in the element's own unscaled pixels, as it draws.
	 * Returns true if the click did something.
	 */
	public boolean editClick(int x, int y) {
		return false;
	}

	/** The rectangle of a named piece (x, y, width, height) in the element's own unscaled pixels, for the in-game test; null if there is none. */
	public int[] part(String name) {
		return null;
	}

	/** Whether a point in GUI pixels is on the element where it was last drawn. */
	public final boolean covers(double mouseX, double mouseY, int screenWidth, int screenHeight) {
		int x = HudLayout.left(position, screenWidth, scaledWidth());
		int y = HudLayout.top(position, screenHeight, scaledHeight());
		return mouseX >= x && mouseX < x + scaledWidth() && mouseY >= y && mouseY < y + scaledHeight();
	}

	public final void setPosition(HudPosition newPosition) {
		position.set(newPosition);
		changed();
	}

	public final void resetPosition() {
		setPosition(defaultPosition);
	}

	@Override
	public void writeExtra(JsonObject json) {
		json.add("hud", position.toJson());
	}

	@Override
	public void readExtra(JsonObject json) {
		JsonElement hud = json.get("hud");
		if (hud != null && hud.isJsonObject()) {
			position.fromJson(hud.getAsJsonObject());
		}
	}
}
