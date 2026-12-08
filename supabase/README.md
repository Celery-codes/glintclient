# Glint friends service

The backend for Glint's Friends page: a Supabase project (free plan).

- `migrations/` is the database: tables, row level security, and the functions that are
  the only way to change them. Every table has RLS on; a player reads only their own
  rows, their friendships, and their accepted friends' status.
- `functions/mc-auth/` signs a player in. It checks with Mojang (`hasJoined`) that the
  caller owns the Minecraft account, then hands back a one-time code the launcher
  trades for a Supabase session. No Microsoft or Minecraft token is sent to Supabase:
  the launcher's half of the check goes to Mojang directly.

- `functions/cleanup/` deletes uploaded images and shared files older than 30 days. The database calls
  it once a day (pg_cron), with a shared secret.

The launcher needs only the project URL and the publishable (anon) key, as
`GLINT_SUPABASE_URL` and `GLINT_SUPABASE_ANON_KEY` (see `launcher/.env.example`). The
service role / secret key is never given to the launcher; the function receives it from
Supabase itself.

## Setting up a project

1. Create a project at supabase.com.
2. Run each file in `migrations/`, in order, in the dashboard's SQL editor (or
   `npx supabase db query -f supabase/migrations/0001_friends.sql --remote=<project ref>`).
3. Deploy the function, from the repository root:

   ```
   npx supabase login
   npx supabase functions deploy mc-auth --remote=<project ref> --use-api
   ```

   `config.toml` turns JWT verification off for it, because callers have no session
   yet. The function does its own check.
   For the cleanup job: pick a long random value, then

   ```
   npx supabase secrets set CLEANUP_SECRET=<value> --remote=<project ref>
   npx supabase functions deploy cleanup --remote=<project ref> --use-api
   ```

   and in the SQL editor store the same value, and the project's address, where the
   scheduled job reads them:

   ```sql
   select vault.create_secret('https://<project ref>.supabase.co', 'glint_project_url');
   select vault.create_secret('<value>', 'glint_cleanup_secret');
   ```
4. In the dashboard, under Authentication > Sign In / Providers, turn off "Allow new
   users to sign up". Players are created by the function, which is not affected. This
   is belt and braces: someone who signed up by hand would have no profile, and every
   database function refuses a caller without one.

## Checking it

```
curl -s -X POST https://<project ref>.supabase.co/functions/v1/mc-auth \
  -H "apikey: <publishable key>" -H "Content-Type: application/json" \
  -d '{"action":"challenge"}'
```

answers with a `serverId` and a `challenge`.
