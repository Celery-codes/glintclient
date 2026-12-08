package dev.glintclient.ui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.config.SoundsSetting;
import dev.glintclient.theme.Theme;
import net.minecraft.client.input.KeyEvent;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The row for a {@link SoundsSetting}: a search box and buttons for the whole list, the
 * presets, and then every sound under its heading with a volume bar and buttons to mute
 * it, play it and put it back. Headings open and close; searching opens them all and
 * shows only what matches.
 *
 * <p>There are well over a thousand sounds, so only the lines in view are drawn.
 */
final class SoundList extends Rows.Row {
	private static final int PAD = 8;
	private static final int LINE = 15;
	private static final int BOX_HEIGHT = 14;
	private static final int SEARCH_WIDTH = 120;
	private static final int NAME_WIDTH = 96;
	private static final int TRACK = 64;
	private static final int PERCENT = 30;
	private static final int BUTTON = 12;
	private static final int GAP = 3;
	private static final int LIMIT = 40;
	private static final int NO_BOX = 0;
	private static final int SEARCH = 1;
	private static final int PRESET = 2;

	/** One line of the list: a heading, or a sound under it. */
	private record Line(boolean heading, String group, String id, String label, int count) {
	}

	private final RowHost menu;
	private final SoundsSetting setting;
	private final List<Line> lines = new ArrayList<>();
	private final Set<String> open = new HashSet<>();
	private List<String> presets = List.of();
	private String filter = "";
	private boolean changedOnly;
	private String presetName = "";
	/** Which box has the keyboard, and what is being typed in it. */
	private int box = NO_BOX;
	private StringBuilder typing;
	/** The sound whose bar is being dragged, or null. */
	private String dragging;
	private boolean listed;
	private int listedFor = -1;
	private int resetWidth;
	private int changedWidth;
	private int saveWidth;
	private int loadWidth;

	SoundList(RowHost menu, SoundsSetting setting) {
		super(setting);
		this.menu = menu;
		this.setting = setting;
	}

	@Override
	int controlWidth() {
		return 0;
	}

	// ------------------------------------------------------------------ listing

	private void relist() {
		listed = true;
		listedFor = setting.get();
		presets = setting.presetNames();
		lines.clear();
		String wanted = filter.toLowerCase(Locale.ROOT).strip();
		boolean searching = !wanted.isEmpty() || changedOnly;
		Map<String, List<Line>> groups = new LinkedHashMap<>();
		List<String> ids = setting.ids();
		// Sounds that are set but that the game no longer has (a mod taken out) are still listed, so they can be put back.
		for (String id : setting.changes().keySet()) {
			if (!ids.contains(id)) {
				ids.add(id);
			}
		}
		Map<String, List<Line>> sorted = new java.util.TreeMap<>();
		for (String id : ids) {
			String label = SoundsSetting.label(id);
			if (changedOnly && !setting.changed(id)) {
				continue;
			}
			if (!wanted.isEmpty() && !label.toLowerCase(Locale.ROOT).contains(wanted) && !id.contains(wanted)) {
				continue;
			}
			String group = SoundsSetting.heading(id);
			sorted.computeIfAbsent(group, key -> new ArrayList<>()).add(new Line(false, group, id, label, 0));
		}
		groups.putAll(sorted);
		for (Map.Entry<String, List<Line>> group : groups.entrySet()) {
			lines.add(new Line(true, group.getKey(), null, group.getKey(), group.getValue().size()));
			if (searching || open.contains(group.getKey())) {
				lines.addAll(group.getValue());
			}
		}
	}

	// ----------------------------------------------------------------- geometry

	private int barY() {
		return y + base + 2;
	}

	private int resetAllX() {
		return x + PAD + SEARCH_WIDTH + 8;
	}

	private int changedX() {
		return resetAllX() + resetWidth + 4;
	}

	private int presetY() {
		return barY() + BOX_HEIGHT + 4;
	}

	private int saveX() {
		return x + PAD + SEARCH_WIDTH + 8;
	}

	private int presetLineY(int index) {
		return presetY() + BOX_HEIGHT + 3 + index * LINE;
	}

	private int listY() {
		return presetLineY(presets.size()) + 4;
	}

	private int lineY(int index) {
		return listY() + index * LINE;
	}

	private int resetX() {
		return right() - BUTTON;
	}

	private int playX() {
		return resetX() - GAP - BUTTON;
	}

	private int muteX() {
		return playX() - GAP - BUTTON;
	}

	private int percentX() {
		return muteX() - GAP - PERCENT;
	}

	private int trackX() {
		return percentX() - 4 - TRACK;
	}

	private int presetDeleteX() {
		return right() - BUTTON;
	}

	private int presetLoadX() {
		return presetDeleteX() - GAP - loadWidth;
	}

	@Override
	void refresh(Canvas c) {
		if (resetWidth == 0) {
			resetWidth = c.font.width("Reset all") + 12;
			changedWidth = c.font.width("Changed only") + 12;
			saveWidth = c.font.width("Save preset") + 12;
			loadWidth = c.font.width("Load") + 12;
		}
		// Anything changed from outside (a preset loaded, a reset) shows straight away; a bar being dragged doesn't relist.
		if (!listed || listedFor != setting.get() && (changedOnly || dragging == null && presetsChanged())) {
			relist();
		}
		listedFor = setting.get();
		h = listY() - y + Math.max(1, lines.size()) * LINE + 4;
	}

	private boolean presetsChanged() {
		return !presets.equals(setting.presetNames());
	}

	// ------------------------------------------------------------------ drawing

	private void button(Canvas c, boolean hovered, String label, int left, int top, int width, boolean lit) {
		boolean over = hovered && inside(c.mouseX, c.mouseY, left, top, width, BOX_HEIGHT);
		c.round(left, top, width, BOX_HEIGHT, 1, lit ? Theme.ACCENT : over ? Theme.BORDER : Theme.RAISED);
		c.outline(left, top, width, BOX_HEIGHT, 1, Theme.BORDER);
		c.textCentered(label, left + width / 2, top + 3, lit ? Theme.ON_ACCENT : Theme.TEXT);
	}

	private void textBox(Canvas c, int which, String value, String hint, int left, int top, int width) {
		boolean editing = box == which;
		c.round(left, top, width, BOX_HEIGHT, 1, Theme.BG);
		c.outline(left, top, width, BOX_HEIGHT, 1, editing ? Theme.ACCENT : Theme.BORDER);
		if (value.isEmpty() && !editing) {
			c.text(hint, left + 5, top + 3, Theme.FAINT);
		} else {
			String caret = editing && System.currentTimeMillis() / 400 % 2 == 0 ? "_" : "";
			c.text(Canvas.fit(c.font, value, width - 16) + caret, left + 5, top + 3, Theme.TEXT);
		}
	}

	private void small(Canvas c, boolean hovered, String label, int left, int top, int fill, int text) {
		boolean over = hovered && inside(c.mouseX, c.mouseY, left, top + 1, BUTTON, BUTTON);
		c.round(left, top + 1, BUTTON, BUTTON, 1, over ? Theme.BORDER : fill);
		c.textCentered(label, left + BUTTON / 2 + 1, top + 3, text);
	}

	@Override
	void control(Canvas c, boolean hovered) {
		int barY = barY();
		textBox(c, SEARCH, filter, "Search", x + PAD, barY, SEARCH_WIDTH);
		button(c, hovered, "Reset all", resetAllX(), barY, resetWidth, false);
		button(c, hovered, "Changed only", changedX(), barY, changedWidth, changedOnly);

		int presetY = presetY();
		textBox(c, PRESET, presetName, "Preset name", x + PAD, presetY, SEARCH_WIDTH);
		button(c, hovered, "Save preset", saveX(), presetY, saveWidth, false);
		for (int i = 0; i < presets.size(); i++) {
			int top = presetLineY(i);
			c.text(Canvas.fit(c.font, presets.get(i), presetLoadX() - 8 - (x + PAD)), x + PAD, top + 4, Theme.TEXT);
			boolean overLoad = hovered && inside(c.mouseX, c.mouseY, presetLoadX(), top, loadWidth, BOX_HEIGHT - 1);
			c.round(presetLoadX(), top, loadWidth, BOX_HEIGHT - 1, 1, overLoad ? Theme.BORDER : Theme.RAISED);
			c.textCentered("Load", presetLoadX() + loadWidth / 2, top + 3, Theme.TEXT);
			small(c, hovered, "x", presetDeleteX(), top, Theme.RAISED, Theme.MUTED);
		}

		if (lines.isEmpty()) {
			c.text(changedOnly && filter.isBlank() ? "Nothing is changed." : "Nothing matches.", x + PAD, lineY(0) + 4, Theme.FAINT);
			return;
		}
		// Only the lines in view: the first and last index that the page's window can show.
		int first = Math.max(0, (c.clipTop - listY()) / LINE);
		int last = Math.min(lines.size() - 1, (c.clipBottom - listY()) / LINE);
		for (int i = first; i <= last; i++) {
			Line line = lines.get(i);
			int top = lineY(i);
			boolean over = hovered && c.mouseY >= top && c.mouseY < top + LINE;
			if (line.heading()) {
				if (over) {
					c.rect(x + 3, top, w - 6, LINE, Theme.RAISED);
				}
				boolean shown = !filter.isBlank() || changedOnly || open.contains(line.group());
				c.text(shown ? "-" : "+", x + PAD, top + 4, Theme.ACCENT);
				c.text(line.label(), x + PAD + 10, top + 4, Theme.TEXT);
				c.textRight(Integer.toString(line.count()), right(), top + 4, Theme.FAINT);
				continue;
			}
			sound(c, hovered, over, line, top);
		}
	}

	private void sound(Canvas c, boolean hovered, boolean over, Line line, int top) {
		String id = line.id();
		boolean muted = setting.muted(id);
		boolean changed = setting.changed(id);
		float volume = setting.volume(id);
		if (over) {
			c.rect(x + 3, top, w - 6, LINE, Theme.RAISED);
		}
		int trackX = trackX();
		int nameRoom = trackX - 8 - (x + PAD + 10);
		// Hovered, a sound says its id, which is what the search also matches.
		c.text(Canvas.fit(c.font, over ? id : line.label(), nameRoom), x + PAD + 10, top + 4, muted ? Theme.FAINT : changed ? Theme.TEXT : Theme.MUTED);

		int trackY = top + LINE / 2;
		int filled = Math.round(volume / SoundsSetting.MAX_VOLUME * TRACK);
		c.rect(trackX, trackY, TRACK, 2, Theme.BORDER);
		c.rect(trackX, trackY, filled, 2, muted ? Theme.FAINT : Theme.ACCENT);
		// A notch at 100%.
		c.rect(trackX + TRACK / 2, trackY - 1, 1, 4, Theme.FAINT);
		c.round(trackX + filled - 2, trackY - 3, 4, 8, 1, id.equals(dragging) ? Theme.ACCENT_HOVER : Theme.TEXT);
		c.textRight(muted ? "Muted" : Math.round(volume * 100) + "%", percentX() + PERCENT, top + 4, changed ? Theme.TEXT : Theme.MUTED);

		small(c, hovered, "M", muteX(), top, muted ? Theme.DANGER : Theme.BG, muted ? Theme.TEXT : Theme.MUTED);
		small(c, hovered, ">", playX(), top, Theme.BG, Theme.MUTED);
		if (changed) {
			small(c, hovered, "x", resetX(), top, Theme.BG, Theme.MUTED);
		}
	}

	// -------------------------------------------------------------------- input

	private void type(int which) {
		box = which;
		typing = new StringBuilder(which == SEARCH ? filter : presetName);
		menu.captureKeys(this);
	}

	private void stopTyping() {
		if (box != NO_BOX) {
			box = NO_BOX;
			typing = null;
			menu.captureKeys(null);
		}
	}

	private void setFilter(String text) {
		filter = text;
		relist();
	}

	private void savePreset() {
		if (setting.savePreset(presetName)) {
			presetName = "";
			relist();
		}
	}

	private void setFromMouse(String id, double mouseX) {
		setting.setVolume(id, (float) ((mouseX - trackX()) / TRACK) * SoundsSetting.MAX_VOLUME);
	}

	@Override
	boolean mouseDown(double mouseX, double mouseY, int button) {
		int barY = barY();
		int presetY = presetY();
		if (inside(mouseX, mouseY, x + PAD, barY, SEARCH_WIDTH, BOX_HEIGHT)) {
			if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
				setFilter("");
			}
			type(SEARCH);
			return true;
		}
		if (inside(mouseX, mouseY, x + PAD, presetY, SEARCH_WIDTH, BOX_HEIGHT)) {
			type(PRESET);
			return true;
		}
		stopTyping();
		if (inside(mouseX, mouseY, resetAllX(), barY, resetWidth, BOX_HEIGHT)) {
			setting.resetAll();
			relist();
			UiSounds.next(UiSounds.Effect.REMOVE);
			return true;
		}
		if (inside(mouseX, mouseY, changedX(), barY, changedWidth, BOX_HEIGHT)) {
			changedOnly = !changedOnly;
			relist();
			UiSounds.toggled(changedOnly);
			return true;
		}
		if (inside(mouseX, mouseY, saveX(), presetY, saveWidth, BOX_HEIGHT)) {
			savePreset();
			UiSounds.next(UiSounds.Effect.CONFIRM);
			return true;
		}
		for (int i = 0; i < presets.size(); i++) {
			int top = presetLineY(i);
			if (inside(mouseX, mouseY, presetLoadX(), top, loadWidth, BOX_HEIGHT - 1)) {
				setting.loadPreset(presets.get(i));
				relist();
				UiSounds.next(UiSounds.Effect.SELECT);
				return true;
			}
			if (inside(mouseX, mouseY, presetDeleteX(), top + 1, BUTTON, BUTTON)) {
				setting.deletePreset(presets.get(i));
				relist();
				UiSounds.next(UiSounds.Effect.REMOVE);
				return true;
			}
		}
		int index = (int) Math.floor((mouseY - lineY(0)) / LINE);
		if (mouseY < lineY(0) || index < 0 || index >= lines.size()) {
			return false;
		}
		Line line = lines.get(index);
		if (line.heading()) {
			if (!open.remove(line.group())) {
				open.add(line.group());
			}
			relist();
			UiSounds.folded(!open.contains(line.group()));
			return true;
		}
		String id = line.id();
		if (mouseX >= resetX() && mouseX < resetX() + BUTTON) {
			setting.reset(id);
			UiSounds.next(UiSounds.Effect.REMOVE);
		} else if (mouseX >= playX() && mouseX < playX() + BUTTON) {
			setting.play(id);
		} else if (mouseX >= muteX() && mouseX < muteX() + BUTTON) {
			setting.setMuted(id, !setting.muted(id));
			UiSounds.toggled(!setting.muted(id));
		} else if (mouseX >= trackX() - 3 && mouseX < trackX() + TRACK + 3) {
			if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
				setting.setVolume(id, 1f);
			} else {
				dragging = id;
				setFromMouse(id, mouseX);
			}
		}
		return true;
	}

	@Override
	void mouseDrag(double mouseX, double mouseY) {
		if (dragging != null) {
			setFromMouse(dragging, mouseX);
		}
	}

	@Override
	void mouseUp() {
		dragging = null;
	}

	@Override
	boolean keyDown(KeyEvent event) {
		if (box == NO_BOX) {
			if (event.isSelection()) {
				type(SEARCH);
				return true;
			}
			return false;
		}
		if (event.isEscape()) {
			stopTyping();
		} else if (event.isConfirmation()) {
			boolean preset = box == PRESET;
			stopTyping();
			if (preset) {
				savePreset();
			}
		} else if (event.input() == InputConstants.KEY_BACKSPACE) {
			if (typing.length() > 0) {
				typing.setLength(typing.length() - 1);
				typedInto();
			}
		}
		return true;
	}

	private void typedInto() {
		if (box == SEARCH) {
			setFilter(typing.toString());
		} else {
			presetName = typing.toString();
		}
	}

	@Override
	void typed(String text) {
		int limit = box == PRESET ? SoundsSetting.MAX_PRESET_NAME : LIMIT;
		if (typing != null && typing.length() + text.length() <= limit) {
			typing.append(text);
			typedInto();
		}
	}

	@Override
	void blur() {
		box = NO_BOX;
		typing = null;
	}

	@Override
	int[] part(String name) {
		switch (name) {
			case "search":
				return new int[] {x + PAD, barY(), SEARCH_WIDTH, BOX_HEIGHT};
			case "reset-all":
				return new int[] {resetAllX(), barY(), resetWidth, BOX_HEIGHT};
			case "changed":
				return new int[] {changedX(), barY(), changedWidth, BOX_HEIGHT};
			case "preset-name":
				return new int[] {x + PAD, presetY(), SEARCH_WIDTH, BOX_HEIGHT};
			case "preset-save":
				return new int[] {saveX(), presetY(), saveWidth, BOX_HEIGHT};
			default:
				break;
		}
		int colon = name.indexOf(':');
		if (colon < 0) {
			return null;
		}
		String what = name.substring(0, colon);
		String which = name.substring(colon + 1);
		if (what.startsWith("preset-")) {
			int index = presets.indexOf(which);
			if (index < 0) {
				return null;
			}
			int top = presetLineY(index);
			return what.equals("preset-load") ? new int[] {presetLoadX(), top, loadWidth, BOX_HEIGHT - 1} : new int[] {presetDeleteX(), top + 1, BUTTON, BUTTON};
		}
		for (int i = 0; i < lines.size(); i++) {
			Line line = lines.get(i);
			int top = lineY(i);
			if (line.heading()) {
				if (what.equals("group") && line.group().equals(which)) {
					return new int[] {x, top, w, LINE};
				}
				continue;
			}
			if (!line.id().equals(which)) {
				continue;
			}
			return switch (what) {
				case "slider" -> new int[] {trackX(), top + 2, TRACK, LINE - 4};
				case "mute" -> new int[] {muteX(), top + 1, BUTTON, BUTTON};
				case "play" -> new int[] {playX(), top + 1, BUTTON, BUTTON};
				case "reset" -> setting.changed(which) ? new int[] {resetX(), top + 1, BUTTON, BUTTON} : null;
				case "line" -> new int[] {x, top, w, LINE};
				default -> null;
			};
		}
		return null;
	}

	/** How many lines the list has now (headings and the sounds shown), for tests. */
	int lineCount() {
		return lines.size();
	}
}
