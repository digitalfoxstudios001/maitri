alter table public.profiles
  add column if not exists date_of_birth date,
  add column if not exists anniversary_date date,
  add column if not exists relationship_status text not null default '',
  add column if not exists partner_name text not null default '',
  add column if not exists hometown text not null default '',
  add column if not exists current_city text not null default '',
  add column if not exists education text not null default '',
  add column if not exists work text not null default '',
  add column if not exists interests text not null default '';

alter table public.profiles
  add constraint profiles_relationship_status_length check (char_length(relationship_status) <= 40),
  add constraint profiles_partner_name_length check (char_length(partner_name) <= 100),
  add constraint profiles_hometown_length check (char_length(hometown) <= 120),
  add constraint profiles_current_city_length check (char_length(current_city) <= 120),
  add constraint profiles_education_length check (char_length(education) <= 160),
  add constraint profiles_work_length check (char_length(work) <= 160),
  add constraint profiles_interests_length check (char_length(interests) <= 500);
