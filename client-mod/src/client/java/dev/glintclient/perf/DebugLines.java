package dev.glintclient.perf;

import net.minecraft.client.gui.components.debug.DebugScreenDisplayer;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * What one entry of the F3 screen wrote, in order: a kind, where it went, and the text.
 * It passes everything on as it is written, and can write it all again later.
 */
public final class DebugLines implements DebugScreenDisplayer {
	private static final int PRIORITY = 0;
	private static final int LINE = 1;
	private static final int GROUP_LINE = 2;
	private static final int GROUP_LINES = 3;

	public int tick = -1;
	public final List<Object> what = new ArrayList<>();
	public DebugScreenDisplayer to;

	@Override
	public void addPriorityLine(String line) {
		what.add(PRIORITY);
		what.add(null);
		what.add(line);
		to.addPriorityLine(line);
	}

	@Override
	public void addLine(String line) {
		what.add(LINE);
		what.add(null);
		what.add(line);
		to.addLine(line);
	}

	@Override
	public void addToGroup(Identifier group, Collection<String> lines) {
		List<String> copy = new ArrayList<>(lines);
		what.add(GROUP_LINES);
		what.add(group);
		what.add(copy);
		to.addToGroup(group, copy);
	}

	@Override
	public void addToGroup(Identifier group, String line) {
		what.add(GROUP_LINE);
		what.add(group);
		what.add(line);
		to.addToGroup(group, line);
	}

	@SuppressWarnings("unchecked")
	public void again(DebugScreenDisplayer displayer) {
		for (int i = 0; i < what.size(); i += 3) {
			switch ((Integer) what.get(i)) {
				case PRIORITY -> displayer.addPriorityLine((String) what.get(i + 2));
				case LINE -> displayer.addLine((String) what.get(i + 2));
				case GROUP_LINE -> displayer.addToGroup((Identifier) what.get(i + 1), (String) what.get(i + 2));
				default -> displayer.addToGroup((Identifier) what.get(i + 1), (Collection<String>) what.get(i + 2));
			}
		}
	}
}
