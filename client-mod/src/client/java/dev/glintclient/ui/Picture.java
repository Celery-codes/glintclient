package dev.glintclient.ui;

import net.minecraft.resources.Identifier;

import java.util.function.Supplier;

/**
 * What goes in the square at the corner of a card or page header: one of Glint's own
 * icons, or an image such as a mod's icon, with a Glint icon to show until (or unless)
 * the image is available.
 */
final class Picture {
	private final Icon icon;
	/** Supplies the image, or null while there is none. Null for a plain icon. */
	private final Supplier<Identifier> image;
	private final int imageSize;

	private Picture(Icon icon, Supplier<Identifier> image, int imageSize) {
		this.icon = icon;
		this.image = image;
		this.imageSize = imageSize;
	}

	static Picture of(Icon icon) {
		return new Picture(icon, null, 0);
	}

	/**
	 * @param image     asked every frame, so it should be a cheap lookup
	 * @param imageSize the image's width and height in its own pixels
	 * @param fallback  shown while {@code image} returns null
	 */
	static Picture of(Supplier<Identifier> image, int imageSize, Icon fallback) {
		return new Picture(fallback, image, imageSize);
	}

	/**
	 * Draw into a square tile. An image fills it; an icon sits in its middle, tinted.
	 * Returns true if an image was drawn, in which case the tile needs no backdrop tint.
	 */
	boolean draw(Canvas c, int x, int y, int tile, int tint) {
		Identifier texture = image == null ? null : image.get();
		if (texture != null) {
			c.image(texture, x, y, tile, imageSize);
			return true;
		}
		c.icon(icon, x + (tile - Icon.SIZE) / 2, y + (tile - Icon.SIZE) / 2, tint);
		return false;
	}

	boolean isImage() {
		return image != null && image.get() != null;
	}
}
