-- Opt-in controls and idempotent delivery ledger for local-date birthday/anniversary greetings.
alter table public.profiles
  add column if not exists receive_birthday_greetings boolean not null default false,
  add column if not exists receive_anniversary_greetings boolean not null default false,
  add column if not exists timezone_name text not null default 'Asia/Kolkata';

alter table public.profiles
  drop constraint if exists profiles_timezone_name_length;
alter table public.profiles
  add constraint profiles_timezone_name_length check (char_length(timezone_name) between 1 and 80);

create table if not exists public.greeting_push_deliveries (
  id uuid primary key default gen_random_uuid(),
  profile_id uuid not null references public.profiles(id) on delete cascade,
  recipient_id uuid not null references public.profiles(id) on delete cascade,
  greeting_type text not null check (greeting_type in ('birthday','anniversary')),
  event_year integer not null,
  sent_at timestamptz not null default now(),
  unique (profile_id, recipient_id, greeting_type, event_year)
);

alter table public.greeting_push_deliveries enable row level security;
revoke all on public.greeting_push_deliveries from anon, authenticated;
comment on column public.profiles.receive_birthday_greetings is 'Opt in to birthday greetings being sent to accepted friends.';
comment on column public.profiles.receive_anniversary_greetings is 'Opt in to anniversary greetings being sent to accepted friends.';
comment on column public.profiles.timezone_name is 'IANA timezone used to determine the profile local calendar date.';
