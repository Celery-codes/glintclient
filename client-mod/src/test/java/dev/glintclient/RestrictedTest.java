package dev.glintclient;

import dev.glintclient.config.RulesSetting;
import dev.glintclient.features.AutoClicker;
import dev.glintclient.features.Freecam;
import dev.glintclient.permit.ServerPermissions;
import dev.glintclient.permit.ServerPermissions.Access;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The permission list for restricted features, and the parts of freecam that can be worked out without the game. */
class RestrictedTest {
	private static RulesSetting list() {
		return new RulesSetting("list", "List", "", false, "Server address", null);
	}

	@Test
	void addressesAreListedOneWay() {
		assertEquals("play.example.net", ServerPermissions.key(" Play.Example.net "));
		assertEquals("play.example.net", ServerPermissions.key("play.example.net:25565"), "the usual port is left off");
		assertEquals("play.example.net:25570", ServerPermissions.key("play.example.net:25570"), "another port is another server");
		assertEquals("play.example.net", ServerPermissions.key("play.example.net."));
		assertEquals("", ServerPermissions.key(null));
	}

	@Test
	void singleplayerAndLanNeedNoAnswer() {
		ServerPermissions permissions = new ServerPermissions(list(), list());
		assertEquals(Access.LOCAL, permissions.access((String) null));
		assertTrue(Access.LOCAL.allowed());
	}

	@Test
	void aServerIsAskedAboutOnceAndTheAnswerKept() {
		RulesSetting allowed = list();
		RulesSetting never = list();
		ServerPermissions permissions = new ServerPermissions(allowed, never);
		assertEquals(Access.ASK, permissions.access("play.example.net"));
		assertFalse(Access.ASK.allowed());

		permissions.allow("Play.Example.net:25565");
		assertEquals(Access.ALLOWED, permissions.access("play.example.net"));
		assertEquals(1, allowed.rules().size());
		assertEquals("play.example.net", allowed.rules().get(0).text);
		permissions.allow("play.example.net");
		assertEquals(1, allowed.rules().size(), "listed once");
		assertEquals(Access.ASK, permissions.access("other.example.net"), "each server by itself");

		permissions.never("play.example.net");
		assertEquals(Access.NEVER, permissions.access("play.example.net"));
		assertTrue(allowed.rules().isEmpty(), "never takes it off the allowed list");
		assertEquals(1, never.rules().size());
		permissions.allow("play.example.net");
		assertEquals(Access.ALLOWED, permissions.access("play.example.net"));
		assertTrue(never.rules().isEmpty(), "and allow takes it off the never list");
	}

	@Test
	void notNowLastsUntilTheServerIsLeft() {
		ServerPermissions permissions = new ServerPermissions(list(), list());
		permissions.notNow("play.example.net");
		assertEquals(Access.NOT_NOW, permissions.access("play.example.net"));
		assertFalse(Access.NOT_NOW.allowed());
		assertEquals(Access.ASK, permissions.access("other.example.net"));
		permissions.left();
		assertEquals(Access.ASK, permissions.access("play.example.net"), "asked again next visit");
	}

	@Test
	void theListsCanBeEditedByHand() {
		RulesSetting allowed = list();
		RulesSetting never = list();
		ServerPermissions permissions = new ServerPermissions(allowed, never);
		allowed.add();
		allowed.setText(0, "MC.Example.org:25565");
		assertEquals(Access.ALLOWED, permissions.access("mc.example.org"), "typed any way");
		never.add();
		never.setText(0, "mc.example.org");
		assertEquals(Access.NEVER, permissions.access("mc.example.org"), "in both lists, never wins");
		allowed.remove(0);
		never.remove(0);
		assertEquals(Access.ASK, permissions.access("mc.example.org"), "removed, it is undecided again");
	}

	@Test
	void theCameraEasesTowardWhatTheKeysAsk() {
		double[] still = {0, 0, 0};
		// Facing south (yaw 0) is +z; forward at 10 blocks a second is half a block a tick.
		double[] first = Freecam.velocity(still, 0f, 1f, 0f, 0f, 10, 10, false);
		assertEquals(0.0, first[0], 1e-9);
		assertEquals(0.25, first[2], 1e-9, "half way to full speed in the first tick");
		double[] second = Freecam.velocity(first, 0f, 1f, 0f, 0f, 10, 10, false);
		assertEquals(0.375, second[2], 1e-9);
		// Facing west (yaw 90) is -x.
		double[] west = Freecam.velocity(still, 90f, 1f, 0f, 0f, 10, 10, false);
		assertEquals(-0.25, west[0], 1e-9);
		assertEquals(0.0, west[2], 1e-9);
		// Left of south is east, +x.
		double[] left = Freecam.velocity(still, 0f, 0f, 1f, 0f, 10, 10, false);
		assertEquals(0.25, left[0], 1e-9);
		// Up, at its own speed; sprint doubles both.
		double[] up = Freecam.velocity(still, 0f, 0f, 0f, 1f, 10, 4, false);
		assertEquals(0.1, up[1], 1e-9);
		double[] fast = Freecam.velocity(still, 0f, 1f, 0f, 1f, 10, 4, true);
		assertEquals(0.5, fast[2], 1e-9);
		assertEquals(0.2, fast[1], 1e-9);
		// Keys let go: it slows instead of stopping dead.
		double[] slowing = Freecam.velocity(second, 0f, 0f, 0f, 0f, 10, 10, false);
		assertEquals(0.1875, slowing[2], 1e-9);
	}

	private static int clicksIn(AutoClicker.Schedule schedule, double perSecond, int ticks) {
		int clicks = 0;
		for (int i = 0; i < ticks; i++) {
			if (schedule.tick(perSecond)) {
				clicks++;
			}
		}
		return clicks;
	}

	@Test
	void clicksFallDueAtAnEvenPace() {
		AutoClicker.Schedule schedule = new AutoClicker.Schedule();
		assertEquals(200, clicksIn(schedule, 20, 200), "twenty a second is one a tick");
		schedule.reset();
		assertEquals(100, clicksIn(schedule, 10, 200));
		schedule.reset();
		assertEquals(10, clicksIn(schedule, 1, 200));
		schedule.reset();
		assertEquals(2, clicksIn(schedule, 1.0 / 60.0, 2400), "one a minute, for two minutes");
		// Evenly: at ten a second, every other tick.
		schedule.reset();
		boolean first = schedule.tick(10);
		boolean second = schedule.tick(10);
		boolean third = schedule.tick(10);
		boolean fourth = schedule.tick(10);
		assertTrue(first != second && second != third && third != fourth, "never two in a row, never two gaps in a row");
		// Started: the first click comes at once, not a gap later.
		schedule.prime();
		assertTrue(schedule.tick(1), "the first click of a slow pace is immediate");
		assertEquals(0, clicksIn(schedule, 1, 18), "and the next a second after");
		assertEquals(1, clicksIn(schedule, 1, 2));
	}

	@Test
	void aClickHeldBackStaysDueButNeverBecomesTwo() {
		AutoClicker.Schedule schedule = new AutoClicker.Schedule();
		schedule.prime();
		assertTrue(schedule.tick(10));
		// The attack meter is not full for five ticks: held back each time.
		for (int i = 0; i < 5; i++) {
			schedule.hold();
			assertTrue(schedule.tick(10), "still due");
		}
		// Made at last: the pace carries on, with no burst to catch up.
		assertTrue(clicksIn(schedule, 10, 20) <= 11, "no backlog");
	}

	@Test
	void exceptionsNameAnItemByIdOrName() {
		java.util.List<String> list = java.util.List.of("diamond_pickaxe", " Fishing Rod ", "othermod:wand", "");
		assertTrue(AutoClicker.excepted(list, "minecraft:diamond_pickaxe", "Diamond Pickaxe"), "the id without minecraft:");
		assertTrue(AutoClicker.excepted(list, "minecraft:fishing_rod", "Fishing Rod"), "the name, spaces around it aside");
		assertTrue(AutoClicker.excepted(list, "othermod:wand", "Wand"), "another mod's item by its whole id");
		assertTrue(AutoClicker.excepted(java.util.List.of("MINECRAFT:Bow"), "minecraft:bow", "Bow"), "capitals don't matter");
		assertTrue(AutoClicker.excepted(java.util.List.of("diamond pickaxe"), "minecraft:diamond_pickaxe", "Spitzhacke"),
				"the id with spaces, in any language");
		assertFalse(AutoClicker.excepted(list, "minecraft:diamond_sword", "Diamond Sword"));
		assertFalse(AutoClicker.excepted(list, "minecraft:pickaxe", "Pickaxe"), "the whole name, not a part of it");
		assertFalse(AutoClicker.excepted(java.util.List.of(), "minecraft:bow", "Bow"));
		assertFalse(AutoClicker.excepted(java.util.List.of("wand"), "othermod:wand", "Magic Wand"), "another mod's id needs its prefix");
	}

	@Test
	void theAutoclickerDeclaresItsSettings() {
		AutoClicker clicker = new AutoClicker();
		assertFalse(clicker.isEnabled(), "off until turned on");
		assertFalse(clicker.running());
		assertEquals(10.0, clicker.rate(), 1e-9, "ten clicks a second to start with");
		assertEquals("10 CPS", clicker.paceText());
		assertEquals(0, clicker.stopTicks(), "no stop timer unless asked for");
		assertTrue((Boolean) clicker.find("cooldown").get(), "waits for the attack cooldown unless told not to");
		assertTrue(clicker.find("key").persisted(), "kept so a combination's modifiers survive a restart");

		((dev.glintclient.config.ChoiceSetting<?>) clicker.find("pace")).select(1);
		((dev.glintclient.config.FloatSetting) clicker.find("interval")).set(2.5f);
		assertEquals(0.4, clicker.rate(), 1e-9, "one every two and a half seconds");
		assertEquals("every 2.5 s", clicker.paceText());
		((dev.glintclient.config.FloatSetting) clicker.find("interval")).set(60f);
		assertEquals("every 60 s", clicker.paceText());
		((dev.glintclient.config.BoolSetting) clicker.find("stop-after")).set(true);
		((dev.glintclient.config.FloatSetting) clicker.find("stop-minutes")).set(2f);
		assertEquals(2400, clicker.stopTicks(), "two minutes of ticks");
	}

	@Test
	void freecamDeclaresItsSettings() {
		Freecam freecam = new Freecam();
		assertFalse(freecam.isEnabled(), "off until turned on");
		assertFalse(Freecam.flying());
		assertTrue((Boolean) freecam.find("exit-on-damage").get(), "stops when hurt unless told not to");
		assertTrue(freecam.find("key").persisted(), "kept so a combination's modifiers survive a restart");
		freecam.turn(100, 1000);
		assertEquals(15f, freecam.yaw(), 1e-4);
		assertEquals(90f, freecam.pitch(), 1e-4, "it can't look past straight down");
	}
}
