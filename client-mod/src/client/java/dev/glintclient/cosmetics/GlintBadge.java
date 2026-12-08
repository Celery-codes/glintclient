package dev.glintclient.cosmetics;

import dev.glintclient.GlintClient;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;

import java.util.UUID;

/**
 * The Glint badge: a small sparkle, the logo's, in front of the name tag of a player
 * who plays with Glint. It is one character of Glint's own font ({@code glintclient:badge},
 * an 8 by 8 picture in the accent color), so it is drawn with the name: same size, same
 * see-through look behind walls, and wherever the game draws the name, including the
 * player's own in third person when the nametag feature shows it.
 */
public final class GlintBadge {
	/** The badge's character in its font. */
	public static final String GLYPH = "";
	private static final FontDescription FONT = new FontDescription.Resource(GlintClient.id("badge"));

	private GlintBadge() {
	}

	/** The badge on its own, as text. */
	public static MutableComponent badge() {
		return Component.literal(GLYPH).withStyle(style -> style.withFont(FONT));
	}

	/** Whether badges are shown at all (Glint settings). */
	public static boolean shown() {
		GlintClient client = GlintClient.get();
		return client == null || client.settings().badges.get();
	}

	/** The name with the badge in front when this player uses Glint, otherwise the name as it was. */
	public static Component decorate(UUID player, Component name) {
		if (!shown() || !GlintCapes.usesGlint(player)) {
			return name;
		}
		// This runs for every Glint player in view every frame, and their name is the same
		// from one frame to the next: the name with its badge is kept and handed out again.
		Component[] kept = DECORATED.get(player);
		if (kept != null && kept[0].equals(name)) {
			return kept[1];
		}
		Component decorated = startsWithBadge(name) ? name : Component.empty().append(badge()).append(" ").append(name);
		if (DECORATED.size() >= 256) {
			DECORATED.clear();
		}
		DECORATED.put(player, new Component[] {name, decorated});
		return decorated;
	}

	/** Each Glint player's name as last seen, and that name with the badge. */
	private static final java.util.Map<UUID, Component[]> DECORATED = new java.util.HashMap<>();

	/** Whether a name already has the badge, so it is never added twice. */
	public static boolean startsWithBadge(Component name) {
		return name.getString().startsWith(GLYPH);
	}
}
