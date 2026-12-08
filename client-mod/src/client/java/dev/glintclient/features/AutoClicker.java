package dev.glintclient.features;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.config.ActionSetting;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ChoiceSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.KeySetting;
import dev.glintclient.config.RulesSetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.hud.HudPosition;
import dev.glintclient.hud.HudPosition.AnchorX;
import dev.glintclient.hud.HudPosition.AnchorY;
import dev.glintclient.hud.TextHudElement;
import dev.glintclient.mixin.KeyMappingAccessor;
import dev.glintclient.permit.ServerPermissions;
import dev.glintclient.ui.Icon;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Clicks for the player: the attack button, the use button or both, so many times a
 * second or once every so many seconds.
 *
 * <p>A click is a press of the game's own attack or use binding, counted the way the
 * game counts a real one ({@code KeyMapping.click}); the game then does with it exactly
 * what it does with a press of the button, on its next tick. Nothing is sent that a
 * press would not send, reach and the attack cooldown are the game's, and nothing here
 * touches the operating system's mouse. It is not made to look human: the timing is
 * even, on purpose.
 *
 * <p>One of Glint's two restricted features: free in singleplayer and on LAN, and on a
 * server only once the player has allowed it there ({@link ServerPermissions}).
 */
public final class AutoClicker extends TextHudElement {
	public enum Clicks {
		LEFT("Left (attack)"),
		RIGHT("Right (use)"),
		BOTH("Both");

		private final String label;

		Clicks(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	public enum Pace {
		PER_SECOND("Clicks a second"),
		INTERVAL("One every so often");

		private final String label;

		Pace(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	public enum Activation {
		HOLD("While the key is held"),
		TOGGLE("The key turns it on and off"),
		ALWAYS("Always on");

		private final String label;

		Activation(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	public enum Holding {
		ANYTHING("Anything"),
		SWORD("A sword"),
		AXE("An axe"),
		TOOL("A tool"),
		BLOCK("A block"),
		FOOD("Food");

		private final String label;

		Holding(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	/**
	 * When clicks fall due. The game looks at input once a tick, so the fastest pace is
	 * one a tick, twenty a second; slower paces skip ticks evenly.
	 */
	public static final class Schedule {
		private double owed;

		public void reset() {
			owed = 0;
		}

		/** Start so that the first click comes on the first tick, not a whole gap later. */
		public void prime() {
			owed = 1;
		}

		/**
		 * One tick has passed at this many clicks a second. Returns whether a click is
		 * due now. A click that is due but held back (see {@link #hold}) stays due; it
		 * never becomes two.
		 */
		public boolean tick(double perSecond) {
			owed = Math.min(owed + perSecond / 20.0, 2.0);
			if (owed >= 1.0) {
				owed -= 1.0;
				return true;
			}
			return false;
		}

		/** The click that was due could not be made yet: it stays due. */
		public void hold() {
			owed = Math.min(owed + 1.0, 1.0);
		}
	}

	private static AutoClicker instance;

	private final ChoiceSetting<Clicks> clicks;
	private final ChoiceSetting<Pace> pace;
	private final FloatSetting perSecond;
	private final FloatSetting interval;
	private final BoolSetting cooldown;
	private final ChoiceSetting<Activation> activation;
	private final KeySetting key;
	private final BoolSetting stopAfter;
	private final FloatSetting stopMinutes;
	private final ChoiceSetting<Holding> holding;
	private final RulesSetting exceptions;
	@SuppressWarnings("unused")
	private final ActionSetting addHeld;
	private final BoolSetting indicator;
	private final KeySetting fastLeftKey;
	private final KeySetting fastRightKey;
	private final KeySetting stickyKey;

	/** Sticky clicking: off, waiting for a mouse button to be clicked, or clicking one. */
	public enum Sticky { OFF, ARMED, LEFT, RIGHT }

	private final Schedule left = new Schedule();
	private final Schedule right = new Schedule();
	private KeyMapping mapping;
	private KeyMapping fastLeftMapping;
	private KeyMapping fastRightMapping;
	private KeyMapping stickyMapping;
	private boolean toggled;
	private Sticky sticky = Sticky.OFF;
	/** The mouse button the player really pressed since the last tick (0 left, 1 right), or -1. */
	private int realPress = -1;
	/** Fast clicking is on for the attack (left) or use (right) button: holding that button clicks for you. */
	private boolean fastLeft;
	private boolean fastRight;
	/** Whether clicking was wanted last tick, to start the schedules and the timer afresh. */
	private boolean wasWanted;
	/** Whether each button was being clicked last tick, to start its schedule afresh. */
	private boolean wasLeft;
	private boolean wasRight;
	private int runTicks;
	/** The stop timer ran out; nothing more until the key is let go, pressed again, or the feature restarted. */
	private boolean timedOut;
	private boolean askedAlways;
	private boolean running;
	private boolean paused;
	private long made;
	private String line = "";
	private String lineFor = "";
	private boolean showing;
	/** The last item looked up in the exceptions, the list's state then, and the answer. */
	private Item exceptedItem;
	private int exceptedVersion;
	private boolean exceptedNow;

	public AutoClicker() {
		super("autoclicker", "Autoclicker", "Clicks for you while a key is held. Restricted: asks before use on a server.",
				Category.QOL, false, new HudPosition(AnchorX.CENTER, AnchorY.TOP, 0, 18, 1f), 1);
		group("Clicking");
		clicks = setting(new ChoiceSetting<>("clicks", "Button", "", Clicks.LEFT));
		pace = setting(new ChoiceSetting<>("pace", "Speed", "Clicks a second, or for anything slower one click every so many seconds.", Pace.PER_SECOND));
		perSecond = setting(new FloatSetting("cps", "Clicks a second", "", 10f, 1f, 20f, 1f, " CPS"));
		interval = setting(new FloatSetting("interval", "One click every", "Used when Speed is \"One every so often\".", 1f, 0.5f, 60f, 0.5f, " s"));
		cooldown = setting(new BoolSetting("cooldown", "Wait for the attack cooldown", "Left clicks only land once the attack meter is full.", true));
		group("Activation");
		activation = setting(new ChoiceSetting<>("activation", "Clicks", "It always pauses while a menu, chat or inventory is open.", Activation.HOLD));
		key = setting(new KeySetting("key", "Key", "A key or a mouse button. Click the box, then press it.", KeySetting.NONE));
		group("Fast clicks");
		fastLeftKey = setting(new KeySetting("fast-left-key", "Fast left click key",
				"Turns fast left clicking on and off. While it is on, holding the attack button clicks at the speed above.", KeySetting.NONE));
		fastRightKey = setting(new KeySetting("fast-right-key", "Fast right click key",
				"Turns fast right clicking on and off. While it is on, holding the use button clicks at the speed above.", KeySetting.NONE));
		stickyKey = setting(new KeySetting("sticky-key", "Sticky click key",
				"One key for either button: press it, then click left or right once, and that button keeps clicking. Click it again, or press the key, to stop.",
				KeySetting.NONE));
		group("Limits");
		stopAfter = setting(new BoolSetting("stop-after", "Stop by itself", "", false));
		stopMinutes = setting(new FloatSetting("stop-minutes", "Stop after", "", 10f, 1f, 120f, 1f, " min"));
		holding = setting(new ChoiceSetting<>("holding", "Only while holding", "", Holding.ANYTHING));
		group("Exceptions");
		exceptions = setting(new RulesSetting("exceptions", "Never while holding",
				"It pauses while one of these is in your main hand. An item's name (Diamond Pickaxe) or id (diamond_pickaxe).",
				false, "Item name or id", null));
		addHeld = setting(new ActionSetting("add-held", "Add an exception", "Puts what is in your main hand on the list.",
				index -> addHeld(Minecraft.getInstance()), "Add the held item"));
		group("HUD");
		indicator = setting(new BoolSetting("indicator", "Show on the HUD", "While it is clicking, with its speed. Move it in the HUD editor.", true));
		instance = this;
	}

	/** The feature, for the hooks. Null before the mod is initialized. */
	public static AutoClicker get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.CLICK;
	}

	@Override
	public String notice() {
		ServerPermissions permissions = ServerPermissions.get();
		return permissions == null ? null : permissions.note(Minecraft.getInstance());
	}

	@Override
	public String cardNote() {
		ServerPermissions permissions = ServerPermissions.get();
		return permissions == null ? null : permissions.shortNote(Minecraft.getInstance());
	}

	// ------------------------------------------------------------- the key

	/** Tie the key settings to the game's key bindings, which are also listed in Controls. */
	public void bind(KeyMapping activate, KeyMapping fastLeftToggle, KeyMapping fastRightToggle, KeyMapping stickyToggle) {
		this.mapping = activate;
		this.fastLeftMapping = fastLeftToggle;
		this.fastRightMapping = fastRightToggle;
		this.stickyMapping = stickyToggle;
	}

	/** Take the bindings' current keys, in case they were changed in Controls. */
	public void pull() {
		if (mapping != null) {
			key.adoptMain(mapping.saveString());
			fastLeftKey.adoptMain(fastLeftMapping.saveString());
			fastRightKey.adoptMain(fastRightMapping.saveString());
			stickyKey.adoptMain(stickyMapping.saveString());
		}
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		if (setting == activation) {
			toggled = false;
			timedOut = false;
			askedAlways = false;
		}
		if (mapping == null) {
			return;
		}
		if (setting == key) {
			push(key, mapping);
		} else if (setting == fastLeftKey) {
			push(fastLeftKey, fastLeftMapping);
		} else if (setting == fastRightKey) {
			push(fastRightKey, fastRightMapping);
		} else if (setting == stickyKey) {
			push(stickyKey, stickyMapping);
		}
	}

	/** Give the game's binding the setting's key (its modifiers are checked here, not by the game). */
	private static void push(KeySetting setting, KeyMapping binding) {
		if (binding.saveString().equals(setting.main())) {
			return;
		}
		try {
			binding.setKey(InputConstants.getKey(setting.main()));
		} catch (RuntimeException e) {
			// Not a key name the game knows: leave the binding as it was.
			setting.adoptMain(binding.saveString());
			return;
		}
		KeyMapping.resetMapping();
		Minecraft.getInstance().options.save();
	}

	/** Whether fast clicking is on for the left (attack) or right (use) button. */
	public boolean fastClicking(boolean leftButton) {
		return leftButton ? fastLeft : fastRight;
	}

	/** Sticky clicking's state, for tests. */
	public Sticky sticky() {
		return sticky;
	}

	/**
	 * The player really pressed a mouse button in the game (from the mouse hook; the
	 * clicks this makes never come through here). Kept for the next tick while sticky
	 * clicking is waiting for a button or clicking one.
	 */
	public void mousePressed(int button) {
		if (sticky != Sticky.OFF && (button == InputConstants.MOUSE_BUTTON_LEFT || button == InputConstants.MOUSE_BUTTON_RIGHT)) {
			realPress = button;
		}
	}

	// ------------------------------------------------------------ the tick

	/** Whether it is clicking right now. */
	public boolean running() {
		return running;
	}

	/** How many clicks it has made, for tests. */
	public long clicksMade() {
		return made;
	}

	/** The feature is switched off, or the server was left: everything starts afresh next time. */
	public void idle() {
		toggled = false;
		fastLeft = false;
		fastRight = false;
		sticky = Sticky.OFF;
		realPress = -1;
		timedOut = false;
		askedAlways = false;
		wasWanted = false;
		wasLeft = false;
		wasRight = false;
		running = false;
		paused = false;
		if (mapping != null) {
			// Presses made while it was off don't count later.
			drain(mapping);
			drain(fastLeftMapping);
			drain(fastRightMapping);
			drain(stickyMapping);
		}
	}

	private static void drain(KeyMapping binding) {
		while (binding.consumeClick()) {
			// Used up.
		}
	}

	/** Whether the main hand holds what the filter asks for. */
	public static boolean holds(Holding wanted, ItemStack stack) {
		return switch (wanted) {
			case ANYTHING -> true;
			case SWORD -> stack.is(ItemTags.SWORDS);
			case AXE -> stack.is(ItemTags.AXES);
			case TOOL -> stack.is(ItemTags.PICKAXES) || stack.is(ItemTags.AXES) || stack.is(ItemTags.SHOVELS) || stack.is(ItemTags.HOES);
			case BLOCK -> stack.getItem() instanceof BlockItem;
			case FOOD -> stack.has(DataComponents.FOOD);
		};
	}

	/** An item's name or id as the exceptions compare it: any capitals, spaces and underscores alike. */
	static String plain(String text) {
		return text == null ? "" : text.strip().toLowerCase(Locale.ROOT).replace('_', ' ');
	}

	/**
	 * Whether an exception names this item: by its whole id (minecraft:diamond_pickaxe),
	 * the id without "minecraft:" (diamond_pickaxe), or its name (Diamond Pickaxe).
	 */
	public static boolean excepted(List<String> entries, String id, String name) {
		String wholeId = plain(id);
		String shortId = wholeId.startsWith("minecraft:") ? wholeId.substring("minecraft:".length()) : wholeId;
		String plainName = plain(name);
		for (String entry : entries) {
			String wanted = plain(entry);
			if (!wanted.isEmpty() && (wanted.equals(wholeId) || wanted.equals(shortId) || wanted.equals(plainName))) {
				return true;
			}
		}
		return false;
	}

	/** Whether the stack is one the player said never to click with. Empty hands never are. */
	private boolean excepted(ItemStack stack) {
		if (stack.isEmpty() || exceptions.rules().isEmpty()) {
			return false;
		}
		Item item = stack.getItem();
		int version = exceptions.get();
		if (item != exceptedItem || version != exceptedVersion) {
			List<String> entries = new ArrayList<>();
			for (RulesSetting.Rule rule : exceptions.rules()) {
				entries.add(rule.text);
			}
			exceptedItem = item;
			exceptedVersion = version;
			exceptedNow = excepted(entries, BuiltInRegistries.ITEM.getKey(item).toString(), item.getName(stack).getString());
		}
		return exceptedNow;
	}

	/** The button on the page: put the main hand's item on the exceptions list, by id. */
	private void addHeld(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		// Nothing to add with an empty hand, outside a world, or when it is listed already.
		if (player == null || player.getMainHandItem().isEmpty() || excepted(player.getMainHandItem())) {
			return;
		}
		ItemStack stack = player.getMainHandItem();
		String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
		exceptions.add(RulesSetting.Kind.CONTAINS, id.startsWith("minecraft:") ? id.substring("minecraft:".length()) : id, "");
	}

	/** Clicks a second at the chosen pace. */
	public double rate() {
		return pace.get() == Pace.PER_SECOND ? perSecond.get() : 1.0 / interval.get();
	}

	/** How many ticks of clicking the stop timer allows, or 0 for no limit. */
	public int stopTicks() {
		return stopAfter.get() ? Math.round(stopMinutes.get() * 60f * 20f) : 0;
	}

	@Override
	public void tick(Minecraft minecraft) {
		pull();
		LocalPlayer player = minecraft.player;
		ServerPermissions permissions = ServerPermissions.get();
		if (player == null || minecraft.level == null || mapping == null || permissions == null) {
			idle();
			return;
		}
		boolean allowed = permissions.access(minecraft).allowed();
		boolean pressed = key.pressed(mapping);
		Activation mode = activation.get();
		if (pressed && mode != Activation.ALWAYS) {
			if (!allowed) {
				// On a server not decided on yet this puts the question; the key is pressed again after Allow.
				permissions.request(minecraft, () -> { });
			} else if (mode == Activation.TOGGLE) {
				toggled = !toggled;
				timedOut = false;
			}
		}
		if (fastLeftKey.pressed(fastLeftMapping)) {
			fastLeft = switchFast(minecraft, permissions, allowed, fastLeft, "left");
		}
		if (fastRightKey.pressed(fastRightMapping)) {
			fastRight = switchFast(minecraft, permissions, allowed, fastRight, "right");
		}
		int press = realPress;
		realPress = -1;
		if (stickyKey.pressed(stickyMapping)) {
			switchSticky(minecraft, permissions, allowed);
			// A key on a mouse button (Alt + Right Click) is that button's press too: it doesn't also pick the button.
			press = -1;
		}
		if (press >= 0 && sticky != Sticky.OFF && allowed) {
			pickSticky(minecraft, press == InputConstants.MOUSE_BUTTON_LEFT ? Sticky.LEFT : Sticky.RIGHT);
		}
		if (mode == Activation.ALWAYS && !allowed && !askedAlways && minecraft.gui.screen() == null) {
			// Always on has no key to press, so the question is put once, as soon as the game is in view.
			askedAlways = true;
			permissions.request(minecraft, () -> { });
		}
		boolean keyWanted = allowed && switch (mode) {
			case HOLD -> key.held(mapping);
			case TOGGLE -> toggled;
			case ALWAYS -> true;
		};
		Clicks which = clicks.get();
		// The activation key clicks the chosen button; a fast-click mode clicks its own
		// button while that button is held down by the player; sticky clicking clicks the
		// button that was clicked after its key.
		boolean keyLeft = keyWanted && which != Clicks.RIGHT;
		boolean keyRight = keyWanted && which != Clicks.LEFT;
		boolean wantLeft = keyLeft || allowed && (fastLeft && minecraft.options.keyAttack.isDown() || sticky == Sticky.LEFT);
		boolean wantRight = keyRight || allowed && (fastRight && minecraft.options.keyUse.isDown() || sticky == Sticky.RIGHT);
		boolean wanted = wantLeft || wantRight;
		if (!wanted) {
			if (mode != Activation.ALWAYS) {
				// Letting go (or switching off) clears a timer that ran out.
				timedOut = false;
			}
			wasWanted = false;
			wasLeft = false;
			wasRight = false;
			running = false;
			paused = false;
			return;
		}
		if (!wasWanted) {
			wasWanted = true;
			runTicks = 0;
		}
		// A button the key starts clicks on the first tick. One the player is pressing
		// already got its click from the press, so its first extra click waits a gap.
		if (wantLeft && !wasLeft) {
			if (keyLeft) {
				left.prime();
			} else {
				left.reset();
			}
		}
		if (wantRight && !wasRight) {
			if (keyRight) {
				right.prime();
			} else {
				right.reset();
			}
		}
		wasLeft = wantLeft;
		wasRight = wantRight;
		if (timedOut) {
			running = false;
			paused = false;
			return;
		}
		// A menu, chat or inventory is open, the window is not being played in, the camera is away, or the wrong thing is in hand.
		paused = minecraft.gui.screen() != null || minecraft.gui.overlay() != null || !minecraft.mouseHandler.isMouseGrabbed()
				|| Freecam.flying() || player.isDeadOrDying() || !holds(holding.get(), player.getMainHandItem())
				|| excepted(player.getMainHandItem());
		running = !paused;
		if (paused) {
			return;
		}
		int limit = stopTicks();
		if (limit > 0 && ++runTicks > limit) {
			timedOut = true;
			toggled = false;
			sticky = Sticky.OFF;
			running = false;
			return;
		}
		double rate = rate();
		if (wantLeft && left.tick(rate)) {
			if (cooldown.get() && player.getAttackStrengthScale(0f) < 1f) {
				left.hold();
			} else {
				press(minecraft.options.keyAttack);
			}
		}
		if (wantRight && right.tick(rate)) {
			press(minecraft.options.keyUse);
		}
	}

	/** The sticky key was pressed: start waiting for a mouse button, or stop. */
	private void switchSticky(Minecraft minecraft, ServerPermissions permissions, boolean allowed) {
		if (!allowed) {
			permissions.request(minecraft, () -> { });
			return;
		}
		if (sticky == Sticky.OFF) {
			sticky = Sticky.ARMED;
			timedOut = false;
			say(minecraft, "Sticky click: click left or right to start");
		} else {
			sticky = Sticky.OFF;
			say(minecraft, "Sticky click off");
		}
	}

	/**
	 * A mouse button was really clicked while sticky clicking waits or runs: the first
	 * click picks the button, the same button again stops, the other one switches to it.
	 */
	private void pickSticky(Minecraft minecraft, Sticky button) {
		if (sticky == button) {
			sticky = Sticky.OFF;
			say(minecraft, "Sticky click off");
			return;
		}
		sticky = button;
		timedOut = false;
		say(minecraft, "Sticky click: clicking " + (button == Sticky.LEFT ? "left" : "right") + ". Click it again to stop");
	}

	private static void say(Minecraft minecraft, String text) {
		minecraft.gui.hud.setOverlayMessage(net.minecraft.network.chat.Component.literal(text), false);
	}

	/**
	 * A fast-click key was pressed. Returns whether that mode is on now. On a server
	 * where clicking isn't allowed yet this asks first; the key is pressed again after.
	 */
	private boolean switchFast(Minecraft minecraft, ServerPermissions permissions, boolean allowed, boolean on, String button) {
		if (!allowed) {
			permissions.request(minecraft, () -> { });
			return on;
		}
		boolean now = !on;
		if (now) {
			timedOut = false;
		}
		minecraft.gui.hud.setOverlayMessage(net.minecraft.network.chat.Component.literal(
				"Fast " + button + " click " + (now ? "on: hold the button to click" : "off")), false);
		return now;
	}

	/**
	 * One press of a binding, counted as the game counts a real one, but on that binding
	 * alone. {@code KeyMapping.click} would count it for every binding on the same button,
	 * so a Glint key bound to Alt + Right Click would see each automatic right click as
	 * a press of itself and switch fast clicking back off.
	 */
	private void press(KeyMapping binding) {
		if (binding.isUnbound()) {
			return;
		}
		KeyMappingAccessor counts = (KeyMappingAccessor) binding;
		counts.glintclient$setClickCount(counts.glintclient$clickCount() + 1);
		made++;
	}

	// -------------------------------------------------------------- the HUD

	/** The line on the HUD right now, empty for none. */
	public String line() {
		return showing ? line : "";
	}

	/** The pace in words: "10 CPS", or "every 2.5 s". */
	public String paceText() {
		if (pace.get() == Pace.PER_SECOND) {
			return Math.round(perSecond.get()) + " CPS";
		}
		float seconds = interval.get();
		return "every " + (seconds == Math.round(seconds) ? Integer.toString(Math.round(seconds)) : String.format(Locale.ROOT, "%.1f", seconds)) + " s";
	}

	@Override
	protected void update(Minecraft minecraft) {
		boolean editing = minecraft.player == null || dev.glintclient.hud.HudManager.showingOff(minecraft);
		showing = indicator.get() && (running || paused && wasWanted && !timedOut || editing);
		if (!showing) {
			setLineCount(0);
			return;
		}
		String what = paused && !editing ? "paused" : paceText();
		if (!what.equals(lineFor)) {
			lineFor = what;
			line = "[Autoclicker " + what + "]";
		}
		setLineCount(1);
		setLine(0, line);
	}

	@Override
	protected void draw(GuiGraphicsExtractor graphics, Font font) {
		if (showing) {
			super.draw(graphics, font);
		}
	}
}
