package dev.glintclient;

import dev.glintclient.features.TabList;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TabListTest {
	@Test
	void youGoFirstAndTheListIsCut() {
		List<String> all = List.of("ann", "bob", "me", "zed");
		assertEquals(all, TabList.arrange(all, "me"::equals, false, 80));
		assertEquals(List.of("me", "ann", "bob", "zed"), TabList.arrange(all, "me"::equals, true, 80));
		// You count toward the limit, and are in it.
		assertEquals(List.of("me", "ann"), TabList.arrange(all, "me"::equals, true, 2));
		assertEquals(List.of("ann", "bob"), TabList.arrange(all, "me"::equals, false, 2));
		// Not in the list at all: nothing moves.
		assertEquals(all, TabList.arrange(all, "nobody"::equals, true, 80));
		assertEquals(List.of(), TabList.arrange(List.<String>of(), "me"::equals, true, 10));
	}

	@Test
	void pingsGetTheirBand() {
		assertEquals(0, TabList.pingBand(2));
		assertEquals(0, TabList.pingBand(49));
		assertEquals(1, TabList.pingBand(50));
		assertEquals(2, TabList.pingBand(149));
		assertEquals(3, TabList.pingBand(150));
		assertEquals(3, TabList.pingBand(299));
		assertEquals(4, TabList.pingBand(300));
		assertEquals(4, TabList.pingBand(5000));
		assertTrue(TabList.placeholder(-1));
		assertTrue(TabList.placeholder(0));
		assertTrue(TabList.placeholder(1));
		assertFalse(TabList.placeholder(2));
	}

	@Test
	void theAnimationRunsBothWaysAndStops() {
		assertEquals(0.5f, TabList.step(0f, true, 75f, 150f), 0.0001f);
		assertEquals(1f, TabList.step(0.9f, true, 75f, 150f));
		assertEquals(0.4f, TabList.step(0.9f, false, 75f, 150f), 0.0001f);
		assertEquals(0f, TabList.step(0.1f, false, 75f, 150f));
		assertEquals(0f, TabList.ease(0f));
		assertEquals(1f, TabList.ease(1f));
		assertEquals(0.875f, TabList.ease(0.5f), 0.0001f);
		assertTrue(TabList.ease(0.2f) > 0.2f);
	}
}
