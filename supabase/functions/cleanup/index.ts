// Deletes uploads older than 30 days. Called once a day by the database's cron job
// (see migrations/0002_chat.sql), which sends the shared secret in `x-cleanup-secret`.
//
// Files have to be removed through Storage rather than from SQL, or the file itself
// would be left behind with nothing pointing at it. The messages stay; the launcher
// shows their images as expired.
//
// Deploy with JWT verification off; the secret is the check. Set it with
//   supabase secrets set CLEANUP_SECRET=<random value>

import { createClient } from "npm:@supabase/supabase-js@2";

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

const admin = createClient(Deno.env.get("SUPABASE_URL")!, adminKey(), {
  auth: { persistSession: false, autoRefreshToken: false },
});

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

function same(a: string, b: string): boolean {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}

Deno.serve(async (req) => {
  const secret = Deno.env.get("CLEANUP_SECRET") ?? "";
  const given = req.headers.get("x-cleanup-secret") ?? "";
  if (req.method !== "POST" || secret.length < 16 || !same(given, secret)) {
    return json(401, { error: "Not allowed." });
  }

  let removed = 0;
  // A few rounds at most per run; anything left over goes tomorrow.
  for (let round = 0; round < 10; round++) {
    const { data, error } = await admin.rpc("expired_uploads", { max_count: 500 });
    if (error) return json(500, { error: error.message, removed });
    const files = (data ?? []) as { bucket: string; path: string }[];
    if (files.length === 0) break;

    const byBucket = new Map<string, string[]>();
    for (const file of files) {
      byBucket.set(file.bucket, [...(byBucket.get(file.bucket) ?? []), file.path]);
    }
    for (const [bucket, paths] of byBucket) {
      for (let i = 0; i < paths.length; i += 100) {
        const batch = paths.slice(i, i + 100);
        const result = await admin.storage.from(bucket).remove(batch);
        if (result.error) return json(500, { error: result.error.message, removed });
        removed += batch.length;
      }
    }
  }
  return json(200, { removed });
});
