alter table public.profiles
  add column if not exists show_date_of_birth boolean not null default false,
  add column if not exists show_anniversary_date boolean not null default false,
  add column if not exists show_relationship_status boolean not null default false,
  add column if not exists show_hometown boolean not null default false,
  add column if not exists show_current_city boolean not null default false,
  add column if not exists show_education boolean not null default false,
  add column if not exists show_work boolean not null default false,
  add column if not exists show_interests boolean not null default false;

comment on column public.profiles.show_date_of_birth is 'Whether date of birth may be displayed on public profile surfaces.';
comment on column public.profiles.show_anniversary_date is 'Whether anniversary date may be displayed on public profile surfaces.';
