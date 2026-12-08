// Sign in to Glint friends with a Minecraft account.
//
// Two steps, both POST with a JSON body:
//
//   { "action": "challenge" }
//     -> { serverId, challenge }
//   The launcher then does Mojang's server-join handshake with that serverId, using the
//   player's Minecraft session. That call goes from the launcher straight to Mojang:
//   no Microsoft or Minecraft token is ever sent here.
//
//   { "action": "session", username, serverId, challenge }
//     -> { token_hash, user_id, mc_uuid, username }
//   We ask Mojang whether that player joined that serverId. Only the account's owner
//   can make that true. `token_hash` is a one-time code the launcher trades with
//   Supabase Auth for a normal session (`verifyOtp`).
//
// Deploy with JWT verification off: callers have no session yet.

import { createClient } from "npm:@supabase/supabase-js@2";

const HAS_JOINED = "https://sessionserver.mojang.com/session/minecraft/hasJoined";
/** How long the launcher has to finish the handshake. */
const CHALLENGE_MS = 2 * 60 * 1000;
/** Accounts made here are told apart from any made another way by this marker, which
 *  only the service key can set. */
const PROVIDER = "minecraft";

const url = Deno.env.get("SUPABASE_URL")!;
/** The key that may manage users. Supabase provides it to functions; it is never in the
 *  launcher. Newer projects give a set of named keys, older ones a single variable. */
function adminKey(): string {
  try {
    const keys = JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}");
    if (typeof keys.default === "string") return keys.default;
  } catch {
    // Fall through to the older variable.
  }
  const key = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!key) throw new Error("no admin key in the function's environment");
  return key;
}
const serviceKey = adminKey();
const admin = createClient(url, serviceKey, {
  auth: { persistSession: false, autoRefreshToken: false },
});

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

const encoder = new TextEncoder();
const hex = (bytes: ArrayBuffer | Uint8Array) =>
  Array.from(new Uint8Array(bytes), (b) => b.toString(16).padStart(2, "0")).join("");

/** Signs challenges. Its own secret if one is set, otherwise derived from the service
 *  key, which never leaves Supabase either. */
const signingKey = crypto.subtle.importKey(
  "raw",
  encoder.encode(`glint-mc-auth:${Deno.env.get("GLINT_AUTH_SECRET") ?? serviceKey}`),
  { name: "HMAC", hash: "SHA-256" },
  false,
  ["sign"],
);

async function sign(serverId: string, expires: number): Promise<string> {
  const mac = await crypto.subtle.sign("HMAC", await signingKey, encoder.encode(`${serverId}.${expires}`));
  return hex(mac);
}

/** Compare without stopping at the first difference. */
function same(a: string, b: string): boolean {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}

async function newChallenge() {
  const serverId = hex(crypto.getRandomValues(new Uint8Array(16)));
  const expires = Date.now() + CHALLENGE_MS;
  return { serverId, challenge: `${expires}.${await sign(serverId, expires)}` };
}

async function challengeIsOurs(serverId: string, challenge: string): Promise<boolean> {
  const [expiresText, mac] = challenge.split(".");
  const expires = Number(expiresText);
  if (!mac || !Number.isFinite(expires) || expires < Date.now()) return false;
  return same(mac, await sign(serverId, expires));
}

/** The profile Mojang vouches for, or null if there was no such join. */
async function hasJoined(username: string, serverId: string) {
  const response = await fetch(
    `${HAS_JOINED}?username=${encodeURIComponent(username)}&serverId=${encodeURIComponent(serverId)}`,
  );
  if (response.status === 204 || response.status === 404) return null;
  if (!response.ok) throw new Error(`Mojang session check failed: ${response.status}`);
  const profile = await response.json();
  if (typeof profile?.id !== "string" || typeof profile?.name !== "string") return null;
  return { id: profile.id.replaceAll("-", "").toLowerCase(), name: profile.name as string };
}

/** Every player gets a Supabase user under an address nobody can receive mail at, so
 *  the account can't be reached by a password reset or an emailed link. */
const emailFor = (mcUuid: string) => `${mcUuid}@players.glintclient.invalid`;

/** A one-time sign-in code for this player's Supabase user, creating the user first if
 *  this is their first time. */
async function loginCode(mcUuid: string, username: string) {
  const email = emailFor(mcUuid);
  const create = () =>
    admin.auth.admin.createUser({
      email,
      email_confirm: true,
      app_metadata: { provider: PROVIDER, mc_uuid: mcUuid },
      user_metadata: { username },
    });
  const link = () => admin.auth.admin.generateLink({ type: "magiclink", email });

  const known = await admin.from("profiles").select("id").eq("mc_uuid", mcUuid).maybeSingle();
  if (known.error) throw known.error;
  // An error here usually means the user exists already, which the next step settles.
  if (!known.data) await create();

  let { data, error } = await link();
  if (error || !data?.user) throw error ?? new Error("no user for the sign-in code");
  // A user under this address that we did not make (someone signed up with it by hand)
  // may have a password its maker knows. Replace it.
  if (data.user.app_metadata?.mc_uuid !== mcUuid) {
    const removed = await admin.auth.admin.deleteUser(data.user.id);
    if (removed.error) throw removed.error;
    const made = await create();
    if (made.error) throw made.error;
    ({ data, error } = await link());
    if (error || !data?.user) throw error ?? new Error("no user for the sign-in code");
  }

  const saved = await admin
    .from("profiles")
    .upsert({ id: data.user.id, mc_uuid: mcUuid, username, seen_at: new Date().toISOString() });
  if (saved.error) throw saved.error;
  return { token_hash: data.properties.hashed_token, user_id: data.user.id };
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return json(405, { error: "Method not allowed" });
  let body: Record<string, unknown>;
  try {
    body = await req.json();
  } catch {
    return json(400, { error: "Expected a JSON body." });
  }

  if (body.action === "challenge") return json(200, await newChallenge());
  if (body.action !== "session") return json(400, { error: "Unknown action." });

  const { username, serverId, challenge } = body;
  if (
    typeof username !== "string" || !/^[A-Za-z0-9_]{1,16}$/.test(username) ||
    typeof serverId !== "string" || !/^[0-9a-f]{32}$/.test(serverId) ||
    typeof challenge !== "string" || challenge.length > 200
  ) {
    return json(400, { error: "Expected username, serverId and challenge." });
  }
  if (!(await challengeIsOurs(serverId, challenge))) {
    return json(401, { error: "That sign-in wasn't started here, or took too long. Try again." });
  }

  let profile;
  try {
    profile = await hasJoined(username, serverId);
  } catch (error) {
    console.error(error);
    return json(502, { error: "Couldn't reach Mojang to check the sign-in." });
  }
  if (!profile) return json(401, { error: "Mojang didn't confirm this sign-in." });

  try {
    const code = await loginCode(profile.id, profile.name);
    return json(200, { ...code, mc_uuid: profile.id, username: profile.name });
  } catch (error) {
    console.error(error);
    return json(500, { error: "Couldn't set up your friends account. Try again." });
  }
});
