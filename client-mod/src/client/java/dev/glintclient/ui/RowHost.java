package dev.glintclient.ui;

import java.util.function.IntConsumer;

/**
 * What a settings row needs from the screen it is on: somewhere to drop a list of
 * choices, the keyboard to itself for a while, and the clipboard. The menu is one such
 * screen and the first-time setup another.
 */
interface RowHost {
	/** Show the list for a choice box. */
	void openDropdown(Widget owner, int boxX, int boxY, int boxW, int boxH, String[] labels, int current, IntConsumer pick);

	/** The row whose dropdown is open, or null. */
	Widget dropdownOwner();

	/** Give one widget every key until it lets go (pass null). */
	void captureKeys(Widget widget);

	String clipboard();

	void copy(String text);
}
