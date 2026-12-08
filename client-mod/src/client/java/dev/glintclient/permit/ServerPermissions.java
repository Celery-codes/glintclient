package dev.glintclient.permit;

import dev.glintclient.config.RulesSetting;
import dev.glintclient.config.RulesSetting.Kind;
import dev.glintclient.config.RulesSetting.Rule;
import dev.glintclient.ui.PermissionScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;

import java.util.Locale;

/**
 * Where Glint's restricted features (freecam, the autoclicker) may be used. Everything
 * else in Glint is fine on any server; these two are not, so they work freely only in
 * singleplayer and on LAN. On a server the player is asked once, and the answer is kept
 * in two lists on Glint's Settings page: servers allowed, and servers never to ask about.
 */
public final class ServerPermissions {
	public enum Access {
		/** Singleplayer, a world opened to LAN, or a LAN game: always allowed. */
		LOCAL,
		ALLOWED,
		/** A server not decided on yet: the player is asked on first use. */
		ASK,
		/** Asked this session and answered "Not now": nothing until the server is joined again. */
		NOT_NOW,
		NEVER;

		public boolean allowed() {
			return this == LOCAL || this == ALLOWED;
		}
	}

	/** What Realms servers are listed as: they have no address the player ever sees. */
	public static final String REALMS = "Realms";
	private static final String UNKNOWN = "this server";

	/** For the in-game test, which has no server to join: stands in for the address connected to. */
	public static String pretendServer;

	private static ServerPermissions instance;

	private final RulesSetting allowed;
	private final RulesSetting never;
	/** The server "Not now" was answered for, until it is left. */
	private String notNow;

	public ServerPermissions(RulesSetting allowed, RulesSetting never) {
		this.allowed = allowed;
		this.never = never;
		instance = this;
	}

	/** Null before the mod is initialized. */
	public static ServerPermissions get() {
		return instance;
	}

	/**
	 * An address as it is listed: lower case, without spaces or the usual port, so
	 * {@code Play.Example.net:25565} and {@code play.example.net} are one server.
	 */
	public static String key(String address) {
		String key = address == null ? "" : address.strip().toLowerCase(Locale.ROOT);
		if (key.endsWith(":25565")) {
			key = key.substring(0, key.length() - ":25565".length());
		}
		if (key.endsWith(".")) {
			key = key.substring(0, key.length() - 1);
		}
		return key;
	}

	private static boolean lists(RulesSetting list, String server) {
		for (Rule rule : list.rules()) {
			if (key(rule.text).equals(server)) {
				return true;
			}
		}
		return false;
	}

	private static void unlist(RulesSetting list, String server) {
		for (int i = list.rules().size() - 1; i >= 0; i--) {
			if (key(list.rules().get(i).text).equals(server)) {
				list.remove(i);
			}
		}
	}

	/** What may be done on this server; null is singleplayer or LAN. */
	public Access access(String server) {
		if (server == null) {
			return Access.LOCAL;
		}
		String listed = key(server);
		// Never wins if a server was somehow put in both lists by hand.
		if (lists(never, listed)) {
			return Access.NEVER;
		}
		if (lists(allowed, listed)) {
			return Access.ALLOWED;
		}
		return listed.equals(notNow) ? Access.NOT_NOW : Access.ASK;
	}

	public void allow(String server) {
		String listed = key(server);
		unlist(never, listed);
		if (!lists(allowed, listed)) {
			allowed.add(Kind.CONTAINS, listed, "");
		}
		notNow = null;
	}

	public void never(String server) {
		String listed = key(server);
		unlist(allowed, listed);
		if (!lists(never, listed)) {
			never.add(Kind.CONTAINS, listed, "");
		}
		notNow = null;
	}

	public void notNow(String server) {
		notNow = key(server);
	}

	/** The server was left: "Not now" was only for that visit. */
	public void left() {
		notNow = null;
	}

	// ------------------------------------------------------------ the game

	/**
	 * The server the game is connected to, as it is listed, or null in singleplayer, in a
	 * world opened to LAN and in a LAN game.
	 */
	public static String currentServer(Minecraft minecraft) {
		if (pretendServer != null) {
			return pretendServer;
		}
		if (minecraft.hasSingleplayerServer()) {
			return null;
		}
		ServerData server = minecraft.getCurrentServer();
		if (server == null) {
			return UNKNOWN;
		}
		if (server.isLan()) {
			return null;
		}
		if (server.isRealm()) {
			return REALMS;
		}
		String listed = key(server.ip);
		return listed.isEmpty() ? UNKNOWN : listed;
	}

	public Access access(Minecraft minecraft) {
		return access(currentServer(minecraft));
	}

	/**
	 * The player pressed a restricted feature's key. Returns true if it may go ahead
	 * now. On a server not decided on yet, the question is put and {@code then} runs if
	 * the answer is Allow. On a server not allowed, nothing happens.
	 */
	public boolean request(Minecraft minecraft, Runnable then) {
		String server = currentServer(minecraft);
		Access access = access(server);
		if (access.allowed()) {
			return true;
		}
		if (access == Access.ASK) {
			minecraft.setScreenAndShow(new PermissionScreen(this, server, then));
		}
		return false;
	}

	/** The same in the few words a card's corner has room for, or null. */
	public String shortNote(Minecraft minecraft) {
		if (minecraft == null || minecraft.level == null) {
			return null;
		}
		return switch (access(minecraft)) {
			case NEVER, NOT_NOW -> "Not allowed here";
			case ASK -> "Asks first here";
			default -> null;
		};
	}

	/** What a restricted feature's page says about the server the player is on, or null. */
	public String note(Minecraft minecraft) {
		if (minecraft == null || minecraft.level == null) {
			return null;
		}
		return switch (access(minecraft)) {
			case NEVER, NOT_NOW -> "Not allowed on this server.";
			case ASK -> "Asks before first use on this server.";
			default -> null;
		};
	}
}
