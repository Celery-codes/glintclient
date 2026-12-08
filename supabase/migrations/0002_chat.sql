-- Glint friends, stage 2: chats, messages, reactions, image uploads and their cleanup.
--
-- Run once, after 0001. As there: tables, who may read them, then the functions that
-- are the only way to change them.

-- ---------------------------------------------------------------------------------
-- Tables
-- ---------------------------------------------------------------------------------

create table public.chats (
  id uuid primary key default gen_random_uuid(),
  kind text not null check (kind in ('dm', 'group')),
  -- Groups have a name; a direct chat is named after the other person by whoever looks.
  name text check (char_length(name) between 1 and 60),
  -- Who may remove members. Passes to the longest-standing member if they leave.
  owner uuid references public.profiles (id) on delete set null,
  -- For a direct chat, its two members' ids in order, so there is only ever one.
  dm_key text unique,
  created_at timestamptz not null default now(),
  last_message_at timestamptz not null default now(),
  check ((kind = 'group') = (name is not null)),
  check ((kind = 'dm') = (dm_key is not null))
);

create table public.chat_members (
  chat_id uuid not null references public.chats (id) on delete cascade,
  user_id uuid not null references public.profiles (id) on delete cascade,
  joined_at timestamptz not null default now(),
  -- Everything newer than this, from someone else, is unread.
  last_read_at timestamptz not null default now(),
  primary key (chat_id, user_id)
);
create index chat_members_user on public.chat_members (user_id);

create table public.messages (
  id uuid primary key default gen_random_uuid(),
  chat_id uuid not null references public.chats (id) on delete cascade,
  sender uuid references public.profiles (id) on delete set null,
  -- 'system' is a line the service wrote: someone joined, the group was renamed.
  kind text not null default 'text' check (kind in ('text', 'system')),
  body text not null default '' check (char_length(body) <= 4000),
  -- Uploaded images: [{ path, name, size, mime, width, height }]. The files are deleted
  -- after 30 days; the message stays and shows them as expired.
  attachments jsonb not null default '[]'::jsonb,
  created_at timestamptz not null default now()
);
create index messages_chat on public.messages (chat_id, created_at desc);

create table public.reactions (
  message_id uuid not null references public.messages (id) on delete cascade,
  user_id uuid not null references public.profiles (id) on delete cascade,
  emoji text not null check (char_length(emoji) between 1 and 32),
  chat_id uuid not null references public.chats (id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (message_id, user_id, emoji)
);
create index reactions_chat on public.reactions (chat_id);

-- ---------------------------------------------------------------------------------
-- Helpers
-- ---------------------------------------------------------------------------------

create function private.is_member(chat uuid, who uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (select 1 from public.chat_members m where m.chat_id = chat and m.user_id = who)
$$;

create function private.shares_chat(viewer uuid, other uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from public.chat_members a
    join public.chat_members b on b.chat_id = a.chat_id
    where a.user_id = viewer and b.user_id = other
  )
$$;

create function private.has_blocked(blocker_id uuid, blocked_id uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (select 1 from public.blocks b where b.blocker = blocker_id and b.blocked = blocked_id)
$$;

create function private.username(who uuid) returns text
language sql stable security definer set search_path = '' as $$
  select username from public.profiles where id = who
$$;

-- A line from the service in a chat.
create function private.say(chat uuid, line text) returns void
language sql security definer set search_path = '' as $$
  insert into public.messages (chat_id, sender, kind, body) values (chat, null, 'system', line);
$$;

-- Counted against the upload limit by the storage policy below. Always true: going
-- over the limit raises instead.
create function private.note_upload() returns boolean
language plpgsql security definer set search_path = '' as $$
begin
  perform private.hit_rate(auth.uid(), 'upload', 30, interval '1 hour');
  return true;
end $$;

-- ---------------------------------------------------------------------------------
-- Row level security
-- ---------------------------------------------------------------------------------

alter table public.chats enable row level security;
alter table public.chat_members enable row level security;
alter table public.messages enable row level security;
alter table public.reactions enable row level security;

create policy "chats you are in" on public.chats
  for select to authenticated using (private.is_member(id, (select auth.uid())));

create policy "members of chats you are in" on public.chat_members
  for select to authenticated using (private.is_member(chat_id, (select auth.uid())));

-- Messages of your chats, except from anyone you have blocked.
create policy "messages of chats you are in" on public.messages
  for select to authenticated
  using (
    private.is_member(chat_id, (select auth.uid()))
    and (sender is null or not private.has_blocked((select auth.uid()), sender))
  );

create policy "reactions in chats you are in" on public.reactions
  for select to authenticated using (private.is_member(chat_id, (select auth.uid())));

-- People in a group with you are not all your friends, but you need their names.
drop policy "own profile and people you deal with" on public.profiles;
create policy "own profile and people you deal with" on public.profiles
  for select to authenticated
  using (
    id = (select auth.uid())
    or private.knows((select auth.uid()), id)
    or private.shares_chat((select auth.uid()), id)
  );

revoke all on public.chats, public.chat_members, public.messages, public.reactions from anon, authenticated;
grant select on public.chats, public.chat_members, public.messages, public.reactions to authenticated;
grant all on public.chats, public.chat_members, public.messages, public.reactions to service_role;

-- ---------------------------------------------------------------------------------
-- Image uploads
-- ---------------------------------------------------------------------------------

-- Private: files are read through short-lived signed links, by members only. The size
-- and type limits are enforced by Storage itself, whatever a client claims.
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('chat-images', 'chat-images', false, 8 * 1024 * 1024,
        array['image/png', 'image/jpeg', 'image/webp', 'image/gif'])
on conflict (id) do update
  set public = excluded.public,
      file_size_limit = excluded.file_size_limit,
      allowed_mime_types = excluded.allowed_mime_types;

-- Files live at <chat id>/<uploader id>/<random name>.<ext>.
create policy "members read chat images" on storage.objects
  for select to authenticated
  using (
    bucket_id = 'chat-images'
    and private.is_member(((storage.foldername(name))[1])::uuid, (select auth.uid()))
  );

create policy "members upload chat images" on storage.objects
  for insert to authenticated
  with check (
    bucket_id = 'chat-images'
    and private.is_member(((storage.foldername(name))[1])::uuid, (select auth.uid()))
    and (storage.foldername(name))[2] = (select auth.uid())::text
    and name ~ '^[0-9a-f-]{36}/[0-9a-f-]{36}/[0-9a-f-]{36}\.(png|jpg|webp|gif)$'
    and private.note_upload()
  );

-- ---------------------------------------------------------------------------------
-- The functions clients call
-- ---------------------------------------------------------------------------------

-- The direct chat with a friend, made on first use.
create function public.open_dm(other uuid) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := private.me();
  key text := least(me, other)::text || ':' || greatest(me, other)::text;
  chat uuid;
begin
  if not private.are_friends(me, other) then
    raise exception 'You can only message friends.' using errcode = 'P0001';
  end if;
  select id into chat from public.chats where dm_key = key;
  if chat is null then
    insert into public.chats (kind, dm_key) values ('dm', key)
      on conflict (dm_key) do nothing returning id into chat;
    if chat is null then
      select id into chat from public.chats where dm_key = key;
    end if;
    insert into public.chat_members (chat_id, user_id) values (chat, me), (chat, other)
      on conflict do nothing;
  end if;
  return chat;
end $$;

-- A group chat with some of your friends.
create function public.create_group(group_name text, members uuid[]) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := private.me();
  wanted uuid[] := array(select distinct m from unnest(members) m where m <> me);
  chat uuid;
  title text := trim(group_name);
begin
  perform private.hit_rate(me, 'create_group', 10, interval '1 hour');
  if char_length(title) not between 1 and 60 then
    raise exception 'Give the group a name of up to 60 characters.' using errcode = 'P0001';
  end if;
  if coalesce(array_length(wanted, 1), 0) < 1 then
    raise exception 'Pick at least one friend.' using errcode = 'P0001';
  end if;
  if array_length(wanted, 1) > 19 then
    raise exception 'A group holds up to 20 people.' using errcode = 'P0001';
  end if;
  if exists (select 1 from unnest(wanted) m where not private.are_friends(me, m)) then
    raise exception 'You can only add friends to a group.' using errcode = 'P0001';
  end if;
  insert into public.chats (kind, name, owner) values ('group', title, me) returning id into chat;
  insert into public.chat_members (chat_id, user_id) values (chat, me);
  insert into public.chat_members (chat_id, user_id) select chat, m from unnest(wanted) m;
  perform private.say(chat, private.username(me) || ' created the group');
  return chat;
end $$;

create function public.rename_group(chat uuid, new_name text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := private.me();
  title text := trim(new_name);
begin
  if char_length(title) not between 1 and 60 then
    raise exception 'Give the group a name of up to 60 characters.' using errcode = 'P0001';
  end if;
  update public.chats set name = title
    where id = chat and kind = 'group' and private.is_member(chat, me);
  if not found then
    raise exception 'No such group.' using errcode = 'P0002';
  end if;
  perform private.say(chat, private.username(me) || ' renamed the group to ' || title);
end $$;

-- Any member may bring in one of their own friends.
create function public.add_group_member(chat uuid, other uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := private.me();
begin
  if not exists (select 1 from public.chats where id = chat and kind = 'group')
     or not private.is_member(chat, me) then
    raise exception 'No such group.' using errcode = 'P0002';
  end if;
  if not private.are_friends(me, other) then
    raise exception 'You can only add friends to a group.' using errcode = 'P0001';
  end if;
  if private.is_member(chat, other) then return; end if;
  if (select count(*) from public.chat_members where chat_id = chat) >= 20 then
    raise exception 'A group holds up to 20 people.' using errcode = 'P0001';
  end if;
  insert into public.chat_members (chat_id, user_id) values (chat, other);
  perform private.say(chat, private.username(me) || ' added ' || private.username(other));
end $$;

-- Only the group's owner removes other people.
create function public.remove_group_member(chat uuid, other uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := private.me();
begin
  if other = me or not exists (
    select 1 from public.chats where id = chat and kind = 'group' and owner = me
  ) then
    raise exception 'Only the group''s owner can remove people.' using errcode = 'P0001';
  end if;
  if not private.is_member(chat, other) then return; end if;
  -- Said first, so the person removed is still there to hear it and drop the chat.
  perform private.say(chat, private.username(me) || ' removed ' || private.username(other));
  delete from public.chat_members where chat_id = chat and user_id = other;
end $$;

create function public.leave_group(chat uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := private.me();
begin
  if not exists (select 1 from public.chats where id = chat and kind = 'group')
     or not private.is_member(chat, me) then
    raise exception 'No such group.' using errcode = 'P0002';
  end if;
  perform private.say(chat, private.username(me) || ' left the group');
  delete from public.chat_members where chat_id = chat and user_id = me;
  if not exists (select 1 from public.chat_members where chat_id = chat) then
    delete from public.chats where id = chat;
    return;
  end if;
  update public.chats set owner = (
      select user_id from public.chat_members where chat_id = chat order by joined_at, user_id limit 1
    )
    where id = chat and owner = me;
end $$;

-- Send a message. `images` is what was uploaded for it, as described on the table.
create function public.send_message(chat uuid, text_body text, images jsonb default '[]'::jsonb)
returns public.messages
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := private.me();
  room public.chats;
  other uuid;
  content text := trim(coalesce(text_body, ''));
  sent public.messages;
begin
  perform private.hit_rate(me, 'message', 20, interval '10 seconds');
  select * into room from public.chats where id = chat;
  if not found or not private.is_member(chat, me) then
    raise exception 'You''re not in that chat.' using errcode = 'P0002';
  end if;
  if room.kind = 'dm' then
    select user_id into other from public.chat_members where chat_id = chat and user_id <> me;
    if other is null or not private.are_friends(me, other) then
      raise exception 'You can only message friends.' using errcode = 'P0001';
    end if;
  end if;
  if char_length(content) > 4000 then
    raise exception 'That message is too long.' using errcode = 'P0001';
  end if;
  if jsonb_typeof(images) <> 'array' or jsonb_array_length(images) > 10 then
    raise exception 'Send up to 10 images at a time.' using errcode = 'P0001';
  end if;
  if content = '' and jsonb_array_length(images) = 0 then
    raise exception 'There''s nothing to send.' using errcode = 'P0001';
  end if;
  -- Every image must be a file this player really uploaded to this chat.
  if exists (
    select 1 from jsonb_array_elements(images) image
    where jsonb_typeof(image) <> 'object'
       or coalesce(image->>'path', '') not like chat::text || '/' || me::text || '/%'
       or not exists (
         select 1 from storage.objects o
         where o.bucket_id = 'chat-images' and o.name = image->>'path'
       )
  ) then
    raise exception 'One of those images didn''t upload. Try again.' using errcode = 'P0001';
  end if;

  insert into public.messages (chat_id, sender, body, attachments)
    values (chat, me, content, images) returning * into sent;
  update public.chats set last_message_at = sent.created_at where id = chat;
  update public.chat_members set last_read_at = sent.created_at where chat_id = chat and user_id = me;
  return sent;
end $$;

-- Add your reaction to a message, or take it back. True if it is now there.
create function public.toggle_reaction(message uuid, reaction text) returns boolean
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := private.me();
  room uuid;
begin
  perform private.hit_rate(me, 'reaction', 60, interval '1 minute');
  select chat_id into room from public.messages where id = message;
  if room is null or not private.is_member(room, me) then
    raise exception 'That message is no longer there.' using errcode = 'P0002';
  end if;
  delete from public.reactions where message_id = message and user_id = me and emoji = reaction;
  if found then return false; end if;
  if (select count(distinct emoji) from public.reactions where message_id = message) >= 20 then
    raise exception 'That message has enough reactions.' using errcode = 'P0001';
  end if;
  insert into public.reactions (message_id, user_id, emoji, chat_id) values (message, me, reaction, room);
  return true;
end $$;

create function public.mark_read(chat uuid) returns void
language sql security definer set search_path = '' as $$
  update public.chat_members set last_read_at = now()
    where chat_id = chat and user_id = private.me();
$$;

-- Your chats, newest first: who is in each, how many messages are unread, and the last
-- one, for the list. Messages from people you blocked are left out of all of it, and a
-- direct chat with someone you blocked is not listed.
create function public.chat_list() returns table (
  chat_id uuid,
  kind text,
  name text,
  owner uuid,
  last_message_at timestamptz,
  unread integer,
  last_message jsonb,
  members jsonb
)
language sql stable security definer set search_path = '' as $$
  with me as (select private.me() as id)
  select c.id, c.kind, c.name, c.owner, c.last_message_at,
    (select count(*)::integer from public.messages m
      where m.chat_id = c.id and m.kind = 'text' and m.sender <> me.id
        and m.created_at > mine.last_read_at
        and not private.has_blocked(me.id, m.sender)),
    (select jsonb_build_object(
        'sender', m.sender, 'kind', m.kind, 'body', left(m.body, 140),
        'images', jsonb_array_length(m.attachments), 'created_at', m.created_at)
      from public.messages m
      where m.chat_id = c.id and (m.sender is null or not private.has_blocked(me.id, m.sender))
      order by m.created_at desc limit 1),
    (select jsonb_agg(jsonb_build_object(
        'user_id', p.id, 'mc_uuid', p.mc_uuid, 'username', p.username) order by cm.joined_at, p.id)
      from public.chat_members cm join public.profiles p on p.id = cm.user_id
      where cm.chat_id = c.id)
  from me
  join public.chat_members mine on mine.user_id = me.id
  join public.chats c on c.id = mine.chat_id
  where c.kind = 'group' or not exists (
    select 1 from public.chat_members o
    where o.chat_id = c.id and o.user_id <> me.id and private.has_blocked(me.id, o.user_id)
  )
  order by c.last_message_at desc
$$;

-- For the cleanup job only: uploads older than 30 days.
create function public.expired_uploads(max_count integer default 1000)
returns table (bucket text, path text)
language sql stable security definer set search_path = '' as $$
  select o.bucket_id, o.name from storage.objects o
  where o.bucket_id in ('chat-images') and o.created_at < now() - interval '30 days'
  order by o.created_at limit max_count
$$;

revoke execute on all functions in schema public from public, anon;
revoke execute on all functions in schema private from public, anon;
revoke execute on function public.expired_uploads(integer) from authenticated;
grant execute on function public.expired_uploads(integer) to service_role;
grant execute on function
  private.is_member(uuid, uuid),
  private.shares_chat(uuid, uuid),
  private.has_blocked(uuid, uuid),
  private.note_upload()
  to authenticated;
grant execute on function
  public.open_dm(uuid),
  public.create_group(text, uuid[]),
  public.rename_group(uuid, text),
  public.add_group_member(uuid, uuid),
  public.remove_group_member(uuid, uuid),
  public.leave_group(uuid),
  public.send_message(uuid, text, jsonb),
  public.toggle_reaction(uuid, text),
  public.mark_read(uuid),
  public.chat_list()
  to authenticated;

-- ---------------------------------------------------------------------------------
-- Live updates
-- ---------------------------------------------------------------------------------

-- Membership changes and renames arrive as the system message that announces them.
alter publication supabase_realtime add table public.messages, public.reactions;

-- ---------------------------------------------------------------------------------
-- Cleanup
-- ---------------------------------------------------------------------------------

-- Once a day: forget old rate-limit counts, and ask the `cleanup` function to delete
-- uploads older than 30 days (files must be deleted through Storage, not from SQL).
-- The function's address and the secret it expects are kept in Vault, not here:
--   select vault.create_secret('https://<ref>.supabase.co', 'glint_project_url');
--   select vault.create_secret('<same value as the function's CLEANUP_SECRET>', 'glint_cleanup_secret');
create extension if not exists pg_cron with schema pg_catalog;
create extension if not exists pg_net with schema extensions;

select cron.schedule('glint-rate-events', '5 9 * * *',
  $$ delete from private.rate_events where at < now() - interval '1 day' $$);

select cron.schedule('glint-cleanup', '15 9 * * *', $$
  select net.http_post(
    url := (select decrypted_secret from vault.decrypted_secrets where name = 'glint_project_url')
           || '/functions/v1/cleanup',
    headers := jsonb_build_object(
      'Content-Type', 'application/json',
      'x-cleanup-secret',
      (select decrypted_secret from vault.decrypted_secrets where name = 'glint_cleanup_secret')),
    body := '{}'::jsonb
  )
$$);
