package dev.glintclient.features;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ChoiceSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.KeySetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.hud.HudPosition;
import dev.glintclient.hud.HudPosition.AnchorX;
import dev.glintclient.hud.HudPosition.AnchorY;
import dev.glintclient.hud.TextHudElement;
import dev.glintclient.permit.ServerPermissions;
import dev.glintclient.ui.Icon;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.util.List;
import java.util.Locale;

/**
 * A camera that flies free while the player stays where they are.
 *
 * <p>While it is on, the movement keys and the mouse steer the camera and the player
 * gets no input at all: they stand still, look where they were looking, and nothing
 * they could do reaches the server (attacking, using, picking, dropping, changing slot
 * are all swallowed, and the crosshair points at nothing). The player is still part of
 * the world, so falling and being knocked about go on as usual; they have to, or the
 * game and the server would disagree about where the player is.
 *
 * <p>One of Glint's two restricted features: free in singleplayer and on LAN, and on a
 * server only once the player has allowed it there ({@link ServerPermissions}).
 */
public final class Freecam extends TextHudElement {
	public enum Blocks {
		THROUGH("Fly through them"),
		STOPPED("Stopped by them");

		private final String label;

		Blocks(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	/** Half the width of the camera when blocks stop it. */
	private static final double HALF = 0.15;
	private static final float TURN = 0.15f;
	private static Freecam instance;

	private final KeySetting key;
	private final FloatSetting speed;
	private final FloatSetting vertical;
	private final ChoiceSetting<Blocks> blocks;
	private final BoolSetting exitOnDamage;
	private final BoolSetting showPlayer;
	private final BoolSetting indicator;

	private KeyMapping mapping;
	private boolean active;
	private Level startedIn;
	private float health;
	private double x;
	private double y;
	private double z;
	private double lastX;
	private double lastY;
	private double lastZ;
	private double velocityX;
	private double velocityY;
	private double velocityZ;
	private float yaw;
	private float pitch;
	// What the movement keys asked for this tick.
	private float forward;
	private float left;
	private float up;
	private boolean fast;
	private String line = "";
	private int lineSpeed = -1;
	private boolean showing;

	public Freecam() {
		super("freecam", "Freecam", "A free-flying camera while you stay in place. Restricted: asks before use on a server.",
				Category.QOL, false, new HudPosition(AnchorX.CENTER, AnchorY.TOP, 0, 4, 1f), 1);
		group("Freecam");
		key = setting(new KeySetting("key", "Toggle key", "Starts and stops freecam.", KeySetting.NONE));
		speed = setting(new FloatSetting("speed", "Fly speed", "Also changed with the scroll wheel while flying.", 10f, 1f, 50f, 1f, " blocks/s"));
		vertical = setting(new FloatSetting("vertical", "Up and down speed", "Jump rises, sneak sinks.", 10f, 1f, 50f, 1f, " blocks/s"));
		blocks = setting(new ChoiceSetting<>("blocks", "Blocks", "", Blocks.THROUGH));
		exitOnDamage = setting(new BoolSetting("exit-on-damage", "Stop when hurt", "Taking damage puts the camera straight back.", true));
		showPlayer = setting(new BoolSetting("show-player", "Show my player", "", true));
		indicator = setting(new BoolSetting("indicator", "Show on the HUD", "Move it in the HUD editor.", true));
		instance = this;
	}

	/** The feature, for the hooks. Null before the mod is initialized. */
	public static Freecam get() {
		return instance;
	}

	/** Whether the camera is flying free right now. The hooks ask this every time. */
	public static boolean flying() {
		Freecam freecam = instance;
		return freecam != null && freecam.active;
	}

	@Override
	public Icon icon() {
		return Icon.FREECAM;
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

	/** The toggle key, with any modifiers it needs. */
	public KeySetting key() {
		return key;
	}

	/** Tie the key setting to the game's key binding, which is also listed in Controls. */
	public void bind(KeyMapping toggle) {
		this.mapping = toggle;
	}

	/** Take the binding's current key, in case it was changed in Controls. */
	public void pull() {
		if (mapping != null) {
			key.adoptMain(mapping.saveString());
		}
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		if (setting != key || mapping == null || mapping.saveString().equals(key.main())) {
			return;
		}
		try {
			mapping.setKey(InputConstants.getKey(key.main()));
		} catch (RuntimeException e) {
			// Not a key name the game knows: leave the binding as it was.
			pull();
			return;
		}
		KeyMapping.resetMapping();
		Minecraft.getInstance().options.save();
	}

	/** The toggle key was pressed. */
	public void toggle(Minecraft minecraft) {
		if (active) {
			stop();
			return;
		}
		if (!isEnabled() || minecraft.player == null || minecraft.level == null || minecraft.player.isDeadOrDying()) {
			return;
		}
		ServerPermissions permissions = ServerPermissions.get();
		if (permissions == null || permissions.request(minecraft, () -> start(minecraft))) {
			start(minecraft);
		}
	}

	/** Start flying from where the camera is. */
	public void start(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		if (active || player == null || minecraft.level == null) {
			return;
		}
		Vec3 eye = player.getEyePosition();
		x = lastX = eye.x;
		y = lastY = eye.y;
		z = lastZ = eye.z;
		yaw = player.getYRot();
		pitch = player.getXRot();
		velocityX = velocityY = velocityZ = 0;
		forward = left = up = 0;
		startedIn = minecraft.level;
		health = player.getHealth() + player.getAbsorptionAmount();
		active = true;
	}

	/** Stop: the camera is back at the player's eyes on the next frame. */
	public void stop() {
		active = false;
		startedIn = null;
	}

	// ------------------------------------------------------------ steering

	/** What the movement keys are doing this tick: taken here instead of going to the player. */
	public void steer(float forwardImpulse, float leftImpulse, boolean jump, boolean sneak, boolean sprint) {
		forward = forwardImpulse;
		left = leftImpulse;
		up = (jump ? 1f : 0f) - (sneak ? 1f : 0f);
		fast = sprint;
	}

	/** The mouse moved: the camera turns, the player doesn't. */
	public void turn(double dx, double dy) {
		yaw += (float) dx * TURN;
		pitch = Math.clamp(pitch + (float) dy * TURN, -90f, 90f);
	}

	/** The scroll wheel changes the fly speed. */
	public void scroll(Minecraft minecraft, double amount) {
		if (amount == 0) {
			return;
		}
		speed.set(speed.get() + (amount > 0 ? 1f : -1f));
		minecraft.gui.hud.setOverlayMessage(Component.literal("Freecam speed: " + speed.display()), false);
	}

	/**
	 * How far the camera goes this tick, given how far it went last tick and what the
	 * keys ask for. It eases toward the asked speed, so starts and stops are not abrupt.
	 */
	public static double[] velocity(double[] current, float yaw, float forward, float left, float up, double speed, double vertical, boolean fast) {
		double perTick = speed / 20.0 * (fast ? 2.0 : 1.0);
		double sin = Math.sin(Math.toRadians(yaw));
		double cos = Math.cos(Math.toRadians(yaw));
		// Facing `yaw` is along (-sin, cos); left of that is (cos, sin).
		double wantX = (-sin * forward + cos * left) * perTick;
		double wantZ = (cos * forward + sin * left) * perTick;
		double wantY = up * vertical / 20.0 * (fast ? 2.0 : 1.0);
		return new double[] {
				current[0] + (wantX - current[0]) * 0.5,
				current[1] + (wantY - current[1]) * 0.5,
				current[2] + (wantZ - current[2]) * 0.5,
		};
	}

	@Override
	public void tick(Minecraft minecraft) {
		pull();
		if (!active) {
			return;
		}
		LocalPlayer player = minecraft.player;
		if (player == null || minecraft.level != startedIn || player.isDeadOrDying()) {
			// Disconnected, another dimension, or dead.
			stop();
			return;
		}
		float now = player.getHealth() + player.getAbsorptionAmount();
		if (exitOnDamage.get() && now < health) {
			stop();
			return;
		}
		health = now;
		ServerPermissions permissions = ServerPermissions.get();
		if (permissions != null && !permissions.access(minecraft).allowed()) {
			// Taken off the allowed list while flying.
			stop();
			return;
		}
		double[] moved = velocity(new double[] {velocityX, velocityY, velocityZ}, yaw, forward, left, up, speed.get(), vertical.get(), fast);
		velocityX = Math.abs(moved[0]) < 1e-4 ? 0 : moved[0];
		velocityY = Math.abs(moved[1]) < 1e-4 ? 0 : moved[1];
		velocityZ = Math.abs(moved[2]) < 1e-4 ? 0 : moved[2];
		lastX = x;
		lastY = y;
		lastZ = z;
		double dx = velocityX;
		double dy = velocityY;
		double dz = velocityZ;
		if (blocks.get() == Blocks.STOPPED && (dx != 0 || dy != 0 || dz != 0)) {
			AABB box = new AABB(x - HALF, y - HALF, z - HALF, x + HALF, y + HALF, z + HALF);
			Vec3 allowed = Entity.collideBoundingBox(CollisionContext.empty(), new Vec3(dx, dy, dz), box, minecraft.level, List.of());
			if (allowed.x != dx) {
				velocityX = 0;
			}
			if (allowed.y != dy) {
				velocityY = 0;
			}
			if (allowed.z != dz) {
				velocityZ = 0;
			}
			dx = allowed.x;
			dy = allowed.y;
			dz = allowed.z;
		}
		x += dx;
		y += dy;
		z += dz;
	}

	// ----------------------------------------------------------- the camera

	/** Where the camera is, partway through the tick. */
	public double cameraX(float partialTick) {
		return Mth.lerp(partialTick, lastX, x);
	}

	public double cameraY(float partialTick) {
		return Mth.lerp(partialTick, lastY, y);
	}

	public double cameraZ(float partialTick) {
		return Mth.lerp(partialTick, lastZ, z);
	}

	public float yaw() {
		return yaw;
	}

	public float pitch() {
		return pitch;
	}

	/** Whether the player's own model is drawn while flying. */
	public boolean showsPlayer() {
		return showPlayer.get();
	}

	// -------------------------------------------------------------- the HUD

	/** The line on the HUD right now, empty for none. */
	public String line() {
		return showing ? line : "";
	}

	@Override
	protected void update(Minecraft minecraft) {
		boolean editing = minecraft.player == null || dev.glintclient.hud.HudManager.showingOff(minecraft);
		showing = indicator.get() && (active || editing);
		if (!showing) {
			setLineCount(0);
			return;
		}
		int shown = Math.round(speed.get());
		if (shown != lineSpeed) {
			lineSpeed = shown;
			line = String.format(Locale.ROOT, "[Freecam %d b/s]", shown);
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
