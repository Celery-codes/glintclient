package dev.glintclient;

import com.google.gson.JsonObject;
import dev.glintclient.config.ConfigStore;
import dev.glintclient.config.GridCode;
import dev.glintclient.config.GridSetting;
import dev.glintclient.feature.FeatureRegistry;
import dev.glintclient.features.Crosshair;
import dev.glintclient.features.HitColor;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CrosshairTest {
	private static final int CELLS = Crosshair.SIZE * Crosshair.SIZE;

	@Test
	void codesRoundTrip() {
		Random random = new Random(7);
		for (int round = 0; round < 50; round++) {
			boolean[] cells = new boolean[CELLS];
			for (int i = 0; i < CELLS; i++) {
				cells[i] = random.nextBoolean();
			}
			String code = GridCode.encode(cells);
			assertEquals(41, code.length(), "a 15 by 15 drawing is a short code");
			assertArrayEquals(cells, GridCode.decode(code, CELLS));
			assertArrayEquals(cells, GridCode.decode("  " + code + "\n", CELLS), "spaces around a pasted code don't matter");
		}
	}

	@Test
	void badCodesAreRefused() {
		String good = GridCode.encode(new boolean[CELLS]);
		assertNull(GridCode.decode(null, CELLS));
		assertNull(GridCode.decode("", CELLS));
		assertNull(GridCode.decode("hello", CELLS));
		assertNull(GridCode.decode(good.substring(2), CELLS), "the prefix is required");
		assertNull(GridCode.decode(good + "AA", CELLS), "too long");
		assertNull(GridCode.decode(good.substring(0, 30), CELLS), "too short");
		assertNull(GridCode.decode("GX!!!", CELLS), "not base 64");
		assertNull(GridCode.decode(good, 16 * 16), "a drawing of another size");
		// The last byte has room for seven bits that no drawing uses.
		assertNull(GridCode.decode(good.substring(0, 40) + "_", CELLS));
	}

	@Test
	void presetsAreDistinctDrawings() {
		Set<String> names = new HashSet<>();
		Set<String> codes = new HashSet<>();
		for (GridSetting.Preset preset : Crosshair.PRESETS) {
			boolean[] cells = GridCode.decode(preset.code(), CELLS);
			assertNotNull(cells, preset.name());
			int lit = 0;
			for (boolean cell : cells) {
				lit += cell ? 1 : 0;
			}
			assertTrue(lit > 0, preset.name() + " draws something");
			assertTrue(names.add(preset.name()), "two presets called " + preset.name());
			assertTrue(codes.add(preset.code()), preset.name() + " repeats another preset");
		}
	}

	@Test
	void gridSettingPaintsAndKeepsOnlyValidCodes() {
		GridSetting grid = new GridSetting("shape", "Shape", "", Crosshair.SIZE, Crosshair.PRESETS[0].code(), Crosshair.PRESETS);
		int[] changes = {0};
		grid.onChange(() -> changes[0]++);

		assertFalse(grid.cell(0, 0));
		grid.paint(0, 0, true);
		assertTrue(grid.cell(0, 0));
		assertEquals(1, changes[0]);
		grid.paint(0, 0, true);
		grid.paint(-1, 3, true);
		grid.paint(15, 3, true);
		assertEquals(1, changes[0], "painting a cell the same, or off the grid, changes nothing");

		String before = grid.get();
		assertFalse(grid.offer("not a code"));
		grid.set("also not a code");
		assertEquals(before, grid.get());

		assertTrue(grid.offer(" " + Crosshair.PRESETS[2].code() + " "));
		assertEquals(Crosshair.PRESETS[2].code(), grid.get());
		grid.clear();
		for (boolean cell : grid.cells()) {
			assertFalse(cell);
		}
	}

	@Test
	void outlineSurroundsTheDrawing() {
		boolean[] dot = new boolean[CELLS];
		dot[7 * Crosshair.SIZE + 7] = true;
		assertEquals(0xFFFFFFFF, Crosshair.pixel(dot, true, 7, 7));
		assertEquals(0xFF000000, Crosshair.pixel(dot, true, 6, 6));
		assertEquals(0xFF000000, Crosshair.pixel(dot, true, 8, 7));
		assertEquals(0, Crosshair.pixel(dot, true, 9, 7));
		assertEquals(0, Crosshair.pixel(dot, false, 6, 6), "no outline unless asked for");

		// A cell on the edge is outlined in the texture's margin.
		boolean[] corner = new boolean[CELLS];
		corner[0] = true;
		assertEquals(0xFF000000, Crosshair.pixel(corner, true, -1, -1));
		assertEquals(0, Crosshair.pixel(corner, true, -2, 0));
	}

	@Test
	void crosshairSettingsSurviveTheConfigFile() {
		FeatureRegistry registry = new FeatureRegistry();
		Crosshair crosshair = registry.register(new Crosshair());
		ConfigStore store = new ConfigStore(java.nio.file.Path.of("unused.json"), registry);
		crosshair.enabled.set(true);
		crosshair.shape.set(Crosshair.PRESETS[4].code());
		JsonObject saved = store.toJson();

		FeatureRegistry second = new FeatureRegistry();
		Crosshair loaded = second.register(new Crosshair());
		new ConfigStore(java.nio.file.Path.of("unused.json"), second).apply(saved);
		assertTrue(loaded.isEnabled());
		assertEquals(Crosshair.PRESETS[4].code(), loaded.shape.get());

		// A hand-edited file with nonsense for the shape keeps the default.
		saved.getAsJsonObject("features").getAsJsonObject("crosshair").getAsJsonObject("settings").addProperty("shape", "???");
		FeatureRegistry third = new FeatureRegistry();
		Crosshair fallback = third.register(new Crosshair());
		new ConfigStore(java.nio.file.Path.of("unused.json"), third).apply(saved);
		assertEquals(Crosshair.PRESETS[0].code(), fallback.shape.get());
	}

	@Test
	void hitColorOverlayPixels() {
		// The game's own red, 30% strong, is what the default color writes.
		assertEquals(0xB2FF0000, HitColor.pixel(0x4DFF0000, 0));
		// Full strength keeps none of the entity's own color; none keeps all of it.
		assertEquals(0x0000FF00, HitColor.pixel(0xFF00FF00, 0));
		assertEquals(0xFF00FF00, HitColor.pixel(0x0000FF00, 0));
		// The fade runs from the full tint toward none.
		int last = -1;
		for (int step = 0; step < HitColor.STEPS; step++) {
			int kept = HitColor.pixel(0xFF3366FF, step) >>> 24;
			assertTrue(kept > last, "step " + step + " is weaker than the one before");
			assertEquals(0x3366FF, HitColor.pixel(0xFF3366FF, step) & 0xFFFFFF);
			last = kept;
		}
	}

	@Test
	void hitColorFadeSteps() {
		assertEquals(0, HitColor.step(0f, 10f));
		assertEquals(8, HitColor.step(5f, 10f));
		assertEquals(15, HitColor.step(9.99f, 10f));
		assertEquals(15, HitColor.step(12f, 10f));
		assertEquals(8, HitColor.step(1f, 2f), "a short tint fades over its own length");
	}
}
