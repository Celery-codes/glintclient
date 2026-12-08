package dev.glintclient.features;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.win32.StdCallLibrary;
import dev.glintclient.GlintClient;

import java.util.Locale;

/**
 * Puts a picture on the system clipboard. The game runs Java without a desktop
 * (headless), so Java's own clipboard cannot take images; on Windows this goes to the
 * system directly, through the JNA library the game ships. Elsewhere it says it can't,
 * and the caller saves a file instead.
 */
public final class ImageClipboard {
	private static final int CF_DIB = 8;
	private static final int GMEM_MOVEABLE = 2;
	private static final int HEADER = 40;

	private interface User32 extends StdCallLibrary {
		boolean OpenClipboard(Pointer window);

		boolean EmptyClipboard();

		Pointer SetClipboardData(int format, Pointer memory);

		boolean CloseClipboard();

		boolean IsClipboardFormatAvailable(int format);
	}

	private interface Kernel32 extends StdCallLibrary {
		Pointer GlobalAlloc(int flags, long bytes);

		Pointer GlobalLock(Pointer memory);

		boolean GlobalUnlock(Pointer memory);

		Pointer GlobalFree(Pointer memory);
	}

	private static User32 user32;
	private static Kernel32 kernel32;

	private ImageClipboard() {
	}

	public static boolean supported() {
		return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
	}

	/**
	 * Copy a picture, given as rows of ARGB pixels from the top. Returns whether it is
	 * now on the clipboard.
	 */
	public static boolean copy(int[] argb, int width, int height) {
		if (!supported() || width <= 0 || height <= 0 || argb.length < width * height) {
			return false;
		}
		try {
			if (user32 == null) {
				user32 = Native.load("user32", User32.class);
				kernel32 = Native.load("kernel32", Kernel32.class);
			}
			// A device-independent bitmap: a 40-byte header, then the rows from the bottom up.
			long size = HEADER + (long) width * height * 4;
			Pointer memory = kernel32.GlobalAlloc(GMEM_MOVEABLE, size);
			if (memory == null) {
				return false;
			}
			Pointer data = kernel32.GlobalLock(memory);
			if (data == null) {
				kernel32.GlobalFree(memory);
				return false;
			}
			data.setInt(0, HEADER);
			data.setInt(4, width);
			data.setInt(8, height);
			data.setShort(12, (short) 1);
			data.setShort(14, (short) 32);
			data.setInt(16, 0);
			data.setInt(20, width * height * 4);
			data.setInt(24, 0);
			data.setInt(28, 0);
			data.setInt(32, 0);
			data.setInt(36, 0);
			int[] row = new int[width];
			for (int y = 0; y < height; y++) {
				int from = (height - 1 - y) * width;
				for (int x = 0; x < width; x++) {
					// Fully opaque: many programs show a see-through pasted picture as black.
					row[x] = argb[from + x] | 0xFF000000;
				}
				data.write(HEADER + (long) y * width * 4, row, 0, width);
			}
			kernel32.GlobalUnlock(memory);
			if (!user32.OpenClipboard(null)) {
				kernel32.GlobalFree(memory);
				return false;
			}
			try {
				user32.EmptyClipboard();
				// From here the clipboard owns the memory.
				if (user32.SetClipboardData(CF_DIB, memory) == null) {
					kernel32.GlobalFree(memory);
					return false;
				}
			} finally {
				user32.CloseClipboard();
			}
			return true;
		} catch (RuntimeException | LinkageError e) {
			GlintClient.LOG.warn("Couldn't put a picture on the clipboard", e);
			return false;
		}
	}

	/** Whether the clipboard holds a picture right now, for tests. */
	public static boolean holdsImage() {
		try {
			return supported() && user32 != null && user32.IsClipboardFormatAvailable(CF_DIB);
		} catch (RuntimeException | LinkageError e) {
			return false;
		}
	}
}
