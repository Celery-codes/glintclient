// Signed, expiring statements, used two ways:
//
// - a *challenge*: the server id a client must use for Mojang's join handshake. The
//   service issues it, so a handshake done with some other server (whose id a hostile
//   server operator could relay to us) proves nothing here.
// - a *session token*: "this uuid, until this time", so a client proves itself to
//   Mojang once per session instead of on every click (Mojang rate-limits the
//   handshake).
//
// The signing secret lives only on the server.
import { createHmac, randomBytes, timingSafeEqual } from "node:crypto";

export const TOKEN_LIFETIME_MS = 12 * 60 * 60 * 1000;
export const CHALLENGE_LIFETIME_MS = 2 * 60 * 1000;

function secret() {
  const value = process.env.GLINT_CAPES_SECRET;
  if (!value) throw new Error("GLINT_CAPES_SECRET is not set");
  return value;
}

function sign(payload) {
  return createHmac("sha256", secret()).update(payload).digest("base64url");
}

/** Sign an object that carries an `expires` time (unix ms). */
function seal(object) {
  const payload = Buffer.from(JSON.stringify(object)).toString("base64url");
  return `${payload}.${sign(payload)}`;
}

/** The object a sealed string carries, or null if forged, malformed or expired. */
function open(sealed, now) {
  if (typeof sealed !== "string") return null;
  const dot = sealed.indexOf(".");
  if (dot <= 0) return null;
  const payload = sealed.slice(0, dot);
  const signature = Buffer.from(sealed.slice(dot + 1));
  const expected = Buffer.from(sign(payload));
  if (signature.length !== expected.length || !timingSafeEqual(signature, expected)) return null;
  try {
    const object = JSON.parse(Buffer.from(payload, "base64url").toString("utf8"));
    if (!object || typeof object.expires !== "number" || object.expires < now) return null;
    return object;
  } catch {
    return null;
  }
}

/** @returns {{ token: string, expires: number }} */
export function issueToken(uuid, now = Date.now()) {
  const expires = now + TOKEN_LIFETIME_MS;
  return { token: seal({ kind: "token", uuid, expires }), expires };
}

/** The uuid a token vouches for, or null. */
export function verifyToken(token, now = Date.now()) {
  const object = open(token, now);
  return object?.kind === "token" && typeof object.uuid === "string" ? object.uuid : null;
}

/** A fresh server id for the Mojang handshake, and the sealed challenge that proves we issued it. */
export function issueChallenge(now = Date.now()) {
  const serverId = randomBytes(20).toString("hex");
  const expires = now + CHALLENGE_LIFETIME_MS;
  return { serverId, challenge: seal({ kind: "challenge", serverId, expires }), expires };
}

/** Whether `challenge` is one we issued for exactly this `serverId` and is still fresh. */
export function verifyChallenge(challenge, serverId, now = Date.now()) {
  const object = open(challenge, now);
  return object?.kind === "challenge" && typeof object.serverId === "string" && object.serverId === serverId;
}
