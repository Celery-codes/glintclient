package dev.glintclient.notes;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads a material list as Litematica writes it out: the text file with a table drawn in
 * {@code |} and {@code +}, or the CSV. Free of game classes.
 *
 * <p>Both have the columns Item, Total, Missing and Available. The item is its name as
 * the game shows it, not its id, so whoever uses the rows has to find the item for each
 * name; the amount taken is Total, what the whole build needs.
 */
public final class Litematica {
	/** One line of a list: an item's name and how many the build needs. */
	public record Row(String name, long total) {
	}

	private Litematica() {
	}

	/** The rows of a list, in the order written. Lines that are not rows (the title, the rules, the header) are passed over. */
	public static List<Row> parse(String text) {
		List<Row> rows = new ArrayList<>();
		if (text == null) {
			return rows;
		}
		for (String raw : text.split("\\r?\\n")) {
			String line = raw.strip();
			if (line.isEmpty() || line.startsWith("+")) {
				continue;
			}
			List<String> cells = line.startsWith("|") ? table(line) : csv(line);
			if (cells.size() < 2) {
				continue;
			}
			String name = cells.get(0).strip();
			long total = number(cells.get(1));
			// The header's second cell is "Total", and a title line has no number at all.
			if (name.isEmpty() || total <= 0) {
				continue;
			}
			rows.add(new Row(name, total));
		}
		return rows;
	}

	private static List<String> table(String line) {
		List<String> cells = new ArrayList<>();
		String inner = line.substring(1, line.endsWith("|") && line.length() > 1 ? line.length() - 1 : line.length());
		for (String cell : inner.split("\\|", -1)) {
			cells.add(cell.strip());
		}
		return cells;
	}

	/** A CSV line: cells apart at commas, a cell in quotes kept whole, a doubled quote inside one a quote. */
	private static List<String> csv(String line) {
		List<String> cells = new ArrayList<>();
		StringBuilder cell = new StringBuilder();
		boolean quoted = false;
		for (int i = 0; i < line.length(); i++) {
			char c = line.charAt(i);
			if (quoted) {
				if (c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
					cell.append('"');
					i++;
				} else if (c == '"') {
					quoted = false;
				} else {
					cell.append(c);
				}
			} else if (c == '"') {
				quoted = true;
			} else if (c == ',' || c == ';' || c == '\t') {
				cells.add(cell.toString());
				cell.setLength(0);
			} else {
				cell.append(c);
			}
		}
		cells.add(cell.toString());
		return cells;
	}

	/** A whole number, or -1 if the text isn't one. Spaces and thousands separators inside it are passed over. */
	private static long number(String text) {
		String digits = text.strip().replaceAll("[\\s,.'_]", "");
		if (digits.isEmpty() || digits.length() > 12) {
			return -1;
		}
		for (int i = 0; i < digits.length(); i++) {
			if (!Character.isDigit(digits.charAt(i))) {
				return -1;
			}
		}
		return Long.parseLong(digits);
	}
}
