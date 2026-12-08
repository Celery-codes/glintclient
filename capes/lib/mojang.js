// Proving a request comes from the player it claims to. The client performs
// Mojang's server-join handshake with a server id of its choosing, then tells us the
// id; Mojang confirms it for that exact player. Nobody can do this without the
// player's own session token.
const HAS_JOINED = "https://sessionserver.mojang.com/session/minecraft/hasJoined";

/**
 * @returns {Promise<{ id: string, name: string } | null>} the profile Mojang vouches
 * for, or null if the handshake doesn't check out.
 */
export async function verifyJoin(username, serverId) {
  const url = `${HAS_JOINED}?username=${encodeURIComponent(username)}&serverId=${encodeURIComponent(serverId)}`;
  const response = await fetch(url);
  // 204: Mojang has no such join on record.
  if (response.status === 204 || response.status === 404) return null;
  if (!response.ok) throw new Error(`Mojang session check failed: ${response.status}`);
  const profile = await response.json();
  if (!profile?.id || !profile?.name) return null;
  return { id: String(profile.id).toLowerCase(), name: profile.name };
}
