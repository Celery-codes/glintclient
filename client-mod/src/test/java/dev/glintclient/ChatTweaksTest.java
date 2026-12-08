package dev.glintclient;

import com.google.gson.JsonElement;
import dev.glintclient.config.RulesSetting;
import dev.glintclient.config.RulesSetting.Kind;
import dev.glintclient.features.Chat;
import dev.glintclient.features.ChatTweaks;
import dev.glintclient.features.ChatTweaks.Clock;
import dev.glintclient.features.ChatTweaks.Compactor;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The rules list setting and the parts of chat tweaks that can be worked out without the game. */
class ChatTweaksTest {
	private static RulesSetting rules(boolean kinds, String extra) {
		return new RulesSetting("rules", "Rules", "", kinds, "Text", extra);
	}

	@Test
	void rulesMatchByKind() {
		RulesSetting rules = rules(true, null);
		int[] changes = {0};
		rules.onChange(() -> changes[0]++);
		assertFalse(rules.matchesAny("anything"), "an empty list matches nothing");
		int first = rules.add();
		assertFalse(rules.matchesAny("anything"), "an empty rule matches nothing");
		rules.setText(first, "SPAM");
		assertTrue(rules.matchesAny("buy my spam now"), "contains, in any case");
		rules.setKind(first, Kind.STARTS_WITH);
		assertFalse(rules.matchesAny("buy my spam now"));
		assertTrue(rules.matchesAny("Spam for sale"));
		rules.add(Kind.REGEX, "^\\[Ad\\] .*\\d+ coins$", "");
		assertTrue(rules.matchesAny("[Ad] selling for 50 coins"));
		assertFalse(rules.matchesAny("[ad] selling for 50 coins"), "a regex is used as written");
		assertEquals(4, changes[0]);
		rules.setText(first, "Spam");
		assertEquals(5, changes[0]);
		rules.setText(first, "Spam");
		assertEquals(5, changes[0], "no change, no save");
	}

	@Test
	void aBrokenRegexMatchesNothingAndSaysSo() {
		RulesSetting rules = rules(true, null);
		rules.add(Kind.REGEX, "(unclosed", "");
		assertFalse(rules.rules().get(0).valid());
		assertFalse(rules.matchesAny("(unclosed"));
		rules.setKind(0, Kind.CONTAINS);
		assertTrue(rules.rules().get(0).valid());
		assertTrue(rules.matchesAny("an (unclosed bracket"), "as plain text the signs mean themselves");
	}

	@Test
	void rulesSurviveSavingAndBadFiles() {
		RulesSetting rules = rules(true, "Replace with");
		rules.add(Kind.STARTS_WITH, ":gg:", "good game");
		rules.add(Kind.REGEX, "a+", "b");
		JsonElement saved = rules.toJson();

		RulesSetting loaded = rules(true, "Replace with");
		loaded.fromJson(saved);
		assertEquals(2, loaded.rules().size());
		assertEquals(Kind.STARTS_WITH, loaded.rules().get(0).kind);
		assertEquals(":gg:", loaded.rules().get(0).text);
		assertEquals("good game", loaded.rules().get(0).extra);
		assertEquals(Kind.REGEX, loaded.rules().get(1).kind);

		loaded.fromJson(com.google.gson.JsonParser.parseString("\"nonsense\""));
		assertEquals(2, loaded.rules().size(), "the wrong shape is ignored");
		loaded.fromJson(com.google.gson.JsonParser.parseString("[{\"kind\":\"sideways\",\"text\":\"x\"},{\"text\":5},7]"));
		assertEquals(1, loaded.rules().size(), "entries without a text are skipped");
		assertEquals(Kind.CONTAINS, loaded.rules().get(0).kind, "an unknown kind becomes contains");

		loaded.reset();
		assertTrue(loaded.rules().isEmpty(), "reset empties the list");

		RulesSetting plain = rules(false, null);
		plain.add(Kind.REGEX, "a.c", "ignored");
		assertEquals(Kind.CONTAINS, plain.rules().get(0).kind, "a list without kinds only has contains");
		assertFalse(plain.matchesAny("abc"));
		for (int i = 0; i < 100; i++) {
			plain.add();
		}
		assertEquals(RulesSetting.MAX_RULES, plain.rules().size());
	}

	@Test
	void namedRulesBelongTogether() {
		RulesSetting tabs = new RulesSetting("tabs", "Tabs", "", true, "Text", "Sent with", "Tab name");
		tabs.add(Kind.CONTAINS, "[Trade]", "", "Trade");
		tabs.add(Kind.STARTS_WITH, "WTS", "/tc", "trade");
		tabs.add(Kind.CONTAINS, "joined", "", "Joins");
		tabs.add(Kind.CONTAINS, "nameless", "", "");
		assertEquals(List.of("Trade", "Joins"), tabs.names(), "each name once, in order, whatever its case");
		assertTrue(tabs.matchesNamed("Trade", "wts diamonds"));
		assertTrue(tabs.matchesNamed("Trade", "a [trade] offer"));
		assertFalse(tabs.matchesNamed("Trade", "Steve joined"));
		assertFalse(tabs.matchesNamed("Nobody", "wts diamonds"));
		assertEquals("/tc", tabs.extraOf("Trade"), "the first second-text given for the name");
		assertEquals("", tabs.extraOf("Joins"));

		RulesSetting loaded = new RulesSetting("tabs", "Tabs", "", true, "Text", "Sent with", "Tab name");
		loaded.fromJson(tabs.toJson());
		assertEquals(List.of("Trade", "Joins"), loaded.names());
		loaded.setName(2, "Trade");
		assertEquals(List.of("Trade"), loaded.names());
	}

	@Test
	void whatIsSentHasShortcutsAliasesAndThePrefix() {
		RulesSetting shortcuts = rules(false, "Becomes");
		shortcuts.add(Kind.CONTAINS, ":gg:", "good game");
		shortcuts.add(Kind.CONTAINS, "", "never");
		assertEquals("well, good game all", Chat.expand("well, :gg: all", shortcuts.rules()));
		assertEquals("/msg Steve :gg:", Chat.expand("/msg Steve :gg:", shortcuts.rules()), "commands are left alone");

		RulesSetting aliases = rules(false, "Command");
		aliases.add(Kind.CONTAINS, "/h", "/home");
		aliases.add(Kind.CONTAINS, "gm", "gamemode creative");
		assertEquals("/home", Chat.alias("/h", aliases.rules()));
		assertEquals("/home base", Chat.alias("/H base", aliases.rules()), "what follows is kept");
		assertEquals("/gamemode creative", Chat.alias("/gm", aliases.rules()), "the slash is optional in the list");
		assertEquals("/help", Chat.alias("/help", aliases.rules()), "only the whole command word");
		assertEquals("h", Chat.alias("h", aliases.rules()), "chat is not a command");

		assertEquals("/tc hello", Chat.prefixed("hello", " /tc "));
		assertEquals("hello", Chat.prefixed("hello", ""));
		assertEquals("/home", Chat.prefixed("/home", "/tc"), "a command is sent as typed");
	}

	@Test
	void chatDeclaresItsSettings() {
		Chat chat = new Chat();
		assertFalse(chat.isEnabled(), "off until turned on");
		assertFalse(chat.showsTabs());
		assertEquals("typed :gg:", chat.outgoing("typed :gg:"), "switched off, nothing is changed");
		assertEquals(0x80123456, chat.backgroundColor(0x80123456), "nor the background");
		assertFalse(chat.find("width").persisted(), "the sizes are the game's own options");
		assertTrue(chat.find("background").persisted());
		chat.enabled.set(true);
		assertFalse(chat.showsTabs(), "no tabs made yet");
		// Half faded, at the game's default half opacity: the chosen color at half its own opacity.
		((dev.glintclient.config.ColorSetting) chat.find("background")).set(0xC0203040);
		assertEquals(0x60203040, chat.backgroundColor(0x40000000));
		assertEquals(0xC0203040, chat.backgroundColor(0x80000000));
	}

	@Test
	void rangesSayWhereARuleMatches() {
		RulesSetting rules = rules(true, null);
		rules.add(Kind.CONTAINS, "ab", "");
		List<int[]> ranges = new ArrayList<>();
		rules.rules().get(0).ranges("ab cAB", ranges);
		assertEquals(2, ranges.size());
		assertEquals(0, ranges.get(0)[0]);
		assertEquals(2, ranges.get(0)[1]);
		assertEquals(4, ranges.get(1)[0]);
	}

	@Test
	void ownNameIsHighlightedOnlyWhenSomeoneElseSaysIt() {
		List<int[]> ranges = new ArrayList<>();
		ChatTweaks.nameRanges("<Alex> hello there", "Alex", ranges);
		assertTrue(ranges.isEmpty(), "the sender part is skipped");
		ChatTweaks.nameRanges("<Steve> hello alex, and Alex!", "Alex", ranges);
		assertEquals(2, ranges.size(), "in any case");
		assertEquals(14, ranges.get(0)[0]);
		ranges.clear();
		ChatTweaks.nameRanges("<Steve> Alexander is a name", "Alex", ranges);
		assertTrue(ranges.isEmpty(), "only as a whole word");
		ChatTweaks.nameRanges("Alex joined the game", "Alex", ranges);
		assertEquals(1, ranges.size(), "without a sender the whole message counts");
		ranges.clear();
		ChatTweaks.nameRanges("[VIP] Alex: hi", "Alex", ranges);
		assertTrue(ranges.isEmpty());
		ChatTweaks.nameRanges("anything", "", ranges);
		assertTrue(ranges.isEmpty());
	}

	@Test
	void theSendersNameIsFoundApartFromWhatTheySaid() {
		java.util.function.Predicate<String> online = name -> name.equals("Steve") || name.equals("Alex_2");
		int[] name = ChatTweaks.senderRange("<Steve> hello Alex_2", online);
		assertEquals(1, name[0]);
		assertEquals(6, name[1]);
		name = ChatTweaks.senderRange("[VIP] Alex_2: hi", online);
		assertEquals("Alex_2", "[VIP] Alex_2: hi".substring(name[0], name[1]), "a rank in front is passed over");
		assertEquals(null, ChatTweaks.senderRange("Steve joined the game", online), "no sign, no sender");
		assertEquals(null, ChatTweaks.senderRange("[Server] Restart: soon", online), "not a player");
		assertEquals(null, ChatTweaks.senderRange("hello: Steve", online), "a name after the sign is something said");

		ChatTweaks tweaks = new ChatTweaks();
		assertFalse(tweaks.keepsChat(), "switched off, the game empties the chat as usual");
		tweaks.enabled.set(true);
		assertTrue(tweaks.keepsChat());
		assertFalse((Boolean) tweaks.find("name-color-on").get(), "name colors are off until turned on");
	}

	@Test
	void timestampsInEachFormat() {
		LocalTime time = LocalTime.of(14, 5, 9);
		assertEquals("[14:05]", ChatTweaks.stamp(Clock.H24, time));
		assertEquals("[14:05:09]", ChatTweaks.stamp(Clock.H24_SECONDS, time));
		assertEquals("[2:05 PM]", ChatTweaks.stamp(Clock.H12, time));
		assertEquals("[2:05:09 PM]", ChatTweaks.stamp(Clock.H12_SECONDS, time));
		assertEquals("[12:00 AM]", ChatTweaks.stamp(Clock.H12, LocalTime.MIDNIGHT));
	}

	/** A chat that is just a set of numbered messages. */
	private static final class FakeChat {
		final Set<Integer> shown = new HashSet<>();
		final Compactor<Integer> compactor = new Compactor<>();
		int next;

		int say(String text, boolean consecutiveOnly) {
			int count = compactor.next(text, consecutiveOnly, shown::remove);
			shown.add(next);
			compactor.added(next++);
			return count;
		}
	}

	@Test
	void repeatsStackAndReplaceTheEarlierCopy() {
		FakeChat chat = new FakeChat();
		assertEquals(1, chat.say("hi", false));
		assertEquals(2, chat.say("hi", false));
		assertEquals(1, chat.say("other", false));
		assertEquals(3, chat.say("hi", false), "not only in a row");
		assertEquals(2, chat.shown.size(), "one copy of each is left");
		assertEquals(2, chat.say("other", false));
	}

	@Test
	void onlyInARowStopsAtTheLastMessage() {
		FakeChat chat = new FakeChat();
		assertEquals(1, chat.say("hi", true));
		assertEquals(2, chat.say("hi", true));
		assertEquals(1, chat.say("other", true));
		assertEquals(1, chat.say("hi", true), "something else was said in between");
		assertEquals(2, chat.say("hi", true));
		assertEquals(3, chat.shown.size());
	}

	@Test
	void aCopyTheChatNoLongerHasStartsAgain() {
		FakeChat chat = new FakeChat();
		chat.say("hi", false);
		chat.say("hi", false);
		chat.shown.clear();
		assertEquals(1, chat.say("hi", false), "the chat was cleared");
		assertEquals(2, chat.say("hi", false));
	}

	@Test
	void chatTweaksDeclaresItsSettings() {
		ChatTweaks tweaks = new ChatTweaks();
		assertFalse(tweaks.isEnabled(), "off until turned on");
		assertEquals(100, tweaks.historyLimit(100), "switched off, the game's own limit");
		tweaks.enabled.set(true);
		assertEquals(500, tweaks.historyLimit(100));
		assertTrue(tweaks.find("filters") instanceof RulesSetting);
		assertTrue(tweaks.find("words") instanceof RulesSetting);
	}
}
