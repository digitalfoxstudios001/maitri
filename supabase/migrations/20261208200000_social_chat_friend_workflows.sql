create or replace function public.get_or_create_direct_conversation(p_peer_id uuid)
returns uuid language plpgsql security definer set search_path = public
as $$
declare v_user_id uuid := auth.uid(); v_conversation_id uuid;
begin
  if v_user_id is null then raise exception 'Authentication required'; end if;
  if p_peer_id is null or p_peer_id = v_user_id then raise exception 'Choose another member'; end if;
  if not exists (select 1 from public.friend_requests f where f.status='accepted' and
    ((f.sender_id=v_user_id and f.receiver_id=p_peer_id) or (f.sender_id=p_peer_id and f.receiver_id=v_user_id))) then
    raise exception 'You can chat only with accepted friends';
  end if;
  if exists (select 1 from public.user_blocks b where
    (b.blocker_id=v_user_id and b.blocked_id=p_peer_id) or (b.blocker_id=p_peer_id and b.blocked_id=v_user_id)) then
    raise exception 'This conversation is not available';
  end if;
  select c.id into v_conversation_id from public.conversations c
  where c.is_group=false
    and exists(select 1 from public.conversation_members m where m.conversation_id=c.id and m.user_id=v_user_id)
    and exists(select 1 from public.conversation_members m where m.conversation_id=c.id and m.user_id=p_peer_id)
    and (select count(*) from public.conversation_members m where m.conversation_id=c.id)=2
  order by c.created_at desc limit 1;
  if v_conversation_id is null then
    insert into public.conversations(created_by,is_group,title) values(v_user_id,false,null) returning id into v_conversation_id;
    insert into public.conversation_members(conversation_id,user_id)
      values(v_conversation_id,v_user_id),(v_conversation_id,p_peer_id) on conflict do nothing;
  end if;
  return v_conversation_id;
end;
$$;
revoke all on function public.get_or_create_direct_conversation(uuid) from public;
grant execute on function public.get_or_create_direct_conversation(uuid) to authenticated;

create or replace function public.get_suggested_friends()
returns table(id uuid,username text,display_name text,bio text,avatar_url text)
language sql stable security invoker set search_path=public
as $$
 select p.id,p.username,p.display_name,p.bio,p.avatar_url
 from public.profiles p
 where p.id<>auth.uid()
 and not exists(select 1 from public.friend_requests f where f.status in ('pending','accepted') and
   ((f.sender_id=auth.uid() and f.receiver_id=p.id) or (f.sender_id=p.id and f.receiver_id=auth.uid())))
 and not exists(select 1 from public.user_blocks b where
   (b.blocker_id=auth.uid() and b.blocked_id=p.id) or (b.blocker_id=p.id and b.blocked_id=auth.uid()))
 order by p.created_at desc limit 30;
$$;
grant execute on function public.get_suggested_friends() to authenticated;

create or replace function public.get_my_direct_chats()
returns table(conversation_id uuid,peer_id uuid,peer_name text,peer_username text,peer_avatar_url text,created_at timestamptz,last_message text,last_message_at timestamptz)
language sql stable security invoker set search_path=public
as $$
 select c.id,peer.user_id,p.display_name,p.username,p.avatar_url,c.created_at,latest.body,latest.created_at
 from public.conversations c
 join public.conversation_members me on me.conversation_id=c.id and me.user_id=auth.uid()
 join public.conversation_members peer on peer.conversation_id=c.id and peer.user_id<>auth.uid()
 join public.profiles p on p.id=peer.user_id
 left join lateral (select m.body,m.created_at from public.messages m where m.conversation_id=c.id order by m.created_at desc limit 1) latest on true
 where c.is_group=false order by coalesce(latest.created_at,c.created_at) desc;
$$;
grant execute on function public.get_my_direct_chats() to authenticated;

drop policy if exists "users read direct message attachments" on storage.objects;
create policy "users read direct message attachments" on storage.objects for select to authenticated
using (bucket_id='maitri-media' and (storage.foldername(name))[2]='messages'
 and exists(select 1 from public.conversation_members m where m.conversation_id=((storage.foldername(name))[3])::uuid and m.user_id=auth.uid()));

alter table public.messages add column if not exists media_type text;
alter table public.messages add column if not exists file_name text;

create or replace function public.send_friend_request(p_receiver_id uuid)
returns uuid language plpgsql security definer set search_path=public
as $$
declare v_sender_id uuid := auth.uid(); v_id uuid;
begin
  if v_sender_id is null then raise exception 'Authentication required'; end if;
  if p_receiver_id is null or p_receiver_id=v_sender_id then raise exception 'Choose another member'; end if;
  if not exists(select 1 from public.profiles p where p.id=p_receiver_id) then raise exception 'This member is not available'; end if;
  if exists(select 1 from public.user_blocks b where (b.blocker_id=v_sender_id and b.blocked_id=p_receiver_id) or (b.blocker_id=p_receiver_id and b.blocked_id=v_sender_id)) then raise exception 'You cannot send a request to this member'; end if;
  if exists(select 1 from public.friend_requests f where f.status='accepted' and ((f.sender_id=v_sender_id and f.receiver_id=p_receiver_id) or (f.sender_id=p_receiver_id and f.receiver_id=v_sender_id))) then raise exception 'You are already friends'; end if;
  if exists(select 1 from public.friend_requests f where f.status='pending' and ((f.sender_id=v_sender_id and f.receiver_id=p_receiver_id) or (f.sender_id=p_receiver_id and f.receiver_id=v_sender_id))) then raise exception 'A friend request is already pending'; end if;
  select f.id into v_id from public.friend_requests f where f.sender_id=v_sender_id and f.receiver_id=p_receiver_id and f.status in ('declined','cancelled') order by f.created_at desc limit 1;
  if v_id is not null then update public.friend_requests set status='pending',updated_at=now() where id=v_id; return v_id; end if;
  insert into public.friend_requests(sender_id,receiver_id,status) values(v_sender_id,p_receiver_id,'pending') returning id into v_id;
  return v_id;
end;
$$;
revoke all on function public.send_friend_request(uuid) from public;
grant execute on function public.send_friend_request(uuid) to authenticated;
