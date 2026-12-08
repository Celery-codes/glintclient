-- Glint friends, stage 1: accounts, friendships, blocks and status.
--
-- Run once in the Supabase SQL editor (or `supabase db push`). Safe to read top to
-- bottom: tables, then who may read them, then the functions that are the only way to
-- change them. Clients never write these tables directly, apart from their own
-- settings row.

create schema if not exists private;
revoke all on schema private from anon, authenticated;

-- ---------------------------------------------------------------------------------
-- Tables
-- ---------------------------------------------------------------------------------

-- One row per player who has signed in. Written only by the `mc-auth` function, after
-- Mojang has confirmed the account, so a row here means "owns this Minecraft account".
create table public.profiles (
  id uuid primary key references auth.users (id) on delete cascade,
  -- Minecraft profile id, lowercase, no dashes.
  mc_uuid text not null unique check (mc_uuid ~ '^[0-9a-f]{32}$'),
  -- The name Mojang gave at the last sign-in.
  username text not null check (username ~ '^[A-Za-z0-9_]{1,16}$'),
  created_at timestamptz not null default now(),
  -- The last sign-in. Two rows can hold the same old name; the newer one wins a lookup.
  seen_at timestamptz not null default now()
);
create index profiles_username on public.profiles (lower(username));

create table public.user_settings (
  user_id uuid primary key references public.profiles (id) on delete cascade,
  -- Applied on the player's own machine: the address never leaves it.
  hide_server boolean not null default false,
  appear_offline boolean not null default false,
  allow_requests boolean not null default true,
  updated_at timestamptz not null default now()
);

create table public.friendships (
  id uuid primary key default gen_random_uuid(),
  requester uuid not null references public.profiles (id) on delete cascade,
  addressee uuid not null references public.profiles (id) on delete cascade,
  status text not null default 'pending' check (status in ('pending', 'accepted')),
  created_at timestamptz not null default now(),
  accepted_at timestamptz,
  check (requester <> addressee)
);
-- One row per pair, whoever asked.
create unique index friendships_pair
  on public.friendships (least(requester, addressee), greatest(requester, addressee));
create index friendships_addressee on public.friendships (addressee);

create table public.blocks (
  blocker uuid not null references public.profiles (id) on delete cascade,
  blocked uuid not null references public.profiles (id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (blocker, blocked),
  check (blocker <> blocked)
);
create index blocks_blocked on public.blocks (blocked);

create table public.presence (
  user_id uuid primary key references public.profiles (id) on delete cascade,
  status text not null default 'offline' check (status in ('offline', 'launcher', 'ingame')),
  -- In a game: 'server', 'singleplayer', or null for the menus.
  place text check (place in ('server', 'singleplayer')),
  -- host or host:port, as typed. Null when hidden or not on a server.
  server text check (char_length(server) <= 255),
  mc_version text check (char_length(mc_version) <= 32),
  -- Rewritten every couple of minutes while online. A row that has gone quiet belongs
  -- to a launcher that crashed or lost its connection, and reads as offline.
  updated_at timestamptz not null default now(),
  last_online timestamptz
);

-- For the rate limits. Touched only by the functions below.
create table private.rate_events (
  user_id uuid not null,
  kind text not null,
  at timestamptz not null default now()
);
create index rate_events_lookup on private.rate_events (user_id, kind, at);

-- ---------------------------------------------------------------------------------
-- Helpers
-- ---------------------------------------------------------------------------------

-- The caller's id, or an error for anyone who did not come through `mc-auth`. Having a
-- Supabase login is not enough: only a profile proves a Minecraft account.
create function private.me() returns uuid
language plpgsql stable security definer set search_path = '' as $$
declare
  me uuid := auth.uid();
begin
  if me is null or not exists (select 1 from public.profiles where id = me) then
    raise exception 'Sign in with your Minecraft account first.' using errcode = '28000';
  end if;
  return me;
end $$;

create function private.are_friends(a uuid, b uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from public.friendships f
    where f.status = 'accepted'
      and least(f.requester, f.addressee) = least(a, b)
      and greatest(f.requester, f.addressee) = greatest(a, b)
  )
$$;

-- Whether `viewer` has any reason to see `other`'s name: a friendship or request
-- between them, or `viewer` blocked them (so the block list can show names).
create function private.knows(viewer uuid, other uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from public.friendships f
    where least(f.requester, f.addressee) = least(viewer, other)
      and greatest(f.requester, f.addressee) = greatest(viewer, other)
  ) or exists (
    select 1 from public.blocks b where b.blocker = viewer and b.blocked = other
  )
$$;

-- Count one action against a limit, refusing it once `max_count` have happened within
-- `period`.
create function private.hit_rate(who uuid, what text, max_count int, period interval)
returns void
language plpgsql security definer set search_path = '' as $$
begin
  delete from private.rate_events
    where user_id = who and kind = what and at < now() - period;
  if (select count(*) from private.rate_events where user_id = who and kind = what) >= max_count then
    raise exception 'You''re doing that too often. Try again in a little while.'
      using errcode = 'P0001';
  end if;
  insert into private.rate_events (user_id, kind) values (who, what);
end $$;

-- A profile always has its settings and status rows.
create function private.profile_created() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  insert into public.user_settings (user_id) values (new.id) on conflict do nothing;
  insert into public.presence (user_id) values (new.id) on conflict do nothing;
  return new;
end $$;
create trigger profile_created after insert on public.profiles
  for each row execute function private.profile_created();

-- ---------------------------------------------------------------------------------
-- Row level security: what each signed-in player may read
-- ---------------------------------------------------------------------------------

alter table public.profiles enable row level security;
alter table public.user_settings enable row level security;
alter table public.friendships enable row level security;
alter table public.blocks enable row level security;
alter table public.presence enable row level security;
alter table private.rate_events enable row level security;

create policy "own profile and people you deal with" on public.profiles
  for select to authenticated
  using (id = (select auth.uid()) or private.knows((select auth.uid()), id));

create policy "own settings" on public.user_settings
  for select to authenticated using (user_id = (select auth.uid()));
create policy "change own settings" on public.user_settings
  for update to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));

create policy "own friendships and requests" on public.friendships
  for select to authenticated
  using ((select auth.uid()) in (requester, addressee));

create policy "own block list" on public.blocks
  for select to authenticated using (blocker = (select auth.uid()));

-- Status is for accepted friends only. Blocking ends the friendship, so a blocked
-- player loses sight of it at once.
create policy "own status and friends' status" on public.presence
  for select to authenticated
  using (user_id = (select auth.uid()) or private.are_friends((select auth.uid()), user_id));

revoke all on public.profiles, public.user_settings, public.friendships, public.blocks, public.presence
  from anon, authenticated;
grant select on public.profiles, public.friendships, public.blocks, public.presence to authenticated;
grant select on public.user_settings to authenticated;
grant update (hide_server, appear_offline, allow_requests, updated_at) on public.user_settings to authenticated;
grant all on public.profiles, public.user_settings, public.friendships, public.blocks, public.presence
  to service_role;

-- ---------------------------------------------------------------------------------
-- The functions clients call
-- ---------------------------------------------------------------------------------

-- Ask `target` (a Minecraft name) to be friends. Returns what happened:
-- sent, accepted (they had already asked you), already_friends, already_sent,
-- not_found, self, blocked_by_you, closed.
create function public.send_friend_request(target text) returns text
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := private.me();
  them uuid;
  existing public.friendships;
begin
  perform private.hit_rate(me, 'friend_request', 20, interval '1 hour');
  select id into them from public.profiles
    where lower(username) = lower(trim(target))
    order by seen_at desc limit 1;
  if them is null then return 'not_found'; end if;
  if them = me then return 'self'; end if;
  if exists (select 1 from public.blocks where blocker = me and blocked = them) then
    return 'blocked_by_you';
  end if;

  select * into existing from public.friendships f
    where least(f.requester, f.addressee) = least(me, them)
      and greatest(f.requester, f.addressee) = greatest(me, them);
  if found then
    if existing.status = 'accepted' then return 'already_friends'; end if;
    if existing.requester = me then return 'already_sent'; end if;
    update public.friendships set status = 'accepted', accepted_at = now() where id = existing.id;
    return 'accepted';
  end if;

  -- Someone who blocked you looks the same as someone who takes no requests.
  if exists (select 1 from public.blocks where blocker = them and blocked = me)
     or not (select allow_requests from public.user_settings where user_id = them) then
    return 'closed';
  end if;
  insert into public.friendships (requester, addressee) values (me, them);
  return 'sent';
end $$;

-- Accept or decline a request sent to you.
create function public.respond_friend_request(request uuid, accept boolean) returns void
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := private.me();
begin
  if accept then
    update public.friendships set status = 'accepted', accepted_at = now()
      where id = request and addressee = me and status = 'pending';
  else
    delete from public.friendships
      where id = request and addressee = me and status = 'pending';
  end if;
  if not found then
    raise exception 'That request is no longer there.' using errcode = 'P0002';
  end if;
end $$;

-- End a friendship, or take back a request you sent.
create function public.remove_friend(other uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := private.me();
begin
  delete from public.friendships f
    where least(f.requester, f.addressee) = least(me, other)
      and greatest(f.requester, f.addressee) = greatest(me, other);
end $$;

-- Block a player: any friendship or request between you goes, and they can no longer
-- send you one or see your status. They are not told.
create function public.block_user(other uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := private.me();
begin
  if other = me or not exists (select 1 from public.profiles where id = other) then
    raise exception 'No such player.' using errcode = 'P0002';
  end if;
  insert into public.blocks (blocker, blocked) values (me, other) on conflict do nothing;
  delete from public.friendships f
    where least(f.requester, f.addressee) = least(me, other)
      and greatest(f.requester, f.addressee) = greatest(me, other);
end $$;

create function public.unblock_user(other uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := private.me();
begin
  delete from public.blocks where blocker = me and blocked = other;
end $$;

-- Say what you are doing now. The launcher calls this on every change and every couple
-- of minutes in between. Going offline keeps the time you were last seen.
create function public.set_presence(
  new_status text,
  new_place text default null,
  new_server text default null,
  new_mc_version text default null
) returns void
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := private.me();
  online boolean := new_status <> 'offline';
begin
  perform private.hit_rate(me, 'presence', 120, interval '10 minutes');
  update public.presence set
    status = new_status,
    place = case when new_status = 'ingame' then new_place end,
    server = case when new_status = 'ingame' and new_place = 'server' then left(new_server, 255) end,
    mc_version = case when new_status = 'ingame' then left(new_mc_version, 32) end,
    updated_at = now(),
    last_online = case when online or status <> 'offline' then now() else last_online end
  where user_id = me;
end $$;

-- Everyone you are friends with or have a request with, and what they are doing.
-- `relation` is friend, incoming or outgoing. Status is filled in for friends only, and
-- a status that has gone quiet for five minutes is reported as offline.
create function public.friend_list() returns table (
  friendship_id uuid,
  user_id uuid,
  mc_uuid text,
  username text,
  relation text,
  since timestamptz,
  status text,
  place text,
  server text,
  mc_version text,
  last_online timestamptz
)
language sql stable security definer set search_path = '' as $$
  with me as (select private.me() as id),
  mine as (
    select f.id, f.status, f.created_at, f.accepted_at,
           case when f.requester = me.id then f.addressee else f.requester end as other,
           f.requester = me.id as asked_by_me
    from public.friendships f, me
    where me.id in (f.requester, f.addressee)
  ),
  live as (
    select p.*, (p.status <> 'offline' and p.updated_at > now() - interval '5 minutes') as online
    from public.presence p
  )
  select m.id, pr.id, pr.mc_uuid, pr.username,
         case when m.status = 'accepted' then 'friend'
              when m.asked_by_me then 'outgoing' else 'incoming' end,
         coalesce(m.accepted_at, m.created_at),
         case when m.status = 'accepted' and l.online then l.status else 'offline' end,
         case when m.status = 'accepted' and l.online then l.place end,
         case when m.status = 'accepted' and l.online then l.server end,
         case when m.status = 'accepted' and l.online then l.mc_version end,
         case when m.status = 'accepted' then l.last_online end
  from mine m
  join public.profiles pr on pr.id = m.other
  left join live l on l.user_id = m.other
$$;

create function public.blocked_list() returns table (
  user_id uuid,
  mc_uuid text,
  username text,
  since timestamptz
)
language sql stable security definer set search_path = '' as $$
  select pr.id, pr.mc_uuid, pr.username, b.created_at
  from public.blocks b
  join public.profiles pr on pr.id = b.blocked
  where b.blocker = private.me()
$$;

revoke execute on all functions in schema public from public, anon;
revoke execute on all functions in schema private from public, anon, authenticated;
-- The policies above run as the player, so they need these two. The `private` schema is
-- not served by the API, so this does not make them callable from outside.
grant usage on schema private to authenticated;
grant execute on function private.are_friends(uuid, uuid), private.knows(uuid, uuid) to authenticated;
grant execute on function
  public.send_friend_request(text),
  public.respond_friend_request(uuid, boolean),
  public.remove_friend(uuid),
  public.block_user(uuid),
  public.unblock_user(uuid),
  public.set_presence(text, text, text, text),
  public.friend_list(),
  public.blocked_list()
  to authenticated;

-- ---------------------------------------------------------------------------------
-- Live updates
-- ---------------------------------------------------------------------------------

-- Realtime sends a change only to those the policies above let read the row.
alter publication supabase_realtime add table public.friendships, public.presence;
