-- BlissStore: таблицы
create table public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  email text,
  display_name text not null default '' check (char_length(display_name) <= 60),
  created_at timestamptz not null default now()
);

create table public.companies (
  id uuid primary key default gen_random_uuid(),
  owner_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  name text not null check (char_length(btrim(name)) between 2 and 40),
  description text not null default '' check (char_length(description) <= 500),
  logo_path text,
  is_verified boolean not null default false,
  is_owner_company boolean not null default false,
  created_at timestamptz not null default now()
);
create unique index companies_name_uq on public.companies (lower(regexp_replace(name, '[^[:alnum:]]', '', 'g')));
create unique index companies_single_owner on public.companies (is_owner_company) where is_owner_company;

create table public.company_moderators (
  company_id uuid primary key references public.companies(id) on delete cascade,
  granted_by uuid references auth.users(id) on delete set null,
  created_at timestamptz not null default now()
);

create table public.apps (
  id uuid primary key default gen_random_uuid(),
  company_id uuid not null references public.companies(id) on delete cascade,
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
create index apps_status_idx on public.apps (status, created_at desc);
create index apps_company_idx on public.apps (company_id);

create table public.app_ratings (
  app_id uuid not null references public.apps(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  stars int not null check (stars between 1 and 5),
  primary key (app_id, user_id)
);
create table public.app_downloads (
  app_id uuid not null references public.apps(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  primary key (app_id, user_id)
);

create table public.verification_requests (
  id uuid primary key default gen_random_uuid(),
  company_id uuid not null references public.companies(id) on delete cascade,
  message text not null default '' check (char_length(message) <= 1000),
  status text not null default 'pending' check (status in ('pending','approved','rejected')),
  review_note text,
  reviewed_by uuid references auth.users(id) on delete set null,
  reviewed_at timestamptz,
  created_at timestamptz not null default now()
);
create unique index verification_one_pending on public.verification_requests (company_id) where status = 'pending';

create table public.moderation_logs (
  id bigint generated always as identity primary key,
  actor_id uuid references auth.users(id) on delete set null,
  action text not null,
  target_type text not null,
  target_id uuid,
  details jsonb not null default '{}',
  created_at timestamptz not null default now()
);

-- Витрина: приложение вместе с компанией. security_invoker сохраняет RLS.
create view public.apps_catalog with (security_invoker = true) as
  select a.*, c.name as company_name, c.is_verified as company_verified
  from public.apps a join public.companies c on c.id = a.company_id;
-- BlissStore: права, триггеры, RLS
create or replace function public.is_owner() returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from companies where owner_id = auth.uid() and is_owner_company);
$$;

create or replace function public.is_moderator() returns boolean
language sql stable security definer set search_path = public as $$
  select public.is_owner() or exists (
    select 1 from company_moderators m join companies c on c.id = m.company_id
    where c.owner_id = auth.uid());
$$;

create or replace function public.owns_company(p_company uuid) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from companies where id = p_company and owner_id = auth.uid());
$$;

create or replace function public.handle_new_user() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  insert into profiles (id, email, display_name)
  values (new.id, new.email, left(coalesce(new.raw_user_meta_data->>'display_name', split_part(coalesce(new.email,''), '@', 1)), 60))
  on conflict (id) do nothing;
  return new;
end $$;
create trigger on_auth_user_created after insert on auth.users
  for each row execute function public.handle_new_user();
-- для аккаунтов, созданных до миграции
insert into public.profiles (id, email, display_name)
  select id, email, left(split_part(coalesce(email,''), '@', 1), 60) from auth.users on conflict do nothing;

create or replace function public.guard_company() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  if not new.is_owner_company and lower(regexp_replace(new.name, '[^[:alnum:]]', '', 'g')) like '%tomatik%' then
    raise exception 'Это название зарезервировано';
  end if;
  if tg_op = 'INSERT' and (select count(*) from companies where owner_id = new.owner_id) >= 5 then
    raise exception 'Не больше 5 компаний на аккаунт';
  end if;
  -- смена названия снимает галочку, чтобы нельзя было выдать себя за другого
  if tg_op = 'UPDATE' and new.name is distinct from old.name and not new.is_owner_company then
    new.is_verified := false;
  end if;
  return new;
end $$;
create trigger companies_guard before insert or update on public.companies
  for each row execute function public.guard_company();

alter table public.profiles enable row level security;
alter table public.companies enable row level security;
alter table public.company_moderators enable row level security;
alter table public.apps enable row level security;
alter table public.app_ratings enable row level security;
alter table public.app_downloads enable row level security;
alter table public.verification_requests enable row level security;
alter table public.moderation_logs enable row level security;

-- Сначала забираем всё, затем выдаём только нужное
revoke all on public.profiles, public.companies, public.company_moderators, public.apps,
  public.app_ratings, public.app_downloads, public.verification_requests,
  public.moderation_logs, public.apps_catalog from anon, authenticated;

grant select on public.companies, public.apps, public.apps_catalog to anon, authenticated;
grant select on public.profiles, public.company_moderators, public.app_ratings,
  public.verification_requests, public.moderation_logs to authenticated;
grant update (display_name) on public.profiles to authenticated;
grant insert (name, description, logo_path) on public.companies to authenticated;
grant update (name, description, logo_path) on public.companies to authenticated;

create policy profiles_select on public.profiles for select to authenticated using (id = auth.uid());
create policy profiles_update on public.profiles for update to authenticated using (id = auth.uid()) with check (id = auth.uid());

create policy companies_select on public.companies for select using (true);
create policy companies_insert on public.companies for insert to authenticated
  with check (owner_id = auth.uid() and not is_verified and not is_owner_company);
create policy companies_update on public.companies for update to authenticated
  using (owner_id = auth.uid()) with check (owner_id = auth.uid());

create policy moderators_select on public.company_moderators for select to authenticated
  using (public.is_moderator() or public.owns_company(company_id));

create policy apps_select_public on public.apps for select using (status = 'approved');
create policy apps_select_private on public.apps for select to authenticated
  using (public.owns_company(company_id) or public.is_moderator());

create policy ratings_select on public.app_ratings for select to authenticated using (user_id = auth.uid());

create policy verification_select on public.verification_requests for select to authenticated
  using (public.owns_company(company_id) or public.is_moderator());

create policy logs_select on public.moderation_logs for select to authenticated using (public.is_moderator());
-- BlissStore: все изменения с проверкой роли на сервере
create or replace function public.require_user() returns uuid
language plpgsql stable as $$
begin
  if auth.uid() is null then raise exception 'Нужно войти в аккаунт'; end if;
  return auth.uid();
end $$;

create or replace function public.log_action(p_action text, p_type text, p_target uuid, p_details jsonb)
returns void language sql security definer set search_path = public as $$
  insert into moderation_logs (actor_id, action, target_type, target_id, details)
  values (auth.uid(), p_action, p_type, p_target, p_details);
$$;

create or replace function public.my_permissions() returns json
language sql stable security definer set search_path = public as $$
  select json_build_object('is_owner', public.is_owner(), 'is_moderator', public.is_moderator());
$$;

create or replace function public.submit_app(
  p_id uuid, p_company uuid, p_name text, p_package text, p_short text, p_description text,
  p_category text, p_icon_path text, p_apk_path text, p_version_name text,
  p_version_code bigint, p_sha256 text, p_cert_sha256 text
) returns uuid language plpgsql security definer set search_path = public as $$
declare
  v_old apps%rowtype; v_size bigint; v_status text; v_id uuid;
begin
  perform require_user();
  if not owns_company(p_company) then raise exception 'Это не ваша компания'; end if;
  if p_apk_path is null or p_apk_path not like p_company::text || '/%' or lower(p_apk_path) not like '%.apk' then
    raise exception 'Принимаются только файлы .apk из папки компании';
  end if;
  if p_icon_path is not null and p_icon_path not like p_company::text || '/%' then
    raise exception 'Неверный путь иконки';
  end if;
  select (metadata->>'size')::bigint into v_size from storage.objects
    where bucket_id = 'apk-files' and name = p_apk_path;
  if v_size is null then raise exception 'APK не найден в хранилище'; end if;
  select case when is_owner_company then 'approved' else 'pending' end into v_status
    from companies where id = p_company;

  if p_id is null then
    insert into apps (company_id, name, package_name, short_desc, description, category, icon_path,
      apk_path, apk_size, version_name, version_code, sha256, cert_sha256, status)
    values (p_company, btrim(p_name), p_package, p_short, p_description, p_category, p_icon_path,
      p_apk_path, v_size, p_version_name, p_version_code, p_sha256, p_cert_sha256, v_status)
    returning id into v_id;
  else
    select * into v_old from apps where id = p_id and company_id = p_company for update;
    if not found then raise exception 'Приложение не найдено'; end if;
    if v_old.package_name <> p_package then raise exception 'Имя пакета менять нельзя'; end if;
    if p_apk_path <> v_old.apk_path and p_version_code <= v_old.version_code then
      raise exception 'versionCode должен быть больше %', v_old.version_code;
    end if;
    if p_apk_path = v_old.apk_path and (p_version_code <> v_old.version_code or p_sha256 <> v_old.sha256) then
      raise exception 'Данные не соответствуют загруженному APK';
    end if;
    if v_old.cert_sha256 <> '' and p_cert_sha256 <> v_old.cert_sha256 then
      raise exception 'APK подписан другим ключом';
    end if;
    update apps set name = btrim(p_name), short_desc = p_short, description = p_description,
      category = p_category, icon_path = p_icon_path, apk_path = p_apk_path, apk_size = v_size,
      version_name = p_version_name, version_code = p_version_code, sha256 = p_sha256,
      status = v_status, reject_reason = null, updated_at = now()
    where id = p_id;
    v_id := p_id;
  end if;
  return v_id;
end $$;

-- approve / reject
create or replace function public.moderate_app(p_app uuid, p_approve boolean, p_reason text, p_apk_path text)
returns void language plpgsql security definer set search_path = public as $$
declare v apps%rowtype;
begin
  perform require_user();
  if not is_moderator() then raise exception 'Нет прав модератора'; end if;
  select * into v from apps where id = p_app for update;
  if not found then raise exception 'Приложение не найдено'; end if;
  if owns_company(v.company_id) and not is_owner() then raise exception 'Нельзя модерировать своё приложение'; end if;
  -- защита от подмены версии, пока модератор смотрел старую
  if v.apk_path <> p_apk_path then raise exception 'Разработчик обновил файл, откройте заявку заново'; end if;
  if not p_approve and coalesce(btrim(p_reason), '') = '' then raise exception 'Укажите причину отказа'; end if;
  update apps set status = case when p_approve then 'approved' else 'rejected' end,
    reject_reason = case when p_approve then null else btrim(p_reason) end, updated_at = now()
  where id = p_app;
  perform log_action(case when p_approve then 'app_approve' else 'app_reject' end, 'app', p_app,
    jsonb_build_object('name', v.name, 'reason', p_reason));
end $$;

-- свои приложения удаляет компания, чужие только владелец магазина
create or replace function public.delete_app(p_app uuid, p_reason text)
returns json language plpgsql security definer set search_path = public as $$
declare v apps%rowtype;
begin
  perform require_user();
  select * into v from apps where id = p_app for update;
  if not found then raise exception 'Приложение не найдено'; end if;
  if not (owns_company(v.company_id) or is_owner()) then raise exception 'Нет прав на удаление'; end if;
  delete from apps where id = p_app;
  perform log_action('app_delete', 'app', p_app,
    jsonb_build_object('name', v.name, 'package', v.package_name, 'company_id', v.company_id, 'reason', p_reason));
  return json_build_object('apk_path', v.apk_path, 'icon_path', v.icon_path);
end $$;

create or replace function public.set_moderator(p_company uuid, p_enabled boolean)
returns void language plpgsql security definer set search_path = public as $$
begin
  perform require_user();
  if not is_owner() then raise exception 'Только tomatik Ltd. управляет модераторами'; end if;
  if p_enabled then
    insert into company_moderators (company_id, granted_by) values (p_company, auth.uid()) on conflict do nothing;
  else
    delete from company_moderators where company_id = p_company;
  end if;
  perform log_action(case when p_enabled then 'moderator_grant' else 'moderator_revoke' end, 'company', p_company, '{}');
end $$;

create or replace function public.set_verified(p_company uuid, p_verified boolean)
returns void language plpgsql security definer set search_path = public as $$
begin
  perform require_user();
  if not is_owner() then raise exception 'Галочку выдаёт только tomatik Ltd.'; end if;
  update companies set is_verified = p_verified where id = p_company;
  if not found then raise exception 'Компания не найдена'; end if;
  perform log_action(case when p_verified then 'verify_grant' else 'verify_revoke' end, 'company', p_company, '{}');
end $$;

create or replace function public.submit_verification(p_company uuid, p_message text)
returns void language plpgsql security definer set search_path = public as $$
begin
  perform require_user();
  if not owns_company(p_company) then raise exception 'Это не ваша компания'; end if;
  if exists (select 1 from companies where id = p_company and is_verified) then
    raise exception 'Галочка уже есть';
  end if;
  if exists (select 1 from verification_requests where company_id = p_company and status = 'pending') then
    raise exception 'Заявка уже на рассмотрении';
  end if;
  insert into verification_requests (company_id, message) values (p_company, coalesce(p_message, ''));
end $$;

create or replace function public.review_verification(p_request uuid, p_approve boolean, p_note text)
returns void language plpgsql security definer set search_path = public as $$
declare v_company uuid;
begin
  perform require_user();
  if not is_owner() then raise exception 'Заявки решает только tomatik Ltd.'; end if;
  update verification_requests set status = case when p_approve then 'approved' else 'rejected' end,
    review_note = p_note, reviewed_by = auth.uid(), reviewed_at = now()
  where id = p_request and status = 'pending' returning company_id into v_company;
  if v_company is null then raise exception 'Заявка уже обработана'; end if;
  if p_approve then perform set_verified(v_company, true); end if;
  perform log_action(case when p_approve then 'request_approve' else 'request_reject' end, 'request', p_request,
    jsonb_build_object('note', p_note));
end $$;

create or replace function public.rate_app(p_app uuid, p_stars int)
returns void language plpgsql security definer set search_path = public as $$
declare v_company uuid;
begin
  perform require_user();
  select company_id into v_company from apps where id = p_app and status = 'approved' for update;
  if v_company is null then raise exception 'Приложение не найдено'; end if;
  if owns_company(v_company) then raise exception 'Нельзя оценить своё приложение'; end if;
  insert into app_ratings values (p_app, auth.uid(), p_stars)
    on conflict (app_id, user_id) do update set stars = excluded.stars;
  update apps set rating = (select round(avg(stars), 1) from app_ratings where app_id = p_app),
    rating_count = (select count(*) from app_ratings where app_id = p_app)
  where id = p_app;
end $$;

create or replace function public.register_download(p_app uuid)
returns void language plpgsql security definer set search_path = public as $$
begin
  if auth.uid() is null then return; end if;
  insert into app_downloads select id, auth.uid() from apps where id = p_app and status = 'approved'
    on conflict do nothing;
  if found then update apps set downloads = downloads + 1 where id = p_app; end if;
end $$;

-- Выполняется ТОЛЬКО из SQL Editor: назначает аккаунт владельцем магазина
create or replace function public.bootstrap_owner(p_email text)
returns uuid language plpgsql security definer set search_path = public as $$
declare v_user uuid; v_id uuid;
begin
  select id into v_user from auth.users where lower(email) = lower(p_email) and email_confirmed_at is not null;
  if v_user is null then raise exception 'Подтверждённый аккаунт % не найден. Сначала зарегистрируйтесь в приложении', p_email; end if;
  if exists (select 1 from companies where is_owner_company) then raise exception 'Владелец уже назначен'; end if;
  insert into companies (owner_id, name, is_verified, is_owner_company)
    values (v_user, 'tomatik Ltd.', true, true) returning id into v_id;
  return v_id;
end $$;

revoke execute on function public.log_action(text,text,uuid,jsonb) from public, anon, authenticated;
revoke execute on function public.bootstrap_owner(text) from public, anon, authenticated;

revoke execute on function
  public.submit_app(uuid,uuid,text,text,text,text,text,text,text,text,bigint,text,text),
  public.moderate_app(uuid,boolean,text,text), public.delete_app(uuid,text),
  public.set_moderator(uuid,boolean), public.set_verified(uuid,boolean),
  public.submit_verification(uuid,text), public.review_verification(uuid,boolean,text),
  public.rate_app(uuid,int)
from public, anon;
grant execute on function
  public.submit_app(uuid,uuid,text,text,text,text,text,text,text,text,bigint,text,text),
  public.moderate_app(uuid,boolean,text,text), public.delete_app(uuid,text),
  public.set_moderator(uuid,boolean), public.set_verified(uuid,boolean),
  public.submit_verification(uuid,text), public.review_verification(uuid,boolean,text),
  public.rate_app(uuid,int)
to authenticated;
-- BlissStore: бакеты и политики. Путь файла всегда <company_id>/<имя>
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types) values
  ('app-icons', 'app-icons', true, 2097152, array['image/png','image/jpeg','image/webp']),
  ('apk-files', 'apk-files', false, 52428800, array['application/vnd.android.package-archive'])
on conflict (id) do update set public = excluded.public,
  file_size_limit = excluded.file_size_limit, allowed_mime_types = excluded.allowed_mime_types;

create or replace function public.owns_folder(p_name text) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from companies where id::text = split_part(p_name, '/', 1) and owner_id = auth.uid());
$$;
create or replace function public.apk_is_public(p_name text) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from apps where apk_path = p_name and status = 'approved');
$$;
create or replace function public.file_in_use(p_name text) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from apps where apk_path = p_name or icon_path = p_name)
      or exists (select 1 from companies where logo_path = p_name);
$$;

-- UPDATE-политик нет намеренно: одобренный APK нельзя подменить
create policy bliss_upload on storage.objects for insert to authenticated with check (
  bucket_id in ('app-icons','apk-files') and public.owns_folder(name)
  and (bucket_id <> 'apk-files' or lower(name) like '%.apk'));

create policy bliss_apk_read_public on storage.objects for select to anon, authenticated using (
  bucket_id = 'apk-files' and public.apk_is_public(name));
create policy bliss_files_read_own on storage.objects for select to authenticated using (
  bucket_id in ('app-icons','apk-files') and (public.owns_folder(name) or public.is_moderator()));

create policy bliss_delete on storage.objects for delete to authenticated using (
  bucket_id in ('app-icons','apk-files') and not public.file_in_use(name)
  and (public.owns_folder(name) or public.is_owner()));
