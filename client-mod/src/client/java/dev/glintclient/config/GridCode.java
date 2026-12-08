package dev.glintclient.config;

import java.util.Base64;

/**
 * A square drawing of on and off cells as a short string that can be pasted to someone
 * else: {@code GX} followed by the cells, row by row, packed eight to a byte and written
 * in URL-safe base 64. A 15 by 15 drawing is 41 characters.
 */
public final class GridCode {
	public static final String PREFIX = "GX";

	private GridCode() {
	}

	public static String encode(boolean[] cells) {
		byte[] bytes = new byte[(cells.length + 7) / 8];
		for (int i = 0; i < cells.length; i++) {
			if (cells[i]) {
				bytes[i >> 3] |= (byte) (0x80 >> (i & 7));
			}
		}
		return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	/** The cells of a drawing with {@code count} of them, or null if the text isn't one. */
	public static boolean[] decode(String text, int count) {
		if (text == null) {
			return null;
		}
		String trimmed = text.strip();
		if (!trimmed.startsWith(PREFIX)) {
			return null;
		}
		byte[] bytes;
		try {
			bytes = Base64.getUrlDecoder().decode(trimmed.substring(PREFIX.length()));
		} catch (IllegalArgumentException e) {
			return null;
		}
		if (bytes.length != (count + 7) / 8) {
			return null;
		}
		boolean[] cells = new boolean[count];
		for (int i = 0; i < bytes.length * 8; i++) {
			boolean on = (bytes[i >> 3] & (0x80 >> (i & 7))) != 0;
			if (i < count) {
				cells[i] = on;
			} else if (on) {
				// Bits past the last cell: not something encode() writes.
				return null;
			}
		}
		return cells;
	}

	/** Rows of {@code #} and {@code .}, as drawings are written out in the source. */
	public static String fromArt(String... rows) {
		int size = rows.length;
		boolean[] cells = new boolean[size * size];
		for (int y = 0; y < size; y++) {
			if (rows[y].length() != size) {
				throw new IllegalArgumentException("row " + y + " is " + rows[y].length() + " wide, not " + size);
			}
			for (int x = 0; x < size; x++) {
				cells[y * size + x] = rows[y].charAt(x) == '#';
			}
		}
		return encode(cells);
	}
}
