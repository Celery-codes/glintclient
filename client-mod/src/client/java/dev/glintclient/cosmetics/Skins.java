package dev.glintclient.cosmetics;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;
import dev.glintclient.GlintClient;
import dev.glintclient.mixin.SkinTextureDownloaderInvoker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * The player's own skin, changed from inside the game: the skins saved in the Glint
 * launcher (the same folder, so a skin added in either shows in both), putting one on
 * through Minecraft's profile service, and the account's Minecraft capes.
 *
 * <p>A change shows on the title screen and on the player's own figure at once: the
 * picture just uploaded is drawn in place of the one the game looked up at start. Other
 * players see it as they always have, when they next load the skin.
 */
public final class Skins {
	/** A skin in the launcher's library. {@code id} is the SHA-1 of its PNG. */
	public record Saved(String id, String name, boolean slim, long addedAt) {
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final int MAX_BYTES = 1024 * 1024;
	private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
		Thread thread = new Thread(runnable, "Glint skins");
		thread.setDaemon(true);
		return thread;
	});
	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();

	private static SkinApi api = new SkinApi();
	private static Path folder = defaultFolder();
	private static Supplier<PlayerSkin> lookedUp;
	/** The skin and cape chosen here since the game started; null parts are as the game looked them up. */
	private static Identifier wornBody;
	private static PlayerModelType wornModel;
	private static boolean capeChanged;
	private static ClientAsset.Texture wornCape;
	private static PlayerSkin patchedFrom;
	private static PlayerSkin patched;

	private static List<Saved> saved = List.of();
	private static long savedStamp = Long.MIN_VALUE;
	private static final Map<String, Identifier> textures = new HashMap<>();
	private static final Map<String, Identifier> capeTextures = new HashMap<>();
	private static String wornId;
	private static boolean busy;
	private static String note;
	private static boolean noteIsProblem;
	private static SkinApi.Profile profile;
	private static boolean profileAsked;
	private static int changes;

	private Skins() {
	}

	// ------------------------------------------------------------ the skin worn

	/** The player's skin as it should be drawn now. Never null once the game has a profile. */
	public static Supplier<PlayerSkin> mine() {
		return Skins::current;
	}

	private static PlayerSkin current() {
		Minecraft minecraft = Minecraft.getInstance();
		if (lookedUp == null) {
			lookedUp = minecraft.getSkinManager().createLookup(minecraft.getGameProfile(), false);
		}
		return patch(lookedUp.get());
	}

	/** {@code skin} with what was chosen here laid over it. */
	private static PlayerSkin patch(PlayerSkin skin) {
		if (skin == null || wornBody == null && !capeChanged) {
			return skin;
		}
		if (patchedFrom != skin) {
			patchedFrom = skin;
			patched = new PlayerSkin(
					wornBody == null ? skin.body() : new ClientAsset.ResourceTexture(wornBody, wornBody),
					capeChanged ? wornCape : skin.cape(),
					capeChanged ? wornCape : skin.elytra(),
					wornBody == null ? skin.model() : wornModel,
					skin.secure());
		}
		return patched;
	}

	/** In a world: the player's own figure wears what was chosen here. */
	public static void apply(Avatar entity, AvatarRenderState state) {
		if ((wornBody != null || capeChanged) && state.skin != null && entity == Minecraft.getInstance().player) {
			state.skin = patch(state.skin);
		}
	}

	private static void changed() {
		patchedFrom = null;
		changes++;
	}

	/** Goes up whenever the list of skins, what is worn, or the account's capes change. */
	public static int changes() {
		return changes;
	}

	// ------------------------------------------------------------- the library

	private static Path defaultFolder() {
		String own = System.getProperty("glintclient.skins");
		if (own != null && !own.isBlank()) {
			return Path.of(own);
		}
		// The launcher keeps its files beside the folder it shares with the game.
		String shared = System.getProperty("glintclient.shared");
		if (shared != null && !shared.isBlank()) {
			Path root = Path.of(shared).toAbsolutePath().getParent();
			if (root != null) {
				return root.resolve("meta").resolve("skin-library");
			}
		}
		return net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("glint-skins");
	}

	/** Use another folder and profile service. For tests. */
	public static void use(Path libraryFolder, SkinApi service) {
		folder = libraryFolder;
		api = service;
		savedStamp = Long.MIN_VALUE;
		profile = null;
		profileAsked = false;
		note = null;
		wornId = null;
	}

	public static Path folder() {
		return folder;
	}

	/** The saved skins, newest first. Read again when the launcher (or this) changes the list. */
	public static List<Saved> saved() {
		Path index = folder.resolve("library.json");
		long stamp;
		try {
			stamp = Files.exists(index) ? Files.getLastModifiedTime(index).toMillis() : 0L;
		} catch (IOException e) {
			stamp = 0L;
		}
		if (stamp != savedStamp) {
			savedStamp = stamp;
			saved = stamp == 0L ? List.of() : read(index);
			changes++;
		}
		return saved;
	}

	static List<Saved> read(Path index) {
		List<Saved> list = new ArrayList<>();
		try {
			JsonObject json = JsonParser.parseString(Files.readString(index)).getAsJsonObject();
			for (JsonElement element : json.getAsJsonArray("skins")) {
				JsonObject skin = element.getAsJsonObject();
				String id = skin.get("id").getAsString();
				if (id.matches("[0-9a-f]{40}")) {
					list.add(new Saved(id, skin.has("name") ? skin.get("name").getAsString() : "Skin",
							skin.has("slim") && skin.get("slim").getAsBoolean(), skin.has("added_at") ? skin.get("added_at").getAsLong() : 0L));
				}
			}
		} catch (IOException | RuntimeException e) {
			GlintClient.LOG.warn("Couldn't read the saved skins at {}", index, e);
		}
		list.sort(Comparator.comparingLong(Saved::addedAt).reversed());
		return List.copyOf(list);
	}

	/**
	 * Add a PNG to the library, as the launcher would. Returns what went wrong in words, or
	 * null when it is saved (or was there already).
	 */
	public static String add(Path file) {
		byte[] png;
		try {
			if (Files.size(file) > MAX_BYTES) {
				return "That file is too big for a skin.";
			}
			png = Files.readAllBytes(file);
		} catch (IOException e) {
			return "Couldn't read that file.";
		}
		boolean slim;
		try (NativeImage image = NativeImage.read(png)) {
			if (image.getWidth() != 64 || image.getHeight() != 64 && image.getHeight() != 32) {
				return "A skin has to be 64x64 pixels (or 64x32); this one is " + image.getWidth() + "x" + image.getHeight() + ".";
			}
			// A skin drawn for slim arms leaves the fourth column of the arm empty.
			slim = image.getHeight() == 64 && (image.getPixel(54, 20) >>> 24) == 0;
		} catch (IOException | RuntimeException e) {
			return "That file isn't a PNG image.";
		}
		String id = sha1(png);
		String name = file.getFileName().toString();
		name = name.toLowerCase(java.util.Locale.ROOT).endsWith(".png") ? name.substring(0, name.length() - 4) : name;
		name = name.isBlank() ? "Skin" : name.length() > 40 ? name.substring(0, 40) : name;
		try {
			Files.createDirectories(folder);
			Path index = folder.resolve("library.json");
			JsonObject json = Files.exists(index) ? JsonParser.parseString(Files.readString(index)).getAsJsonObject() : new JsonObject();
			JsonArray skins = json.has("skins") && json.get("skins").isJsonArray() ? json.getAsJsonArray("skins") : new JsonArray();
			for (JsonElement element : skins) {
				if (id.equals(element.getAsJsonObject().get("id").getAsString())) {
					return null;
				}
			}
			Files.write(folder.resolve(id + ".png"), png);
			JsonObject entry = new JsonObject();
			entry.addProperty("id", id);
			entry.addProperty("name", name);
			entry.addProperty("slim", slim);
			entry.addProperty("added_at", System.currentTimeMillis() / 1000L);
			skins.add(entry);
			json.add("skins", skins);
			// Whole or not at all: the launcher reads this file too.
			Path fresh = folder.resolve("library.json.tmp");
			Files.writeString(fresh, GSON.toJson(json), StandardCharsets.UTF_8);
			Files.move(fresh, index, StandardCopyOption.REPLACE_EXISTING);
			savedStamp = Long.MIN_VALUE;
			return null;
		} catch (IOException | RuntimeException e) {
			GlintClient.LOG.warn("Couldn't save a skin to {}", folder, e);
			return "Couldn't save that skin.";
		}
	}

	private static String sha1(byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	/** A saved skin as a texture (64x64, the game's layout), or null if its file can't be read. On the game's thread. */
	public static Identifier texture(Saved skin) {
		if (textures.containsKey(skin.id())) {
			return textures.get(skin.id());
		}
		Identifier id = null;
		try {
			NativeImage image = SkinTextureDownloaderInvoker.glint$process(NativeImage.read(Files.readAllBytes(folder.resolve(skin.id() + ".png"))), skin.name());
			if (image != null) {
				id = GlintClient.id("skins/" + skin.id());
				Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(() -> "glint saved skin " + skin.id(), image));
			}
		} catch (IOException | RuntimeException e) {
			GlintClient.LOG.warn("Couldn't read the saved skin {}", skin.id(), e);
		}
		textures.put(skin.id(), id);
		return id;
	}

	// ------------------------------------------------------------- changing it

	/** Which saved skin was put on here since the game started, or null. */
	public static String wornId() {
		return wornId;
	}

	public static boolean busy() {
		return busy;
	}

	/** The last thing worth telling the player: that a change is saved, or why it wasn't. */
	public static String note() {
		return note;
	}

	public static boolean noteIsProblem() {
		return noteIsProblem;
	}

	private static void say(String text, boolean problem) {
		note = text;
		noteIsProblem = problem;
		changes++;
	}

	private static <T> void run(Supplier<T> work, java.util.function.Consumer<T> done) {
		Minecraft minecraft = Minecraft.getInstance();
		busy = true;
		say(null, false);
		CompletableFuture.supplyAsync(work, WORKER).whenComplete((result, error) -> minecraft.execute(() -> {
			busy = false;
			if (error != null) {
				Throwable cause = error.getCause() != null ? error.getCause() : error;
				if (!(cause instanceof SkinApi.Refused)) {
					GlintClient.LOG.warn("A skin or cape change failed", cause);
				}
				say(cause instanceof SkinApi.Refused ? cause.getMessage() : "That didn't work. Try again.", true);
			} else {
				done.accept(result);
			}
		}));
	}

	/** Put a saved skin on: sent to Minecraft, and shown here as soon as Minecraft accepts it. */
	public static void wear(Saved skin) {
		Identifier texture = texture(skin);
		if (busy || texture == null) {
			if (texture == null) {
				say("That skin's file can't be read.", true);
			}
			return;
		}
		String token = Minecraft.getInstance().getUser().getAccessToken();
		Path file = folder.resolve(skin.id() + ".png");
		run(() -> {
			try {
				return api.uploadSkin(token, Files.readAllBytes(file), skin.slim());
			} catch (IOException e) {
				throw new SkinApi.Refused("That skin's file can't be read.");
			}
		}, answer -> {
			profile = answer;
			wornBody = texture;
			wornModel = skin.slim() ? PlayerModelType.SLIM : PlayerModelType.WIDE;
			wornId = skin.id();
			changed();
			say("Wearing " + skin.name() + ". Other players see it when they next load your skin.", false);
		});
	}

	// --------------------------------------------------------- Minecraft capes

	/** The account's Minecraft capes, or null while they aren't known (not asked yet, or the account can't be read). */
	public static List<SkinApi.OwnedCape> minecraftCapes() {
		return profile == null ? null : profile.capes();
	}

	/** Ask Minecraft what the account owns, once. Quiet when it can't be asked: an offline account has nothing to list. */
	public static void lookUpProfile() {
		if (profileAsked) {
			return;
		}
		profileAsked = true;
		Minecraft minecraft = Minecraft.getInstance();
		String token = minecraft.getUser().getAccessToken();
		CompletableFuture.supplyAsync(() -> api.profile(token), WORKER).whenComplete((answer, error) -> minecraft.execute(() -> {
			if (error == null) {
				profile = answer;
				changes++;
			}
		}));
	}

	/** Wear one of the account's Minecraft capes, or none for null. */
	public static void wearMinecraftCape(SkinApi.OwnedCape cape) {
		if (busy || profile == null) {
			return;
		}
		String token = Minecraft.getInstance().getUser().getAccessToken();
		run(() -> {
			api.setCape(token, cape == null ? null : cape.id());
			return cape == null ? null : capePicture(cape);
		}, picture -> {
			List<SkinApi.OwnedCape> capes = new ArrayList<>();
			for (SkinApi.OwnedCape owned : profile.capes()) {
				capes.add(new SkinApi.OwnedCape(owned.id(), owned.alias(), owned.url(), cape != null && owned.id().equals(cape.id())));
			}
			profile = new SkinApi.Profile(profile.skinUrl(), profile.slim(), List.copyOf(capes));
			Identifier texture = cape == null ? null : registerCape(cape, picture);
			capeChanged = true;
			wornCape = texture == null ? null : new ClientAsset.ResourceTexture(texture, texture);
			changed();
			say(cape == null ? "Minecraft cape taken off." : "Wearing the " + cape.alias() + " cape.", false);
		});
	}

	private static byte[] capePicture(SkinApi.OwnedCape cape) {
		String url = cape.url().replaceFirst("^http://", "https://");
		if (!url.startsWith("https://textures.minecraft.net/")) {
			return null;
		}
		try {
			HttpResponse<byte[]> response = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).GET().build(),
					HttpResponse.BodyHandlers.ofByteArray());
			return response.statusCode() == 200 ? response.body() : null;
		} catch (IOException e) {
			return null;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return null;
		}
	}

	private static Identifier registerCape(SkinApi.OwnedCape cape, byte[] png) {
		if (capeTextures.containsKey(cape.id())) {
			return capeTextures.get(cape.id());
		}
		Identifier id = null;
		if (png != null) {
			try {
				NativeImage image = NativeImage.read(png);
				id = GlintClient.id("minecraft_capes/" + cape.id().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_"));
				Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(() -> "glint minecraft cape " + cape.id(), image));
			} catch (IOException | RuntimeException e) {
				GlintClient.LOG.warn("Couldn't read the picture of the {} cape", cape.alias(), e);
			}
		}
		if (id != null) {
			capeTextures.put(cape.id(), id);
		}
		return id;
	}

	/** A Minecraft cape's picture for a tile, or null until it has been downloaded. On the game's thread. */
	public static Identifier minecraftCapeTexture(SkinApi.OwnedCape cape) {
		if (capeTextures.containsKey(cape.id())) {
			return capeTextures.get(cape.id());
		}
		capeTextures.put(cape.id(), null);
		Minecraft minecraft = Minecraft.getInstance();
		CompletableFuture.supplyAsync(() -> capePicture(cape), WORKER).thenAccept(png -> minecraft.execute(() -> {
			capeTextures.remove(cape.id());
			if (registerCape(cape, png) == null) {
				// Not asked for again this run.
				capeTextures.put(cape.id(), null);
			}
			changes++;
		}));
		return null;
	}
}
