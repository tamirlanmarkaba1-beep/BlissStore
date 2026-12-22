-- BlissStore: таблицы
create table public.bs_profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  email text,
  display_name text not null default '' check (char_length(display_name) <= 60),
  created_at timestamptz not null default now()
);

create table public.bs_companies (
  id uuid primary key default gen_random_uuid(),
  owner_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  name text not null check (char_length(btrim(name)) between 2 and 40),
  description text not null default '' check (char_length(description) <= 500),
  logo_path text,
  is_verified boolean not null default false,
  is_owner_company boolean not null default false,
  created_at timestamptz not null default now()
);
create unique index bs_companies_name_uq on public.bs_companies (lower(regexp_replace(name, '[^[:alnum:]]', '', 'g')));
create unique index bs_companies_single_owner on public.bs_companies (is_owner_company) where is_owner_company;

create table public.bs_company_moderators (
  company_id uuid primary key references public.bs_companies(id) on delete cascade,
  granted_by uuid references auth.users(id) on delete set null,
  created_at timestamptz not null default now()
);

create table public.bs_apps (
  id uuid primary key default gen_random_uuid(),
  company_id uuid not null references public.bs_companies(id) on delete cascade,
  name text not null check (char_length(btrim(name)) between 1 and 50),
  package_name text not null unique check (package_name ~ '^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$'),
  short_desc text not null default '' check (char_length(short_desc) <= 80),
  description text not null default '' check (char_length(description) <= 4000),
  category text not null default 'другое',
  icon_path text,
  apk_path text not null unique check (lower(apk_path) like '%.apk'),
  apk_size bigint not null check (apk_size > 0),
  version_name text not null,
  version_code bigint not null check (version_code > 0),
  sha256 text not null check (sha256 ~ '^[0-9a-f]{64}$'),
  cert_sha256 text not null default '',
  status text not null default 'pending' check (status in ('pending','approved','rejected')),
  reject_reason text,
  rating numeric(2,1) not null default 0,
  rating_count int not null default 0,
  downloads bigint not null default 0,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index bs_apps_status_idx on public.bs_apps (status, created_at desc);
create index bs_apps_company_idx on public.bs_apps (company_id);

create table public.bs_app_ratings (
  app_id uuid not null references public.bs_apps(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  stars int not null check (stars between 1 and 5),
  primary key (app_id, user_id)
);
create table public.bs_app_downloads (
  app_id uuid not null references public.bs_apps(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  primary key (app_id, user_id)
);

create table public.bs_verification_requests (
  id uuid primary key default gen_random_uuid(),
  company_id uuid not null references public.bs_companies(id) on delete cascade,
  message text not null default '' check (char_length(message) <= 1000),
  status text not null default 'pending' check (status in ('pending','approved','rejected')),
  review_note text,
  reviewed_by uuid references auth.users(id) on delete set null,
  reviewed_at timestamptz,
  created_at timestamptz not null default now()
);
create unique index bs_verification_one_pending on public.bs_verification_requests (company_id) where status = 'pending';

create table public.bs_moderation_logs (
  id bigint generated always as identity primary key,
  actor_id uuid references auth.users(id) on delete set null,
  action text not null,
  target_type text not null,
  target_id uuid,
  details jsonb not null default '{}',
  created_at timestamptz not null default now()
);

-- Витрина: приложение вместе с компанией. security_invoker сохраняет RLS.
create view public.bs_apps_catalog with (security_invoker = true) as
  select a.*, c.name as company_name, c.is_verified as company_verified
  from public.bs_apps a join public.bs_companies c on c.id = a.company_id;
