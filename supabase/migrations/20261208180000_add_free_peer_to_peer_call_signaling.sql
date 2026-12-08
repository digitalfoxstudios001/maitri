create table if not exists public.calls (
  id uuid primary key default gen_random_uuid(),
  caller_id uuid not null references auth.users(id) on delete cascade,
  callee_id uuid not null references auth.users(id) on delete cascade,
  call_type text not null check (call_type in ('voice','video')),
  status text not null default 'ringing' check (status in ('ringing','accepted','rejected','cancelled','ended','missed')),
  offer_sdp jsonb,
  answer_sdp jsonb,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  ended_at timestamptz,
  constraint calls_distinct_users check (caller_id <> callee_id)
);
create index if not exists calls_caller_recent_idx on public.calls(caller_id, created_at desc);
create index if not exists calls_callee_recent_idx on public.calls(callee_id, created_at desc);

create table if not exists public.call_ice_candidates (
  id uuid primary key default gen_random_uuid(),
  call_id uuid not null references public.calls(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  candidate text not null,
  sdp_mid text,
  sdp_mline_index integer,
  created_at timestamptz not null default now()
);
create index if not exists call_ice_candidates_call_idx on public.call_ice_candidates(call_id, created_at);

alter table public.calls enable row level security;
alter table public.call_ice_candidates enable row level security;
grant select, insert, update on public.calls to authenticated;
grant select, insert on public.call_ice_candidates to authenticated;

drop policy if exists "call participants can read calls" on public.calls;
create policy "call participants can read calls" on public.calls
for select to authenticated
using ((select auth.uid()) in (caller_id, callee_id));

drop policy if exists "friends can start calls" on public.calls;
create policy "friends can start calls" on public.calls
for insert to authenticated
with check (
  caller_id = (select auth.uid())
  and exists (
    select 1 from public.friend_requests fr
    where fr.status = 'accepted'
      and ((fr.sender_id = caller_id and fr.receiver_id = callee_id)
        or (fr.sender_id = callee_id and fr.receiver_id = caller_id))
  )
  and not exists (
    select 1 from public.user_blocks b
    where (b.blocker_id = caller_id and b.blocked_id = callee_id)
       or (b.blocker_id = callee_id and b.blocked_id = caller_id)
  )
);

drop policy if exists "call participants can update calls" on public.calls;
create policy "call participants can update calls" on public.calls
for update to authenticated
using ((select auth.uid()) in (caller_id, callee_id))
with check ((select auth.uid()) in (caller_id, callee_id));

drop policy if exists "call participants can read ICE candidates" on public.call_ice_candidates;
create policy "call participants can read ICE candidates" on public.call_ice_candidates
for select to authenticated
using (exists (
  select 1 from public.calls c
  where c.id = call_id and (select auth.uid()) in (c.caller_id, c.callee_id)
));

drop policy if exists "call participants can add own ICE candidates" on public.call_ice_candidates;
create policy "call participants can add own ICE candidates" on public.call_ice_candidates
for insert to authenticated
with check (
  user_id = (select auth.uid())
  and exists (
    select 1 from public.calls c
    where c.id = call_id and (select auth.uid()) in (c.caller_id, c.callee_id)
  )
);