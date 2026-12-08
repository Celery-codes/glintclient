-- Glint friends, stage 3: sharing instances, capes and Glint settings in chat.
--
-- Run once, after 0002. A share is a message with a card: what is offered is described
-- in the message's `share` column, and the thing itself is one file in the `chat-files`
-- bucket. Nothing is ever applied by the service or by receiving it; the launcher of
-- whoever receives it asks first.

alter table public.messages add column share jsonb;
alter table public.messages drop constraint messages_kind_check;
alter table public.messages
  add constraint messages_kind_check check (kind in ('text', 'system', 'share'));
alter table public.messages
  add constraint messages_share_check check ((kind = 'share') = (share is not null));

-- ---------------------------------------------------------------------------------
-- Share files
-- ---------------------------------------------------------------------------------

-- Private, like the images. 40 MB is under the free plan's 50 MB a file. Only archives,
-- settings and cape pictures: a program can't be uploaded here whatever it is called,
-- and the launcher checks what is inside an archive before using it.
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('chat-files', 'chat-files', false, 40 * 1024 * 1024,
        array['application/zip', 'application/json', 'image/png'])
on conflict (id) do update
  set public = excluded.public,
      file_size_limit = excluded.file_size_limit,
      allowed_mime_types = excluded.allowed_mime_types;

create policy "members read chat files" on storage.objects
  for select to authenticated
  using (
    bucket_id = 'chat-files'
    and private.is_member(((storage.foldername(name))[1])::uuid, (select auth.uid()))
  );

create policy "members upload chat files" on storage.objects
  for insert to authenticated
  with check (
    bucket_id = 'chat-files'
    and private.is_member(((storage.foldername(name))[1])::uuid, (select auth.uid()))
    and (storage.foldername(name))[2] = (select auth.uid())::text
    and name ~ '^[0-9a-f-]{36}/[0-9a-f-]{36}/[0-9a-f-]{36}\.(zip|json|png)$'
    and private.note_upload()
  );

-- ---------------------------------------------------------------------------------
-- Sending
-- ---------------------------------------------------------------------------------

-- As before, with one more thing a message can carry: `shared`, the card. Its `file`
-- (`{ path, size, sha256 }`) must be a file this player uploaded to this chat. The text
-- is kept as a line older launchers can show in place of the card.
drop function public.send_message(uuid, text, jsonb);
create function public.send_message(
  chat uuid,
  text_body text,
  images jsonb default '[]'::jsonb,
  shared jsonb default null
) returns public.messages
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
  if content = '' and jsonb_array_length(images) = 0 and shared is null then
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

  if shared is not null then
    perform private.hit_rate(me, 'share', 20, interval '1 hour');
    if jsonb_typeof(shared) <> 'object'
       or coalesce(shared->>'type', '') not in ('instance', 'cape', 'settings')
       or pg_column_size(shared) > 64 * 1024 then
      raise exception 'That can''t be shared.' using errcode = 'P0001';
    end if;
    if coalesce(shared->'file'->>'path', '') not like chat::text || '/' || me::text || '/%'
       or not exists (
         select 1 from storage.objects o
         where o.bucket_id = 'chat-files' and o.name = shared->'file'->>'path'
       ) then
      raise exception 'The shared file didn''t upload. Try again.' using errcode = 'P0001';
    end if;
  end if;

  insert into public.messages (chat_id, sender, kind, body, attachments, share)
    values (chat, me, case when shared is null then 'text' else 'share' end, content, images, shared)
    returning * into sent;
  update public.chats set last_message_at = sent.created_at where id = chat;
  update public.chat_members set last_read_at = sent.created_at where chat_id = chat and user_id = me;
  return sent;
end $$;

-- Shares count as unread like any message.
create or replace function public.chat_list() returns table (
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
      where m.chat_id = c.id and m.kind <> 'system' and m.sender <> me.id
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

-- The cleanup job takes share files after 30 days too.
create or replace function public.expired_uploads(max_count integer default 1000)
returns table (bucket text, path text)
language sql stable security definer set search_path = '' as $$
  select o.bucket_id, o.name from storage.objects o
  where o.bucket_id in ('chat-images', 'chat-files') and o.created_at < now() - interval '30 days'
  order by o.created_at limit max_count
$$;

revoke execute on function public.send_message(uuid, text, jsonb, jsonb) from public, anon;
grant execute on function public.send_message(uuid, text, jsonb, jsonb) to authenticated;
