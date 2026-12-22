-- BlissStore: права, триггеры, RLS
create or replace function public.bs_is_owner() returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from bs_companies where owner_id = auth.uid() and is_owner_company);
$$;

create or replace function public.bs_is_moderator() returns boolean
language sql stable security definer set search_path = public as $$
  select public.bs_is_owner() or exists (
    select 1 from bs_company_moderators m join bs_companies c on c.id = m.company_id
    where c.owner_id = auth.uid());
$$;

create or replace function public.bs_owns_company(p_company uuid) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from bs_companies where id = p_company and owner_id = auth.uid());
$$;

create or replace function public.bs_handle_new_user() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  insert into bs_profiles (id, email, display_name)
  values (new.id, new.email, left(coalesce(new.raw_user_meta_data->>'display_name', split_part(coalesce(new.email,''), '@', 1)), 60))
  on conflict (id) do nothing;
  return new;
end $$;
create trigger bs_on_auth_user_created after insert on auth.users
  for each row execute function public.bs_handle_new_user();
-- для аккаунтов, созданных до миграции
insert into public.bs_profiles (id, email, display_name)
  select id, email, left(split_part(coalesce(email,''), '@', 1), 60) from auth.users on conflict do nothing;

create or replace function public.bs_guard_company() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  if not new.is_owner_company and lower(regexp_replace(new.name, '[^[:alnum:]]', '', 'g')) like '%tomatik%' then
    raise exception 'Это название зарезервировано';
  end if;
  if tg_op = 'INSERT' and (select count(*) from bs_companies where owner_id = new.owner_id) >= 5 then
    raise exception 'Не больше 5 компаний на аккаунт';
  end if;
  -- смена названия снимает галочку, чтобы нельзя было выдать себя за другого
  if tg_op = 'UPDATE' and new.name is distinct from old.name and not new.is_owner_company then
    new.is_verified := false;
  end if;
  return new;
end $$;
create trigger companies_guard before insert or update on public.bs_companies
  for each row execute function public.bs_guard_company();

alter table public.bs_profiles enable row level security;
alter table public.bs_companies enable row level security;
alter table public.bs_company_moderators enable row level security;
alter table public.bs_apps enable row level security;
alter table public.bs_app_ratings enable row level security;
alter table public.bs_app_downloads enable row level security;
alter table public.bs_verification_requests enable row level security;
alter table public.bs_moderation_logs enable row level security;

-- Сначала забираем всё, затем выдаём только нужное
revoke all on public.bs_profiles, public.bs_companies, public.bs_company_moderators, public.bs_apps,
  public.bs_app_ratings, public.bs_app_downloads, public.bs_verification_requests,
  public.bs_moderation_logs, public.bs_apps_catalog from anon, authenticated;

grant select on public.bs_companies, public.bs_apps, public.bs_apps_catalog to anon, authenticated;
grant select on public.bs_profiles, public.bs_company_moderators, public.bs_app_ratings,
  public.bs_verification_requests, public.bs_moderation_logs to authenticated;
grant update (display_name) on public.bs_profiles to authenticated;
grant insert (name, description, logo_path) on public.bs_companies to authenticated;
grant update (name, description, logo_path) on public.bs_companies to authenticated;

create policy profiles_select on public.bs_profiles for select to authenticated using (id = auth.uid());
create policy profiles_update on public.bs_profiles for update to authenticated using (id = auth.uid()) with check (id = auth.uid());

create policy companies_select on public.bs_companies for select using (true);
create policy companies_insert on public.bs_companies for insert to authenticated
  with check (owner_id = auth.uid() and not is_verified and not is_owner_company);
create policy companies_update on public.bs_companies for update to authenticated
  using (owner_id = auth.uid()) with check (owner_id = auth.uid());

create policy moderators_select on public.bs_company_moderators for select to authenticated
  using (public.bs_is_moderator() or public.bs_owns_company(company_id));

create policy apps_select_public on public.bs_apps for select using (status = 'approved');
create policy apps_select_private on public.bs_apps for select to authenticated
  using (public.bs_owns_company(company_id) or public.bs_is_moderator());

create policy ratings_select on public.bs_app_ratings for select to authenticated using (user_id = auth.uid());

create policy verification_select on public.bs_verification_requests for select to authenticated
  using (public.bs_owns_company(company_id) or public.bs_is_moderator());

create policy logs_select on public.bs_moderation_logs for select to authenticated using (public.bs_is_moderator());
