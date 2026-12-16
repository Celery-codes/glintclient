package dev.glintclient.cosmetics;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.glintclient.GlintClient;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.Setting;
import com.google.gson.JsonObject;
import dev.glintclient.cosmetics.CapeService.Account;
import dev.glintclient.cosmetics.CapeService.Cape;
import dev.glintclient.cosmetics.CapeService.Equip;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.ui.Icon;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.entity.ClientAvatarState;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.player.PlayerSkin;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;

/**
 * Glint capes on players: yours and everyone else's who chose one in the launcher.
 * The launcher records the choice with the cape service; this asks the service about
 * the players around you and swaps the cape texture when they are drawn.
 *
 * <p>A Glint cape is the game's own cape with another texture, and costs one map
 * look-up per player per frame. With "Wavy capes" on, the capes of players in view and
 * within the set distance are drawn as cloth instead ({@link CapeSim}, {@link CapeMesh});
 * everyone further away keeps the game's cape. Nothing here allocates per frame.
 */
public final class GlintCapes extends Feature {
	/** How often every visible player's choice is checked again. */
	private static final int REFRESH_TICKS = 20 * 60;
	/** How often the catalog is re-read, so new capes appear without a restart. */
	private static final int CATALOG_TICKS = 20 * 60 * 10;
	/** A cloth cape not drawn for this long starts again from rest rather than from where it was. */
	private static final int STALE_TICKS = 5;
	/** ... and after this long its simulation is dropped. */
	private static final int FORGET_TICKS = 20 * 30;
	/**
	 * Past this many blocks (squared) a cloth cape is drawn from half as many rows. At that
	 * distance the cape is a few dozen pixels tall and the two are the same picture.
	 */
	private static final double COARSE_DISTANCE_SQ = 12.0 * 12.0;
	/** How a crouching player's body leans, as the game's player model does it. */
	private static final Matrix4f CROUCH = new Matrix4f().rotationX(0.5f);
	private static final float CROUCH_DROP = 3.2f / 16f;

	/** How often the signed-in player's own record is read again while the Capes page is open. */
	private static final int ACCOUNT_TICKS = 20 * 10;

	private static GlintCapes instance;

	private final BoolSetting others = setting(new BoolSetting(
			"others", "Show other players' capes", "Turn off to see only your own Glint cape.", true));
	private final BoolSetting wavy;
	private final FloatSetting flow;
	private final FloatSetting wind;
	private final FloatSetting wave;
	private final FloatSetting wavyDistance;

	private final CapeService service = new CapeService();
	private final CapeTextures textures = new CapeTextures(service);
	private Map<String, Cape> catalog = new HashMap<>();
	private final Map<UUID, Wearer> wearers = new HashMap<>();
	/** Wearers whose cape is being simulated, for the tick. */
	private final List<Wearer> simulated = new ArrayList<>();
	/** Which wearer each render state (by entity id) draws as cloth this frame. */
	private final Int2ObjectOpenHashMap<Wearer> clothByEntity = new Int2ObjectOpenHashMap<>();
	/** Players already asked about since the last full refresh. */
	private final Set<UUID> asked = new HashSet<>();
	private final Set<UUID> wanted = new HashSet<>();
	/** Players the service says play with Glint. */
	private final Set<UUID> glintUsers = new HashSet<>();
	private boolean saidHello;
	private final CapeSim.Feel feel = new CapeSim.Feel();
	private final CapeSim.Motion motion = new CapeSim.Motion();
	// The settings, as plain values for the drawing path.
	private boolean showOthers = true;
	private boolean wavyOn;
	private double wavyDistanceSq;
	private boolean requestInFlight;
	private int ticksToRefresh;
	private int ticksToCatalog;
	private int now;

	// Shared with the launcher: the settings file, and the player's own record.
	private final CapeSettingsFile shared = new CapeSettingsFile();
	private boolean started;
	private boolean applyingShared;
	private Account account;
	private String accountNote;
	private boolean accountBusy;
	private int accountAsked = -ACCOUNT_TICKS;
	private int accountWanted = -ACCOUNT_TICKS;
	private int listRevision;
	/** A cape was put on with {@link #equipLocally}: the service's record no longer applies. */
	private boolean localOnly;
	/** Players given a cape with {@link #equipLocally}, who are not asked about again. */
	private final Set<UUID> local = new HashSet<>();
	private int ticked;

	/** What one player wears, and what is kept ready to draw it. */
	private static final class Wearer {
		Equip equip;
		/** The cape's details once known: from the catalog, or the player's own upload. */
		Cape cape;
		Identifier[] frames;
		/** The player's skin as the game has it, and that skin with each frame of the Glint cape in place. */
		PlayerSkin skin;
		PlayerSkin[] caped;
		/** Set while the cape is drawn as cloth. */
		CapeSim sim;
		CapeMesh mesh;
		AbstractClientPlayer player;
		int seen;

		Wearer(Equip equip) {
			this.equip = equip;
		}

		void forgetCape() {
			cape = null;
			frames = null;
			caped = null;
			skin = null;
		}
	}

	public GlintCapes() {
		super("glint-capes", "Glint capes", "Wear the capes from the launcher's Cosmetics page, and see other Glint players' capes.",
				Category.VISUAL, true);
		group("Wavy capes");
		wavy = setting(new BoolSetting("wavy", "Wavy capes",
				"Glint capes move like cloth instead of the game's stiff cape.", false));
		flow = setting(new FloatSetting("flow", "Flow",
				"Low is stiff and quick to settle; high is loose and trails behind.", 60f, 0f, 100f, 5f, "%"));
		wind = setting(new FloatSetting("wind", "Wind",
				"A breeze that stirs the cape even when you stand still.", 30f, 0f, 100f, 5f, "%"));
		wave = setting(new FloatSetting("wave", "Wave intensity",
				"Ripples that run down the cape as you move.", 40f, 0f, 100f, 5f, "%"));
		wavyDistance = setting(new FloatSetting("wavy-distance", "Wavy cape distance",
				"Players further away than this keep the game's stiff cape.", 32f, 8f, 96f, 4f, " blocks"));
		instance = this;
		readSettings();
	}

	@Override
	public Icon icon() {
		return Icon.CAPE;
	}

	/** The feature, for the renderer hook. Null before the mod is initialized. */
	public static GlintCapes get() {
		return instance;
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		readSettings();
		// Tell the launcher, unless this change came from it (or from loading the config).
		if (started && !applyingShared) {
			shared.changed();
		}
	}

	/** The settings shared with the launcher, under the names its side uses. */
	private JsonObject sharedSettings() {
		JsonObject json = new JsonObject();
		json.add("wavy", wavy.toJson());
		json.add("flow", flow.toJson());
		json.add("wind", wind.toJson());
		json.add("wave", wave.toJson());
		json.add("others", others.toJson());
		json.add("wavy_distance", wavyDistance.toJson());
		return json;
	}

	private void applyShared(JsonObject json) {
		applyingShared = true;
		try {
			wavy.fromJson(json.get("wavy"));
			flow.fromJson(json.get("flow"));
			wind.fromJson(json.get("wind"));
			wave.fromJson(json.get("wave"));
			others.fromJson(json.get("others"));
			wavyDistance.fromJson(json.get("wavy_distance"));
		} finally {
			applyingShared = false;
		}
	}

	/** Share the settings through this file instead of the launcher's. For tests. */
	public void shareSettingsAt(java.nio.file.Path file) {
		shared.use(file);
	}

	/** Put the sliders back as they came. The switches are left as they are. */
	public void resetLook() {
		flow.reset();
		wind.reset();
		wave.reset();
		wavyDistance.reset();
	}

	public Setting<?> settingById(String id) {
		for (Setting<?> setting : settings()) {
			if (setting.id().equals(id)) {
				return setting;
			}
		}
		throw new IllegalArgumentException("no cape setting " + id);
	}

	private void readSettings() {
		showOthers = others.get();
		wavyOn = wavy.get();
		feel.flow = flow.get() / 100f;
		feel.wind = wind.get() / 100f;
		feel.wave = wave.get() / 100f;
		wavyDistanceSq = (double) wavyDistance.get() * wavyDistance.get();
	}

	@Override
	public void tick(Minecraft minecraft) {
		now++;
		started = true;
		JsonObject fromLauncher = shared.tick(this::sharedSettings);
		if (fromLauncher != null) {
			applyShared(fromLauncher);
		}
		if (now - accountWanted <= 2 && !accountBusy && !localOnly && now - accountAsked >= ACCOUNT_TICKS) {
			fetchAccount(minecraft);
		}
		if (--ticksToCatalog <= 0) {
			ticksToCatalog = CATALOG_TICKS;
			service.catalog().whenComplete((capes, error) -> minecraft.execute(() -> {
				if (error != null) {
					GlintClient.LOG.warn("Couldn't read the Glint cape catalog: {}", error.getMessage());
					// Try again soon rather than in ten minutes.
					ticksToCatalog = REFRESH_TICKS;
				} else {
					catalog = capes;
					listRevision++;
					for (Wearer wearer : wearers.values()) {
						if (wearer.equip.custom() == null) {
							wearer.forgetCape();
						}
					}
				}
			}));
		}
		if (minecraft.level == null) {
			wearers.clear();
			simulated.clear();
			clothByEntity.clear();
			asked.clear();
			return;
		}
		CapeProfiler.enter();
		tickCloth(minecraft);
		CapeProfiler.exit();
		lookUp(minecraft);
	}

	/**
	 * Ask the service about players in view not asked about yet: what cape they wear,
	 * and whether they play with Glint (the name-tag badge). Runs from this feature's
	 * tick, and from the mod's while capes are switched off but badges are on.
	 */
	public void lookUp(Minecraft minecraft) {
		if (minecraft.level == null || minecraft.player == null) {
			asked.clear();
			return;
		}
		sayHello(minecraft);
		if (--ticksToRefresh <= 0) {
			ticksToRefresh = REFRESH_TICKS;
			asked.clear();
			// Capes put on without the service stay on: it knows nothing of them and would take them off.
			asked.addAll(local);
		}
		// Anyone not yet asked about (new arrivals, or everyone after a refresh).
		if (requestInFlight) {
			return;
		}
		List<AbstractClientPlayer> players = minecraft.level.players();
		for (int i = 0; i < players.size(); i++) {
			UUID uuid = players.get(i).getUUID();
			if (!asked.contains(uuid)) {
				wanted.add(uuid);
			}
		}
		if (wanted.isEmpty()) {
			return;
		}
		Set<UUID> asking = new HashSet<>(wanted);
		wanted.clear();
		requestInFlight = true;
		asked.addAll(asking);
		service.players(asking).whenComplete((found, error) -> minecraft.execute(() -> {
			requestInFlight = false;
			if (error != null) {
				GlintClient.LOG.warn("Couldn't look up Glint capes: {}", error.getMessage());
				asked.removeAll(asking);
				return;
			}
			for (UUID uuid : asking) {
				// With capes switched off only the badges are wanted.
				if (isEnabled()) {
					wear(uuid, found.equips().get(uuid));
				}
				if (found.glint().contains(uuid)) {
					glintUsers.add(uuid);
				} else {
					glintUsers.remove(uuid);
				}
			}
		}));
	}

	/** Once a game session, in a world: tell the service this player uses Glint, for others' badges. */
	private void sayHello(Minecraft minecraft) {
		if (saidHello) {
			return;
		}
		saidHello = true;
		User user = minecraft.getUser();
		CapeService.Player player = new CapeService.Player(user.getProfileId(), user.getName(), user.getAccessToken(), minecraft.services().sessionService());
		service.hello(player).whenComplete((done, error) -> {
			if (error != null) {
				// An offline account can't sign in; others just won't see its badge.
				GlintClient.LOG.info("Couldn't tell the Glint service this player uses Glint: {}", error.getMessage());
			}
		});
	}

	/**
	 * Whether a player plays with Glint, as far as the service has said: for the badge
	 * on their name tag. The player at this computer always does.
	 */
	public static boolean usesGlint(UUID uuid) {
		if (instance == null || uuid == null) {
			return false;
		}
		return instance.glintUsers.contains(uuid) || uuid.equals(Minecraft.getInstance().getUser().getProfileId());
	}

	/** Record what a player wears; null for nothing. */
	private void wear(UUID uuid, Equip equip) {
		Wearer wearer = wearers.get(uuid);
		if (equip == null) {
			if (wearer != null) {
				wearers.remove(uuid);
				simulated.remove(wearer);
			}
		} else if (wearer == null) {
			wearers.put(uuid, new Wearer(equip));
		} else if (!equip.equals(wearer.equip)) {
			wearer.equip = equip;
			wearer.forgetCape();
		}
	}

	/** Move every cloth cape that is being drawn along with its player. */
	private void tickCloth(Minecraft minecraft) {
		ticked = 0;
		for (int i = simulated.size() - 1; i >= 0; i--) {
			Wearer wearer = simulated.get(i);
			int unseen = now - wearer.seen;
			if (!wavyOn || unseen > FORGET_TICKS || wearer.player == null || wearer.player.isRemoved()) {
				wearer.sim = null;
				wearer.mesh = null;
				wearer.player = null;
				simulated.remove(i);
				continue;
			}
			// Out of view or too far: leave it be. It starts from rest when next drawn.
			if (unseen > 1) {
				if (unseen == STALE_TICKS) {
					wearer.sim.reset();
				}
				continue;
			}
			measure(wearer.player, minecraft.level.isThundering() ? 1f : minecraft.level.isRaining() ? 0.6f : 0f);
			wearer.sim.tick(motion, feel);
			ticked++;
		}
	}

	/**
	 * What the player's movement does to a cape this tick, measured as the game measures
	 * it for its own cape: against a point that trails a quarter of the way behind them.
	 */
	private void measure(AbstractClientPlayer player, float gust) {
		ClientAvatarState avatar = player.avatarState();
		double trailX = avatar.getInterpolatedCloakX(1f) - player.getX();
		double trailY = avatar.getInterpolatedCloakY(1f) - player.getY();
		double trailZ = avatar.getInterpolatedCloakZ(1f) - player.getZ();
		float yaw = player.yBodyRot * Mth.DEG_TO_RAD;
		// The way the player's back faces.
		double backX = Mth.sin(yaw);
		double backZ = -Mth.cos(yaw);
		motion.lean = Math.clamp((float) (trailX * backX + trailZ * backZ) * 100f, 0f, 150f);
		motion.side = Math.clamp((float) (trailX * backZ - trailZ * backX) * 100f, -40f, 40f);
		motion.flap = Math.clamp((float) trailY * 10f, -6f, 32f)
				+ Mth.sin(avatar.getInterpolatedWalkDistance(1f) * 6f) * 32f * avatar.getInterpolatedBob(1f);
		motion.turn = Mth.wrapDegrees(player.yBodyRot - player.yBodyRotO);
		double movedX = player.getX() - player.xo;
		double movedZ = player.getZ() - player.zo;
		motion.speed = (float) Math.sqrt(movedX * movedX + movedZ * movedZ);
		motion.gust = gust;
	}

	/**
	 * Called after the game has filled in a player's render state. Replaces the cape
	 * texture with the Glint cape, if the player wears one, and notes whether to draw it
	 * as cloth.
	 */
	public void apply(Avatar entity, AvatarRenderState state) {
		CapeProfiler.enter();
		swapCape(entity, state);
		CapeProfiler.exit();
	}

	private void swapCape(Avatar entity, AvatarRenderState state) {
		if (!isEnabled() || state.skin == null) {
			return;
		}
		Wearer wearer = wearers.get(entity.getUUID());
		if (wearer == null) {
			return;
		}
		if (!showOthers && entity != Minecraft.getInstance().player) {
			return;
		}
		if (wearer.frames == null && !resolve(wearer)) {
			return;
		}
		Identifier[] frames = wearer.frames;
		int frame = frames.length == 1 || wearer.cape.frameMs() <= 0
				? 0 : (int) ((System.currentTimeMillis() / wearer.cape.frameMs()) % frames.length);
		// The game hands out the same skin object until the player's skin changes, so the
		// caped copies are made once and reused.
		if (wearer.skin != state.skin || wearer.caped == null) {
			wearer.skin = state.skin;
			wearer.caped = new PlayerSkin[frames.length];
		}
		PlayerSkin caped = wearer.caped[frame];
		if (caped == null) {
			PlayerSkin skin = state.skin;
			caped = new PlayerSkin(skin.body(), new GlintCapeTexture(frames[frame]), skin.elytra(), skin.model(), skin.secure());
			wearer.caped[frame] = caped;
		}
		state.skin = caped;

		if (wavyOn && state.showCape && state.distanceToCameraSq <= wavyDistanceSq && entity instanceof AbstractClientPlayer player) {
			if (wearer.sim == null) {
				wearer.sim = new CapeSim();
				wearer.mesh = new CapeMesh();
				simulated.add(wearer);
			}
			wearer.player = player;
			wearer.seen = now;
			clothByEntity.put(state.id, wearer);
		} else if (!clothByEntity.isEmpty()) {
			clothByEntity.remove(state.id);
		}
	}

	/** Find the cape's details and textures. False while they are still on their way. */
	private boolean resolve(Wearer wearer) {
		if (wearer.cape == null) {
			Cape custom = wearer.equip.custom();
			wearer.cape = custom != null ? custom : catalog.get(wearer.equip.cape());
			if (wearer.cape == null) {
				return false;
			}
		}
		wearer.frames = textures.frames(wearer.cape);
		return wearer.frames != null;
	}

	/**
	 * Draw this player's cape as cloth, if it is one of the wavy ones. Called from the
	 * game's cape layer in place of drawing its own model, with the pose at the player
	 * model's origin. False means the game should draw its cape as usual.
	 */
	public boolean submitCloth(SubmitNodeCollector collector, AvatarRenderState state, PoseStack poseStack, RenderType renderType, int light) {
		if (!wavyOn || clothByEntity.isEmpty() || !isEnabled()) {
			return false;
		}
		Wearer wearer = clothByEntity.get(state.id);
		if (wearer == null || wearer.sim == null) {
			return false;
		}
		CapeProfiler.enter();
		// The cape hangs from the body part, which the game moves only for crouching.
		// (The layer saves and restores the pose around this call.)
		if (state.isCrouching) {
			poseStack.translate(0f, CROUCH_DROP, 0f);
			poseStack.mulPose(CROUCH);
		}
		// The render state's age carries the partial tick in its fraction.
		wearer.mesh.capture(wearer.sim, state.ageInTicks - Mth.floor(state.ageInTicks), light, state.distanceToCameraSq > COARSE_DISTANCE_SQ);
		CapeProfiler.exit();
		collector.submitCustomGeometry(poseStack, renderType, wearer.mesh);
		return true;
	}

	// ------------------------------------------------- the menu's Capes page

	/** The signed-in player's record, or null until the service has answered. */
	public Account account() {
		return account;
	}

	/** Something the player should read about their last change or the service, or null. */
	public String accountNote() {
		return accountNote;
	}

	/** A change of cape is on its way to the service. */
	public boolean accountBusy() {
		return accountBusy;
	}

	/** Changes when the capes there are to choose from change, so the page can be rebuilt. */
	public int listRevision() {
		return listRevision;
	}

	/** The capes anyone can wear, in the catalog's order. */
	public List<Cape> catalogCapes() {
		return new ArrayList<>(catalog.values());
	}

	/** A cape's first frame as a texture, or null while it is being fetched. */
	public Identifier thumbnail(Cape cape) {
		Identifier[] frames = textures.frames(cape);
		return frames == null ? null : frames[0];
	}

	/**
	 * The Capes page is on screen: keep the player's record fresh, since the launcher may
	 * change it. Called every frame the page is drawn.
	 */
	public void watchAccount() {
		accountWanted = now;
	}

	private void fetchAccount(Minecraft minecraft) {
		accountAsked = now;
		UUID self = minecraft.getUser().getProfileId();
		service.account(self).whenComplete((read, error) -> minecraft.execute(() -> {
			if (accountBusy) {
				// A change made here is on its way; its answer is the newer record.
				return;
			}
			if (error != null) {
				if (account == null) {
					accountNote = "Couldn't reach the cape service, so your capes can't be listed.";
				}
				return;
			}
			if (account == null) {
				accountNote = null;
			}
			setAccount(self, read);
		}));
	}

	private void setAccount(UUID self, Account read) {
		if (account == null || !account.capes().equals(read.capes())) {
			listRevision++;
		}
		account = read;
		wear(self, read.equip());
		asked.add(self);
	}

	/**
	 * Wear a catalog cape, one of the player's uploads ({@code cape} is {@code "custom"})
	 * or nothing (null). Shown on the player at once; put back if the service refuses.
	 */
	public void choose(Minecraft minecraft, String cape, String customId) {
		if (accountBusy || account == null) {
			return;
		}
		Account before = account;
		Account want = before.wearing(cape, customId);
		if (want.equals(before)) {
			return;
		}
		User user = minecraft.getUser();
		UUID self = user.getProfileId();
		account = want;
		wear(self, want.equip());
		asked.add(self);
		accountBusy = true;
		accountNote = null;
		CapeService.Player player = new CapeService.Player(self, user.getName(), user.getAccessToken(), minecraft.services().sessionService());
		service.equip(player, want.cape(), want.customId(), before.style()).whenComplete((saved, error) -> minecraft.execute(() -> {
			accountBusy = false;
			accountAsked = now;
			if (error != null) {
				Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
				accountNote = cause instanceof CapeService.ServiceException
						? cause.getMessage()
						: "Couldn't change your cape. Check your connection and try again.";
				GlintClient.LOG.warn("Couldn't change the Glint cape: {}", cause.toString());
				account = before;
				wear(self, before.equip());
			} else {
				setAccount(self, saved);
			}
		}));
	}

	/**
	 * Wear a cape without asking the service, for the in-game test (and for trying a
	 * cape on before the launcher has recorded it).
	 */
	public void equipLocally(UUID uuid, Equip equip) {
		wear(uuid, equip);
		asked.add(uuid);
		local.add(uuid);
		// For the player themself this stands in for their record, which would otherwise
		// be read again and take the cape off.
		if (uuid.equals(Minecraft.getInstance().getUser().getProfileId()) && equip.custom() == null) {
			localOnly = true;
			account = (account == null ? Account.EMPTY : account).wearing(equip.cape(), null);
		}
	}

	/** Whether the catalog has arrived and this cape's texture is registered. */
	public boolean textureReady(String capeId) {
		Cape cape = catalog.get(capeId);
		return cape != null && textures.frames(cape) != null;
	}

	/** How many capes were simulated as cloth in the last tick, for tests. */
	public int simulatedCapes() {
		return ticked;
	}

	/** A cape texture that points straight at one of our registered frames. */
	private record GlintCapeTexture(Identifier id) implements ClientAsset.Texture {
		@Override
		public Identifier texturePath() {
			return id;
		}
	}
}
